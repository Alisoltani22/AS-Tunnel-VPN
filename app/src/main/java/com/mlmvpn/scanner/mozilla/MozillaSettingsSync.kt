package com.mlmvpn.scanner.mozilla

import com.mlmvpn.scanner.openvpn.DnsConfig
import com.mlmvpn.scanner.openvpn.DnsMode
import com.mlmvpn.scanner.openvpn.DnsPair
import com.mlmvpn.scanner.openvpn.DnsStore
import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure translation from TunnelBearVPN's unified network/security preferences to the Go core's
 * config JSON (`GET /api/settings` -> `PUT /api/settings`) plus the FxA WebChannel bridge.
 *
 * OpenVPN-only settings (Multi-Hop, XOR 384KB buffer, UDP/TCP/SmartRelay, TunnelBear accounts)
 * are intentionally excluded here so they remain untouched.
 */
object MozillaSettingsSync {

    val DEFAULT_DNS_SERVERS = listOf(
        "https://1.1.1.1/dns-query",
        "https://8.8.8.8/dns-query",
        "https://9.9.9.9/dns-query"
    )

    val DEFAULT_PLAIN_DNS_SERVERS = listOf(
        "1.1.1.1",
        "8.8.8.8",
        "9.9.9.9"
    )

    private val CONCRETE_TRANSPORTS = setOf("h2", "h3", "h1")

    private val DOH_MAP = mapOf(
        "1.1.1.1" to "https://1.1.1.1/dns-query",
        "1.0.0.1" to "https://1.1.1.1/dns-query",
        "8.8.8.8" to "https://dns.google/dns-query",
        "8.8.4.4" to "https://dns.google/dns-query",
        "9.9.9.9" to "https://dns.quad9.net/dns-query",
        "149.112.112.112" to "https://dns.quad9.net/dns-query",
        "94.140.14.14" to "https://dns.adguard-dns.com/dns-query",
        "94.140.15.15" to "https://dns.adguard-dns.com/dns-query",
        "208.67.222.222" to "https://doh.opendns.com/dns-query",
        "208.67.220.220" to "https://doh.opendns.com/dns-query",
        "208.67.222.220" to "https://doh.opendns.com/dns-query",
        "208.67.220.222" to "https://doh.opendns.com/dns-query",
        "185.228.168.9" to "https://doh.cleanbrowsing.org/doh/family-filter/",
        "185.228.169.9" to "https://doh.cleanbrowsing.org/doh/family-filter/",
        "76.76.2.0" to "https://freedns.controld.com/p0",
        "76.76.10.0" to "https://freedns.controld.com/p0",
        "194.242.2.2" to "https://dns.mullvad.net/dns-query",
        "194.242.2.3" to "https://dns.mullvad.net/dns-query"
    )

    /**
     * Resolves `"auto"` or user-selected transport into a concrete Go core transport (`h2`, `h3`, or `h1`).
     * Go core validates `proxy.transport` strictly against those 3 values.
     */
    fun resolveEffectiveTransport(
        mozillaTransport: String,
        stealthAntiDpi: Boolean,
        isWifi: Boolean,
        transportOverride: String? = null
    ): String {
        if (!transportOverride.isNullOrBlank() && transportOverride in CONCRETE_TRANSPORTS) {
            return transportOverride
        }
        if (mozillaTransport in CONCRETE_TRANSPORTS) {
            return mozillaTransport
        }
        // Smart "auto" selection:
        // - Anti-DPI hello_split only operates on TLS/TCP ("h2"/"h1"), so prefer "h2" when Anti-DPI is ON.
        // - On open Wi-Fi without Anti-DPI, try low-latency "h3" (Go core automatically falls back to h2 if UDP is blocked).
        // - On cellular data, prefer reliable "h2" uTLS.
        return when {
            stealthAntiDpi -> "h2"
            isWifi -> "h3"
            else -> "h2"
        }
    }

    fun autoTransportFallback(
        currentEffective: String,
        stealthAntiDpi: Boolean
    ): String = when (currentEffective) {
        "h3" -> "h2"
        "h2" -> if (stealthAntiDpi) "h1" else "h1"
        else -> "h2"
    }

    /**
     * Private and Iran sanction-bypass DNS IPs are unreachable or unreliable from global Mozilla
     * PoPs / direct Go bootstrap; skip them and fall back to global DoH resolvers.
     */
    fun isPrivateOrIranSanctionDns(ip: String): Boolean {
        val trimmed = ip.trim()
        if (!DnsStore.valid(trimmed)) return true
        val parts = trimmed.split('.').map { it.toInt() }
        val a = parts[0]
        val b = parts[1]
        if (a == 10 || a == 127 || a == 0) return true
        if (a == 169 && b == 254) return true
        if (a == 172 && b in 16..31) return true
        if (a == 192 && b == 168) return true
        // Iran sanction-bypass resolvers (Shecan, Electro, Begzar, Shelter, Shatel)
        if ((a == 178 && b == 22) ||
            (a == 185 && (b == 51 || b == 55)) ||
            (a == 78 && b == 157) ||
            (a == 94 && b == 103) ||
            (a == 85 && b == 15)
        ) return true
        return false
    }

    fun resolveDnsServers(
        dnsConfig: DnsConfig,
        smartPair: DnsPair?,
        dohEnabled: Boolean
    ): List<String> {
        val rawIps: List<String> = when (dnsConfig.mode) {
            DnsMode.OFF -> emptyList()
            DnsMode.MANUAL -> listOfNotNull(
                dnsConfig.primary.trim().takeIf { it.isNotEmpty() },
                dnsConfig.secondary.trim().takeIf { it.isNotEmpty() }
            )
            DnsMode.SMART -> smartPair?.list ?: listOf("1.1.1.1", "8.8.8.8")
        }
        val cleanIps = rawIps.filterNot(::isPrivateOrIranSanctionDns).distinct()
        if (cleanIps.isEmpty()) {
            return if (dohEnabled) DEFAULT_DNS_SERVERS else DEFAULT_PLAIN_DNS_SERVERS
        }

        return if (dohEnabled) {
            cleanIps.map { ip -> DOH_MAP[ip] ?: ip }.distinct()
        } else {
            cleanIps
        }
    }

    /**
     * Mutates a copy of [baseConfig] (preserving every field TunnelBearVPN does not manage)
     * with TunnelBearVPN's live MTU, IPv6/WebRTC, Anti-DPI hello-split, DNS/DoH, and routing rules.
     */
    fun applyTunnelBearSettingsToConfig(
        baseConfig: JSONObject,
        activeMtu: Int,
        blockIpv6: Boolean,
        webrtcProtect: Boolean,
        stealthAntiDpi: Boolean,
        dnsConfig: DnsConfig,
        smartPair: DnsPair?,
        dohEnabled: Boolean,
        mozillaTransport: String = "auto",
        autoSwitchAccounts: Boolean = true,
        switchThresholdPercent: Int = 95,
        isWifi: Boolean = true,
        transportOverride: String? = null,
        helloSplitOverride: String? = null
    ): JSONObject {
        val out = JSONObject(baseConfig.toString())

        val tun = out.optJSONObject("tun") ?: JSONObject()
        tun.put("mtu", activeMtu.coerceIn(1280, 1500))
        out.put("tun", tun)

        val proxy = out.optJSONObject("proxy") ?: JSONObject()
        proxy.put("ip_version", if (blockIpv6 || webrtcProtect) "ipv4" else "auto")
        proxy.put(
            "transport",
            resolveEffectiveTransport(
                mozillaTransport = mozillaTransport,
                stealthAntiDpi = stealthAntiDpi,
                isWifi = isWifi,
                transportOverride = transportOverride
            )
        )
        out.put("proxy", proxy)

        val accounts = out.optJSONObject("accounts") ?: JSONObject()
        val threshold = if (autoSwitchAccounts) switchThresholdPercent.coerceIn(50, 99).toDouble() else 100.0
        accounts.put("switch_threshold_percent", threshold)
        out.put("accounts", accounts)

        val network = out.optJSONObject("network") ?: JSONObject()
        network.put("hello_split", helloSplitOverride ?: if (stealthAntiDpi) "sni" else "auto")
        out.put("network", network)

        val dns = out.optJSONObject("dns") ?: JSONObject()
        val servers = JSONArray()
        resolveDnsServers(dnsConfig, smartPair, dohEnabled).forEach { servers.put(it) }
        dns.put("servers", servers)
        dns.put("fallback_to_system", true)
        out.put("dns", dns)

        // GeoSite/GeoIP .dat routing inside Go core is disabled; bypassLan and bypassIranianWebsites
        // are enforced directly at the Android VpnService TUN level via IpCidrExclusion.
        val routing = out.optJSONObject("routing") ?: JSONObject()
        routing.put("enabled", false)
        out.put("routing", routing)

        return out
    }
}

/**
 * Pure parser for Firefox Accounts (FxA) WebChannel messages captured inside the sign-in WebView.
 */
sealed class FxaWebChannelAction {
    data class ReplyJs(val script: String) : FxaWebChannelAction()
    data class SessionCaptured(val email: String, val sessionToken: String) : FxaWebChannelAction()
}

class FxaWebChannelHandler {
    private var lastToken: String = ""

    fun reset() {
        lastToken = ""
    }

    fun handleRawMessage(rawJson: String): FxaWebChannelAction? {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        if (root.optString("kind") != "webchannel") return null
        val detail = root.optJSONObject("detail") ?: return null
        val id = detail.optString("id", "")
        val message = detail.optJSONObject("message") ?: return null
        if (id.isEmpty()) return null
        val command = message.optString("command", "")
        val messageId = message.opt("messageId")
        return when (command) {
            "fxaccounts:fxa_status" -> {
                val data = JSONObject()
                    .put("capabilities", JSONObject())
                    .put("signedInUser", JSONObject.NULL)
                FxaWebChannelAction.ReplyJs(buildReplyScript(id, messageId, command, data))
            }
            "fxaccounts:can_link_account" -> {
                val data = JSONObject().put("ok", true)
                FxaWebChannelAction.ReplyJs(buildReplyScript(id, messageId, command, data))
            }
            "fxaccounts:login", "fxaccounts:oauth_login" -> {
                val data = message.optJSONObject("data") ?: return null
                val token = (data.optString("sessionToken", "").ifEmpty { data.optString("token", "") })
                if (!TOKEN_PATTERN.matches(token) || token == lastToken) return null
                lastToken = token
                val email = data.optString("email", "")
                FxaWebChannelAction.SessionCaptured(email = email, sessionToken = token)
            }
            else -> null
        }
    }

    companion object {
        private val TOKEN_PATTERN = Regex("^[0-9a-fA-F]{64}$")

        fun buildHookJs(): String = """
            (function () {
              if (window.__armanHooked) return;
              window.__armanHooked = true;
              var send = function (o) { try { ArmanFxa.postMessage(JSON.stringify(o)); } catch (e) {} };
              var onChannel = function (e) {
                var d = e.detail;
                if (typeof d === 'string') { try { d = JSON.parse(d); } catch (e) { return; } }
                if (d && d.message) send({ kind: 'webchannel', detail: d });
              };
              window.addEventListener('WebChannelMessageToChrome', onChannel);
              document.addEventListener('WebChannelMessageToChrome', onChannel);
              window.__armanReply = function (id, messageId, command, data) {
                var detail = { id: id, message: { messageId: messageId, command: command, data: data } };
                window.dispatchEvent(new CustomEvent('WebChannelMessageToContent', { detail: detail }));
                document.dispatchEvent(new CustomEvent('WebChannelMessageToContent', { detail: detail }));
              };
            })();
        """.trimIndent()

        fun buildReplyScript(id: String, messageId: Any?, command: String, data: JSONObject): String {
            val idJson = JSONObject.quote(id)
            val msgIdJson = when (messageId) {
                null, JSONObject.NULL -> "null"
                is Number, is Boolean -> messageId.toString()
                else -> JSONObject.quote(messageId.toString())
            }
            val cmdJson = JSONObject.quote(command)
            return "window.__armanReply && window.__armanReply($idJson, $msgIdJson, $cmdJson, $data);"
        }
    }
}
