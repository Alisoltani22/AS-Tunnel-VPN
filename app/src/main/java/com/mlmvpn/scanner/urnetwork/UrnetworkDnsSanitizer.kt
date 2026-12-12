package com.mlmvpn.scanner.urnetwork

object UrnetworkDnsSanitizer {

    fun isPrivateOrHijackedDns(ip: String): Boolean {
        val trimmed = ip.trim()
        if (trimmed.isEmpty()) return true
        if (trimmed.startsWith("10.") ||
            trimmed.startsWith("192.168.") ||
            trimmed.startsWith("127.") ||
            trimmed.startsWith("10.10.34.") ||
            trimmed.startsWith("0.0.0.0")
        ) {
            return true
        }
        val parts = trimmed.split(".")
        if (parts.size == 4) {
            val first = parts[0].toIntOrNull() ?: 0
            val second = parts[1].toIntOrNull() ?: 0
            if (first == 172 && second in 16..31) return true
        }
        return false
    }

    fun sanitizeRemoteDns(vararg rawDns: String): List<String> {
        val cleaned = rawDns.map { it.trim() }.filter { it.isNotEmpty() && !isPrivateOrHijackedDns(it) }
        return if (cleaned.isNotEmpty()) cleaned else listOf("1.1.1.1", "8.8.8.8")
    }

    fun resolveProbeValidity(
        hasSignedInJwt: Boolean,
        providerStatsCount: Int,
        baseTcpRtt: Int,
        elapsedMs: Long,
        fallbackProviderCount: Int,
        matchDistance: Int
    ): Int {
        if (hasSignedInJwt) {
            if (providerStatsCount <= 0) return -1
            if (baseTcpRtt == 40 && elapsedMs == 80L) return 60
            return if (baseTcpRtt > 0 && elapsedMs > 0) (baseTcpRtt + elapsedMs.toInt()) / 2 else 40
        } else {
            if (providerStatsCount <= 0 && fallbackProviderCount <= 0) return -1
            return baseTcpRtt + matchDistance
        }
    }
}
