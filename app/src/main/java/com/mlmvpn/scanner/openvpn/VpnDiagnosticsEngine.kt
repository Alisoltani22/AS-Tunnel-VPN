package com.mlmvpn.scanner.openvpn

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import kotlin.random.Random

enum class VpnDiagnosticCategory {
    ENDPOINT_UNREACHABLE,
    TRANSPORT_TIMEOUT,
    AUTH_OR_CERT_FAILURE,
    CONNECTED_NO_TRAFFIC,
    DNS_FAILURE,
    PENDING,
    UNKNOWN
}

enum class VpnRecoveryAction {
    RETRY,
    SELECT_SERVER,
    CHECK_CREDS,
    CHECK_DNS,
    OPEN_ADVISOR,
    DISMISS
}

data class VpnDiagnosticResult(
    val id: String,
    val category: VpnDiagnosticCategory,
    val titleFa: String,
    val explanationFa: String,
    val recommendedActionFa: String,
    val actionType: VpnRecoveryAction,
    val evidence: String,
    val canRetry: Boolean,
    val autoRemediateSupported: Boolean
)

object VpnDiagnosticsEngine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _diagnosticResult = MutableStateFlow<VpnDiagnosticResult?>(null)
    val result: StateFlow<VpnDiagnosticResult?> = _diagnosticResult.asStateFlow()

    @Volatile private var dismissedEventId: String? = null
    @Volatile private var isObserving = false

    fun dismissCurrent() {
        _diagnosticResult.value?.let {
            dismissedEventId = it.id
        }
        _diagnosticResult.value = null
    }

    fun startObserving() {
        if (isObserving) return
        isObserving = true
        scope.launch {
            OpenVpnRuntime.connection.collect { conn ->
                analyzeConnection(conn)
            }
        }
    }

    private suspend fun analyzeConnection(conn: OpenVpnConnection) = withContext(Dispatchers.IO) {
        val error = conn.error
        val phase = conn.phase

        if (phase == ConnectionPhase.DISCONNECTED && error == null) {
            _diagnosticResult.value = null
            return@withContext
        }

        if (phase == ConnectionPhase.CONNECTED) {
            delay(2000)
            if (OpenVpnRuntime.connection.value.phase == ConnectionPhase.CONNECTED) {
                _diagnosticResult.value = null
            }
            return@withContext
        }

        if (error != null) {
            val eventId = "ERR_${error}_${conn.profileId}_${conn.accountId}"
            if (eventId == dismissedEventId) return@withContext

            val diag = when (error) {
                "AUTH_FAILED", "ACCOUNT_UNAVAILABLE" -> VpnDiagnosticResult(
                    id = eventId,
                    category = VpnDiagnosticCategory.AUTH_OR_CERT_FAILURE,
                    titleFa = "خطای احراز هویت / Authentication Failed",
                    explanationFa = "احراز هویت ناموفق بود. اطلاعات ورود و اعتبار حساب را بررسی کنید.\nAuthentication failed. Please check your account credentials.",
                    recommendedActionFa = "بررسی حساب / Check Account",
                    actionType = VpnRecoveryAction.CHECK_CREDS,
                    evidence = "Server returned $error",
                    canRetry = false,
                    autoRemediateSupported = false
                )

                "PFS_UNSUPPORTED" -> VpnDiagnosticResult(
                    id = eventId,
                    category = VpnDiagnosticCategory.AUTH_OR_CERT_FAILURE,
                    titleFa = "عدم پشتیبانی سرور از Require PFS",
                    explanationFa = "گزینه «اجبار رمزنگاری پیش‌رو (Require PFS)» روشن است ولی این سرور از ECDHE/DHE پشتیبانی نمی‌کند. در دستیار هوشمند یا تنظیمات امنیت آن را خاموش کنید.\nServer does not support PFS. Disable 'Require PFS' via Smart Advisor or Security settings.",
                    recommendedActionFa = "بازکردن دستیار هوشمند / Open Advisor",
                    actionType = VpnRecoveryAction.OPEN_ADVISOR,
                    evidence = "Handshake failed: $error",
                    canRetry = false,
                    autoRemediateSupported = true
                )

                "CERT_VERIFY_FAIL", "TLS_VERSION_MIN" -> VpnDiagnosticResult(
                    id = eventId,
                    category = VpnDiagnosticCategory.AUTH_OR_CERT_FAILURE,
                    titleFa = "خطای گواهی امنیتی / Certificate Error",
                    explanationFa = "اعتبارسنجی گواهی سرور ناموفق بود. برای حفظ امنیت، اتصال متوقف شد.\nServer certificate validation failed. Connection stopped for security.",
                    recommendedActionFa = "تغییر سرور / Change Server",
                    actionType = VpnRecoveryAction.SELECT_SERVER,
                    evidence = "Handshake failed: $error",
                    canRetry = false,
                    autoRemediateSupported = false
                )

                "CONNECTION_TIMEOUT", "CONNECT_DEADLINE" -> VpnDiagnosticResult(
                    id = eventId,
                    category = VpnDiagnosticCategory.TRANSPORT_TIMEOUT,
                    titleFa = "عدم پاسخگویی پروتکل / Connection Timeout",
                    explanationFa = "پاسخی از اتصال OpenVPN دریافت نشد. شبکه یا پورت سرور را بررسی کنید.\nNo response received from OpenVPN. Network or server port may be blocked.",
                    recommendedActionFa = "تلاش مجدد / Retry",
                    actionType = VpnRecoveryAction.RETRY,
                    evidence = "Transport deadline reached ($error)",
                    canRetry = true,
                    autoRemediateSupported = true
                )

                "ENTRY_HOP_UNREACHABLE" -> VpnDiagnosticResult(
                    id = eventId,
                    category = VpnDiagnosticCategory.ENDPOINT_UNREACHABLE,
                    titleFa = "سرور ورودی Multi-Hop در دسترس نیست",
                    explanationFa = "سرور ورودی انتخاب‌شده در مسیر چندگانه پاسخ نداد. تست پینگ بگیرید، سرورهای Multi-Hop را تغییر دهید یا آن را خاموش کنید.\nSelected Multi-Hop Entry server did not respond. Run a ping scan, switch hops, or turn Multi-Hop off.",
                    recommendedActionFa = "تغییر سرور / Change Server",
                    actionType = VpnRecoveryAction.SELECT_SERVER,
                    evidence = "Entry hop probe failed ($error)",
                    canRetry = true,
                    autoRemediateSupported = false
                )

                "NETWORK_UNREACHABLE", "CONNECTION_FAILED" -> VpnDiagnosticResult(
                    id = eventId,
                    category = VpnDiagnosticCategory.ENDPOINT_UNREACHABLE,
                    titleFa = "سرور غیرقابل دسترس / Server Unreachable",
                    explanationFa = "ارتباط با آدرس سرور برقرار نشد. وضعیت شبکه یا سرور دیگری را بررسی کنید.\nCould not connect to the server address. Please try another server.",
                    recommendedActionFa = "تغییر سرور / Change Server",
                    actionType = VpnRecoveryAction.SELECT_SERVER,
                    evidence = "Socket connect failed: $error",
                    canRetry = true,
                    autoRemediateSupported = false
                )

                else -> VpnDiagnosticResult(
                    id = eventId,
                    category = VpnDiagnosticCategory.UNKNOWN,
                    titleFa = "خطای غیرمنتظره / Connection Error",
                    explanationFa = "اتصال با خطای غیرمنتظره ($error) متوقف شد. لطفاً دوباره تلاش کنید.\nConnection stopped with unexpected error ($error). Please try again.",
                    recommendedActionFa = "تلاش مجدد / Retry",
                    actionType = VpnRecoveryAction.RETRY,
                    evidence = "Unclassified error: $error",
                    canRetry = true,
                    autoRemediateSupported = false
                )
            }
            _diagnosticResult.value = diag
        }
    }

    private fun checkDnsHealth(): Boolean {
        return runCatching {
            DatagramSocket().use { s ->
                s.soTimeout = 1500
                val id = Random.nextInt(0x10000)
                val out = ByteArrayOutputStream()
                out.write(byteArrayOf((id shr 8).toByte(), id.toByte(), 1, 0, 0, 1, 0, 0, 0, 0, 0, 0))
                "google.com".split('.').forEach { out.write(it.length); out.write(it.toByteArray()) }
                out.write(0); out.write(byteArrayOf(0, 1, 0, 1))
                val q = out.toByteArray()
                s.send(DatagramPacket(q, q.size, InetAddress.getByName("1.1.1.1"), 53))
                val buf = ByteArray(512)
                s.receive(DatagramPacket(buf, buf.size))
                (buf[0] == q[0] && buf[1] == q[1])
            }
        }.getOrDefault(false)
    }
}
