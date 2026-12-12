package com.mlmvpn.scanner.urnetwork

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class UrnetworkPersistedSettings(
    val windowType: String = "auto",
    val allowDirect: Boolean = false,
    val postQuantum: Boolean = true,
    val provideControlMode: String = "never",
    val provideNetworkMode: String = "wifi",
    val transportMode: String = "auto",
    val ipFamilyPolicy: Long = 0L,
    val vlessEnabled: Boolean = false,
    val vlessLink: String = "",
    val controlDohSet: Boolean = false,
    val controlDohUrls: List<String> = emptyList()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("window_type", windowType)
        put("allow_direct", allowDirect)
        put("post_quantum", postQuantum)
        put("provide_control", provideControlMode)
        put("provide_network", provideNetworkMode)
        put("transport_mode", transportMode)
        put("ip_policy", ipFamilyPolicy)
        put("vless_enabled", vlessEnabled)
        put("vless_link", vlessLink)
        put("control_doh_set", controlDohSet)
        put("control_doh", JSONArray(controlDohUrls))
    }

    companion object {
        fun fromJson(o: JSONObject?): UrnetworkPersistedSettings {
            if (o == null) return UrnetworkPersistedSettings()
            val arr = o.optJSONArray("control_doh")
            val urls = buildList {
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        arr.optString(i).takeIf { it.isNotBlank() }?.let(::add)
                    }
                }
            }
            val rawTransport = o.optString("transport_mode", "auto").ifBlank { "auto" }
            val safeTransport = if (rawTransport in setOf("auto", "h1", "h3", "dns", "dnspump")) rawTransport else "auto"
            return UrnetworkPersistedSettings(
                windowType = o.optString("window_type", "auto").ifBlank { "auto" },
                allowDirect = o.optBoolean("allow_direct", false),
                postQuantum = o.optBoolean("post_quantum", true),
                provideControlMode = o.optString("provide_control", "never").ifBlank { "never" },
                provideNetworkMode = o.optString("provide_network", "wifi").ifBlank { "wifi" },
                transportMode = safeTransport,
                ipFamilyPolicy = o.optLong("ip_policy", 0L).coerceIn(0L, 2L),
                vlessEnabled = o.optBoolean("vless_enabled", false),
                vlessLink = o.optString("vless_link"),
                controlDohSet = o.optBoolean("control_doh_set", false),
                controlDohUrls = urls
            )
        }
    }
}

data class UrnetworkStoredAccount(
    val summary: UrnetworkSavedAccountSummary,
    val byJwt: String,
    val byClientJwt: String = ""
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("summary", summary.toJson())
        put("by_jwt", byJwt)
        put("by_client_jwt", byClientJwt)
    }

    companion object {
        fun fromJson(o: JSONObject): UrnetworkStoredAccount? {
            val sumObj = o.optJSONObject("summary") ?: return null
            val jwt = o.optString("by_jwt").trim()
            if (jwt.isBlank()) return null
            val summary = UrnetworkSavedAccountSummary.fromJson(sumObj)
            if (summary.id.isBlank()) return null
            return UrnetworkStoredAccount(
                summary = summary,
                byJwt = jwt,
                byClientJwt = o.optString("by_client_jwt").trim()
            )
        }
    }
}

/**
 * Persistent vault inside `:urnetwork`'s `filesDir/urnetwork` storing:
 * - [settings.json]: URnetwork performance, transport, IP family, VLESS, and DoH settings.
 * - [accounts.json]: Saved Guest/Email accounts (JWT + cached quota) for 1-tap switching.
 *
 * JWT tokens never leave `:urnetwork`; only [UrnetworkSavedAccountSummary] is sent over IPC.
 */
class UrnetworkAccountStore(private val storageDir: File) {

    private val lock = Any()
    private val settingsFile = File(storageDir, "settings.json")
    private val accountsFile = File(storageDir, "accounts.json")

    private var cachedSettings: UrnetworkPersistedSettings? = null
    private var cachedAccounts: MutableList<UrnetworkStoredAccount>? = null
    private var activeAccountId: String = ""

    fun loadSettings(): UrnetworkPersistedSettings = synchronized(lock) {
        cachedSettings?.let { return it }
        val loaded = if (settingsFile.exists()) {
            runCatching {
                UrnetworkPersistedSettings.fromJson(JSONObject(settingsFile.readText()))
            }.getOrDefault(UrnetworkPersistedSettings())
        } else {
            UrnetworkPersistedSettings()
        }
        cachedSettings = loaded
        loaded
    }

    fun saveSettings(settings: UrnetworkPersistedSettings) = synchronized(lock) {
        cachedSettings = settings
        writeTextAtomically(settingsFile, settings.toJson().toString())
    }

    fun updateSettings(transform: (UrnetworkPersistedSettings) -> UrnetworkPersistedSettings): UrnetworkPersistedSettings =
        synchronized(lock) {
            val updated = transform(loadSettings())
            saveSettings(updated)
            updated
        }

    fun listAccounts(): List<UrnetworkStoredAccount> = synchronized(lock) {
        ensureAccountsLoadedLocked()
        val activeId = activeAccountId
        cachedAccounts!!.map { acc ->
            acc.copy(summary = acc.summary.copy(isActive = acc.summary.id == activeId))
        }.sortedWith(
            compareByDescending<UrnetworkStoredAccount> { it.summary.isActive }
                .thenByDescending { it.summary.lastUsedMs }
        )
    }

    fun listSummaries(): List<UrnetworkSavedAccountSummary> = listAccounts().map { it.summary }

    fun getActiveAccount(): UrnetworkStoredAccount? = synchronized(lock) {
        ensureAccountsLoadedLocked()
        cachedAccounts!!.firstOrNull { it.summary.id == activeAccountId }
            ?.let { it.copy(summary = it.summary.copy(isActive = true)) }
    }

    fun getAccount(accountId: String): UrnetworkStoredAccount? = synchronized(lock) {
        ensureAccountsLoadedLocked()
        val clean = accountId.trim()
        cachedAccounts!!.firstOrNull { it.summary.id == clean }
            ?.let { it.copy(summary = it.summary.copy(isActive = it.summary.id == activeAccountId)) }
    }

    fun upsertAccount(
        networkId: String,
        networkName: String,
        userAuth: String,
        isGuest: Boolean,
        isPro: Boolean,
        verified: Boolean,
        byJwt: String,
        byClientJwt: String = "",
        makeActive: Boolean = true,
        replaceAccountId: String? = null,
        availableBytes: Long = -1L,
        usedBytes: Long = -1L,
        startBytes: Long = -1L,
        nowMs: Long = System.currentTimeMillis()
    ): UrnetworkStoredAccount = synchronized(lock) {
        ensureAccountsLoadedLocked()
        val list = cachedAccounts!!
        val cleanNetId = networkId.trim()
        val cleanAuth = userAuth.trim()
        val cleanName = networkName.trim()
        val cleanJwt = byJwt.trim()
        val cleanClientJwt = byClientJwt.trim()

        val existingIndex = list.indexOfFirst { acc ->
            (!replaceAccountId.isNullOrBlank() && acc.summary.id == replaceAccountId) ||
                (cleanNetId.isNotBlank() && acc.summary.networkId == cleanNetId) ||
                (cleanAuth.isNotBlank() && acc.summary.userAuth.equals(cleanAuth, ignoreCase = true)) ||
                (cleanJwt.isNotBlank() && acc.byJwt == cleanJwt)
        }

        val existing = if (existingIndex >= 0) list[existingIndex] else null
        val resolvedId = existing?.summary?.id
            ?: cleanNetId.takeIf { it.isNotBlank() }
            ?: "acc_${UUID.randomUUID()}"

        val newSummary = UrnetworkSavedAccountSummary(
            id = resolvedId,
            networkId = cleanNetId.ifBlank { existing?.summary?.networkId.orEmpty() },
            networkName = cleanName.ifBlank { existing?.summary?.networkName.orEmpty() },
            userAuth = cleanAuth.ifBlank { existing?.summary?.userAuth.orEmpty() },
            isGuest = isGuest,
            isPro = isPro,
            verified = verified || (existing?.summary?.verified == true && cleanAuth.equals(existing.summary.userAuth, true)),
            availableBytes = if (availableBytes >= 0L) availableBytes else (existing?.summary?.availableBytes ?: 0L),
            usedBytes = if (usedBytes >= 0L) usedBytes else (existing?.summary?.usedBytes ?: 0L),
            startBytes = if (startBytes >= 0L) startBytes else (existing?.summary?.startBytes ?: 0L),
            isActive = makeActive || (existing?.summary?.id == activeAccountId),
            lastUsedMs = nowMs
        )

        val record = UrnetworkStoredAccount(
            summary = newSummary,
            byJwt = cleanJwt.ifBlank { existing?.byJwt.orEmpty() },
            byClientJwt = cleanClientJwt.ifBlank { existing?.byClientJwt.orEmpty() }
        )

        if (existingIndex >= 0) {
            list[existingIndex] = record
        } else {
            list.add(record)
        }
        if (makeActive) {
            activeAccountId = resolvedId
        }
        persistAccountsLocked()
        record.copy(summary = record.summary.copy(isActive = record.summary.id == activeAccountId))
    }

    fun updateActiveMetadata(
        networkId: String? = null,
        networkName: String? = null,
        userAuth: String? = null,
        isGuest: Boolean? = null,
        isPro: Boolean? = null,
        verified: Boolean? = null,
        availableBytes: Long? = null,
        usedBytes: Long? = null,
        startBytes: Long? = null,
        byClientJwt: String? = null
    ) = synchronized(lock) {
        ensureAccountsLoadedLocked()
        if (activeAccountId.isBlank()) return@synchronized
        val idx = cachedAccounts!!.indexOfFirst { it.summary.id == activeAccountId }
        if (idx < 0) return@synchronized
        val cur = cachedAccounts!![idx]
        val s = cur.summary
        val nextSummary = s.copy(
            networkId = networkId?.takeIf { it.isNotBlank() } ?: s.networkId,
            networkName = networkName?.takeIf { it.isNotBlank() } ?: s.networkName,
            userAuth = userAuth?.takeIf { it.isNotBlank() } ?: s.userAuth,
            isGuest = isGuest ?: s.isGuest,
            isPro = isPro ?: s.isPro,
            verified = verified ?: s.verified,
            availableBytes = availableBytes ?: s.availableBytes,
            usedBytes = usedBytes ?: s.usedBytes,
            startBytes = startBytes ?: s.startBytes,
            isActive = true
        )
        val nextClientJwt = byClientJwt?.takeIf { it.isNotBlank() } ?: cur.byClientJwt
        val updated = cur.copy(summary = nextSummary, byClientJwt = nextClientJwt)
        if (updated != cur) {
            cachedAccounts!![idx] = updated
            persistAccountsLocked()
        }
    }

    fun switchActive(accountId: String, nowMs: Long = System.currentTimeMillis()): UrnetworkStoredAccount? = synchronized(lock) {
        ensureAccountsLoadedLocked()
        val idx = cachedAccounts!!.indexOfFirst { it.summary.id == accountId.trim() }
        if (idx < 0) return@synchronized null
        activeAccountId = cachedAccounts!![idx].summary.id
        cachedAccounts!![idx] = cachedAccounts!![idx].let {
            it.copy(summary = it.summary.copy(isActive = true, lastUsedMs = nowMs))
        }
        persistAccountsLocked()
        cachedAccounts!![idx]
    }

    fun clearActiveAccount() = synchronized(lock) {
        ensureAccountsLoadedLocked()
        if (activeAccountId.isNotEmpty()) {
            activeAccountId = ""
            persistAccountsLocked()
        }
    }

    fun removeAccount(accountId: String): Boolean = synchronized(lock) {
        ensureAccountsLoadedLocked()
        val clean = accountId.trim()
        val removed = cachedAccounts!!.removeAll { it.summary.id == clean }
        if (!removed) return@synchronized false
        if (activeAccountId == clean) {
            activeAccountId = ""
        }
        persistAccountsLocked()
        true
    }

    private fun ensureAccountsLoadedLocked() {
        if (cachedAccounts != null) return
        val loaded = mutableListOf<UrnetworkStoredAccount>()
        var loadedActiveId = ""
        if (accountsFile.exists()) {
            runCatching {
                val obj = JSONObject(accountsFile.readText())
                loadedActiveId = obj.optString("active_id")
                val arr = obj.optJSONArray("accounts") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { item ->
                        UrnetworkStoredAccount.fromJson(item)?.let(loaded::add)
                    }
                }
            }
        }
        cachedAccounts = loaded
        activeAccountId = if (loaded.any { it.summary.id == loadedActiveId }) loadedActiveId else ""
    }

    private fun persistAccountsLocked() {
        val list = cachedAccounts ?: return
        val arr = JSONArray()
        list.forEach { acc ->
            arr.put(acc.copy(summary = acc.summary.copy(isActive = acc.summary.id == activeAccountId)).toJson())
        }
        val root = JSONObject().apply {
            put("active_id", activeAccountId)
            put("accounts", arr)
        }
        writeTextAtomically(accountsFile, root.toString())
    }

    private fun writeTextAtomically(target: File, content: String) {
        runCatching {
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, "${target.name}.tmp")
            tmp.writeText(content)
            if (!tmp.renameTo(target)) {
                target.writeText(content)
                tmp.delete()
            }
        }
    }
}
