package com.mlmvpn.scanner.openvpn

import android.util.Log
import com.mlmvpn.scanner.quick.NetworkWatch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.Proxy
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

data class TunnelBearSnapshot(
    val email: String? = null,
    val totalBytes: Long? = null,
    val usedBytes: Long? = null,
    val resetAt: Long? = null,
    val expiresAt: Long? = null,
    val isUnlimited: Boolean = false,
    val planLabel: String? = null,
    val cookies: String? = null,
) {
    val hasUsefulQuota: Boolean
        get() = isUnlimited || (totalBytes != null && totalBytes > 0L) || usedBytes != null
}

sealed class TunnelBearSyncResult {
    data class Success(val snapshot: TunnelBearSnapshot) : TunnelBearSyncResult()
    data class AuthFailed(val reason: String) : TunnelBearSyncResult()
    data class Unavailable(val reason: String) : TunnelBearSyncResult()
}

/**
 * Syncs TunnelBear account bandwidth, monthly reset cycle, and subscription expiry
 * from TunnelBear's web/API endpoints and shares parsers with [TunnelBearBrowserSignInOverlay]
 * and [TunnelBearWebSyncOverlay].
 */
object TunnelBearAccountSync {
    private const val TAG = "TunnelBearSync"
    private const val WEB_UA =
        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36"

    private val LOGIN_ENDPOINTS = listOf(
        "https://prod-api-core.tunnelbear.com/core/web/api/login",
        "https://api.tunnelbear.com/core/web/api/login",
        "https://www.tunnelbear.com/core/web/api/login"
    )
    private const val OVERVIEW_URL = "https://www.tunnelbear.com/account/overview"

    private fun buildClient(): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(12, TimeUnit.SECONDS)
        // When VPN is already active, let requests go through the VPN tunnel so TunnelBear isn't blocked.
        if (!OpenVpnRuntime.connection.value.active) {
            NetworkWatch.activeNetwork.value?.socketFactory?.let { sf ->
                runCatching { builder.socketFactory(sf) }
            }
        }
        return builder.build()
    }

    suspend fun syncAccount(
        username: String,
        password: String,
        storedCookies: String? = null
    ): TunnelBearSyncResult = withContext(Dispatchers.IO) {
        val cleanUser = username.trim()
        if (cleanUser.isEmpty() || password.isEmpty()) {
            return@withContext TunnelBearSyncResult.AuthFailed("MISSING_CREDENTIALS")
        }

        val http = buildClient()
        var lastUnavailable = "NETWORK_ERROR"

        // First: if we already have session cookies from WebView login, try reading overview directly
        if (!storedCookies.isNullOrBlank()) {
            val ov = fetchOverviewWithCookies(http, storedCookies)
            if (ov != null && ov.hasUsefulQuota) {
                return@withContext TunnelBearSyncResult.Success(
                    ov.copy(email = ov.email ?: cleanUser, cookies = storedCookies)
                )
            }
        }

        for (endpoint in LOGIN_ENDPOINTS) {
            try {
                val form = FormBody.Builder()
                    .add("username", cleanUser)
                    .add("password", password)
                    .add("withUserDetails", "true")
                    .add("v", "web-1.0")
                    .build()

                val reqBuilder = Request.Builder()
                    .url(endpoint)
                    .header("User-Agent", WEB_UA)
                    .header("Accept", "application/json, text/plain, */*")
                    .header("Origin", "https://www.tunnelbear.com")
                    .header("Referer", "https://www.tunnelbear.com/account/login")
                    .post(form)
                if (!storedCookies.isNullOrBlank()) {
                    reqBuilder.header("Cookie", storedCookies)
                }

                http.newCall(reqBuilder.build()).execute().use { resp ->
                    val code = resp.code
                    val raw = resp.body?.string().orEmpty()
                    val setCookies = resp.headers("Set-Cookie")
                        .mapNotNull { it.substringBefore(';').trim().takeIf { kv -> kv.contains('=') } }
                    val mergedCookies = mergeCookieStrings(storedCookies, setCookies.joinToString("; "))

                    if (code == 401 || code == 403) {
                        val lower = raw.lowercase(Locale.ROOT)
                        if (lower.contains("cloudflare") || lower.contains("cf-ray") || lower.contains("<html")) {
                            lastUnavailable = "CLOUDFLARE_CHALLENGE"
                            return@use
                        }
                        if (lower.contains("invalid") || lower.contains("password") || lower.contains("credentials")) {
                            return@withContext TunnelBearSyncResult.AuthFailed("AUTH_FAILED")
                        }
                        lastUnavailable = "HTTP_$code"
                        return@use
                    }

                    if (code !in 200..299) {
                        lastUnavailable = "HTTP_$code"
                        return@use
                    }

                    val json = runCatching { JSONObject(raw) }.getOrNull()
                    if (json != null) {
                        val parsed = parseApiJson(json, System.currentTimeMillis())
                        if (parsed != null) {
                            var snapshot = parsed.copy(
                                email = parsed.email ?: cleanUser,
                                cookies = mergedCookies
                            )
                            if (!snapshot.hasUsefulQuota && !mergedCookies.isNullOrBlank()) {
                                fetchOverviewWithCookies(http, mergedCookies)?.let { ov ->
                                    snapshot = mergeSnapshots(snapshot, ov)
                                }
                            }
                            if (snapshot.hasUsefulQuota || snapshot.resetAt != null || snapshot.expiresAt != null) {
                                return@withContext TunnelBearSyncResult.Success(snapshot)
                            }
                        }
                        val errFlag = json.optString("result", "").uppercase(Locale.ROOT)
                        if (errFlag == "ERROR" || json.optBoolean("error", false)) {
                            val msg = json.optString("errorMessage", json.optString("message", ""))
                            if (msg.contains("password", true) || msg.contains("username", true) || msg.contains("invalid", true)) {
                                return@withContext TunnelBearSyncResult.AuthFailed("AUTH_FAILED")
                            }
                        }
                    }
                    lastUnavailable = "UNPARSEABLE_RESPONSE"
                }
            } catch (e: Exception) {
                Log.w(TAG, "Sync failed at $endpoint: ${e.message}")
                lastUnavailable = e.message ?: "NETWORK_ERROR"
            }
        }

        TunnelBearSyncResult.Unavailable(lastUnavailable)
    }

    private fun fetchOverviewWithCookies(http: OkHttpClient, cookies: String): TunnelBearSnapshot? {
        return runCatching {
            val req = Request.Builder()
                .url(OVERVIEW_URL)
                .header("User-Agent", WEB_UA)
                .header("Accept", "text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.8")
                .header("Cookie", cookies)
                .get()
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val html = resp.body?.string().orEmpty()
                if (html.isBlank()) return@use null
                val lowered = html.lowercase(Locale.ROOT)
                if ((lowered.contains("/account/login") || lowered.contains("cf-challenge")) &&
                    !lowered.contains("dataleft") &&
                    !lowered.contains("maxbandwidth") &&
                    !lowered.contains("remaining")
                ) {
                    return@use null
                }
                parseOverviewText(html, System.currentTimeMillis())
            }
        }.getOrNull()
    }

    fun mergeCookieStrings(existing: String?, incoming: String?): String? {
        val map = linkedMapOf<String, String>()
        listOfNotNull(existing, incoming).forEach { raw ->
            raw.split(';').forEach { part ->
                val idx = part.indexOf('=')
                if (idx > 0) {
                    val k = part.substring(0, idx).trim()
                    val v = part.substring(idx + 1).trim()
                    if (k.isNotEmpty()) map[k] = v
                }
            }
        }
        return if (map.isEmpty()) null else map.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    fun mergeSnapshots(base: TunnelBearSnapshot, extra: TunnelBearSnapshot): TunnelBearSnapshot {
        val mergedTotal = extra.totalBytes?.takeIf { it > 0L }
            ?: base.totalBytes?.takeIf { it > 0L }
            ?: extra.totalBytes
            ?: base.totalBytes
        val mergedUsed = extra.usedBytes ?: base.usedBytes
        val hasFiniteQuota = (mergedTotal != null && mergedTotal > 0L) || mergedUsed != null
        val mergedUnlimited = if (hasFiniteQuota) {
            false
        } else {
            extra.isUnlimited || base.isUnlimited
        }
        val mergedPlanLabel = when {
            mergedUnlimited -> extra.planLabel?.takeIf { it.isNotBlank() } ?: base.planLabel ?: "Unlimited"
            mergedTotal != null && mergedTotal > 0L -> formatPlanSize(mergedTotal)
            else -> extra.planLabel?.takeIf { it.isNotBlank() } ?: base.planLabel
        }
        return TunnelBearSnapshot(
            email = extra.email?.takeIf { it.isNotBlank() } ?: base.email,
            totalBytes = if (mergedUnlimited) 0L else mergedTotal,
            usedBytes = mergedUsed,
            resetAt = extra.resetAt ?: base.resetAt,
            expiresAt = extra.expiresAt ?: base.expiresAt,
            isUnlimited = mergedUnlimited,
            planLabel = mergedPlanLabel,
            cookies = mergeCookieStrings(base.cookies, extra.cookies)
        )
    }

    fun parseApiJson(root: JSONObject, now: Long): TunnelBearSnapshot? {
        val details = root.optJSONObject("userDetails")
            ?: root.optJSONObject("details")
            ?: root.optJSONObject("user")
            ?: root.optJSONObject("data")?.optJSONObject("userDetails")
            ?: root.optJSONObject("data")
            ?: root

        val resultTag = root.optString("result", "").uppercase(Locale.ROOT)
        if (resultTag == "ERROR" && details === root && !root.has("username") && !root.has("bearType")) {
            return null
        }

        val email = listOf("email", "username", "userEmail")
            .firstNotNullOfOrNull { k -> details.optString(k, "").trim().takeIf { it.contains("@") } }

        val fullVerStr = details.opt("fullVersion")?.toString()?.trim().orEmpty()
        val paymentStatus = details.optString("paymentStatus", "").trim()
        val bearType = details.optString("bearType", "").trim()

        val maxRaw = findBandwidthBytes(
            details,
            listOf(
                "maxBandwidth", "maxBytes", "totalBytes", "totalBandwidth",
                "bandwidthLimit", "dataLimit", "maxData", "quotaBytes",
                "quota", "monthlyQuota", "allocatedBandwidth", "maxAllowance"
            )
        )
        val remainingRaw = findBandwidthBytes(
            details,
            listOf(
                "remainingBandwidth", "dataLeft", "remainingBytes", "remainingData",
                "bandwidthRemaining", "leftBandwidth", "availableBandwidth"
            )
        )
        val usedRaw = findBandwidthBytes(
            details,
            listOf(
                "usedBandwidth", "usedBytes", "dataUsed", "bandwidthUsed", "consumedBytes"
            )
        )

        val hasFiniteCap = (maxRaw != null && maxRaw > 0L) ||
            (remainingRaw != null && remainingRaw in 1L until 1000L * BYTES_PER_GB)
        val explicitUnlimitedPlan = bearType.contains("Grizzly", ignoreCase = true) ||
            bearType.contains("Giant", ignoreCase = true) ||
            bearType.contains("Unlimited", ignoreCase = true) ||
            paymentStatus.equals("UNLIMITED", ignoreCase = true) ||
            (!hasFiniteCap && (fullVerStr == "1" || fullVerStr.equals("true", ignoreCase = true) || paymentStatus.startsWith("PAID", ignoreCase = true)))

        val isUnlimited = !hasFiniteCap && explicitUnlimitedPlan

        val expiresAt = listOf("fullVersionUntil", "expiresAt", "expiryDate", "subscriptionEnd", "paidUntil")
            .firstNotNullOfOrNull { k -> parseDateFlexible(details.opt(k), ignoreBeforeYear = 2015) }

        var totalBytes: Long? = when {
            isUnlimited -> 0L
            maxRaw != null && maxRaw > 0L -> maxRaw
            remainingRaw != null && usedRaw != null -> remainingRaw + usedRaw
            else -> null
        }

        val usedBytes: Long? = when {
            usedRaw != null -> usedRaw.coerceAtLeast(0L)
            totalBytes != null && totalBytes > 0L && remainingRaw != null -> (totalBytes - remainingRaw).coerceAtLeast(0L)
            else -> null
        }

        if (totalBytes == null && !isUnlimited && remainingRaw != null && remainingRaw > 0L) {
            totalBytes = inferTierCeiling(remainingRaw)
        }

        var resetAt = listOf(
            "nextReset", "resetDate", "resetAt", "bandwidthResetDate",
            "nextResetDate", "renewalDate", "cycleEnd", "nextBillingDate"
        ).firstNotNullOfOrNull { k -> parseDateFlexible(details.opt(k), ignoreBeforeYear = 2020) }

        if (resetAt == null) {
            val daysUntilReset = listOf("daysUntilReset", "resetInDays", "daysToReset")
                .firstNotNullOfOrNull { k -> details.opt(k)?.toString()?.trim()?.toIntOrNull()?.takeIf { it > 0 } }
            if (daysUntilReset != null) {
                resetAt = now + daysUntilReset * DAY_MS
            }
        }
        if (resetAt == null) {
            val createdAt = listOf("createdAt", "creationDate", "signupDate")
                .firstNotNullOfOrNull { k -> parseDateFlexible(details.opt(k), ignoreBeforeYear = 2010) }
            if (createdAt != null) {
                var candidate = createdAt
                while (candidate <= now) candidate += MONTH_MS
                resetAt = candidate
            }
        }
        if (resetAt != null) {
            while (resetAt <= now) resetAt += MONTH_MS
        }

        val planLabel = when {
            isUnlimited -> bearType.ifBlank { "Unlimited" }
            totalBytes != null && totalBytes > 0L -> formatPlanSize(totalBytes)
            bearType.isNotBlank() -> bearType
            paymentStatus.isNotBlank() -> paymentStatus
            else -> null
        }

        val hasAnyUsefulField = email != null || totalBytes != null || usedBytes != null ||
            resetAt != null || expiresAt != null || bearType.isNotBlank() || paymentStatus.isNotBlank()
        if (!hasAnyUsefulField) return null

        return TunnelBearSnapshot(
            email = email,
            totalBytes = totalBytes,
            usedBytes = usedBytes,
            resetAt = resetAt,
            expiresAt = expiresAt,
            isUnlimited = isUnlimited,
            planLabel = planLabel
        )
    }

    /**
     * Parses visible text / HTML from TunnelBear's `/account/overview` page.
     */
    fun parseOverviewText(rawText: String, now: Long): TunnelBearSnapshot {
        val cleaned = rawText
            .replace(Regex("<script[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("<style[\\s\\S]*?</style>", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("<[^>]+>"), "\n")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
        val text = cleaned.replace(Regex("\\s+"), " ").trim()
        val email = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}").find(text)?.value

        var totalBytes: Long? = null
        var usedBytes: Long? = null
        var remainingBytes: Long? = null

        // Pattern 1: "98.04 GB / 100 GB", "98.04 GB of 100 GB remaining", "1.96 GB out of 100 GB used"
        Regex("([\\d,]+(?:\\.\\d+)?)\\s*(TB|GB|MB|KB)\\s*(?:/|of|out\\s+of)\\s*([\\d,]+(?:\\.\\d+)?)\\s*(TB|GB|MB|KB)", RegexOption.IGNORE_CASE)
            .findAll(text)
            .forEach { m ->
                val v1 = parseUnitSize(m.groupValues[1], m.groupValues[2]) ?: return@forEach
                val v2 = parseUnitSize(m.groupValues[3], m.groupValues[4]) ?: return@forEach
                if (v2 <= 0L) return@forEach
                val prevTotal = totalBytes
                if (prevTotal == null || v2 > prevTotal) {
                    totalBytes = v2
                }
                val before = text.substring((m.range.first - 45).coerceAtLeast(0), m.range.first).lowercase(Locale.ROOT)
                val after = text.substring(m.range.last + 1, (m.range.last + 45).coerceAtMost(text.length)).lowercase(Locale.ROOT)
                val looksRemaining = after.trimStart().startsWith("remaining") ||
                    after.trimStart().startsWith("left") ||
                    after.trimStart().startsWith("available") ||
                    before.contains("remaining") ||
                    before.contains("left") ||
                    before.contains("available")
                val looksUsed = after.trimStart().startsWith("used") ||
                    after.trimStart().startsWith("consumed") ||
                    before.contains("used") ||
                    before.contains("consumed")

                if (looksRemaining && !looksUsed) {
                    remainingBytes = v1
                    usedBytes = (v2 - v1).coerceAtLeast(0L)
                } else {
                    usedBytes = v1.coerceAtMost(v2)
                    remainingBytes = (v2 - usedBytes!!).coerceAtLeast(0L)
                }
            }

        // Pattern 2: "98.04 GB remaining" / "Remaining: 98.04 GB" / "Data left: 98.04 GB"
        if (remainingBytes == null) {
            Regex("([\\d,]+(?:\\.\\d+)?)\\s*(TB|GB|MB|KB)\\s*(?:remaining|left|available)", RegexOption.IGNORE_CASE)
                .find(text)?.let { m ->
                    remainingBytes = parseUnitSize(m.groupValues[1], m.groupValues[2])
                }
        }
        if (remainingBytes == null) {
            Regex("(?:remaining(?:\\s+data)?|data\\s+left|left|available(?:\\s+data)?)\\s*[:\\-]?\\s*([\\d,]+(?:\\.\\d+)?)\\s*(TB|GB|MB|KB)", RegexOption.IGNORE_CASE)
                .find(text)?.let { m ->
                    remainingBytes = parseUnitSize(m.groupValues[1], m.groupValues[2])
                }
        }

        // Pattern 3: "1.96 GB used" / "Used: 1.96 GB"
        if (usedBytes == null) {
            Regex("([\\d,]+(?:\\.\\d+)?)\\s*(TB|GB|MB|KB)\\s*(?:used|consumed)", RegexOption.IGNORE_CASE)
                .find(text)?.let { m ->
                    usedBytes = parseUnitSize(m.groupValues[1], m.groupValues[2])
                }
        }
        if (usedBytes == null) {
            Regex("(?:used(?:\\s+data)?|data\\s+used|consumed)\\s*[:\\-]?\\s*([\\d,]+(?:\\.\\d+)?)\\s*(TB|GB|MB|KB)", RegexOption.IGNORE_CASE)
                .find(text)?.let { m ->
                    usedBytes = parseUnitSize(m.groupValues[1], m.groupValues[2])
                }
        }

        // Pattern 4: Total / Monthly allowance ("of 100 GB", "Monthly allowance: 100 GB", "100 GB / month")
        if (totalBytes == null) {
            Regex("(?:out\\s+of|of|total|allowance|limit|monthly(?:\\s+data)?|data\\s+limit|free(?:\\s+data)?|promo)\\s*[:\\-]?\\s*([\\d,]+(?:\\.\\d+)?)\\s*(TB|GB|MB)(?!\\s*(?:used|consumed|remaining|left|available))", RegexOption.IGNORE_CASE)
                .find(text)?.let { m ->
                    val parsed = parseUnitSize(m.groupValues[1], m.groupValues[2])
                    if (parsed != null && parsed > 0L) totalBytes = parsed
                }
        }
        if (totalBytes == null) {
            Regex("([\\d,]+(?:\\.\\d+)?)\\s*(TB|GB)\\s*(?:/\\s*mo(?:nth)?|plan|monthly|per\\s+month|free|promo|allowance|limit)", RegexOption.IGNORE_CASE)
                .find(text)?.let { m ->
                    val parsed = parseUnitSize(m.groupValues[1], m.groupValues[2])
                    if (parsed != null && parsed > 0L) totalBytes = parsed
                }
        }

        val rem = remainingBytes
        val used = usedBytes
        if (totalBytes == null && rem != null && used != null) {
            totalBytes = rem + used
        }
        if (totalBytes == null && rem != null && rem > 0L) {
            totalBytes = inferTierCeiling(rem)
        }
        if (usedBytes == null && totalBytes != null && totalBytes!! > 0L && rem != null) {
            usedBytes = (totalBytes!! - rem).coerceAtLeast(0L)
        }

        // Strict Unlimited check: ONLY when no finite GB/MB quota exists AND active plan explicitly says Unlimited/Grizzly/Giant
        val hasFiniteData = (totalBytes != null && totalBytes!! > 0L) || remainingBytes != null || usedBytes != null
        val isUnlimited = !hasFiniteData &&
            Regex(
                "(?:your\\s+plan|current\\s+plan|active\\s+plan|plan|subscription|bear\\s+type)\\s*[:\\-]?\\s*(?:unlimited|grizzly|giant(?:\\s+bear)?)|\\byou\\s+have\\s+unlimited\\s+data\\b",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(text) &&
            !Regex("\\b(?:upgrade|go|get|try|switch)\\s+(?:to\\s+)?unlimited\\b", RegexOption.IGNORE_CASE).containsMatchIn(text)

        // Reset days / date parsing
        var resetAt: Long? = null
        Regex("(?:resets?|renews?)\\s+in\\s+(\\d{1,3})\\s+day", RegexOption.IGNORE_CASE)
            .find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()?.takeIf { it in 1..366 }?.let { d ->
                resetAt = now + d * DAY_MS
            }
        if (resetAt == null) {
            Regex("(\\d{1,3})\\s+days?\\s+(?:until|to|left\\s+(?:until|for)|before)\\s+(?:reset|renewal)", RegexOption.IGNORE_CASE)
                .find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()?.takeIf { it in 1..366 }?.let { d ->
                    resetAt = now + d * DAY_MS
                }
        }
        if (resetAt == null) {
            Regex("(?:resets?|next\\s+reset|reset\\s+date|renews?)\\s*(?:on|:)?\\s*([A-Za-z]{3,9}\\s+\\d{1,2}(?:,?\\s+\\d{4})?|\\d{4}-\\d{2}-\\d{2}|\\d{1,2}/\\d{1,2}/\\d{2,4})", RegexOption.IGNORE_CASE)
                .find(text)?.groupValues?.getOrNull(1)?.let { dateStr ->
                    resetAt = parseDateFlexible(dateStr, ignoreBeforeYear = 2020, defaultFutureIfNoYear = true, now = now)
                }
        }
        if (resetAt != null) {
            while (resetAt!! <= now) resetAt = resetAt!! + MONTH_MS
        }

        val planLabel = when {
            isUnlimited -> "Unlimited"
            totalBytes != null && totalBytes!! > 0L -> formatPlanSize(totalBytes!!)
            else -> null
        }

        return TunnelBearSnapshot(
            email = email,
            totalBytes = if (isUnlimited) 0L else totalBytes,
            usedBytes = usedBytes,
            resetAt = resetAt,
            expiresAt = null,
            isUnlimited = isUnlimited,
            planLabel = planLabel
        )
    }

    private fun inferTierCeiling(remainingBytes: Long): Long = when {
        remainingBytes <= 2L * BYTES_PER_GB -> 2L * BYTES_PER_GB
        remainingBytes <= 10L * BYTES_PER_GB -> 10L * BYTES_PER_GB
        remainingBytes <= 20L * BYTES_PER_GB -> 20L * BYTES_PER_GB
        remainingBytes <= 50L * BYTES_PER_GB -> 50L * BYTES_PER_GB
        remainingBytes <= 100L * BYTES_PER_GB -> 100L * BYTES_PER_GB
        else -> remainingBytes
    }

    private fun formatPlanSize(bytes: Long): String {
        val gb = bytes.toDouble() / BYTES_PER_GB.toDouble()
        return if (gb >= 1.0) {
            val rounded = kotlin.math.round(gb).toLong()
            if (kotlin.math.abs(gb - rounded) < 0.05) "$rounded GB"
            else String.format(Locale.US, "%.1f GB", gb)
        } else {
            "${(bytes / BYTES_PER_MB).coerceAtLeast(1L)} MB"
        }
    }

    private fun findBandwidthBytes(obj: JSONObject, keys: List<String>): Long? {
        for (k in keys) {
            if (!obj.has(k) || obj.isNull(k)) continue
            val raw = obj.opt(k) ?: continue
            val parsed = parseBandwidthValue(raw, k)
            if (parsed != null && parsed >= 0L) return parsed
        }
        return null
    }

    private fun parseBandwidthValue(raw: Any, keyName: String): Long? {
        val str = raw.toString().trim().replace(",", "")
        if (str.isEmpty() || str.equals("null", true)) return null
        Regex("^(\\d+(?:\\.\\d+)?)\\s*(TB|GB|MB|KB|B)$", RegexOption.IGNORE_CASE).matchEntire(str)?.let { m ->
            return parseUnitSize(m.groupValues[1], m.groupValues[2])
        }
        val num = str.toDoubleOrNull() ?: return null
        if (num < 0) return null
        val lowerKey = keyName.lowercase(Locale.ROOT)
        return when {
            lowerKey.contains("tb") -> (num * 1024.0 * BYTES_PER_GB).toLong()
            lowerKey.contains("gb") -> (num * BYTES_PER_GB).toLong()
            lowerKey.contains("mb") -> (num * BYTES_PER_MB).toLong()
            lowerKey.contains("bytes") -> num.toLong()
            num >= 10_000_000.0 -> num.toLong()
            num > 0.0 -> (num * BYTES_PER_MB).toLong()
            else -> 0L
        }
    }

    private fun parseUnitSize(numberStr: String, unit: String): Long? {
        val n = numberStr.replace(",", "").toDoubleOrNull() ?: return null
        return when (unit.uppercase(Locale.ROOT)) {
            "TB" -> (n * 1024.0 * BYTES_PER_GB).toLong()
            "GB" -> (n * BYTES_PER_GB).toLong()
            "MB" -> (n * BYTES_PER_MB).toLong()
            "KB" -> (n * BYTES_PER_KB).toLong()
            "B" -> n.toLong()
            else -> null
        }
    }

    fun parseDateFlexible(
        raw: Any?,
        ignoreBeforeYear: Int = 2005,
        defaultFutureIfNoYear: Boolean = false,
        now: Long = System.currentTimeMillis()
    ): Long? {
        val s = raw?.toString()?.trim().orEmpty()
        if (s.isEmpty() || s.equals("null", true)) return null
        val minEpoch = (ignoreBeforeYear - 1970).toLong() * 365L * DAY_MS
        s.toLongOrNull()?.let { n ->
            val ms = if (n in 1_000_000_000L..9_999_999_999L) n * 1000L else n
            return ms.takeIf { it >= minEpoch }
        }
        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd HH:mm:ss",
            "yyyy-MM-dd",
            "MMM d, yyyy h:mm:ss a",
            "MMM d, yyyy",
            "MMMM d, yyyy",
            "MMM d yyyy",
            "MMMM d yyyy",
            "MM/dd/yyyy",
            "dd/MM/yyyy"
        )
        for (p in patterns) {
            runCatching {
                val fmt = SimpleDateFormat(p, Locale.US).apply {
                    if (p.endsWith("'Z'")) timeZone = TimeZone.getTimeZone("UTC")
                }
                val parsed = fmt.parse(s)?.time
                if (parsed != null && parsed >= minEpoch) return parsed
            }
        }
        if (defaultFutureIfNoYear) {
            val yearless = listOf("MMM d", "MMMM d", "d MMM", "d MMMM")
            val curYear = Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.YEAR)
            for (p in yearless) {
                runCatching {
                    val fmt = SimpleDateFormat("$p yyyy", Locale.US)
                    val parsedThisYear = fmt.parse("$s $curYear")?.time
                    if (parsedThisYear != null) {
                        if (parsedThisYear > now) return parsedThisYear
                        val parsedNextYear = fmt.parse("$s ${curYear + 1}")?.time
                        if (parsedNextYear != null) return parsedNextYear
                    }
                }
            }
        }
        return null
    }
}
