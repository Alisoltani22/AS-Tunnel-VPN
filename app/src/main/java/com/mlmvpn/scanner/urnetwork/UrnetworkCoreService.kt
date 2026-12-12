package com.mlmvpn.scanner.urnetwork

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Isolated `:urnetwork` process service hosting the URnetwork Go SDK (`liburgojni.so`).
 * Communicates with main process [UrnetworkManager] strictly via Android [Messenger] IPC.
 */
class UrnetworkCoreService : Service(), UrnetworkSdkRuntime.Listener {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val clients = CopyOnWriteArraySet<Messenger>()

    private val incomingHandler = object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            when (msg.what) {
                UrnetworkIpc.MSG_REGISTER_CLIENT -> {
                    msg.replyTo?.let { reply ->
                        clients.add(reply)
                        scope.launch {
                            UrnetworkSdkRuntime.ensureInitialized(applicationContext)
                            pushStatusTo(reply, UrnetworkSdkRuntime.buildSnapshot())
                            pushLocationsTo(reply, UrnetworkSdkRuntime.getCurrentLocations())
                            pushApiKeysTo(reply, UrnetworkSdkRuntime.getCurrentApiKeys())
                            pushAccountsTo(reply, UrnetworkSdkRuntime.getSavedAccountSummaries())
                        }
                    }
                }
                UrnetworkIpc.MSG_COMMAND -> {
                    val data = msg.data
                    val cmd = data.getString(UrnetworkIpc.KEY_CMD).orEmpty()
                    val reqId = data.getString(UrnetworkIpc.KEY_REQ_ID).orEmpty()
                    val payloadStr = data.getString(UrnetworkIpc.KEY_JSON).orEmpty()
                    val replyTo = msg.replyTo
                    scope.launch {
                        handleCommand(cmd, reqId, payloadStr, replyTo)
                    }
                }
                else -> super.handleMessage(msg)
            }
        }
    }

    private val messenger = Messenger(incomingHandler)

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        UrnetworkSdkRuntime.addListener(this)
        scope.launch {
            UrnetworkSdkRuntime.ensureInitialized(applicationContext)
        }
    }

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    override fun onDestroy() {
        UrnetworkSdkRuntime.removeListener(this)
        if (activeInstance === this) activeInstance = null
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun handleCommand(cmd: String, reqId: String, payloadStr: String, replyTo: Messenger?) {
        val payload = runCatching { if (payloadStr.isNotBlank()) JSONObject(payloadStr) else JSONObject() }
            .getOrElse { JSONObject() }
        UrnetworkSdkRuntime.ensureInitialized(applicationContext)

        var ok = true
        var message = ""
        var extraJson: JSONObject? = null

        try {
            when (cmd) {
                UrnetworkIpc.CMD_SYNC_CONFIG -> {
                    val cfg = UrnetworkTunnelConfig.fromJson(payload)
                    UrnetworkSdkRuntime.applyTunnelConfig(cfg)
                }
                UrnetworkIpc.CMD_REFRESH_ALL -> {
                    UrnetworkSdkRuntime.refreshAll()
                }
                UrnetworkIpc.CMD_REFRESH_BALANCE -> {
                    UrnetworkSdkRuntime.refreshBalanceOnly()
                }
                UrnetworkIpc.CMD_GUEST_LOGIN -> {
                    val res = UrnetworkSdkRuntime.guestLogin()
                    ok = res.first
                    message = res.second
                }
                UrnetworkIpc.CMD_PASSWORD_LOGIN -> {
                    val res = UrnetworkSdkRuntime.passwordLogin(
                        payload.optString("user_auth"),
                        payload.optString("password")
                    )
                    ok = res.first
                    message = res.second
                }
                UrnetworkIpc.CMD_SIGNUP -> {
                    val res = UrnetworkSdkRuntime.signup(
                        payload.optString("user_auth"),
                        payload.optString("password"),
                        payload.optString("network_name"),
                        payload.optString("referral_code")
                    )
                    ok = res.first
                    message = res.second
                }
                UrnetworkIpc.CMD_UPGRADE_GUEST -> {
                    val res = UrnetworkSdkRuntime.upgradeGuest(
                        payload.optString("user_auth"),
                        payload.optString("password"),
                        payload.optString("network_name")
                    )
                    ok = res.first
                    message = res.second
                }
                UrnetworkIpc.CMD_VERIFY_OTP -> {
                    val res = UrnetworkSdkRuntime.verifyOtp(
                        payload.optString("user_auth"),
                        payload.optString("code")
                    )
                    ok = res.first
                    message = res.second
                }
                UrnetworkIpc.CMD_RESEND_OTP -> {
                    val res = UrnetworkSdkRuntime.resendOtp(payload.optString("user_auth"))
                    ok = res.first
                    message = res.second
                }
                UrnetworkIpc.CMD_AUTH_CODE_LOGIN -> {
                    val res = UrnetworkSdkRuntime.authCodeLogin(payload.optString("auth_code"))
                    ok = res.first
                    message = res.second
                }
                UrnetworkIpc.CMD_JWT_LOGIN -> {
                    val res = UrnetworkSdkRuntime.jwtLogin(
                        payload.optString("jwt"),
                        payload.optString("hint_label")
                    )
                    ok = res.first
                    message = res.second
                }
                UrnetworkIpc.CMD_LOGOUT -> {
                    val res = UrnetworkSdkRuntime.logout()
                    ok = res.first
                    message = res.second
                }
                UrnetworkIpc.CMD_REDEEM_BALANCE_CODE -> {
                    val res = UrnetworkSdkRuntime.redeemBalanceCode(payload.optString("secret"))
                    ok = res.first
                    message = res.second
                }
                UrnetworkIpc.CMD_LIST_API_KEYS -> {
                    val res = UrnetworkSdkRuntime.listApiKeysInternal()
                    ok = res.first
                    message = res.second
                }
                UrnetworkIpc.CMD_CREATE_API_KEY -> {
                    val res = UrnetworkSdkRuntime.createApiKey(payload.optString("name"))
                    ok = res.first
                    message = res.second
                    if (ok) {
                        extraJson = JSONObject().apply {
                            put("name", res.second)
                            put("secret_key", res.third)
                        }
                    }
                }
                UrnetworkIpc.CMD_DELETE_API_KEY -> {
                    val res = UrnetworkSdkRuntime.deleteApiKey(payload.optString("id"))
                    ok = res.first
                    message = res.second
                }
                UrnetworkIpc.CMD_SELECT_LOCATION -> {
                    UrnetworkSdkRuntime.selectLocation(payload.optString("id"))
                }
                UrnetworkIpc.CMD_CONNECT -> {
                    UrnetworkSdkRuntime.startConnection(
                        bestAvailable = payload.optBoolean("best_available", true),
                        locId = payload.optString("id").takeIf { it.isNotBlank() }
                    )
                }
                UrnetworkIpc.CMD_DISCONNECT -> {
                    UrnetworkSdkRuntime.stopConnection()
                }
                UrnetworkIpc.CMD_SWITCH_ROUTE -> {
                    UrnetworkSdkRuntime.switchConnectionRoute(
                        bestAvailable = payload.optBoolean("best_available", true),
                        locId = payload.optString("id").takeIf { it.isNotBlank() }
                    )
                }
                UrnetworkIpc.CMD_SET_TRANSPORT -> {
                    UrnetworkSdkRuntime.setTransportMode(
                        mode = payload.optString("mode", "auto"),
                        persistSetting = payload.optBoolean("persist", true)
                    )
                }
                UrnetworkIpc.CMD_SWITCH_ACCOUNT -> {
                    val res = UrnetworkSdkRuntime.switchAccount(payload.optString("id"))
                    ok = res.first
                    message = res.second
                }
                UrnetworkIpc.CMD_REMOVE_ACCOUNT -> {
                    val res = UrnetworkSdkRuntime.removeSavedAccount(payload.optString("id"))
                    ok = res.first
                    message = res.second
                }
                UrnetworkIpc.CMD_REFRESH_LOCATIONS -> {
                    UrnetworkSdkRuntime.refreshLocationsOnly()
                }
                UrnetworkIpc.CMD_SET_PERF -> {
                    UrnetworkSdkRuntime.updatePerformance(
                        windowType = payload.optString("window_type", "auto"),
                        allowDirect = payload.optBoolean("allow_direct", false),
                        postQuantum = payload.optBoolean("post_quantum", true),
                        provideControlMode = payload.optString("provide_control", "never"),
                        provideNetworkMode = payload.optString("provide_network", "wifi")
                    )
                }
                UrnetworkIpc.CMD_SET_VLESS -> {
                    val res = UrnetworkSdkRuntime.applyVlessLink(
                        enabled = payload.optBoolean("enabled", false),
                        link = payload.optString("link")
                    )
                    ok = res.first
                    message = res.second
                }
                UrnetworkIpc.CMD_VALIDATE_VLESS -> {
                    val res = UrnetworkSdkRuntime.validateVlessLink(payload.optString("link"))
                    ok = res.first
                    message = res.second
                }
                UrnetworkIpc.CMD_SET_CONTROL_DOH -> {
                    val arr = payload.optJSONArray("urls")
                    val urls = buildList {
                        if (arr != null) {
                            for (i in 0 until arr.length()) {
                                arr.optString(i).takeIf { it.isNotBlank() }?.let(::add)
                            }
                        }
                    }
                    val res = UrnetworkSdkRuntime.setControlDohUrls(urls)
                    ok = res.first
                    message = res.second
                }
                UrnetworkIpc.CMD_SET_IP_FAMILY -> {
                    UrnetworkSdkRuntime.setControlIpFamily(payload.optLong("policy", 0L))
                }
                else -> {
                    ok = false
                    message = "Unknown command: $cmd"
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Command $cmd failed", t)
            ok = false
            message = t.message ?: "Command failed"
        }

        if (reqId.isNotBlank() && replyTo != null) {
            val resObj = JSONObject().apply {
                put("ok", ok)
                put("message", message)
                extraJson?.let { put("extra", it) }
            }
            sendMessageTo(
                replyTo,
                UrnetworkIpc.MSG_COMMAND_RESULT,
                Bundle().apply {
                    putString(UrnetworkIpc.KEY_REQ_ID, reqId)
                    putString(UrnetworkIpc.KEY_CMD, cmd)
                    putString(UrnetworkIpc.KEY_JSON, resObj.toString())
                }
            )
        }
    }

    override fun onStatusChanged(snapshot: UrnetworkStatusSnapshot) {
        val b = Bundle().apply { putString(UrnetworkIpc.KEY_JSON, snapshot.toJson().toString()) }
        broadcast(UrnetworkIpc.MSG_STATUS_PUSH, b)
    }

    override fun onLocationsChanged(locations: List<UrnetworkLocation>) {
        val obj = buildLocationsBundleJson(locations)
        val b = Bundle().apply { putString(UrnetworkIpc.KEY_JSON, obj.toString()) }
        broadcast(UrnetworkIpc.MSG_LOCATIONS_PUSH, b)
    }

    override fun onApiKeysChanged(keys: List<UrnetworkApiKeyItem>) {
        val arr = JSONArray()
        keys.forEach { arr.put(it.toJson()) }
        val b = Bundle().apply { putString(UrnetworkIpc.KEY_JSON, arr.toString()) }
        broadcast(UrnetworkIpc.MSG_API_KEYS_PUSH, b)
    }

    override fun onAccountsChanged(accounts: List<UrnetworkSavedAccountSummary>) {
        val arr = JSONArray()
        accounts.forEach { arr.put(it.toJson()) }
        val b = Bundle().apply { putString(UrnetworkIpc.KEY_JSON, arr.toString()) }
        broadcast(UrnetworkIpc.MSG_ACCOUNTS_PUSH, b)
    }

    fun emitTrafficDelta(rxDelta: Long, txDelta: Long) {
        if (rxDelta <= 0L && txDelta <= 0L) return
        val json = JSONObject().apply {
            put("rx", rxDelta)
            put("tx", txDelta)
        }.toString()
        broadcast(UrnetworkIpc.MSG_TRAFFIC_DELTA, Bundle().apply { putString(UrnetworkIpc.KEY_JSON, json) })
    }

    fun emitSessionEvent(eventJson: JSONObject) {
        broadcast(
            UrnetworkIpc.MSG_SESSION_EVENT,
            Bundle().apply { putString(UrnetworkIpc.KEY_JSON, eventJson.toString()) }
        )
    }

    private fun pushStatusTo(client: Messenger, snapshot: UrnetworkStatusSnapshot) {
        sendMessageTo(
            client,
            UrnetworkIpc.MSG_STATUS_PUSH,
            Bundle().apply { putString(UrnetworkIpc.KEY_JSON, snapshot.toJson().toString()) }
        )
    }

    private fun pushLocationsTo(client: Messenger, locations: List<UrnetworkLocation>) {
        sendMessageTo(
            client,
            UrnetworkIpc.MSG_LOCATIONS_PUSH,
            Bundle().apply { putString(UrnetworkIpc.KEY_JSON, buildLocationsBundleJson(locations).toString()) }
        )
    }

    private fun pushApiKeysTo(client: Messenger, keys: List<UrnetworkApiKeyItem>) {
        val arr = JSONArray()
        keys.forEach { arr.put(it.toJson()) }
        sendMessageTo(
            client,
            UrnetworkIpc.MSG_API_KEYS_PUSH,
            Bundle().apply { putString(UrnetworkIpc.KEY_JSON, arr.toString()) }
        )
    }

    private fun pushAccountsTo(client: Messenger, accounts: List<UrnetworkSavedAccountSummary>) {
        val arr = JSONArray()
        accounts.forEach { arr.put(it.toJson()) }
        sendMessageTo(
            client,
            UrnetworkIpc.MSG_ACCOUNTS_PUSH,
            Bundle().apply { putString(UrnetworkIpc.KEY_JSON, arr.toString()) }
        )
    }

    private fun buildLocationsBundleJson(locations: List<UrnetworkLocation>): JSONObject {
        val arr = JSONArray()
        locations.forEach { arr.put(it.toJson()) }
        return JSONObject().apply {
            put("locations", arr)
        }
    }

    private fun broadcast(what: Int, data: Bundle) {
        for (client in clients) {
            if (!sendMessageTo(client, what, data)) {
                clients.remove(client)
            }
        }
    }

    private fun sendMessageTo(client: Messenger, what: Int, data: Bundle): Boolean {
        return try {
            val msg = Message.obtain(null, what)
            msg.data = data
            client.send(msg)
            true
        } catch (_: Throwable) {
            false
        }
    }

    companion object {
        private const val TAG = "UrnetworkCoreService"
        @Volatile var activeInstance: UrnetworkCoreService? = null
            private set
    }
}
