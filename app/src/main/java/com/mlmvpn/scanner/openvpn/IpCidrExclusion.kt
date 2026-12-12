package com.mlmvpn.scanner.openvpn

import java.net.Inet4Address
import java.net.InetAddress

/**
 * Pure unsigned 32-bit IPv4 CIDR arithmetic for Split Tunneling (Iranian Websites & LAN Bypass).
 *
 * - On Android 13+ (API 33+), [android.net.VpnService.Builder.excludeRoute] handles exclusions natively.
 * - On Android 7–12 (API 24–32), we subtract excluded CIDRs from broad IPv4 routes (prefix < 16,
 *   e.g. 0.0.0.0/0, 0.0.0.0/1, 128.0.0.0/1) and decompose the remainder into minimal power-of-2
 *   aligned CIDRs added via Builder.addRoute().
 */
object IpCidrExclusion {

    data class Cidr(val ip: String, val prefix: Int) {
        val start: Long
        val end: Long

        init {
            require(prefix in 0..32) { "Invalid IPv4 prefix: $prefix" }
            val raw = ipToLong(ip)
            val mask = prefixMask(prefix)
            start = raw and mask
            val size = 1L shl (32 - prefix)
            end = (start + size - 1L) and 0xFFFFFFFFL
        }
    }

    data class Interval(val start: Long, val end: Long)

    val LAN_CIDRS: List<Cidr> = listOf(
        Cidr("10.0.0.0", 8),
        Cidr("169.254.0.0", 16),
        Cidr("172.16.0.0", 12),
        Cidr("192.168.0.0", 16),
        Cidr("224.0.0.0", 4),
        Cidr("255.255.255.255", 32)
    )

    val IRAN_CIDRS: List<Cidr> = listOf(
        Cidr("2.144.0.0", 14), Cidr("2.176.0.0", 12), Cidr("5.22.0.0", 17), Cidr("5.23.112.0", 21),
        Cidr("5.52.0.0", 14), Cidr("5.56.128.0", 19), Cidr("5.61.0.0", 17), Cidr("5.74.0.0", 15),
        Cidr("5.106.0.0", 16), Cidr("5.112.0.0", 13), Cidr("5.120.0.0", 13), Cidr("5.134.128.0", 18),
        Cidr("5.144.128.0", 19), Cidr("5.160.0.0", 14), Cidr("5.190.0.0", 17), Cidr("5.198.128.0", 18),
        Cidr("5.200.0.0", 14), Cidr("5.208.0.0", 14), Cidr("5.212.0.0", 14), Cidr("5.216.0.0", 14),
        Cidr("5.220.0.0", 14), Cidr("5.232.0.0", 13), Cidr("31.2.128.0", 17), Cidr("31.7.64.0", 18),
        Cidr("31.24.200.0", 21), Cidr("31.25.88.0", 21), Cidr("31.47.32.0", 19), Cidr("31.56.0.0", 14),
        Cidr("31.130.168.0", 21), Cidr("37.27.0.0", 16), Cidr("37.32.0.0", 19), Cidr("37.63.128.0", 18),
        Cidr("37.98.0.0", 16), Cidr("37.114.128.0", 18), Cidr("37.137.0.0", 17), Cidr("37.148.0.0", 18),
        Cidr("37.152.128.0", 18), Cidr("37.156.0.0", 15), Cidr("37.191.64.0", 18), Cidr("37.228.128.0", 18),
        Cidr("37.254.0.0", 15), Cidr("45.82.136.0", 22), Cidr("46.32.0.0", 19), Cidr("46.62.128.0", 17),
        Cidr("46.100.0.0", 14), Cidr("46.143.0.0", 17), Cidr("46.167.128.0", 18), Cidr("46.209.0.0", 16),
        Cidr("46.224.0.0", 15), Cidr("46.245.64.0", 18), Cidr("62.60.128.0", 17), Cidr("62.102.128.0", 19),
        Cidr("62.193.0.0", 19), Cidr("77.36.128.0", 18), Cidr("77.77.64.0", 19), Cidr("77.81.144.0", 20),
        Cidr("77.104.64.0", 18), Cidr("77.237.64.0", 19), Cidr("77.238.112.0", 20), Cidr("78.38.0.0", 15),
        Cidr("78.109.192.0", 19), Cidr("78.110.112.0", 20), Cidr("78.157.32.0", 19), Cidr("79.127.0.0", 17),
        Cidr("79.132.192.0", 19), Cidr("79.175.128.0", 18), Cidr("80.66.176.0", 20), Cidr("80.71.112.0", 20),
        Cidr("80.75.0.0", 20), Cidr("80.191.0.0", 16), Cidr("80.210.0.0", 16), Cidr("80.249.112.0", 20),
        Cidr("80.253.144.0", 20), Cidr("81.12.0.0", 17), Cidr("81.28.32.0", 20), Cidr("81.31.144.0", 20),
        Cidr("81.90.144.0", 20), Cidr("81.91.128.0", 19), Cidr("82.99.192.0", 18), Cidr("82.115.0.0", 19),
        Cidr("83.120.0.0", 14), Cidr("84.47.192.0", 19), Cidr("84.241.0.0", 18), Cidr("85.9.64.0", 18),
        Cidr("85.15.0.0", 18), Cidr("85.133.128.0", 17), Cidr("85.185.0.0", 16), Cidr("85.198.0.0", 18),
        Cidr("86.55.0.0", 17), Cidr("86.57.0.0", 18), Cidr("86.104.0.0", 14), Cidr("87.107.0.0", 16),
        Cidr("87.247.160.0", 19), Cidr("87.248.128.0", 19), Cidr("88.135.32.0", 19), Cidr("89.32.0.0", 15),
        Cidr("89.42.192.0", 19), Cidr("89.144.128.0", 18), Cidr("89.165.0.0", 17), Cidr("89.196.0.0", 16),
        Cidr("89.198.0.0", 15), Cidr("89.219.192.0", 18), Cidr("89.221.80.0", 20), Cidr("89.235.64.0", 18),
        Cidr("91.92.192.0", 18), Cidr("91.98.0.0", 15), Cidr("91.106.64.0", 19), Cidr("91.108.128.0", 18),
        Cidr("91.133.128.0", 17), Cidr("91.184.64.0", 18), Cidr("91.212.160.0", 19), Cidr("91.229.216.0", 21),
        Cidr("91.243.160.0", 19), Cidr("91.251.0.0", 16), Cidr("92.42.48.0", 20), Cidr("92.50.0.0", 18),
        Cidr("92.61.176.0", 20), Cidr("92.114.16.0", 20), Cidr("92.242.192.0", 19), Cidr("92.246.128.0", 19),
        Cidr("93.88.0.0", 18), Cidr("93.110.0.0", 15), Cidr("93.112.0.0", 14), Cidr("93.116.0.0", 15),
        Cidr("93.118.0.0", 15), Cidr("93.126.0.0", 18), Cidr("93.190.64.0", 19), Cidr("94.74.128.0", 18),
        Cidr("94.101.176.0", 20), Cidr("94.139.160.0", 19), Cidr("94.182.0.0", 15), Cidr("94.232.168.0", 21),
        Cidr("94.241.128.0", 19), Cidr("95.38.0.0", 16), Cidr("95.64.0.0", 17), Cidr("95.80.128.0", 18),
        Cidr("95.82.0.0", 18), Cidr("95.156.240.0", 20), Cidr("109.74.224.0", 19), Cidr("109.94.160.0", 19),
        Cidr("109.110.160.0", 19), Cidr("109.122.192.0", 18), Cidr("109.125.128.0", 18), Cidr("109.162.128.0", 17),
        Cidr("109.203.128.0", 19), Cidr("109.225.128.0", 18), Cidr("109.230.96.0", 19), Cidr("113.203.0.0", 16),
        Cidr("128.65.176.0", 20), Cidr("128.140.160.0", 19), Cidr("130.185.72.0", 21), Cidr("130.255.192.0", 18),
        Cidr("134.255.160.0", 19), Cidr("141.11.0.0", 16), Cidr("146.59.0.0", 16), Cidr("149.202.0.0", 16),
        Cidr("151.232.0.0", 13), Cidr("151.240.0.0", 13), Cidr("158.58.184.0", 21), Cidr("164.138.128.0", 17),
        Cidr("171.22.24.0", 21), Cidr("172.80.0.0", 13), Cidr("176.9.0.0", 16), Cidr("176.62.160.0", 19),
        Cidr("176.65.192.0", 18), Cidr("176.101.48.0", 20), Cidr("176.102.232.0", 21), Cidr("176.121.64.0", 19),
        Cidr("176.221.64.0", 19), Cidr("178.21.112.0", 20), Cidr("178.22.64.0", 19), Cidr("178.131.0.0", 16),
        Cidr("178.173.128.0", 18), Cidr("178.215.168.0", 21), Cidr("178.239.144.0", 20), Cidr("178.252.128.0", 17),
        Cidr("185.2.12.0", 22), Cidr("185.4.28.0", 22), Cidr("185.8.172.0", 22), Cidr("185.10.60.0", 22),
        Cidr("185.11.68.0", 22), Cidr("185.12.52.0", 22), Cidr("185.13.228.0", 22), Cidr("185.17.240.0", 22),
        Cidr("185.18.212.0", 22), Cidr("185.20.168.0", 22), Cidr("185.23.128.0", 22), Cidr("185.37.52.0", 22),
        Cidr("185.49.84.0", 22), Cidr("185.51.200.0", 22), Cidr("185.55.224.0", 22), Cidr("185.73.0.0", 22),
        Cidr("185.88.152.0", 22), Cidr("185.94.96.0", 22), Cidr("185.97.116.0", 22), Cidr("185.105.236.0", 22),
        Cidr("185.110.188.0", 22), Cidr("185.112.32.0", 22), Cidr("185.113.56.0", 22), Cidr("185.116.160.0", 22),
        Cidr("185.120.136.0", 22), Cidr("185.126.0.0", 22), Cidr("185.128.136.0", 22), Cidr("185.136.120.0", 22),
        Cidr("185.141.104.0", 22), Cidr("185.143.232.0", 22), Cidr("185.147.160.0", 22), Cidr("185.159.152.0", 22),
        Cidr("185.162.40.0", 22), Cidr("185.166.104.0", 22), Cidr("185.173.104.0", 22), Cidr("185.179.168.0", 22),
        Cidr("185.186.116.0", 22), Cidr("185.187.84.0", 22), Cidr("185.192.112.0", 22), Cidr("185.202.112.0", 22),
        Cidr("185.206.92.0", 22), Cidr("185.208.172.0", 22), Cidr("185.211.56.0", 22), Cidr("185.213.164.0", 22),
        Cidr("185.226.116.0", 22), Cidr("185.231.112.0", 22), Cidr("185.235.40.0", 22), Cidr("185.239.104.0", 22),
        Cidr("188.0.128.0", 17), Cidr("188.34.0.0", 17), Cidr("188.75.64.0", 18), Cidr("188.121.96.0", 19),
        Cidr("188.136.128.0", 17), Cidr("188.158.0.0", 15), Cidr("188.208.0.0", 13), Cidr("188.229.0.0", 17),
        Cidr("188.240.32.0", 19), Cidr("188.245.0.0", 16), Cidr("188.253.0.0", 18), Cidr("192.15.0.0", 16),
        Cidr("193.19.96.0", 19), Cidr("193.34.48.0", 20), Cidr("193.104.224.0", 19), Cidr("193.105.232.0", 21),
        Cidr("193.151.128.0", 18), Cidr("193.176.240.0", 20), Cidr("193.189.112.0", 20), Cidr("194.33.104.0", 21),
        Cidr("194.60.192.0", 18), Cidr("194.126.192.0", 19), Cidr("194.147.140.0", 22), Cidr("194.225.0.0", 16),
        Cidr("195.110.32.0", 19), Cidr("195.146.32.0", 19), Cidr("195.181.24.0", 21), Cidr("195.211.40.0", 21),
        Cidr("212.16.64.0", 19), Cidr("212.33.192.0", 19), Cidr("212.50.224.0", 19), Cidr("212.80.0.0", 19),
        Cidr("212.86.64.0", 19), Cidr("212.95.128.0", 19), Cidr("213.108.224.0", 19), Cidr("213.176.0.0", 19),
        Cidr("213.176.64.0", 18), Cidr("213.195.48.0", 20), Cidr("213.207.192.0", 18), Cidr("213.217.32.0", 19),
        Cidr("213.233.160.0", 19), Cidr("217.11.16.0", 20), Cidr("217.24.144.0", 20), Cidr("217.25.48.0", 20),
        Cidr("217.66.192.0", 19), Cidr("217.144.96.0", 20), Cidr("217.146.208.0", 20), Cidr("217.172.96.0", 20),
        Cidr("217.174.16.0", 20), Cidr("217.218.0.0", 15)
    )

    fun isIpv4Address(address: String): Boolean {
        val parts = address.trim().split('.')
        if (parts.size != 4) return false
        return parts.all { p -> p.isNotEmpty() && p.length <= 3 && p.all(Char::isDigit) && (p.toIntOrNull() in 0..255) }
    }

    fun ipToLong(ip: String): Long {
        val parts = ip.trim().split('.')
        require(parts.size == 4) { "Invalid IPv4: $ip" }
        var res = 0L
        for (p in parts) {
            val v = p.toLongOrNull() ?: error("Invalid octet in $ip")
            require(v in 0L..255L) { "Octet out of range in $ip" }
            res = (res shl 8) or v
        }
        return res and 0xFFFFFFFFL
    }

    fun longToIp(v: Long): String {
        val u = v and 0xFFFFFFFFL
        return "${(u ushr 24) and 0xFF}.${(u ushr 16) and 0xFF}.${(u ushr 8) and 0xFF}.${u and 0xFF}"
    }

    fun prefixMask(prefix: Int): Long {
        if (prefix <= 0) return 0L
        if (prefix >= 32) return 0xFFFFFFFFL
        return (0xFFFFFFFFL shl (32 - prefix)) and 0xFFFFFFFFL
    }

    fun containsIp(cidr: Cidr, ip: String): Boolean {
        if (!isIpv4Address(ip)) return false
        val value = ipToLong(ip)
        return value in cidr.start..cidr.end
    }

    fun filterSafeExclusions(exclusions: List<Cidr>, protectedIps: List<String>): List<Cidr> {
        val validProtected = protectedIps.filter { isIpv4Address(it) }
        if (validProtected.isEmpty()) return exclusions
        return exclusions.filter { cidr -> validProtected.none { ip -> containsIp(cidr, ip) } }
    }

    fun mergeIntervals(intervals: List<Interval>): List<Interval> {
        if (intervals.isEmpty()) return emptyList()
        val sorted = intervals.sortedWith(compareBy<Interval> { it.start }.thenBy { it.end })
        val merged = mutableListOf<Interval>()
        var cur = sorted[0]
        for (i in 1 until sorted.size) {
            val next = sorted[i]
            if (next.start <= cur.end + 1L) {
                cur = Interval(cur.start, maxOf(cur.end, next.end))
            } else {
                merged.add(cur)
                cur = next
            }
        }
        merged.add(cur)
        return merged
    }

    fun subtractIntervals(base: Interval, excludedSortedMerged: List<Interval>): List<Interval> {
        val out = mutableListOf<Interval>()
        var cursor = base.start
        for (ex in excludedSortedMerged) {
            if (ex.end < cursor) continue
            if (ex.start > base.end) break
            if (ex.start > cursor) {
                out.add(Interval(cursor, minOf(base.end, ex.start - 1L)))
            }
            if (ex.end >= base.end) {
                return out
            }
            cursor = ex.end + 1L
        }
        if (cursor <= base.end) {
            out.add(Interval(cursor, base.end))
        }
        return out
    }

    fun intervalToCidrs(start: Long, end: Long): List<Cidr> {
        if (start > end) return emptyList()
        val out = mutableListOf<Cidr>()
        var cur = start and 0xFFFFFFFFL
        val limit = end and 0xFFFFFFFFL
        while (cur <= limit) {
            var shift = if (cur == 0L) 32 else java.lang.Long.numberOfTrailingZeros(cur).coerceAtMost(32)
            while (shift > 0) {
                val blockSize = 1L shl shift
                if (cur + blockSize - 1L <= limit) break
                shift--
            }
            val blockSize = 1L shl shift
            out.add(Cidr(longToIp(cur), 32 - shift))
            if (cur > 0xFFFFFFFFL - blockSize) break
            cur += blockSize
        }
        return out
    }

    /**
     * Subtracts [exclusions] from a broad base route (e.g. 0.0.0.0/0 or 0.0.0.0/1 + 128.0.0.0/1)
     * and returns the minimal set of aligned CIDRs covering everything except [exclusions].
     */
    fun subtractFromBase(baseIp: String, basePrefix: Int, exclusions: List<Cidr>): List<Cidr> {
        if (!isIpv4Address(baseIp) || basePrefix !in 0..32) return emptyList()
        val base = Cidr(baseIp, basePrefix)
        if (exclusions.isEmpty()) return listOf(base)
        val mergedExclusions = mergeIntervals(exclusions.map { Interval(it.start, it.end) })
        val remainders = subtractIntervals(Interval(base.start, base.end), mergedExclusions)
        return remainders.flatMap { intervalToCidrs(it.start, it.end) }
    }

    fun isBroadIpv4Route(address: String, prefix: Int): Boolean {
        return isIpv4Address(address) && prefix in 0..15
    }

    fun prioritizeIpv4(addresses: Array<InetAddress>): InetAddress? {
        return addresses.firstOrNull { it is Inet4Address } ?: addresses.firstOrNull()
    }
}
