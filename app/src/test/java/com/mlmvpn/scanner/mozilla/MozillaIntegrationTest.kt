package com.mlmvpn.scanner.mozilla

import com.mlmvpn.scanner.BackupRestoreManager
import com.mlmvpn.scanner.openvpn.DnsConfig
import com.mlmvpn.scanner.openvpn.DnsMode
import com.mlmvpn.scanner.openvpn.DnsPair
import com.mlmvpn.scanner.openvpn.IpCidrExclusion
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class MozillaIntegrationTest {

    @Test
    fun settingsSync_translatesMtuIpv6AntiDpiDnsAndPreservesUnknownKeys() {
        val base = JSONObject(
            """
            {
              "custom_flag": "keep_me",
              "dashboard": { "listen": "127.0.0.1:10820" },
              "tun": { "mtu": 1400, "extra": 42 },
              "proxy": { "country": "de", "ip_version": "auto" },
              "network": { "hello_split": "off" },
              "dns": { "servers": ["9.9.9.9"] },
              "routing": { "enabled": true }
            }
            """.trimIndent()
        )

        val updated = MozillaSettingsSync.applyTunnelBearSettingsToConfig(
            baseConfig = base,
            activeMtu = 1364,
            blockIpv6 = true,
            webrtcProtect = false,
            stealthAntiDpi = true,
            dnsConfig = DnsConfig(mode = DnsMode.SMART),
            smartPair = DnsPair("1.1.1.1", "178.22.122.100"),
            dohEnabled = true,
            mozillaTransport = "h3",
            autoSwitchAccounts = true,
            switchThresholdPercent = 85
        )

        assertEquals("keep_me", updated.getString("custom_flag"))
        assertEquals("127.0.0.1:10820", updated.getJSONObject("dashboard").getString("listen"))
        assertEquals(1364, updated.getJSONObject("tun").getInt("mtu"))
        assertEquals(42, updated.getJSONObject("tun").getInt("extra"))
        assertEquals("de", updated.getJSONObject("proxy").getString("country"))
        assertEquals("ipv4", updated.getJSONObject("proxy").getString("ip_version"))
        assertEquals("h3", updated.getJSONObject("proxy").getString("transport"))
        assertEquals(85.0, updated.getJSONObject("accounts").getDouble("switch_threshold_percent"), 0.01)
        assertEquals("sni", updated.getJSONObject("network").getString("hello_split"))
        assertFalse(updated.getJSONObject("routing").getBoolean("enabled"))

        val dnsServers = updated.getJSONObject("dns").getJSONArray("servers")
        assertEquals(1, dnsServers.length())
        assertEquals("https://1.1.1.1/dns-query", dnsServers.getString(0))
    }

    @Test
    fun settingsSync_autoSwitchOffWrites100AndClampsEnabledThreshold() {
        val disabled = MozillaSettingsSync.applyTunnelBearSettingsToConfig(
            baseConfig = JSONObject(),
            activeMtu = 1400,
            blockIpv6 = false,
            webrtcProtect = false,
            stealthAntiDpi = false,
            dnsConfig = DnsConfig(mode = DnsMode.OFF),
            smartPair = null,
            dohEnabled = true,
            autoSwitchAccounts = false,
            switchThresholdPercent = 80
        )
        assertEquals(100.0, disabled.getJSONObject("accounts").getDouble("switch_threshold_percent"), 0.01)

        val lowClamp = MozillaSettingsSync.applyTunnelBearSettingsToConfig(
            baseConfig = JSONObject(),
            activeMtu = 1400,
            blockIpv6 = false,
            webrtcProtect = false,
            stealthAntiDpi = false,
            dnsConfig = DnsConfig(mode = DnsMode.OFF),
            smartPair = null,
            dohEnabled = true,
            autoSwitchAccounts = true,
            switchThresholdPercent = 20
        )
        assertEquals(50.0, lowClamp.getJSONObject("accounts").getDouble("switch_threshold_percent"), 0.01)

        val highClamp = MozillaSettingsSync.applyTunnelBearSettingsToConfig(
            baseConfig = JSONObject(),
            activeMtu = 1400,
            blockIpv6 = false,
            webrtcProtect = false,
            stealthAntiDpi = false,
            dnsConfig = DnsConfig(mode = DnsMode.OFF),
            smartPair = null,
            dohEnabled = true,
            autoSwitchAccounts = true,
            switchThresholdPercent = 105
        )
        assertEquals(99.0, highClamp.getJSONObject("accounts").getDouble("switch_threshold_percent"), 0.01)
    }

    @Test
    fun settingsSync_usesAutoHelloSplitWhenAntiDpiOffAndValidatesTransport() {
        val base = JSONObject()
        val updatedAuto = MozillaSettingsSync.applyTunnelBearSettingsToConfig(
            baseConfig = base,
            activeMtu = 1400,
            blockIpv6 = false,
            webrtcProtect = false,
            stealthAntiDpi = false,
            dnsConfig = DnsConfig(mode = DnsMode.OFF),
            smartPair = null,
            dohEnabled = true,
            mozillaTransport = "h1",
            isWifi = true
        )
        assertEquals("auto", updatedAuto.getJSONObject("network").getString("hello_split"))
        assertEquals("auto", updatedAuto.getJSONObject("proxy").getString("ip_version"))
        assertEquals("h1", updatedAuto.getJSONObject("proxy").getString("transport"))

        // Unknown / "auto" transport resolves smartly:
        // - Wi-Fi + Anti-DPI OFF -> h3
        // - Cellular + Anti-DPI OFF -> h2
        // - Anti-DPI ON -> h2
        val updatedInvalidWifi = MozillaSettingsSync.applyTunnelBearSettingsToConfig(
            baseConfig = base,
            activeMtu = 1400,
            blockIpv6 = false,
            webrtcProtect = false,
            stealthAntiDpi = false,
            dnsConfig = DnsConfig(mode = DnsMode.OFF),
            smartPair = null,
            dohEnabled = true,
            mozillaTransport = "invalid_proto",
            isWifi = true
        )
        assertEquals("h3", updatedInvalidWifi.getJSONObject("proxy").getString("transport"))

        val updatedAutoCell = MozillaSettingsSync.applyTunnelBearSettingsToConfig(
            baseConfig = base,
            activeMtu = 1400,
            blockIpv6 = false,
            webrtcProtect = false,
            stealthAntiDpi = false,
            dnsConfig = DnsConfig(mode = DnsMode.OFF),
            smartPair = null,
            dohEnabled = true,
            mozillaTransport = "auto",
            isWifi = false
        )
        assertEquals("h2", updatedAutoCell.getJSONObject("proxy").getString("transport"))

        assertEquals(
            "h2",
            MozillaSettingsSync.resolveEffectiveTransport("auto", stealthAntiDpi = true, isWifi = true)
        )
        assertEquals(
            "h2",
            MozillaSettingsSync.autoTransportFallback("h3", stealthAntiDpi = false)
        )
        assertEquals(
            "h1",
            MozillaSettingsSync.autoTransportFallback("h2", stealthAntiDpi = true)
        )
    }

    @Test
    fun settingsSync_fallsBackToGlobalDohOrPlainDnsRespectingDohToggle() {
        val resolvedDoh = MozillaSettingsSync.resolveDnsServers(
            dnsConfig = DnsConfig(mode = DnsMode.MANUAL, primary = "178.22.122.100", secondary = "192.168.1.1"),
            smartPair = null,
            dohEnabled = true
        )
        assertEquals(MozillaSettingsSync.DEFAULT_DNS_SERVERS, resolvedDoh)

        val resolvedPlain = MozillaSettingsSync.resolveDnsServers(
            dnsConfig = DnsConfig(mode = DnsMode.OFF),
            smartPair = null,
            dohEnabled = false
        )
        assertEquals(MozillaSettingsSync.DEFAULT_PLAIN_DNS_SERVERS, resolvedPlain)
    }

    @Test
    fun fxaWebChannelHandler_repliesStatusAndCapturesSessionTokenOnce() {
        val handler = FxaWebChannelHandler()

        val statusAction = handler.handleRawMessage(
            """{"kind":"webchannel","detail":{"id":"fx_accounts","message":{"messageId":1,"command":"fxaccounts:fxa_status"}}}"""
        )
        assertTrue(statusAction is FxaWebChannelAction.ReplyJs)
        assertTrue((statusAction as FxaWebChannelAction.ReplyJs).script.contains("fxaccounts:fxa_status"))

        val linkAction = handler.handleRawMessage(
            """{"kind":"webchannel","detail":{"id":"fx_accounts","message":{"messageId":"2","command":"fxaccounts:can_link_account"}}}"""
        )
        assertTrue(linkAction is FxaWebChannelAction.ReplyJs)
        assertTrue((linkAction as FxaWebChannelAction.ReplyJs).script.contains("true"))

        val token = "0123456789abcdef".repeat(4)
        val loginRaw = """{"kind":"webchannel","detail":{"id":"fx_accounts","message":{"command":"fxaccounts:login","data":{"email":"user@example.com","sessionToken":"$token"}}}}"""
        val firstLogin = handler.handleRawMessage(loginRaw)
        assertTrue(firstLogin is FxaWebChannelAction.SessionCaptured)
        assertEquals("user@example.com", (firstLogin as FxaWebChannelAction.SessionCaptured).email)
        assertEquals(token, firstLogin.sessionToken)

        // Duplicate token must be suppressed
        assertNull(handler.handleRawMessage(loginRaw))
    }

    @Test
    fun jsonParser_parsesStatusLocationsAndAccounts() {
        val statusJson = JSONObject(
            """
            {
              "state": { "phase": "running", "address": "127.0.0.1:10808" },
              "proxy": { "country_code": "ch", "country_name": "Switzerland", "city_name": "Zurich", "started_at": "2026-11-25T10:00:00Z" },
              "exit": { "ipv4": "185.10.20.30", "country_code": "ch", "city": "Zurich" },
              "last_test": { "at": "2026-11-25T10:00:05Z", "ok": true, "total_ms": 142 },
              "accounts": { "total": 2, "ready": 1 },
              "selection": "ch",
              "connect_pending": false
            }
            """.trimIndent()
        )
        val st = MozillaJsonParser.parseStatus(statusJson)
        assertTrue(st.confirmedByTest())
        assertEquals(2, st.totalAccounts)
        assertEquals(142, st.lastTest?.totalMs)

        val loc = MozillaJsonParser.parseLocation(
            JSONObject("""{"code":"de","name":"Germany","city":"Frankfurt","recommended":true,"ping_ms":95,"cached":true}""")
        )
        assertTrue(loc.answered)
        assertTrue(loc.cached)
        assertEquals(95, loc.pingMs)

        val acc = MozillaJsonParser.parseAccount(
            JSONObject("""{"id":"a1","email":"a@b.c","status":"reauth_required","used_percent":42.5,"usage":{"unlimited":false,"limit_bytes":1000,"remaining_bytes":575}}""")
        )
        assertTrue(acc.needsSignIn)
        assertEquals(425L, acc.usage?.usedBytes)
    }

    @Test
    fun ipCidrExclusion_protectsMozillaTunAndFakeDns() {
        val lanAndIran = IpCidrExclusion.LAN_CIDRS + IpCidrExclusion.IRAN_CIDRS
        val safe = IpCidrExclusion.filterSafeExclusions(lanAndIran, listOf("172.19.0.1", "172.19.0.2"))
        // 172.16.0.0/12 contains 172.19.0.1 & 172.19.0.2, so filterSafeExclusions must exclude 172.16.0.0/12 (or split safely)
        for (cidr in safe) {
            val tunIp = IpCidrExclusion.ipToLong("172.19.0.1")
            val dnsIp = IpCidrExclusion.ipToLong("172.19.0.2")
            assertFalse("Protected TUN IP leaked into exclusion $cidr", tunIp in cidr.start..cidr.end)
            assertFalse("Protected FakeDNS IP leaked into exclusion $cidr", dnsIp in cidr.start..cidr.end)
        }
    }

    @Test
    fun pingCache_excludesSyntheticRowsValidatesExpiryNetworkAndPicksBest() {
        val rec = MozillaLocation(code = "REC", name = "Recommended", city = "", pingMs = 10)
        val fastest = MozillaLocation(code = "fastest", name = "Fastest", city = "", pingMs = 12)
        val de = MozillaLocation(code = "DE", name = "Germany", city = "Frankfurt", pingMs = 140)
        val nl = MozillaLocation(code = "NL", name = "Netherlands", city = "Amsterdam", pingMs = 95)
        val us = MozillaLocation(code = "US", name = "United States", city = "New York", pingMs = 0)
        val all = listOf(rec, fastest, de, nl, us)

        assertFalse(MozillaPingCache.isConcreteCountry(rec))
        assertFalse(MozillaPingCache.isConcreteCountry(fastest))
        assertTrue(MozillaPingCache.isConcreteCountry(de))

        // Best server ignores REC/fastest and picks NL (95ms)
        assertEquals("NL", MozillaPingCache.pickBestServer(all)?.code)
        // Excluding NL falls back to DE (140ms), ignoring US (0ms)
        assertEquals("DE", MozillaPingCache.pickBestServer(all, excludedCodes = setOf("nl"))?.code)

        // Cache validity checks: valid, expired, network changed, or no positive pings
        val now = 1_700_000_000_000L
        assertTrue(
            MozillaPingCache.isCacheValid(
                nowMs = now,
                lastScanTimeMs = now - 5 * 60_000L,
                cacheMinutes = 15,
                currentNetworkKey = "wifi:home",
                cachedNetworkKey = "wifi:home",
                locations = all
            )
        )
        assertFalse(
            MozillaPingCache.isCacheValid(
                nowMs = now,
                lastScanTimeMs = now - 20 * 60_000L,
                cacheMinutes = 15,
                currentNetworkKey = "wifi:home",
                cachedNetworkKey = "wifi:home",
                locations = all
            )
        )
        assertFalse(
            MozillaPingCache.isCacheValid(
                nowMs = now,
                lastScanTimeMs = now - 5 * 60_000L,
                cacheMinutes = 15,
                currentNetworkKey = "cell:mci",
                cachedNetworkKey = "wifi:home",
                locations = all
            )
        )
        assertFalse(
            MozillaPingCache.isCacheValid(
                nowMs = now,
                lastScanTimeMs = now - 5 * 60_000L,
                cacheMinutes = 15,
                currentNetworkKey = "wifi:home",
                cachedNetworkKey = "wifi:home",
                locations = listOf(rec, us)
            )
        )

        // Prioritize order: responded ascending (NL, DE), then US (priority), then AL (alphabetical)
        val al = MozillaLocation(code = "AL", name = "Albania", city = "Tirana", pingMs = 0)
        val ordered = MozillaPingCache.prioritizePingOrder(listOf(al, us, de, rec, nl))
        assertEquals(listOf("NL", "DE", "US", "AL"), ordered.map { it.code })

        // Roundtrip serialize + applyCachedPings
        val json = MozillaPingCache.serialize(all)
        val fresh = listOf(
            MozillaLocation(code = "de", name = "Germany", city = "Frankfurt", pingMs = 0),
            MozillaLocation(code = "nl", name = "Netherlands", city = "Amsterdam", pingMs = 0),
            MozillaLocation(code = "us", name = "United States", city = "New York", pingMs = 0)
        )
        val hydrated = MozillaPingCache.applyCachedPings(fresh, json)
        assertEquals(140, hydrated.first { it.code == "de" }.pingMs)
        assertTrue(hydrated.first { it.code == "de" }.cached)
        assertEquals(95, hydrated.first { it.code == "nl" }.pingMs)
        assertEquals(0, hydrated.first { it.code == "us" }.pingMs)
    }

    @Test
    fun backupRestore_zipsAndRestoresMozillaAccountsSafely() {
        val srcCore = Files.createTempDirectory("moz_src_core").toFile()
        val dstCore = Files.createTempDirectory("moz_dst_core").toFile()
        try {
            val accDir = File(srcCore, "accounts")
            val acc1 = File(accDir, "acc_123").apply { mkdirs() }
            File(accDir, "secret.key").writeText("secret-key-bytes")
            File(acc1, "account.json").writeText("""{"id":"acc_123","email":"user@mozilla.org"}""")
            File(acc1, "credentials.json").writeText("""{"token":"enc-token"}""")

            val zipBytes = BackupRestoreManager.zipMozillaAccountsDir(srcCore)
            assertNotNull(zipBytes)

            val restoredCount = BackupRestoreManager.extractMozillaAccountsZipFallback(dstCore, zipBytes!!)
            assertEquals(1, restoredCount)
            assertEquals("secret-key-bytes", File(dstCore, "accounts/secret.key").readText())
            assertTrue(File(dstCore, "accounts/acc_123/account.json").readText().contains("user@mozilla.org"))
            assertTrue(File(dstCore, "accounts/acc_123/credentials.json").readText().contains("enc-token"))

            // Ensure malicious traversal entries in ZIP are ignored
            val maliciousBaos = ByteArrayOutputStream()
            ZipOutputStream(maliciousBaos).use { zos ->
                zos.putNextEntry(ZipEntry("accounts/../../evil.txt"))
                zos.write("bad".toByteArray())
                zos.closeEntry()
            }
            val evilCount = BackupRestoreManager.extractMozillaAccountsZipFallback(dstCore, maliciousBaos.toByteArray())
            assertEquals(0, evilCount)
            assertFalse(File(dstCore, "evil.txt").exists())
        } finally {
            srcCore.deleteRecursively()
            dstCore.deleteRecursively()
        }
    }
}
