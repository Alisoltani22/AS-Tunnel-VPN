package com.mlmvpn.scanner

import com.mlmvpn.scanner.mozilla.MozillaLocation
import com.mlmvpn.scanner.mozilla.MozillaPingCache
import com.mlmvpn.scanner.openvpn.Account
import com.mlmvpn.scanner.openvpn.DAY_MS
import com.mlmvpn.scanner.quick.NetworkWatch
import com.mlmvpn.scanner.quick.ProtocolFallbackPolicy
import com.mlmvpn.scanner.windscribe.WindscribeAccount
import com.mlmvpn.scanner.windscribe.WindscribeLocation
import com.mlmvpn.scanner.windscribe.WindscribePingCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FeatureLogicTest {

    @Test
    fun nextProtocol_rotatesThroughUnusedProtocolsAndStopsWhenExhausted() {
        assertEquals("tcp", ProtocolFallbackPolicy.nextProtocol("auto", setOf("auto")))
        assertEquals("udp", ProtocolFallbackPolicy.nextProtocol("auto", setOf("auto", "tcp")))
        assertNull(ProtocolFallbackPolicy.nextProtocol("auto", setOf("auto", "tcp", "udp")))

        assertEquals("tcp", ProtocolFallbackPolicy.nextProtocol("udp", setOf("udp")))
        assertEquals("auto", ProtocolFallbackPolicy.nextProtocol("udp", setOf("udp", "tcp")))
        assertNull(ProtocolFallbackPolicy.nextProtocol("udp", setOf("udp", "tcp", "auto")))

        assertEquals("auto", ProtocolFallbackPolicy.nextProtocol("tcp", setOf("tcp")))
        assertEquals("udp", ProtocolFallbackPolicy.nextProtocol("tcp", setOf("tcp", "auto")))
        assertNull(ProtocolFallbackPolicy.nextProtocol("tcp", setOf("tcp", "auto", "udp")))
    }

    @Test
    fun shouldTriggerOnError_respectsManualDisconnectAndNonRecoverableErrors() {
        assertTrue(ProtocolFallbackPolicy.shouldTriggerOnError("CONNECTION_TIMEOUT", autoFallbackEnabled = true, userDisconnected = false))
        assertFalse(ProtocolFallbackPolicy.shouldTriggerOnError("CONNECTION_TIMEOUT", autoFallbackEnabled = false, userDisconnected = false))
        assertFalse(ProtocolFallbackPolicy.shouldTriggerOnError("CONNECTION_TIMEOUT", autoFallbackEnabled = true, userDisconnected = true))
        assertFalse(ProtocolFallbackPolicy.shouldTriggerOnError("AUTH_FAILED", autoFallbackEnabled = true, userDisconnected = false))
    }

    @Test
    fun networkWatch_detectsIranianCarriersAndFormatsDisplayLabels() {
        assertEquals("همراه اول (MCI)", NetworkWatch.mapCarrierName("43211", ""))
        assertEquals("ایرانسل (Irancell)", NetworkWatch.mapCarrierName("43235", ""))
        assertEquals("رایتل (Rightel)", NetworkWatch.mapCarrierName("43220", ""))
        assertEquals("شاتل موبایل (Shatel)", NetworkWatch.mapCarrierName("43208", ""))
        assertEquals("ایرانسل (Irancell)", NetworkWatch.mapCarrierName("", "MTN Irancell"))

        val wifiWithSsid = NetworkWatch.Info(kind = "Wi-Fi", operator = "MyHome_5G", isp = "شاتل", online = true)
        assertEquals("Wi-Fi · MyHome_5G", wifiWithSsid.displayLabel(false))

        val mobileCarrier = NetworkWatch.Info(kind = "Mobile", operator = "رایتل (Rightel)", online = true)
        assertEquals("Mobile · رایتل (Rightel)", mobileCarrier.displayLabel(false))
    }

    @Test
    fun multiVpnAdvisorScorer_weightsAndPicksBestEngine() {
        assertEquals(96, MultiVpnAdvisorScorer.scoreLatency(15L))
        assertEquals(96, MultiVpnAdvisorScorer.scoreLatency(80L))
        assertEquals(76, MultiVpnAdvisorScorer.scoreLatency(200L))
        assertEquals(60, MultiVpnAdvisorScorer.scoreLatency(310L))
        assertEquals(42, MultiVpnAdvisorScorer.scoreLatency(500L))
        assertEquals(45, MultiVpnAdvisorScorer.scoreLatency(null))

        val scores = MultiVpnAdvisorScorer.computeScores(
            tbServerCount = 0,
            tbBestPingMs = null,
            tbHasUsableAccount = false,
            antiDpiOn = true,
            autoProtocolFallback = true,
            mozServerCount = 24,
            mozBestPingMs = 75L,
            mozHasAccount = true,
            mozTransport = "auto",
            isWifi = false,
            urLocationCount = 30,
            urBestPingMs = 190L,
            urHasBalanceOrGuest = true,
            urTransport = "h3",
            urVlessEnabled = false,
            urPostQuantum = true,
            wsLocationCount = 34,
            wsBestPingMs = 110L,
            wsReady = true,
            wsTransport = "stealth",
            wsCircumvent = true
        )
        assertEquals(4, scores.size)

        val best = MultiVpnAdvisorScorer.pickRecommendedEngine(scores)
        assertNotNull(best)
        assertEquals("mozilla", best?.engineId)
        assertTrue(best!!.ready)
        assertTrue(best.overallScore > scores.first { it.engineId == "tunnelbear" }.overallScore)
    }

    @Test
    fun windscribe_quotaAndSortingBehaveCorrectly() {
        val now = 1_700_000_000_000L
        val wsAcc = WindscribeAccount("w1", "ProUser", username = "user", quotaBytes = 10L * 1024L * 1024L * 1024L, usedBytes = 5L * 1024L * 1024L * 1024L)
        assertTrue(wsAcc.hasUsableQuota(now))
        val wsLocs = listOf(
            WindscribeLocation("ws_de", "DE", "Frankfurt", "Germany", "de.windscribe.com", 443, "Stealth", pingMs = 85),
            WindscribeLocation("ws_us", "US", "New York", "USA", "us.windscribe.com", 443, "UDP", pingMs = 210)
        )
        val sortedWs = WindscribePingCache.sortLocations(wsLocs, favorites = setOf("ws_us"))
        assertEquals(listOf("ws_us", "ws_de"), sortedWs.map { it.id })
    }
}
