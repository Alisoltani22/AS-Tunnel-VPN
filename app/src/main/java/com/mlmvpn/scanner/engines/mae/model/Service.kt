package com.mlmvpn.scanner.engines.mae.model

/** What happens to a service's traffic when no acceptable route is available. */
enum class FailMode {
    /** Fall back to the fastest bypass route: a plain site is better slow than dead. */
    OPEN,
    /** Block rather than leave by the wrong path (e.g. a service that bans accounts on an Iranian IP). */
    CLOSED,
}

/**
 * Priors from the registry: what is USUALLY true of a service. Used for cold start only. What is
 * actually true on this user's network is learned into [ObservedRequirements] and overrides these.
 */
data class ServiceHints(
    val likelyCensored: Boolean = false,
    val likelyGeoRestricted: Boolean = false,
    val usesUdp: Boolean = false,
    val prefersQuic: Boolean = false,
    val affinitySensitive: Boolean = false,
    val heavy: Boolean = false,
    val usExit: Boolean = false,
    val failMode: FailMode = FailMode.OPEN,
    val requiresForeign: Boolean = false,
    val clientChecks: List<String> = emptyList(),
)

/**
 * A safe, tiny probe: one GET of [url] that reads at most a few KB. [geoSignatures] are
 * lower-case substrings (in body or a header value) that mean "this country is not served";
 * [okSignatures] mean "this is really the service". No account, cookie or private content.
 */
data class ProbeSpec(
    val url: String,
    val geoSignatures: List<String> = emptyList(),
    val okSignatures: List<String> = emptyList(),
    val readBytes: Int = 0,
)

data class ServiceDef(
    val id: String,
    val nameKey: String,
    val displayName: String = id,
    val packages: List<String> = emptyList(),
    val domains: List<String> = emptyList(),
    val ipRanges: List<String> = emptyList(),
    val probes: List<ProbeSpec> = emptyList(),
    val hints: ServiceHints = ServiceHints(),
    val custom: Boolean = false,
    val bundle: List<String> = emptyList(),
)

/**
 * What MAE has learned a service needs on one network. Each is a belief with a confidence, and
 * UNKNOWN until evidence arrives; [ServiceHints] only seed the starting point.
 */
data class ObservedRequirements(
    val needsBypass: AxisValue = AxisValue(),
    val needsForeignGeo: AxisValue = AxisValue(),
    val needsUdp: AxisValue = AxisValue(),
    val affinity: AxisValue = AxisValue(),
) {
    companion object {
        fun fromHints(h: ServiceHints) = ObservedRequirements(
            needsBypass = prior(h.likelyCensored),
            needsForeignGeo = prior(h.likelyGeoRestricted),
            needsUdp = prior(h.usesUdp),
            affinity = prior(h.affinitySensitive),
        )

        private fun prior(likely: Boolean) =
            AxisValue(Tri.UNKNOWN, if (likely) 0.35 else 0.1, listOf("registry hint"))

        fun fromDiagnosis(d: Diagnosis, hints: ServiceHints): ObservedRequirements {
            val base = fromHints(hints)
            fun from(a: Axis, fallback: AxisValue) = d[a].takeIf { it.state != Tri.UNKNOWN } ?: fallback
            return base.copy(
                needsBypass = from(Axis.CENSORSHIP, base.needsBypass),
                needsForeignGeo = if (hints.requiresForeign) AxisValue(Tri.YES, 0.8, listOf("registry: the app refuses Iranian addresses"))
                    else from(Axis.GEO_RESTRICTION, base.needsForeignGeo),
                needsUdp = base.needsUdp,
            )
        }
    }

    val wantsForeign get() = needsForeignGeo.state == Tri.YES
    val wantsBypass get() = needsBypass.state == Tri.YES
}
