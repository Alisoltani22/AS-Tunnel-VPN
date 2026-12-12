package com.mlmvpn.scanner.mozilla

import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure cache & selection logic for Mozilla VPN country servers.
 * Excludes synthetic "REC" / "fastest" rows so users select or smart-connect to concrete locations.
 */
object MozillaPingCache {
    private val PRIORITY_CODES = listOf("DE", "BG", "FI", "CH", "AT", "FR", "SE", "US", "CA", "NL", "GB", "JP", "SG")

    fun isConcreteCountry(loc: MozillaLocation): Boolean {
        val c = loc.code.trim()
        return c.isNotEmpty() && !c.equals("REC", ignoreCase = true) && !c.equals("fastest", ignoreCase = true)
    }

    fun isCacheValid(
        nowMs: Long,
        lastScanTimeMs: Long,
        cacheMinutes: Int,
        currentNetworkKey: String?,
        cachedNetworkKey: String?,
        locations: List<MozillaLocation>
    ): Boolean {
        if (lastScanTimeMs <= 0L || nowMs < lastScanTimeMs) return false
        val durationMs = cacheMinutes.coerceIn(1, 180) * 60_000L
        if ((nowMs - lastScanTimeMs) >= durationMs) return false
        if (!currentNetworkKey.isNullOrBlank() &&
            !cachedNetworkKey.isNullOrBlank() &&
            currentNetworkKey != cachedNetworkKey
        ) {
            return false
        }
        return locations.any { isConcreteCountry(it) && it.pingMs > 0 }
    }

    fun pickBestServer(
        locations: List<MozillaLocation>,
        excludedCodes: Set<String> = emptySet()
    ): MozillaLocation? {
        val excludedLower = excludedCodes.map { it.lowercase() }.toSet()
        return locations
            .filter { isConcreteCountry(it) && it.pingMs > 0 && it.code.lowercase() !in excludedLower }
            .minByOrNull { it.pingMs }
    }

    fun sortLocations(
        locations: List<MozillaLocation>,
        favorites: Set<String> = emptySet(),
        displayNameFor: (MozillaLocation) -> String = { it.name.ifBlank { it.code } }
    ): List<MozillaLocation> {
        val favUpper = favorites.map { it.trim().uppercase() }.toSet()
        return locations
            .filter(::isConcreteCountry)
            .sortedWith(
                compareBy<MozillaLocation>(
                    { if (it.code.trim().uppercase() in favUpper) 0 else 1 },
                    { if (it.pingMs > 0) 0 else 1 },
                    { if (it.pingMs > 0) it.pingMs else Int.MAX_VALUE },
                    { displayNameFor(it).lowercase() }
                )
            )
    }

    fun prioritizePingOrder(
        locations: List<MozillaLocation>,
        favorites: Set<String> = emptySet()
    ): List<MozillaLocation> {
        val concrete = locations.filter(::isConcreteCountry)
        val favUpper = favorites.map { it.trim().uppercase() }.toSet()
        val priorityRank = PRIORITY_CODES.withIndex().associate { (idx, code) -> code to idx }
        return concrete.sortedWith(
            compareBy<MozillaLocation>(
                { if (it.code.trim().uppercase() in favUpper) 0 else 1 },
                { if (it.pingMs > 0) 0 else 1 },
                { if (it.pingMs > 0) it.pingMs else Int.MAX_VALUE },
                { priorityRank[it.code.uppercase()] ?: Int.MAX_VALUE },
                { it.name.lowercase() }
            )
        )
    }

    fun serialize(locations: List<MozillaLocation>): String {
        val arr = JSONArray()
        locations.filter(::isConcreteCountry).forEach { loc ->
            if (loc.pingMs > 0 || loc.pingError.isNotEmpty()) {
                arr.put(JSONObject().apply {
                    put("code", loc.code.uppercase())
                    put("ping_ms", loc.pingMs)
                    put("ping_error", loc.pingError)
                    put("cached", loc.cached)
                })
            }
        }
        return arr.toString()
    }

    fun applyCachedPings(
        locations: List<MozillaLocation>,
        cachedJson: String
    ): List<MozillaLocation> {
        if (cachedJson.isBlank()) return locations
        val byCode = mutableMapOf<String, Triple<Int, String, Boolean>>()
        runCatching {
            val arr = JSONArray(cachedJson)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val code = obj.optString("code", "").uppercase()
                if (code.isNotEmpty()) {
                    byCode[code] = Triple(
                        obj.optInt("ping_ms", 0),
                        obj.optString("ping_error", ""),
                        obj.optBoolean("cached", false)
                    )
                }
            }
        }
        if (byCode.isEmpty()) return locations
        return locations.map { loc ->
            if (loc.pingMs > 0) loc
            else {
                val cached = byCode[loc.code.uppercase()]
                if (cached != null) {
                    loc.copy(
                        pingMs = cached.first,
                        pingError = cached.second,
                        cached = cached.third || cached.first > 0
                    )
                } else loc
            }
        }
    }
}
