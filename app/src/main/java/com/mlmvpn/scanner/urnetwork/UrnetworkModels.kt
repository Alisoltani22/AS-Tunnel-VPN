package com.mlmvpn.scanner.urnetwork

import org.json.JSONArray
import org.json.JSONObject

enum class UrnetworkVpnPhase {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    DISCONNECTING,
    ERROR
}

data class UrnetworkLocation(
    val id: String,
    val locationIdStr: String = "",
    val locationGroupIdStr: String = "",
    val clientIdStr: String = "",
    val bestAvailable: Boolean = false,
    val name: String = "",
    val city: String = "",
    val region: String = "",
    val country: String = "",
    val countryCode: String = "",
    val locationType: String = "country",
    val providerCount: Int = 0,
    val matchDistance: Int = 0,
    val stable: Boolean = false,
    val strongPrivacy: Boolean = false,
    val promoted: Boolean = false,
    val pingMs: Int = -1,
    val pingError: String = "",
    val cached: Boolean = false
) {
    val answered: Boolean get() = pingMs > 0
    val failed: Boolean get() = pingMs <= 0 && pingError.isNotEmpty()
    val untested: Boolean get() = pingMs <= 0 && pingError.isEmpty()

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("location_id", locationIdStr)
        put("location_group_id", locationGroupIdStr)
        put("client_id", clientIdStr)
        put("best_available", bestAvailable)
        put("name", name)
        put("city", city)
        put("region", region)
        put("country", country)
        put("country_code", countryCode)
        put("location_type", locationType)
        put("provider_count", providerCount)
        put("match_distance", matchDistance)
        put("stable", stable)
        put("strong_privacy", strongPrivacy)
        put("promoted", promoted)
        put("ping_ms", pingMs)
        put("ping_error", pingError)
        put("cached", cached)
    }

    companion object {
        fun fromJson(o: JSONObject): UrnetworkLocation = UrnetworkLocation(
            id = o.optString("id"),
            locationIdStr = o.optString("location_id"),
            locationGroupIdStr = o.optString("location_group_id"),
            clientIdStr = o.optString("client_id"),
            bestAvailable = o.optBoolean("best_available", false),
            name = o.optString("name"),
            city = o.optString("city"),
            region = o.optString("region"),
            country = o.optString("country"),
            countryCode = o.optString("country_code"),
            locationType = o.optString("location_type", "country"),
            providerCount = o.optInt("provider_count", 0),
            matchDistance = o.optInt("match_distance", 0),
            stable = o.optBoolean("stable", false),
            strongPrivacy = o.optBoolean("strong_privacy", false),
            promoted = o.optBoolean("promoted", false),
            pingMs = o.optInt("ping_ms", -1),
            pingError = o.optString("ping_error"),
            cached = o.optBoolean("cached", false)
        )
    }
}

data class UrnetworkBalance(
    val startBalanceByteCount: Long = 0L,
    val availableByteCount: Long = 0L,
    val usedBalanceByteCount: Long = 0L,
    val pendingByteCount: Long = 0L,
    val isPro: Boolean = false,
    val isGuest: Boolean = false,
    val isLoaded: Boolean = false,
    val shownPlan: String = "",
    val updateTime: String = "",
    val lastFetchError: String = ""
) {
    val totalEffectiveBytes: Long
        get() = when {
            startBalanceByteCount > 0L -> startBalanceByteCount
            availableByteCount + usedBalanceByteCount > 0L -> availableByteCount + usedBalanceByteCount
            else -> 0L
        }

    val remainingRatio: Float
        get() {
            val total = totalEffectiveBytes
            if (total <= 0L) return if (isPro) 1f else 0f
            return (availableByteCount.toFloat() / total.toFloat()).coerceIn(0f, 1f)
        }

    fun toJson(): JSONObject = JSONObject().apply {
        put("start", startBalanceByteCount)
        put("available", availableByteCount)
        put("used", usedBalanceByteCount)
        put("pending", pendingByteCount)
        put("pro", isPro)
        put("guest", isGuest)
        put("loaded", isLoaded)
        put("plan", shownPlan)
        put("update_time", updateTime)
        put("error", lastFetchError)
    }

    companion object {
        fun fromJson(o: JSONObject?): UrnetworkBalance {
            if (o == null) return UrnetworkBalance()
            return UrnetworkBalance(
                startBalanceByteCount = o.optLong("start", 0L),
                availableByteCount = o.optLong("available", 0L),
                usedBalanceByteCount = o.optLong("used", 0L),
                pendingByteCount = o.optLong("pending", 0L),
                isPro = o.optBoolean("pro", false),
                isGuest = o.optBoolean("guest", false),
                isLoaded = o.optBoolean("loaded", false),
                shownPlan = o.optString("plan"),
                updateTime = o.optString("update_time"),
                lastFetchError = o.optString("error")
            )
        }
    }
}

data class UrnetworkAccountState(
    val signedIn: Boolean = false,
    val isGuest: Boolean = false,
    val isPro: Boolean = false,
    val networkName: String = "",
    val networkId: String = "",
    val userAuth: String = "",
    val verified: Boolean = false,
    val points: Double = 0.0,
    val referralCode: String = "",
    val totalReferrals: Long = 0L,
    val bonusGibPerDay: Long = 0L,
    val activeSessionsCount: Int = 0,
    val pendingVerifyUserAuth: String = ""
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("signed_in", signedIn)
        put("guest", isGuest)
        put("pro", isPro)
        put("network_name", networkName)
        put("network_id", networkId)
        put("user_auth", userAuth)
        put("verified", verified)
        put("points", points)
        put("referral_code", referralCode)
        put("total_referrals", totalReferrals)
        put("bonus_gib", bonusGibPerDay)
        put("sessions", activeSessionsCount)
        put("pending_verify", pendingVerifyUserAuth)
    }

    companion object {
        fun fromJson(o: JSONObject?): UrnetworkAccountState {
            if (o == null) return UrnetworkAccountState()
            return UrnetworkAccountState(
                signedIn = o.optBoolean("signed_in", false),
                isGuest = o.optBoolean("guest", false),
                isPro = o.optBoolean("pro", false),
                networkName = o.optString("network_name"),
                networkId = o.optString("network_id"),
                userAuth = o.optString("user_auth"),
                verified = o.optBoolean("verified", false),
                points = o.optDouble("points", 0.0),
                referralCode = o.optString("referral_code"),
                totalReferrals = o.optLong("total_referrals", 0L),
                bonusGibPerDay = o.optLong("bonus_gib", 0L),
                activeSessionsCount = o.optInt("sessions", 0),
                pendingVerifyUserAuth = o.optString("pending_verify")
            )
        }
    }
}

data class UrnetworkApiKeyItem(
    val id: String,
    val name: String,
    val createTime: String
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("create_time", createTime)
    }

    companion object {
        fun fromJson(o: JSONObject): UrnetworkApiKeyItem = UrnetworkApiKeyItem(
            id = o.optString("id"),
            name = o.optString("name"),
            createTime = o.optString("create_time")
        )
    }
}

data class UrnetworkPerfConfig(
    val windowType: String = "auto", // "auto", "quality", "speed"
    val allowDirect: Boolean = false,
    val postQuantum: Boolean = true,
    val provideControlMode: String = "never", // "never", "auto", "always", "network"
    val provideNetworkMode: String = "wifi", // "wifi", "all"
    val provideState: String = ""
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("window_type", windowType)
        put("allow_direct", allowDirect)
        put("post_quantum", postQuantum)
        put("provide_control", provideControlMode)
        put("provide_network", provideNetworkMode)
        put("provide_state", provideState)
    }

    companion object {
        fun fromJson(o: JSONObject?): UrnetworkPerfConfig {
            if (o == null) return UrnetworkPerfConfig()
            return UrnetworkPerfConfig(
                windowType = o.optString("window_type", "auto").ifBlank { "auto" },
                allowDirect = o.optBoolean("allow_direct", false),
                postQuantum = o.optBoolean("post_quantum", true),
                provideControlMode = o.optString("provide_control", "never").ifBlank { "never" },
                provideNetworkMode = o.optString("provide_network", "wifi").ifBlank { "wifi" },
                provideState = o.optString("provide_state")
            )
        }
    }
}

data class UrnetworkProtocolConfig(
    val transportMode: String = "auto", // "auto", "h1", "h3", "dns", "dnspump"
    val activeTransportMode: String = "",
    val transportStatusSummary: String = "",
    val vlessEnabled: Boolean = false,
    val vlessLink: String = "",
    val vlessSummary: String = "",
    val vlessValidError: String = "",
    val controlDohUrls: List<String> = emptyList(),
    val ipFamilyPolicy: Long = 0L, // 0 = Auto, 1 = Force4, 2 = Force6
    val ipFamilyStatus: String = ""
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("transport_mode", transportMode)
        put("active_transport_mode", activeTransportMode)
        put("transport_status_summary", transportStatusSummary)
        put("vless_enabled", vlessEnabled)
        put("vless_link", vlessLink)
        put("vless_summary", vlessSummary)
        put("vless_error", vlessValidError)
        put("control_doh", JSONArray(controlDohUrls))
        put("ip_policy", ipFamilyPolicy)
        put("ip_status", ipFamilyStatus)
    }

    companion object {
        fun fromJson(o: JSONObject?): UrnetworkProtocolConfig {
            if (o == null) return UrnetworkProtocolConfig()
            val arr = o.optJSONArray("control_doh")
            val urls = buildList {
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        arr.optString(i).takeIf { it.isNotBlank() }?.let(::add)
                    }
                }
            }
            return UrnetworkProtocolConfig(
                transportMode = o.optString("transport_mode", "auto").ifBlank { "auto" },
                activeTransportMode = o.optString("active_transport_mode"),
                transportStatusSummary = o.optString("transport_status_summary"),
                vlessEnabled = o.optBoolean("vless_enabled", false),
                vlessLink = o.optString("vless_link"),
                vlessSummary = o.optString("vless_summary"),
                vlessValidError = o.optString("vless_error"),
                controlDohUrls = urls,
                ipFamilyPolicy = o.optLong("ip_policy", 0L),
                ipFamilyStatus = o.optString("ip_status")
            )
        }
    }
}

data class UrnetworkSavedAccountSummary(
    val id: String,
    val networkId: String = "",
    val networkName: String = "",
    val userAuth: String = "",
    val isGuest: Boolean = false,
    val isPro: Boolean = false,
    val verified: Boolean = false,
    val availableBytes: Long = 0L,
    val usedBytes: Long = 0L,
    val startBytes: Long = 0L,
    val isActive: Boolean = false,
    val lastUsedMs: Long = 0L
) {
    val totalEffectiveBytes: Long
        get() = when {
            startBytes > 0L -> startBytes
            availableBytes + usedBytes > 0L -> availableBytes + usedBytes
            else -> 0L
        }

    val remainingRatio: Float
        get() {
            val total = totalEffectiveBytes
            if (total <= 0L) return if (isPro) 1f else 0f
            return (availableBytes.toFloat() / total.toFloat()).coerceIn(0f, 1f)
        }

    fun hasUsableQuota(): Boolean = isPro || availableBytes > 0L

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("network_id", networkId)
        put("network_name", networkName)
        put("user_auth", userAuth)
        put("guest", isGuest)
        put("pro", isPro)
        put("verified", verified)
        put("available", availableBytes)
        put("used", usedBytes)
        put("start", startBytes)
        put("active", isActive)
        put("last_used_ms", lastUsedMs)
    }

    companion object {
        fun fromJson(o: JSONObject): UrnetworkSavedAccountSummary = UrnetworkSavedAccountSummary(
            id = o.optString("id"),
            networkId = o.optString("network_id"),
            networkName = o.optString("network_name"),
            userAuth = o.optString("user_auth"),
            isGuest = o.optBoolean("guest", false),
            isPro = o.optBoolean("pro", false),
            verified = o.optBoolean("verified", false),
            availableBytes = o.optLong("available", 0L),
            usedBytes = o.optLong("used", 0L),
            startBytes = o.optLong("start", 0L),
            isActive = o.optBoolean("active", false),
            lastUsedMs = o.optLong("last_used_ms", 0L)
        )
    }
}

data class UrnetworkTunnelConfig(
    val activeMtu: Int = 1420,
    val blockIpv6: Boolean = true,
    val webrtcProtect: Boolean = true,
    val killSwitch: Boolean = false,
    val leakProtection: Boolean = true,
    val strictTunnelDns: Boolean = true,
    val bypassIran: Boolean = true,
    val bypassLan: Boolean = true,
    val perAppEnabled: Boolean = false,
    val perAppBypass: Boolean = false,
    val perAppPackages: List<String> = emptyList(),
    val showNotifSpeed: Boolean = true,
    val dnsMode: String = "SMART",
    val dnsPrimary: String = "",
    val dnsSecondary: String = "",
    val dohEnabled: Boolean = false,
    val stealthAntiDpi: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("mtu", activeMtu)
        put("block_ipv6", blockIpv6)
        put("webrtc", webrtcProtect)
        put("kill_switch", killSwitch)
        put("leak", leakProtection)
        put("strict_dns", strictTunnelDns)
        put("bypass_ir", bypassIran)
        put("bypass_lan", bypassLan)
        put("per_app_en", perAppEnabled)
        put("per_app_bypass", perAppBypass)
        put("per_app_pkgs", JSONArray(perAppPackages))
        put("notif_speed", showNotifSpeed)
        put("dns_mode", dnsMode)
        put("dns_primary", dnsPrimary)
        put("dns_secondary", dnsSecondary)
        put("doh", dohEnabled)
        put("anti_dpi", stealthAntiDpi)
    }

    companion object {
        fun fromJson(o: JSONObject?): UrnetworkTunnelConfig {
            if (o == null) return UrnetworkTunnelConfig()
            val pkgsArr = o.optJSONArray("per_app_pkgs")
            val pkgs = buildList {
                if (pkgsArr != null) {
                    for (i in 0 until pkgsArr.length()) {
                        pkgsArr.optString(i).takeIf { it.isNotBlank() }?.let(::add)
                    }
                }
            }
            return UrnetworkTunnelConfig(
                activeMtu = o.optInt("mtu", 1420).coerceIn(1280, 1500),
                blockIpv6 = o.optBoolean("block_ipv6", true),
                webrtcProtect = o.optBoolean("webrtc", true),
                killSwitch = o.optBoolean("kill_switch", false),
                leakProtection = o.optBoolean("leak", true),
                strictTunnelDns = o.optBoolean("strict_dns", true),
                bypassIran = o.optBoolean("bypass_ir", true),
                bypassLan = o.optBoolean("bypass_lan", true),
                perAppEnabled = o.optBoolean("per_app_en", false),
                perAppBypass = o.optBoolean("per_app_bypass", false),
                perAppPackages = pkgs,
                showNotifSpeed = o.optBoolean("notif_speed", true),
                dnsMode = o.optString("dns_mode", "SMART"),
                dnsPrimary = o.optString("dns_primary"),
                dnsSecondary = o.optString("dns_secondary"),
                dohEnabled = o.optBoolean("doh", false),
                stealthAntiDpi = o.optBoolean("anti_dpi", false)
            )
        }
    }
}

data class UrnetworkGridPoint(
    val x: Int,
    val y: Int,
    val state: String,
    val extenderColorHexes: String = ""
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("x", x)
        put("y", y)
        put("state", state)
        if (extenderColorHexes.isNotBlank()) put("ext", extenderColorHexes)
    }

    companion object {
        fun fromJson(o: JSONObject): UrnetworkGridPoint = UrnetworkGridPoint(
            x = o.optInt("x", 0),
            y = o.optInt("y", 0),
            state = o.optString("state"),
            extenderColorHexes = o.optString("ext")
        )
    }
}

data class UrnetworkStatusSnapshot(
    val coreReady: Boolean = false,
    val coreError: String = "",
    val serviceRunning: Boolean = false,
    val phase: UrnetworkVpnPhase = UrnetworkVpnPhase.DISCONNECTED,
    val connectionStatus: String = "",
    val exitIp: String = "",
    val exitCountryCode: String = "",
    val exitCountryName: String = "",
    val exitCity: String = "",
    val exitIsp: String = "",
    val selectedLocationId: String = "",
    val selectedLocationName: String = "",
    val selectedBestAvailable: Boolean = true,
    val downRate: Long = 0L,
    val upRate: Long = 0L,
    val totalDown: Long = 0L,
    val totalUp: Long = 0L,
    val livePingMs: Long = -1L,
    val windowTargetSize: Long = 0L,
    val windowAdded: Long = 0L,
    val windowEval: Long = 0L,
    val windowCurrentSize: Int = 0,
    val gridWidth: Int = 0,
    val gridHeight: Int = 0,
    val gridPoints: List<UrnetworkGridPoint> = emptyList(),
    val stallReason: String = "",
    val account: UrnetworkAccountState = UrnetworkAccountState(),
    val balance: UrnetworkBalance = UrnetworkBalance(),
    val perf: UrnetworkPerfConfig = UrnetworkPerfConfig(),
    val protocol: UrnetworkProtocolConfig = UrnetworkProtocolConfig(),
    val lastError: String = ""
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("core_ready", coreReady)
        put("core_error", coreError)
        put("service_running", serviceRunning)
        put("phase", phase.name)
        put("conn_status", connectionStatus)
        put("exit_ip", exitIp)
        put("exit_cc", exitCountryCode)
        put("exit_cn", exitCountryName)
        put("exit_city", exitCity)
        put("exit_isp", exitIsp)
        put("sel_loc_id", selectedLocationId)
        put("sel_loc_name", selectedLocationName)
        put("sel_best", selectedBestAvailable)
        put("down_rate", downRate)
        put("up_rate", upRate)
        put("total_down", totalDown)
        put("total_up", totalUp)
        put("ping_ms", livePingMs)
        put("win_target", windowTargetSize)
        put("win_added", windowAdded)
        put("win_eval", windowEval)
        put("win_cur", windowCurrentSize)
        put("grid_w", gridWidth)
        put("grid_h", gridHeight)
        if (gridPoints.isNotEmpty()) {
            val arr = JSONArray()
            gridPoints.forEach { arr.put(it.toJson()) }
            put("grid_pts", arr)
        }
        put("stall_reason", stallReason)
        put("account", account.toJson())
        put("balance", balance.toJson())
        put("perf", perf.toJson())
        put("protocol", protocol.toJson())
        put("last_error", lastError)
    }

    companion object {
        fun fromJson(o: JSONObject?): UrnetworkStatusSnapshot {
            if (o == null) return UrnetworkStatusSnapshot()
            val phase = runCatching {
                UrnetworkVpnPhase.valueOf(o.optString("phase", "DISCONNECTED"))
            }.getOrDefault(UrnetworkVpnPhase.DISCONNECTED)
            val ptsArr = o.optJSONArray("grid_pts")
            val pts = buildList {
                if (ptsArr != null) {
                    for (i in 0 until ptsArr.length()) {
                        ptsArr.optJSONObject(i)?.let { add(UrnetworkGridPoint.fromJson(it)) }
                    }
                }
            }
            return UrnetworkStatusSnapshot(
                coreReady = o.optBoolean("core_ready", false),
                coreError = o.optString("core_error"),
                serviceRunning = o.optBoolean("service_running", false),
                phase = phase,
                connectionStatus = o.optString("conn_status"),
                exitIp = o.optString("exit_ip"),
                exitCountryCode = o.optString("exit_cc"),
                exitCountryName = o.optString("exit_cn"),
                exitCity = o.optString("exit_city"),
                exitIsp = o.optString("exit_isp"),
                selectedLocationId = o.optString("sel_loc_id"),
                selectedLocationName = o.optString("sel_loc_name"),
                selectedBestAvailable = o.optBoolean("sel_best", true),
                downRate = o.optLong("down_rate", 0L),
                upRate = o.optLong("up_rate", 0L),
                totalDown = o.optLong("total_down", 0L),
                totalUp = o.optLong("total_up", 0L),
                livePingMs = o.optLong("ping_ms", -1L),
                windowTargetSize = o.optLong("win_target", 0L),
                windowAdded = o.optLong("win_added", 0L),
                windowEval = o.optLong("win_eval", 0L),
                windowCurrentSize = o.optInt("win_cur", 0),
                gridWidth = o.optInt("grid_w", 0),
                gridHeight = o.optInt("grid_h", 0),
                gridPoints = pts,
                stallReason = o.optString("stall_reason"),
                account = UrnetworkAccountState.fromJson(o.optJSONObject("account")),
                balance = UrnetworkBalance.fromJson(o.optJSONObject("balance")),
                perf = UrnetworkPerfConfig.fromJson(o.optJSONObject("perf")),
                protocol = UrnetworkProtocolConfig.fromJson(o.optJSONObject("protocol")),
                lastError = o.optString("last_error")
            )
        }
    }
}

/**
 * Pure URnetwork location sorting & selection helpers (official BrowseLocations order:
 * Favorites pinned first, then highest provider count, then localized name).
 */
object UrnetworkLocations {
    const val BEST_AVAILABLE_ID = "__best__"

    fun isConcreteLocation(loc: UrnetworkLocation): Boolean {
        if (loc.bestAvailable) return false
        if (loc.id.isBlank() || loc.id == BEST_AVAILABLE_ID) return false
        return loc.countryCode.isNotBlank() || loc.name.isNotBlank()
    }

    fun sortLocations(
        locations: List<UrnetworkLocation>,
        favoriteIds: Set<String> = emptySet(),
        displayNameProvider: (UrnetworkLocation) -> String = { it.name.ifBlank { it.countryCode } }
    ): List<UrnetworkLocation> {
        val favs = favoriteIds.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        return locations.sortedWith(
            compareBy<UrnetworkLocation>(
                { it.id.trim() !in favs },
                { -it.providerCount },
                { displayNameProvider(it).lowercase() }
            )
        )
    }

    fun pickBestServer(
        locations: List<UrnetworkLocation>,
        excludeIds: Set<String> = emptySet()
    ): UrnetworkLocation? {
        val excluded = excludeIds.map { it.trim() }.toSet()
        return locations
            .filter { isConcreteLocation(it) && it.id.trim() !in excluded && it.providerCount > 0 }
            .maxWithOrNull(compareBy<UrnetworkLocation>({ it.stable }, { it.providerCount }))
    }
}

object UrnetworkIpc {
    const val MSG_REGISTER_CLIENT = 1
    const val MSG_COMMAND = 2
    const val MSG_STATUS_PUSH = 3
    const val MSG_LOCATIONS_PUSH = 4
    const val MSG_API_KEYS_PUSH = 5
    const val MSG_COMMAND_RESULT = 6
    const val MSG_TRAFFIC_DELTA = 7
    const val MSG_SESSION_EVENT = 8
    const val MSG_ACCOUNTS_PUSH = 9

    const val KEY_JSON = "json"
    const val KEY_CMD = "cmd"
    const val KEY_REQ_ID = "req_id"

    const val CMD_SYNC_CONFIG = "sync_config"
    const val CMD_REFRESH_ALL = "refresh_all"
    const val CMD_GUEST_LOGIN = "guest_login"
    const val CMD_PASSWORD_LOGIN = "password_login"
    const val CMD_SIGNUP = "signup"
    const val CMD_UPGRADE_GUEST = "upgrade_guest"
    const val CMD_VERIFY_OTP = "verify_otp"
    const val CMD_RESEND_OTP = "resend_otp"
    const val CMD_AUTH_CODE_LOGIN = "auth_code_login"
    const val CMD_JWT_LOGIN = "jwt_login"
    const val CMD_LOGOUT = "logout"
    const val CMD_REDEEM_BALANCE_CODE = "redeem_balance_code"
    const val CMD_REFRESH_BALANCE = "refresh_balance"
    const val CMD_LIST_API_KEYS = "list_api_keys"
    const val CMD_CREATE_API_KEY = "create_api_key"
    const val CMD_DELETE_API_KEY = "delete_api_key"
    const val CMD_SELECT_LOCATION = "select_location"
    const val CMD_CONNECT = "connect"
    const val CMD_DISCONNECT = "disconnect"
    const val CMD_SWITCH_ROUTE = "switch_route"
    const val CMD_SET_TRANSPORT = "set_transport"
    const val CMD_SWITCH_ACCOUNT = "switch_account"
    const val CMD_REMOVE_ACCOUNT = "remove_account"
    const val CMD_REFRESH_LOCATIONS = "refresh_locations"
    const val CMD_SET_PERF = "set_perf"
    const val CMD_SET_VLESS = "set_vless"
    const val CMD_VALIDATE_VLESS = "validate_vless"
    const val CMD_SET_CONTROL_DOH = "set_control_doh"
    const val CMD_SET_IP_FAMILY = "set_ip_family"
}
