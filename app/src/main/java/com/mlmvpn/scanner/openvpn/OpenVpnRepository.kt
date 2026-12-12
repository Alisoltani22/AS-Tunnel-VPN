package com.mlmvpn.scanner.openvpn

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class OpenVpnData(
    val accounts: List<Account> = emptyList(), val profiles: List<Profile> = emptyList(),
    val activeAccount: String? = null, val selectedProfile: String? = null,
    val autoSwitch: Boolean = false, val storageError: Boolean = false,
)

class OpenVpnRepository private constructor(private val context: Context) {
    private val vault = OpenVpnVault(context)
    private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutable = MutableStateFlow(OpenVpnData())
    val data = mutable.asStateFlow()
    init {
        try {
            val ca = runCatching { context.assets.open("openvpn/openvpn-server-ca.crt").bufferedReader().use { it.readText() } }.getOrDefault("")
            
            // Recursive scan for all valid OpenVPN profiles in assets
            fun findProfiles(dir: String): List<String> {
                val contents = runCatching { context.assets.list(dir) }.getOrNull() ?: return emptyList()
                val list = mutableListOf<String>()
                for (name in contents) {
                    val path = if (dir.isEmpty()) name else "$dir/$name"
                    if (name.endsWith(".ovpn") || name.endsWith(".ovpn.txt")) {
                        list.add(path)
                    } else if (!name.contains(".")) {
                        list.addAll(findProfiles(path))
                    }
                }
                return list
            }
            
            val profilePaths = findProfiles("openvpn").filterNot { it.contains("tunnelbear", ignoreCase = true) || !it.endsWith(".ovpn") }
            val profiles = profilePaths.map { path ->
                val text = context.assets.open(path).bufferedReader().use { it.readText() }
                ProfileImporter.parse(File(path).name, text, if (ca.isNotBlank()) mapOf("openvpn-server-ca.crt" to ca) else emptyMap())
            }
            
            val stored = vault.read("catalog")

            if (stored != null) {
                val data = decode(JSONObject(stored))
                val accounts = data.accounts
                
                val assetIds = profiles.map { it.id }.toSet()

                // Purge internal storage logic for asset files that no longer exist + completely purge any legacy TunnelBear profiles
                val customProfiles = data.profiles.filter {
                    val isAssetDup = it.workspaceId.isNullOrBlank() && (it.id in assetIds || it.id.startsWith("asset:"))
                    !isAssetDup && !it.name.contains("tunnelbear", ignoreCase = true)
                }

                val mergedProfiles = profiles.map { fresh ->
                    val saved = data.profiles.find { it.id == fresh.id && it.workspaceId.isNullOrBlank() }
                    if (saved != null) {
                        (saved.probe?.let { fresh.withProbe(it) } ?: fresh).withFavorite(saved.favorite)
                    } else fresh
                } + customProfiles

                val finalProfiles = mergedProfiles.ifEmpty { profiles }
                val tbProfiles = WorkspaceIsolationPolicy.filterProfiles(finalProfiles, null)
                val tbAccounts = WorkspaceIsolationPolicy.filterAccounts(accounts, null)
                var selectedProfileId = data.selectedProfile?.takeIf { sel -> tbProfiles.any { it.id == sel } }
                    ?: tbProfiles.firstOrNull()?.id

                val finalData = data.copy(
                    profiles = finalProfiles,
                    accounts = accounts,
                    activeAccount = data.activeAccount?.takeIf { act -> tbAccounts.any { it.id == act } }
                        ?: tbAccounts.firstOrNull()?.id,
                    selectedProfile = selectedProfileId
                )
                mutable.value = finalData

                // Auto-sync internal store to drop removed profiles
                vault.write("catalog", encode(finalData).toString())
            } else {
                save(OpenVpnData(
                    accounts = emptyList(),
                    profiles = profiles,
                    activeAccount = null,
                    selectedProfile = profiles.firstOrNull()?.id
                ))
            }
        } catch (e: Exception) {
            android.util.Log.e("OpenVpnRepository", "Init failed", e)
            mutable.value = OpenVpnData(storageError = true)
        }
    }

    @Synchronized private fun save(next: OpenVpnData) {
        check(!mutable.value.storageError) { "Encrypted storage unavailable" }
        vault.write("catalog", encode(next).toString())
        mutable.value = next
    }
    @Synchronized fun saveAccount(id: String?, username: String, password: String, kind: AccountKind = AccountKind.TUNNELBEAR,
        label: String = "", quotaBytes: Long? = null, subscriptionDays: Int? = null, workspaceId: String? = null): String {
        check(!mutable.value.storageError)
        check(id == null || OpenVpnRuntime.connection.value.accountId != id || !OpenVpnRuntime.connection.value.active)
        require(username.isNotBlank() && username.length <= 320 && password.isNotEmpty() && password.length <= 4096)
        require(!username.contains('\n') && !username.contains('\r') && !username.contains('\u0000'))
        val cleanWs = workspaceId?.takeIf { it.isNotBlank() }
        val old = id?.let { value -> mutable.value.accounts.firstOrNull { it.id == value } }
        val key = old?.id ?: UUID.randomUUID().toString()
        val reference = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val validDays = subscriptionDays?.takeIf { it > 0 }
        val expAt = validDays?.let { now + it * DAY_MS }
        vault.write("credential_$reference", password)
        val effWs = old?.workspaceId ?: cleanWs
        val effKind = if (effWs != null) AccountKind.CUSTOM else kind
        val account = old?.let { o -> o.copy(username = username.trim(), credentialRef = reference, auth = AuthState.UNKNOWN, unavailableUntil = 0, lastError = null,
            label = label.trim().ifEmpty { o.label },
            subscriptionDays = validDays ?: o.subscriptionDays,
            expiresAt = expAt ?: o.expiresAt,
            workspaceId = effWs) }
            ?: Account(key, username.trim(), credentialRef = reference, kind = effKind, label = label.trim(),
                usage = ProviderUsage(quotaBytes?.takeIf { it > 0L } ?: 0L, 0L, now, now + MONTH_MS),
                subscriptionDays = validDays, expiresAt = expAt, workspaceId = effWs)
        try {
            val nextActive = if (effWs == null && account.kind == AccountKind.TUNNELBEAR) {
                mutable.value.activeAccount ?: key
            } else {
                mutable.value.activeAccount
            }
            save(mutable.value.copy(accounts = mutable.value.accounts.filterNot { it.id == key } + account,
                activeAccount = nextActive))
        } catch (e: Exception) {
            runCatching { vault.remove("credential_$reference") }
            throw e
        }
        old?.let { runCatching { vault.remove("credential_${it.credentialRef}") } }
        return key
    }
    @Synchronized fun removeAccount(id: String) {
        val c = OpenVpnRuntime.connection.value
        check(c.accountId != id || !c.active)
        val account = mutable.value.accounts.firstOrNull { it.id == id } ?: return
        val wsId = account.workspaceId?.takeIf { it.isNotBlank() }
        val profiles = mutable.value.profiles.filterNot {
            account.kind == AccountKind.CUSTOM && it.accountId == id && !(c.active && c.profileId == it.id)
        }
        val rest = mutable.value.accounts.filterNot { it.id == id }
        val tbRestAccs = WorkspaceIsolationPolicy.filterAccounts(rest, null).filter { it.kind == AccountKind.TUNNELBEAR }
        val tbRestProfiles = WorkspaceIsolationPolicy.filterProfiles(profiles, null)
        save(mutable.value.copy(
            accounts = rest,
            profiles = profiles,
            activeAccount = if (wsId == null) {
                mutable.value.activeAccount.takeUnless { it == id } ?: tbRestAccs.firstOrNull()?.id
            } else {
                mutable.value.activeAccount
            },
            selectedProfile = if (wsId == null) {
                mutable.value.selectedProfile?.takeIf { sel -> tbRestProfiles.any { it.id == sel } }
                    ?: tbRestProfiles.firstOrNull()?.id
            } else {
                mutable.value.selectedProfile
            }
        ))
        if (wsId != null) {
            val wsApp = CustomVpnStore.getById(wsId)
            if (wsApp != null) {
                val wsRestAccs = WorkspaceIsolationPolicy.filterAccounts(rest, wsId)
                val wsRestProfiles = WorkspaceIsolationPolicy.filterProfiles(profiles, wsId)
                if (wsApp.activeAccountId == id) {
                    CustomVpnStore.setActiveAccount(context, wsId, wsRestAccs.firstOrNull()?.id)
                }
                if (wsApp.selectedProfileId != null && wsRestProfiles.none { it.id == wsApp.selectedProfileId }) {
                    CustomVpnStore.setSelectedProfile(context, wsId, wsRestProfiles.firstOrNull()?.id)
                }
            }
        }
        vault.remove("credential_${account.credentialRef}")
        runCatching { vault.remove("cookies_${account.id}") }
    }
    @Synchronized fun saveWebAccount(capture: TunnelBearWebCapture): String {
        check(!mutable.value.storageError)
        val email = capture.email.trim()
        val password = capture.password
        require(email.isNotBlank() && password.isNotEmpty())
        val existing: Account? = mutable.value.accounts.firstOrNull {
            it.workspaceId.isNullOrBlank() &&
                it.kind == AccountKind.TUNNELBEAR &&
                it.username.equals(email, ignoreCase = true)
        }
        val key = existing?.id ?: UUID.randomUUID().toString()
        val reference = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        vault.write("credential_$reference", password)
        capture.cookies?.takeIf { it.isNotBlank() }?.let { vault.write("cookies_$key", it) }

        val snap: TunnelBearSnapshot = capture.snapshot
        val hasFiniteTotal = snap.totalBytes != null && snap.totalBytes > 0L
        val nextUnlimited = when {
            hasFiniteTotal -> false
            snap.isUnlimited -> true
            snap.usedBytes != null -> false
            else -> false
        }
        val total = when {
            nextUnlimited -> 0L
            hasFiniteTotal -> snap.totalBytes!!
            existing?.usage?.total != null -> existing.usage.total
            else -> 2L * BYTES_PER_GB
        }
        val used = snap.usedBytes ?: existing?.usage?.used ?: 0L
        var resetAt = snap.resetAt ?: existing?.usage?.resetAt ?: (now + MONTH_MS)
        while (resetAt <= now) resetAt += MONTH_MS
        val expiresAt: Long? = when {
            snap.expiresAt != null -> snap.expiresAt
            snap.resetAt != null && !nextUnlimited -> null
            else -> existing?.expiresAt
        }
        val subDays: Int? = expiresAt?.let { ((it - now + DAY_MS - 1L) / DAY_MS).toInt().coerceAtLeast(1) }
            ?: if (snap.resetAt != null && !nextUnlimited) null else existing?.subscriptionDays

        val nextAccount = if (existing != null) {
            existing.copy(
                username = email,
                credentialRef = reference,
                auth = AuthState.ACCEPTED,
                unavailableUntil = 0L,
                lastError = null,
                lastChecked = now,
                usage = ProviderUsage(total, if (total > 0L) used.coerceAtMost(total) else used, now, resetAt),
                subscriptionDays = subDays,
                expiresAt = expiresAt,
                webSynced = true,
                lastSyncedAt = now,
                isUnlimited = nextUnlimited,
                planLabel = snap.planLabel ?: existing.planLabel
            )
        } else {
            Account(
                id = key,
                username = email,
                auth = AuthState.ACCEPTED,
                usage = ProviderUsage(total, if (total > 0L) used.coerceAtMost(total) else used, now, resetAt),
                lastChecked = now,
                credentialRef = reference,
                kind = AccountKind.TUNNELBEAR,
                label = "",
                subscriptionDays = subDays,
                expiresAt = expiresAt,
                workspaceId = null,
                webSynced = true,
                lastSyncedAt = now,
                isUnlimited = nextUnlimited,
                planLabel = snap.planLabel
            )
        }
        try {
            save(
                mutable.value.copy(
                    accounts = mutable.value.accounts.filterNot { it.id == key } + nextAccount,
                    activeAccount = key
                )
            )
        } catch (e: Exception) {
            runCatching { vault.remove("credential_$reference") }
            throw e
        }
        existing?.let { runCatching { vault.remove("credential_${it.credentialRef}") } }
        return key
    }
    /** Counts traffic against the account's own limit (an estimate: only what this app carried). */
    @Synchronized fun addUsage(id: String, bytes: Long) {
        val account = mutable.value.accounts.firstOrNull { it.id == id } ?: return
        val u = account.usage ?: ProviderUsage(0L, 0L, System.currentTimeMillis())
        val now = System.currentTimeMillis()
        var used = u.used; var reset = u.resetAt ?: (now + MONTH_MS)
        while (reset <= now) { used = 0; reset += MONTH_MS }
        val newUsed = if (u.total > 0L) (used + bytes).coerceAtMost(u.total) else (used + bytes)
        updateAccount(id) { it.copy(usage = ProviderUsage(u.total, newUsed, now, reset)) }
    }
    @Synchronized fun setQuota(id: String, bytes: Long?) {
        val a = mutable.value.accounts.firstOrNull { it.id == id } ?: return
        val now = System.currentTimeMillis()
        val total = bytes?.takeIf { it > 0L } ?: 0L
        val used = if (total > 0L) (a.usage?.used ?: 0L).coerceAtMost(total) else (a.usage?.used ?: 0L)
        val usage = ProviderUsage(total, used, now, a.usage?.resetAt ?: (now + MONTH_MS))
        updateAccount(id) { it.copy(usage = usage) }
    }
    @Synchronized fun setQuotaAndDays(id: String, bytes: Long?, days: Int?) {
        val a = mutable.value.accounts.firstOrNull { it.id == id } ?: return
        val now = System.currentTimeMillis()
        val total = bytes?.takeIf { it > 0L } ?: 0L
        val used = if (total > 0L) (a.usage?.used ?: 0L).coerceAtMost(total) else (a.usage?.used ?: 0L)
        val usage = ProviderUsage(total, used, now, a.usage?.resetAt ?: (now + MONTH_MS))
        val validDays = days?.takeIf { it > 0 }
        val expAt = validDays?.let { now + it * DAY_MS }
        updateAccount(id) { it.copy(usage = usage, subscriptionDays = validDays, expiresAt = expAt) }
    }
    @Synchronized fun resetUsage(id: String) {
        val u = mutable.value.accounts.firstOrNull { it.id == id }?.usage ?: return
        val now = System.currentTimeMillis()
        updateAccount(id) { it.copy(usage = ProviderUsage(u.total, 0, now, now + MONTH_MS)) }
    }
    @Synchronized fun password(id: String): String {
        val account = mutable.value.accounts.firstOrNull { it.id == id } ?: error("Account unavailable")
        return vault.read("credential_${account.credentialRef}") ?: error("Credential unavailable")
    }
    @Synchronized fun selectAccount(id: String) {
        val a = mutable.value.accounts.firstOrNull { it.id == id && it.usable(System.currentTimeMillis()) }
        require(a != null)
        val wsId = a.workspaceId
        if (!wsId.isNullOrBlank()) {
            CustomVpnStore.setActiveAccount(context, wsId, id)
        } else if (a.kind == AccountKind.TUNNELBEAR) {
            save(mutable.value.copy(activeAccount = id))
        }
    }
    @Synchronized fun selectProfile(id: String) {
        val p = mutable.value.profiles.firstOrNull { it.id == id }
        require(p != null)
        val wsId = p.workspaceId
        if (!wsId.isNullOrBlank()) {
            CustomVpnStore.setSelectedProfile(context, wsId, id)
        } else {
            save(mutable.value.copy(selectedProfile = id))
        }
    }
    @Synchronized fun autoSwitch(enabled: Boolean) { save(mutable.value.copy(autoSwitch = enabled)) }
    @Synchronized fun updateAccount(id: String, update: (Account) -> Account) {
        save(mutable.value.copy(accounts = mutable.value.accounts.map { if (it.id == id) update(it) else it }))
    }
    fun refreshAccount(id: String) {
        updateAccount(id) { it.copy(lastChecked = System.currentTimeMillis()) }
    }
    @Synchronized fun readAccountCookies(id: String): String? =
        runCatching { vault.read("cookies_$id") }.getOrNull()

    @Synchronized fun webSyncTargets(ids: List<String>? = null): List<TunnelBearWebSyncTarget> {
        val tb = WorkspaceIsolationPolicy.filterAccounts(mutable.value.accounts, null)
            .filter { it.kind == AccountKind.TUNNELBEAR }
            .filter { ids == null || it.id in ids }
        return tb.mapNotNull { acc ->
            val pw = runCatching { password(acc.id) }.getOrNull() ?: return@mapNotNull null
            TunnelBearWebSyncTarget(
                accountId = acc.id,
                email = acc.username,
                password = pw,
                cookies = readAccountCookies(acc.id)
            )
        }
    }

    @Synchronized fun applyWebSyncSnapshot(id: String, snap: TunnelBearSnapshot): Boolean {
        val account = mutable.value.accounts.firstOrNull { it.id == id } ?: return false
        if (account.kind != AccountKind.TUNNELBEAR || !account.workspaceId.isNullOrBlank()) return false
        val now = System.currentTimeMillis()
        snap.cookies?.takeIf { it.isNotBlank() }?.let {
            runCatching { vault.write("cookies_$id", it) }
        }
        updateAccount(id) { cur ->
            val baseUsage = cur.normalizedUsage(now)
            val hasFiniteTotal = snap.totalBytes != null && snap.totalBytes > 0L
            val nextUnlimited = when {
                hasFiniteTotal -> false
                snap.isUnlimited -> true
                snap.usedBytes != null -> false
                else -> cur.isUnlimited
            }
            val nextTotal = when {
                nextUnlimited -> 0L
                hasFiniteTotal -> snap.totalBytes!!
                else -> baseUsage?.total ?: 0L
            }
            val nextUsed = when {
                snap.usedBytes != null -> if (nextTotal > 0L) snap.usedBytes.coerceAtMost(nextTotal) else snap.usedBytes
                else -> baseUsage?.used ?: 0L
            }
            var nextReset = snap.resetAt ?: baseUsage?.resetAt ?: (now + MONTH_MS)
            while (nextReset <= now) nextReset += MONTH_MS
            val nextExpires = when {
                snap.expiresAt != null -> snap.expiresAt
                snap.resetAt != null && !nextUnlimited -> null
                else -> cur.expiresAt
            }
            val nextDays = nextExpires?.let { ((it - now + DAY_MS - 1L) / DAY_MS).toInt().coerceAtLeast(1) }
                ?: if (snap.resetAt != null && !nextUnlimited) null else cur.subscriptionDays
            val cleanPlanLabel = when {
                nextUnlimited -> snap.planLabel ?: "Unlimited"
                nextTotal > 0L -> {
                    snap.planLabel?.takeUnless { it.equals("Unlimited", true) }
                        ?: "${(nextTotal / BYTES_PER_GB).coerceAtLeast(1L)} GB"
                }
                else -> snap.planLabel?.takeUnless { it.equals("Unlimited", true) }
                    ?: cur.planLabel?.takeUnless { it.equals("Unlimited", true) }
            }
            cur.copy(
                auth = AuthState.ACCEPTED,
                unavailableUntil = 0L,
                lastError = null,
                lastChecked = now,
                usage = ProviderUsage(nextTotal, nextUsed, now, nextReset),
                subscriptionDays = nextDays,
                expiresAt = nextExpires,
                webSynced = true,
                lastSyncedAt = now,
                isUnlimited = nextUnlimited,
                planLabel = cleanPlanLabel
            )
        }
        return true
    }

    suspend fun syncTunnelBearAccount(id: String): TunnelBearSyncResult {
        val account = mutable.value.accounts.firstOrNull { it.id == id }
            ?: return TunnelBearSyncResult.Unavailable("ACCOUNT_MISSING")
        if (account.kind != AccountKind.TUNNELBEAR || !account.workspaceId.isNullOrBlank()) {
            return TunnelBearSyncResult.Unavailable("NOT_TUNNELBEAR")
        }
        val pw = runCatching { password(id) }.getOrNull()
            ?: return TunnelBearSyncResult.AuthFailed("MISSING_CREDENTIALS")
        val storedCookies = readAccountCookies(id)
        val result = TunnelBearAccountSync.syncAccount(account.username, pw, storedCookies)
        val now = System.currentTimeMillis()
        when (result) {
            is TunnelBearSyncResult.Success -> {
                applyWebSyncSnapshot(id, result.snapshot)
            }
            is TunnelBearSyncResult.AuthFailed -> {
                updateAccount(id) { cur ->
                    cur.copy(
                        auth = AuthState.FAILED,
                        lastChecked = now,
                        lastError = result.reason
                    )
                }
            }
            is TunnelBearSyncResult.Unavailable -> {
                updateAccount(id) { cur ->
                    val normalized = cur.normalizedUsage(now)
                    cur.copy(
                        usage = normalized ?: cur.usage,
                        lastChecked = now
                    )
                }
            }
        }
        return result
    }
    fun syncTunnelBearAccountAsync(id: String, delayMs: Long = 0L) {
        if (id == OpenVpnRuntime.SELF) return
        syncScope.launch {
            if (delayMs > 0L) delay(delayMs)
            runCatching { syncTunnelBearAccount(id) }
        }
    }
    @Synchronized fun importFiles(files: Map<String, String>, bind: String? = null, workspaceId: String? = null): Pair<Int, List<String>> {
        val companions = JSONObject(vault.read("companions") ?: "{}")
        files.filterKeys { !it.endsWith(".ovpn", true) && !it.endsWith(".ovpn.txt", true) }.forEach { (name, content) ->
            require(name.length <= 180 && content.toByteArray().size <= ProfileImporter.MAX_BYTES)
            companions.put(name, content)
        }
        val available = companions.keys().asSequence().associateWith { companions.getString(it) }
        var count = 0
        val errors = mutableListOf<String>()
        val profiles = mutable.value.profiles.toMutableList()
        val cleanWs = workspaceId?.takeIf { it.isNotBlank() }
        var firstAddedCustomId: String? = null
        files.filterKeys { it.endsWith(".ovpn", true) || it.endsWith(".ovpn.txt", true) }.forEach { (name, text) ->
            try {
                val p = ProfileImporter.parse(name, text, available, cleanWs).withAccount(bind)
                if (profiles.none { it.id == p.id && it.workspaceId == p.workspaceId }) {
                    profiles += p
                    count++
                    if (cleanWs != null && firstAddedCustomId == null) firstAddedCustomId = p.id
                }
            } catch (e: ProfileImportException) { errors += "$name: ${e.message}" }
        }
        vault.write("companions", companions.toString())
        val tbSelected = mutable.value.selectedProfile
            ?: WorkspaceIsolationPolicy.filterProfiles(profiles, null).firstOrNull()?.id
        save(mutable.value.copy(profiles = profiles, selectedProfile = tbSelected))
        if (cleanWs != null && firstAddedCustomId != null) {
            val wsApp = CustomVpnStore.getById(cleanWs)
            if (wsApp?.selectedProfileId.isNullOrBlank()) {
                CustomVpnStore.setSelectedProfile(context, cleanWs, firstAddedCustomId)
            }
        }
        return count to errors
    }
    @Synchronized fun updateProfile(id: String, change: (Profile) -> Profile) {
        save(mutable.value.copy(profiles = mutable.value.profiles.map { if (it.id == id) change(it) else it }))
    }
    /** Removes several servers in one save; the one that is connected right now is never removed. */
    @Synchronized fun removeProfiles(ids: Set<String>): Int {
        val c = OpenVpnRuntime.connection.value
        val remove = ids.filter { !(c.active && c.profileId == it) }.toSet()
        val before = mutable.value.profiles.size
        val rest = mutable.value.profiles.filterNot { it.id in remove }
        val tbRest = WorkspaceIsolationPolicy.filterProfiles(rest, null)
        save(mutable.value.copy(profiles = rest,
            selectedProfile = mutable.value.selectedProfile.takeUnless { it in remove } ?: tbRest.firstOrNull()?.id))
        CustomVpnStore.apps.value.forEach { wsApp ->
            val sel = wsApp.selectedProfileId
            if (sel != null && sel in remove) {
                val wsRest = WorkspaceIsolationPolicy.filterProfiles(rest, wsApp.id)
                CustomVpnStore.setSelectedProfile(context, wsApp.id, wsRest.firstOrNull()?.id)
            }
        }
        return before - rest.size
    }
    @Synchronized fun removeProfile(id: String) {
        check(OpenVpnRuntime.connection.value.profileId != id || !OpenVpnRuntime.connection.value.active)
        val targetWs = mutable.value.profiles.firstOrNull { it.id == id }?.workspaceId?.takeIf { it.isNotBlank() }
        val rest = mutable.value.profiles.filterNot { it.id == id }
        val tbRest = WorkspaceIsolationPolicy.filterProfiles(rest, null)
        save(mutable.value.copy(profiles = rest,
            selectedProfile = mutable.value.selectedProfile.takeUnless { it == id } ?: tbRest.firstOrNull()?.id))
        if (targetWs != null) {
            val wsApp = CustomVpnStore.getById(targetWs)
            if (wsApp?.selectedProfileId == id) {
                val wsRest = WorkspaceIsolationPolicy.filterProfiles(rest, targetWs)
                CustomVpnStore.setSelectedProfile(context, targetWs, wsRest.firstOrNull()?.id)
            }
        }
    }

    @Synchronized fun removeWorkspaceData(workspaceId: String) {
        val cleanWs = workspaceId.takeIf { it.isNotBlank() } ?: return
        val c = OpenVpnRuntime.connection.value
        check(!(c.active && c.workspaceId == cleanWs)) { "Cannot remove active VPN workspace" }
        val removedAccs = mutable.value.accounts.filter { it.workspaceId == cleanWs }
        val restAccs = mutable.value.accounts.filterNot { it.workspaceId == cleanWs }
        val restProfiles = mutable.value.profiles.filterNot { it.workspaceId == cleanWs }
        save(mutable.value.copy(accounts = restAccs, profiles = restProfiles))
        removedAccs.forEach { runCatching { vault.remove("credential_${it.credentialRef}") } }
    }

    // ---------------- Google Cloud Backup & Sync ----------------
    /** Everything needed to rebuild this entire catalog & settings on a new install, passwords included. */
    @Synchronized fun exportBackup(ctx: Context? = null, includePasswords: Boolean = false): JSONObject {
        val d = mutable.value
        val json = JSONObject()
            .put("accounts", JSONArray(d.accounts.map { a ->
                JSONObject()
                    .put("id", a.id)
                    .put("username", a.username)
                    .put("kind", a.kind.name)
                    .put("label", a.label)
                    .put("auth", a.auth.name)
                    .put("checked", a.lastChecked)
                    .put("connected", a.lastConnected)
                    .put("unavailable", a.unavailableUntil)
                    .put("error", a.lastError)
                    .put("subscription_days", a.subscriptionDays)
                    .put("expires_at", a.expiresAt)
                    .put("workspace", a.workspaceId)
                    .apply {
                        a.usage?.let { u ->
                            put("usage", JSONObject()
                                .put("total", u.total)
                                .put("used", u.used)
                                .put("checked", u.checkedAt)
                                .put("reset", u.resetAt))
                        }
                    }
                    .put("password", if (includePasswords) runCatching { password(a.id) }.getOrNull() else null)
            }))
            .put("profiles", JSONArray(d.profiles.map { p ->
                JSONObject()
                    .put("id", p.id)
                    .put("name", p.name)
                    .put("config", p.config)
                    .put("favorite", p.favorite)
                    .put("account", p.accountId)
                    .put("workspace", p.workspaceId)
            }))
            .put("active", d.activeAccount)
            .put("selected", d.selectedProfile)
            .put("auto", d.autoSwitch)
            .put("companions", runCatching { vault.read("companions") }.getOrNull() ?: "{}")

        // Include VPN Preferences
        json.put("vpn_prefs", JSONObject().apply {
            put("kill_switch", VpnPrefs.killSwitch.value)
            put("require_pfs", VpnPrefs.requirePfs.value)
            put("per_app", VpnPrefs.perAppEnabled.value)
            put("per_app_bypass", VpnPrefs.perAppBypass.value)
            put("per_app_pkgs", JSONArray(VpnPrefs.perAppPackages.value.toList()))
            put("proto_udp", VpnPrefs.protoUdp.value)
            put("transport_mode", VpnPrefs.transportMode.value)
            put("use_smart_tile", VpnPrefs.useSmartTile.value)
            put("auto_tune", VpnPrefs.autoTune.value)
            put("mtu_mode", VpnPrefs.mtuMode.value)
            put("wifi_mtu", VpnPrefs.wifiMtu.value)
            put("mobile_mtu", VpnPrefs.mobileMtu.value)
            put("vpn_tethering", VpnPrefs.vpnTethering.value)
            put("proxy_port", VpnPrefs.proxyPort.value)
            put("leak_protection", VpnPrefs.leakProtection.value)
            put("block_ipv6", VpnPrefs.blockIpv6.value)
            put("webrtc_protect", VpnPrefs.webrtcProtect.value)
            put("stealth_anti_dpi", VpnPrefs.stealthAntiDpi.value)
            put("xor_scramble", VpnPrefs.xorScramble.value)
            put("doh_enabled", VpnPrefs.dohEnabled.value)
            put("bypass_ir_sites", VpnPrefs.bypassIranianWebsites.value)
            put("bypass_lan", VpnPrefs.bypassLan.value)
            put("strict_tunnel_dns", VpnPrefs.strictTunnelDns.value)
            put("keep_alive_heartbeat", VpnPrefs.keepAliveHeartbeat.value)
            put("auto_connect_on_launch", VpnPrefs.autoConnectOnLaunch.value)
            put("show_notif_speed", VpnPrefs.showNotifSpeed.value)
            put("ping_cache_minutes", VpnPrefs.pingCacheMinutes.value)
            put("lifetime_rx", VpnPrefs.lifetimeRx.value)
            put("lifetime_tx", VpnPrefs.lifetimeTx.value)
            put("ir_apps_seeded", VpnPrefs.irAppsSeeded.value)
            put("multi_hop_enabled", VpnPrefs.multiHopEnabled.value)
            put("multi_hop_mode", VpnPrefs.multiHopMode.value)
            put("multi_hop_entry_id", VpnPrefs.multiHopEntryId.value.orEmpty())
            put("multi_hop_exit_id", VpnPrefs.multiHopExitId.value.orEmpty())
            put("auto_protocol_fallback", VpnPrefs.autoProtocolFallback.value)
        })

        // Include DNS Settings
        val dnsCfg = DnsStore.config.value
        json.put("dns_settings", JSONObject().apply {
            put("mode", dnsCfg.mode.name)
            put("primary", dnsCfg.primary)
            put("secondary", dnsCfg.secondary)
            DnsStore.smart.value?.let { sp ->
                put("smart_primary", sp.primary)
                sp.secondary?.let { put("smart_secondary", it) }
            }
            put("custom", JSONArray(DnsStore.custom.value.map {
                JSONObject().put("name", it.name).put("primary", it.primary).put("secondary", it.secondary.orEmpty())
            }))
            put("hidden_builtins", JSONArray(DnsStore.hiddenBuiltIns.value.toList()))
        })

        return json
    }

    /** Merges a backup in: nothing here is deleted; same account or same server is kept once. Restores preferences. */
    @Synchronized fun mergeBackup(ctx: Context, j: JSONObject) {
        val ids = HashMap<String, String>()
        j.optJSONArray("accounts")?.let { a -> for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            val kind = runCatching { AccountKind.valueOf(o.getString("kind")) }.getOrDefault(AccountKind.TUNNELBEAR)
            val wsId = if (o.isNull("workspace")) null else o.optString("workspace").takeIf { it.isNotBlank() && it != "null" }
            val user = o.getString("username")
            val existing = mutable.value.accounts.firstOrNull {
                it.kind == kind && it.workspaceId == wsId && it.username.equals(user, true)
            }
            val pass = if (o.isNull("password")) null else o.optString("password")
            val quotaTotal = o.optJSONObject("usage")?.optLong("total", 0L)?.takeIf { it > 0L }
            val subDays = o.optInt("subscription_days", 0).takeIf { it > 0 }
            val expAt = o.longOrNull("expires_at")
            val targetId = existing?.id ?: if (!pass.isNullOrEmpty()) runCatching {
                saveAccount(null, user, pass, kind, o.optString("label"), quotaTotal, subDays, wsId)
            }.getOrNull() ?: continue else continue
            ids[o.getString("id")] = targetId
            val uObj = o.optJSONObject("usage")
            val restoredLabel = o.optString("label", "")
            val restoredAuth = runCatching { AuthState.valueOf(o.optString("auth", "UNKNOWN")) }.getOrDefault(AuthState.UNKNOWN)
            val restoredConnected = o.longOrNull("connected")
            if (uObj != null || restoredLabel.isNotBlank() || restoredConnected != null || subDays != null || expAt != null) {
                updateAccount(targetId) { acc ->
                    val restoredUsage = uObj?.let {
                        val total = it.optLong("total", 0L).coerceAtLeast(acc.usage?.total ?: 0L)
                        val used = it.optLong("used", 0L).coerceAtLeast(acc.usage?.used ?: 0L)
                        val checked = it.optLong("checked", System.currentTimeMillis())
                        val reset = it.longOrNull("reset") ?: acc.usage?.resetAt
                        ProviderUsage(total, used, checked, reset)
                    } ?: acc.usage
                    acc.copy(
                        label = acc.label.ifBlank { restoredLabel },
                        auth = if (acc.auth == AuthState.UNKNOWN) restoredAuth else acc.auth,
                        lastConnected = acc.lastConnected ?: restoredConnected,
                        usage = restoredUsage,
                        subscriptionDays = acc.subscriptionDays ?: subDays,
                        expiresAt = acc.expiresAt ?: expAt
                    )
                }
            }
        } }
        runCatching {
            val have = JSONObject(vault.read("companions") ?: "{}")
            val inc = JSONObject(j.optString("companions", "{}"))
            inc.keys().forEach { k -> if (!have.has(k)) have.put(k, inc.getString(k)) }
            vault.write("companions", have.toString())
        }
        val profiles = mutable.value.profiles.toMutableList()
        j.optJSONArray("profiles")?.let { a -> for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            val acc = if (o.isNull("account")) null else ids[o.getString("account")]
            val wsId = if (o.isNull("workspace")) null else o.optString("workspace").takeIf { it.isNotBlank() && it != "null" }
            val p = runCatching { ProfileImporter.parse(o.getString("name"), o.getString("config"), emptyMap(), wsId) }.getOrNull() ?: continue
            val at = profiles.indexOfFirst { it.id == p.id && it.workspaceId == p.workspaceId }
            if (at < 0) profiles += p.withName(o.getString("name")).withFavorite(o.optBoolean("favorite")).withAccount(acc)
            else {
                val old = profiles[at]
                profiles[at] = old.withName(o.getString("name")).withFavorite(old.favorite || o.optBoolean("favorite")).withAccount(old.accountId ?: acc)
            }
        } }
        val active = (if (j.isNull("active")) null else ids[j.optString("active")]) ?: mutable.value.activeAccount
        val sel = (if (j.isNull("selected")) null else j.optString("selected")).takeIf { s -> profiles.any { it.id == s } } ?: mutable.value.selectedProfile
        val restoredAuto = if (j.has("auto")) j.getBoolean("auto") else mutable.value.autoSwitch
        save(mutable.value.copy(profiles = profiles, activeAccount = active, selectedProfile = sel, autoSwitch = restoredAuto))

        // Restore VPN preferences
        j.optJSONObject("vpn_prefs")?.let { vp ->
            if (vp.has("kill_switch")) VpnPrefs.setKillSwitch(ctx, vp.getBoolean("kill_switch"))
            if (vp.has("require_pfs")) VpnPrefs.setRequirePfs(ctx, vp.getBoolean("require_pfs"))
            if (vp.has("per_app")) VpnPrefs.setPerAppEnabled(ctx, vp.getBoolean("per_app"))
            if (vp.has("per_app_bypass")) VpnPrefs.setPerAppBypass(ctx, vp.getBoolean("per_app_bypass"))
            if (vp.has("proto_udp")) VpnPrefs.setProtoUdp(ctx, vp.getBoolean("proto_udp"))
            if (vp.has("transport_mode")) VpnPrefs.setTransportMode(ctx, vp.getString("transport_mode"))
            if (vp.has("use_smart_tile")) VpnPrefs.setUseSmartTile(ctx, vp.getBoolean("use_smart_tile"))
            if (vp.has("auto_tune")) VpnPrefs.setAutoTune(ctx, vp.getBoolean("auto_tune"))
            if (vp.has("mtu_mode")) VpnPrefs.setMtuMode(ctx, vp.getString("mtu_mode"))
            if (vp.has("wifi_mtu")) VpnPrefs.setWifiMtu(ctx, vp.getInt("wifi_mtu"))
            if (vp.has("mobile_mtu")) VpnPrefs.setMobileMtu(ctx, vp.getInt("mobile_mtu"))
            if (vp.has("vpn_tethering")) VpnPrefs.setVpnTethering(ctx, vp.getBoolean("vpn_tethering"))
            if (vp.has("proxy_port")) VpnPrefs.setProxyPort(ctx, vp.getInt("proxy_port"))
            if (vp.has("leak_protection")) VpnPrefs.setLeakProtection(ctx, vp.getBoolean("leak_protection"))
            if (vp.has("block_ipv6")) VpnPrefs.setBlockIpv6(ctx, vp.getBoolean("block_ipv6"))
            if (vp.has("webrtc_protect")) VpnPrefs.setWebrtcProtect(ctx, vp.getBoolean("webrtc_protect"))
            if (vp.has("stealth_anti_dpi")) VpnPrefs.setStealthAntiDpi(ctx, vp.getBoolean("stealth_anti_dpi"))
            if (vp.has("xor_scramble")) VpnPrefs.setXorScramble(ctx, vp.getBoolean("xor_scramble"))
            if (vp.has("doh_enabled")) VpnPrefs.setDohEnabled(ctx, vp.getBoolean("doh_enabled"))
            if (vp.has("bypass_ir_sites")) VpnPrefs.setBypassIranianWebsites(ctx, vp.getBoolean("bypass_ir_sites"))
            if (vp.has("bypass_lan")) VpnPrefs.setBypassLan(ctx, vp.getBoolean("bypass_lan"))
            if (vp.has("strict_tunnel_dns")) VpnPrefs.setStrictTunnelDns(ctx, vp.getBoolean("strict_tunnel_dns"))
            if (vp.has("keep_alive_heartbeat")) VpnPrefs.setKeepAliveHeartbeat(ctx, vp.getBoolean("keep_alive_heartbeat"))
            if (vp.has("auto_connect_on_launch")) VpnPrefs.setAutoConnectOnLaunch(ctx, vp.getBoolean("auto_connect_on_launch"))
            if (vp.has("show_notif_speed")) VpnPrefs.setShowNotifSpeed(ctx, vp.getBoolean("show_notif_speed"))
            if (vp.has("ping_cache_minutes")) VpnPrefs.setPingCacheMinutes(ctx, vp.getInt("ping_cache_minutes"))
            if (vp.has("multi_hop_enabled")) VpnPrefs.setMultiHopEnabled(ctx, vp.getBoolean("multi_hop_enabled"))
            if (vp.has("multi_hop_mode")) VpnPrefs.setMultiHopMode(ctx, vp.getString("multi_hop_mode"))
            if (vp.has("multi_hop_entry_id")) VpnPrefs.setMultiHopEntryId(ctx, vp.optString("multi_hop_entry_id").takeIf { it.isNotBlank() && it != "null" })
            if (vp.has("multi_hop_exit_id")) VpnPrefs.setMultiHopExitId(ctx, vp.optString("multi_hop_exit_id").takeIf { it.isNotBlank() && it != "null" })
            if (vp.has("auto_protocol_fallback")) VpnPrefs.setAutoProtocolFallback(ctx, vp.getBoolean("auto_protocol_fallback"))
            if (vp.has("ir_apps_seeded")) VpnPrefs.setIrAppsSeeded(ctx, vp.getBoolean("ir_apps_seeded"))
            vp.optJSONArray("per_app_pkgs")?.let { pkgs ->
                val set = mutableSetOf<String>()
                for (k in 0 until pkgs.length()) set.add(pkgs.getString(k))
                VpnPrefs.setPerAppPackages(ctx, set)
            }
            VpnPrefs.reload(ctx)
        }

        // Restore DNS Settings
        j.optJSONObject("dns_settings")?.let { ds ->
            val mode = runCatching { DnsMode.valueOf(ds.getString("mode")) }.getOrDefault(DnsMode.OFF)
            val primary = ds.optString("primary", "1.1.1.1")
            val secondary = ds.optString("secondary", "8.8.8.8")
            DnsStore.save(ctx, DnsConfig(mode, primary, secondary))
            val sPrim = ds.optString("smart_primary")
            if (sPrim.isNotBlank() && DnsStore.valid(sPrim)) {
                val sSec = ds.optString("smart_secondary").takeIf { it.isNotBlank() && DnsStore.valid(it) }
                DnsStore.setSmart(DnsPair(sPrim, sSec))
            }

            ds.optJSONArray("custom")?.let { cArr ->
                for (k in 0 until cArr.length()) {
                    val co = cArr.getJSONObject(k)
                    val cName = co.optString("name")
                    val cPrim = co.optString("primary")
                    val cSec = co.optString("secondary")
                    if (cPrim.isNotBlank()) {
                        DnsStore.addCustom(ctx, cName, cPrim, cSec)
                    }
                }
            }
            ds.optJSONArray("hidden_builtins")?.let { hArr ->
                val hiddenSet = mutableSetOf<String>()
                for (k in 0 until hArr.length()) hiddenSet.add(hArr.getString(k))
                DnsStore.setHiddenBuiltIns(ctx, hiddenSet)
            }
            DnsStore.reload(ctx)
        }
    }

    private fun encode(d: OpenVpnData) = JSONObject().apply {
        put("version", 1); put("active", d.activeAccount); put("selected", d.selectedProfile); put("auto", d.autoSwitch)
        put("accounts", JSONArray(d.accounts.map { a -> JSONObject().apply {
            put("id", a.id); put("username", a.username); put("auth", a.auth.name)
            put("credentialRef", a.credentialRef)
            put("kind", a.kind.name); put("label", a.label)
            put("checked", a.lastChecked); put("connected", a.lastConnected); put("unavailable", a.unavailableUntil); put("error", a.lastError)
            put("subDays", a.subscriptionDays); put("expiresAt", a.expiresAt)
            put("workspace", a.workspaceId)
            put("webSynced", a.webSynced); put("lastSyncedAt", a.lastSyncedAt)
            put("isUnlimited", a.isUnlimited); put("planLabel", a.planLabel)
            a.usage?.let { put("usage", JSONObject().put("total", it.total).put("used", it.used).put("checked", it.checkedAt).put("reset", it.resetAt)) }
        } }))
        put("profiles", JSONArray(d.profiles.map { p -> JSONObject().apply {
            put("name", p.name); put("config", p.config); put("favorite", p.favorite); put("account", p.accountId); put("workspace", p.workspaceId)
            p.probe?.let { put("probe", JSONObject().put("ms", it.millis).put("checked", it.checkedAt).put("method", it.method).put("error", it.error).put("ips", JSONArray(it.healthy))) }
        } }))
    }
    private fun decode(j: JSONObject): OpenVpnData {
        require(j.getInt("version") == 1)
        val now = System.currentTimeMillis()
        val accounts = j.getJSONArray("accounts").objects().map { a ->
            val usageObj = a.optJSONObject("usage")?.let {
                ProviderUsage(it.getLong("total"), it.getLong("used"), it.getLong("checked"), it.longOrNull("reset"))
            }
            val rawUnlimited = a.optBoolean("isUnlimited", false)
            val cleanUnlimited = if (usageObj != null && usageObj.total > 0L) false else rawUnlimited
            val rawAcc = Account(a.getString("id"), a.getString("username"), AuthState.valueOf(a.getString("auth")),
                usageObj,
                a.longOrNull("checked"), a.longOrNull("connected"), a.optLong("unavailable"), a.stringOrNull("error"),
                a.optString("credentialRef", a.getString("id")),
                runCatching { AccountKind.valueOf(a.optString("kind", "TUNNELBEAR")) }.getOrDefault(AccountKind.TUNNELBEAR), a.optString("label", ""),
                subscriptionDays = a.optInt("subDays", 0).takeIf { it > 0 },
                expiresAt = a.longOrNull("expiresAt"),
                workspaceId = a.optString("workspace").takeIf { it.isNotBlank() && it != "null" },
                webSynced = a.optBoolean("webSynced", false),
                lastSyncedAt = a.longOrNull("lastSyncedAt"),
                isUnlimited = cleanUnlimited,
                planLabel = a.stringOrNull("planLabel")?.takeIf { it.isNotBlank() })
            rawAcc.normalizedUsage(now)?.let { norm -> if (norm !== rawAcc.usage) rawAcc.copy(usage = norm) else rawAcc } ?: rawAcc
        }
        val profiles = j.getJSONArray("profiles").objects().map { p ->
            val wsId = p.optString("workspace").takeIf { it.isNotBlank() && it != "null" }
            var profile = ProfileImporter.parse(p.getString("name"), p.getString("config"), emptyMap(), wsId)
                .withFavorite(p.optBoolean("favorite"))
                .withAccount(p.stringOrNull("account"))
            p.optJSONObject("probe")?.let {
                val ips = it.optJSONArray("ips")?.let { a -> (0 until a.length()).map { i -> a.getString(i) } }.orEmpty()
                profile = profile.withProbe(ProbeResult(it.longOrNull("ms"), it.getLong("checked"), it.getString("method"), it.stringOrNull("error"), ips))
            }
            profile
        }
        return OpenVpnData(accounts, profiles, j.stringOrNull("active"), j.stringOrNull("selected"), j.optBoolean("auto"))
    }
    private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }
    private fun JSONObject.stringOrNull(key: String) = if (isNull(key)) null else getString(key)
    private fun JSONObject.longOrNull(key: String) = if (isNull(key)) null else getLong(key)

    companion object {
        @Volatile private var instance: OpenVpnRepository? = null
        fun get(context: Context): OpenVpnRepository = instance ?: synchronized(this) {
            instance ?: OpenVpnRepository(context.applicationContext).also { instance = it }
        }
    }
}
