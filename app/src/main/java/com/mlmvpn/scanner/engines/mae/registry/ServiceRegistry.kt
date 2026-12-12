package com.mlmvpn.scanner.engines.mae.registry

import com.mlmvpn.scanner.engines.mae.model.ServiceDef

class ServiceRegistry(val services: List<ServiceDef> = emptyList()) {
    companion object {
        fun parse(json: String): ServiceRegistry = ServiceRegistry()
    }
}
