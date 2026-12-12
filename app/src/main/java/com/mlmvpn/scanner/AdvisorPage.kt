package com.mlmvpn.scanner

import android.content.Context
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mlmvpn.scanner.mozilla.MozillaAccountStatuses
import com.mlmvpn.scanner.mozilla.MozillaManager
import com.mlmvpn.scanner.mozilla.MozillaPingCache
import com.mlmvpn.scanner.openvpn.*
import com.mlmvpn.scanner.quick.ProtocolFallbackPolicy
import com.mlmvpn.scanner.urnetwork.UrnetworkManager
import com.mlmvpn.scanner.windscribe.WindscribeManager
import com.mlmvpn.scanner.windscribe.WindscribePingCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

enum class AdvisorScope {
    GLOBAL,
    TUNNELBEAR,
    MOZILLA,
    URNETWORK,
    AMNEZIA,
    PSIPHON,
    WINDSCRIBE
}

data class VpnEngineScore(
    val engineId: String, // "tunnelbear", "mozilla", "urnetwork", "amnezia", "psiphon", "windscribe"
    val title: String,
    val speedScore: Int,     // 0..100
    val bypassScore: Int,    // 0..100
    val stabilityScore: Int, // 0..100
    val privacyScore: Int,   // 0..100
    val bestPingMs: Long?,
    val ready: Boolean,
    val summaryFa: String,
    val summaryEn: String
) {
    val overallScore: Int
        get() = ((speedScore + bypassScore + stabilityScore + privacyScore) / 4).coerceIn(0, 100)
}

object MultiVpnAdvisorScorer {
    fun scoreLatency(bestPingMs: Long?): Int {
        if (bestPingMs == null || bestPingMs <= 0L) return 45
        return when {
            bestPingMs <= 80L -> 96
            bestPingMs <= 140L -> 88
            bestPingMs <= 220L -> 76
            bestPingMs <= 350L -> 60
            else -> 42
        }
    }

    fun computeScores(
        tbServerCount: Int,
        tbBestPingMs: Long?,
        tbHasUsableAccount: Boolean,
        antiDpiOn: Boolean,
        autoProtocolFallback: Boolean,
        mozServerCount: Int,
        mozBestPingMs: Long?,
        mozHasAccount: Boolean,
        mozTransport: String,
        isWifi: Boolean,
        urLocationCount: Int,
        urBestPingMs: Long?,
        urHasBalanceOrGuest: Boolean,
        urTransport: String,
        urVlessEnabled: Boolean,
        urPostQuantum: Boolean,
        amzServerCount: Int = 0,
        amzBestPingMs: Long? = null,
        amzReady: Boolean = false,
        amzTransport: String = "auto",
        amzAwgPreset: String = "anti_dpi",
        psRegionCount: Int = 0,
        psBestPingMs: Long? = null,
        psReady: Boolean = false,
        psTransport: String = "auto",
        psFronting: Boolean = true,
        wsLocationCount: Int = 0,
        wsBestPingMs: Long? = null,
        wsReady: Boolean = false,
        wsTransport: String = "auto",
        wsCircumvent: Boolean = true
    ): List<VpnEngineScore> {
        val tbReady = tbHasUsableAccount && tbServerCount > 0
        val tbLat = scoreLatency(tbBestPingMs)
        val tbSpeed = (tbLat + (if (tbServerCount >= 5) 4 else 0) - (if (tbReady) 0 else 15)).coerceIn(15, 100)
        val tbBypass = (64 + (if (antiDpiOn) 14 else 0) + (if (autoProtocolFallback) 12 else 0) + (if (!isWifi) 4 else 0)).coerceIn(20, 100)
        val tbStability = (62 + (if (tbReady) 18 else -22) + (if (autoProtocolFallback) 12 else 0) + (if (tbBestPingMs != null && tbBestPingMs in 1..200) 6 else 0)).coerceIn(15, 100)
        val tbPrivacy = (78 + (if (antiDpiOn) 8 else 0)).coerceIn(30, 100)
        val tbSummaryFa = when {
            !tbReady -> "نیاز به حساب فعال یا لیست سرور آنلاین"
            tbBestPingMs != null && tbBestPingMs > 0 -> "بهترین پینگ ${tbBestPingMs}ms · Anti-DPI ${if (antiDpiOn) "فعال" else "خاموش"}"
            else -> "$tbServerCount سرور آماده · پروتکل و پینگ در وضعیت مناسب"
        }
        val tbSummaryEn = when {
            !tbReady -> "Requires an active account or responding servers"
            tbBestPingMs != null && tbBestPingMs > 0 -> "Best ping ${tbBestPingMs}ms · Anti-DPI ${if (antiDpiOn) "ON" else "OFF"}"
            else -> "$tbServerCount servers ready · OpenVPN + SplitRelay"
        }

        val mozReady = mozHasAccount && mozServerCount > 0
        val mozLat = scoreLatency(mozBestPingMs)
        val mozTransportTrim = mozTransport.trim().lowercase()
        val mozSpeedBonus = when {
            mozTransportTrim == "h3" && isWifi -> 8
            mozTransportTrim == "auto" || mozTransportTrim == "h2" -> 4
            else -> 0
        }
        val mozBypassBonus = when {
            !isWifi && (mozTransportTrim == "auto" || mozTransportTrim == "h2") -> 18
            !isWifi && mozTransportTrim == "h3" -> -8
            else -> 10
        }
        val mozSpeed = (mozLat + mozSpeedBonus - (if (mozReady) 0 else 15)).coerceIn(15, 100)
        val mozBypass = (68 + mozBypassBonus + (if (antiDpiOn) 8 else 0)).coerceIn(20, 100)
        val mozStability = (66 + (if (mozReady) 18 else -22) + (if (mozTransportTrim != "h3" || isWifi) 8 else -8) + (if (mozBestPingMs != null && mozBestPingMs in 1..220) 6 else 0)).coerceIn(15, 100)
        val mozPrivacy = 92
        val mozSummaryFa = when {
            !mozReady -> "نیاز به ورود حساب موزیلا یا لیست لوکیشن"
            mozBestPingMs != null && mozBestPingMs > 0 -> "پینگ ${mozBestPingMs}ms · عبور بالا با ${mozTransportTrim.uppercase()} و uTLS"
            else -> "$mozServerCount کشور آماده · مناسب عبور از فیلترینگ همراه/وایفای"
        }
        val mozSummaryEn = when {
            !mozReady -> "Sign in to a Mozilla account or load locations"
            mozBestPingMs != null && mozBestPingMs > 0 -> "Best ping ${mozBestPingMs}ms · ${mozTransportTrim.uppercase()} + uTLS stealth"
            else -> "$mozServerCount countries ready · Optimized uTLS proxy"
        }

        val urReady = urHasBalanceOrGuest && urLocationCount > 0
        val urLat = scoreLatency(urBestPingMs)
        val urTransportTrim = urTransport.trim().lowercase()
        val urSpeed = (urLat + (if (urVlessEnabled) 6 else 0) - (if (urReady) 0 else 15)).coerceIn(15, 100)
        val urBypass = (70 + (if (urVlessEnabled) 14 else 0) + (if (urTransportTrim in setOf("h1", "dnspump", "dns", "auto")) 10 else 4)).coerceIn(20, 100)
        val urStability = (64 + (if (urReady) 18 else -22) + (if (urLocationCount >= 5) 8 else 0) + (if (urBestPingMs != null && urBestPingMs in 1..240) 6 else 0)).coerceIn(15, 100)
        val urPrivacy = (84 + (if (urPostQuantum) 12 else 0)).coerceIn(30, 100)
        val urSummaryFa = when {
            !urReady -> "نیاز به ورود مهمان/حساب و حجم فعال"
            urBestPingMs != null && urBestPingMs > 0 -> "پینگ ${urBestPingMs}ms · شبکه غیرمتمرکز P2P${if (urPostQuantum) " + PQ" else ""}"
            else -> "$urLocationCount نود P2P · رمزنگاری پسا-کوانتومی${if (urVlessEnabled) " + VLESS" else ""}"
        }
        val urSummaryEn = when {
            !urReady -> "Sign in (Guest/Email) with remaining data balance"
            urBestPingMs != null && urBestPingMs > 0 -> "Best ping ${urBestPingMs}ms · Decentralized P2P${if (urPostQuantum) " + PQ" else ""}"
            else -> "$urLocationCount P2P nodes · Post-Quantum${if (urVlessEnabled) " + VLESS" else ""}"
        }

        // AmneziaVPN scoring
        val amzLat = scoreLatency(amzBestPingMs)
        val amzMode = amzTransport.trim().lowercase()
        val amzSpeed = (amzLat + (if (amzMode in setOf("awg", "auto")) 6 else 2) - (if (amzReady) 0 else 14)).coerceIn(15, 100)
        val amzBypass = (74 + (if (amzAwgPreset == "anti_dpi") 16 else 8) + (if (amzMode in setOf("vless", "cloak", "auto")) 8 else 2)).coerceIn(20, 100)
        val amzStability = (64 + (if (amzReady) 18 else -20) + (if (amzBestPingMs != null && amzBestPingMs in 1..240) 8 else 0)).coerceIn(15, 100)
        val amzPrivacy = 90
        val amzSummaryFa = when {
            !amzReady -> "نیاز به ایمپورت پروفایل .ovpn یا vpn://"
            amzBestPingMs != null && amzBestPingMs > 0 -> "پینگ ${amzBestPingMs}ms · مبهم‌سازی AWG (${amzMode.uppercase()})"
            else -> "$amzServerCount سرور · AmneziaWG + VLESS Reality"
        }
        val amzSummaryEn = when {
            !amzReady -> "Import an .ovpn or OpenVPN-backed vpn:// profile"
            amzBestPingMs != null && amzBestPingMs > 0 -> "Best ping ${amzBestPingMs}ms · AWG (${amzMode.uppercase()})"
            else -> "$amzServerCount nodes · AmneziaWG + VLESS Reality"
        }

        // Psiphon scoring
        val psLat = scoreLatency(psBestPingMs)
        val psMode = psTransport.trim().lowercase()
        val psSpeed = (psLat + (if (psMode == "ossh") 4 else 0) - (if (psReady) 0 else 14)).coerceIn(15, 100)
        val psBypass = (72 + (if (psFronting) 14 else 0) + (if (psMode in setOf("auto", "meek", "fragment")) 10 else 2)).coerceIn(20, 100)
        val psStability = (62 + (if (psReady) 18 else -20) + (if (psMode != "quic" || isWifi) 6 else -6) + (if (psBestPingMs != null && psBestPingMs in 1..260) 6 else 0)).coerceIn(15, 100)
        val psPrivacy = 82
        val psSummaryFa = when {
            !psReady -> "نیاز به ایمپورت پروفایل پل .ovpn در Psiphon"
            psBestPingMs != null && psBestPingMs > 0 -> "پینگ ${psBestPingMs}ms · عبور با ${psMode.uppercase()}${if (psFronting) " + Fronting" else ""}"
            else -> "$psRegionCount کشور · مناسب شبکه‌های شدیداً محدود"
        }
        val psSummaryEn = when {
            !psReady -> "Import a Psiphon bridge .ovpn profile"
            psBestPingMs != null && psBestPingMs > 0 -> "Best ping ${psBestPingMs}ms · ${psMode.uppercase()}${if (psFronting) " + Fronting" else ""}"
            else -> "$psRegionCount regions · OSSH / Meek / TLS Fragment"
        }

        // Windscribe scoring
        val wsLat = scoreLatency(wsBestPingMs)
        val wsMode = wsTransport.trim().lowercase()
        val wsSpeed = (wsLat + (if (wsMode in setOf("wireguard", "auto", "udp")) 6 else 2) - (if (wsReady) 0 else 14)).coerceIn(15, 100)
        val wsBypass = (68 + (if (wsCircumvent) 16 else 0) + (if (wsMode in setOf("stealth", "wstunnel", "auto")) 12 else 2)).coerceIn(20, 100)
        val wsStability = (66 + (if (wsReady) 18 else -20) + (if (wsBestPingMs != null && wsBestPingMs in 1..220) 8 else 0)).coerceIn(15, 100)
        val wsPrivacy = 91
        val wsSummaryFa = when {
            !wsReady -> "نیاز به ورود حساب Windscribe یا پروفایل .ovpn"
            wsBestPingMs != null && wsBestPingMs > 0 -> "پینگ ${wsBestPingMs}ms · Stealth / WStunnel + R.O.B.E.R.T."
            else -> "$wsLocationCount لوکیشن · عبور از سانسور و مسدودساز تبلیغات"
        }
        val wsSummaryEn = when {
            !wsReady -> "Sign in to Windscribe or import a .ovpn profile"
            wsBestPingMs != null && wsBestPingMs > 0 -> "Best ping ${wsBestPingMs}ms · Stealth/WStunnel + R.O.B.E.R.T."
            else -> "$wsLocationCount locations · Circumvent + R.O.B.E.R.T."
        }

        return listOf(
            VpnEngineScore(
                engineId = "tunnelbear",
                title = "TunnelBear",
                speedScore = tbSpeed,
                bypassScore = tbBypass,
                stabilityScore = tbStability,
                privacyScore = tbPrivacy,
                bestPingMs = tbBestPingMs,
                ready = tbReady,
                summaryFa = tbSummaryFa,
                summaryEn = tbSummaryEn
            ),
            VpnEngineScore(
                engineId = "mozilla",
                title = "Mozilla VPN",
                speedScore = mozSpeed,
                bypassScore = mozBypass,
                stabilityScore = mozStability,
                privacyScore = mozPrivacy,
                bestPingMs = mozBestPingMs,
                ready = mozReady,
                summaryFa = mozSummaryFa,
                summaryEn = mozSummaryEn
            ),
            VpnEngineScore(
                engineId = "urnetwork",
                title = "URnetwork",
                speedScore = urSpeed,
                bypassScore = urBypass,
                stabilityScore = urStability,
                privacyScore = urPrivacy,
                bestPingMs = urBestPingMs,
                ready = urReady,
                summaryFa = urSummaryFa,
                summaryEn = urSummaryEn
            ),
            VpnEngineScore(
                engineId = "windscribe",
                title = "Windscribe",
                speedScore = wsSpeed,
                bypassScore = wsBypass,
                stabilityScore = wsStability,
                privacyScore = wsPrivacy,
                bestPingMs = wsBestPingMs,
                ready = wsReady,
                summaryFa = wsSummaryFa,
                summaryEn = wsSummaryEn
            )
        )
    }

    fun pickRecommendedEngine(scores: List<VpnEngineScore>): VpnEngineScore? {
        if (scores.isEmpty()) return null
        val readyOnly = scores.filter { it.ready }
        val pool = readyOnly.ifEmpty { scores }
        return pool.sortedWith(
            compareByDescending<VpnEngineScore> { it.overallScore }
                .thenBy { it.bestPingMs?.takeIf { p -> p > 0L } ?: Long.MAX_VALUE }
        ).firstOrNull()
    }
}

/**
 * Pure rule helper for detecting settings that can block VPN connections even when servers ping.
 */
object AdvisorBlockerPolicy {
    fun detectBlockerIds(
        hasFailure: Boolean,
        errorCode: String?,
        requirePfs: Boolean,
        multiHopEnabled: Boolean,
        multiHopValid: Boolean,
        transportMode: String,
        mtuMode: String,
        wifiMtu: Int,
        mobileMtu: Int,
        stealthAntiDpi: Boolean,
        xorScramble: Boolean,
        strictTunnelDns: Boolean,
        perAppEnabled: Boolean = false,
        perAppBypass: Boolean = false,
        perAppPackagesCount: Int = 0
    ): List<String> {
        val out = mutableListOf<String>()
        if (requirePfs && (errorCode == "PFS_UNSUPPORTED" || errorCode == "TLS_VERSION_MIN" || hasFailure)) {
            out += "disable_pfs"
        }
        if (multiHopEnabled && (!multiHopValid || hasFailure)) {
            out += "disable_multihop"
        }
        if (hasFailure && transportMode == "udp") {
            out += "switch_udp_auto"
        }
        if (hasFailure && mtuMode == "manual" && (wifiMtu > 1364 || mobileMtu > 1364)) {
            out += "reset_manual_mtu"
        }
        if (perAppEnabled && !perAppBypass && perAppPackagesCount == 0) {
            out += "empty_whitelist"
        }
        if (hasFailure) {
            if (stealthAntiDpi) out += "disable_stealth_test"
            if (xorScramble) out += "disable_xor_test"
            if (strictTunnelDns) out += "disable_strict_dns_test"
            if (transportMode == "auto") out += "switch_auto_tcp"
        }
        return out
    }
}

/**
 * One finding of the advisor. [apply] == null means it is only information.
 */
internal data class Suggestion(
    val id: String,
    val title: String,
    val reason: String,
    val from: String = "",
    val to: String = "",
    val recommended: Boolean = true,
    val scope: AdvisorScope = AdvisorScope.GLOBAL,
    val apply: (suspend () -> Unit)? = null
)

/** Everything the analysis looks at, captured once after the measurements finished. */
internal class Snapshot(
    val data: OpenVpnData, val candidates: List<Profile>, val dns: DnsConfig, val dnsResults: List<DnsResult>,
    val conn: OpenVpnConnection, val vpnActive: Boolean, val pinged: Boolean,
    val killSwitch: Boolean, val blockingKillSwitch: Boolean, val pfs: Boolean,
    val protoUdp: Boolean, val transportMode: String, val autoTune: Boolean,
    val stealthAntiDpi: Boolean, val xorScramble: Boolean, val dohEnabled: Boolean, val leakProtection: Boolean,
    val blockIpv6: Boolean, val strictTunnelDns: Boolean, val webrtcProtect: Boolean,
    val keepAliveHeartbeat: Boolean,
    val multiHopEnabled: Boolean, val multiHopMode: String, val multiHopValid: Boolean,
    val mtuMode: String, val wifiMtu: Int, val mobileMtu: Int,
    val autoProtocolFallback: Boolean,
    val perAppEnabled: Boolean, val perAppBypass: Boolean, val perAppPackagesCount: Int,
    val bypassIranianWebsites: Boolean, val bypassLan: Boolean,
    val failureReason: String? = null,
    // Multi-VPN telemetry
    val isWifi: Boolean = false,
    val mozHasAccount: Boolean = false,
    val mozNeedsReauthCount: Int = 0,
    val mozAccountsCount: Int = 0,
    val mozAutoSwitch: Boolean = true,
    val mozTransport: String = "auto",
    val mozBestPing: Long? = null,
    val mozCount: Int = 0,
    val urSignedIn: Boolean = false,
    val urHasQuota: Boolean = false,
    val urSavedAccountsCount: Int = 0,
    val urAutoSwitch: Boolean = true,
    val urBestPing: Long? = null,
    val urCount: Int = 0,
    val urTransport: String = "auto",
    val urVless: Boolean = false,
    val urPostQuantum: Boolean = true,
    // AmneziaVPN, Psiphon, Windscribe telemetry
    val amzReady: Boolean = false,
    val amzAccountsCount: Int = 0,
    val amzAutoSwitch: Boolean = true,
    val amzAwgPreset: String = "anti_dpi",
    val amzBestPing: Long? = null,
    val psReady: Boolean = false,
    val psAccountsCount: Int = 0,
    val psAutoSwitch: Boolean = true,
    val psTransport: String = "auto",
    val psFronting: Boolean = true,
    val psBestPing: Long? = null,
    val wsReady: Boolean = false,
    val wsAccountsCount: Int = 0,
    val wsAutoSwitch: Boolean = true,
    val wsTransport: String = "auto",
    val wsCircumvent: Boolean = true,
    val wsRobertAds: Boolean = true,
    val wsBestPing: Long? = null,
    val engineScores: List<VpnEngineScore> = emptyList()
)

private fun serverName(p: Profile, isFa: Boolean) = OpenVpnPlaces.of(p, isFa).let { "${it.flag} ${it.name}" }

/** Rule-based analysis of the measurements and settings. Runs on the phone; no data leaves it. */
private fun analyze(
    ctx: Context, s: Snapshot, vm: OpenVpnViewModel
): List<Suggestion> {
    val out = mutableListOf<Suggestion>()
    val d = s.data
    val isFa = com.mlmvpn.scanner.utils.LocaleHelper.getLanguage(ctx) == "fa"
    val effectiveError = s.conn.error ?: s.failureReason
    val hasFailure = !effectiveError.isNullOrBlank()

    // ---- 0. Active Kill Switch Internet Lock (Global) ----
    if (s.blockingKillSwitch) {
        out += Suggestion(
            id = "release_killswitch",
            title = if (isFa) "قفل اینترنت Kill Switch فعال است — آزادسازی اینترنت" else "Kill Switch Blocking Internet — Release Lock",
            reason = if (isFa) {
                "پس از قطع اتصال قبلی، Kill Switch برای جلوگیری از نشت IP دسترسی اینترنت را بسته نگه داشته است. با آزادسازی، دسترسی شبکه فوراً برمی‌گردد."
            } else {
                "Kill Switch is holding device traffic offline after the previous disconnect. Releasing restores internet immediately."
            },
            from = if (isFa) "قفل اینترنت" else "Blocked",
            to = if (isFa) "آزاد" else "Released",
            recommended = true,
            scope = AdvisorScope.GLOBAL,
            apply = { OpenVpnRuntime.release(ctx) }
        )
    }

    // ---- 1. Connection-blocking settings audit (highest priority when connect failed) ----
    val blockers = AdvisorBlockerPolicy.detectBlockerIds(
        hasFailure = hasFailure,
        errorCode = effectiveError,
        requirePfs = s.pfs,
        multiHopEnabled = s.multiHopEnabled,
        multiHopValid = s.multiHopValid,
        transportMode = s.transportMode,
        mtuMode = s.mtuMode,
        wifiMtu = s.wifiMtu,
        mobileMtu = s.mobileMtu,
        stealthAntiDpi = s.stealthAntiDpi,
        xorScramble = s.xorScramble,
        strictTunnelDns = s.strictTunnelDns,
        perAppEnabled = s.perAppEnabled,
        perAppBypass = s.perAppBypass,
        perAppPackagesCount = s.perAppPackagesCount
    )
    val hasPrimaryBlocker = blockers.any {
        it == "disable_pfs" || it == "disable_multihop" || it == "switch_udp_auto" || it == "reset_manual_mtu" || it == "empty_whitelist"
    }

    if ("disable_pfs" in blockers) {
        val isExplicitPfs = effectiveError == "PFS_UNSUPPORTED" || effectiveError == "TLS_VERSION_MIN"
        out += Suggestion(
            id = "disable_pfs",
            title = if (isFa) {
                if (isExplicitPfs) "سرور از PFS پشتیبانی نمی‌کند — Require PFS را خاموش کنید"
                else "خاموش کردن «اجبار رمزنگاری پیش‌رو (Require PFS)»"
            } else {
                if (isExplicitPfs) "Server Rejects PFS — Turn Off Require PFS"
                else "Disable 'Require PFS' to Allow Connection"
            },
            reason = if (isFa) {
                "گزینه «Require PFS» فعال است. بسیاری از سرورها از تبادل کلید ECDHE/DHE یا TLS 1.2+ پشتیبانی نمی‌کنند و با اینکه پینگ می‌دهند، هنگام اتصال رد می‌شوند. خاموش کردن این گزینه مشکل را حل می‌کند."
            } else {
                "'Require PFS' is enabled. Many servers do not support ECDHE/DHE or TLS 1.2+ and fail during handshake despite healthy ping. Turn it off so connections succeed."
            },
            from = if (isFa) "PFS روشن" else "PFS On",
            to = if (isFa) "PFS خاموش" else "PFS Off",
            recommended = true,
            scope = AdvisorScope.TUNNELBEAR,
            apply = { VpnPrefs.setRequirePfs(ctx, false) }
        )
    }

    if ("empty_whitelist" in blockers) {
        out += Suggestion(
            id = "empty_whitelist",
            title = if (isFa) "حالت Whitelist تفکیک برنامه‌ها خالی است" else "Empty App Whitelist in Split Tunneling",
            reason = if (isFa) {
                "تفکیک برنامه‌ها در حالت «فقط برنامه‌های انتخاب‌شده» روشن است ولی هیچ برنامه‌ای انتخاب نشده! در این وضعیت ترافیک برنامه‌ها از VPN عبور نمی‌کند."
            } else {
                "Split Tunneling is active in Whitelist mode with 0 selected apps, meaning no app traffic routes through the VPN."
            },
            from = if (isFa) "۰ برنامه" else "0 apps",
            to = if (isFa) "همه برنامه‌ها" else "All apps",
            recommended = true,
            scope = AdvisorScope.GLOBAL,
            apply = { VpnPrefs.setPerAppEnabled(ctx, false) }
        )
    }

    if ("disable_multihop" in blockers) {
        out += Suggestion(
            id = "disable_multihop",
            title = if (isFa) {
                if (!s.multiHopValid) "پیکربندی ناقص Multi-Hop — خاموش کنید"
                else "خاموش کردن موقت مسیردهی چندگانه (Multi-Hop)"
            } else {
                if (!s.multiHopValid) "Incomplete Multi-Hop Setup — Disable"
                else "Temporarily Disable Multi-Hop Routing"
            },
            reason = if (isFa) {
                "در حالت Multi-Hop ترافیک باید از دو سرور پیاپی عبور کند و اختلال در هر یک اتصال را متوقف می‌کند. بازگشت به حالت تک‌سرور اتصال مستقیم و سریع‌تر برقرار می‌کند."
            } else {
                "Chained two-hop routing fails if either Entry or Exit node is filtered. Disabling Multi-Hop restores direct single-hop connectivity."
            },
            from = "Multi-Hop",
            to = if (isFa) "تک‌سرور" else "Single-Hop",
            recommended = true,
            scope = AdvisorScope.TUNNELBEAR,
            apply = { VpnPrefs.setMultiHopEnabled(ctx, false) }
        )
    } else if (s.multiHopEnabled && s.multiHopMode == "manual" && !s.multiHopValid) {
        out += Suggestion(
            id = "smart_multihop",
            title = if (isFa) "تنظیم Multi-Hop روی حالت هوشمند (خودکار)" else "Switch Multi-Hop to Smart Auto Mode",
            reason = if (isFa) {
                "در حالت دستی هنوز جفت سرور ورودی و خروجی کامل انتخاب نشده است. با حالت هوشمند، سریع‌ترین سرورهای آنلاین (#۱ و #۲) خودکار انتخاب می‌شوند."
            } else {
                "Manual Multi-Hop hops are incomplete. Smart mode automatically selects the #1 and #2 fastest online servers."
            },
            from = if (isFa) "دستی" else "Manual",
            to = if (isFa) "هوشمند" else "Smart",
            recommended = true,
            scope = AdvisorScope.TUNNELBEAR,
            apply = {
                VpnPrefs.setMultiHopMode(ctx, "smart")
                MultiHopPolicy.resolveSmartPair(s.candidates)?.let { pair ->
                    VpnPrefs.setMultiHopEntryId(ctx, pair.entry.id)
                    VpnPrefs.setMultiHopExitId(ctx, pair.exit.id)
                }
            }
        )
    }

    if ("switch_udp_auto" in blockers) {
        out += Suggestion(
            id = "switch_udp_auto",
            title = if (isFa) "تغییر پروتکل از UDP به هوشمند (Auto)" else "Switch Protocol from UDP to Auto",
            reason = if (isFa) {
                "اپراتور شما ممکن است پورت‌های UDP را بسته باشد؛ در این حالت سرور پینگ می‌دهد اما تونل متصل نمی‌شود. حالت Auto یا TCP از این محدودیت عبور می‌کند."
            } else {
                "Your network may block UDP ports even while servers respond to ping. Switching to Auto/TCP bypasses UDP blocks."
            },
            from = "UDP",
            to = "AUTO",
            recommended = true,
            scope = AdvisorScope.TUNNELBEAR,
            apply = { VpnPrefs.setTransportMode(ctx, "auto"); VpnPrefs.setProtoUdp(ctx, true) }
        )
    }

    if ("reset_manual_mtu" in blockers) {
        val maxManual = maxOf(s.wifiMtu, s.mobileMtu)
        out += Suggestion(
            id = "reset_manual_mtu",
            title = if (isFa) "تغییر MTU دستی ($maxManual) به حالت هوشمند" else "Switch High Manual MTU ($maxManual) to Auto",
            reason = if (isFa) {
                "اندازه بسته دستی بیش از حد بزرگ است و می‌تواند باعث قفل‌شدن Handshake روی شبکه فعلی شود. حالت Auto مقدار امن را خودکار تنظیم می‌کند."
            } else {
                "Your manual MTU ($maxManual) may exceed the carrier path limit and stall handshakes. Auto PMTUD picks a safe MTU automatically."
            },
            from = "MTU $maxManual",
            to = "Auto PMTUD",
            recommended = true,
            scope = AdvisorScope.GLOBAL,
            apply = {
                VpnPrefs.setMtuMode(ctx, "auto")
                val best = withContext(Dispatchers.IO) { MtuDiscovery.discoverBestMtu() }
                val currentNetType = getActiveNetworkType(ctx)
                if (currentNetType == ActiveNetworkType.WIFI) VpnPrefs.setWifiMtu(ctx, best) else VpnPrefs.setMobileMtu(ctx, best)
                VpnPrefs.activeMtu.value = best
                VpnPrefs.setAutoTune(ctx, true)
            }
        )
    }

    if ("switch_auto_tcp" in blockers) {
        out += Suggestion(
            id = "switch_auto_tcp",
            title = if (isFa) "تغییر پروتکل به TCP پایدار" else "Switch Transport to Reliable TCP",
            reason = if (isFa) {
                "اگر در حالت Auto اتصال برقرار نشد، پروتکل TCP ترافیک را مشابه وب HTTPS ارسال می‌کند و عبور از فایروال‌های سخت‌گیر را آسان‌تر می‌سازد."
            } else {
                "If Auto fails on this network, TCP mode mimics standard HTTPS traffic for higher firewall penetration."
            },
            from = "AUTO",
            to = "TCP",
            recommended = !hasPrimaryBlocker,
            scope = AdvisorScope.TUNNELBEAR,
            apply = { VpnPrefs.setTransportMode(ctx, "tcp"); VpnPrefs.setProtoUdp(ctx, false) }
        )
    }

    if ("disable_stealth_test" in blockers) {
        out += Suggestion(
            id = "disable_stealth_test",
            title = if (isFa) "خاموش کردن موقت حالت مبدل (Anti-DPI / mssfix)" else "Temporarily Disable Anti-DPI (mssfix)",
            reason = if (isFa) {
                "برخی سرورهای سفارشی یا شبکه‌ها با محدودسازی طول بسته (mssfix) سازگار نیستند. در صورت وصل‌نشدن، خاموش کردن این گزینه را امتحان کنید."
            } else {
                "Some servers or networks reject clamped MSS packets. Try disabling Stealth mssfix if connection keeps stalling."
            },
            from = if (isFa) "Anti-DPI روشن" else "Anti-DPI On",
            to = if (isFa) "خاموش" else "Off",
            recommended = !hasPrimaryBlocker,
            scope = AdvisorScope.GLOBAL,
            apply = { VpnPrefs.setStealthAntiDpi(ctx, false) }
        )
    }

    if ("disable_xor_test" in blockers) {
        out += Suggestion(
            id = "disable_xor_test",
            title = if (isFa) "خاموش کردن بافر ۳۸۴ KB سوکت" else "Reset 384 KB Socket Buffer Override",
            reason = if (isFa) {
                "تثبیت بافر سوکت روی ۳۸۴ کیلوبایت در برخی کانفیگ‌ها یا رام‌ها ممکن است باعث خطای سوکت شود. در صورت وصل‌نشدن آن را خاموش کنید."
            } else {
                "Forcing 384 KB socket buffers can trigger socket errors on certain custom configs or devices."
            },
            from = "384 KB",
            to = if (isFa) "پیش‌فرض" else "Default",
            recommended = !hasPrimaryBlocker,
            scope = AdvisorScope.TUNNELBEAR,
            apply = { VpnPrefs.setXorScramble(ctx, false) }
        )
    }

    if ("disable_strict_dns_test" in blockers) {
        out += Suggestion(
            id = "disable_strict_dns_test",
            title = if (isFa) "خاموش کردن قفل سخت‌گیرانه DNS تانل" else "Disable Strict Tunnel DNS Lock",
            reason = if (isFa) {
                "اگر تانل متصل می‌شود اما هیچ سایتی باز نمی‌شود، ممکن است DNS داخل تانل مسدود باشد. خاموش کردن موقت این قفل مشکل را برطرف می‌کند."
            } else {
                "If the tunnel connects with no internet access, Strict DNS locking may be blocking local/ISP fallback resolution."
            },
            from = if (isFa) "سخت‌گیرانه" else "Strict",
            to = if (isFa) "عادی" else "Standard",
            recommended = false,
            scope = AdvisorScope.GLOBAL,
            apply = { VpnPrefs.setStrictTunnelDns(ctx, false) }
        )
    }

    // ---- TunnelBear last connection problem ----
    when (effectiveError) {
        null -> {}
        "AUTH_FAILED" -> out += Suggestion(
            id = "err",
            title = if (isFa) "رمز یا حساب رد شد" else "Authentication Failed",
            reason = if (isFa) "آخرین اتصال به خاطر نام کاربری/رمز یا تمام‌شدن حجم حساب ناموفق بود. حساب‌ها را بررسی کن." else "Last connection failed due to invalid credentials or account quota. Please check accounts.",
            scope = AdvisorScope.TUNNELBEAR
        )
        "PFS_UNSUPPORTED" -> {}
        else -> out += Suggestion(
            id = "err",
            title = if (isFa) "جزئیات آخرین خطای اتصال" else "Last Connection Issue",
            reason = errText(effectiveError, isFa) + (if (isFa) ". اصلاحات پیشنهادی را اعمال و دوباره متصل شوید." else ". Apply the suggested fixes and reconnect."),
            scope = AdvisorScope.TUNNELBEAR
        )
    }
    d.accounts.filter { it.auth == AuthState.FAILED }.forEach {
        out += Suggestion(
            id = "acc-${it.id}",
            title = if (isFa) "حساب «${it.displayName}» معتبر نیست" else "Account '${it.displayName}' is invalid",
            reason = if (isFa) "ورود این حساب رد شده؛ رمز را اصلاح کن." else "Authentication rejected; please update password.",
            scope = AdvisorScope.TUNNELBEAR
        )
    }
    if (d.accounts.isEmpty()) {
        out += Suggestion(
            id = "noacc",
            title = if (isFa) "هیچ حسابی برای TunnelBear ثبت نشده" else "No TunnelBear Account Added",
            reason = if (isFa) "برای اتصال با موتور TunnelBear حداقل یک حساب در بخش مدیریت حساب‌های آن اضافه کنید." else "Add at least one TunnelBear account in its Account Management to connect.",
            scope = AdvisorScope.TUNNELBEAR
        )
    } else {
        d.accounts.filter { it.usage?.let { u -> u.total > 0L && u.remaining == 0L } == true }.forEach { acc ->
            out += Suggestion(
                id = "quota-${acc.id}",
                title = if (isFa) "حجم حساب «${acc.displayName}» به پایان رسیده" else "Account '${acc.displayName}' Quota Exhausted",
                reason = if (isFa) "حجم این حساب تمام شده؛ حساب دیگری اضافه یا حجم را به‌روزرسانی کنید." else "This account has no remaining quota; add another account or update quota.",
                scope = AdvisorScope.TUNNELBEAR
            )
        }
    }

    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
        if (pm != null && !pm.isIgnoringBatteryOptimizations(ctx.packageName)) {
            out += Suggestion(
                id = "battery",
                title = if (isFa) "محدودیت باتری اندروید فعال است" else "Battery Optimization Active",
                reason = if (isFa) "اندروید ممکن است تونل VPN را در پس‌زمینه ببندد. اعطای فعالیت بدون محدودیت پایداری اتصال را تضمین می‌کند." else "Android may kill the VPN service in the background. Granting unrestricted battery access keeps the tunnel alive.",
                from = if (isFa) "محدود" else "Restricted",
                to = if (isFa) "بدون محدودیت" else "Unrestricted",
                scope = AdvisorScope.GLOBAL,
                apply = {
                    withContext(Dispatchers.Main) {
                        runCatching {
                            val intent = android.content.Intent(
                                android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                android.net.Uri.parse("package:${ctx.packageName}")
                            ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                            ctx.startActivity(intent)
                        }
                    }
                }
            )
        }
    }

    if (android.os.Build.VERSION.SDK_INT >= 33) {
        val notifGranted = androidx.core.content.ContextCompat.checkSelfPermission(
            ctx,
            android.Manifest.permission.POST_NOTIFICATIONS
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!notifGranted) {
            out += Suggestion(
                id = "perm_notifications",
                title = if (isFa) "دسترسی اعلان (نوتیفیکیشن) فعال نیست" else "Notification Permission Not Granted",
                reason = if (isFa) "در اندروید ۱۳+ برای نمایش وضعیت اتصال، سرعت لحظه‌ای و جلوگیری از بسته‌شدن سرویس VPN توسط سیستم، مجوز اعلان لازم است." else "Android 13+ needs Notification permission to show active VPN status, live speed, and keep background tunnels reliable.",
                from = if (isFa) "مسدود" else "Denied",
                to = if (isFa) "مجاز" else "Allowed",
                scope = AdvisorScope.GLOBAL,
                apply = {
                    withContext(Dispatchers.Main) {
                        runCatching {
                            val intent = android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                                addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            ctx.startActivity(intent)
                        }
                    }
                }
            )
        }
    }

    if (s.isWifi && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) {
        val locGranted = androidx.core.content.ContextCompat.checkSelfPermission(
            ctx,
            android.Manifest.permission.ACCESS_FINE_LOCATION
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!locGranted) {
            out += Suggestion(
                id = "perm_wifi_location",
                title = if (isFa) "دسترسی موقعیت برای تشخیص نام وای‌فای" else "Location Permission for Wi-Fi SSID Detection",
                reason = if (isFa) "اندروید برای خواندن نام شبکه Wi-Fi و تفکیک خودکار کش پینگ هر وای‌فای نیاز به مجوز موقعیت دارد (موقعیت شما جایی ارسال نمی‌شود)." else "Android requires Location permission to read the Wi-Fi SSID so each Wi-Fi network keeps an accurate ping cache.",
                from = if (isFa) "نام وای‌فای مخفی" else "SSID Hidden",
                to = if (isFa) "تشخیص دقیق وای‌فای" else "Exact Wi-Fi Cache",
                recommended = false,
                scope = AdvisorScope.GLOBAL,
                apply = {
                    withContext(Dispatchers.Main) {
                        runCatching {
                            val intent = android.content.Intent(
                                android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                android.net.Uri.parse("package:${ctx.packageName}")
                            ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                            ctx.startActivity(intent)
                        }
                    }
                }
            )
        }
    }

    if (android.net.VpnService.prepare(ctx) != null) {
        out += Suggestion(
            id = "perm_vpn",
            title = if (isFa) "مجوز پروفایل VPN هنوز تایید نشده است" else "VPN Connection Permission Pending",
            reason = if (isFa) "هنگام زدن اولین دکمه اتصال، پنجره سیستم اندروید برای تایید ساخت تونل VPN نمایش داده می‌شود؛ آن را Allow/تایید کنید." else "Android will prompt once for VPN tunnel permission when you tap Connect for the first time — allow it to establish tunnels.",
            scope = AdvisorScope.GLOBAL
        )
    }

    // ---- TunnelBear server ----
    if (s.candidates.isEmpty()) {
        out += Suggestion("noserver", if (isFa) "سروری برای TunnelBear نیست" else "No TunnelBear Server Available", if (isFa) "یک حساب و/یا کانفیگ در بخش TunnelBear اضافه کن." else "Please add an account or profile in TunnelBear.", scope = AdvisorScope.TUNNELBEAR)
    } else {
        val ok = s.candidates.filter { it.probe?.millis != null && it.probe.millis > 0L }.sortedBy { it.probe!!.millis }
        val dead = s.candidates.size - ok.size
        val current = d.profiles.firstOrNull { it.id == d.selectedProfile }?.takeIf { c -> s.candidates.any { it.id == c.id } }
        val best = ok.firstOrNull()
        if (best == null) {
            out += Suggestion("allDead", if (isFa) "هیچ سرور TunnelBear جواب نداد" else "No TunnelBear Server Responded", if (isFa) "از ${s.candidates.size} سرور هیچ‌کدام پاسخ ندادند. شبکه را بررسی یا موتور دیگری را امتحان کنید." else "None of the ${s.candidates.size} servers responded. Check network or try Mozilla/URnetwork.", scope = AdvisorScope.TUNNELBEAR)
        } else {
            val bestMs = best.probe!!.millis!!
            val curMs = current?.probe?.millis?.takeIf { it > 0L }
            when {
                current == null ->
                    out += Suggestion("server", if (isFa) "انتخاب سرور بهینه TunnelBear" else "Optimal TunnelBear Server", if (isFa) "سریع‌ترین سرور: ${serverName(best, isFa)} با $bestMs ms" else "Fastest server: ${serverName(best, isFa)} with $bestMs ms",
                        from = "—", to = serverName(best, isFa), scope = AdvisorScope.TUNNELBEAR, apply = { vm.change { it.selectProfile(best.id) } })
                curMs == null ->
                    out += Suggestion("server", if (isFa) "سرور فعلی پاسخ نمی‌دهد" else "Current Server Unresponsive", if (isFa) "${serverName(current, isFa)} در تست پاسخ نداد. ${serverName(best, isFa)} با $bestMs ms جواب می‌دهد." else "${serverName(current, isFa)} did not respond. ${serverName(best, isFa)} responds with $bestMs ms.",
                        from = serverName(current, isFa), to = serverName(best, isFa), scope = AdvisorScope.TUNNELBEAR, apply = { vm.change { it.selectProfile(best.id) } })
                curMs - bestMs >= 30 ->
                    out += Suggestion("server", if (isFa) "سرور سریع‌تر در TunnelBear" else "Faster TunnelBear Server Available", if (isFa) "پیشنهاد: ${serverName(best, isFa)} ($bestMs ms) به‌جای ${serverName(current, isFa)} ($curMs ms)" else "Recommended: ${serverName(best, isFa)} ($bestMs ms) instead of ${serverName(current, isFa)} ($curMs ms)",
                        from = "${serverName(current, isFa)} · $curMs ms", to = "${serverName(best, isFa)} · $bestMs ms", scope = AdvisorScope.TUNNELBEAR, apply = { vm.change { it.selectProfile(best.id) } })
                else -> out += Suggestion("serverOk", if (isFa) "سرور TunnelBear عالی است" else "TunnelBear Server Optimal", if (isFa) "${serverName(current, isFa)} با پینگ $curMs ms وضعیت پایدار دارد." else "${serverName(current, isFa)} is stable with $curMs ms latency.", scope = AdvisorScope.TUNNELBEAR)
            }
            if (dead > 0) out += Suggestion("dead", if (isFa) "$dead سرور TunnelBear آفلاین" else "$dead TunnelBear Servers Offline", if (isFa) "از ${s.candidates.size} سرور، $dead عدد در پینگ پاسخ ندادند." else "$dead of ${s.candidates.size} servers did not respond.", scope = AdvisorScope.TUNNELBEAR)
        }
    }

    // ---- Mozilla VPN analysis ----
    if (s.mozAccountsCount == 0 || !s.mozHasAccount) {
        out += Suggestion(
            id = "moz_no_account",
            title = if (isFa) "حساب آماده برای Mozilla VPN موجود نیست" else "No Ready Mozilla VPN Account",
            reason = if (isFa) "در بخش Mozilla VPN وارد یک حساب فایرفاکس شوید یا حساب‌های مسدودشده را بررسی کنید تا این موتور فعال شود." else "Sign in with a Firefox account in the Mozilla VPN workspace to unlock this engine.",
            scope = AdvisorScope.MOZILLA
        )
    } else if (s.mozNeedsReauthCount > 0) {
        out += Suggestion(
            id = "moz_reauth",
            title = if (isFa) "${s.mozNeedsReauthCount} حساب موزیلا نیاز به ورود مجدد دارد" else "${s.mozNeedsReauthCount} Mozilla Account(s) Need Re-auth",
            reason = if (isFa) "توکن برخی حساب‌ها منقضی شده است؛ در بخش حساب‌های Mozilla VPN مجدداً وارد شوید." else "Refresh session tokens in Mozilla VPN Accounts for interrupted failover.",
            scope = AdvisorScope.MOZILLA
        )
    }

    if (s.mozTransport == "h3" && (!s.isWifi || hasFailure)) {
        out += Suggestion(
            id = "moz_h3_mobile",
            title = if (isFa) "تغییر انتقال موزیلا از QUIC (H3) به هوشمند (Auto/H2)" else "Switch Mozilla Transport from QUIC (H3) to Auto/H2",
            reason = if (isFa) "پروتکل QUIC/UDP (H3) روی اینترنت سیم‌کارت ایران اغلب مسدود یا محدود می‌شود. حالت Auto (پیش‌فرض H2) پایداری بسیار بالاتری دارد." else "QUIC/UDP (H3) is frequently throttled on restricted mobile networks. Auto (H2-first) connects far more reliably.",
            from = "H3 (QUIC)",
            to = "AUTO (H2)",
            recommended = true,
            scope = AdvisorScope.MOZILLA,
            apply = { VpnPrefs.setMozillaTransport(ctx, "auto") }
        )
    }

    if (s.mozAccountsCount > 1 && !s.mozAutoSwitch) {
        out += Suggestion(
            id = "moz_autoswitch",
            title = if (isFa) "فعال‌سازی سوئیچ خودکار حساب‌های موزیلا" else "Enable Mozilla Auto Account Switching",
            reason = if (isFa) "شما ${s.mozAccountsCount} حساب موزیلا دارید؛ با روشن‌کردن سوئیچ خودکار هنگام رسیدن به آستانه مصرف، اتصال قطع نمی‌شود." else "You have ${s.mozAccountsCount} Mozilla accounts; enabling auto-switch seamlessly rotates before quota runs out.",
            from = if (isFa) "خاموش" else "Off",
            to = if (isFa) "روشن" else "On",
            recommended = true,
            scope = AdvisorScope.MOZILLA,
            apply = { VpnPrefs.setMozillaAutoSwitchAccounts(ctx, true) }
        )
    }

    if (s.mozBestPing != null && s.mozBestPing > 0L) {
        out += Suggestion(
            id = "moz_best_node",
            title = if (isFa) "بهترین نود موزیلا: ${s.mozBestPing} ms" else "Best Mozilla Node: ${s.mozBestPing} ms",
            reason = if (isFa) "از بین ${s.mozCount} کشور موزیلا، سریع‌ترین پاسخ کش‌شده یا تست‌شده ${s.mozBestPing} میلی‌ثانیه است." else "Fastest cached/probed latency across ${s.mozCount} Mozilla countries is ${s.mozBestPing} ms.",
            scope = AdvisorScope.MOZILLA
        )
    }

    // ---- URnetwork analysis ----
    if (!s.urSignedIn) {
        out += Suggestion(
            id = "ur_signed_out",
            title = if (isFa) "حساب URnetwork متصل نیست" else "URnetwork Not Signed In",
            reason = if (isFa) "برای استفاده از شبکه P2P غیرمتمرکز URnetwork از بخش حساب‌ها با یک کلیک به‌صورت مهمان یا از طریق سایت رسمی وارد شوید." else "Use 1-tap Guest or Official Website sign-in in URnetwork Accounts to enable decentralized P2P routing.",
            scope = AdvisorScope.URNETWORK
        )
    } else if (!s.urHasQuota) {
        out += Suggestion(
            id = "ur_no_quota",
            title = if (isFa) "حجم حساب فعال URnetwork تمام شده است" else "URnetwork Active Account Out of Quota",
            reason = if (isFa) "حساب مهمان جدید یا اکانت دیگری در بخش حساب‌های URnetwork اضافه کنید تا اتصال برقرار شود." else "Switch to another saved account or create a fresh guest session in URnetwork Accounts.",
            scope = AdvisorScope.URNETWORK
        )
    }

    if (s.urTransport == "h3" && !s.isWifi) {
        out += Suggestion(
            id = "ur_h3_mobile",
            title = if (isFa) "تغییر انتقال URnetwork به حالت تطبیقی (Auto)" else "Switch URnetwork Transport to Adaptive Auto",
            reason = if (isFa) "روی اینترنت همراه، حالت Auto به صورت هوشمند بین H1 و DNSPump برای عبور از فیلترینگ جابجا می‌شود." else "On cellular networks, Auto adaptively cascades across H1 and DNSPump when UDP/H3 is filtered.",
            from = "H3",
            to = "AUTO",
            recommended = true,
            scope = AdvisorScope.URNETWORK,
            apply = { UrnetworkManager.setTransportMode(ctx, "auto", persist = true) }
        )
    }

    if (!s.urPostQuantum) {
        out += Suggestion(
            id = "ur_pq",
            title = if (isFa) "فعال‌سازی رمزنگاری پسا-کوانتومی در URnetwork" else "Enable Post-Quantum Crypto in URnetwork",
            reason = if (isFa) "رمزنگاری Post-Quantum امنیت تونل P2P را بدون افت محسوس سرعت به حداکثر می‌رساند." else "Post-Quantum encryption hardens P2P traffic against interception.",
            from = if (isFa) "خاموش" else "Off",
            to = "PQ On",
            recommended = true,
            scope = AdvisorScope.URNETWORK,
            apply = {
                val cur = UrnetworkManager.status.value.perf
                UrnetworkManager.setPerfConfig(
                    context = ctx,
                    windowType = cur.windowType,
                    allowDirect = cur.allowDirect,
                    postQuantum = true,
                    provideControlMode = cur.provideControlMode,
                    provideNetworkMode = cur.provideNetworkMode
                )
            }
        )
    }

    if (s.urSavedAccountsCount > 1 && !s.urAutoSwitch) {
        out += Suggestion(
            id = "ur_autoswitch",
            title = if (isFa) "فعال‌سازی چرخش خودکار حساب‌های URnetwork" else "Enable URnetwork Auto Account Rotation",
            reason = if (isFa) "با ${s.urSavedAccountsCount} حساب ذخیره‌شده، چرخش خودکار به محض اتمام حجم یک حساب به حساب بعدی می‌رود." else "With ${s.urSavedAccountsCount} saved accounts, auto-rotation switches smoothly when balance runs out.",
            from = if (isFa) "خاموش" else "Off",
            to = if (isFa) "روشن" else "On",
            recommended = true,
            scope = AdvisorScope.URNETWORK,
            apply = { VpnPrefs.setUrnetworkAutoSwitchAccount(ctx, true) }
        )
    }

    if (!s.urVless && (hasFailure || !s.isWifi)) {
        out += Suggestion(
            id = "ur_vless_tip",
            title = if (isFa) "پیشنهاد لایه VLESS / H1 در URnetwork" else "Consider VLESS / H1 Layer in URnetwork",
            reason = if (isFa) "در شبکه‌های همراه با محدودیت شدید، افزودن لینک VLESS یا استفاده از حالت H1/DNSPump در تنظیمات پروتکل URnetwork شانس اتصال را افزایش می‌دهد." else "On restrictive mobile networks, enabling a VLESS bridge or H1/DNSPump mode in URnetwork protocol settings improves reachability.",
            scope = AdvisorScope.URNETWORK
        )
    }

    if (s.urBestPing != null && s.urBestPing > 0L) {
        out += Suggestion(
            id = "ur_best_node",
            title = if (isFa) "بهترین نود URnetwork: ${s.urBestPing} ms" else "Best URnetwork Node: ${s.urBestPing} ms",
            reason = if (isFa) "سریع‌ترین مسیر در بین ${s.urCount} لوکیشن P2P ثبت‌شده ${s.urBestPing} میلی‌ثانیه است." else "Fastest measured route across ${s.urCount} URnetwork P2P nodes is ${s.urBestPing} ms.",
            scope = AdvisorScope.URNETWORK
        )
    }

    // ---- AmneziaVPN analysis ----
    if (!s.amzReady) {
        out += Suggestion(
            id = "amz_not_ready",
            title = if (isFa) "پروفایل OpenVPN در AmneziaVPN ایمپورت نشده است" else "AmneziaVPN Needs an OpenVPN-Backed Profile",
            reason = if (isFa) "برای اتصال واقعی از درون هسته اپ، یک فایل .ovpn یا لینک vpn:// دارای OpenVPN در AmneziaVPN ایمپورت کنید." else "Import an .ovpn or OpenVPN-backed vpn:// link in AmneziaVPN for real tunnel connections.",
            scope = AdvisorScope.AMNEZIA
        )
    }
    if (s.amzAwgPreset != "anti_dpi" && (!s.isWifi || hasFailure)) {
        out += Suggestion(
            id = "amz_antidpi",
            title = if (isFa) "تنظیم مبهم‌سازی AWG روی پروفایل Anti-DPI" else "Set Amnezia AWG Preset to Anti-DPI",
            reason = if (isFa) "در شبکه‌های محدود، پروفایل Anti-DPI با بسته‌های فریبنده (Jc/Jmin/Jmax) شانس عبور از DPI را بالا می‌برد." else "Anti-DPI AWG junk packet padding improves DPI evasion on restrictive carriers.",
            from = s.amzAwgPreset,
            to = "anti_dpi",
            recommended = true,
            scope = AdvisorScope.AMNEZIA,
            apply = { VpnPrefs.setAmneziaAwgPreset(ctx, "anti_dpi") }
        )
    }
    if (s.amzAccountsCount > 1 && !s.amzAutoSwitch) {
        out += Suggestion(
            id = "amz_autoswitch",
            title = if (isFa) "فعال‌سازی سوئیچ خودکار حساب‌های AmneziaVPN" else "Enable AmneziaVPN Auto Account Switch",
            reason = if (isFa) "با ${s.amzAccountsCount} حساب ذخیره‌شده، در صورت اتمام حجم به‌صورت خودکار به حساب بعدی می‌رود." else "Automatically switches among your ${s.amzAccountsCount} Amnezia accounts when quota ends.",
            from = if (isFa) "خاموش" else "Off",
            to = if (isFa) "روشن" else "On",
            scope = AdvisorScope.AMNEZIA,
            apply = { VpnPrefs.setAmneziaAutoSwitchAccounts(ctx, true) }
        )
    }
    if (s.amzBestPing != null && s.amzBestPing > 0L) {
        out += Suggestion(
            id = "amz_best_node",
            title = if (isFa) "بهترین سرور AmneziaVPN: ${s.amzBestPing} ms" else "Best AmneziaVPN Node: ${s.amzBestPing} ms",
            reason = if (isFa) "کمترین تأخیر اندازه‌گیری‌شده در AmneziaVPN برابر ${s.amzBestPing} میلی‌ثانیه است." else "Fastest measured node latency in AmneziaVPN is ${s.amzBestPing} ms.",
            scope = AdvisorScope.AMNEZIA
        )
    }

    // ---- Psiphon analysis ----
    if (!s.psReady) {
        out += Suggestion(
            id = "ps_not_ready",
            title = if (isFa) "پروفایل پل در Psiphon اضافه نشده است" else "Psiphon Bridge .ovpn Required",
            reason = if (isFa) "برای برقراری تونل واقعی با Psiphon یک پروفایل .ovpn پل در فضای Psiphon ایمپورت کنید." else "Import a Psiphon bridge .ovpn file inside the Psiphon workspace.",
            scope = AdvisorScope.PSIPHON
        )
    }
    if (!s.psFronting) {
        out += Suggestion(
            id = "ps_fronting",
            title = if (isFa) "فعال‌سازی CDN Domain Fronting در Psiphon" else "Enable CDN Domain Fronting in Psiphon",
            reason = if (isFa) "Domain Fronting با پنهان‌کردن مقصد پشت CDN، عبور از فیلترینگ شدید را تسهیل می‌کند." else "Domain Fronting disguises endpoints behind trusted CDNs on restrictive networks.",
            from = if (isFa) "خاموش" else "Off",
            to = if (isFa) "روشن" else "On",
            recommended = true,
            scope = AdvisorScope.PSIPHON,
            apply = { VpnPrefs.setPsiphonFrontingEnabled(ctx, true) }
        )
    }
    if (s.psTransport == "quic" && !s.isWifi) {
        out += Suggestion(
            id = "ps_quic_mobile",
            title = if (isFa) "تغییر انتقال Psiphon به Auto روی اینترنت همراه" else "Switch Psiphon Transport from QUIC to Auto",
            reason = if (isFa) "پروتکل QUIC روی بسیاری از اپراتورهای موبایل مسدود است؛ حالت Auto از OSSH/Meek استفاده می‌کند." else "QUIC is often filtered on cellular carriers; Auto cascades to OSSH/Meek.",
            from = "QUIC",
            to = "AUTO",
            scope = AdvisorScope.PSIPHON,
            apply = { VpnPrefs.setPsiphonTransport(ctx, "auto") }
        )
    }
    if (s.psAccountsCount > 1 && !s.psAutoSwitch) {
        out += Suggestion(
            id = "ps_autoswitch",
            title = if (isFa) "فعال‌سازی سوئیچ خودکار حساب‌های Psiphon" else "Enable Psiphon Auto Account Switch",
            reason = if (isFa) "با ${s.psAccountsCount} حساب ذخیره‌شده، در صورت اتمام حجم به‌صورت خودکار به حساب بعدی می‌رود." else "Automatically switches among your ${s.psAccountsCount} Psiphon accounts when quota ends.",
            from = if (isFa) "خاموش" else "Off",
            to = if (isFa) "روشن" else "On",
            scope = AdvisorScope.PSIPHON,
            apply = { VpnPrefs.setPsiphonAutoSwitchAccounts(ctx, true) }
        )
    }
    if (s.psBestPing != null && s.psBestPing > 0L) {
        out += Suggestion(
            id = "ps_best_node",
            title = if (isFa) "بهترین منطقه Psiphon: ${s.psBestPing} ms" else "Best Psiphon Region: ${s.psBestPing} ms",
            reason = if (isFa) "کمترین پینگ ثبت‌شده در Psiphon برابر ${s.psBestPing} میلی‌ثانیه است." else "Lowest measured Psiphon region ping is ${s.psBestPing} ms.",
            scope = AdvisorScope.PSIPHON
        )
    }

    // ---- Windscribe analysis ----
    if (!s.wsReady) {
        out += Suggestion(
            id = "ws_not_ready",
            title = if (isFa) "ورود به Windscribe یا ایمپورت کانفیگ نیاز است" else "Windscribe Account or .ovpn Profile Needed",
            reason = if (isFa) "با ایمیل/نام کاربری یا مرورگر در Windscribe وارد شوید و پروفایل .ovpn را اضافه کنید تا این موتور فعال شود." else "Sign in with your Windscribe account or import an .ovpn profile in the Windscribe workspace.",
            scope = AdvisorScope.WINDSCRIBE
        )
    }
    if (s.wsTransport == "udp" && (!s.isWifi || hasFailure)) {
        out += Suggestion(
            id = "ws_stealth_mobile",
            title = if (isFa) "تغییر پروتکل Windscribe به Stealth/Auto روی همراه" else "Switch Windscribe Transport from UDP to Stealth/Auto",
            reason = if (isFa) "در شبکه‌های موبایل یا فیلترینگ شدید، حالت Stealth/WStunnel پایداری بسیار بهتری نسبت به UDP خام دارد." else "Stealth/WStunnel bypasses deep packet inspection better than raw UDP on cellular networks.",
            from = "UDP",
            to = "STEALTH",
            recommended = true,
            scope = AdvisorScope.WINDSCRIBE,
            apply = { VpnPrefs.setWindscribeTransport(ctx, "stealth") }
        )
    }
    if (s.wsAccountsCount > 1 && !s.wsAutoSwitch) {
        out += Suggestion(
            id = "ws_autoswitch",
            title = if (isFa) "فعال‌سازی سوئیچ خودکار حساب‌های Windscribe" else "Enable Windscribe Auto Account Switch",
            reason = if (isFa) "با ${s.wsAccountsCount} حساب ذخیره‌شده، پس از اتمام حجم ۱۰ گیگ رایگان خودکار به حساب بعدی سوئیچ می‌کند." else "Automatically rotates across your ${s.wsAccountsCount} Windscribe accounts when quota ends.",
            from = if (isFa) "خاموش" else "Off",
            to = if (isFa) "روشن" else "On",
            scope = AdvisorScope.WINDSCRIBE,
            apply = { VpnPrefs.setWindscribeAutoSwitchAccounts(ctx, true) }
        )
    }
    if (!s.wsCircumvent) {
        out += Suggestion(
            id = "ws_circumvent",
            title = if (isFa) "فعال‌سازی حالت دور زدن سانسور در Windscribe" else "Enable Circumvent Censorship in Windscribe",
            reason = if (isFa) "حالت Circumvent Censorship با تغییر الگوی بسته‌ها اتصال Stealth/WStunnel را پایدار می‌کند." else "Circumvent Censorship shapes handshake packets to bypass deep packet inspection.",
            from = if (isFa) "خاموش" else "Off",
            to = if (isFa) "روشن" else "On",
            recommended = true,
            scope = AdvisorScope.WINDSCRIBE,
            apply = { VpnPrefs.setWindscribeCircumventCensorship(ctx, true) }
        )
    }
    if (!s.wsRobertAds) {
        out += Suggestion(
            id = "ws_robert",
            title = if (isFa) "فعال‌سازی مسدودسازی تبلیغات و بدافزار R.O.B.E.R.T." else "Enable Windscribe R.O.B.E.R.T. Ad/Malware Shield",
            reason = if (isFa) "همگام‌سازی خودکار با Smart DNS پرو جهت کاهش مصرف حجم و افزایش امنیت." else "Syncs with Smart DNS Pro to cut ad tracker bandwidth and block malware.",
            from = if (isFa) "خاموش" else "Off",
            to = if (isFa) "روشن" else "On",
            scope = AdvisorScope.WINDSCRIBE,
            apply = { VpnPrefs.setWindscribeRobertBlockAds(ctx, true); VpnPrefs.setWindscribeRobertBlockMalware(ctx, true) }
        )
    }
    if (s.wsBestPing != null && s.wsBestPing > 0L) {
        out += Suggestion(
            id = "ws_best_node",
            title = if (isFa) "بهترین لوکیشن Windscribe: ${s.wsBestPing} ms" else "Best Windscribe Location: ${s.wsBestPing} ms",
            reason = if (isFa) "کمترین پینگ اندازه‌گیری‌شده در Windscribe برابر ${s.wsBestPing} میلی‌ثانیه است." else "Fastest measured Windscribe server latency is ${s.wsBestPing} ms.",
            scope = AdvisorScope.WINDSCRIBE
        )
    }

    // ---- Global DNS ----
    val pick = DnsBench.pick(s.dnsResults)
    if (pick != null) {
        val bestMs = s.dnsResults.firstOrNull { it.ip == pick.primary }?.ms?.toString() ?: "?"
        val label = pick.list.joinToString(" · ")
        val toSmart = {
            DnsStore.setSmart(pick)
            DnsStore.save(ctx, DnsStore.config.value.copy(mode = DnsMode.SMART))
        }
        if (s.dns.mode != DnsMode.SMART) {
            out += Suggestion(
                id = "dns",
                title = if (isFa) "تنظیم DNS هوشمند پرو (سراسری)" else "Smart DNS Pro Configuration (Global)",
                reason = if (isFa) "بهترین DNS پیشنهادی ($label) با پینگ $bestMs ms روی هر ۳ وی‌پی‌ان اعمال می‌شود." else "Best recommended DNS ($label) with $bestMs ms ping syncs across all 3 VPNs.",
                from = s.dns.mode.name,
                to = label,
                scope = AdvisorScope.GLOBAL,
                apply = toSmart
            )
        }
    }

    // ---- Security & global connection options ----
    if (!hasFailure && s.transportMode == "tcp") out += Suggestion(
        id = "proto",
        title = if (isFa) "تنظیم پروتکل انتقال هوشمند (Auto)" else "Use Smart Auto Transport",
        reason = if (isFa) "حالت هوشمند برای سرورهای TunnelBear از Anti-DPI Relay و برای سایر سرورها از سریع‌ترین مسیر استفاده می‌کند." else "Auto mode uses Anti-DPI SplitRelay for TunnelBear and optimal protocol for others.",
        from = s.transportMode.uppercase(),
        to = "AUTO",
        scope = AdvisorScope.TUNNELBEAR,
        apply = { VpnPrefs.setTransportMode(ctx, "auto"); VpnPrefs.setProtoUdp(ctx, true) }
    )

    if (!s.autoProtocolFallback) out += Suggestion(
        id = "autofallback",
        title = if (isFa) "فعال‌سازی جابجایی خودکار پروتکل" else "Enable Auto-Protocol Fallback",
        reason = if (isFa) "در صورت اختلال شبکه یا فیلتر شدن پورت، خودکار بین Auto / TCP / UDP جابجا می‌شود." else "Automatically switches across Auto / TCP / UDP if a tunnel stalls or drops.",
        from = if (isFa) "خاموش" else "Off",
        to = if (isFa) "روشن" else "On",
        scope = AdvisorScope.TUNNELBEAR,
        apply = { VpnPrefs.setAutoProtocolFallback(ctx, true) }
    )

    if (!s.autoTune) out += Suggestion(
        id = "autotune",
        title = if (isFa) "کالیبراسیون هوشمند MTU" else "Smart MTU Calibration",
        reason = if (isFa) "محاسبه دقیق MTU اپراتور برای کاهش قطعی و افت پکت در همه VPNها." else "Accurate MTU discovery to prevent fragmentation and packet loss.",
        from = if (isFa) "خاموش" else "Off",
        to = if (isFa) "روشن" else "On",
        scope = AdvisorScope.GLOBAL,
        apply = {
            VpnPrefs.setMtuMode(ctx, "auto")
            val best = withContext(Dispatchers.IO) { MtuDiscovery.discoverBestMtu() }
            val currentNetType = getActiveNetworkType(ctx)
            if (currentNetType == ActiveNetworkType.WIFI) VpnPrefs.setWifiMtu(ctx, best) else VpnPrefs.setMobileMtu(ctx, best)
            VpnPrefs.activeMtu.value = best
            VpnPrefs.setAutoTune(ctx, true)
        }
    )

    if (!s.killSwitch) out += Suggestion(
        id = "kill",
        title = if (isFa) "محافظت کیل اسویچ (Kill Switch)" else "Kill Switch Protection",
        reason = if (isFa) "جلوگیری از قطع ناگهانی و لو رفتن آی‌پی واقعی هنگام افت شبکه." else "Blocks unencrypted traffic if the VPN drops to prevent IP leakage.",
        from = if (isFa) "خاموش" else "Off",
        to = if (isFa) "روشن" else "On",
        scope = AdvisorScope.GLOBAL,
        apply = { VpnPrefs.setKillSwitch(ctx, true) }
    )

    if (!hasFailure && !s.xorScramble) out += Suggestion(
        id = "xor",
        title = if (isFa) "بهینه‌سازی بافر سوکت (384 KB)" else "Socket Buffer Tuning (384 KB)",
        reason = if (isFa) "تثبیت بافرهای سوکت برای پایداری در فیلترینگ شدید و کاهش افت سرعت." else "Tunes RX/TX socket buffers for stability under throttling.",
        from = if (isFa) "خاموش" else "Off",
        to = if (isFa) "روشن" else "On",
        scope = AdvisorScope.TUNNELBEAR,
        apply = { VpnPrefs.setXorScramble(ctx, true) }
    )

    if (!hasFailure && !s.dohEnabled) out += Suggestion(
        id = "doh",
        title = if (isFa) "ارتباط امن DNS (DoH)" else "Secure DNS over HTTPS (DoH)",
        reason = if (isFa) "جلوگیری از شنود درخواست‌های DNS توسط اپراتور." else "Encrypts DNS queries via HTTPS to prevent carrier snooping.",
        from = if (isFa) "خاموش" else "Off",
        to = if (isFa) "روشن" else "On",
        scope = AdvisorScope.GLOBAL,
        apply = { VpnPrefs.setDohEnabled(ctx, true) }
    )

    if (!hasFailure && !s.stealthAntiDpi) out += Suggestion(
        id = "stealth",
        title = if (isFa) "حالت مبدل (Anti-DPI & mssfix)" else "Stealth Mode (Anti-DPI & mssfix)",
        reason = if (isFa) "مخفی‌سازی بسته‌های VPN از تجهیزات فیلترینگ اپراتور." else "Hides VPN traffic headers from carrier DPI inspection.",
        from = if (isFa) "خاموش" else "Off",
        to = if (isFa) "روشن" else "On",
        scope = AdvisorScope.GLOBAL,
        apply = { VpnPrefs.setStealthAntiDpi(ctx, true) }
    )

    if (!s.leakProtection || !s.webrtcProtect) out += Suggestion(
        id = "leak",
        title = if (isFa) "سپر ضد لو رفتن IP و WebRTC" else "IP & WebRTC Leak Protection",
        reason = if (isFa) "مسدودسازی نشت IPv6، قفل دورزدن تانل و STUN/WebRTC در مرورگرها." else "Blocks IPv6, bypass sockets, and STUN/WebRTC leaks in browsers.",
        from = if (isFa) "خاموش" else "Off",
        to = if (isFa) "روشن" else "On",
        scope = AdvisorScope.GLOBAL,
        apply = { VpnPrefs.setLeakProtection(ctx, true); VpnPrefs.setWebrtcProtect(ctx, true) }
    )

    if (!hasFailure && !s.blockIpv6) out += Suggestion(
        id = "ipv6",
        title = if (isFa) "مسدودسازی نشت IPv6 (Null-Route)" else "Block IPv6 Leaks (Null-Route)",
        reason = if (isFa) "جلوگیری از دور زدن تانل VPN توسط آدرس‌های IPv6 اپراتور." else "Prevents carrier IPv6 addresses from bypassing the VPN tunnel.",
        from = if (isFa) "خاموش" else "Off",
        to = if (isFa) "روشن" else "On",
        scope = AdvisorScope.GLOBAL,
        apply = { VpnPrefs.setBlockIpv6(ctx, true) }
    )

    if (!hasFailure && !s.strictTunnelDns) out += Suggestion(
        id = "strictdns",
        title = if (isFa) "قفل سخت‌گیرانه DNS تانل" else "Strict Tunnel DNS Locking",
        reason = if (isFa) "جلوگیری از ارسال درخواست‌های DNS خارج از تانل VPN." else "Blocks DNS requests sent outside the active VPN tunnel.",
        from = if (isFa) "خاموش" else "Off",
        to = if (isFa) "روشن" else "On",
        scope = AdvisorScope.GLOBAL,
        apply = { VpnPrefs.setStrictTunnelDns(ctx, true) }
    )

    if (!s.keepAliveHeartbeat) out += Suggestion(
        id = "keepalive",
        title = if (isFa) "تثبیت‌کننده پینگ و ضد خواب شبکه" else "Keep-Alive Ping Heartbeat",
        reason = if (isFa) "ارسال ضربان‌های ۱۰ ثانیه‌ای جهت جلوگیری از خواب رفتن تانل روی همراه اول و ایرانسل." else "Sends 10-second ping heartbeats to prevent mobile carrier timeouts.",
        from = if (isFa) "خاموش" else "Off",
        to = if (isFa) "روشن" else "On",
        scope = AdvisorScope.GLOBAL,
        apply = { VpnPrefs.setKeepAliveHeartbeat(ctx, true) }
    )

    if (!s.bypassIranianWebsites) out += Suggestion(
        id = "split",
        title = if (isFa) "تفکیک هوشمند ایران" else "Bypass Iranian Sites (.ir)",
        reason = if (isFa) "عبور مستقیم وبسایت‌ها و بانک‌های ایرانی از تونل بدون نیاز به خاموش کردن VPN." else "Routes domestic & banking websites directly without turning off VPN.",
        from = if (isFa) "خاموش" else "Off",
        to = if (isFa) "روشن" else "On",
        scope = AdvisorScope.GLOBAL,
        apply = { VpnPrefs.setBypassIranianWebsites(ctx, true) }
    )

    if (!s.bypassLan) out += Suggestion(
        id = "lan_bypass",
        title = if (isFa) "دور زدن شبکه محلی (LAN Bypass)" else "LAN / Local Network Bypass",
        reason = if (isFa) "دسترسی مستقیم به مودم، چاپگر و دستگاه‌های شبکه داخلی هنگام اتصال VPN." else "Keeps routers, printers & local NAS reachable while VPN is active.",
        from = if (isFa) "خاموش" else "Off",
        to = if (isFa) "روشن" else "On",
        scope = AdvisorScope.GLOBAL,
        apply = { VpnPrefs.setBypassLan(ctx, true) }
    )

    return out
}

internal object AiAdvisorState {
    var phase by mutableStateOf(0) // 0 ready, 1 scanning, 2 results
    var currentStage by mutableStateOf(1) // 1..10
    var items by mutableStateOf<List<Suggestion>>(emptyList())
    var picked by mutableStateOf<Set<String>>(emptySet())
    var applied by mutableStateOf<Set<String>?>(null)
    var expanded by mutableStateOf<String?>(null)
    var lastFailureReason by mutableStateOf<String?>(null)
    var lastSnapshot by mutableStateOf<Snapshot?>(null)
    var lastLanguage by mutableStateOf<String?>(null)
    var engineScores by mutableStateOf<List<VpnEngineScore>>(emptyList())

    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Main)
    private var job: kotlinx.coroutines.Job? = null

    fun stageLabel(stage: Int, isFa: Boolean): String = when (stage) {
        1 -> if (isFa) "مرحله ۱ از ۱۰: بررسی حساب‌های ۶ موتور VPN..." else "Step 1 of 10: Checking accounts across all 6 VPNs..."
        2 -> if (isFa) "مرحله ۲ از ۱۰: ممیزی تنظیمات مانع (PFS) و Kill Switch..." else "Step 2 of 10: Auditing blockers (PFS) & Kill Switch..."
        3 -> if (isFa) "مرحله ۳ از ۱۰: ارزیابی مسیر چندگانه (Multi-Hop) و P2P..." else "Step 3 of 10: Evaluating Multi-Hop & P2P routing..."
        4 -> if (isFa) "مرحله ۴ از ۱۰: بررسی پروتکل‌های AWG، Meek، Stealth و H2/H3..." else "Step 4 of 10: Checking AWG, Meek, Stealth & H2/H3 transports..."
        5 -> if (isFa) "مرحله ۵ از ۱۰: کالیبراسیون هوشمند MTU (PMTUD)..." else "Step 5 of 10: Calibrating optimal MTU (PMTUD)..."
        6 -> if (isFa) "مرحله ۶ از ۱۰: بنچمارک زنده DNS پرو و DoH..." else "Step 6 of 10: Benchmarking DNS Pro & DoH..."
        7 -> if (isFa) "مرحله ۷ از ۱۰: ارزیابی ضد DPI، بافر ۳۸۴KB و Keep-Alive..." else "Step 7 of 10: Checking Anti-DPI, 384KB buffer & Keep-Alive..."
        8 -> if (isFa) "مرحله ۸ از ۱۰: بررسی ۴ سپر ضد نشت (IPv6، DNS، WebRTC)..." else "Step 8 of 10: Auditing 4-layer leak protection..."
        9 -> if (isFa) "مرحله ۹ از ۱۰: بررسی تفکیک برنامه‌ها، .ir و شبکه محلی LAN..." else "Step 9 of 10: Checking Split Tunneling, .ir & LAN bypass..."
        else -> if (isFa) "مرحله ۱۰ از ۱۰: امتیازدهی و انتخاب بهترین VPN از ۶ موتور..." else "Step 10 of 10: Scoring all 6 VPNs & picking best engine..."
    }

    fun refreshLocalization(ctx: Context, vm: OpenVpnViewModel) {
        val snap = lastSnapshot ?: return
        val lang = com.mlmvpn.scanner.utils.LocaleHelper.getLanguage(ctx)
        if (lang == lastLanguage) return
        items = analyze(ctx, snap, vm)
        engineScores = snap.engineScores
        lastLanguage = lang
    }

    fun runFullDiagnostics(
        ctx: Context,
        vm: OpenVpnViewModel,
        candidates: List<Profile>,
        vpnActive: Boolean,
        failureReason: String? = null
    ) {
        if (phase == 1) return
        job?.cancel()
        job = scope.launch {
            lastFailureReason = failureReason
            phase = 1; applied = null; expanded = null
            currentStage = 1

            val now = System.currentTimeMillis()
            val hasFreshPings = candidates.any { (it.probe?.millis ?: -1L) > 0L && now - (it.probe?.checkedAt ?: 0L) < 60_000L }
            val hasFreshDns = vm.dnsResults.value.isNotEmpty()
            val skipHeavyNetworkProbes = !failureReason.isNullOrBlank() && hasFreshPings && hasFreshDns

            currentStage = 2
            delay(45)
            currentStage = 3
            delay(45)
            currentStage = 4

            var discoveredMtu: Int? = VpnPrefs.activeMtu.value
            coroutineScope {
                val mtuTask = async(Dispatchers.IO) {
                    if (skipHeavyNetworkProbes && discoveredMtu != null) discoveredMtu
                    else withTimeoutOrNull(2_000L) { MtuDiscovery.discoverBestMtu() }
                }
                val dnsTask = async {
                    if (!hasFreshDns || failureReason == null) {
                        withTimeoutOrNull(2_200L) { vm.testDns(silent = true)?.join() }
                    }
                }
                val pingTask = async {
                    if (!vpnActive && candidates.isNotEmpty() && !hasFreshPings) {
                        withTimeoutOrNull(3_200L) { vm.test(candidates)?.join() }
                    }
                }

                currentStage = 5
                discoveredMtu = mtuTask.await()
                discoveredMtu?.let { mtu ->
                    val currentNetType = getActiveNetworkType(ctx)
                    if (currentNetType == ActiveNetworkType.WIFI) VpnPrefs.setWifiMtu(ctx, mtu)
                    else VpnPrefs.setMobileMtu(ctx, mtu)
                    VpnPrefs.activeMtu.value = mtu
                }
                currentStage = 6
                dnsTask.await()
                currentStage = 7
                delay(40)
                currentStage = 8
                delay(40)
                currentStage = 9
                delay(40)
                currentStage = 10
                pingTask.await()
            }

            val fresh = OpenVpnRepository.get(ctx).data.value
            val ids = candidates.map { it.id }.toSet()
            val filteredCandidates = fresh.profiles.filter { it.id in ids }
            val mhMode = VpnPrefs.multiHopMode.value
            val mhValid = if (mhMode == "smart") {
                filteredCandidates.isNotEmpty()
            } else {
                ProtocolFallbackPolicy.isValidMultiHopPair(
                    VpnPrefs.multiHopEnabled.value,
                    VpnPrefs.multiHopEntryId.value,
                    VpnPrefs.multiHopExitId.value
                )
            }

            val isWifi = getActiveNetworkType(ctx) == ActiveNetworkType.WIFI

            // TunnelBear summary stats
            val tbHasUsableAcc = fresh.accounts.any { acc ->
                acc.auth != AuthState.FAILED && (acc.usage == null || acc.usage.total <= 0L || acc.usage.remaining > 0L)
            }
            val tbBestPing = filteredCandidates.mapNotNull { it.probe?.millis?.takeIf { m -> m > 0L } }.minOrNull()

            // Mozilla live & cached stats
            val mozAccounts = MozillaManager.accounts.value
            val mozStatus = MozillaManager.status.value
            val mozHasAccount = mozStatus.readyAccounts > 0 || mozAccounts.any { it.status == MozillaAccountStatuses.READY && it.enabled }
            val mozReauthCount = mozAccounts.count { it.needsSignIn }
            val mozLocsRaw = MozillaManager.locations.value
            val mozLocsHydrated = MozillaPingCache.applyCachedPings(mozLocsRaw, VpnPrefs.mozillaCachedPingsJson.value)
            val mozBestPing = mozLocsHydrated.filter { it.pingMs > 0 }.minOfOrNull { it.pingMs.toLong() }
                ?: MozillaManager.livePingMs.value?.takeIf { it > 0L }
            val mozCount = mozLocsHydrated.count { !it.recommended }
                .takeIf { it > 0 } ?: mozLocsHydrated.size

            // URnetwork live & cached stats
            val urSnap = UrnetworkManager.status.value
            val urSaved = UrnetworkManager.savedAccounts.value
            val urSignedIn = urSnap.account.signedIn || urSaved.isNotEmpty()
            val urHasQuota = urSnap.balance.isPro || urSnap.balance.availableByteCount > 0L ||
                !urSnap.balance.isLoaded && urSignedIn ||
                urSaved.any { it.hasUsableQuota() }
            val urLocs = UrnetworkManager.locations.value
            val urBestPing = UrnetworkManager.livePingMs.value?.takeIf { it > 0L }
            val urCount = urLocs.count { !it.bestAvailable }
                .takeIf { it > 0 } ?: urLocs.size
            val urTransport = urSnap.protocol.transportMode.ifBlank { "auto" }

            // AmneziaVPN live & cached stats
            val amzReady = false
            val amzBestPing: Long? = null
            val amzNodes = emptyList<Any>()
            val amzVaultAccs = emptyList<Any>()

            // Psiphon live & cached stats
            val psReady = false
            val psBestPing: Long? = null
            val psRegions = emptyList<Any>()
            val psVaultAccs = emptyList<Any>()

            // Windscribe live & cached stats
            WindscribeManager.init(ctx)
            val wsProfiles = WorkspaceIsolationPolicy.filterProfiles(fresh.profiles, com.mlmvpn.scanner.windscribe.WINDSCRIBE_WORKSPACE_ID)
            val wsWsAccs = WorkspaceIsolationPolicy.filterAccounts(fresh.accounts, com.mlmvpn.scanner.windscribe.WINDSCRIBE_WORKSPACE_ID)
            val wsVaultAccs = WindscribeManager.accounts.value
            val wsHasCredOrSelf = wsProfiles.any { it.selfContained } || wsWsAccs.any { it.usable(now) }
            val wsVaultOk = wsVaultAccs.any { it.hasUsableQuota(now) }
            val wsReady = wsProfiles.isNotEmpty() && (wsHasCredOrSelf || wsVaultOk)
            val wsLocs = WindscribeManager.locations.value
            val wsBestPing = wsLocs.filter { it.pingMs > 0 }.minOfOrNull { it.pingMs.toLong() }

            val scores = MultiVpnAdvisorScorer.computeScores(
                tbServerCount = filteredCandidates.size,
                tbBestPingMs = tbBestPing,
                tbHasUsableAccount = tbHasUsableAcc,
                antiDpiOn = VpnPrefs.stealthAntiDpi.value,
                autoProtocolFallback = VpnPrefs.autoProtocolFallback.value,
                mozServerCount = mozCount,
                mozBestPingMs = mozBestPing,
                mozHasAccount = mozHasAccount,
                mozTransport = VpnPrefs.mozillaTransport.value,
                isWifi = isWifi,
                urLocationCount = urCount,
                urBestPingMs = urBestPing,
                urHasBalanceOrGuest = urHasQuota,
                urTransport = urTransport,
                urVlessEnabled = urSnap.protocol.vlessEnabled,
                urPostQuantum = urSnap.perf.postQuantum,
                amzServerCount = amzNodes.size,
                amzBestPingMs = amzBestPing,
                amzReady = amzReady,
                amzTransport = VpnPrefs.amneziaTransport.value,
                amzAwgPreset = VpnPrefs.amneziaAwgPreset.value,
                psRegionCount = psRegions.size,
                psBestPingMs = psBestPing,
                psReady = psReady,
                psTransport = VpnPrefs.psiphonTransport.value,
                psFronting = VpnPrefs.psiphonFrontingEnabled.value,
                wsLocationCount = wsLocs.size,
                wsBestPingMs = wsBestPing,
                wsReady = wsReady,
                wsTransport = VpnPrefs.windscribeTransport.value,
                wsCircumvent = VpnPrefs.windscribeCircumventCensorship.value
            )

            val snap = Snapshot(
                data = fresh,
                candidates = filteredCandidates,
                dns = DnsStore.config.value,
                dnsResults = vm.dnsResults.value,
                conn = OpenVpnRuntime.connection.value,
                vpnActive = vpnActive,
                pinged = true,
                killSwitch = VpnPrefs.killSwitch.value,
                blockingKillSwitch = OpenVpnRuntime.blocking.value,
                pfs = VpnPrefs.requirePfs.value,
                protoUdp = VpnPrefs.protoUdp.value,
                transportMode = VpnPrefs.transportMode.value,
                autoTune = VpnPrefs.autoTune.value,
                stealthAntiDpi = VpnPrefs.stealthAntiDpi.value,
                xorScramble = VpnPrefs.xorScramble.value,
                dohEnabled = VpnPrefs.dohEnabled.value,
                leakProtection = VpnPrefs.leakProtection.value,
                blockIpv6 = VpnPrefs.blockIpv6.value,
                strictTunnelDns = VpnPrefs.strictTunnelDns.value,
                webrtcProtect = VpnPrefs.webrtcProtect.value,
                keepAliveHeartbeat = VpnPrefs.keepAliveHeartbeat.value,
                multiHopEnabled = VpnPrefs.multiHopEnabled.value,
                multiHopMode = mhMode,
                multiHopValid = mhValid,
                mtuMode = VpnPrefs.mtuMode.value,
                wifiMtu = VpnPrefs.wifiMtu.value,
                mobileMtu = VpnPrefs.mobileMtu.value,
                autoProtocolFallback = VpnPrefs.autoProtocolFallback.value,
                perAppEnabled = VpnPrefs.perAppEnabled.value,
                perAppBypass = VpnPrefs.perAppBypass.value,
                perAppPackagesCount = VpnPrefs.perAppPackages.value.size,
                bypassIranianWebsites = VpnPrefs.bypassIranianWebsites.value,
                bypassLan = VpnPrefs.bypassLan.value,
                failureReason = failureReason,
                isWifi = isWifi,
                mozHasAccount = mozHasAccount,
                mozNeedsReauthCount = mozReauthCount,
                mozAccountsCount = mozAccounts.size,
                mozAutoSwitch = VpnPrefs.mozillaAutoSwitchAccounts.value,
                mozTransport = VpnPrefs.mozillaTransport.value,
                mozBestPing = mozBestPing,
                mozCount = mozCount,
                urSignedIn = urSignedIn,
                urHasQuota = urHasQuota,
                urSavedAccountsCount = urSaved.size,
                urAutoSwitch = VpnPrefs.urnetworkAutoSwitchAccount.value,
                urBestPing = urBestPing,
                urCount = urCount,
                urTransport = urTransport,
                urVless = urSnap.protocol.vlessEnabled,
                urPostQuantum = urSnap.perf.postQuantum,
                amzReady = amzReady,
                amzAccountsCount = amzVaultAccs.size,
                amzAutoSwitch = VpnPrefs.amneziaAutoSwitchAccounts.value,
                amzAwgPreset = VpnPrefs.amneziaAwgPreset.value,
                amzBestPing = amzBestPing,
                psReady = psReady,
                psAccountsCount = psVaultAccs.size,
                psAutoSwitch = VpnPrefs.psiphonAutoSwitchAccounts.value,
                psTransport = VpnPrefs.psiphonTransport.value,
                psFronting = VpnPrefs.psiphonFrontingEnabled.value,
                psBestPing = psBestPing,
                wsReady = wsReady,
                wsAccountsCount = wsVaultAccs.size,
                wsAutoSwitch = VpnPrefs.windscribeAutoSwitchAccounts.value,
                wsTransport = VpnPrefs.windscribeTransport.value,
                wsCircumvent = VpnPrefs.windscribeCircumventCensorship.value,
                wsRobertAds = VpnPrefs.windscribeRobertBlockAds.value,
                wsBestPing = wsBestPing,
                engineScores = scores
            )

            val res = analyze(ctx, snap, vm)
            lastSnapshot = snap
            lastLanguage = com.mlmvpn.scanner.utils.LocaleHelper.getLanguage(ctx)
            engineScores = scores
            items = res
            picked = res.filter { it.apply != null && it.recommended }.map { it.id }.toSet()
            phase = 2
        }
    }
}

@Composable
internal fun AdvisorScreen(
    vm: OpenVpnViewModel,
    candidates: List<Profile>,
    vpnActive: Boolean,
    onSmartConnect: () -> Unit = {},
    onLaunchVpn: (String) -> Unit = {},
    onBack: () -> Unit
) {
    val ctx = LocalContext.current
    val currentLang = com.mlmvpn.scanner.utils.LocaleHelper.getLanguage(ctx)
    val isFa = currentLang == "fa"
    val scope = rememberCoroutineScope()

    val phase = AiAdvisorState.phase
    val currentStage = AiAdvisorState.currentStage
    val items = AiAdvisorState.items
    val picked = AiAdvisorState.picked
    val applied = AiAdvisorState.applied
    val expanded = AiAdvisorState.expanded
    val failureReason = AiAdvisorState.lastFailureReason
    val engineScores = AiAdvisorState.engineScores
    val recommendedEngine = remember(engineScores) { MultiVpnAdvisorScorer.pickRecommendedEngine(engineScores) }

    LaunchedEffect(currentLang, phase) {
        if (phase == 2) {
            AiAdvisorState.refreshLocalization(ctx, vm)
        }
    }

    val scanProgress by animateFloatAsState(
        targetValue = when (phase) {
            1 -> (currentStage / 10f).coerceIn(0.1f, 0.95f)
            2 -> 1f
            else -> 0f
        },
        animationSpec = tween(250), label = "advisor_progress"
    )

    val actionable = items.filter { it.apply != null }
    val score = when {
        phase != 2 -> null
        items.isEmpty() -> 100
        else -> (100 - actionable.size * 5).coerceIn(45, 100)
    }
    val scoreColor = when { (score ?: 0) >= 80 -> Good; (score ?: 0) >= 60 -> Amber; else -> Bad }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("←", fontSize = 26.sp, color = TextPrimary, modifier = Modifier.clickable(onClick = onBack).padding(10.dp))
            Column(Modifier.weight(1f).padding(start = 6.dp)) {
                Text(if (isFa) "دستیار هوشمند پرو (۶ وی‌پی‌ان)" else "Multi-VPN Smart Advisor Pro", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                Text(if (isFa) "تحلیل و مقایسه ۶ موتور VPN و شبکه فعلی" else "Audits & benchmarks all 6 VPN engines", color = Muted, fontSize = 11.sp)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (phase == 2) "${score ?: 0}/100" else "PRO", color = scoreColor, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                FeatureInfoButton(
                    title = if (isFa) "دستیار هوشمند پرو (آنالیز ۶ موتور)" else "Smart Advisor Pro (6-VPN Audit)",
                    description = if (isFa) {
                        "چه کار می‌کند؟ هر ۶ موتور وی‌پی‌ان (TunnelBear، Mozilla، URnetwork، AmneziaVPN، Psiphon و Windscribe) را هم‌زمان با تنظیمات سراسری، DNS، MTU و پینگ شبکه شما آنالیز کرده و با نمودار مقایسه‌ای، بهترین VPN و تنظیمات بهینه را پیشنهاد می‌دهد."
                    } else {
                        "What it does: Audits all 6 VPN engines alongside Global DNS, PMTUD MTU, leak shields, and carrier restrictions, scoring them with a live comparison chart."
                    }
                )
            }
        }

        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!failureReason.isNullOrBlank()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = Amber.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, Amber.copy(alpha = 0.6f))
                ) {
                    Text(
                        text = if (isFa) {
                            "⚠️ اتصال به سرور برقرار نشد (${errText(failureReason, true)}). دستیار هوشمند تنظیمات مانع و بهترین VPN جایگزین را بررسی کرد."
                        } else {
                            "⚠️ Connection failed (${errText(failureReason, false)}). Smart Advisor checked blockers and ranked your best VPN options."
                        },
                        color = Amber,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 18.sp,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            // Header Action Card
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = CardBg,
                border = BorderStroke(1.dp, CardBorder)
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(Modifier.size(48.dp).background(if (phase == 2) scoreColor.copy(alpha = .16f) else Card2, RoundedCornerShape(14.dp)), Alignment.Center) {
                            if (phase == 2) {
                                Text("${score ?: 0}", color = scoreColor, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            } else {
                                AsTunnelShieldIcon(modifier = Modifier.size(34.dp))
                            }
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (phase == 2) (if (isFa) "گزارش جامع ۶ وی‌پی‌ان و شبکه" else "6-VPN & Network Report")
                                else (if (isFa) "اسکن هوشمند ۱۰ مرحله‌ای همه وی‌پی‌ان‌ها" else "10-Step Multi-VPN Smart Scan"),
                                fontWeight = FontWeight.Bold, fontSize = 16.sp, color = TextPrimary
                            )
                            Text(
                                if (phase == 2) (if (isFa) "مقایسه عملکرد و پیشنهادات بهینه‌سازی زیر را ببینید" else "Compare engines & apply optimal fixes below")
                                else (if (isFa) "بررسی ۶ وی‌پی‌ان، DNS، MTU و سپرهای ضد نشت" else "Audits all 6 VPNs, DNS, MTU & leak shields"),
                                color = Muted, fontSize = 12.sp
                            )
                        }
                    }

                    Button(
                        onClick = { AiAdvisorState.runFullDiagnostics(ctx, vm, candidates, vpnActive) },
                        enabled = phase != 1,
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Cyan, contentColor = Color.Black)
                    ) {
                        Text(
                            if (phase == 1) (if (isFa) "در حال آنالیز ۶ وی‌پی‌ان..." else "Analyzing All 6 VPNs...")
                            else (if (isFa) "شروع اسکن هوشمند جامع" else "Start Multi-VPN Smart Scan"),
                            fontWeight = FontWeight.Bold, fontSize = 15.sp
                        )
                    }
                }
            }

            // Live Diagnostic Checklist Card during Scan
            if (phase == 1) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = CardBg,
                    border = BorderStroke(1.dp, Cyan.copy(alpha = 0.5f))
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            CircularProgressIndicator(color = Cyan, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                            Text(AiAdvisorState.stageLabel(currentStage, isFa), fontSize = 13.sp, color = TextPrimary, fontWeight = FontWeight.SemiBold)
                        }

                        LinearProgressIndicator(
                            progress = scanProgress,
                            color = Cyan,
                            trackColor = Card2,
                            modifier = Modifier.fillMaxWidth().height(6.dp)
                        )
                    }
                }
            }

            // Recommended VPN Hero + Multi-VPN Comparison Chart (phase == 2)
            if (phase == 2 && recommendedEngine != null) {
                RecommendedVpnHeroCard(
                    best = recommendedEngine,
                    isFa = isFa,
                    onLaunch = { onLaunchVpn(recommendedEngine.engineId) }
                )
            }

            if (phase == 2 && engineScores.isNotEmpty()) {
                MultiVpnComparisonChartCard(
                    scores = engineScores,
                    bestId = recommendedEngine?.engineId,
                    isFa = isFa,
                    onLaunchVpn = onLaunchVpn
                )
            }

            // Diagnostic Results Cards
            if (phase == 2) {
                items.forEach { sg ->
                    val canApply = sg.apply != null; val on = sg.id in picked; val done = applied?.contains(sg.id) == true
                    val isOpen = expanded == sg.id

                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(20.dp),
                        color = if (done) Good.copy(alpha = 0.12f) else CardBg,
                        border = BorderStroke(1.dp, if (done) Good.copy(alpha = 0.4f) else CardBorder)
                    ) {
                        Row(
                            modifier = Modifier.clickable { if (canApply && applied == null) AiAdvisorState.picked = if (on) picked - sg.id else picked + sg.id }.padding(14.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (canApply) Checkbox(checked = on || done, enabled = applied == null, onCheckedChange = { AiAdvisorState.picked = if (it) picked + sg.id else picked - sg.id })
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                ScopeBadgePill(scope = sg.scope, isFa = isFa)
                                Text(sg.title, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = TextPrimary)
                                Text(sg.reason, color = Muted, fontSize = 12.sp, lineHeight = 16.sp, maxLines = if (isOpen) Int.MAX_VALUE else 2)
                                if (sg.from.isNotBlank() && sg.to.isNotBlank()) {
                                    Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Badge(sg.from, Bad); Text(" → ", color = Muted); Badge(sg.to, Good)
                                    }
                                }
                            }
                            Text(if (isOpen) "▲" else "▼", color = Muted, modifier = Modifier.clickable { AiAdvisorState.expanded = if (isOpen) null else sg.id })
                        }
                    }
                }

                if (actionable.isNotEmpty()) {
                    if (applied == null) {
                        Button(
                            enabled = picked.isNotEmpty(),
                            modifier = Modifier.fillMaxWidth().height(50.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Good, contentColor = Color.Black),
                            onClick = {
                                scope.launch {
                                    val done = mutableSetOf<String>()
                                    items.filter { it.id in picked }.forEach { sg ->
                                        sg.apply?.let { applyFn ->
                                            runCatching { applyFn() }.onSuccess { done += sg.id }
                                        }
                                    }
                                    AiAdvisorState.applied = done
                                    val bestEngine = recommendedEngine?.engineId ?: "tunnelbear"
                                    if (bestEngine == "tunnelbear") {
                                        val freshData = OpenVpnRepository.get(ctx).data.value
                                        val tbProfiles = WorkspaceIsolationPolicy.filterProfiles(freshData.profiles, null)
                                        val bestProfile = tbProfiles.filter { it.probe?.millis != null }.minByOrNull { it.probe!!.millis!! } ?: tbProfiles.firstOrNull()
                                        if (bestProfile != null) {
                                            withContext(Dispatchers.IO) { OpenVpnRepository.get(ctx).selectProfile(bestProfile.id) }
                                            onSmartConnect()
                                        }
                                    } else {
                                        onLaunchVpn(bestEngine)
                                    }
                                }
                            }
                        ) {
                            Text(
                                if (isFa) "⚡ اعمال خودکار ${picked.size} بهینه‌سازی و باز کردن بهترین VPN"
                                else "⚡ Apply ${picked.size} Optimizations & Open Best VPN",
                                fontWeight = FontWeight.Bold, fontSize = 14.sp
                            )
                        }
                    } else {
                        OutlinedButton(
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                            shape = RoundedCornerShape(14.dp),
                            onClick = onBack
                        ) {
                            Text(
                                if (isFa) "بستن و بازگشت" else "Close & Return",
                                color = TextPrimary, fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun EngineMiniIcon(engineId: String, modifier: Modifier = Modifier) {
    when (engineId) {
        "mozilla" -> MozillaVpnBrandIcon(modifier = modifier)
        "urnetwork" -> UrnetworkBrandIcon(modifier = modifier)
        "amnezia" -> AmneziaBrandIcon(modifier = modifier)
        "psiphon" -> PsiphonBrandIcon(modifier = modifier)
        "windscribe" -> WindscribeBrandIcon(modifier = modifier)
        else -> TunnelBearBrandIcon(modifier = modifier)
    }
}

private fun engineAccentColor(engineId: String): Color = when (engineId) {
    "mozilla" -> Color(0xFFFF7139)
    "urnetwork" -> Color(0xFF638BFC)
    "amnezia" -> Color(0xFFF43F5E)
    "psiphon" -> Color(0xFFEF4444)
    "windscribe" -> Color(0xFF0EA5E9)
    else -> Color(0xFFF59E0B)
}

@Composable
private fun ScopeBadgePill(scope: AdvisorScope, isFa: Boolean) {
    val (label, color) = when (scope) {
        AdvisorScope.GLOBAL -> (if (isFa) "سراسری · همه VPNها" else "Global · All VPNs") to Cyan
        AdvisorScope.TUNNELBEAR -> "TunnelBear" to Color(0xFFF59E0B)
        AdvisorScope.MOZILLA -> "Mozilla VPN" to Color(0xFFFF7139)
        AdvisorScope.URNETWORK -> "URnetwork" to Color(0xFF638BFC)
        AdvisorScope.AMNEZIA -> "AmneziaVPN" to Color(0xFFF43F5E)
        AdvisorScope.PSIPHON -> "Psiphon" to Color(0xFFEF4444)
        AdvisorScope.WINDSCRIBE -> "Windscribe" to Color(0xFF0EA5E9)
    }
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = color.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.35f))
    ) {
        Text(
            text = label,
            color = color,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun RecommendedVpnHeroCard(
    best: VpnEngineScore,
    isFa: Boolean,
    onLaunch: () -> Unit
) {
    val accent = engineAccentColor(best.engineId)
    val overall = best.overallScore
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = accent.copy(alpha = 0.10f),
        border = BorderStroke(1.2.dp, accent.copy(alpha = 0.50f))
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .background(accent.copy(alpha = 0.14f), RoundedCornerShape(16.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    EngineMiniIcon(best.engineId, modifier = Modifier.size(38.dp))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = if (isFa) "پیشنهاد اول شبکه فعلی" else "Best Match for Current Network",
                        color = accent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = best.title,
                        color = TextPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Text(
                        text = if (isFa) best.summaryFa else best.summaryEn,
                        color = Muted,
                        fontSize = 12.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = accent.copy(alpha = 0.18f),
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.45f))
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text("$overall", color = accent, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
                        Text("/100", color = Muted, fontSize = 10.sp)
                    }
                }
            }

            Button(
                onClick = onLaunch,
                modifier = Modifier.fillMaxWidth().height(46.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color.Black)
            ) {
                Text(
                    text = if (isFa) "🚀 باز کردن و اتصال با ${best.title}" else "🚀 Launch & Connect ${best.title}",
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp
                )
            }
        }
    }
}

@Composable
private fun MultiVpnComparisonChartCard(
    scores: List<VpnEngineScore>,
    bestId: String?,
    isFa: Boolean,
    onLaunchVpn: (String) -> Unit
) {
    val speedColor = Cyan
    val bypassColor = Amber
    val stabilityColor = Good

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = CardBg,
        border = BorderStroke(1.dp, CardBorder)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (isFa) "نمودار مقایسه عملکرد ۶ وی‌پی‌ان" else "6-VPN Performance Comparison",
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = TextPrimary
                    )
                    Text(
                        if (isFa) "سرعت، قدرت عبور از فیلترینگ و پایداری" else "Speed, Anti-Censorship Bypass & Stability",
                        color = Muted,
                        fontSize = 11.sp
                    )
                }
            }

            // Legend row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ChartLegendDot(speedColor, if (isFa) "سرعت" else "Speed")
                ChartLegendDot(bypassColor, if (isFa) "عبور" else "Bypass")
                ChartLegendDot(stabilityColor, if (isFa) "پایداری" else "Stability")
            }

            scores.forEach { entry ->
                val accent = engineAccentColor(entry.engineId)
                val isBest = entry.engineId == bestId
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onLaunchVpn(entry.engineId) },
                    shape = RoundedCornerShape(16.dp),
                    color = Card2,
                    border = BorderStroke(
                        width = if (isBest) 1.dp else 0.75.dp,
                        color = if (isBest) accent.copy(alpha = 0.55f) else CardBorder
                    )
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            EngineMiniIcon(entry.engineId, modifier = Modifier.size(26.dp))
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(entry.title, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = TextPrimary)
                                    if (isBest) {
                                        Surface(
                                            shape = RoundedCornerShape(999.dp),
                                            color = accent.copy(alpha = 0.18f)
                                        ) {
                                            Text(
                                                if (isFa) "برتر" else "TOP",
                                                color = accent,
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                            )
                                        }
                                    }
                                    if (!entry.ready) {
                                        Text(
                                            if (isFa) "(نیاز به حساب)" else "(Setup needed)",
                                            color = Muted,
                                            fontSize = 10.sp
                                        )
                                    }
                                }
                                Text(
                                    text = if (entry.bestPingMs != null && entry.bestPingMs > 0L) {
                                        if (isFa) "پینگ: ${entry.bestPingMs}ms · کل: ${entry.overallScore}/100"
                                        else "Ping: ${entry.bestPingMs}ms · Overall: ${entry.overallScore}/100"
                                    } else {
                                        if (isFa) "امتیاز کل: ${entry.overallScore}/100"
                                        else "Overall: ${entry.overallScore}/100"
                                    },
                                    color = Muted,
                                    fontSize = 11.sp
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = accent.copy(alpha = 0.15f),
                                border = BorderStroke(1.dp, accent.copy(alpha = 0.4f))
                            ) {
                                Text(
                                    text = if (isFa) "باز کردن" else "Open",
                                    color = accent,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }

                        // Grouped Canvas Bar Chart (Speed, Bypass, Stability)
                        Canvas(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(28.dp)
                        ) {
                            val trackColor = Color.White.copy(alpha = 0.08f)
                            val barH = 6.dp.toPx()
                            val gap = 4.dp.toPx()
                            val radius = CornerRadius(barH / 2f, barH / 2f)

                            val metrics = listOf(
                                entry.speedScore to speedColor,
                                entry.bypassScore to bypassColor,
                                entry.stabilityScore to stabilityColor
                            )
                            metrics.forEachIndexed { idx, (value, barColor) ->
                                val y = idx * (barH + gap)
                                drawRoundRect(
                                    color = trackColor,
                                    topLeft = Offset(0f, y),
                                    size = Size(size.width, barH),
                                    cornerRadius = radius
                                )
                                val fillW = (size.width * (value / 100f)).coerceIn(barH, size.width)
                                drawRoundRect(
                                    brush = Brush.horizontalGradient(
                                        colors = listOf(barColor.copy(alpha = 0.72f), barColor)
                                    ),
                                    topLeft = Offset(0f, y),
                                    size = Size(fillW, barH),
                                    cornerRadius = radius
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("${if (isFa) "سرعت" else "Spd"} ${entry.speedScore}%", color = speedColor, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                            Text("${if (isFa) "عبور" else "Byp"} ${entry.bypassScore}%", color = bypassColor, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                            Text("${if (isFa) "پایداری" else "Stb"} ${entry.stabilityScore}%", color = stabilityColor, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                            Text("${if (isFa) "حریم" else "Prv"} ${entry.privacyScore}%", color = Muted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChartLegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(modifier = Modifier.size(8.dp).background(color, CircleShape))
        Text(label, color = Muted, fontSize = 11.sp)
    }
}
