package com.mlmvpn.scanner

import com.mlmvpn.scanner.openvpn.IpCidrExclusion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

class IpCidrExclusionTest {

    @Test
    fun subtractLanAndIranFromDefaultRoute_producesDisjointSortedValidCidrs() {
        val exclusions = IpCidrExclusion.LAN_CIDRS + IpCidrExclusion.IRAN_CIDRS
        val result = IpCidrExclusion.subtractFromBase("0.0.0.0", 0, exclusions)

        assertTrue("Remainder routes must be non-empty", result.isNotEmpty())

        // Verify sorted and strictly disjoint intervals
        for (i in 0 until result.size - 1) {
            assertTrue(
                "Intervals must be strictly disjoint and ordered at index $i",
                result[i].end < result[i + 1].start
            )
        }

        // Verify LAN IPs are excluded
        val lanIps = listOf("192.168.1.1", "10.0.0.1", "172.16.5.10", "169.254.1.20")
        for (ip in lanIps) {
            assertFalse("LAN IP $ip must be excluded", result.any { IpCidrExclusion.containsIp(it, ip) })
        }

        // Verify Iranian IPs are excluded
        val iranIps = listOf("5.52.10.10", "178.22.70.10", "185.143.232.10", "78.157.42.100")
        for (ip in iranIps) {
            assertFalse("Iranian IP $ip must be excluded", result.any { IpCidrExclusion.containsIp(it, ip) })
        }

        // Verify public global IPs (including above 0x80000000) remain routed through VPN
        val globalIps = listOf("1.1.1.1", "8.8.8.8", "151.101.1.69", "198.51.100.42", "220.0.0.1")
        for (ip in globalIps) {
            assertTrue("Global IP $ip must remain included", result.any { IpCidrExclusion.containsIp(it, ip) })
        }
    }

    @Test
    fun subtractFromUpperHalf_handlesUnsigned32BitBoundaries() {
        val result = IpCidrExclusion.subtractFromBase(
            "128.0.0.0",
            1,
            listOf(IpCidrExclusion.Cidr("192.168.0.0", 16), IpCidrExclusion.Cidr("255.255.255.255", 32))
        )
        assertFalse(result.any { IpCidrExclusion.containsIp(it, "192.168.10.5") })
        assertFalse(result.any { IpCidrExclusion.containsIp(it, "255.255.255.255") })
        assertTrue(result.any { IpCidrExclusion.containsIp(it, "203.0.113.1") })
        assertTrue(result.any { IpCidrExclusion.containsIp(it, "128.0.0.1") })
    }

    @Test
    fun filterSafeExclusions_removesCidrCoveringProtectedVpnServerOrDns() {
        val exclusions = listOf(
            IpCidrExclusion.Cidr("178.22.64.0", 19), // covers 178.22.64.0 .. 178.22.95.255
            IpCidrExclusion.Cidr("192.168.0.0", 16)
        )
        val filtered = IpCidrExclusion.filterSafeExclusions(exclusions, listOf("178.22.70.50"))
        assertEquals(1, filtered.size)
        assertEquals("192.168.0.0", filtered.first().ip)
    }

    @Test
    fun isBroadIpv4Route_identifiesDefaultAndHalfDefaultRoutes() {
        assertTrue(IpCidrExclusion.isBroadIpv4Route("0.0.0.0", 0))
        assertTrue(IpCidrExclusion.isBroadIpv4Route("0.0.0.0", 1))
        assertTrue(IpCidrExclusion.isBroadIpv4Route("128.0.0.0", 1))
        assertFalse(IpCidrExclusion.isBroadIpv4Route("10.8.0.0", 24))
        assertFalse(IpCidrExclusion.isBroadIpv4Route("::", 0))
    }

    @Test
    fun prioritizeIpv4_prefersIpv4OverIpv6() {
        val v6 = InetAddress.getByName("2606:4700:4700::1111") as Inet6Address
        val v4 = InetAddress.getByName("1.1.1.1") as Inet4Address
        val picked = IpCidrExclusion.prioritizeIpv4(arrayOf(v6, v4))
        assertEquals(v4, picked)
    }
}
