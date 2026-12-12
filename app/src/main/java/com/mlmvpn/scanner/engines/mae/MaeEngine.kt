package com.mlmvpn.scanner.engines.mae

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PowerManager
import android.util.Log
import com.mlmvpn.core.warp.VlessXrayInjector
import com.mlmvpn.scanner.data.CloudManager
import com.mlmvpn.scanner.data.SecureStore
import com.mlmvpn.scanner.engines.game.booster.memory.NetworkKey
import com.mlmvpn.scanner.engines.game.booster.session.GameNetwork
import com.mlmvpn.scanner.engines.mae.compile.MaeConfigCompiler
import com.mlmvpn.scanner.engines.mae.control.XrayApiClient
import com.mlmvpn.scanner.engines.mae.device.DeviceSignals
import com.mlmvpn.scanner.engines.mae.egress.MaeCloudConfigs
import com.mlmvpn.scanner.engines.mae.egress.MaeEgressDeployer
import com.mlmvpn.scanner.engines.mae.egress.MaeWarp
import com.mlmvpn.scanner.engines.mae.model.Diagnosis
import com.mlmvpn.scanner.engines.mae.model.DnsPath
import com.mlmvpn.scanner.engines.mae.model.FailMode
import com.mlmvpn.scanner.engines.mae.model.FamilyPolicy
import com.mlmvpn.scanner.engines.mae.model.ForeignEgressStatus
import com.mlmvpn.scanner.engines.mae.model.Health
import com.mlmvpn.scanner.engines.mae.model.RouteMetrics
import com.mlmvpn.scanner.engines.mae.model.ServiceDef
import com.mlmvpn.scanner.engines.mae.model.ServicePolicy
import com.mlmvpn.scanner.engines.mae.policy.Decision
import com.mlmvpn.scanner.engines.mae.policy.Discovery
import com.mlmvpn.scanner.engines.mae.policy.EchoCache
import com.mlmvpn.scanner.engines.mae.policy.PolicyEngine
import com.mlmvpn.scanner.engines.mae.policy.ProbeBudget
import com.mlmvpn.scanner.engines.mae.policy.RepairLadder
import com.mlmvpn.scanner.engines.mae.policy.RouteScorer
import com.mlmvpn.scanner.engines.mae.policy.Symptom
import com.mlmvpn.scanner.engines.mae.probe.LiveCanary
import com.mlmvpn.scanner.engines.mae.probe.NetProber
import com.mlmvpn.scanner.engines.mae.probe.ProbeRoute
import com.mlmvpn.scanner.engines.mae.registry.ServiceRegistry
import com.mlmvpn.scanner.engines.mae.route.CircuitBreaker
import com.mlmvpn.scanner.engines.mae.route.DirectRoute
import com.mlmvpn.scanner.engines.mae.route.FragmentRoute
import com.mlmvpn.scanner.engines.mae.route.RouteHealth
import com.mlmvpn.scanner.engines.mae.route.RouteKind
import com.mlmvpn.scanner.engines.mae.route.RouteProvider
import com.mlmvpn.scanner.engines.mae.route.ServerlessRoute
import com.mlmvpn.scanner.engines.mae.route.UsExitRoute
import com.mlmvpn.scanner.engines.mae.route.UserConfigRoute
import com.mlmvpn.scanner.engines.mae.route.WarpRoute
import com.mlmvpn.scanner.engines.mae.route.WorkerRoute
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File
import java.net.ServerSocket
import java.util.Collections

object MaeEngine {
    private const val TAG = "MAE"
    const val NODE_ID = "mae"
    private const val BASE_ASSET = "serverless_v48_low_delay.json"
    private const val DNS_TTL_MS = 6 * 3600_000L
    private const val NET_FORGET_MS = 30L * 24 * 3600_000L
    private const val REFRESH_EVERY_MS = 15 * 60_000L
    private const val CANARY_EVERY_MS = 5 * 60_000L
    private const val STATS_EVERY_MS = 30_000L
    private const val WAKE_CHECK_AFTER_MS = 3 * 60_000L
    private const val HEAL_RECONNECT_GAP_MS = 3 * 60_000L
    private const val RECONNECT_WAIT_MS = 20_000L
    private const val NET_CACHE_MS = 3_000L

    enum class Phase { WAITING, TESTING, READY, NO_FOREIGN_ROUTE, BLOCKED, PAUSED }
    enum class NoteKind { CHECKING, FIXED, VERIFIED, NOT_FOUND, NO_FOREIGN_EXIT, HEALED, OFFLINE, NOT_CONNECTED }

    data class Note(val kind: NoteKind, val at: Long, val level: Int = 0, val routeId: String? = null, val blockers: List<String> = emptyList(), val reopen: Boolean = false)
    data class ServiceView(val def: ServiceDef, val phase: Phase, val routeId: String?, val routeKind: RouteKind?, val family: FamilyPolicy?, val country: String?, val primary: Diagnosis.Primary, val paused: Boolean, val pinned: Boolean, val note: Note?, val blockers: List<String>)
    data class Ask(val serviceId: String, val level: Int, val previous: Symptom?)

    private lateinit var app: Context
    lateinit var store: MaeStore; private set
    lateinit var registry: ServiceRegistry; private set

    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready
    private val breaker = CircuitBreaker()
    private fun bk(routeId: String, net: String) = CircuitBreaker.key(routeId, net)
    private val echoCache = EchoCache()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, e -> Log.e(TAG, "background task failed", e) })
    private val testing = MutableStateFlow<Set<String>>(emptySet())
    val testingFlow: StateFlow<Set<String>> = testing
    private val _notes = MutableStateFlow<Map<String, Note>>(emptyMap())
    val notes: StateFlow<Map<String, Note>> = _notes
    private val _ask = MutableStateFlow<Ask?>(null)
    val pendingAsk: StateFlow<Ask?> = _ask
    private val netFlow = MutableStateFlow("")

    val viewsFlow: StateFlow<List<ServiceView>> by lazy {
        val stateFlow = if (this::store.isInitialized) store.state else MutableStateFlow(MaeState())
        combine(stateFlow, testing, _notes, netFlow) { s, t, n, _ -> Triple(s, t, n) }
            .conflate().map { (s, t, n) -> views(s, t, n) }.distinctUntilChanged().flowOn(Dispatchers.Default)
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())
    }

    private data class Job2(val serviceId: String, val incident: Boolean)
    private val urgent = Channel<Job2>(Channel.UNLIMITED)
    private val soon = Channel<Job2>(Channel.UNLIMITED)
    private val queue = Channel<Job2>(Channel.UNLIMITED)
    private val queued = Collections.synchronizedSet(HashSet<String>())
    private val incidentPending = Collections.synchronizedSet(HashSet<String>())
    private val deferred = Collections.synchronizedSet(HashSet<String>())
    private val waitingForScreen = Collections.synchronizedSet(HashSet<String>())
    @Volatile private var lastRefreshAt = 0L
    @Volatile private var lastStatsAt = 0L
    private var worker: Job? = null
    private var statsJob: Job? = null
    private var healthJob: Job? = null
    private var netCallback: ConnectivityManager.NetworkCallback? = null
    private var screenReceiver: BroadcastReceiver? = null
    @Volatile private var screenOffAt = 0L
    @Volatile private var lastNet: String = ""
    @Volatile private var wantConnected = false

    fun init(context: Context) {
        synchronized(this) {
            if (this::app.isInitialized && this::store.isInitialized) return
            app = context.applicationContext
            registry = runCatching { ServiceRegistry.parse(app.assets.open("mae/services.json").bufferedReader().use { it.readText() }) }.getOrElse { ServiceRegistry.parse("{\"schema\":1,\"services\":[]}") }
            store = MaeStore(app.filesDir)
        }
        com.mlmvpn.scanner.utils.ScreenState.watch(app)
        worker = scope.launch { }
        netFlow.value = currentNet()
        _ready.value = true
    }

    suspend fun initInBackground(context: Context) = withContext(Dispatchers.IO) { init(context) }
    fun hasCloudAccount(): Boolean = runCatching { CloudManager(app).loadedAccounts().isNotEmpty() }.getOrDefault(false)
    fun currentNet(): String = runCatching { NetworkKey.current(app).key }.getOrDefault("unknown")
    fun isConnected(): Boolean = false

    fun startTunnel(context: Context) {}

    fun startTunnelAsync(context: Context) {
        init(context)
        wantConnected = true
    }

    fun stopTunnelAsync(context: Context) {
        wantConnected = false
    }

    fun buildConfig(): String {
        return runCatching { app.assets.open(BASE_ASSET).bufferedReader().use { it.readText() } }.getOrDefault("{}")
    }

    fun views(state: MaeState, testingIds: Set<String>, notes: Map<String, Note> = _notes.value): List<ServiceView> = emptyList()

    data class Provider(val id: String)

    fun providers(): List<Provider> {
        return listOf(
            Provider("warp"),
            Provider("serverless"),
            Provider("worker"),
            Provider("us-exit"),
            Provider("fragment"),
            Provider("direct")
        )
    }

    fun pin(serviceId: String, routeId: String) {
        // Pin route for service
    }
}
