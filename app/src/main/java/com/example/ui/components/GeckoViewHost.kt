package com.example.ui.components

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.URLUtil
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebResponse
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Process-wide singleton holder for [GeckoRuntime] and the built-in AI Agent WebExtension.
 * GeckoView enforces a single runtime instance per Android process.
 */
internal object GeckoRuntimeHolder {
    const val EXTENSION_URI = "resource://android/assets/sf_agent_ext/"
    const val EXTENSION_ID = "sessionflow-agent@example.local"
    const val NATIVE_APP_NAME = "sessionflow_agent"
    const val SESSION_CONTEXT_ID = "sessionflow_isolated_context"

    @Volatile
    private var runtime: GeckoRuntime? = null

    @Volatile
    private var extension: WebExtension? = null

    @Volatile
    private var initError: String? = null

    @Synchronized
    fun getOrCreate(context: Context): Result<GeckoRuntime> {
        runtime?.let { return Result.success(it) }
        val appContext = context.applicationContext
        return runCatching {
            val settings = GeckoRuntimeSettings.Builder()
                .javaScriptEnabled(true)
                .consoleOutput(false)
                .aboutConfigEnabled(false)
                .automaticFontSizeAdjustment(true)
                .contentBlocking(
                    ContentBlocking.Settings.Builder()
                        .antiTracking(ContentBlocking.AntiTracking.DEFAULT)
                        .safeBrowsing(ContentBlocking.SafeBrowsing.DEFAULT)
                        .build()
                )
                .build()
            GeckoRuntime.create(appContext, settings).also { rt ->
                runtime = rt
                initError = null
            }
        }.onFailure { err ->
            initError = err.message ?: "Failed to initialize GeckoView runtime."
        }
    }

    fun getCachedRuntime(): GeckoRuntime? = runtime

    fun ensureExtensionInstalled(
        rt: GeckoRuntime,
        onReady: (WebExtension) -> Unit
    ) {
        extension?.let {
            onReady(it)
            return
        }
        runCatching {
            rt.webExtensionController.ensureBuiltIn(EXTENSION_URI, EXTENSION_ID)
                .accept({ ext ->
                    if (ext != null) {
                        extension = ext
                        onReady(ext)
                    }
                }, {
                    // Extension installation failed; browsing still continues without DOM bridge
                })
        }
    }

    fun lastError(): String? = initError
}

/**
 * Controller for the on-device standalone Mozilla GeckoView (Firefox) browser engine.
 * Communicates with the page DOM exclusively through the bundled WebExtension native
 * messaging bridge ([GeckoRuntimeHolder.NATIVE_APP_NAME]) — zero eval/arbitrary JS injection.
 */
class GeckoBrowserController : BrowserEngineController {
    internal var session: GeckoSession? = null
    internal var currentUrl: String = ""
    internal var currentTitle: String = ""
    internal var canGoBackFlag: Boolean = false
    internal var activePort: WebExtension.Port? = null

    private val mainHandler: Handler by lazy { Handler(Looper.getMainLooper()) }
    private val pendingReplies = ConcurrentHashMap<String, CompletableDeferred<Any?>>()

    override val engineType: BrowserEngineType = BrowserEngineType.GECKOVIEW
    override val isAttached: Boolean
        get() = session != null

    override var allowedHosts: Set<String> = setOf("tiktok.com", "www.tiktok.com")
    override var allowAnyPublicHttps: Boolean = true
    override var desktopMode: Boolean = false

    override fun isAllowed(url: String?): Boolean =
        if (allowAnyPublicHttps) OriginValidator.isPublicHttpsUrl(url)
        else OriginValidator.isUrlAllowed(url, allowedHosts)

    override fun loadAllowedUrl(url: String) {
        if (!isAllowed(url)) return
        val s = session ?: return
        runOnMain {
            runCatching { s.loadUri(url) }
        }
    }

    override fun applyDesktopMode(enabled: Boolean) {
        desktopMode = enabled
        val s = session ?: return
        runOnMain {
            runCatching {
                s.settings.userAgentMode = if (enabled) {
                    GeckoSessionSettings.USER_AGENT_MODE_DESKTOP
                } else {
                    GeckoSessionSettings.USER_AGENT_MODE_MOBILE
                }
                s.reload()
            }
        }
    }

    override fun reload() {
        val s = session ?: return
        runOnMain {
            runCatching { s.reload() }
        }
    }

    override fun goBack(): Boolean {
        val s = session ?: return false
        return if (canGoBackFlag) {
            runOnMain { runCatching { s.goBack() } }
            true
        } else {
            false
        }
    }

    override fun clearSessionAndCache() {
        val rt = GeckoRuntimeHolder.getCachedRuntime() ?: return
        runOnMain {
            runCatching {
                rt.storageController.clearDataForSessionContext(GeckoRuntimeHolder.SESSION_CONTEXT_ID)
            }
        }
    }

    internal fun attachPort(port: WebExtension.Port) {
        activePort = port
        port.setDelegate(object : WebExtension.PortDelegate {
            override fun onPortMessage(message: Any, port: WebExtension.Port) {
                val json = when (message) {
                    is JSONObject -> message
                    is String -> runCatching { JSONObject(message) }.getOrNull()
                    else -> null
                } ?: return
                val reqId = json.optString("reqId")
                if (reqId.isNotBlank()) {
                    val resultObj = if (json.has("result")) json.opt("result") else null
                    pendingReplies.remove(reqId)?.complete(resultObj)
                }
            }

            override fun onDisconnect(port: WebExtension.Port) {
                if (activePort === port) {
                    activePort = null
                }
                failAllPending()
            }
        })
    }

    internal fun detachPort() {
        activePort = null
        failAllPending()
    }

    private fun failAllPending() {
        val keys = pendingReplies.keys.toList()
        for (k in keys) {
            pendingReplies.remove(k)?.complete(null)
        }
    }

    private suspend fun sendCommand(
        cmd: String,
        extras: JSONObject.() -> Unit = {},
        timeoutMs: Long = 3500L
    ): Any? {
        val port = activePort ?: return null
        val reqId = UUID.randomUUID().toString()
        val deferred = CompletableDeferred<Any?>()
        pendingReplies[reqId] = deferred

        val payload = JSONObject().apply {
            put("reqId", reqId)
            put("cmd", cmd)
            extras()
        }

        runOnMain {
            runCatching { port.postMessage(payload) }
                .onFailure { pendingReplies.remove(reqId)?.complete(null) }
        }

        return withTimeoutOrNull(timeoutMs) { deferred.await() }.also {
            pendingReplies.remove(reqId)
        }
    }

    override suspend fun capturePageSnapshot(): PageSnapshot {
        val result = sendCommand("snapshot")
        val jsonText = when (result) {
            is JSONObject -> result.toString()
            is String -> result
            else -> ""
        }
        return if (jsonText.isNotBlank()) {
            BrowserAgentParser.parseSnapshot(jsonText)
        } else {
            // Fallback metadata snapshot if content script hasn't finished connecting yet
            PageSnapshot(
                url = currentUrl,
                title = currentTitle,
                visibleText = "(Page DOM bridge connecting — retry in a moment or WAIT 2s.)",
                elements = emptyList()
            )
        }
    }

    override suspend fun clickElement(index: Int): String {
        val result = sendCommand("click", extras = { put("index", index) })
        return result?.toString()?.takeIf { it.isNotBlank() }
            ?: "GeckoView DOM bridge unavailable for CLICK [$index]."
    }

    override suspend fun typeIntoElement(index: Int, text: String, submit: Boolean): String {
        val result = sendCommand("type", extras = {
            put("index", index)
            put("text", text)
            put("submit", submit)
        })
        return result?.toString()?.takeIf { it.isNotBlank() }
            ?: "GeckoView DOM bridge unavailable for TYPE [$index]."
    }

    override suspend fun scrollPage(direction: String): String {
        val result = sendCommand("scroll", extras = { put("direction", direction) })
        return result?.toString()?.takeIf { it.isNotBlank() } ?: "Scrolled $direction."
    }

    override suspend fun extractLinksSummary(): String {
        val result = sendCommand("links")
        val arr = when (result) {
            is JSONArray -> result
            is String -> runCatching { JSONArray(result) }.getOrNull()
            else -> null
        } ?: return "No HTTPS links found."
        val lines = buildList {
            for (i in 0 until arr.length()) add(arr.optString(i))
        }
        return if (lines.isEmpty()) "No HTTPS links found." else lines.joinToString("\n")
    }

    override fun extractVisibleHandles(onResult: (String) -> Unit) {
        val port = activePort
        if (port == null || !isAllowed(currentUrl)) {
            onResult("")
            return
        }
        val reqId = UUID.randomUUID().toString()
        val deferred = CompletableDeferred<Any?>()
        pendingReplies[reqId] = deferred
        val payload = JSONObject().apply {
            put("reqId", reqId)
            put("cmd", "handles")
        }
        val done = java.util.concurrent.atomic.AtomicBoolean(false)
        fun finish(raw: Any?) {
            if (!done.compareAndSet(false, true)) return
            pendingReplies.remove(reqId)
            val arr = when (raw) {
                is JSONArray -> raw
                is String -> runCatching { JSONArray(raw) }.getOrNull()
                else -> null
            }
            val parsed = buildList {
                if (arr != null) {
                    for (i in 0 until arr.length()) add(arr.optString(i))
                }
            }
            mainHandler.post { onResult(parsed.joinToString("\n")) }
        }
        // Attach a clean wrapper port reply check using an atomic callback timeout
        mainHandler.postDelayed({ finish(null) }, 3000L)
        val watcher = Thread {
            val raw = runCatching {
                kotlinx.coroutines.runBlocking {
                    withTimeoutOrNull(2900L) { deferred.await() }
                }
            }.getOrNull()
            finish(raw)
        }
        watcher.isDaemon = true
        watcher.start()
        runOnMain {
            runCatching { port.postMessage(payload) }
                .onFailure { finish(null) }
        }
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    companion object {
        fun guessDownloadFilename(response: WebResponse): String {
            val disposition = response.headers["Content-Disposition"]
                ?: response.headers["content-disposition"]
            val mime = response.headers["Content-Type"]
                ?: response.headers["content-type"]
            val guessed = runCatching {
                URLUtil.guessFileName(response.uri, disposition, mime)
            }.getOrNull().orEmpty()
            return guessed.ifBlank {
                Uri.parse(response.uri).lastPathSegment?.take(60).orEmpty().ifBlank { "download" }
            }
        }
    }
}

@Composable
fun GeckoViewHost(
    controller: GeckoBrowserController,
    initialUrl: String,
    allowedHosts: Set<String>,
    allowAnyPublicHttps: Boolean,
    desktopMode: Boolean,
    onPageChanged: (url: String, title: String?) -> Unit,
    onProgressChanged: (Int) -> Unit,
    onHttpError: (statusCode: Int, url: String) -> Unit,
    onBlockedNavigation: (url: String) -> Unit,
    onDownloadRequested: (PendingDownloadRequest) -> Unit,
    onSwitchToWebView: () -> Unit,
    modifier: Modifier = Modifier
) {
    controller.allowedHosts = allowedHosts
    controller.allowAnyPublicHttps = allowAnyPublicHttps
    controller.desktopMode = desktopMode

    var engineError by remember { mutableStateOf<String?>(null) }
    var retryToken by remember { mutableIntStateOf(0) }

    if (engineError != null) {
        Column(
            modifier = modifier
                .fillMaxSize()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            EmptyStateView(
                icon = Icons.Outlined.CloudOff,
                title = "GeckoView Engine Interrupted",
                message = engineError.orEmpty(),
                action = {
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = {
                            engineError = null
                            retryToken++
                        }) {
                            Text("Retry GeckoView")
                        }
                        OutlinedButton(onClick = onSwitchToWebView) {
                            Text("Use System WebView")
                        }
                    }
                }
            )
        }
        return
    }

    var heldView by remember(controller, retryToken) { mutableStateOf<GeckoView?>(null) }
    var heldSession by remember(controller, retryToken) { mutableStateOf<GeckoSession?>(null) }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            val rtResult = GeckoRuntimeHolder.getOrCreate(ctx)
            val runtime = rtResult.getOrElse { err ->
                engineError = err.message ?: "GeckoView is unavailable on this device ABI."
                return@AndroidView android.view.View(ctx)
            }

            runCatching {
                val sessionSettings = GeckoSessionSettings.Builder()
                    .contextId(GeckoRuntimeHolder.SESSION_CONTEXT_ID)
                    .userAgentMode(
                        if (desktopMode) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP
                        else GeckoSessionSettings.USER_AGENT_MODE_MOBILE
                    )
                    .build()

                val session = GeckoSession(sessionSettings)

                session.navigationDelegate = object : GeckoSession.NavigationDelegate {
                    override fun onLoadRequest(
                        session: GeckoSession,
                        request: GeckoSession.NavigationDelegate.LoadRequest
                    ): GeckoResult<AllowOrDeny> {
                        val uri = request.uri
                        return if (controller.isAllowed(uri)) {
                            GeckoResult.fromValue(AllowOrDeny.ALLOW)
                        } else {
                            if (request.target == GeckoSession.NavigationDelegate.TARGET_WINDOW_CURRENT ||
                                request.target == GeckoSession.NavigationDelegate.TARGET_WINDOW_NEW
                            ) {
                                onBlockedNavigation(uri)
                            }
                            GeckoResult.fromValue(AllowOrDeny.DENY)
                        }
                    }

                    override fun onNewSession(
                        session: GeckoSession,
                        uri: String
                    ): GeckoResult<GeckoSession>? {
                        if (controller.isAllowed(uri)) {
                            session.loadUri(uri)
                        } else {
                            onBlockedNavigation(uri)
                        }
                        return null
                    }

                    override fun onLocationChange(
                        session: GeckoSession,
                        url: String?,
                        perms: MutableList<GeckoSession.PermissionDelegate.ContentPermission>,
                        hasUserGesture: Boolean
                    ) {
                        if (!url.isNullOrBlank() && controller.isAllowed(url)) {
                            controller.currentUrl = url
                            onPageChanged(url, controller.currentTitle.ifBlank { null })
                        }
                    }

                    override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) {
                        controller.canGoBackFlag = canGoBack
                    }
                }

                session.progressDelegate = object : GeckoSession.ProgressDelegate {
                    override fun onProgressChange(session: GeckoSession, progress: Int) {
                        onProgressChanged(progress)
                    }

                    override fun onPageStart(session: GeckoSession, url: String) {
                        if (controller.isAllowed(url)) {
                            controller.currentUrl = url
                            onPageChanged(url, controller.currentTitle.ifBlank { null })
                        }
                    }

                    override fun onPageStop(session: GeckoSession, success: Boolean) {
                        if (success && controller.currentUrl.isNotBlank()) {
                            onPageChanged(controller.currentUrl, controller.currentTitle.ifBlank { null })
                        }
                    }
                }

                session.contentDelegate = object : GeckoSession.ContentDelegate {
                    override fun onTitleChange(session: GeckoSession, title: String?) {
                        controller.currentTitle = title.orEmpty()
                        if (controller.currentUrl.isNotBlank()) {
                            onPageChanged(controller.currentUrl, title)
                        }
                    }

                    override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
                        val url = response.uri
                        if (OriginValidator.isPublicHttpsUrl(url)) {
                            val mime = response.headers["Content-Type"]
                                ?: response.headers["content-type"]
                                ?: ""
                            onDownloadRequested(
                                PendingDownloadRequest(
                                    url = url,
                                    filename = GeckoBrowserController.guessDownloadFilename(response),
                                    mimeType = mime,
                                    source = "geckoview"
                                )
                            )
                        }
                    }

                    override fun onCrash(session: GeckoSession) {
                        engineError = "GeckoView content process crashed. Tap Retry or switch to System WebView."
                    }

                    override fun onKill(session: GeckoSession) {
                        engineError = "GeckoView process was reclaimed by Android. Tap Retry to reload."
                    }
                }

                GeckoRuntimeHolder.ensureExtensionInstalled(runtime) { ext ->
                    runCatching {
                        session.webExtensionController.setMessageDelegate(
                            ext,
                            object : WebExtension.MessageDelegate {
                                override fun onConnect(port: WebExtension.Port) {
                                    controller.attachPort(port)
                                }
                            },
                            GeckoRuntimeHolder.NATIVE_APP_NAME
                        )
                    }
                }

                session.open(runtime)

                val geckoView = GeckoView(ctx).apply {
                    setSession(session)
                }

                controller.session = session
                heldView = geckoView
                heldSession = session

                if (controller.isAllowed(initialUrl)) {
                    controller.currentUrl = initialUrl
                    session.loadUri(initialUrl)
                }
                geckoView
            }.getOrElse { ex ->
                engineError = ex.message ?: "Unable to start GeckoView session."
                android.view.View(ctx)
            }
        },
        update = {
            controller.allowedHosts = allowedHosts
            controller.allowAnyPublicHttps = allowAnyPublicHttps
        }
    )

    DisposableEffect(controller, retryToken) {
        onDispose {
            controller.detachPort()
            controller.session = null
            runCatching { heldView?.releaseSession() }
            runCatching { heldSession?.close() }
            heldView = null
            heldSession = null
        }
    }
}
