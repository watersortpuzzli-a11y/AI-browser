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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.domain.BrowserAgentParser
import com.example.domain.OriginValidator
import com.example.domain.PageSnapshot
import com.example.domain.PendingDownloadRequest
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Collections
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
                var nodes = document.querySelectorAll('a[href], button, input, textarea, select, [role="button"]');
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
                  elements.push({
                    index: idx,
                    tag: tag,
                    type: type,
                    label: label.slice(0, 75),
                    href: (href && href.indexOf('http') === 0) ? href.slice(0, 120) : '',
                    isPassword: (type === 'password')
                  });
                  idx++;
                }
                var bodyText = (document.body ? document.body.innerText : '').replace(/\s+/g, ' ').trim().slice(0, 3500);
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

    override suspend fun clickElement(index: Int): String {
        val script = """
            (function() {
              var el = document.querySelector('[data-sf-idx="$index"]');
              if (!el) return 'Element [$index] not found on current page.';
              el.scrollIntoView({ behavior: 'smooth', block: 'center' });
              var prevOutline = el.style.outline;
              el.style.outline = '3px solid #0F5C6E';
              setTimeout(function() { el.style.outline = prevOutline; }, 900);
              el.click();
              return 'Clicked [' + $index + '] ' + (el.innerText || el.getAttribute('aria-label') || el.tagName).slice(0, 60);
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

    override suspend fun scrollPage(direction: String): String {
        val js = when (direction.lowercase()) {
            "up" -> "window.scrollBy(0, -Math.round(window.innerHeight * 0.8)); 'Scrolled up.'"
            "top" -> "window.scrollTo(0, 0); 'Scrolled to top.'"
            "bottom" -> "window.scrollTo(0, document.body.scrollHeight); 'Scrolled to bottom.'"
            else -> "window.scrollBy(0, Math.round(window.innerHeight * 0.8)); 'Scrolled down.'"
        }
        return unquoteJsString(evaluateJs("(function(){ $js })()"))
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

        fun hasDrmRenderNode(): Boolean = runCatching {
            val driDir = File("/dev/dri")
            driDir.exists() && driDir.listFiles()?.any { it.name.startsWith("renderD") } == true
        }.getOrDefault(false)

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
    onPageChanged: (url: String, title: String?) -> Unit,
    onProgressChanged: (Int) -> Unit,
    onHttpError: (statusCode: Int, url: String) -> Unit,
    onBlockedNavigation: (url: String) -> Unit,
    onDownloadRequested: (PendingDownloadRequest) -> Unit,
    onSwitchToGeckoView: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    controller.allowedHosts = allowedHosts
    controller.allowAnyPublicHttps = allowAnyPublicHttps
    controller.desktopMode = desktopMode
    var renderErrorMessage by remember { mutableStateOf<String?>(null) }
    var retryToken by remember { mutableIntStateOf(0) }
    val useSoftwareLayer = remember { !SafeBrowserController.hasDrmRenderNode() }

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
                    androidx.compose.foundation.layout.Row(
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
            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest
            ): Boolean {
                val targetUrl = request.url?.toString().orEmpty()
                return if (controller.isAllowed(targetUrl)) {
                    false
                } else {
                    if (request.isForMainFrame) {
                        onBlockedNavigation(targetUrl)
                    }
                    true
                }
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                if (!url.isNullOrBlank() && controller.isAllowed(url)) {
                    onPageChanged(url, view.title)
                }
            }

            override fun onPageFinished(view: WebView, url: String?) {
                if (!url.isNullOrBlank() && controller.isAllowed(url)) {
                    onPageChanged(url, view.title)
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
                val desc = error.description?.toString().orEmpty().ifBlank { "Unable to load page." }
                renderErrorMessage = "$desc Check your connection or tap Retry."
            }

            override fun onRenderProcessGone(
                view: WebView,
                detail: RenderProcessGoneDetail
            ): Boolean {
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
                        runCatching {
                            setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, true)
                        }
                    }
                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        databaseEnabled = false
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
                            // Fast path: reuse current WebView without spawning a second renderer when URL is known
                            val hitUrl = runCatching { view.hitTestResult?.extra }.getOrNull()
                            if (!hitUrl.isNullOrBlank() && hitUrl.startsWith("https://", ignoreCase = true)) {
                                if (controller.isAllowed(hitUrl)) {
                                    view.post { runCatching { view.loadUrl(hitUrl) } }
                                } else {
                                    onBlockedNavigation(hitUrl)
                                }
                                return false
                            }

                            val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
                            val popupWebView = WebView(ctx).apply {
                                if (useSoftwareLayer) {
                                    setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                                }
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.allowFileAccess = false
                                settings.allowContentAccess = false
                                settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                var forwarded = false
                                fun forwardAndClose(popup: WebView, popupUrl: String) {
                                    if (forwarded) return
                                    forwarded = true
                                    if (popupUrl.isNotBlank()) {
                                        if (controller.isAllowed(popupUrl)) {
                                            view.post { runCatching { view.loadUrl(popupUrl) } }
                                        } else {
                                            onBlockedNavigation(popupUrl)
                                        }
                                    }
                                    SafeBrowserController.safeDestroyAsync(popup, skipBlankLoad = true)
                                }
                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(
                                        popup: WebView,
                                        request: WebResourceRequest
                                    ): Boolean {
                                        forwardAndClose(popup, request.url?.toString().orEmpty())
                                        return true
                                    }

                                    override fun onPageStarted(
                                        popup: WebView,
                                        url: String?,
                                        favicon: Bitmap?
                                    ) {
                                        if (!url.isNullOrBlank() && url != "about:blank") {
                                            forwardAndClose(popup, url)
                                        }
                                    }

                                    override fun onRenderProcessGone(
                                        popup: WebView,
                                        detail: RenderProcessGoneDetail
                                    ): Boolean {
                                        SafeBrowserController.safeDestroyAsync(popup, skipBlankLoad = true)
                                        return true
                                    }
                                }
                                // Safety timeout so orphaned popups cannot leak renderer memory
                                postDelayed({ SafeBrowserController.safeDestroyAsync(this, skipBlankLoad = true) }, 4000L)
                            }
                            transport.webView = popupWebView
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
}
