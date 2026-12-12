package com.mlmvpn.scanner.openvpn

const val BYTES_PER_GB = 1073741824L
const val BYTES_PER_MB = 1048576L
const val BYTES_PER_KB = 1024L
const val DAY_MS = 86_400_000L
const val MONTH_MS = 2_592_000_000L
enum class AccountKind { TUNNELBEAR, CUSTOM }
enum class AuthState { UNKNOWN, ACCEPTED, FAILED, VERIFICATION_REQUIRED }
enum class AccountState { READY, USAGE_UNAVAILABLE, QUOTA_LOW, DEPLETED, AUTH_FAILED, VERIFICATION_REQUIRED, UNAVAILABLE }

data class ProviderUsage(val total: Long, val used: Long, val checkedAt: Long, val resetAt: Long? = null) {
    init { require(total >= 0L && used >= 0L && checkedAt > 0) }
    val remaining: Long get() = if (total > 0L) (total - used).coerceAtLeast(0L) else -1L
    fun resetPassed(now: Long) = resetAt?.let { now >= it && it > checkedAt } == true
    fun fresh(now: Long) = now - checkedAt in 0..900_000L && !resetPassed(now)
}

data class Account(
    val id: String,
    val username: String,
    val auth: AuthState = AuthState.UNKNOWN,
    val usage: ProviderUsage? = null,
    val lastChecked: Long? = null,
    val lastConnected: Long? = null,
    val unavailableUntil: Long = 0,
    val lastError: String? = null,
    val credentialRef: String = id,
    val kind: AccountKind = AccountKind.TUNNELBEAR,
    val label: String = "",
    val subscriptionDays: Int? = null,
    val expiresAt: Long? = null,
    /** Null = TunnelBear/main workspace; non-null = Custom VPN workspace ID. */
    val workspaceId: String? = null,
    val webSynced: Boolean = false,
    val lastSyncedAt: Long? = null,
    val isUnlimited: Boolean = false,
    val planLabel: String? = null,
) {
    val displayName get() = label.ifBlank { username }
    fun remainingDays(now: Long): Int? {
        val exp = expiresAt ?: return subscriptionDays?.takeIf { it > 0 }
        val diff = exp - now
        if (diff <= 0L) return 0
        return ((diff + DAY_MS - 1L) / DAY_MS).toInt().coerceAtLeast(1)
    }
    fun resetRemainingDays(now: Long): Int? {
        val reset = usage?.resetAt ?: return null
        var target = reset
        while (target <= now) target += MONTH_MS
        val diff = target - now
        return ((diff + DAY_MS - 1L) / DAY_MS).toInt().coerceAtLeast(1)
    }
    fun normalizedUsage(now: Long): ProviderUsage? {
        val u = usage ?: return null
        var reset = u.resetAt ?: return u
        if (reset > now) return u
        while (reset <= now) reset += MONTH_MS
        return ProviderUsage(u.total, 0L, u.checkedAt.coerceAtLeast(1L), reset)
    }
    fun usable(now: Long) = auth != AuthState.FAILED && auth != AuthState.VERIFICATION_REQUIRED &&
        (isUnlimited || usage == null || usage.total == 0L || usage.remaining > 0L || usage.resetPassed(now)) && unavailableUntil <= now
    fun state(now: Long): AccountState = when {
        auth == AuthState.FAILED -> AccountState.AUTH_FAILED
        auth == AuthState.VERIFICATION_REQUIRED -> AccountState.VERIFICATION_REQUIRED
        usage != null && usage.total > 0L && usage.remaining == 0L && !usage.resetPassed(now) -> AccountState.DEPLETED
        unavailableUntil > now -> AccountState.UNAVAILABLE
        usage == null || !usage.fresh(now) -> AccountState.USAGE_UNAVAILABLE
        usage != null && usage.total > 0L && usage.remaining.toDouble() / usage.total < .1 -> AccountState.QUOTA_LOW
        else -> AccountState.READY
    }
}

object AccountPolicy {
    fun confirmedUnusable(a: Account, now: Long) = a.auth == AuthState.FAILED ||
        a.auth == AuthState.VERIFICATION_REQUIRED || (a.usage?.let { it.total > 0L && it.fresh(now) && it.remaining == 0L } == true)

    fun best(accounts: List<Account>, now: Long, excluded: Set<String> = emptySet()): Account? =
        accounts.filter { it.id !in excluded && it.usable(now) }.maxWithOrNull(
            compareBy<Account> { if (it.usage?.fresh(now) == true) 1 else 0 }
                .thenBy { if (it.auth == AuthState.ACCEPTED && now - (it.lastConnected ?: 0) in 0..86_400_000L) 1 else 0 }
                .thenBy { if (it.usage?.fresh(now) == true && it.usage.total > 0L) it.usage.remaining else -1L }
                .thenBy { it.lastConnected ?: 0 }
        )
}

data class Remote(val host: String, val port: Int, val protocol: String)
data class ProbeResult(
    val millis: Long?, val checkedAt: Long, val method: String, val error: String? = null,
    /**
     * The server addresses that answered, fastest first. One TunnelBear name is a pool of about
     * twenty servers and DNS hands out a different one on every lookup, so a delay is only true
     * of the address it was measured on -- the connect goes to these, not to a fresh lookup.
     */
    val healthy: List<String> = emptyList(),
)
class Profile(
    val id: String, val name: String, val config: String, val remotes: List<Remote>,
    val authenticatedControl: Boolean = false, val favorite: Boolean = false, val probe: ProbeResult? = null,
    /** Custom profiles belong to one custom account; TunnelBear profiles to none. */
    val accountId: String? = null,
    /** Null = TunnelBear/main OpenVPN workspace; non-null = Custom VPN workspace ID. */
    val workspaceId: String? = null,
) {
    fun withAccount(value: String?) = Profile(id, name, config, remotes, authenticatedControl, favorite, probe, value, workspaceId)
    fun withName(value: String) = Profile(id, value.trim().take(120).ifEmpty { name }, config, remotes, authenticatedControl, favorite, probe, accountId, workspaceId)
    fun withFavorite(value: Boolean) = Profile(id, name, config, remotes, authenticatedControl, value, probe, accountId, workspaceId)
    fun withWorkspace(value: String?) = Profile(id, name, config, remotes, authenticatedControl, favorite, probe, accountId, value)

    /** The username and password the file itself carries (an inline auth-user-pass block), if any. */
    val ownCredentials: Pair<String, String>? get() = inlineCredentials(config)

    /**
     * Connects without one of the app's accounts: the file needs no credentials at all
     * (certificate only), or carries its own. TunnelBear profiles always need the account.
     */
    val selfContained: Boolean
        get() = ownCredentials != null || config.lineSequence().none { it.trim().lowercase().startsWith("auth-user-pass") }

    companion object {
        fun inlineCredentials(config: String): Pair<String, String>? {
            val lines = config.lineSequence().map { it.trim() }.toList()
            val start = lines.indexOf("<auth-user-pass>")
            if (start < 0) return null
            val end = lines.indexOf("</auth-user-pass>")
            if (end < start) return null
            val body = lines.subList(start + 1, end).filter { it.isNotEmpty() }
            return body.getOrNull(0)?.let { it to body.getOrElse(1) { "" } }
        }
    }
    fun withProbe(value: ProbeResult) = Profile(id, name, config, remotes, authenticatedControl, favorite, value, accountId, workspaceId)
    override fun toString() = "OpenVPN profile $id"
}

object WorkspaceIsolationPolicy {
    fun filterProfiles(profiles: List<Profile>, workspaceId: String?): List<Profile> {
        val clean = workspaceId?.takeIf { it.isNotBlank() }
        return if (clean == null) {
            profiles.filter { it.workspaceId.isNullOrBlank() }
        } else {
            profiles.filter { it.workspaceId == clean }
        }
    }

    fun filterAccounts(accounts: List<Account>, workspaceId: String?): List<Account> {
        val clean = workspaceId?.takeIf { it.isNotBlank() }
        return if (clean == null) {
            accounts.filter { it.workspaceId.isNullOrBlank() }
        } else {
            accounts.filter { it.workspaceId == clean }
        }
    }
}

enum class ConnectionPhase { DISCONNECTED, CONNECTING, CONNECTED, RECONNECTING, DISCONNECTING, ERROR }
data class OpenVpnConnection(
    val phase: ConnectionPhase = ConnectionPhase.DISCONNECTED,
    val profileId: String? = null, val accountId: String? = null,
    val connectedAt: Long? = null, val received: Long = 0, val sent: Long = 0,
    val error: String? = null,
    /** A step before the core runs, e.g. "FRONT" while the front engine comes up. */
    val detail: String? = null,
    /** Measured through the tunnel once it carries data. */
    val exitIp: String? = null,
    val exitCountry: String? = null,
    val exitCity: String? = null,
    val multiHopEntryId: String? = null,
    val multiHopExitId: String? = null,
    val multiHopRouteLabel: String? = null,
    val workspaceId: String? = null,
) { val active get() = phase !in setOf(ConnectionPhase.DISCONNECTED, ConnectionPhase.ERROR) }

object ServerFilterPolicy {
    const val FASTEST_LIMIT = 5

    fun fastestOnline(profiles: List<Profile>, limit: Int = FASTEST_LIMIT): List<Profile> =
        profiles
            .filter { (it.probe?.millis ?: -1L) > 0L }
            .sortedWith(compareBy<Profile> { if (it.favorite) 0 else 1 }.thenBy { it.probe!!.millis!! }.thenBy { it.name })
            .take(limit)
}

data class MultiHopPair(
    val entry: Profile,
    val exit: Profile,
    val singleServerFallback: Boolean
)

object MultiHopPolicy {
    private fun sameEndpointHost(a: Profile, b: Profile): Boolean {
        val ha = a.remotes.firstOrNull()?.host?.trim()?.lowercase().orEmpty()
        val hb = b.remotes.firstOrNull()?.host?.trim()?.lowercase().orEmpty()
        return ha.isNotEmpty() && ha == hb
    }

    /**
     * Picks #1 fastest online server as Entry and #2 fastest online server (preferring a different
     * server/country host) as Exit.
     * If only 1 server responds to ping (or only 1 server exists), uses that single server
     * for both roles with [MultiHopPair.singleServerFallback] = true.
     */
    fun resolveSmartPair(candidates: List<Profile>): MultiHopPair? {
        if (candidates.isEmpty()) return null
        val online = candidates
            .filter { (it.probe?.millis ?: -1L) > 0L }
            .sortedWith(compareBy({ if (it.favorite) 0 else 1 }, { it.probe!!.millis!! }, { it.name }))
        return when {
            online.size >= 2 -> {
                val entry = online[0]
                val exit = online.drop(1).firstOrNull { !sameEndpointHost(it, entry) } ?: online[1]
                MultiHopPair(entry = entry, exit = exit, singleServerFallback = false)
            }
            online.size == 1 -> MultiHopPair(entry = online[0], exit = online[0], singleServerFallback = true)
            candidates.size >= 2 -> {
                val sorted = candidates.sortedByDescending { it.favorite }
                val entry = sorted[0]
                val exit = sorted.drop(1).firstOrNull { !sameEndpointHost(it, entry) } ?: sorted[1]
                MultiHopPair(entry = entry, exit = exit, singleServerFallback = false)
            }
            else -> MultiHopPair(entry = candidates[0], exit = candidates[0], singleServerFallback = true)
        }
    }
}

