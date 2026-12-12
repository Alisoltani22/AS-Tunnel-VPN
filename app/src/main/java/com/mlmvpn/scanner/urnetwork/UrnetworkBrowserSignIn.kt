package com.mlmvpn.scanner.urnetwork

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Message
import android.util.Base64
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.mlmvpn.scanner.CardBg
import com.mlmvpn.scanner.CardBorder
import com.mlmvpn.scanner.Cyan
import com.mlmvpn.scanner.TextPrimary
import com.mlmvpn.scanner.TextSecondary
import kotlinx.coroutines.delay
import org.json.JSONObject

private const val URNETWORK_OFFICIAL_AUTH_URL = "https://ur.io/?auth&next=%2Fapp"

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun UrnetworkBrowserSignInOverlay(
    isFa: Boolean,
    onDismiss: () -> Unit,
    onAccountCaptured: (String, String) -> Unit
) {
    var storageCleared by remember { mutableStateOf(false) }
    var pageLoading by remember { mutableStateOf(true) }
    var loadProgress by remember { mutableStateOf(0) }
    var currentUrl by remember { mutableStateOf(URNETWORK_OFFICIAL_AUTH_URL) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var popupWebViewRef by remember { mutableStateOf<WebView?>(null) }
    var detectedLabel by remember { mutableStateOf("") }
    var detectedJwt by remember { mutableStateOf("") }
    var detectedIsGuest by remember { mutableStateOf(false) }
    var readyToSave by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val cm = CookieManager.getInstance()
        runCatching { WebStorage.getInstance().deleteAllData() }
        cm.removeAllCookies {
            cm.flush()
            storageCleared = true
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching {
                popupWebViewRef?.stopLoading()
                popupWebViewRef?.destroy()
                popupWebViewRef = null
            }
            runCatching {
                webViewRef?.stopLoading()
                webViewRef?.destroy()
                webViewRef = null
            }
        }
    }

    BackHandler {
        val popup = popupWebViewRef
        if (popup != null) {
            if (popup.canGoBack()) {
                popup.goBack()
            } else {
                runCatching {
                    popup.stopLoading()
                    popup.destroy()
                }
                popupWebViewRef = null
            }
            return@BackHandler
        }
        val wv = webViewRef
        if (wv != null && wv.canGoBack()) {
            wv.goBack()
        } else {
            onDismiss()
        }
    }

    fun decodeJwtMeta(jwt: String): Triple<String, Boolean, Boolean> {
        return runCatching {
            val parts = jwt.split(".")
            if (parts.size < 2) return Triple("", false, false)
            val payloadBytes = Base64.decode(
                parts[1],
                Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
            )
            val json = JSONObject(String(payloadBytes, Charsets.UTF_8))
            val netName = json.optString("network_name").trim()
            val userAuth = json.optString("user_auth").trim()
                .ifBlank { json.optString("email").trim() }
            val isGuest = json.optBoolean("guest_mode", false)
            val isPro = json.optBoolean("pro", false)
            val label = listOf(netName, userAuth)
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString(" • ")
            Triple(label, isGuest, isPro)
        }.getOrDefault(Triple("", false, false))
    }

    fun inspectDomForAccount(wv: WebView) {
        if (readyToSave) return
        val js = """
            (function() {
                try {
                    var ls = window.localStorage;
                    if (!ls) return JSON.stringify({ ok: false });
                    var jwt = ls.getItem('byJwt') || ls.getItem('by_jwt') || ls.getItem('jwt') || ls.getItem('token') || "";
                    if (jwt && jwt.charAt(0) === '"') {
                        try { jwt = JSON.parse(jwt); } catch(_) {}
                    }
                    var email = ls.getItem('user_auth') || ls.getItem('email') || ls.getItem('user_email') || "";
                    if (jwt && typeof jwt === 'string' && jwt.split('.').length === 3) {
                        return JSON.stringify({ ok: true, email: email, jwt: jwt });
                    }
                } catch(e) {}
                return JSON.stringify({ ok: false });
            })();
        """.trimIndent()

        wv.evaluateJavascript(js) { res ->
            if (res != null && res != "null" && !readyToSave) {
                runCatching {
                    val unquoted = res.removePrefix("\"").removeSuffix("\"")
                        .replace("\\\"", "\"")
                        .replace("\\\\", "\\")
                    val json = JSONObject(unquoted)
                    if (json.optBoolean("ok", false)) {
                        val rawEmail = json.optString("email").trim()
                        val jwt = json.optString("jwt").trim()
                        if (jwt.isNotBlank()) {
                            val (jwtLabel, isGuest, isPro) = decodeJwtMeta(jwt)
                            val label = buildString {
                                if (jwtLabel.isNotBlank()) append(jwtLabel)
                                else if (rawEmail.isNotBlank()) append(rawEmail)
                                else append("URnetwork Account")
                                if (isPro) append(" ★ PRO")
                            }
                            detectedLabel = label
                            detectedIsGuest = isGuest
                            detectedJwt = jwt
                            readyToSave = true
                            popupWebViewRef?.let { p ->
                                runCatching { p.stopLoading(); p.destroy() }
                                popupWebViewRef = null
                            }
                        }
                    }
                }
            }
        }
    }

    // ur.io/app is a React SPA: poll localStorage periodically because history.pushState
    // does not always trigger onPageFinished.
    LaunchedEffect(storageCleared, readyToSave) {
        if (!storageCleared || readyToSave) return@LaunchedEffect
        while (!readyToSave) {
            delay(650L)
            webViewRef?.let { inspectDomForAccount(it) }
        }
    }

    fun configureWebSettings(settings: WebSettings) {
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            cacheMode = WebSettings.LOAD_DEFAULT
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = true
            val ua = userAgentString.orEmpty()
            if (ua.contains("; wv")) {
                userAgentString = ua.replace("; wv", "")
            }
        }
    }

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding(),
        color = CardBg
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (readyToSave) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = if (isFa) "✅ حساب URnetwork با موفقیت شناسایی شد" else "✅ URnetwork account identified",
                        color = Color(0xFF10B981),
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp
                    )
                    Spacer(Modifier.height(12.dp))
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xFF10B981).copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, Color(0xFF10B981).copy(alpha = 0.4f))
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = detectedLabel.ifBlank { "URnetwork Account" },
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp
                            )
                            if (detectedIsGuest) {
                                Text(
                                    text = if (isFa) "نوع حساب: مهمان وب" else "Type: Web Guest",
                                    color = TextSecondary,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(28.dp))
                    Button(
                        onClick = { onAccountCaptured(detectedLabel, detectedJwt) },
                        colors = ButtonDefaults.buttonColors(containerColor = Cyan, contentColor = Color.Black),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                    ) {
                        Text(
                            text = if (isFa) "ذخیره و ورود به برنامه" else "Save & Continue",
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = {
                            readyToSave = false
                            detectedJwt = ""
                            detectedLabel = ""
                            runCatching { WebStorage.getInstance().deleteAllData() }
                            val cm = CookieManager.getInstance()
                            cm.removeAllCookies {
                                cm.flush()
                                webViewRef?.loadUrl(URNETWORK_OFFICIAL_AUTH_URL)
                            }
                        },
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, CardBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp)
                    ) {
                        Text(
                            text = if (isFa) "ورود با یک حساب دیگر" else "Sign in with another account",
                            color = TextSecondary,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(if (isFa) "لغو" else "Cancel", color = Cyan, fontWeight = FontWeight.Bold)
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = if (isFa) "ورود / ثبت‌نام در سایت رسمی URnetwork" else "URnetwork Official Web Sign-In",
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = currentUrl,
                            color = TextSecondary,
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = { (popupWebViewRef ?: webViewRef)?.reload() },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Reload", tint = Cyan)
                    }
                }
                if (pageLoading) {
                    LinearProgressIndicator(
                        progress = (loadProgress / 100f).coerceIn(0f, 1f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp),
                        color = Cyan,
                        trackColor = Color.Transparent
                    )
                }

                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    if (storageCleared) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    layoutParams = ViewGroup.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT
                                    )
                                    setLayerType(View.LAYER_TYPE_HARDWARE, null)
                                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                                    configureWebSettings(settings)
                                    webChromeClient = object : WebChromeClient() {
                                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                            loadProgress = newProgress
                                        }

                                        override fun onCreateWindow(
                                            view: WebView?,
                                            isDialog: Boolean,
                                            isUserGesture: Boolean,
                                            resultMsg: Message?
                                        ): Boolean {
                                            val popup = WebView(ctx).apply {
                                                layoutParams = ViewGroup.LayoutParams(
                                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                                    ViewGroup.LayoutParams.MATCH_PARENT
                                                )
                                                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                                                configureWebSettings(settings)
                                                webChromeClient = object : WebChromeClient() {
                                                    override fun onCloseWindow(window: WebView?) {
                                                        popupWebViewRef?.let { p ->
                                                            runCatching { p.stopLoading(); p.destroy() }
                                                        }
                                                        popupWebViewRef = null
                                                    }
                                                }
                                                webViewClient = object : WebViewClient() {
                                                    override fun onPageFinished(v: WebView?, url: String?) {
                                                        webViewRef?.let { inspectDomForAccount(it) }
                                                    }
                                                }
                                            }
                                            popupWebViewRef = popup
                                            val transport = resultMsg?.obj as? WebView.WebViewTransport
                                            transport?.webView = popup
                                            resultMsg?.sendToTarget()
                                            return true
                                        }
                                    }
                                    webViewClient = object : WebViewClient() {
                                        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                            pageLoading = true
                                            errorMessage = null
                                            if (!url.isNullOrBlank()) currentUrl = url
                                        }

                                        override fun onPageFinished(view: WebView?, url: String?) {
                                            pageLoading = false
                                            if (!url.isNullOrBlank()) currentUrl = url
                                            if (view != null) inspectDomForAccount(view)
                                        }

                                        override fun doUpdateVisitedHistory(
                                            view: WebView?,
                                            url: String?,
                                            isReload: Boolean
                                        ) {
                                            if (!url.isNullOrBlank()) currentUrl = url
                                            if (view != null) inspectDomForAccount(view)
                                        }

                                        override fun onReceivedError(
                                            view: WebView?,
                                            request: WebResourceRequest?,
                                            error: WebResourceError?
                                        ) {
                                            if (request?.isForMainFrame == true) {
                                                errorMessage = if (isFa) {
                                                    "خطا در بارگذاری سایت URnetwork (${error?.description ?: "خطای شبکه"})"
                                                } else {
                                                    "Failed loading ur.io (${error?.description ?: "Network Error"})"
                                                }
                                            }
                                        }
                                    }
                                    webViewRef = this
                                    loadUrl(URNETWORK_OFFICIAL_AUTH_URL)
                                }
                            }
                        )
                    }

                    popupWebViewRef?.let { popup ->
                        Box(modifier = Modifier.fillMaxSize().background(CardBg)) {
                            AndroidView(
                                modifier = Modifier.fillMaxSize(),
                                factory = { popup }
                            )
                            Surface(
                                onClick = {
                                    runCatching { popup.stopLoading(); popup.destroy() }
                                    popupWebViewRef = null
                                },
                                shape = RoundedCornerShape(50),
                                color = CardBg.copy(alpha = 0.9f),
                                border = BorderStroke(1.dp, CardBorder),
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = "Close popup",
                                    tint = TextPrimary,
                                    modifier = Modifier.padding(6.dp).size(18.dp)
                                )
                            }
                        }
                    }

                    if (errorMessage != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(CardBg)
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(errorMessage!!, color = Color(0xFFEF4444), fontSize = 14.sp)
                                Spacer(Modifier.height(16.dp))
                                Button(
                                    onClick = {
                                        errorMessage = null
                                        webViewRef?.loadUrl(URNETWORK_OFFICIAL_AUTH_URL)
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = Cyan, contentColor = Color.Black)
                                ) {
                                    Text(if (isFa) "تلاش مجدد" else "Retry", fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
