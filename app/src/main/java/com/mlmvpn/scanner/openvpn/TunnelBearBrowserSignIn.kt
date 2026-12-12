package com.mlmvpn.scanner.openvpn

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
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import com.mlmvpn.scanner.*
import kotlinx.coroutines.delay
import org.json.JSONObject
import org.json.JSONTokener

data class TunnelBearWebCapture(
    val email: String,
    val password: String,
    val snapshot: TunnelBearSnapshot,
    val cookies: String?
)

data class TunnelBearWebSyncTarget(
    val accountId: String,
    val email: String,
    val password: String,
    val cookies: String?
)

private val TB_COOKIE_URLS = listOf(
    "https://www.tunnelbear.com",
    "https://prod-api-core.tunnelbear.com",
    "https://api.tunnelbear.com"
)

private fun readTunnelBearCookies(): String? {
    val cm = CookieManager.getInstance()
    var merged: String? = null
    for (u in TB_COOKIE_URLS) {
        val c = runCatching { cm.getCookie(u) }.getOrNull()
        merged = TunnelBearAccountSync.mergeCookieStrings(merged, c)
    }
    return merged
}

private fun seedTunnelBearCookies(cookies: String?) {
    val cm = CookieManager.getInstance()
    cm.setAcceptCookie(true)
    cm.removeAllCookies(null)
    if (!cookies.isNullOrBlank()) {
        cookies.split(';').map { it.trim() }.filter { it.contains('=') }.forEach { kv ->
            for (u in TB_COOKIE_URLS) {
                runCatching { cm.setCookie(u, "$kv; Path=/") }
            }
        }
    }
    runCatching { cm.flush() }
}

private fun buildTunnelBearInspectJs(
    autoFillEmail: String? = null,
    autoFillPassword: String? = null,
    allowAutoSubmit: Boolean = false
): String {
    val safeEmailJson = JSONObject.quote(autoFillEmail.orEmpty())
    val safePassJson = JSONObject.quote(autoFillPassword.orEmpty())
    return """
        (function() {
          try {
            if (!window.__tbHooked) {
              window.__tbHooked = true;
              window.__tbCap = window.__tbCap || { email: "", password: "", apiJson: null };
              var grabInputs = function() {
                var inputs = document.querySelectorAll('input');
                for (var i = 0; i < inputs.length; i++) {
                  var el = inputs[i];
                  var t = (el.type || '').toLowerCase();
                  var n = ((el.name || '') + ' ' + (el.id || '') + ' ' + (el.autocomplete || '')).toLowerCase();
                  if ((t === 'email' || n.indexOf('email') !== -1 || n.indexOf('user') !== -1) && el.value && el.value.indexOf('@') !== -1) {
                    window.__tbCap.email = el.value.trim();
                  }
                  if (t === 'password' && el.value) {
                    window.__tbCap.password = el.value;
                  }
                }
              };
              document.addEventListener('input', grabInputs, true);
              document.addEventListener('change', grabInputs, true);
              document.addEventListener('submit', grabInputs, true);
              var origFetch = window.fetch;
              if (origFetch) {
                window.fetch = function() {
                  return origFetch.apply(this, arguments).then(function(resp) {
                    try {
                      var urlStr = (resp && resp.url) ? resp.url : '';
                      if (urlStr.indexOf('tunnelbear.com') !== -1) {
                        resp.clone().text().then(function(txt) {
                          if (txt && txt.charAt(0) === '{') {
                            try {
                              var obj = JSON.parse(txt);
                              if (obj && (obj.userDetails || obj.bearType || obj.fullVersion !== undefined || obj.paymentStatus || obj.maxBandwidth !== undefined || obj.dataLeft !== undefined || obj.usedBandwidth !== undefined || obj.remainingBandwidth !== undefined)) {
                                window.__tbCap.apiJson = txt;
                              }
                            } catch (e2) {}
                          }
                        }).catch(function(){});
                      }
                    } catch (e1) {}
                    return resp;
                  });
                };
              }
              var origOpen = XMLHttpRequest.prototype.open;
              var origSend = XMLHttpRequest.prototype.send;
              XMLHttpRequest.prototype.open = function(m, u) {
                this.__tbUrl = u || '';
                return origOpen.apply(this, arguments);
              };
              XMLHttpRequest.prototype.send = function() {
                this.addEventListener('load', function() {
                  try {
                    if (this.__tbUrl && this.__tbUrl.indexOf('tunnelbear.com') !== -1 && this.responseText && this.responseText.charAt(0) === '{') {
                      var obj = JSON.parse(this.responseText);
                      if (obj && (obj.userDetails || obj.bearType || obj.fullVersion !== undefined || obj.paymentStatus || obj.maxBandwidth !== undefined || obj.dataLeft !== undefined || obj.usedBandwidth !== undefined || obj.remainingBandwidth !== undefined)) {
                        window.__tbCap.apiJson = this.responseText;
                      }
                    }
                  } catch (e3) {}
                });
                return origSend.apply(this, arguments);
              };
            }

            var path = location.pathname || '';
            var isLogin = path.indexOf('/login') !== -1;
            var isOverview = path.indexOf('/account/overview') !== -1 ||
                (path.indexOf('/account') !== -1 && !isLogin && path.indexOf('/signup') === -1 && path.indexOf('/forgot') === -1);

            var fillEmail = $safeEmailJson;
            var fillPass = $safePassJson;
            if (isLogin && fillEmail && fillPass && !window.__tbAutoFilled) {
              var emailEl = null;
              var passEl = null;
              var allInputs = document.querySelectorAll('input');
              for (var k = 0; k < allInputs.length; k++) {
                var inp = allInputs[k];
                var tp = (inp.type || '').toLowerCase();
                var nm = ((inp.name || '') + ' ' + (inp.id || '') + ' ' + (inp.placeholder || '')).toLowerCase();
                if (!emailEl && (tp === 'email' || nm.indexOf('email') !== -1 || nm.indexOf('user') !== -1)) {
                  emailEl = inp;
                }
                if (!passEl && tp === 'password') {
                  passEl = inp;
                }
              }
              if (emailEl && passEl) {
                var setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set;
                setter.call(emailEl, fillEmail);
                emailEl.dispatchEvent(new Event('input', { bubbles: true }));
                emailEl.dispatchEvent(new Event('change', { bubbles: true }));
                setter.call(passEl, fillPass);
                passEl.dispatchEvent(new Event('input', { bubbles: true }));
                passEl.dispatchEvent(new Event('change', { bubbles: true }));
                window.__tbAutoFilled = true;
                var hasChallenge = !!document.querySelector('iframe[src*="turnstile"], iframe[src*="recaptcha"], iframe[src*="hcaptcha"], div.cf-turnstile');
                if (${if (allowAutoSubmit) "true" else "false"} && !hasChallenge) {
                  setTimeout(function() {
                    var btn = document.querySelector('button[type="submit"], input[type="submit"], form button');
                    if (btn && !btn.disabled) btn.click();
                  }, 350);
                }
              }
            }

            var cap = window.__tbCap || { email: "", password: "", apiJson: null };
            var inputsNow = document.querySelectorAll('input');
            for (var j = 0; j < inputsNow.length; j++) {
              var inp2 = inputsNow[j];
              var tp2 = (inp2.type || '').toLowerCase();
              var nm2 = ((inp2.name || '') + ' ' + (inp2.id || '')).toLowerCase();
              if ((tp2 === 'email' || nm2.indexOf('email') !== -1) && inp2.value && inp2.value.indexOf('@') !== -1) {
                cap.email = inp2.value.trim();
              }
              if (tp2 === 'password' && inp2.value) {
                cap.password = inp2.value;
              }
            }
            var nextDataEl = document.getElementById('__NEXT_DATA__');
            var nextJson = nextDataEl ? (nextDataEl.textContent || '') : '';
            var bodyTxt = document.body ? (document.body.innerText || '') : '';
            return JSON.stringify({
              url: location.href,
              isLogin: isLogin,
              isOverview: isOverview,
              email: cap.email || '',
              password: cap.password || '',
              apiJson: cap.apiJson || '',
              nextJson: nextJson.slice(0, 12000),
              bodyText: isOverview ? bodyTxt.slice(0, 12000) : ''
            });
          } catch (err) {
            return JSON.stringify({ isOverview: false, isLogin: false });
          }
        })();
    """.trimIndent()
}

private fun parseJsInspectResult(
    raw: String?,
    currentSnap: TunnelBearSnapshot?
): Triple<Boolean, Boolean, Pair<TunnelBearSnapshot, Pair<String, String>>>? {
    if (raw.isNullOrBlank() || raw == "null") return null
    return runCatching {
        val decoded = raw.trim().let {
            if (it.startsWith("\"") && it.endsWith("\"")) {
                JSONTokener(it).nextValue() as? String ?: it
            } else it
        }
        val obj = JSONObject(decoded)
        val em = obj.optString("email", "").trim()
        val pw = obj.optString("password", "")
        val apiJson = obj.optString("apiJson", "")
        val nextJson = obj.optString("nextJson", "")
        val bodyText = obj.optString("bodyText", "")
        val isOverview = obj.optBoolean("isOverview", false)
        val isLogin = obj.optBoolean("isLogin", false)

        val now = System.currentTimeMillis()
        var snap = currentSnap ?: TunnelBearSnapshot()
        if (nextJson.isNotBlank()) {
            runCatching { JSONObject(nextJson) }.getOrNull()?.let { nj ->
                TunnelBearAccountSync.parseApiJson(nj, now)?.let { parsed ->
                    snap = TunnelBearAccountSync.mergeSnapshots(snap, parsed)
                }
            }
        }
        if (apiJson.isNotBlank()) {
            runCatching { JSONObject(apiJson) }.getOrNull()?.let { apiObj ->
                TunnelBearAccountSync.parseApiJson(apiObj, now)?.let { parsed ->
                    snap = TunnelBearAccountSync.mergeSnapshots(snap, parsed)
                }
            }
        }
        if (bodyText.isNotBlank()) {
            val domSnap = TunnelBearAccountSync.parseOverviewText(bodyText, now)
            snap = TunnelBearAccountSync.mergeSnapshots(snap, domSnap)
        }
        Triple(isOverview, isLogin, snap to (em to pw))
    }.getOrNull()
}

/**
 * Full-screen in-Activity WebView for signing up or logging into `www.tunnelbear.com`.
 * Uses an in-Activity Surface (never a floating Dialog) so hardware WebView never turns black on HyperOS/MIUI.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun TunnelBearBrowserSignInOverlay(
    isFa: Boolean,
    initialMode: String = "login",
    onDismiss: () -> Unit,
    onAccountCaptured: (TunnelBearWebCapture) -> Unit
) {
    val startUrl = if (initialMode == "signup") {
        "https://www.tunnelbear.com/account/signup"
    } else {
        "https://www.tunnelbear.com/account/login"
    }

    var cookiesCleared by remember { mutableStateOf(false) }
    var pageLoading by remember { mutableStateOf(true) }
    var loadProgress by remember { mutableStateOf(0) }
    var currentUrl by remember { mutableStateOf(startUrl) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    var capturedEmail by remember { mutableStateOf("") }
    var capturedPassword by remember { mutableStateOf("") }
    var detectedSnapshot by remember { mutableStateOf<TunnelBearSnapshot?>(null) }
    var loggedInOverview by remember { mutableStateOf(false) }
    var showConfirmSheet by remember { mutableStateOf(false) }
    var manualEmail by remember { mutableStateOf("") }
    var manualPassword by remember { mutableStateOf("") }
    var showManualPass by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        seedTunnelBearCookies(null)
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
        if (showConfirmSheet) {
            showConfirmSheet = false
            return@BackHandler
        }
        val wv = webViewRef
        if (wv != null && wv.canGoBack()) {
            wv.goBack()
        } else {
            onDismiss()
        }
    }

    fun installHooksAndInspect(wv: WebView) {
        wv.evaluateJavascript(buildTunnelBearInspectJs()) { raw ->
            val parsed = parseJsInspectResult(raw, detectedSnapshot) ?: return@evaluateJavascript
            val (overview, _, snapAndCreds) = parsed
            val (snap, creds) = snapAndCreds
            val (em, pw) = creds
            if (em.isNotBlank()) capturedEmail = em
            if (pw.isNotEmpty()) capturedPassword = pw
            snap.email?.takeIf { it.isNotBlank() }?.let { if (capturedEmail.isBlank()) capturedEmail = it }
            detectedSnapshot = snap
            if (overview) loggedInOverview = true
        }
    }

    LaunchedEffect(currentUrl, pageLoading) {
        if (!pageLoading) {
            repeat(6) { idx ->
                delay(if (idx == 0) 450L else 1100L)
                webViewRef?.let { installHooksAndInspect(it) }
            }
        }
    }

    fun finishCapture() {
        val base = detectedSnapshot ?: TunnelBearSnapshot()
        val snap = base.copy(
            email = base.email ?: capturedEmail.ifBlank { null },
            cookies = readTunnelBearCookies()
        )
        val finalEmail = capturedEmail.ifBlank { snap.email.orEmpty() }.trim()
        val finalPass = capturedPassword
        if (finalEmail.isBlank() || finalPass.isEmpty()) {
            manualEmail = finalEmail
            manualPassword = finalPass
            showConfirmSheet = true
        } else {
            onAccountCaptured(TunnelBearWebCapture(finalEmail, finalPass, snap, snap.cookies))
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
                            .padding(horizontal = 10.dp, vertical = 8.dp),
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
                                text = if (isFa) "حساب در سایت TunnelBear" else "TunnelBear Website Account",
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (pageLoading && loadProgress in 1..99) "tunnelbear.com • $loadProgress%" else currentUrl.removePrefix("https://"),
                                color = Amber,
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

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 10.dp, end = 10.dp, bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val tabs = listOf(
                            Triple(
                                if (isFa) "ورود" else "Log In",
                                "https://www.tunnelbear.com/account/login",
                                currentUrl.contains("/login", ignoreCase = true)
                            ),
                            Triple(
                                if (isFa) "ساخت حساب" else "Sign Up",
                                "https://www.tunnelbear.com/account/signup",
                                currentUrl.contains("/signup", ignoreCase = true)
                            ),
                            Triple(
                                if (isFa) "وضعیت حساب" else "Overview",
                                "https://www.tunnelbear.com/account/overview",
                                currentUrl.contains("/overview", ignoreCase = true)
                            )
                        )
                        tabs.forEach { (label, url, selected) ->
                            Surface(
                                onClick = { webViewRef?.loadUrl(url) },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) Amber.copy(alpha = 0.22f) else SubCardBg,
                                border = BorderStroke(1.dp, if (selected) Amber else CardBorder)
                            ) {
                                Box(
                                    modifier = Modifier.padding(vertical = 6.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = label,
                                        color = if (selected) Amber else TextPrimary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }

                    if (pageLoading) {
                        LinearProgressIndicator(
                            progress = (loadProgress.coerceIn(5, 100) / 100f),
                            modifier = Modifier.fillMaxWidth().height(2.5.dp),
                            color = Amber,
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
                                        if (view != null) installHooksAndInspect(view)
                                    }

                                    override fun onReceivedError(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                        error: WebResourceError?
                                    ) {
                                        if (request?.isForMainFrame == true) {
                                            errorMessage = if (isFa) {
                                                "خطا در بارگذاری سایت TunnelBear (${error?.description ?: "Network Error"})"
                                            } else {
                                                "Failed loading TunnelBear (${error?.description ?: "Network Error"})"
                                            }
                                        }
                                    }
                                }
                                webViewRef = this
                                loadUrl(startUrl)
                            }
                        }
                    )
                } else {
                    CircularProgressIndicator(
                        modifier = Modifier.align(Alignment.Center),
                        color = Amber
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
                        val snap = detectedSnapshot
                        val planHint = snap?.planLabel?.let { " • $it" }.orEmpty()
                        val statusTitle = when {
                            capturedEmail.isNotBlank() && loggedInOverview ->
                                if (isFa) "✅ حساب آماده ثبت: $capturedEmail$planHint" else "✅ Ready: $capturedEmail$planHint"
                            capturedEmail.isNotBlank() ->
                                if (isFa) "ایمیل شناسایی شد: $capturedEmail$planHint" else "Detected: $capturedEmail$planHint"
                            loggedInOverview ->
                                if (isFa) "✅ وارد حساب شدید؛ برای ثبت روی دکمه بزنید" else "✅ Signed in — tap Save to add account"
                            else ->
                                if (isFa) "در سایت ثبت‌نام یا وارد شوید و پس از ورود، روی «ثبت حساب» بزنید"
                                else "Sign up or log in above, then tap Save Account"
                        }
                        Text(
                            text = statusTitle,
                            color = if (loggedInOverview || capturedEmail.isNotBlank()) Good else TextSecondary,
                            fontSize = 11.sp,
                            fontWeight = if (loggedInOverview) FontWeight.Bold else FontWeight.Normal,
                            maxLines = 2
                        )
                    }
                    Button(
                        onClick = {
                            webViewRef?.let { installHooksAndInspect(it) }
                            finishCapture()
                        },
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = if (loggedInOverview) Good else Amber)
                    ) {
                        Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(16.dp), tint = Color.Black)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (isFa) "ثبت حساب" else "Save Account",
                            color = Color.Black,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
            }
        }

        if (showConfirmSheet) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.65f))
                    .zIndex(60f),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(20.dp),
                    shape = RoundedCornerShape(20.dp),
                    color = CardBg,
                    border = BorderStroke(1.dp, Cyan.copy(alpha = 0.45f))
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = if (isFa) "تکمیل اطلاعات اتصال OpenVPN" else "Confirm TunnelBear Credentials",
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp
                        )
                        Text(
                            text = if (isFa) "برای برقراری تونل OpenVPN با سرورهای TunnelBear و همگام‌سازی خودکار حجم، ایمیل و رمز عبور حساب را تایید کنید:"
                            else "Confirm your TunnelBear email and password for OpenVPN tunnel auth & auto quota sync:",
                            color = Muted,
                            fontSize = 12.sp
                        )
                        OutlinedTextField(
                            value = manualEmail,
                            onValueChange = { manualEmail = it },
                            label = { Text(if (isFa) "ایمیل TunnelBear" else "TunnelBear Email") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = manualPassword,
                            onValueChange = { manualPassword = it },
                            label = { Text(if (isFa) "رمز عبور" else "Password") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            visualTransformation = if (showManualPass) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                TextButton(onClick = { showManualPass = !showManualPass }) {
                                    Text(if (showManualPass) "🙈" else "👁", fontSize = 16.sp)
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(onClick = { showConfirmSheet = false }) {
                                Text(if (isFa) "بازگشت" else "Back", color = Muted)
                            }
                            Spacer(Modifier.width(8.dp))
                            Button(
                                enabled = manualEmail.isNotBlank() && manualPassword.isNotEmpty(),
                                onClick = {
                                    val snap = (detectedSnapshot ?: TunnelBearSnapshot()).copy(
                                        email = manualEmail.trim(),
                                        cookies = readTunnelBearCookies()
                                    )
                                    showConfirmSheet = false
                                    onAccountCaptured(
                                        TunnelBearWebCapture(
                                            email = manualEmail.trim(),
                                            password = manualPassword,
                                            snapshot = snap,
                                            cookies = snap.cookies
                                        )
                                    )
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = Cyan, contentColor = Color.Black)
                            ) {
                                Text(if (isFa) "ذخیره و همگام‌سازی" else "Save & Sync", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Sequential in-Activity WebView synchronizer that opens `www.tunnelbear.com/account/overview`
 * per TunnelBear account (auto-filling login if session expired), reads the live rendered quota
 * and reset cycle directly from the page/API, and saves it back cleanly.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun TunnelBearWebSyncOverlay(
    targets: List<TunnelBearWebSyncTarget>,
    isFa: Boolean,
    onAccountSynced: (accountId: String, snapshot: TunnelBearSnapshot) -> Unit,
    onFinished: (syncedCount: Int, skippedCount: Int) -> Unit,
    onDismiss: () -> Unit
) {
    val overviewUrl = "https://www.tunnelbear.com/account/overview"
    var currentIndex by remember { mutableIntStateOf(0) }
    var syncedCount by remember { mutableIntStateOf(0) }
    var skippedCount by remember { mutableIntStateOf(0) }

    var sessionReady by remember { mutableStateOf(false) }
    var pageLoading by remember { mutableStateOf(true) }
    var loadProgress by remember { mutableIntStateOf(0) }
    var currentUrl by remember { mutableStateOf(overviewUrl) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var detectedSnapshot by remember { mutableStateOf<TunnelBearSnapshot?>(null) }
    var onOverviewPage by remember { mutableStateOf(false) }
    var onLoginPage by remember { mutableStateOf(false) }
    var finalizingAccount by remember { mutableStateOf(false) }

    val target = targets.getOrNull(currentIndex)

    fun advanceOrFinish(didSync: Boolean) {
        if (didSync) syncedCount++ else skippedCount++
        val next = currentIndex + 1
        if (next >= targets.size) {
            onFinished(syncedCount, skippedCount)
        } else {
            currentIndex = next
        }
    }

    LaunchedEffect(currentIndex) {
        if (currentIndex >= targets.size) {
            onFinished(syncedCount, skippedCount)
            return@LaunchedEffect
        }
        sessionReady = false
        pageLoading = true
        loadProgress = 0
        currentUrl = overviewUrl
        errorMessage = null
        detectedSnapshot = null
        onOverviewPage = false
        onLoginPage = false
        finalizingAccount = false
        val t = targets[currentIndex]
        seedTunnelBearCookies(t.cookies)
        delay(120L)
        sessionReady = true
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

    BackHandler { onDismiss() }

    fun inspectSyncPage(wv: WebView, t: TunnelBearWebSyncTarget, allowAutoSubmit: Boolean) {
        wv.evaluateJavascript(buildTunnelBearInspectJs(t.email, t.password, allowAutoSubmit)) { raw ->
            val parsed = parseJsInspectResult(raw, detectedSnapshot) ?: return@evaluateJavascript
            val (overview, login, snapAndCreds) = parsed
            val snap = snapAndCreds.first
            detectedSnapshot = snap
            onOverviewPage = overview
            onLoginPage = login
        }
    }

    LaunchedEffect(currentIndex, sessionReady, pageLoading) {
        if (!sessionReady || target == null) return@LaunchedEffect
        repeat(18) { tick ->
            delay(if (tick == 0) 500L else 1000L)
            val wv = webViewRef ?: return@repeat
            inspectSyncPage(wv, target, allowAutoSubmit = tick == 0)
            val snap = detectedSnapshot
            if (onOverviewPage && snap != null && snap.hasUsefulQuota && !finalizingAccount) {
                finalizingAccount = true
                // Allow one extra beat for reset date / remaining text to finish rendering
                delay(750L)
                inspectSyncPage(wv, target, allowAutoSubmit = false)
                delay(250L)
                val finalBase = detectedSnapshot ?: snap
                val finalSnap = finalBase.copy(
                    email = target.email,
                    cookies = readTunnelBearCookies()
                )
                onAccountSynced(target.accountId, finalSnap)
                advanceOrFinish(didSync = true)
                return@LaunchedEffect
            }
        }
    }

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(55f)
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
                            .padding(horizontal = 10.dp, vertical = 8.dp),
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
                                text = if (isFa) {
                                    "همگام‌سازی از سایت (${(currentIndex + 1).coerceAtMost(targets.size)} از ${targets.size})"
                                } else {
                                    "Website Sync (${(currentIndex + 1).coerceAtMost(targets.size)} of ${targets.size})"
                                },
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = target?.email.orEmpty(),
                                color = Cyan,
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

                    if (pageLoading || finalizingAccount) {
                        LinearProgressIndicator(
                            progress = (loadProgress.coerceIn(8, 100) / 100f),
                            modifier = Modifier.fillMaxWidth().height(2.5.dp),
                            color = Cyan,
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
                if (sessionReady && target != null) {
                    key(currentIndex) {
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
                                            if (view != null) inspectSyncPage(view, target, allowAutoSubmit = true)
                                        }

                                        override fun onReceivedError(
                                            view: WebView?,
                                            request: WebResourceRequest?,
                                            error: WebResourceError?
                                        ) {
                                            if (request?.isForMainFrame == true) {
                                                errorMessage = if (isFa) {
                                                    "خطا در ارتباط با سایت (${error?.description ?: "Network Error"})"
                                                } else {
                                                    "Site error (${error?.description ?: "Network Error"})"
                                                }
                                            }
                                        }
                                    }
                                    webViewRef = this
                                    loadUrl(overviewUrl)
                                }
                            },
                            onRelease = { wv ->
                                runCatching {
                                    wv.stopLoading()
                                    wv.destroy()
                                }
                            }
                        )
                    }
                } else {
                    CircularProgressIndicator(
                        modifier = Modifier.align(Alignment.Center),
                        color = Cyan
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
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        val snap = detectedSnapshot
                        val summary = when {
                            finalizingAccount ->
                                if (isFa) "✅ اطلاعات دریافت شد؛ در حال ذخیره…" else "✅ Captured; saving…"
                            snap != null && snap.hasUsefulQuota ->
                                if (isFa) "✅ حجم شناسایی شد: ${snap.planLabel ?: "آماده"} — در حال ثبت"
                                else "✅ Quota detected: ${snap.planLabel ?: "Ready"}"
                            onLoginPage ->
                                if (isFa) "در حال ورود خودکار؛ در صورت نمایش کپچا یا فرم، تایید را بزنید"
                                else "Logging in automatically — solve challenge if prompted"
                            onOverviewPage ->
                                if (isFa) "در حال خواندن حجم و روزهای حساب از صفحه…"
                                else "Reading account quota & reset days…"
                            else ->
                                if (isFa) "در حال باز کردن صفحه حساب در سایت TunnelBear…"
                                else "Loading TunnelBear account overview…"
                        }
                        Text(
                            text = summary,
                            color = if (snap?.hasUsefulQuota == true) Good else TextSecondary,
                            fontSize = 11.sp,
                            maxLines = 2
                        )
                    }
                    if (targets.size > 1) {
                        TextButton(onClick = { advanceOrFinish(didSync = false) }) {
                            Text(if (isFa) "رد کردن" else "Skip", color = Muted, fontSize = 11.sp)
                        }
                    }
                    Button(
                        enabled = target != null && (onOverviewPage || detectedSnapshot?.hasUsefulQuota == true),
                        onClick = {
                            val t = target ?: return@Button
                            webViewRef?.let { inspectSyncPage(it, t, allowAutoSubmit = false) }
                            val snap = (detectedSnapshot ?: TunnelBearSnapshot()).copy(
                                email = t.email,
                                cookies = readTunnelBearCookies()
                            )
                            onAccountSynced(t.accountId, snap)
                            advanceOrFinish(didSync = true)
                        },
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Cyan, contentColor = Color.Black),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = if (isFa) "ثبت صفحه" else "Apply",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}
