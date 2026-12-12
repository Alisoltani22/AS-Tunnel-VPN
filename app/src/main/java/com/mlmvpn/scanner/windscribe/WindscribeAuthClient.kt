package com.mlmvpn.scanner.windscribe

import android.util.Base64
import com.mlmvpn.scanner.openvpn.BYTES_PER_GB
import com.mlmvpn.scanner.quick.NetworkWatch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.Proxy
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

sealed class WindscribeAuthResult {
    data class Success(
        val sessionAuthHash: String,
        val username: String,
        val email: String,
        val isPro: Boolean,
        val quotaBytes: Long,
        val usedBytes: Long,
        val ovpnUser: String,
        val ovpnPass: String
    ) : WindscribeAuthResult()

    data class TwoFactorRequired(val message: String) : WindscribeAuthResult()
    data class Failure(val message: String) : WindscribeAuthResult()
}

/**
 * Direct REST client for Windscribe (`api.windscribe.com`) supporting Username/Email + Password + 2FA
 * and retrieval of OpenVPN tunnel credentials (`/ServerCredentials?type=openvpn`).
 */
object WindscribeAuthClient {
    private const val API_BASE = "https://api.windscribe.com"
    private const val CLIENT_AUTH_SECRET = "952b4412f002315aa50751032fcaab03"

    private fun client(): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(12, TimeUnit.SECONDS)
        NetworkWatch.activeNetwork.value?.socketFactory?.let { sf ->
            runCatching { builder.socketFactory(sf) }
        }
        return builder.build()
    }

    private fun md5Hex(input: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun clientAuthHash(timeSec: Long): String = md5Hex("$CLIENT_AUTH_SECRET$timeSec")

    suspend fun login(
        usernameOrEmail: String,
        password: String,
        twoFaCode: String = "",
        isFa: Boolean = false
    ): WindscribeAuthResult = withContext(Dispatchers.IO) {
        val cleanUser = usernameOrEmail.trim()
        if (cleanUser.isEmpty() || password.isEmpty()) {
            return@withContext WindscribeAuthResult.Failure(
                if (isFa) "نام کاربری/ایمیل و رمز عبور را وارد کنید" else "Enter username/email and password"
            )
        }

        val nowSec = System.currentTimeMillis() / 1000L
        val authHash = clientAuthHash(nowSec)
        val http = client()

        val formBuilder = FormBody.Builder()
            .add("username", cleanUser)
            .add("password", password)
            .add("time", nowSec.toString())
            .add("client_auth_hash", authHash)
            .add("platform", "android")
        if (twoFaCode.isNotBlank()) {
            formBuilder.add("2fa_code", twoFaCode.trim())
        }

        val req = Request.Builder()
            .url("$API_BASE/Session")
            .header("User-Agent", "Windscribe-Android/3.80")
            .post(formBuilder.build())
            .build()

        val bodyText = try {
            http.newCall(req).execute().use { resp ->
                resp.body?.string().orEmpty()
            }
        } catch (t: Exception) {
            return@withContext WindscribeAuthResult.Failure(
                if (isFa) "خطای شبکه هنگام اتصال به Windscribe: ${t.message ?: "Timeout"}"
                else "Network error reaching Windscribe: ${t.message ?: "Timeout"}"
            )
        }

        val json = runCatching { JSONObject(bodyText) }.getOrNull()
            ?: return@withContext WindscribeAuthResult.Failure(
                if (isFa) "پاسخ نامعتبر از سرور Windscribe دریافت شد" else "Invalid response from Windscribe API"
            )

        val errCode = json.optInt("errorCode", 0)
        if (errCode == 1340 || errCode == 1341) {
            return@withContext WindscribeAuthResult.TwoFactorRequired(
                json.optString("errorMessage").ifBlank {
                    if (isFa) "کد تایید دو مرحله‌ای (2FA) مورد نیاز است" else "2FA verification code required"
                }
            )
        }
        if (errCode != 0) {
            return@withContext WindscribeAuthResult.Failure(
                json.optString("errorMessage").ifBlank {
                    if (isFa) "ورود ناموفق بود (کد $errCode)" else "Sign-in failed (code $errCode)"
                }
            )
        }

        val data = json.optJSONObject("data")
            ?: return@withContext WindscribeAuthResult.Failure(
                if (isFa) "اطلاعات نشست در پاسخ Windscribe یافت نشد" else "Missing session payload"
            )

        val sessionHash = data.optString("session_auth_hash", "")
        if (sessionHash.isBlank()) {
            return@withContext WindscribeAuthResult.Failure(
                if (isFa) "توکن نشست Windscribe دریافت نشد" else "Session auth hash missing"
            )
        }

        val resolvedUser = data.optString("username", cleanUser).ifBlank { cleanUser }
        val resolvedEmail = data.optString("email", if ("@" in cleanUser) cleanUser else "").orEmpty()
        val isPro = data.optInt("is_premium", 0) == 1
        val used = data.optLong("traffic_used", 0L).coerceAtLeast(0L)
        val maxTraffic = data.optLong("traffic_max", if (isPro) 0L else 10L * BYTES_PER_GB)
        val quota = if (isPro || maxTraffic <= 0L) 0L else maxTraffic

        // Fetch dedicated OpenVPN tunnel credentials from Windscribe API
        val (ovpnUser, ovpnPass) = fetchOpenVpnCredentials(http, sessionHash) ?: ("" to "")

        WindscribeAuthResult.Success(
            sessionAuthHash = sessionHash,
            username = resolvedUser,
            email = resolvedEmail,
            isPro = isPro,
            quotaBytes = quota,
            usedBytes = used,
            ovpnUser = ovpnUser,
            ovpnPass = ovpnPass
        )
    }

    private fun fetchOpenVpnCredentials(http: OkHttpClient, sessionAuthHash: String): Pair<String, String>? {
        val nowSec = System.currentTimeMillis() / 1000L
        val authHash = clientAuthHash(nowSec)
        val url = "$API_BASE/ServerCredentials?type=openvpn&time=$nowSec&client_auth_hash=$authHash&session_auth_hash=$sessionAuthHash"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Windscribe-Android/3.80")
            .get()
            .build()

        return runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val raw = resp.body?.string().orEmpty()
                val obj = JSONObject(raw)
                val data = obj.optJSONObject("data") ?: return@use null
                val uRaw = data.optString("username", "")
                val pRaw = data.optString("password", "")
                if (uRaw.isBlank() || pRaw.isBlank()) return@use null
                decodeMaybeBase64(uRaw) to decodeMaybeBase64(pRaw)
            }
        }.getOrNull()
    }

    private fun decodeMaybeBase64(value: String): String {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return ""
        return runCatching {
            val decoded = String(Base64.decode(trimmed, Base64.DEFAULT), Charsets.UTF_8).trim()
            if (decoded.isNotEmpty() && decoded.all { it.code in 32..126 }) decoded else trimmed
        }.getOrDefault(trimmed)
    }
}
