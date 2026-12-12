package com.mlmvpn.scanner.mozilla

import org.json.JSONObject

enum class MozillaVpnPhase {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    DISCONNECTING,
    ERROR
}

object MozillaEnginePhases {
    const val STARTING = "starting"
    const val RUNNING = "running"
    const val WAITING = "waiting"
    const val ERROR = "error"
    const val OFF = "off"
}

object MozillaStateCodes {
    const val WAITING_FOR_NETWORK = "waiting_for_network"
    const val NO_ACCOUNTS = "no_accounts"
    const val NO_USABLE_ACCOUNT = "no_usable_account"
    const val PROXY_PORT_IN_USE = "proxy_port_in_use"
    const val START_FAILED = "start_failed"
}

object MozillaAccountStatuses {
    const val READY = "ready"
    const val RESERVED = "reserved"
    const val REAUTH_REQUIRED = "reauth_required"
    const val UNAVAILABLE = "unavailable"
}

object MozillaSignInSteps {
    const val WORKING = "working"
    const val NEED_EMAIL_CODE = "need_email_code"
    const val NEED_TOTP = "need_totp"
    const val NEED_UNBLOCK_CODE = "need_unblock_code"
    const val NEED_CAPTCHA = "need_captcha"
    const val NEED_EMAIL_LINK = "need_email_link"
    const val DONE = "done"
    const val FAILED = "failed"
    const val CANCELLED = "cancelled"
}

object MozillaSignInErrors {
    const val NO_ACCOUNT = "no_account"
    const val WRONG_PASSWORD = "wrong_password"
    const val NO_PASSWORD = "no_password"
    const val TOO_MANY_ATTEMPTS = "too_many_attempts"
    const val UNBLOCK_CODE_REJECTED = "unblock_code_rejected"
    const val WRONG_CODE = "wrong_code"
    const val WRONG_TOTP = "wrong_totp"
    const val TOO_MANY_CODES = "too_many_codes"
    const val TIMED_OUT = "timed_out"
    const val NETWORK = "network"
    const val BLOCKED = "blocked"
    const val TOKEN_BLOCKED = "token_blocked"
}

object MozillaFailureCodes {
    const val NO_NETWORK = "no_network"
    const val UNREACHABLE = "unreachable"
    const val UPSTREAM_PROXY = "upstream_proxy"
    const val INSIDE_VPN = "inside_vpn"
    const val REFUSED = "refused"
    const val LOCATION_REFUSED = "location_refused"
    const val SIGN_IN = "sign_in"
    const val QUOTA = "quota"
    const val NOT_ENTITLED = "not_entitled"
    const val REGION = "region"
    const val SERVER = "server"
    const val NO_ACCOUNT = "no_account"
    const val TEST_SITE = "test_site"
    const val OTHER = "other"
}

data class MozillaEngineState(
    val phase: String = MozillaEnginePhases.OFF,
    val message: String = "",
    val since: String = "",
    val retryAt: String = "",
    val code: String = "",
    val address: String = ""
)

data class MozillaProxyInfo(
    val listen: String = "",
    val upstream: String = "",
    val countryCode: String = "",
    val countryName: String = "",
    val cityName: String = "",
    val selectionSource: String = "",
    val transport: String = "",
    val startedAt: String = "",
    val sleepingSince: String = "",
    val wakeError: String = "",
    val wakeErrorCode: String = "",
    val wakeFailedAt: String = "",
    val loginRequired: Boolean = false
)

data class MozillaExitInfo(
    val ipv4: String = "",
    val ipv6: String = "",
    val countryCode: String = "",
    val countryName: String = "",
    val city: String = "",
    val network: String = ""
)

data class MozillaConnectionTest(
    val at: String = "",
    val ok: Boolean = false,
    val error: String = "",
    val errorCode: String = "",
    val totalMs: Int = 0,
    val exitIpv4: String = "",
    val exitCountry: String = "",
    val exitCity: String = "",
    val exitNetwork: String = ""
)

data class MozillaTraffic(
    val up: Long = 0L,
    val down: Long = 0L,
    val directUp: Long = 0L,
    val directDown: Long = 0L,
    val upRate: Long = 0L,
    val downRate: Long = 0L
) {
    val totalUp: Long get() = up + directUp
    val totalDown: Long get() = down + directDown
}

data class MozillaUsage(
    val unlimited: Boolean = false,
    val limitBytes: Long = 0L,
    val remainingBytes: Long = 0L,
    val resetAt: String = "",
    val checkedAt: String = ""
) {
    val usedBytes: Long get() = if (unlimited) 0L else (limitBytes - remainingBytes).coerceAtLeast(0L)
}

data class MozillaAccount(
    val id: String = "",
    val name: String = "",
    val email: String = "",
    val position: Int = 0,
    val enabled: Boolean = true,
    val active: Boolean = false,
    val status: String = "",
    val reason: String = "",
    val reasonCode: String = "",
    val reasonDetail: String = "",
    val retryAt: String = "",
    val usage: MozillaUsage? = null,
    val usedPercent: Double = 0.0,
    val hasPassword: Boolean = false
) {
    val needsSignIn: Boolean get() = status == MozillaAccountStatuses.REAUTH_REQUIRED
}

data class MozillaLocation(
    val code: String = "",
    val name: String = "",
    val city: String = "",
    val server: String = "",
    val recommended: Boolean = false,
    val pingMs: Int = 0,
    val pingError: String = "",
    val cached: Boolean = false
) {
    val answered: Boolean get() = pingMs > 0
}

data class MozillaSignInState(
    val id: String = "",
    val email: String = "",
    val step: String = MozillaSignInSteps.WORKING,
    val message: String = "",
    val error: String = "",
    val errorCode: String = "",
    val passwordAccepted: Boolean = false,
    val captcha: String = "",
    val accountId: String = ""
) {
    val finished: Boolean
        get() = step == MozillaSignInSteps.DONE ||
            step == MozillaSignInSteps.FAILED ||
            step == MozillaSignInSteps.CANCELLED

    val needsAnswer: Boolean
        get() = step == MozillaSignInSteps.NEED_EMAIL_CODE ||
            step == MozillaSignInSteps.NEED_TOTP ||
            step == MozillaSignInSteps.NEED_UNBLOCK_CODE ||
            step == MozillaSignInSteps.NEED_CAPTCHA
}

data class MozillaStatus(
    val state: MozillaEngineState = MozillaEngineState(),
    val proxy: MozillaProxyInfo? = null,
    val activeAccount: MozillaAccount? = null,
    val exit: MozillaExitInfo? = null,
    val lastTest: MozillaConnectionTest? = null,
    val traffic: MozillaTraffic = MozillaTraffic(),
    val totalAccounts: Int = 0,
    val readyAccounts: Int = 0,
    val thresholdPercent: Double = 95.0,
    val connectPending: Boolean = false,
    val connectFailure: String = "",
    val selection: String = "",
    val selectionName: String = "",
    val noNetwork: Boolean = false,
    val networkChangedAt: String = ""
) {
    val proxyOn: Boolean
        get() = connectPending || (connectFailure.isEmpty() && state.phase != MozillaEnginePhases.OFF)

    fun isCurrentTest(test: MozillaConnectionTest?): Boolean {
        if (test == null || test.at.isEmpty()) return false
        val started = proxy?.startedAt.orEmpty()
        if (started.isNotEmpty() && test.at < started) return false
        if (networkChangedAt.isNotEmpty() && test.at < networkChangedAt) return false
        return true
    }

    fun confirmedByTest(): Boolean {
        val p = proxy ?: return false
        val t = lastTest ?: return false
        if (connectPending || !proxyOn || state.phase != MozillaEnginePhases.RUNNING) return false
        if (!t.ok || noNetwork || !isCurrentTest(t)) return false
        return !(p.wakeError.isNotEmpty() && p.wakeFailedAt.isNotEmpty() && p.wakeFailedAt > t.at)
    }
}

internal object MozillaJsonParser {
    private fun JSONObject.str(key: String): String =
        if (isNull(key)) "" else optString(key, "").orEmpty()

    fun parseEngineState(j: JSONObject?): MozillaEngineState {
        if (j == null) return MozillaEngineState()
        return MozillaEngineState(
            phase = j.str("phase").ifEmpty { MozillaEnginePhases.OFF },
            message = j.str("message"),
            since = j.str("since"),
            retryAt = j.str("retry_at"),
            code = j.str("code"),
            address = j.str("address")
        )
    }

    fun parseProxyInfo(j: JSONObject?): MozillaProxyInfo? {
        if (j == null) return null
        return MozillaProxyInfo(
            listen = j.str("listen"),
            upstream = j.str("upstream"),
            countryCode = j.str("country_code"),
            countryName = j.str("country_name"),
            cityName = j.str("city_name"),
            selectionSource = j.str("selection_source"),
            transport = j.str("transport"),
            startedAt = j.str("started_at"),
            sleepingSince = j.str("sleeping_since"),
            wakeError = j.str("wake_error"),
            wakeErrorCode = j.str("wake_error_code"),
            wakeFailedAt = j.str("wake_failed_at"),
            loginRequired = j.optBoolean("login_required", false)
        )
    }

    fun parseExitInfo(j: JSONObject?): MozillaExitInfo? {
        if (j == null) return null
        return MozillaExitInfo(
            ipv4 = j.str("ipv4"),
            ipv6 = j.str("ipv6"),
            countryCode = j.str("country_code"),
            countryName = j.str("country_name"),
            city = j.str("city"),
            network = j.str("network")
        )
    }

    fun parseTest(j: JSONObject?): MozillaConnectionTest? {
        if (j == null) return null
        return MozillaConnectionTest(
            at = j.str("at"),
            ok = j.optBoolean("ok", false),
            error = j.str("error"),
            errorCode = j.str("error_code"),
            totalMs = j.optInt("total_ms", 0),
            exitIpv4 = j.str("exit_ipv4"),
            exitCountry = j.str("exit_country"),
            exitCity = j.str("exit_city"),
            exitNetwork = j.str("exit_network")
        )
    }

    fun parseTraffic(j: JSONObject?): MozillaTraffic {
        if (j == null) return MozillaTraffic()
        return MozillaTraffic(
            up = j.optLong("up", 0L),
            down = j.optLong("down", 0L),
            directUp = j.optLong("direct_up", 0L),
            directDown = j.optLong("direct_down", 0L),
            upRate = j.optLong("up_rate", 0L),
            downRate = j.optLong("down_rate", 0L)
        )
    }

    fun parseUsage(j: JSONObject?): MozillaUsage? {
        if (j == null) return null
        return MozillaUsage(
            unlimited = j.optBoolean("unlimited", false),
            limitBytes = j.optLong("limit_bytes", 0L),
            remainingBytes = j.optLong("remaining_bytes", 0L),
            resetAt = j.str("reset_at"),
            checkedAt = j.str("checked_at")
        )
    }

    fun parseAccount(j: JSONObject?): MozillaAccount {
        if (j == null) return MozillaAccount()
        return MozillaAccount(
            id = j.str("id"),
            name = j.str("name"),
            email = j.str("email"),
            position = j.optInt("position", 0),
            enabled = j.optBoolean("enabled", true),
            active = j.optBoolean("active", false),
            status = j.str("status"),
            reason = j.str("reason"),
            reasonCode = j.str("reason_code"),
            reasonDetail = j.str("reason_detail"),
            retryAt = j.str("retry_at"),
            usage = parseUsage(j.optJSONObject("usage")),
            usedPercent = j.optDouble("used_percent", 0.0),
            hasPassword = j.optBoolean("has_password", false)
        )
    }

    fun parseLocation(j: JSONObject?): MozillaLocation {
        if (j == null) return MozillaLocation()
        return MozillaLocation(
            code = j.str("code"),
            name = j.str("name"),
            city = j.str("city"),
            server = j.str("server"),
            recommended = j.optBoolean("recommended", false),
            pingMs = j.optInt("ping_ms", 0),
            pingError = j.str("ping_error").ifEmpty { j.str("error") },
            cached = j.optBoolean("cached", false)
        )
    }

    fun parseSignInState(j: JSONObject): MozillaSignInState {
        return MozillaSignInState(
            id = j.str("id"),
            email = j.str("email"),
            step = j.str("step").ifEmpty { MozillaSignInSteps.WORKING },
            message = j.str("message"),
            error = j.str("error"),
            errorCode = j.str("error_code"),
            passwordAccepted = j.optBoolean("password_accepted", false),
            captcha = j.str("captcha"),
            accountId = j.str("account_id")
        )
    }

    fun parseStatus(j: JSONObject): MozillaStatus {
        val counts = j.optJSONObject("accounts")
        return MozillaStatus(
            state = parseEngineState(j.optJSONObject("state")),
            proxy = parseProxyInfo(j.optJSONObject("proxy")),
            activeAccount = j.optJSONObject("active_account")?.let { parseAccount(it) },
            exit = parseExitInfo(j.optJSONObject("exit")),
            lastTest = parseTest(j.optJSONObject("last_test")),
            traffic = parseTraffic(j.optJSONObject("traffic")),
            totalAccounts = counts?.optInt("total", 0) ?: 0,
            readyAccounts = counts?.optInt(MozillaAccountStatuses.READY, 0) ?: 0,
            thresholdPercent = j.optDouble("switch_threshold_percent", 95.0),
            connectPending = j.optBoolean("connect_pending", false),
            connectFailure = j.str("connect_failure"),
            selection = j.str("selection"),
            selectionName = j.str("selection_name"),
            noNetwork = j.optBoolean("no_network", false),
            networkChangedAt = j.str("network_changed_at")
        )
    }
}
