package com.mlmvpn.scanner.urnetwork

import org.junit.Assert.*
import org.junit.Test

class UrnetworkIntegrationTest {

    @Test
    fun sortLocations_pinsFavoritesFirstEvenAfterPingSorting() {
        val locs = listOf(
            UrnetworkLocation(id = "de", name = "Germany", countryCode = "DE", providerCount = 40, pingMs = 45),
            UrnetworkLocation(id = "us", name = "United States", countryCode = "US", providerCount = 120, pingMs = 190),
            UrnetworkLocation(id = "jp", name = "Japan", countryCode = "JP", providerCount = 30, pingMs = -1),
            UrnetworkLocation(id = "nl", name = "Netherlands", countryCode = "NL", providerCount = 60, pingMs = 80),
            UrnetworkLocation(id = "fr", name = "France", countryCode = "FR", providerCount = 20, pingMs = -1, pingError = "NO_PROVIDER")
        )

        val sorted = UrnetworkPingCache.sortLocations(locs, favoriteIds = setOf("us", "jp"))

        // Starred favorites pinned at top (responding favorite 'us' before untested favorite 'jp')
        assertEquals("us", sorted[0].id)
        assertEquals("jp", sorted[1].id)
        // Non-starred sorted by lowest ping, then untested, then failed
        assertEquals("de", sorted[2].id)
        assertEquals("nl", sorted[3].id)
        assertEquals("fr", sorted[4].id)
    }

    @Test
    fun isCacheValid_respectsTtlNetworkKeyAndRespondingNodes() {
        val now = 1_700_000_000_000L
        val activeLocs = listOf(
            UrnetworkLocation(id = "de", name = "Germany", countryCode = "DE", pingMs = 55)
        )
        val noPingLocs = listOf(
            UrnetworkLocation(id = "de", name = "Germany", countryCode = "DE", pingMs = -1)
        )

        assertTrue(
            UrnetworkPingCache.isCacheValid(
                nowMs = now,
                lastScanTimeMs = now - 5 * 60_000L,
                cacheMinutes = 15,
                currentNetworkKey = "wifi:HomeNet",
                cachedNetworkKey = "wifi:HomeNet",
                locations = activeLocs
            )
        )

        // Expired TTL
        assertFalse(
            UrnetworkPingCache.isCacheValid(
                nowMs = now,
                lastScanTimeMs = now - 20 * 60_000L,
                cacheMinutes = 15,
                currentNetworkKey = "wifi:HomeNet",
                cachedNetworkKey = "wifi:HomeNet",
                locations = activeLocs
            )
        )

        // Network changed
        assertFalse(
            UrnetworkPingCache.isCacheValid(
                nowMs = now,
                lastScanTimeMs = now - 2 * 60_000L,
                cacheMinutes = 15,
                currentNetworkKey = "cell:Irancell",
                cachedNetworkKey = "wifi:HomeNet",
                locations = activeLocs
            )
        )

        // No responding concrete node
        assertFalse(
            UrnetworkPingCache.isCacheValid(
                nowMs = now,
                lastScanTimeMs = now - 2 * 60_000L,
                cacheMinutes = 15,
                currentNetworkKey = "wifi:HomeNet",
                cachedNetworkKey = "wifi:HomeNet",
                locations = noPingLocs
            )
        )
    }

    @Test
    fun availabilityCounts_andPickBestServer_handleMixedStates() {
        val locs = listOf(
            UrnetworkLocation(id = "best", bestAvailable = true, name = "Best"),
            UrnetworkLocation(id = "nl", name = "Netherlands", countryCode = "NL", providerCount = 30, pingMs = 95, stable = true),
            UrnetworkLocation(id = "de", name = "Germany", countryCode = "DE", providerCount = 50, pingMs = 42, stable = true),
            UrnetworkLocation(id = "uk", name = "United Kingdom", countryCode = "GB", providerCount = 70, pingMs = -1),
            UrnetworkLocation(id = "tr", name = "Turkey", countryCode = "TR", providerCount = 10, pingMs = -1, pingError = "NO_PROVIDER")
        )

        val (active, failed, untested) = UrnetworkPingCache.availabilityCounts(locs)
        assertEquals(2, active)
        assertEquals(1, failed)
        assertEquals(2, untested)

        val picked = UrnetworkPingCache.pickBestServer(locs)
        assertEquals("de", picked?.id)

        val pickedExcludingDe = UrnetworkPingCache.pickBestServer(locs, excludeIds = setOf("de"))
        assertEquals("nl", pickedExcludingDe?.id)
    }

    @Test
    fun serializeAndApplyCachedPings_roundTripPreservesLatencies() {
        val scanned = listOf(
            UrnetworkLocation(id = "best", bestAvailable = true, name = "Best", pingMs = 10),
            UrnetworkLocation(id = "de", name = "Germany", countryCode = "DE", pingMs = 64),
            UrnetworkLocation(id = "tr", name = "Turkey", countryCode = "TR", pingMs = -1, pingError = "NO_PROVIDER")
        )
        val raw = UrnetworkPingCache.serialize(scanned)

        val fresh = listOf(
            UrnetworkLocation(id = "de", name = "Germany", countryCode = "DE"),
            UrnetworkLocation(id = "tr", name = "Turkey", countryCode = "TR"),
            UrnetworkLocation(id = "us", name = "United States", countryCode = "US")
        )
        val hydrated = UrnetworkPingCache.applyCachedPings(fresh, raw)

        assertEquals(64, hydrated[0].pingMs)
        assertTrue(hydrated[0].cached)
        assertEquals("NO_PROVIDER", hydrated[1].pingError)
        assertTrue(hydrated[1].cached)
        assertEquals(-1, hydrated[2].pingMs)
        assertFalse(hydrated[2].cached)
    }

    @Test
    fun tunnelConfigAndStatusSnapshot_roundTripJsonAndClampMtu() {
        val cfg = UrnetworkTunnelConfig(
            activeMtu = 1380,
            blockIpv6 = true,
            webrtcProtect = true,
            killSwitch = true,
            perAppEnabled = true,
            perAppPackages = listOf("com.example.app"),
            dnsMode = "SMART",
            dnsPrimary = "1.1.1.1",
            dnsSecondary = "8.8.8.8",
            dohEnabled = true
        )
        val decodedCfg = UrnetworkTunnelConfig.fromJson(cfg.toJson())
        assertEquals(cfg, decodedCfg)

        val clampedLow = UrnetworkTunnelConfig.fromJson(cfg.copy(activeMtu = 900).toJson())
        assertEquals(1280, clampedLow.activeMtu)

        val snap = UrnetworkStatusSnapshot(
            coreReady = true,
            serviceRunning = true,
            phase = UrnetworkVpnPhase.CONNECTED,
            exitIp = "185.220.101.1",
            exitCountryCode = "DE",
            exitCountryName = "Germany",
            exitCity = "Frankfurt",
            exitIsp = "Hetzner",
            livePingMs = 48L,
            account = UrnetworkAccountState(signedIn = true, networkName = "MyMesh", verified = true),
            balance = UrnetworkBalance(startBalanceByteCount = 1000L, availableByteCount = 250L, usedBalanceByteCount = 750L, isLoaded = true),
            perf = UrnetworkPerfConfig(windowType = "quality", postQuantum = true),
            protocol = UrnetworkProtocolConfig(vlessEnabled = true, ipFamilyPolicy = 1L)
        )
        val decodedSnap = UrnetworkStatusSnapshot.fromJson(snap.toJson())
        assertEquals(snap.exitIp, decodedSnap.exitIp)
        assertEquals("Hetzner", decodedSnap.exitIsp)
        assertEquals(UrnetworkVpnPhase.CONNECTED, decodedSnap.phase)
        assertEquals("MyMesh", decodedSnap.account.networkName)
        assertEquals(0.25f, decodedSnap.balance.remainingRatio, 0.001f)
        assertTrue(decodedSnap.perf.postQuantum)
        assertEquals(1L, decodedSnap.protocol.ipFamilyPolicy)

        val proBal = UrnetworkBalance(isPro = true, startBalanceByteCount = 0L, availableByteCount = 0L)
        assertEquals(1f, proBal.remainingRatio, 0.001f)
    }

    @Test
    fun perfDefaults_andProtocolTransportRoundTrip() {
        val defaultPerf = UrnetworkPerfConfig()
        assertFalse(defaultPerf.allowDirect)
        assertTrue(defaultPerf.postQuantum)
        assertEquals("auto", defaultPerf.windowType)

        val decodedDefaultPerf = UrnetworkPerfConfig.fromJson(org.json.JSONObject())
        assertFalse(decodedDefaultPerf.allowDirect)
        assertTrue(decodedDefaultPerf.postQuantum)

        val proto = UrnetworkProtocolConfig(
            vlessEnabled = true,
            vlessLink = "vless://uuid@example.com:443",
            vlessSummary = "example.com:443",
            controlDohUrls = listOf("https://cloudflare-dns.com/dns-query"),
            ipFamilyPolicy = 1L,
            ipFamilyStatus = "IPv4",
            transportMode = "h1",
            activeTransportMode = "h1",
            transportStatusSummary = "active=h1"
        )
        val decodedProto = UrnetworkProtocolConfig.fromJson(proto.toJson())
        assertEquals("h1", decodedProto.transportMode)
        assertEquals("h1", decodedProto.activeTransportMode)
        assertEquals("active=h1", decodedProto.transportStatusSummary)
        assertEquals(1L, decodedProto.ipFamilyPolicy)
    }

    @Test
    fun savedAccountSummary_andAccountStore_persistSettingsAndMultipleAccounts() {
        val tmpDir = java.nio.file.Files.createTempDirectory("ur_store_test").toFile()
        try {
            val store = UrnetworkAccountStore(tmpDir)

            // 1. Settings persistence
            val savedSettings = store.updateSettings {
                it.copy(
                    windowType = "quality",
                    allowDirect = false,
                    postQuantum = true,
                    transportMode = "h1",
                    ipFamilyPolicy = 1L,
                    vlessEnabled = true,
                    vlessLink = "vless://test@host:443",
                    controlDohSet = true,
                    controlDohUrls = listOf("https://dns.google/dns-query")
                )
            }
            assertEquals("h1", savedSettings.transportMode)

            // Reload from disk with a new store instance
            val reloadedStore = UrnetworkAccountStore(tmpDir)
            val loadedSettings = reloadedStore.loadSettings()
            assertEquals("quality", loadedSettings.windowType)
            assertFalse(loadedSettings.allowDirect)
            assertTrue(loadedSettings.postQuantum)
            assertEquals("h1", loadedSettings.transportMode)
            assertEquals(1L, loadedSettings.ipFamilyPolicy)
            assertTrue(loadedSettings.vlessEnabled)
            assertEquals(listOf("https://dns.google/dns-query"), loadedSettings.controlDohUrls)

            // 2. Guest account + Email account side by side
            val guest = reloadedStore.upsertAccount(
                networkId = "net_guest_1",
                networkName = "critic-repair-25",
                userAuth = "",
                isGuest = true,
                isPro = false,
                verified = false,
                byJwt = "jwt_guest_1",
                byClientJwt = "cjwt_guest_1",
                availableBytes = 30L * 1024L * 1024L * 1024L,
                startBytes = 30L * 1024L * 1024L * 1024L
            )
            assertTrue(guest.summary.isActive)
            assertTrue(guest.summary.hasUsableQuota())

            val email = reloadedStore.upsertAccount(
                networkId = "net_email_1",
                networkName = "MyEmailMesh",
                userAuth = "user@example.com",
                isGuest = false,
                isPro = false,
                verified = true,
                byJwt = "jwt_email_1",
                byClientJwt = "cjwt_email_1",
                availableBytes = 0L,
                usedBytes = 5000L,
                startBytes = 5000L
            )
            assertTrue(email.summary.isActive)
            assertFalse(email.summary.hasUsableQuota())
            assertEquals(2, reloadedStore.listSummaries().size)

            // 3. Summary JSON round-trip
            val roundTripped = UrnetworkSavedAccountSummary.fromJson(guest.summary.toJson())
            assertEquals(guest.summary.id, roundTripped.id)
            assertEquals("critic-repair-25", roundTripped.networkName)

            // 4. Switch back to guest & verify persistence
            val switched = UrnetworkAccountStore(tmpDir).switchActive(guest.summary.id)
            assertNotNull(switched)
            assertEquals("jwt_guest_1", switched?.byJwt)
            assertEquals(guest.summary.id, UrnetworkAccountStore(tmpDir).getActiveAccount()?.summary?.id)

            // 5. Upgrade guest in-place via replaceAccountId
            reloadedStore.upsertAccount(
                networkId = "net_guest_1",
                networkName = "upgraded-mesh",
                userAuth = "upgraded@example.com",
                isGuest = false,
                isPro = false,
                verified = true,
                byJwt = "jwt_upgraded_1",
                replaceAccountId = guest.summary.id
            )
            assertEquals(2, reloadedStore.listSummaries().size)
            assertEquals("upgraded@example.com", reloadedStore.getAccount(guest.summary.id)?.summary?.userAuth)

            // 6. Update metadata & remove account
            reloadedStore.updateActiveMetadata(availableBytes = 12345L)
            assertEquals(12345L, reloadedStore.getActiveAccount()?.summary?.availableBytes)
            assertTrue(reloadedStore.removeAccount(email.summary.id))
            assertEquals(1, reloadedStore.listSummaries().size)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun dnsSanitizer_stripsIranSanctionAndPrivateDns_andProbeValidityRequiresRealProvidersWhenSignedIn() {
        // Strips Iranian sanction / hijacked & private RFC1918 / loopback DNS and falls back to public resolvers
        assertEquals(
            listOf("1.1.1.1", "8.8.8.8"),
            UrnetworkDnsSanitizer.sanitizeRemoteDns("10.10.34.34", "192.168.1.1")
        )
        assertEquals(
            listOf("1.1.1.1", "8.8.8.8"),
            UrnetworkDnsSanitizer.sanitizeRemoteDns("127.0.0.1", "10.0.0.1")
        )
        // Keeps clean public resolvers
        assertEquals(
            listOf("1.1.1.1", "9.9.9.9"),
            UrnetworkDnsSanitizer.sanitizeRemoteDns("1.1.1.1", "9.9.9.9")
        )
        // Partial sanitization keeps the clean one only
        assertEquals(
            listOf("9.9.9.9"),
            UrnetworkDnsSanitizer.sanitizeRemoteDns("10.10.34.36", "9.9.9.9")
        )

        // Probe validity: signed-in requires providerStatsCount > 0 (no fake fallback)
        assertEquals(
            -1,
            UrnetworkDnsSanitizer.resolveProbeValidity(
                hasSignedInJwt = true,
                providerStatsCount = 0,
                baseTcpRtt = 45,
                elapsedMs = 60,
                fallbackProviderCount = 25,
                matchDistance = 10
            )
        )
        val validSignedInRtt = UrnetworkDnsSanitizer.resolveProbeValidity(
            hasSignedInJwt = true,
            providerStatsCount = 12,
            baseTcpRtt = 40,
            elapsedMs = 80,
            fallbackProviderCount = 25,
            matchDistance = 10
        )
        assertEquals(60, validSignedInRtt)

        // Guest/unauthenticated can estimate via fallback provider stats + TCP RTT
        val guestRtt = UrnetworkDnsSanitizer.resolveProbeValidity(
            hasSignedInJwt = false,
            providerStatsCount = 0,
            baseTcpRtt = 50,
            elapsedMs = 0,
            fallbackProviderCount = 10,
            matchDistance = 20
        )
        assertEquals(70, guestRtt)
    }

    @Test
    fun ipcCommands_includeJwtLoginAndStoreHandlesWebAccounts() {
        assertEquals("jwt_login", UrnetworkIpc.CMD_JWT_LOGIN)
        val tmpDir = java.nio.file.Files.createTempDirectory("ur_web_test").toFile()
        try {
            val store = UrnetworkAccountStore(tmpDir)
            val webAcc = store.upsertAccount(
                networkId = "net_web_1",
                networkName = "my-ur-node",
                userAuth = "web@ur.io",
                isGuest = false,
                isPro = true,
                verified = true,
                byJwt = "hdr.pay.sig",
                byClientJwt = "chdr.cpay.csig"
            )
            assertFalse(webAcc.summary.isGuest)
            assertTrue(webAcc.summary.isPro)
            assertTrue(webAcc.summary.hasUsableQuota())
            assertEquals("net_web_1", store.getActiveAccount()?.summary?.networkId)
        } finally {
            tmpDir.deleteRecursively()
        }
    }
}
