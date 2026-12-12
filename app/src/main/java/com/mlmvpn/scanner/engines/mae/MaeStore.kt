package com.mlmvpn.scanner.engines.mae

import com.mlmvpn.scanner.engines.mae.model.RouteMetrics
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

data class MaeState(
    val cloudLinksAt: Long = 0L,
    val metrics: Map<String, RouteMetrics> = emptyMap()
)

class MaeStore(val filesDir: File) {
    val state = MutableStateFlow(MaeState())

    fun update(transform: (MaeState) -> MaeState) {
        state.update(transform)
    }
}
