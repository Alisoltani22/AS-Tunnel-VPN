package com.mlmvpn.scanner.openvpn

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

class OpenVpnViewModel(app: Application) : AndroidViewModel(app) {
    private val state = MutableStateFlow<OpenVpnData?>(null)
    val data = state.asStateFlow()
    val message = MutableStateFlow<String?>(null)
    val testing = MutableStateFlow<Set<String>>(emptySet())
    /** How many servers the running measurement started with, for its progress bar. */
    val testTotal = MutableStateFlow(0)
    private var probes: Job? = null
    private val repo get() = OpenVpnRepository.get(getApplication())

    private val connectionMutex = kotlinx.coroutines.sync.Semaphore(1)
    val connectionState = OpenVpnRuntime.connection
    
    val failoverMessage = MutableStateFlow<String?>(null)

    init { 
        viewModelScope.launch(Dispatchers.IO) { repo.data.collect { state.value = it } } 
    }

    suspend fun startVpn(
        context: android.content.Context,
        profileId: String,
        accountId: String,
        entryProfileId: String? = null,
        workspaceId: String? = null
    ) = connectionMutex.withPermit {
        android.util.Log.d("OpenVpnViewModel", "Safe startVpn called for profile: $profileId, entry: $entryProfileId, account: $accountId, ws: $workspaceId")
        if (OpenVpnRuntime.connection.value.active) {
            android.util.Log.w("OpenVpnViewModel", "VPN already active, ignoring start request.")
            return@withPermit
        }
        val cleanWs = workspaceId?.takeIf { it.isNotBlank() }
        com.mlmvpn.scanner.quick.SmartConnector.manualDisconnectRequested.value = false
        com.mlmvpn.scanner.quick.SmartConnector.setActiveWorkspace(cleanWs)
        com.mlmvpn.scanner.quick.SmartConnector.ensureWatchdog(context.applicationContext)
        com.mlmvpn.scanner.quick.SmartConnector.resetFallbackAttemptCycle()
        val effectiveEntry = if (cleanWs == null) {
            entryProfileId?.takeIf { it.isNotBlank() && it != profileId }
                ?: if (VpnPrefs.hasValidMultiHopPair() && VpnPrefs.multiHopExitId.value == profileId) VpnPrefs.multiHopEntryId.value else null
        } else null
        OpenVpnRuntime.markConnectInitiated()
        OpenVpnRuntime.mutable.value = OpenVpnConnection(
            phase = ConnectionPhase.CONNECTING,
            profileId = profileId,
            accountId = accountId,
            multiHopEntryId = effectiveEntry,
            multiHopExitId = if (effectiveEntry != null) profileId else null,
            workspaceId = cleanWs
        )
        OpenVpnRuntime.connect(context, profileId, accountId, effectiveEntry, cleanWs)
    }

    suspend fun stopVpn(context: android.content.Context, userInitiated: Boolean = true) = connectionMutex.withPermit {
        android.util.Log.d("OpenVpnViewModel", "Safe stopVpn called (userInitiated=$userInitiated).")
        if (userInitiated) {
            com.mlmvpn.scanner.quick.SmartConnector.cancelOngoing(context.applicationContext)
        }
        OpenVpnRuntime.release(context.applicationContext)
        com.mlmvpn.scanner.quick.VpnTileService.refresh(context.applicationContext)
    }

    fun change(action: (OpenVpnRepository) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            try { action(repo) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { message.value = "SAVE_FAILED" }
        }
    }
    fun refresh() = change { r -> r.data.value.accounts.forEach { r.refreshAccount(it.id) } }
    fun import(uris: List<Uri>, bind: String? = null, workspaceId: String? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                require(uris.size <= 100)
                val resolver = getApplication<Application>().contentResolver
                val files = linkedMapOf<String, String>()
                var total = 0
                for ((index, uri) in uris.withIndex()) {
                    val rawName = runCatching {
                        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                            if (it.moveToFirst()) it.getString(0) else null
                        }
                    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "profile${index + 1}.ovpn"
                    var name = rawName.replace('/', '_').replace('\\', '_').trim().ifEmpty { "profile${index + 1}.ovpn" }.take(170)
                    if (name in files) name = "${index + 1}-$name".take(170)
                    val bytes = resolver.openInputStream(uri)?.use { stream ->
                        val buffer = java.io.ByteArrayOutputStream()
                        val chunk = ByteArray(8192)
                        while (true) {
                            val n = stream.read(chunk)
                            if (n < 0) break
                            require(buffer.size() + n <= ProfileImporter.MAX_BYTES)
                            buffer.write(chunk, 0, n)
                        }
                        buffer.toByteArray()
                    } ?: error("Unreadable file")
                    total += bytes.size
                    require(total <= 8_388_608)
                    val text = bytes.toString(Charsets.UTF_8)
                    val looksLikeProfile = Regex("(?m)^\\s*remote\\s+\\S+").containsMatchIn(text) &&
                        (Regex("(?m)^\\s*client\\s*$").containsMatchIn(text) || text.contains("<ca>"))
                    if (looksLikeProfile && !name.endsWith(".ovpn", true) && !name.endsWith(".ovpn.txt", true)) {
                        name = name.substringBeforeLast('.').ifEmpty { name } + ".ovpn"
                    }
                    files[name] = text
                }
                val (count, errors) = repo.importFiles(files, bind, workspaceId)
                message.value = if (errors.isEmpty()) "IMPORTED:$count" else "IMPORTED:$count\n" + errors.take(6).joinToString("\n")
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { message.value = "IMPORT_FAILED:" + e.javaClass.simpleName + (e.message?.let { ": " + it.take(80) } ?: "") }
        }
    }
    val dnsResults = MutableStateFlow<List<DnsResult>>(emptyList())
    val dnsTesting = MutableStateFlow(false)
    fun testDns(silent: Boolean = false): Job? {
        if (dnsTesting.value) return null
        dnsTesting.value = true
        return viewModelScope.launch {
            try {
                val r = DnsBench.measureAll()
                dnsResults.value = r
                DnsBench.pick(r)?.let { DnsStore.setSmart(it) } ?: run { if (!silent) message.value = "DNS_UNAVAILABLE" }
            } finally { dnsTesting.value = false }
        }
    }

    /** Adds servers from a https link to a .ovpn file, or from pasted profile text. */
    fun importLink(input: String, bind: String? = null, workspaceId: String? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val raw = input.trim()
                val files = linkedMapOf<String, String>()
                if (raw.startsWith("https://", true)) {
                    val conn = java.net.URL(raw).openConnection() as java.net.HttpURLConnection
                    conn.connectTimeout = 15_000; conn.readTimeout = 20_000
                    conn.setRequestProperty("User-Agent", "Mozilla/5.0")
                    val bytes = conn.inputStream.use { stream ->
                        val buffer = java.io.ByteArrayOutputStream(); val chunk = ByteArray(8192)
                        while (true) {
                            val n = stream.read(chunk); if (n < 0) break
                            require(buffer.size() + n <= ProfileImporter.MAX_BYTES); buffer.write(chunk, 0, n)
                        }
                        buffer.toByteArray()
                    }
                    val fromHeader = Regex("filename=\"?([^\";]+)").find(conn.getHeaderField("Content-Disposition") ?: "")?.groupValues?.get(1)
                    val base = (fromHeader ?: raw.substringBefore('?').substringAfterLast('/')).ifBlank { "server-link" }
                    files[base.substringBeforeLast('.', base).replace('/', '_').take(150).ifBlank { "server-link" } + ".ovpn"] = bytes.toString(Charsets.UTF_8)
                } else if (Regex("(?m)^\\s*remote\\s+\\S+").containsMatchIn(raw)) {
                    files["Pasted-" + (System.currentTimeMillis() % 100000) + ".ovpn"] = raw
                } else { message.value = "IMPORT_FAILED:" + getApplication<android.app.Application>().getString(com.mlmvpn.scanner.R.string.link_hint); return@launch }
                val (count, errors) = repo.importFiles(files, bind, workspaceId)
                message.value = if (errors.isEmpty()) "IMPORTED:$count" else "IMPORTED:$count\n" + errors.take(6).joinToString("\n")
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { message.value = "IMPORT_FAILED:" + e.javaClass.simpleName + (e.message?.let { ": " + it.take(80) } ?: "") }
        }
    }

    fun test(profiles: List<Profile>, workspaceId: String? = null): Job? {
        probes?.takeIf { it.isActive }?.let { return it }
        testing.value = profiles.map { it.id }.toSet()
        testTotal.value = testing.value.size
        val cleanWs = workspaceId?.takeIf { it.isNotBlank() }
        probes = viewModelScope.launch(Dispatchers.IO) {
            val semaphore = Semaphore(256)
            var completed = false
            try {
                coroutineScope {
                    profiles.map { p -> launch(Dispatchers.IO) {
                        semaphore.withPermit {
                            val result = OpenVpnLatency.measure(p)
                            repo.updateProfile(p.id) { it.withProbe(result) }
                            testing.value = testing.value - p.id
                        }
                    } }.joinAll()
                }
                completed = true
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { message.value = "TEST_FAILED" }
            finally {
                testing.value = emptySet()
                if (completed && profiles.isNotEmpty()) {
                    val now = System.currentTimeMillis()
                    val netKey = com.mlmvpn.scanner.quick.NetworkWatch.currentNetworkKey()
                    if (cleanWs != null) {
                        CustomVpnStore.setPingScanResult(getApplication(), cleanWs, now, netKey)
                    } else {
                        VpnPrefs.setLastPingScanTimeMs(getApplication(), now, netKey)
                        if (VpnPrefs.multiHopEnabled.value && VpnPrefs.multiHopMode.value == "smart") {
                            val candidates = com.mlmvpn.scanner.quick.SmartConnector.openVpnCandidates(repo.data.value, null)
                            MultiHopPolicy.resolveSmartPair(candidates)?.let { pair ->
                                VpnPrefs.setMultiHopEntryId(getApplication(), pair.entry.id)
                                VpnPrefs.setMultiHopExitId(getApplication(), pair.exit.id)
                            }
                        }
                    }
                }
            }
        }
        return probes
    }

    /** Pings the list; in smart-DNS mode the best DNS is picked right after. */
    fun testList(list: List<Profile>, refreshDns: Boolean) {
        viewModelScope.launch {
            test(list)?.join()
            if (refreshDns) testDns(silent = true)?.join()
        }
    }

    /** Pings one server on its own; it never clashes with the list test. */
    fun testOne(p: Profile) {
        if (p.id in testing.value) return
        testing.value = testing.value + p.id
        viewModelScope.launch {
            try {
                val result = OpenVpnLatency.measure(p)
                withContext(Dispatchers.IO) { repo.updateProfile(p.id) { it.withProbe(result) } }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { message.value = "TEST_FAILED" }
            finally {
                testing.value = testing.value - p.id
            }
        }
    }

    /** For smart connect: fresh pings (skipped when all are under a minute old), then the DNS pick if asked. */
    suspend fun prepareSmart(list: List<Profile>, refreshDns: Boolean) {
        val stale = System.currentTimeMillis() - 60_000L
        if (list.any { (it.probe?.checkedAt ?: 0L) < stale }) test(list)?.join()
        if (refreshDns) testDns(silent = true)?.join()
    }
    fun cancelTests() { probes?.cancel() }
}
