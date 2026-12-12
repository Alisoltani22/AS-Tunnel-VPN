package com.mlmvpn.scanner.openvpn

/**
 * What a stored profile becomes at connect time. The stored text is never changed; these are
 * the edits the bundled core and this network need, applied fresh on every connect.
 */
object ProfileRuntime {
    const val TUNNELBEAR_TCP_PORT = 7011

    fun isTunnelBear(profile: Profile): Boolean =
        profile.remotes.any {
            it.host.contains("lazerpenguin.com", ignoreCase = true) ||
                it.host.contains("tunnelbear.com", ignoreCase = true)
        } || profile.name.contains("tunnelbear", ignoreCase = true)

    fun resolveDisplayProtocol(
        profile: Profile,
        transportMode: String
    ): String {
        return when (transportMode.lowercase()) {
            "tcp" -> "TCP"
            "udp" -> "UDP"
            else -> {
                val proto = profile.remotes.firstOrNull()?.protocol?.uppercase().orEmpty()
                if (proto.contains("TCP")) "TCP"
                else if (proto.contains("UDP")) "UDP"
                else "AUTO"
            }
        }
    }

    /**
     * @param mode "auto", "udp", or "tcp".
     * @param relayPort the loopback port of an [OpenVpnSplitRelay] that dials the server itself.
     */
    fun effective(
        profile: Profile,
        mode: String,
        relayPort: Int? = null,
        overrideHosts: List<String> = emptyList(),
        pfs: Boolean = false,
        mtu: Int? = null,
        @Suppress("UNUSED_PARAMETER") tcpNodelay: Boolean = false,
        xorScramble: Boolean = VpnPrefs.xorScramble.value,
        keepAliveHeartbeat: Boolean = VpnPrefs.keepAliveHeartbeat.value
    ): String {
        val raw = profile.config.replace("\r\n", "\n").split("\n")
        val lines = mutableListOf<String>()
        var inAuth = false
        for (l in raw) {
            val t = l.trim()
            if (t == "<auth-user-pass>") { inAuth = true; lines += "auth-user-pass"; continue }
            if (inAuth) { if (t == "</auth-user-pass>") inAuth = false; continue }
            lines += l
        }
        val directive = { l: String -> l.trim().substringBefore(' ').lowercase() }

        if (lines.none { directive(it) == "cipher" }) {
            val first = lines.firstOrNull { directive(it) == "data-ciphers" }
                ?.trim()?.substringAfter(' ')?.split(':')?.firstOrNull()?.trim()
            if (!first.isNullOrBlank()) lines.add("cipher $first")
        }

        val tb = isTunnelBear(profile)

        if ((mode == "tcp" || mode == "auto" || relayPort != null) && tb) {
            var hasProto = false
            for (i in lines.indices) {
                val t = lines[i].trim()
                when (directive(t)) {
                    "proto" -> { lines[i] = "proto tcp-client"; hasProto = true }
                    "remote" -> {
                        val parts = t.split(Regex("\\s+"))
                        if (parts.size >= 2) {
                            lines[i] = when {
                                relayPort != null -> "remote 127.0.0.1 $relayPort tcp-client"
                                overrideHosts.isNotEmpty() -> overrideHosts.joinToString("\n") { "remote $it $TUNNELBEAR_TCP_PORT tcp-client" }
                                else -> "remote ${parts[1]} $TUNNELBEAR_TCP_PORT tcp-client"
                            }
                        }
                    }
                    "explicit-exit-notify" -> lines[i] = ""
                }
            }
            if (!hasProto) lines.add("proto tcp-client")
        } else if (mode == "tcp" || relayPort != null) {
            var hasProto = false
            for (i in lines.indices) {
                val t = lines[i].trim()
                when (directive(t)) {
                    "proto" -> { lines[i] = "proto tcp-client"; hasProto = true }
                    "explicit-exit-notify" -> lines[i] = ""
                    "remote" -> {
                        if (overrideHosts.isNotEmpty()) {
                            val parts = t.split(Regex("\\s+"))
                            if (parts.size >= 2) {
                                val port = parts.getOrNull(2) ?: ""
                                val proto = parts.getOrNull(3)?.takeIf { it.contains("tcp", ignoreCase = true) } ?: ""
                                lines[i] = overrideHosts.joinToString("\n") { "remote $it $port $proto".trimEnd() }
                            }
                        }
                    }
                }
            }
            if (!hasProto) lines.add("proto tcp-client")
        } else if (mode == "udp") {
            var hasProto = false
            for (i in lines.indices) {
                val t = lines[i].trim()
                when (directive(t)) {
                    "proto" -> { lines[i] = "proto udp"; hasProto = true }
                    "remote" -> {
                        if (overrideHosts.isNotEmpty()) {
                            val parts = t.split(Regex("\\s+"))
                            if (parts.size >= 2) {
                                val port = parts.getOrNull(2) ?: ""
                                val proto = parts.getOrNull(3)?.takeIf { it.contains("udp", ignoreCase = true) } ?: ""
                                lines[i] = overrideHosts.joinToString("\n") { "remote $it $port $proto".trimEnd() }
                            }
                        }
                    }
                }
            }
            if (!hasProto) lines.add("proto udp")
        } else {
            // "auto" mode for non-TunnelBear profiles: replace host with resolved IPs, preserving original ports and protocols
            for (i in lines.indices) {
                val t = lines[i].trim()
                if (directive(t) == "remote") {
                    if (overrideHosts.isNotEmpty()) {
                        val parts = t.split(Regex("\\s+"))
                        if (parts.size >= 2) {
                            val port = parts.getOrNull(2) ?: ""
                            val proto = parts.getOrNull(3) ?: ""
                            lines[i] = overrideHosts.joinToString("\n") { "remote $it $port $proto".trimEnd() }
                        }
                    }
                }
            }
        }

        if (pfs) {
            lines.removeAll { directive(it) == "tls-version-min" || directive(it) == "tls-cipher" }
            lines.add("tls-version-min 1.2")
            lines.add("tls-cipher TLS-ECDHE-ECDSA-WITH-AES-256-GCM-SHA384:TLS-ECDHE-RSA-WITH-AES-256-GCM-SHA384:TLS-DHE-RSA-WITH-AES-256-GCM-SHA384:TLS-ECDHE-ECDSA-WITH-CHACHA20-POLY1305:TLS-ECDHE-RSA-WITH-CHACHA20-POLY1305")
        }

        if (mtu != null) {
            lines.removeAll { directive(it) == "tun-mtu" || directive(it) == "link-mtu" || directive(it) == "mssfix" || directive(it) == "fragment" }
            lines.add("tun-mtu $mtu")
            val targetMss = if (VpnPrefs.stealthAntiDpi.value) (mtu - 60).coerceAtLeast(536) else (mtu - 40).coerceAtLeast(536)
            lines.add("mssfix $targetMss")
        } else if (VpnPrefs.stealthAntiDpi.value) {
            lines.removeAll { directive(it) == "mssfix" }
            lines.add("mssfix 1300")
        }

        lines.removeAll { directive(it) == "sndbuf" || directive(it) == "rcvbuf" }
        if (xorScramble) {
            // Fixed 384 KB socket buffers + TCP padding tuning when Stealth Obfuscation is enabled
            lines.add("sndbuf 393216")
            lines.add("rcvbuf 393216")
        } else {
            // Let the OS strictly auto-tune buffers on high-bandwidth links
            lines.add("sndbuf 0")
            lines.add("rcvbuf 0")
        }

        if (keepAliveHeartbeat) {
            lines.removeAll { directive(it) == "ping" || directive(it) == "ping-restart" || directive(it) == "keepalive" }
            lines.add("keepalive 10 30")
            lines.add("persist-tun")
            lines.add("persist-key")
            lines.add("connect-retry-max 3")
        } else {
            lines.removeAll { directive(it) == "ping" || directive(it) == "ping-restart" || directive(it) == "connect-retry-max" }
            lines.add("ping 15")
            lines.add("ping-restart 60")
            lines.add("persist-tun")
            lines.add("persist-key")
            lines.add("connect-retry-max 3")
        }

        if (lines.none { directive(it) == "persist-tun" }) {
            lines.add("persist-tun")
        }

        return lines.joinToString("\n")
    }

}
