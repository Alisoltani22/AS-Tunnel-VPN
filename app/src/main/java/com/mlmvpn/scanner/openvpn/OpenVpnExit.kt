package com.mlmvpn.scanner.openvpn

import org.json.JSONObject
import java.net.URL
import javax.net.ssl.HttpsURLConnection

data class ExitDetails(val ip: String, val countryCode: String?, val city: String?)

/**
 * One small HTTPS request that proves data crosses the tunnel and says where it comes out.
 */
object OpenVpnExit {
    private const val URL_STR = "https://ipwho.is/"

    /** Details (ip, country code, city) or null. */
    fun probe(timeoutMs: Int): ExitDetails? {
        return runCatching {
            val conn = URL(URL_STR).openConnection() as HttpsURLConnection
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs
            conn.setRequestProperty("User-Agent", "Mozilla/5.0")
            if (conn.responseCode != 200) return null
            val text = conn.inputStream.use { it.bufferedReader().readText() }
            val o = JSONObject(text)
            if (!o.optBoolean("success", true)) return null
            val ip = o.optString("ip").takeIf { it.isNotBlank() } ?: return null
            val countryCode = o.optString("country_code").takeIf { it.length == 2 }
            val city = o.optString("city").takeIf { it.isNotBlank() }
            ExitDetails(ip, countryCode, city)
        }.getOrNull()
    }
}
