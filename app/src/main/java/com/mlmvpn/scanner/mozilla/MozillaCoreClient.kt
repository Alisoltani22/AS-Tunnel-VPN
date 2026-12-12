package com.mlmvpn.scanner.mozilla

import android.content.Context
import go.Seq
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import mobile.Mobile
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.Proxy
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class MozillaApiException(val statusCode: Int, override val message: String) : Exception(message)

class MozillaCoreUnavailable(override val message: String, cause: Throwable? = null) :
    Exception(message, cause)

data class MozillaLocationsResult(
    val locations: List<MozillaLocation>,
    val pingedAt: String
)

data class MozillaAccountsResult(
    val accounts: List<MozillaAccount>,
    val thresholdPercent: Double
)

/**
 * Manages the Go `mobile` core lifecycle and communicates with its authenticated loopback HTTP API.
 * All loopback calls explicitly bypass any system/VPN proxy via [Proxy.NO_PROXY].
 */
object MozillaCoreClient {
    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    private val EMPTY_JSON_BODY = "{}".toRequestBody(JSON_MEDIA_TYPE)

    private val clientNormal: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .build()
    }

    private val clientSlow: OkHttpClient by lazy {
        clientNormal.newBuilder()
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    private val clientSlowest: OkHttpClient by lazy {
        clientNormal.newBuilder()
            .readTimeout(155, TimeUnit.SECONDS)
            .build()
    }

    private val startMutex = kotlinx.coroutines.sync.Mutex()

    fun dataDir(context: Context): File = File(context.applicationContext.filesDir, "core")

    fun lastCoreError(): String = runCatching { Mobile.lastError() }.getOrNull().orEmpty()

    @Synchronized
    fun startCoreBlocking(context: Context, on: Boolean) {
        val app = context.applicationContext
        val dir = dataDir(app)
        if (!dir.exists()) dir.mkdirs()
        Seq.setContext(app)
        if (!Mobile.running()) {
            Mobile.start(dir.absolutePath, on)
        } else if (on && !Mobile.isOn()) {
            Mobile.setOn(true)
        }
    }

    suspend fun ensureStarted(context: Context, on: Boolean = false): Boolean = startMutex.lock().let {
        try {
            withContext(Dispatchers.IO) {
                startCoreBlocking(context, on)
                val dir = dataDir(context)
                val tokenFile = File(dir, "local-api.token")
                repeat(40) {
                    val addr = runCatching { Mobile.dashboardAddress() }.getOrNull().orEmpty()
                    val token = runCatching {
                        if (tokenFile.exists()) tokenFile.readText().replace("\uFEFF", "").trim() else ""
                    }.getOrDefault("")
                    if (addr.isNotBlank() && token.isNotBlank() && Mobile.running()) {
                        return@withContext true
                    }
                    delay(100)
                }
                Mobile.running()
            }
        } finally {
            startMutex.unlock()
        }
    }

    private fun resolveEndpoint(context: Context): Pair<String, String> {
        val dir = dataDir(context)
        val tokenFile = File(dir, "local-api.token")
        val token = runCatching {
            if (tokenFile.exists()) tokenFile.readText().replace("\uFEFF", "").trim() else ""
        }.getOrDefault("")
        if (token.isEmpty()) {
            val err = runCatching { Mobile.lastError() }.getOrNull().orEmpty()
            throw MozillaCoreUnavailable(err.ifEmpty { "Core API token missing" })
        }
        val rawAddr = runCatching { Mobile.dashboardAddress() }.getOrNull().orEmpty().ifBlank { "127.0.0.1:10820" }
        val baseUrl = normalizeLoopbackUrl(rawAddr)
        return baseUrl to token
    }

    private fun normalizeLoopbackUrl(listen: String): String {
        val colon = listen.lastIndexOf(':')
        var host = if (colon < 0) listen else listen.substring(0, colon)
        val port = if (colon < 0) 10820 else (listen.substring(colon + 1).toIntOrNull() ?: 10820)
        if (host.startsWith("[") && host.endsWith("]")) {
            host = host.substring(1, host.length - 1)
        }
        if (host.isEmpty() || host == "0.0.0.0" || host == "::") host = "127.0.0.1"
        return "http://$host:$port"
    }

    private suspend fun requestJson(
        context: Context,
        method: String,
        path: String,
        body: JSONObject? = null,
        http: OkHttpClient = clientNormal
    ): JSONObject = withContext(Dispatchers.IO) {
        try {
            executeJsonRequest(context, method, path, body, http)
        } catch (e: MozillaCoreUnavailable) {
            if (ensureStarted(context, on = false)) {
                executeJsonRequest(context, method, path, body, http)
            } else {
                throw e
            }
        }
    }

    private suspend fun executeJsonRequest(
        context: Context,
        method: String,
        path: String,
        body: JSONObject?,
        http: OkHttpClient
    ): JSONObject {
        val (baseUrl, token) = resolveEndpoint(context)
        val reqBuilder = Request.Builder()
            .url("$baseUrl$path")
            .header("X-Local-Token", token)
            .header("Accept", "application/json")

        val jsonBody = (body?.toString()?.toRequestBody(JSON_MEDIA_TYPE)) ?: EMPTY_JSON_BODY
        when (method) {
            "GET" -> reqBuilder.get()
            "DELETE" -> reqBuilder.delete(jsonBody)
            "POST" -> reqBuilder.post(jsonBody)
            "PUT" -> reqBuilder.put(jsonBody)
            else -> reqBuilder.method(method, jsonBody)
        }

        val call = http.newCall(reqBuilder.build())
        return suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { runCatching { call.cancel() } }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) {
                        cont.resumeWithException(
                            MozillaCoreUnavailable(e.message ?: "Core loopback unreachable", e)
                        )
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        response.use { res ->
                            val text = res.body?.string().orEmpty()
                            val json = if (text.isBlank()) JSONObject()
                            else runCatching { JSONObject(text) }.getOrElse { JSONObject() }
                            if (!res.isSuccessful) {
                                val errMsg = json.optString("error", "").ifBlank { "HTTP ${res.code}" }
                                if (cont.isActive) {
                                    cont.resumeWithException(MozillaApiException(res.code, errMsg))
                                }
                                return
                            }
                            if (cont.isActive) {
                                cont.resume(json)
                            }
                        }
                    } catch (e: IOException) {
                        if (cont.isActive) {
                            cont.resumeWithException(
                                MozillaCoreUnavailable(e.message ?: "Core loopback read failed", e)
                            )
                        }
                    } catch (t: Throwable) {
                        if (cont.isActive) {
                            cont.resumeWithException(t)
                        }
                    }
                }
            })
        }
    }

    suspend fun status(context: Context): MozillaStatus =
        MozillaJsonParser.parseStatus(requestJson(context, "GET", "/api/status"))

    suspend fun locations(context: Context): MozillaLocationsResult {
        val j = requestJson(context, "GET", "/api/locations")
        val arr = j.optJSONArray("locations") ?: JSONArray()
        val list = buildList {
            for (i in 0 until arr.length()) {
                add(MozillaJsonParser.parseLocation(arr.optJSONObject(i)))
            }
        }
        return MozillaLocationsResult(list, if (j.isNull("pinged_at")) "" else j.optString("pinged_at", ""))
    }

    suspend fun pingLocations(
        context: Context,
        codes: List<String>,
        fresh: Boolean = true
    ): MozillaLocationsResult {
        val body = JSONObject()
            .put("codes", JSONArray(codes))
            .put("fresh", fresh)
        val j = requestJson(context, "POST", "/api/locations/ping", body, clientSlowest)
        val arr = j.optJSONArray("locations") ?: JSONArray()
        val list = buildList {
            for (i in 0 until arr.length()) {
                add(MozillaJsonParser.parseLocation(arr.optJSONObject(i)))
            }
        }
        return MozillaLocationsResult(list, if (j.isNull("pinged_at")) "" else j.optString("pinged_at", ""))
    }

    suspend fun setLocation(context: Context, country: String) {
        requestJson(context, "POST", "/api/location", JSONObject().put("country", country))
    }

    suspend fun accounts(context: Context): MozillaAccountsResult {
        val j = requestJson(context, "GET", "/api/accounts")
        val arr = j.optJSONArray("accounts") ?: JSONArray()
        val list = buildList {
            for (i in 0 until arr.length()) {
                add(MozillaJsonParser.parseAccount(arr.optJSONObject(i)))
            }
        }
        return MozillaAccountsResult(list, j.optDouble("switch_threshold_percent", 95.0))
    }

    suspend fun activateAccount(context: Context, id: String) {
        requestJson(context, "POST", "/api/accounts/${seg(id)}/activate")
    }

    suspend fun setAccountEnabled(context: Context, id: String, enabled: Boolean) {
        requestJson(
            context,
            "POST",
            "/api/accounts/${seg(id)}/enabled",
            JSONObject().put("enabled", enabled)
        )
    }

    suspend fun refreshAccount(context: Context, id: String) {
        requestJson(context, "POST", "/api/accounts/${seg(id)}/refresh", null, clientSlow)
    }

    suspend fun removeAccount(context: Context, id: String) {
        requestJson(context, "DELETE", "/api/accounts/${seg(id)}")
    }

    suspend fun setAccountOrder(context: Context, ids: List<String>) {
        requestJson(context, "POST", "/api/accounts/order", JSONObject().put("ids", JSONArray(ids)))
    }

    suspend fun startSignIn(context: Context, email: String, password: String): MozillaSignInState {
        val j = requestJson(
            context,
            "POST",
            "/api/signin",
            JSONObject().put("email", email).put("password", password)
        )
        return MozillaJsonParser.parseSignInState(j)
    }

    suspend fun startSignInAgain(context: Context, accountId: String): MozillaSignInState {
        val j = requestJson(
            context,
            "POST",
            "/api/signin",
            JSONObject().put("account_id", accountId)
        )
        return MozillaJsonParser.parseSignInState(j)
    }

    suspend fun startBrowserSignIn(
        context: Context,
        email: String,
        sessionToken: String
    ): MozillaSignInState {
        val j = requestJson(
            context,
            "POST",
            "/api/signin/browser",
            JSONObject().put("email", email).put("session_token", sessionToken)
        )
        return MozillaJsonParser.parseSignInState(j)
    }

    suspend fun openSignInProxy(context: Context, port: Int = 0): String {
        val j = requestJson(
            context,
            "POST",
            "/api/signin/browser/proxy",
            JSONObject().put("port", port)
        )
        val addr = j.optString("address", "")
        if (addr.isBlank()) throw MozillaApiException(500, "No sign-in proxy address")
        return addr
    }

    suspend fun closeSignInProxy(context: Context) {
        runCatching { requestJson(context, "DELETE", "/api/signin/browser/proxy") }
    }

    suspend fun signInState(context: Context, id: String): MozillaSignInState {
        return MozillaJsonParser.parseSignInState(requestJson(context, "GET", "/api/signin/${seg(id)}"))
    }

    suspend fun answerSignIn(context: Context, id: String, value: String): MozillaSignInState {
        return MozillaJsonParser.parseSignInState(
            requestJson(context, "POST", "/api/signin/${seg(id)}", JSONObject().put("value", value))
        )
    }

    suspend fun cancelSignIn(context: Context, id: String) {
        runCatching { requestJson(context, "DELETE", "/api/signin/${seg(id)}") }
    }

    suspend fun settings(context: Context): JSONObject {
        val j = requestJson(context, "GET", "/api/settings")
        return j.optJSONObject("config") ?: throw MozillaApiException(500, "Settings missing config")
    }

    suspend fun saveSettings(context: Context, config: JSONObject) {
        requestJson(context, "PUT", "/api/settings", JSONObject().put("config", config))
    }

    suspend fun testConnection(context: Context): MozillaConnectionTest {
        val j = requestJson(context, "POST", "/api/test", null, clientSlow)
        return MozillaJsonParser.parseTest(j) ?: MozillaConnectionTest()
    }

    suspend fun refreshDelay(context: Context): MozillaConnectionTest? {
        requestJson(context, "POST", "/api/delay", null, clientSlow)
        val st = status(context)
        return st.lastTest
    }

    suspend fun importAccountsBackup(context: Context, zipBytes: ByteArray): Pair<Int, Int> {
        val b64 = android.util.Base64.encodeToString(zipBytes, android.util.Base64.NO_WRAP)
        val j = requestJson(
            context,
            "POST",
            "/api/backup/import",
            JSONObject().put("data", b64),
            clientSlow
        )
        return j.optInt("added", 0) to j.optInt("updated", 0)
    }

    suspend fun setPower(context: Context, on: Boolean) {
        requestJson(context, "POST", "/api/power", JSONObject().put("on", on), clientSlow)
    }

    suspend fun retry(context: Context) {
        requestJson(context, "POST", "/api/retry")
    }

    private fun seg(s: String): String = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}
