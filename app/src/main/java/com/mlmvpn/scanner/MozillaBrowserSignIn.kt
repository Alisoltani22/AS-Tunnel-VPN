package com.mlmvpn.scanner

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.mlmvpn.scanner.mozilla.FxaWebChannelAction
import com.mlmvpn.scanner.mozilla.FxaWebChannelHandler
import com.mlmvpn.scanner.mozilla.MozillaCoreClient
import com.mlmvpn.scanner.mozilla.MozillaManager
import com.mlmvpn.scanner.mozilla.MozillaSignInState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URLEncoder
import kotlin.coroutines.resume

private class FxaJsBridge(private val onRaw: (String) -> Unit) {
    @JavascriptInterface
    fun postMessage(raw: String) {
        onRaw(raw)
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun MozillaBrowserSignInDialog(
    prefillEmail: String = "",
    isFa: Boolean,
    onDismiss: () -> Unit,
    onFinished: (email: String, state: MozillaSignInState) -> Unit,
    onFallbackDirect: () -> Unit
) {
    val context = LocalContext.current
    val appCtx = remember { context.applicationContext }
    val mainExecutor = remember { ContextCompat.getMainExecutor(appCtx) }
    val scope = rememberCoroutineScope()
    val channelHandler = remember { FxaWebChannelHandler() }

    var proxyReady by remember { mutableStateOf(false) }
    var proxyActive by remember { mutableStateOf(false) }
    var proxyAddr by remember { mutableStateOf<String?>(null) }
    var useProxy by remember { mutableStateOf(true) }
    var pageLoading by remember { mutableStateOf(true) }
    var loadProgress by remember { mutableStateOf(0) }
    var awaitingConfirmation by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var activeSignInId by remember { mutableStateOf<String?>(null) }
    var followJob by remember { mutableStateOf<Job?>(null) }

    val targetUrl = remember(prefillEmail) {
        val base = "https://accounts.firefox.com/?context=fx_desktop_v3&service=sync&action=email"
        if (prefillEmail.isNotBlank()) {
            "$base&email=${URLEncoder.encode(prefillEmail, "UTF-8")}"
        } else base
    }

    suspend fun applyProxySetting(enable: Boolean) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            proxyActive = false
            return
        }
        val proxyController = ProxyController.getInstance()
        if (!enable) {
            withTimeoutOrNull(1_500L) {
                suspendCancellableCoroutine { cont ->
                    runCatching {
                        proxyController.clearProxyOverride(mainExecutor) {
                            proxyActive = false
                            if (cont.isActive) cont.resume(Unit)
                        }
                    }.onFailure {
                        proxyActive = false
                        if (cont.isActive) cont.resume(Unit)
                    }
                }
            }
            return
        }
        val ready = MozillaManager.ensureCoreReady(appCtx)
        val addr = proxyAddr ?: if (ready) {
            runCatching { MozillaCoreClient.openSignInProxy(appCtx, 0) }.getOrNull()
        } else null
        proxyAddr = addr
        if (!addr.isNullOrBlank()) {
            val cleanRule = addr.removePrefix("http://").removePrefix("https://")
            val config = ProxyConfig.Builder()
                .addProxyRule(cleanRule)
                .build()
            withTimeoutOrNull(2_000L) {
                suspendCancellableCoroutine { cont ->
                    runCatching {
                        proxyController.setProxyOverride(
                            config,
                            mainExecutor
                        ) {
                            proxyActive = true
                            if (cont.isActive) cont.resume(Unit)
                        }
                    }.onFailure {
                        proxyActive = false
                        if (cont.isActive) cont.resume(Unit)
                    }
                }
            }
        } else {
            proxyActive = false
        }
        useProxy = proxyActive
    }

    LaunchedEffect(Unit) {
        channelHandler.reset()
        // Clear stale FxA session cookies so adding multiple accounts starts cleanly
        runCatching {
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(true)
            cm.removeAllCookies(null)
            cm.flush()
        }
        applyProxySetting(useProxy)
        proxyReady = true
    }

    DisposableEffect(Unit) {
        onDispose {
            followJob?.cancel()
            followJob = null
            val pendingId = activeSignInId
            activeSignInId = null
            runCatching {
                webViewRef?.stopLoading()
                webViewRef?.destroy()
                webViewRef = null
            }
            if (proxyActive && WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
                runCatching {
                    ProxyController.getInstance().clearProxyOverride(
                        mainExecutor,
                        Runnable {}
                    )
                }
            }
            CoroutineScope(Dispatchers.IO).launch {
                if (!pendingId.isNullOrBlank()) {
                    MozillaCoreClient.cancelSignIn(appCtx, pendingId)
                }
                MozillaCoreClient.closeSignInProxy(appCtx)
            }
        }
    }

    BackHandler {
        val wv = webViewRef
        if (wv != null && wv.canGoBack()) {
            wv.goBack()
        } else {
            onDismiss()
        }
    }

    // Rendered as an in-Activity full-screen overlay (not a floating Dialog window)
    // so hardware-accelerated WebView surfaces never turn black on HyperOS / MIUI devices.
    Surface(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(50f)
            .background(Bg)
            .statusBarsPadding()
            .navigationBarsPadding(),
        color = Bg
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top Header Bar
            Surface(
                color = CardBg,
                border = BorderStroke(1.dp, CardBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "Close",
                                tint = TextPrimary
                            )
                        }
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = if (isFa) "ورود با مرورگر موزیلا" else "Firefox Browser Sign-In",
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (pageLoading && loadProgress in 1..99) {
                                    "accounts.firefox.com • $loadProgress%"
                                } else {
                                    "accounts.firefox.com"
                                },
                                color = Muted,
                                fontSize = 11.sp,
                                maxLines = 1
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Surface(
                                onClick = {
                                    val next = !useProxy
                                    useProxy = next
                                    errorMessage = null
                                    pageLoading = true
                                    loadProgress = 5
                                    scope.launch {
                                        applyProxySetting(next)
                                        webViewRef?.loadUrl(targetUrl)
                                    }
                                },
                                shape = RoundedCornerShape(8.dp),
                                color = (if (proxyActive) Cyan else Amber).copy(alpha = 0.18f),
                                border = BorderStroke(1.dp, (if (proxyActive) Cyan else Amber).copy(alpha = 0.5f))
                            ) {
                                Text(
                                    text = if (proxyActive) "PROXY" else "DIRECT",
                                    color = if (proxyActive) Cyan else Amber,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                            IconButton(
                                onClick = {
                                    errorMessage = null
                                    pageLoading = true
                                    loadProgress = 5
                                    webViewRef?.reload() ?: webViewRef?.loadUrl(targetUrl)
                                },
                                enabled = proxyReady,
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Refresh,
                                    contentDescription = "Reload",
                                    tint = Cyan,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                    if (pageLoading || !proxyReady) {
                        if (loadProgress in 1..99 && proxyReady) {
                            LinearProgressIndicator(
                                progress = loadProgress / 100f,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(2.5.dp),
                                color = Cyan,
                                trackColor = Card2
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(2.5.dp),
                                color = Cyan,
                                trackColor = Card2
                            )
                        }
                    }
                }
            }

            // Non-blocking status strip once FxA WebChannel reports fxaccounts:login.
            if (awaitingConfirmation) {
                Surface(
                    color = Cyan.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, Cyan.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            color = Cyan,
                            strokeWidth = 2.dp
                        )
                        Text(
                            text = if (isFa) {
                                "نشست دریافت شد — در صورت درخواست کد تأیید ایمیل یا 2FA، آن را در همین صفحه وارد کنید."
                            } else {
                                "Session captured — complete any email or 2FA code prompt right here."
                            },
                            color = TextPrimary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // Body
            Box(modifier = Modifier.weight(1f).fillMaxWidth().background(Color.White)) {
                if (!proxyReady) {
                    Column(
                        modifier = Modifier.fillMaxSize().background(Bg),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator(color = Cyan)
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = if (isFa) "در حال آماده‌سازی درگاه ورود موزیلا…" else "Preparing Mozilla sign-in tunnel…",
                            color = Muted,
                            fontSize = 13.sp
                        )
                    }
                } else if (errorMessage != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Bg)
                            .padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("⚠️", fontSize = 36.sp)
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = if (isFa) "بارگذاری صفحه ورود موزیلا ناموفق بود" else "Failed to load Mozilla sign-in page",
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = errorMessage.orEmpty(),
                            color = Muted,
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(20.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(
                                onClick = {
                                    errorMessage = null
                                    pageLoading = true
                                    loadProgress = 5
                                    webViewRef?.loadUrl(targetUrl)
                                },
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(if (isFa) "تلاش مجدد" else "Retry", color = Cyan)
                            }
                            OutlinedButton(
                                onClick = {
                                    val nextProxy = !useProxy
                                    useProxy = nextProxy
                                    errorMessage = null
                                    pageLoading = true
                                    loadProgress = 5
                                    scope.launch {
                                        applyProxySetting(nextProxy)
                                        webViewRef?.loadUrl(targetUrl)
                                    }
                                },
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(
                                    text = if (useProxy) {
                                        if (isFa) "اتصال مستقیم (DIRECT)" else "Switch to DIRECT"
                                    } else {
                                        if (isFa) "استفاده از PROXY" else "Switch to PROXY"
                                    },
                                    color = Amber
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = onFallbackDirect,
                            colors = ButtonDefaults.buttonColors(containerColor = Cyan, contentColor = Color.Black),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(
                                text = if (isFa) "ورود مستقیم با ایمیل" else "Direct Email Sign-In",
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                } else {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            WebView(ctx).apply {
                                webViewRef = this
                                layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                                setBackgroundColor(android.graphics.Color.WHITE)
                                setLayerType(View.LAYER_TYPE_HARDWARE, null)
                                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.databaseEnabled = true
                                settings.useWideViewPort = true
                                settings.loadWithOverviewMode = true
                                settings.javaScriptCanOpenWindowsAutomatically = true
                                settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                                settings.userAgentString =
                                    "Mozilla/5.0 (Android 14; Mobile; rv:145.0) Gecko/145.0 Firefox/145.0"

                                val bridge = FxaJsBridge { raw ->
                                    post {
                                        when (val action = channelHandler.handleRawMessage(raw)) {
                                            is FxaWebChannelAction.ReplyJs -> {
                                                evaluateJavascript(action.script, null)
                                            }
                                            is FxaWebChannelAction.SessionCaptured -> {
                                                val resolvedEmail = action.email.ifBlank { prefillEmail }
                                                if (resolvedEmail.isBlank()) {
                                                    errorMessage = if (isFa) {
                                                        "ایمیل حساب از صفحه فایرفاکس دریافت نشد."
                                                    } else {
                                                        "Email address missing from Firefox session."
                                                    }
                                                    return@post
                                                }
                                                followJob?.cancel()
                                                val prevId = activeSignInId
                                                activeSignInId = null
                                                awaitingConfirmation = true
                                                followJob = scope.launch {
                                                    if (!prevId.isNullOrBlank()) {
                                                        MozillaCoreClient.cancelSignIn(appCtx, prevId)
                                                    }
                                                    try {
                                                        var st = MozillaCoreClient.startBrowserSignIn(
                                                            appCtx,
                                                            resolvedEmail,
                                                            action.sessionToken
                                                        )
                                                        activeSignInId = st.id
                                                        while (!st.finished) {
                                                            delay(1_000L)
                                                            st = MozillaCoreClient.signInState(appCtx, st.id)
                                                        }
                                                        activeSignInId = null
                                                        awaitingConfirmation = false
                                                        onFinished(resolvedEmail, st)
                                                    } catch (e: Exception) {
                                                        awaitingConfirmation = false
                                                        val raw = e.message.orEmpty()
                                                        errorMessage = formatBrowserSignInError(raw, isFa)
                                                    }
                                                }
                                            }
                                            null -> Unit
                                        }
                                    }
                                }
                                addJavascriptInterface(bridge, "ArmanFxa")
                                if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                                    runCatching {
                                        WebViewCompat.addDocumentStartJavaScript(
                                            this,
                                            FxaWebChannelHandler.buildHookJs(),
                                            setOf("https://accounts.firefox.com")
                                        )
                                    }
                                }

                                webChromeClient = object : WebChromeClient() {
                                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                        loadProgress = newProgress
                                        if (newProgress >= 95) pageLoading = false
                                    }
                                }
                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(
                                        view: WebView?,
                                        request: WebResourceRequest?
                                    ): Boolean {
                                        val uri = request?.url ?: return false
                                        val scheme = uri.scheme?.lowercase().orEmpty()
                                        if (scheme == "http" || scheme == "https" || scheme == "about") {
                                            return false
                                        }
                                        runCatching {
                                            ctx.startActivity(Intent(Intent.ACTION_VIEW, uri))
                                        }
                                        return true
                                    }

                                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                        pageLoading = true
                                        view?.evaluateJavascript(FxaWebChannelHandler.buildHookJs(), null)
                                    }

                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        pageLoading = false
                                        loadProgress = 100
                                        view?.evaluateJavascript(FxaWebChannelHandler.buildHookJs(), null)
                                    }

                                    override fun onReceivedError(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                        error: WebResourceError?
                                    ) {
                                        if (request?.isForMainFrame == true) {
                                            val code = error?.errorCode ?: -1
                                            val desc = error?.description?.toString().orEmpty()
                                            if (code == -1 && (desc.isEmpty() || desc.contains("ABORTED", ignoreCase = true))) {
                                                return
                                            }
                                            pageLoading = false
                                            errorMessage = desc.ifBlank { "Network error ($code)" }
                                        }
                                    }
                                }

                                loadUrl(targetUrl)
                            }
                        }
                    )

                    if (pageLoading && loadProgress < 35) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Bg.copy(alpha = 0.85f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(color = Cyan)
                                Text(
                                    text = if (isFa) {
                                        "در حال بارگذاری صفحه فایرفاکس ($loadProgress%)…\nدر صورت کندی روی دکمه PROXY در بالا بزنید تا به DIRECT تغییر کند"
                                    } else {
                                        "Loading Firefox Sign-In ($loadProgress%)…\nTap PROXY above to switch to DIRECT if slow"
                                    },
                                    color = Muted,
                                    fontSize = 12.sp,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(horizontal = 24.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Bottom Fallback Bar
            Surface(
                color = CardBg,
                border = BorderStroke(1.dp, CardBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (isFa) "صفحه باز نشد یا کد دارید؟" else "Need email form?",
                        color = Muted,
                        fontSize = 11.sp
                    )
                    TextButton(
                        onClick = onFallbackDirect,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = if (isFa) "🔐 ورود مستقیم با ایمیل" else "🔐 Direct Email Sign-In",
                            color = Cyan,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }
    }
}

private fun formatBrowserSignInError(raw: String, isFa: Boolean): String {
    val low = raw.lowercase()
    return when {
        low.isBlank() -> if (isFa) "افزودن حساب موزیلا ناموفق بود." else "Failed to add Mozilla account."
        "token missing" in low || "loopback" in low || "core" in low || "unsatisfied" in low ->
            if (isFa) "هسته موزیلا هنوز آماده نیست؛ لطفاً یک بار صفحه را ببندید و دوباره تلاش کنید."
            else "Mozilla core is not ready; please close and retry."
        "not_entitled" in low || "subscription" in low || "entitlement" in low ->
            if (isFa) "این حساب فایرفاکس اشتراک فعال Mozilla VPN ندارد."
            else "This Firefox account does not have an active Mozilla VPN subscription."
        "already" in low && "exist" in low ->
            if (isFa) "این حساب قبلاً اضافه شده است." else "This account is already added."
        "timeout" in low || "deadline" in low || "eof" in low || "reset" in low || "network" in low ->
            if (isFa) "ارتباط با سرورهای فایرفاکس قطع یا کند شد؛ حالت PROXY/DIRECT در بالا را تغییر دهید و دوباره تلاش کنید."
            else "Connection to Firefox timed out; toggle PROXY/DIRECT at the top and retry."
        else -> raw
    }
}
