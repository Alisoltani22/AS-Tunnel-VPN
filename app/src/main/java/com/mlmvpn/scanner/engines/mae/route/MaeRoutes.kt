package com.mlmvpn.scanner.engines.mae.route

enum class RouteKind { DIRECT, WARP, SERVERLESS, WORKER }

class CircuitBreaker {
    companion object {
        fun key(routeId: String, net: String): String = "$routeId:$net"
    }
}

object DirectRoute
object FragmentRoute
object RouteHealth
object RouteProvider
object ServerlessRoute
object UsExitRoute
object UserConfigRoute
object WarpRoute
object WorkerRoute
