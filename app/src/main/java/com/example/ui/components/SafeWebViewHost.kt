package com.example.ui.components

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.security.SavedLoginVault
import com.example.domain.BrowserAgentParser
import com.example.domain.OriginValidator
import com.example.domain.PageSnapshot
import com.example.domain.PendingDownloadRequest
import com.example.domain.SessionManager
import com.example.ui.theme.MonoBodyStyle
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Collections
import java.util.Locale
import java.util.WeakHashMap
import kotlin.coroutines.resume

/**
 * Controller wrapper around the isolated WebView instance supporting:
 * - Strict HTTPS allowlist OR open-web public HTTPS experiment mode
 * - Safe DOM snapshots & structured AI Agent actions (click, type, scroll, extract)
 * - Desktop-mode UA toggle and DownloadManager listener
 */
class SafeBrowserController : BrowserEngineController {
    var webView: WebView? = null
        internal set(value) {
            field = value
            if (value != null) hasEverAttached = true
        }

    @Volatile
    var hasEverAttached: Boolean = false
        private set

    override val engineType: BrowserEngineType = BrowserEngineType.SYSTEM_WEBVIEW
    override val isAttached: Boolean
        get() = webView != null

    override var allowedHosts: Set<String> = setOf("tiktok.com", "www.tiktok.com")
    override var allowAnyPublicHttps: Boolean = true
    override var desktopMode: Boolean = false
    override var adShieldEnabled: Boolean = true
    private var defaultMobileUa: String = ""

    override fun isAllowed(url: String?): Boolean =
        if (allowAnyPublicHttps) OriginValidator.isPublicHttpsUrl(url)
        else OriginValidator.isUrlAllowed(url, allowedHosts)

    override fun loadAllowedUrl(url: String) {
        if (isAllowed(url)) {
            runCatching { webView?.loadUrl(url) }
        }
    }

    override fun applyDesktopMode(enabled: Boolean) {
        desktopMode = enabled
        val wv = webView ?: return
        runCatching {
            if (defaultMobileUa.isEmpty()) {
                defaultMobileUa = wv.settings.userAgentString
                    .orEmpty()
                    .replace("; wv", "")
                    .replace("Version/4.0 ", "")
            }
            wv.settings.apply {
                userAgentString = if (enabled) DESKTOP_USER_AGENT else defaultMobileUa
                useWideViewPort = enabled
                loadWithOverviewMode = enabled
            }
            wv.reload()
        }
    }

    override fun reload() {
        runCatching { webView?.reload() }
    }

    override fun goBack(): Boolean {
        val wv = webView ?: return false
        return if (runCatching { wv.canGoBack() }.getOrDefault(false)) {
            runCatching { wv.goBack() }
            true
        } else {
            false
        }
    }

    override fun clearSessionAndCache() {
        runCatching {
            CookieManager.getInstance().apply {
                removeAllCookies(null)
                flush()
            }
        }
        runCatching { WebStorage.getInstance().deleteAllData() }
        runCatching {
            webView?.apply {
                clearCache(true)
                clearHistory()
                clearFormData()
            }
        }
    }

    override suspend fun capturePageSnapshot(): PageSnapshot {
        val script = """
            (function() {
              try {
                document.querySelectorAll('[data-sf-idx]').forEach(function(n) { n.removeAttribute('data-sf-idx'); });
                var vw = Math.max(window.innerWidth || 1, 1);
                var vh = Math.max(window.innerHeight || 1, 1);
                var nodes = document.querySelectorAll('a[href], button, input, textarea, select, [role="button"], [contenteditable="true"]');
                var elements = [];
                var idx = 1;
                for (var i = 0; i < nodes.length && idx <= 40; i++) {
                  var el = nodes[i];
                  var rect = el.getBoundingClientRect();
                  if (rect.width < 12 || rect.height < 12) continue;
                  var tag = (el.tagName || '').toLowerCase();
                  var type = (el.getAttribute('type') || '').toLowerCase();
                  var label = (el.innerText || el.getAttribute('aria-label') || el.getAttribute('placeholder') || el.getAttribute('title') || el.getAttribute('value') || '').replace(/\s+/g, ' ').trim();
                  var href = el.getAttribute('href') || '';
                  if (!label && !href && tag !== 'input' && tag !== 'textarea') continue;
                  el.setAttribute('data-sf-idx', String(idx));
                  var cx = Math.max(0, Math.min(1000, Math.round(((rect.left + rect.width / 2) / vw) * 1000)));
                  var cy = Math.max(0, Math.min(1000, Math.round(((rect.top + rect.height / 2) / vh) * 1000)));
                  elements.push({
                    index: idx,
                    tag: tag,
                    type: type,
                    label: label.slice(0, 75),
                    href: (href && href.indexOf('http') === 0) ? href.slice(0, 120) : '',
                    isPassword: (type === 'password'),
                    xPct: cx,
                    yPct: cy
                  });
                  idx++;
                }
                var bodyText = (document.body ? document.body.innerText : '').replace(/\s+/g, ' ').trim().slice(0, 3200);
                return JSON.stringify({
                  url: location.href,
                  title: document.title || '',
                  visibleText: bodyText,
                  elements: elements
                });
              } catch (e) {
                return JSON.stringify({ url: location.href || '', title: '', visibleText: '', elements: [] });
              }
            })();
        """.trimIndent()
        val raw = evaluateJs(script)
        val unquoted = unquoteJsJson(raw)
        return BrowserAgentParser.parseSnapshot(unquoted)
    }

    override suspend fun captureScreenshotBase64(): String? = suspendCancellableCoroutine { cont ->
        val wv = webView
        if (wv == null) {
            cont.resume(null)
            return@suspendCancellableCoroutine
        }
        wv.post {
            val encoded = runCatching {
                val w = wv.width.coerceAtLeast(1)
                val h = wv.height.coerceAtLeast(1)
                if (w < 8 || h < 8) return@runCatching null
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565)
                val canvas = android.graphics.Canvas(bmp)
                wv.draw(canvas)
                val b64 = bitmapToScaledJpegBase64(bmp)
                bmp.recycle()
                b64
            }.getOrNull()
            if (cont.isActive) cont.resume(encoded)
        }
    }

    override suspend fun clickElement(index: Int): String {
        val script = """
            (function() {
              var el = document.querySelector('[data-sf-idx="$index"]');
              if (!el) return 'Element [$index] not found on current page.';
              el.scrollIntoView({ behavior: 'smooth', block: 'center' });
              var prevOutline = el.style.outline;
              el.style.outline = '3px solid #22D3EE';
              setTimeout(function() { el.style.outline = prevOutline; }, 900);
              el.click();
              return 'Clicked [' + $index + '] ' + (el.innerText || el.getAttribute('aria-label') || el.tagName).slice(0, 60);
            })();
        """.trimIndent()
        return unquoteJsString(evaluateJs(script))
    }

    override suspend fun clickAt(xPct: Int, yPct: Int): String {
        val cx = xPct.coerceIn(0, 1000)
        val cy = yPct.coerceIn(0, 1000)
        val script = """
            (function() {
              var vw = Math.max(window.innerWidth || 1, 1);
              var vh = Math.max(window.innerHeight || 1, 1);
              var px = Math.max(1, Math.min(vw - 1, Math.round(($cx / 1000) * vw)));
              var py = Math.max(1, Math.min(vh - 1, Math.round(($cy / 1000) * vh)));
              var el = document.elementFromPoint(px, py);
              if (!el) return 'No interactive target at ($cx, $cy).';
              if ((el.getAttribute && (el.getAttribute('type') || '').toLowerCase() === 'password')) {
                return 'Password field detected at ($cx, $cy). Pausing for manual entry.';
              }
              try {
                el.dispatchEvent(new MouseEvent('mousedown', { bubbles: true, cancelable: true, clientX: px, clientY: py }));
                el.dispatchEvent(new MouseEvent('mouseup', { bubbles: true, cancelable: true, clientX: px, clientY: py }));
                if (el.click) el.click();
                if (el.focus) el.focus();
              } catch (e) {}
              return 'Tapped ($cx, $cy) on ' + (el.innerText || el.getAttribute('aria-label') || el.tagName || 'element').replace(/\s+/g, ' ').trim().slice(0, 50);
            })();
        """.trimIndent()
        return unquoteJsString(evaluateJs(script))
    }

    override suspend fun typeIntoElement(index: Int, text: String, submit: Boolean): String {
        val escapedText = JSONObject.quote(text)
        val script = """
            (function() {
              var el = document.querySelector('[data-sf-idx="$index"]');
              if (!el) return 'Input [$index] not found.';
              if ((el.getAttribute('type') || '').toLowerCase() === 'password') {
                return 'Blocked: refused to auto-type into password field.';
              }
              el.scrollIntoView({ behavior: 'smooth', block: 'center' });
              el.focus();
              var proto = el.tagName === 'TEXTAREA' ? window.HTMLTextAreaElement.prototype : window.HTMLInputElement.prototype;
              var setter = Object.getOwnPropertyDescriptor(proto, 'value');
              if (setter && setter.set) {
                setter.set.call(el, $escapedText);
              } else {
                el.value = $escapedText;
              }
              el.dispatchEvent(new Event('input', { bubbles: true }));
              el.dispatchEvent(new Event('change', { bubbles: true }));
              if (${if (submit) "true" else "false"}) {
                var form = el.closest('form');
                if (form) {
                  if (form.requestSubmit) form.requestSubmit(); else form.submit();
                } else {
                  el.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true }));
                  el.dispatchEvent(new KeyboardEvent('keyup', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true }));
                }
              }
              return 'Typed text into [$index]' + (${if (submit) "true" else "false"} ? ' and submitted.' : '.');
            })();
        """.trimIndent()
        return unquoteJsString(evaluateJs(script))
    }

    override suspend fun pressKey(keyName: String): String {
        val escapedKey = JSONObject.quote(keyName)
        val script = """
            (function() {
              var k = $escapedKey;
              var target = document.activeElement || document.body || document.documentElement;
              if (!target) return 'No active element for key ' + k;
              if (k === 'Enter') {
                var form = target.closest ? target.closest('form') : null;
                if (form) {
                  if (form.requestSubmit) form.requestSubmit(); else form.submit();
                  return 'Pressed Enter (submitted form).';
                }
              }
              var codes = { Enter: 13, Tab: 9, Escape: 27, Backspace: 8, ArrowDown: 40, ArrowUp: 38 };
              var kc = codes[k] || 0;
              var opts = { key: k, code: k, keyCode: kc, which: kc, bubbles: true, cancelable: true };
              target.dispatchEvent(new KeyboardEvent('keydown', opts));
              target.dispatchEvent(new KeyboardEvent('keypress', opts));
              target.dispatchEvent(new KeyboardEvent('keyup', opts));
              return 'Pressed key ' + k;
            })();
        """.trimIndent()
        return unquoteJsString(evaluateJs(script))
    }

    override suspend fun scrollPage(direction: String): String {
        val js = when (direction.lowercase()) {
            "up" -> "window.scrollBy({ top: -Math.round(window.innerHeight * 0.8), behavior: 'smooth' }); 'Scrolled up.'"
            "top" -> "window.scrollTo({ top: 0, behavior: 'smooth' }); 'Scrolled to top.'"
            "bottom" -> "window.scrollTo({ top: document.body.scrollHeight, behavior: 'smooth' }); 'Scrolled to bottom.'"
            else -> "window.scrollBy({ top: Math.round(window.innerHeight * 0.8), behavior: 'smooth' }); 'Scrolled down.'"
        }
        return unquoteJsString(evaluateJs("(function(){ $js })()"))
    }

    override suspend fun findInPage(query: String): String {
        val q = JSONObject.quote(query.trim())
        val script = """
            (function() {
              var q = $q;
              if (!q) return 'Empty search query.';
              var found = false;
              try { found = window.find(q, false, false, true, false, true, false); } catch (e) {}
              return found ? ('Found "' + q + '" on page.') : ('No match for "' + q + '".');
            })();
        """.trimIndent()
        return unquoteJsString(evaluateJs(script))
    }

    override suspend fun setPageVisualMode(readerMode: Boolean, forceDark: Boolean) {
        val script = """
            (function() {
              var rId = '__sf_reader_css';
              var oldR = document.getElementById(rId);
              if (${if (readerMode) "true" else "false"}) {
                if (!oldR) {
                  var st = document.createElement('style');
                  st.id = rId;
                  st.textContent = "aside,[class*='sidebar'],[class*='banner'],[class*='cookie'],[id*='cookie'],[class*='ad-'],[id*='ad-'],iframe[src*='ads']{display:none!important;} body{max-width:740px!important;margin:0 auto!important;padding:16px!important;line-height:1.68!important;font-size:17px!important;}";
                  document.head.appendChild(st);
                }
              } else if (oldR && oldR.parentNode) { oldR.parentNode.removeChild(oldR); }
              var dId = '__sf_force_dark_css';
              var oldD = document.getElementById(dId);
              if (${if (forceDark) "true" else "false"}) {
                if (!oldD) {
                  var dk = document.createElement('style');
                  dk.id = dId;
                  dk.textContent = "html{filter:invert(0.9) hue-rotate(180deg)!important;background:#111!important;} img,video,picture,canvas,svg{filter:invert(1) hue-rotate(180deg)!important;}";
                  document.head.appendChild(dk);
                }
              } else if (oldD && oldD.parentNode) { oldD.parentNode.removeChild(oldD); }
            })();
        """.trimIndent()
        evaluateJs(script)
    }

    override suspend fun extractLinksSummary(): String {
        val script = """
            (function() {
              var anchors = document.querySelectorAll('a[href]');
              var out = [];
              var seen = {};
              for (var i = 0; i < anchors.length && out.length < 25; i++) {
                var href = anchors[i].href || '';
                if (!href || href.indexOf('https://') !== 0 || seen[href]) continue;
                var label = (anchors[i].innerText || anchors[i].getAttribute('title') || '').replace(/\s+/g, ' ').trim();
                if (!label) continue;
                seen[href] = true;
                out.push(label.slice(0, 60) + ' — ' + href.slice(0, 120));
              }
              return JSON.stringify(out);
            })();
        """.trimIndent()
        val unquoted = unquoteJsJson(evaluateJs(script))
        val arr = runCatching { JSONArray(unquoted) }.getOrNull() ?: return "No HTTPS links found."
        val lines = buildList {
            for (i in 0 until arr.length()) add(arr.optString(i))
        }
        return if (lines.isEmpty()) "No HTTPS links found." else lines.joinToString("\n")
    }

    private suspend fun evaluateJs(script: String): String = suspendCancellableCoroutine { cont ->
        val wv = webView
        if (wv == null) {
            cont.resume("")
            return@suspendCancellableCoroutine
        }
        wv.post {
            runCatching {
                wv.evaluateJavascript(script) { value ->
                    if (cont.isActive) cont.resume(value.orEmpty())
                }
            }.onFailure {
                if (cont.isActive) cont.resume("")
            }
        }
    }

    private fun unquoteJsString(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.length >= 2 && trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
            return runCatching { JSONArray("[$trimmed]").getString(0) }.getOrDefault(trimmed.trim('"'))
        }
        return trimmed
    }

    private fun unquoteJsJson(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
            return runCatching { JSONArray("[$trimmed]").getString(0) }.getOrDefault("{}")
        }
        return trimmed
    }

    /**
     * Extracts only public @handle / profile path candidates from the currently loaded HTTPS page.
     */
    override fun extractVisibleHandles(onResult: (String) -> Unit) {
        val wv = webView ?: return onResult("")
        val currentUrl = runCatching { wv.url.orEmpty() }.getOrDefault("")
        if (!isAllowed(currentUrl)) {
            onResult("")
            return
        }
        val script = """
            (function() {
              try {
                var anchors = document.querySelectorAll('a[href]');
                var found = [];
                var seen = {};
                for (var i = 0; i < anchors.length && found.length < 150; i++) {
                  var href = anchors[i].getAttribute('href') || '';
                  var m = href.match(/\/@([a-zA-Z0-9._-]{2,40})/);
                  if (m && m[1] && !seen[m[1].toLowerCase()]) {
                    seen[m[1].toLowerCase()] = true;
                    found.push('@' + m[1]);
                  }
                }
                return JSON.stringify(found);
              } catch (e) {
                return '[]';
              }
            })();
        """.trimIndent()
        runCatching {
            wv.evaluateJavascript(script) { raw ->
                val arr = runCatching { JSONArray(unquoteJsJson(raw.orEmpty())) }.getOrNull()
                val parsed = buildList {
                    if (arr != null) {
                        for (i in 0 until arr.length()) add(arr.optString(i))
                    }
                }
                onResult(parsed.joinToString("\n"))
            }
        }.onFailure { onResult("") }
    }

    companion object {
        private const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        fun shouldUseSoftwareLayer(): Boolean {
            val isEmulator = Build.FINGERPRINT.startsWith("generic") ||
                Build.FINGERPRINT.lowercase(Locale.US).contains("emulator") ||
                Build.MODEL.contains("Emulator", ignoreCase = true) ||
                Build.MODEL.contains("Android SDK built for", ignoreCase = true) ||
                Build.HARDWARE.contains("ranchu", ignoreCase = true) ||
                Build.HARDWARE.contains("goldfish", ignoreCase = true) ||
                Build.PRODUCT.contains("sdk", ignoreCase = true)
            if (!isEmulator) return false
            val hasDrm = runCatching {
                val driDir = File("/dev/dri")
                driDir.exists() && driDir.listFiles()?.any { it.name.startsWith("renderD") } == true
            }.getOrDefault(false)
            return !hasDrm
        }

        private val destroyedWebViews = Collections.synchronizedSet(
            Collections.newSetFromMap(WeakHashMap<WebView, Boolean>())
        )

        /**
         * Idempotently tears down a [WebView] at most once outside active Chromium callbacks
         * to prevent `aw_browser_terminator` renderer crash (-1) races during disposal.
         */
        fun safeDestroyAsync(webView: WebView?, skipBlankLoad: Boolean = true) {
            val wv = webView ?: return
            if (!destroyedWebViews.add(wv)) return
            runCatching {
                wv.stopLoading()
                wv.onPause()
                wv.webChromeClient = null
                (wv.parent as? ViewGroup)?.removeView(wv)
                if (!skipBlankLoad) {
                    wv.loadUrl("about:blank")
                }
                wv.post {
                    runCatching {
                        wv.removeAllViews()
                        wv.destroy()
                    }
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SafeWebViewHost(
    controller: SafeBrowserController,
    initialUrl: String,
    allowedHosts: Set<String>,
    allowAnyPublicHttps: Boolean,
    desktopMode: Boolean,
    adShieldEnabled: Boolean = true,
    onPageChanged: (url: String, title: String?) -> Unit,
    onProgressChanged: (Int) -> Unit,
    onHttpError: (statusCode: Int, url: String) -> Unit,
    onBlockedNavigation: (url: String) -> Unit,
    onTrackerBlocked: (url: String) -> Unit = {},
    onDownloadRequested: (PendingDownloadRequest) -> Unit,
    onSwitchToGeckoView: (() -> Unit)? = null,
    onGoogleAccountDetected: (email: String, displayName: String) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier
) {
    controller.allowedHosts = allowedHosts
    controller.allowAnyPublicHttps = allowAnyPublicHttps
    controller.desktopMode = desktopMode
    controller.adShieldEnabled = adShieldEnabled
    var renderErrorMessage by remember(controller) { mutableStateOf<String?>(null) }
    var retryToken by remember(controller) { mutableIntStateOf(0) }
    var popupWebView by remember(controller, retryToken) { mutableStateOf<WebView?>(null) }
    var popupUrl by remember(controller, retryToken) { mutableStateOf("") }
    val useSoftwareLayer = remember { SafeBrowserController.shouldUseSoftwareLayer() }

    val closePopup: () -> Unit = {
        val closing = popupWebView
        popupWebView = null
        popupUrl = ""
        SafeBrowserController.safeDestroyAsync(closing, skipBlankLoad = true)
    }

    if (renderErrorMessage != null) {
        Column(
            modifier = modifier
                .fillMaxSize()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            EmptyStateView(
                icon = Icons.Outlined.CloudOff,
                title = "Embedded Browser Interrupted",
                message = renderErrorMessage.orEmpty(),
                action = {
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                renderErrorMessage = null
                                retryToken++
                            }
                        ) {
                            Text("Retry WebView")
                        }
                        if (onSwitchToGeckoView != null) {
                            androidx.compose.material3.OutlinedButton(onClick = onSwitchToGeckoView) {
                                Text("Use GeckoView")
                            }
                        }
                    }
                }
            )
        }
        return
    }

    val client = remember(controller, retryToken) {
        object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest
            ): WebResourceResponse? {
                val targetUrl = request.url?.toString().orEmpty()
                if (controller.adShieldEnabled &&
                    OriginValidator.isKnownTrackerOrAdHost(targetUrl, controller.allowedHosts)
                ) {
                    onTrackerBlocked(targetUrl)
                    return WebResourceResponse("text/plain", "utf-8", java.io.ByteArrayInputStream(ByteArray(0)))
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest
            ): Boolean {
                val targetUrl = request.url?.toString().orEmpty()
                if (controller.adShieldEnabled &&
                    OriginValidator.isKnownTrackerOrAdHost(targetUrl, controller.allowedHosts)
                ) {
                    onTrackerBlocked(targetUrl)
                    return true
                }
                if (OriginValidator.isInternalFrameUriAllowed(targetUrl) { controller.isAllowed(it) } ||
                    (!request.isForMainFrame && targetUrl.startsWith("data:", ignoreCase = true))
                ) {
                    return false
                }
                if (controller.isAllowed(targetUrl)) {
                    return false
                }
                val fallback = OriginValidator.extractIntentFallbackHttpsUrl(targetUrl)
                if (fallback != null && controller.isAllowed(fallback)) {
                    view.post { runCatching { view.loadUrl(fallback) } }
                    return true
                }
                if (request.isForMainFrame) {
                    onBlockedNavigation(targetUrl)
                }
                return true
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                if (!url.isNullOrBlank() && controller.isAllowed(url)) {
                    onPageChanged(url, view.title)
                }
            }

            override fun onPageFinished(view: WebView, url: String?) {
                onProgressChanged(100)
                runCatching { CookieManager.getInstance().flush() }
                if (!url.isNullOrBlank() && controller.isAllowed(url)) {
                    onPageChanged(url, view.title)
                    detectGoogleAccountInWebView(view, url, onGoogleAccountDetected)
                }
            }

            override fun onReceivedHttpError(
                view: WebView,
                request: WebResourceRequest,
                errorResponse: WebResourceResponse
            ) {
                val code = errorResponse.statusCode
                if (request.isForMainFrame && (code == 401 || code == 403 || code == 429)) {
                    onHttpError(code, request.url?.toString().orEmpty())
                }
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError
            ) {
                val url = request.url?.toString().orEmpty()
                if (!request.isForMainFrame || !url.startsWith("https://", ignoreCase = true)) return
                onProgressChanged(100)
                val desc = error.description?.toString().orEmpty().ifBlank { "Unable to load page." }
                renderErrorMessage = "$desc Check your connection or tap Retry."
            }

            override fun onRenderProcessGone(
                view: WebView,
                detail: RenderProcessGoneDetail
            ): Boolean {
                onProgressChanged(100)
                if (controller.webView === view) {
                    controller.webView = null
                }
                SafeBrowserController.safeDestroyAsync(view, skipBlankLoad = true)
                renderErrorMessage = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && detail.didCrash()) {
                    "System WebView renderer stopped unexpectedly. Tap Retry or switch to GeckoView (Firefox)."
                } else {
                    "System WebView renderer was reclaimed by the OS/emulator. Tap Retry or switch to GeckoView (Firefox)."
                }
                return true
            }
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            runCatching {
                WebView(ctx).apply {
                    if (useSoftwareLayer) {
                        setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES
                        runCatching {
                            setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, true)
                        }
                    }
                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        databaseEnabled = true
                        allowFileAccess = false
                        allowContentAccess = false
                        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        setSupportMultipleWindows(true)
                        javaScriptCanOpenWindowsAutomatically = true
                        setGeolocationEnabled(false)
                        val cleanUa = userAgentString
                            .orEmpty()
                            .replace("; wv", "")
                            .replace("Version/4.0 ", "")
                        userAgentString = if (desktopMode) {
                            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
                        } else cleanUa
                        useWideViewPort = desktopMode
                        loadWithOverviewMode = desktopMode
                    }
                    runCatching {
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    }
                    setDownloadListener { url, _, contentDisposition, mimeType, _ ->
                        if (OriginValidator.isPublicHttpsUrl(url)) {
                            val guessed = URLUtil.guessFileName(url, contentDisposition, mimeType)
                            onDownloadRequested(
                                PendingDownloadRequest(
                                    url = url,
                                    filename = guessed.ifBlank { "download" },
                                    mimeType = mimeType.orEmpty(),
                                    source = "browser"
                                )
                            )
                        }
                    }
                    webViewClient = client
                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                            onProgressChanged(newProgress)
                        }

                        override fun onCreateWindow(
                            view: WebView,
                            isDialog: Boolean,
                            isUserGesture: Boolean,
                            resultMsg: android.os.Message
                        ): Boolean {
                            val hitUrl = runCatching { view.hitTestResult?.extra }.getOrNull()
                            val hitLower = hitUrl?.lowercase(Locale.US).orEmpty()
                            // Fast path only for plain non-OAuth links when exact target URL is known
                            if (!hitUrl.isNullOrBlank() &&
                                hitUrl.startsWith("https://", ignoreCase = true) &&
                                !SessionManager.isTrustedAuthUrl(hitLower) &&
                                !hitLower.contains("oauth") &&
                                !hitLower.contains("signin")
                            ) {
                                if (controller.isAllowed(hitUrl)) {
                                    view.post { runCatching { view.loadUrl(hitUrl) } }
                                } else {
                                    onBlockedNavigation(hitUrl)
                                }
                                return false
                            }

                            val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
                            val popup = WebView(ctx).apply {
                                if (useSoftwareLayer) {
                                    setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                                }
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                    importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES
                                }
                                settings.apply {
                                    javaScriptEnabled = true
                                    domStorageEnabled = true
                                    databaseEnabled = true
                                    allowFileAccess = false
                                    allowContentAccess = false
                                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                    setSupportMultipleWindows(true)
                                    javaScriptCanOpenWindowsAutomatically = true
                                    val cleanUa = userAgentString
                                        .orEmpty()
                                        .replace("; wv", "")
                                        .replace("Version/4.0 ", "")
                                    userAgentString = cleanUa
                                }
                                runCatching {
                                    CookieManager.getInstance().setAcceptCookie(true)
                                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                                }
                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(
                                        popupView: WebView,
                                        request: WebResourceRequest
                                    ): Boolean {
                                        val nextUrl = request.url?.toString().orEmpty()
                                        if (OriginValidator.isInternalFrameUriAllowed(nextUrl) { controller.isAllowed(it) } ||
                                            (!request.isForMainFrame && nextUrl.startsWith("data:", ignoreCase = true)) ||
                                            controller.isAllowed(nextUrl)
                                        ) {
                                            return false
                                        }
                                        val fallback = OriginValidator.extractIntentFallbackHttpsUrl(nextUrl)
                                        if (fallback != null && controller.isAllowed(fallback)) {
                                            popupView.post { runCatching { popupView.loadUrl(fallback) } }
                                            return true
                                        }
                                        if (request.isForMainFrame) {
                                            onBlockedNavigation(nextUrl)
                                        }
                                        return true
                                    }

                                    override fun onPageStarted(
                                        popupView: WebView,
                                        url: String?,
                                        favicon: Bitmap?
                                    ) {
                                        if (!url.isNullOrBlank() && url != "about:blank") {
                                            popupUrl = url
                                        }
                                    }

                                    override fun onPageFinished(popupView: WebView, url: String?) {
                                        runCatching { CookieManager.getInstance().flush() }
                                        if (!url.isNullOrBlank() && controller.isAllowed(url)) {
                                            detectGoogleAccountInWebView(popupView, url, onGoogleAccountDetected)
                                        }
                                    }

                                    override fun onRenderProcessGone(
                                        popupView: WebView,
                                        detail: RenderProcessGoneDetail
                                    ): Boolean {
                                        if (popupWebView === popupView) {
                                            popupWebView = null
                                            popupUrl = ""
                                        }
                                        SafeBrowserController.safeDestroyAsync(popupView, skipBlankLoad = true)
                                        return true
                                    }
                                }
                                webChromeClient = object : WebChromeClient() {
                                    override fun onCloseWindow(window: WebView?) {
                                        if (popupWebView === window) {
                                            popupWebView = null
                                            popupUrl = ""
                                        }
                                        SafeBrowserController.safeDestroyAsync(window, skipBlankLoad = true)
                                    }
                                }
                            }
                            val previous = popupWebView
                            popupWebView = popup
                            if (previous != null && previous !== popup) {
                                SafeBrowserController.safeDestroyAsync(previous, skipBlankLoad = true)
                            }
                            transport.webView = popup
                            resultMsg.sendToTarget()
                            return true
                        }
                    }
                    controller.webView = this
                    if (controller.isAllowed(initialUrl)) {
                        loadUrl(initialUrl)
                    }
                }
            }.getOrElse { ex ->
                renderErrorMessage = ex.message ?: "WebView is unavailable on this device."
                View(ctx)
            }
        },
        update = { view ->
            if (view is WebView) {
                controller.allowedHosts = allowedHosts
                controller.allowAnyPublicHttps = allowAnyPublicHttps
                controller.adShieldEnabled = adShieldEnabled
                if (controller.desktopMode != desktopMode) {
                    controller.applyDesktopMode(desktopMode)
                }
                controller.webView = view
            }
        },
        onRelease = { view ->
            if (view is WebView) {
                if (controller.webView === view) {
                    controller.webView = null
                }
                SafeBrowserController.safeDestroyAsync(view, skipBlankLoad = true)
            }
        }
    )

    // Visible OAuth / Google Sign-In popup dialog preserving window.opener & cookies
    popupWebView?.let { activePopup ->
        Dialog(
            onDismissRequest = closePopup,
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(12.dp),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Lock,
                            contentDescription = "HTTPS sign-in window",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = SavedLoginVault.extractHost(popupUrl) ?: "Secure Sign-In",
                            style = MonoBodyStyle,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = closePopup) {
                            Icon(Icons.Outlined.Close, contentDescription = "Close sign-in window")
                        }
                    }
                    key(activePopup) {
                        AndroidView(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            factory = { activePopup }
                        )
                    }
                }
            }
        }
    }

    DisposableEffect(controller, retryToken) {
        onDispose {
            closePopup()
        }
    }
}

private fun detectGoogleAccountInWebView(
    view: WebView,
    url: String,
    onGoogleAccountDetected: (email: String, displayName: String) -> Unit
) {
    val host = SavedLoginVault.extractHost(url).orEmpty()
    if (host != "accounts.google.com" && host != "myaccount.google.com" && host != "www.google.com") {
        return
    }
    runCatching {
        view.evaluateJavascript(
            """
            (function(){
              try {
                var el = document.querySelector('[data-email], [data-identifier]');
                var e = el ? (el.getAttribute('data-email') || el.getAttribute('data-identifier') || '').trim() : '';
                if (!e) {
                  var a = document.querySelector('a[aria-label*="@"], div[aria-label*="@gmail.com"]');
                  if (a) {
                    var m = (a.getAttribute('aria-label') || '').match(/([A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,})/);
                    if (m && m[1]) e = m[1];
                  }
                }
                return e || '';
              } catch (err) { return ''; }
            })();
            """.trimIndent()
        ) { raw ->
            val cleaned = raw?.trim()?.trim('"').orEmpty()
            if (cleaned.contains("@") && !cleaned.equals("null", ignoreCase = true)) {
                onGoogleAccountDetected(cleaned, "")
            }
        }
    }
}
