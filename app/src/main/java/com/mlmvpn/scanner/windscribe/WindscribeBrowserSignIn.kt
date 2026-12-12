package com.mlmvpn.scanner.windscribe

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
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
import androidx.compose.material.icons.filled.Check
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
import androidx.compose.ui.zIndex
import com.mlmvpn.scanner.Bg
import com.mlmvpn.scanner.CardBg
import com.mlmvpn.scanner.CardBorder
import com.mlmvpn.scanner.Cyan
import com.mlmvpn.scanner.TextPrimary
import com.mlmvpn.scanner.TextSecondary
import kotlinx.coroutines.delay
import org.json.JSONObject

/**
 * Full-screen in-Activity WebView for signing into Windscribe (`https://windscribe.com/login`).
 * Clears prior session cookies on launch so multiple accounts can be added cleanly.
 * Uses an in-Activity Surface (never a floating Dialog) so hardware WebView never turns black on HyperOS/MIUI.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WindscribeBrowserSignInOverlay(
    isFa: Boolean,
    onDismiss: () -> Unit,
    onAccountCaptured: (username: String, email: String, isPro: Boolean, quotaGb: Long) -> Unit
) {
    var cookiesCleared by remember { mutableStateOf(false) }
    var pageLoading by remember { mutableStateOf(true) }
    var loadProgress by remember { mutableStateOf(0) }
    var currentUrl by remember { mutableStateOf("https://windscribe.com/login") }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var detectedUser by remember { mutableStateOf("") }
    var detectedEmail by remember { mutableStateOf("") }
    var detectedPro by remember { mutableStateOf(false) }
    var detectedQuotaGb by remember { mutableStateOf(10L) }
    var readyToSave by remember { mutableStateOf(false) }
    var autoCaptured by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        runCatching {
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(true)
            cm.removeAllCookies(null)
            cm.flush()
        }
        cookiesCleared = true
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching {
                webViewRef?.stopLoading()
                webViewRef?.destroy()
                webViewRef = null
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

    fun inspectDomForAccount(wv: WebView) {
        val js = """
            (function() {
              try {
                var txt = document.body ? document.body.innerText : "";
                var u = "";
                var e = "";
                var pro = /pro\s*account|unlimited\s*data/i.test(txt);
                var userEl = document.querySelector('[data-username], .username, #username, .ma_username');
                if (userEl && userEl.innerText) u = userEl.innerText.trim();
                var emailMatch = txt.match(/[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}/);
                if (emailMatch) e = emailMatch[0];
                var qMatch = txt.match(/(\d+(?:\.\d+)?)\s*GB/i);
                var qGb = qMatch ? Math.round(parseFloat(qMatch[1])) : (pro ? 0 : 10);
                return JSON.stringify({ url: location.href, user: u, email: e, pro: pro, quotaGb: qGb, loggedIn: location.pathname.indexOf('/myaccount') !== -1 || txt.indexOf('Account Status') !== -1 || txt.indexOf('Bandwidth') !== -1 });
              } catch (err) {
                return JSON.stringify({ loggedIn: false });
              }
            })();
        """.trimIndent()

        wv.evaluateJavascript(js) { result ->
            if (result == null || result == "null") return@evaluateJavascript
            runCatching {
                val unquoted = result.trim().let {
                    if (it.startsWith("\"") && it.endsWith("\"")) {
                        org.json.JSONTokener(it).nextValue() as? String ?: it
                    } else it
                }
                val obj = JSONObject(unquoted)
                if (obj.optBoolean("loggedIn", false)) {
                    val u = obj.optString("user", "").trim()
                    val e = obj.optString("email", "").trim()
                    val pro = obj.optBoolean("pro", false)
                    val q = obj.optLong("quotaGb", if (pro) 0L else 10L)
                    if (u.isNotBlank()) detectedUser = u
                    if (e.isNotBlank()) detectedEmail = e
                    detectedPro = pro
                    detectedQuotaGb = q
                    readyToSave = true
                    if (!autoCaptured && (u.isNotBlank() || e.isNotBlank())) {
                        autoCaptured = true
                        onAccountCaptured(
                            u.ifBlank { e.substringBefore("@") },
                            e,
                            pro,
                            q
                        )
                    }
                }
            }
        }
    }

    LaunchedEffect(currentUrl, pageLoading) {
        if (!pageLoading && (currentUrl.contains("myaccount", ignoreCase = true) || currentUrl.contains("windscribe.com"))) {
            delay(650L)
            webViewRef?.let { inspectDomForAccount(it) }
        }
    }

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
                        IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Filled.Close, contentDescription = "Close", tint = TextPrimary)
                        }
                        Column(
                            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = if (isFa) "ورود از وب‌سایت Windscribe" else "Windscribe Website Sign-In",
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (pageLoading && loadProgress in 1..99) "windscribe.com • $loadProgress%" else "windscribe.com/login",
                                color = Color(0xFF38BDF8),
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(
                            onClick = { webViewRef?.reload() },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(Icons.Filled.Refresh, contentDescription = "Reload", tint = Cyan)
                        }
                    }
                    if (pageLoading) {
                        LinearProgressIndicator(
                            progress = (loadProgress.coerceIn(5, 100) / 100f),
                            modifier = Modifier.fillMaxWidth().height(2.5.dp),
                            color = Color(0xFF0EA5E9),
                            trackColor = Color.Transparent
                        )
                    }
                }
            }

            if (errorMessage != null) {
                Surface(
                    color = Color(0xFF7F1D1D).copy(alpha = 0.25f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = errorMessage!!,
                        color = Color(0xFFFCA5A5),
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
            }

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                if (cookiesCleared) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            WebView(ctx).apply {
                                layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                                setLayerType(View.LAYER_TYPE_HARDWARE, null)
                                settings.apply {
                                    javaScriptEnabled = true
                                    domStorageEnabled = true
                                    databaseEnabled = true
                                    useWideViewPort = true
                                    loadWithOverviewMode = true
                                    cacheMode = WebSettings.LOAD_DEFAULT
                                }
                                webChromeClient = object : WebChromeClient() {
                                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                        loadProgress = newProgress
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

                                    override fun onReceivedError(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                        error: WebResourceError?
                                    ) {
                                        if (request?.isForMainFrame == true) {
                                            errorMessage = if (isFa) {
                                                "خطا در بارگذاری سایت Windscribe (${error?.description ?: "Network Error"})"
                                            } else {
                                                "Failed loading Windscribe (${error?.description ?: "Network Error"})"
                                            }
                                        }
                                    }
                                }
                                webViewRef = this
                                loadUrl("https://windscribe.com/login")
                            }
                        }
                    )
                } else {
                    CircularProgressIndicator(
                        modifier = Modifier.align(Alignment.Center),
                        color = Color(0xFF38BDF8)
                    )
                }
            }

            Surface(
                color = CardBg,
                border = BorderStroke(1.dp, CardBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (readyToSave) {
                                if (isFa) "حساب شناسایی شد: ${detectedUser.ifBlank { detectedEmail.ifBlank { "Windscribe" } }}"
                                else "Account detected: ${detectedUser.ifBlank { detectedEmail.ifBlank { "Windscribe" } }}"
                            } else {
                                if (isFa) "پس از ورود در سایت، روی دکمه تایید بزنید یا منتظر صفحه MyAccount بمانید"
                                else "After logging in, stay on MyAccount or tap Confirm"
                            },
                            color = TextSecondary,
                            fontSize = 11.sp,
                            maxLines = 2
                        )
                    }
                    Button(
                        onClick = {
                            val labelUser = detectedUser.ifBlank {
                                detectedEmail.substringBefore("@").ifBlank { "windscribe_web" }
                            }
                            onAccountCaptured(labelUser, detectedEmail, detectedPro, detectedQuotaGb)
                        },
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0EA5E9))
                    ) {
                        Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(16.dp), tint = Color.White)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (isFa) "ثبت نشست وب" else "Save Session",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}
