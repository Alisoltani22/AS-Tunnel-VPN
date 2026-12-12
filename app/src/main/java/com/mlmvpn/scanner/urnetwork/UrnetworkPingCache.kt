package com.mlmvpn.scanner.urnetwork

import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure URnetwork location sorting & selection helpers (official BrowseLocations order:
 * Favorites pinned first, then highest provider count, then localized name — with ping cache & availability).
 */
object UrnetworkPingCache {

    const val BEST_AVAILABLE_ID = "__best__"

    fun isConcreteLocation(loc: UrnetworkLocation): Boolean {
        if (loc.bestAvailable) return false
        if (loc.id.isBlank() || loc.id == BEST_AVAILABLE_ID) return false
        return loc.countryCode.isNotBlank() || loc.name.isNotBlank()
    }

    fun isCacheValid(
        nowMs: Long,
        lastScanTimeMs: Long,
        cacheMinutes: Int,
        currentNetworkKey: String?,
        cachedNetworkKey: String?,
        locations: List<UrnetworkLocation>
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
        return locations.any { isConcreteLocation(it) && it.answered }
    }

    fun availabilityCounts(locations: List<UrnetworkLocation>): Triple<Int, Int, Int> {
        val active = locations.filter { it.answered }.size
        val failed = locations.filter { it.failed }.size
        val untested = locations.filter { it.untested }.size
        return Triple(active, failed, untested)
    }

    fun serialize(locations: List<UrnetworkLocation>): String {
        val arr = JSONArray()
        locations.filter(::isConcreteLocation).forEach { loc ->
            if (loc.pingMs > 0 || loc.pingError.isNotEmpty()) {
                arr.put(JSONObject().apply {
                    put("id", loc.id)
                    put("ping_ms", loc.pingMs)
                    put("ping_error", loc.pingError)
                    put("cached", loc.cached)
                })
            }
        }
        return arr.toString()
    }

    fun applyCachedPings(
        locations: List<UrnetworkLocation>,
        cachedJson: String
    ): List<UrnetworkLocation> {
        if (cachedJson.isBlank()) return locations
        val byId = mutableMapOf<String, Triple<Int, String, Boolean>>()
        runCatching {
            val arr = JSONArray(cachedJson)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id", "")
                if (id.isNotEmpty()) {
                    byId[id] = Triple(
                        obj.optInt("ping_ms", -1),
                        obj.optString("ping_error", ""),
                        obj.optBoolean("cached", true)
                    )
                }
            }
        }
        if (byId.isEmpty()) return locations
        return locations.map { loc ->
            if (loc.answered) loc
            else {
                val cached = byId[loc.id]
                if (cached != null) {
                    loc.copy(
                        pingMs = cached.first,
                        pingError = cached.second,
                        cached = cached.first > 0 || cached.second.isNotEmpty()
                    )
                } else loc
            }
        }
    }

    /**
     * Sorts URnetwork locations following official `BrowseLocations` semantics:
     * 1. Starred / favorite (`★`) locations pinned at top.
     * 2. Lowest ping responding first, then untested, then failed.
     * 3. Localized display name ascending.
     */
    fun sortLocations(
        locations: List<UrnetworkLocation>,
        favoriteIds: Set<String> = emptySet(),
        displayNameProvider: (UrnetworkLocation) -> String = { it.name.ifBlank { it.countryCode } }
    ): List<UrnetworkLocation> {
        val favs = favoriteIds.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        return locations.sortedWith(
            compareBy<UrnetworkLocation>(
                { if (it.id.trim() in favs) 0 else 1 },
                { if (it.pingMs > 0) 0 else 1 },
                { if (it.pingMs > 0) it.pingMs else Int.MAX_VALUE },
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
