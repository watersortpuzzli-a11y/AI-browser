package com.example.ui.components

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.URLUtil
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.OutlinedButton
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
import com.example.data.security.SavedBrowserLogin
import com.example.data.security.SavedLoginVault
import com.example.domain.BrowserAgentParser
import com.example.domain.OriginValidator
import com.example.domain.PageSnapshot
import com.example.domain.PendingDownloadRequest
import com.example.ui.theme.MonoBodyStyle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.Autocomplete
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebRequestError
import org.mozilla.geckoview.WebResponse
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Process-wide singleton holder for [GeckoRuntime], its encrypted [Autocomplete.StorageDelegate],
 * and the built-in AI Agent WebExtension. GeckoView enforces a single runtime instance per process.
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

    @Volatile
    private var activeVault: SavedLoginVault? = null

    @Volatile
    private var storageAttached: Boolean = false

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
                .loginAutofillEnabled(true)
                .contentBlocking(
                    ContentBlocking.Settings.Builder()
                        .antiTracking(ContentBlocking.AntiTracking.NONE)
                        .cookieBehavior(ContentBlocking.CookieBehavior.ACCEPT_ALL)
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

    @Synchronized
    fun attachAutocompleteStorage(rt: GeckoRuntime, vault: SavedLoginVault?) {
        if (vault != null) {
            activeVault = vault
        }
        if (storageAttached) return
        storageAttached = true
        runCatching {
            rt.setAutocompleteStorageDelegate(object : Autocomplete.StorageDelegate {
                override fun onLoginFetch(domain: String): GeckoResult<Array<Autocomplete.LoginEntry>> {
                    val v = activeVault
                        ?: return GeckoResult.fromValue(emptyArray())
                    val matches = if (domain.isBlank()) {
                        v.getAllLogins()
                    } else {
                        v.findLoginsForOrigin(domain)
                    }
                    return GeckoResult.fromValue(matches.map(::toGeckoLoginEntry).toTypedArray())
                }

                override fun onLoginFetch(): GeckoResult<Array<Autocomplete.LoginEntry>> {
                    val v = activeVault
                        ?: return GeckoResult.fromValue(emptyArray())
                    return GeckoResult.fromValue(v.getAllLogins().map(::toGeckoLoginEntry).toTypedArray())
                }

                override fun onLoginSave(login: Autocomplete.LoginEntry) {
                    activeVault?.saveOrUpdateLogin(
                        origin = login.origin,
                        formActionOrigin = login.formActionOrigin.orEmpty(),
                        httpRealm = login.httpRealm.orEmpty(),
                        username = login.username,
                        password = login.password,
                        guid = login.guid.orEmpty()
                    )
                }

                override fun onLoginUsed(login: Autocomplete.LoginEntry, usedFields: Int) {
                    activeVault?.markLoginUsed(login.guid.orEmpty())
                }
            })
        }
    }

    private fun toGeckoLoginEntry(saved: SavedBrowserLogin): Autocomplete.LoginEntry =
        Autocomplete.LoginEntry.Builder()
            .guid(saved.guid)
            .origin(saved.origin)
            .formActionOrigin(saved.formActionOrigin)
            .httpRealm(saved.httpRealm)
            .username(saved.username)
            .password(saved.password)
            .build()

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
    internal var attachedView: GeckoView? = null
    internal var currentUrl: String = ""
    internal var currentTitle: String = ""
    internal var canGoBackFlag: Boolean = false
    internal var activePort: WebExtension.Port? = null

    @Volatile
    internal var onGoogleAccountDetected: ((email: String, displayName: String) -> Unit)? = null

    private val mainHandler: Handler by lazy { Handler(Looper.getMainLooper()) }
    private val pendingReplies = ConcurrentHashMap<String, CompletableDeferred<Any?>>()

    override val engineType: BrowserEngineType = BrowserEngineType.GECKOVIEW
    override val isAttached: Boolean
        get() = session != null

    override var allowedHosts: Set<String> = setOf("tiktok.com", "www.tiktok.com")
    override var allowAnyPublicHttps: Boolean = true
    override var desktopMode: Boolean = false
    override var adShieldEnabled: Boolean = true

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

    internal fun attachPort(port: WebExtension.Port, isPopup: Boolean = false) {
        if (!isPopup) {
            activePort = port
        }
        port.setDelegate(object : WebExtension.PortDelegate {
            override fun onPortMessage(message: Any, port: WebExtension.Port) {
                val json = when (message) {
                    is JSONObject -> message
                    is String -> runCatching { JSONObject(message) }.getOrNull()
                    else -> null
                } ?: return
                val msgType = json.optString("type")
                if (msgType == "google_account") {
                    val email = json.optString("email").trim()
                    val displayName = json.optString("displayName").trim()
                    if (email.contains("@")) {
                        mainHandler.post {
                            onGoogleAccountDetected?.invoke(email, displayName)
                        }
                    }
                    return
                }
                if (isPopup) return
                val reqId = json.optString("reqId")
                if (reqId.isNotBlank()) {
                    val resultObj = if (json.has("result")) json.opt("result") else null
                    pendingReplies.remove(reqId)?.complete(resultObj)
                }
            }

            override fun onDisconnect(port: WebExtension.Port) {
                if (!isPopup && activePort === port) {
                    activePort = null
                    failAllPending()
                }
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

    override suspend fun captureScreenshotBase64(): String? {
        val view = attachedView ?: return null
        val deferred = CompletableDeferred<String?>()
        runOnMain {
            runCatching {
                view.capturePixels().accept(
                    { bmp ->
                        val encoded = if (bmp != null) bitmapToScaledJpegBase64(bmp) else null
                        deferred.complete(encoded)
                    },
                    { deferred.complete(null) }
                )
            }.onFailure { deferred.complete(null) }
        }
        return withTimeoutOrNull(2500L) { deferred.await() }
    }

    override suspend fun clickElement(index: Int): String {
        val result = sendCommand("click", extras = { put("index", index) })
        return result?.toString()?.takeIf { it.isNotBlank() }
            ?: "GeckoView DOM bridge unavailable for CLICK [$index]."
    }

    override suspend fun clickAt(xPct: Int, yPct: Int): String {
        val result = sendCommand("clickAt", extras = {
            put("xPct", xPct.coerceIn(0, 1000))
            put("yPct", yPct.coerceIn(0, 1000))
        })
        return result?.toString()?.takeIf { it.isNotBlank() }
            ?: "GeckoView DOM bridge unavailable for CLICK_AT ($xPct, $yPct)."
    }

    override suspend fun typeIntoElement(index: Int, text: String, submit: Boolean): String {
        val result = sendCommand("type", extras = {
            put("index", index)
            put("text", text)
            put("submit", submit)
        }, timeoutMs = 4500L)
        return result?.toString()?.takeIf { it.isNotBlank() }
            ?: "GeckoView DOM bridge unavailable for TYPE [$index]."
    }

    override suspend fun pressKey(keyName: String): String {
        val result = sendCommand("pressKey", extras = { put("key", keyName) })
        return result?.toString()?.takeIf { it.isNotBlank() } ?: "Pressed $keyName."
    }

    override suspend fun scrollPage(direction: String): String {
        val result = sendCommand("scroll", extras = { put("direction", direction) })
        return result?.toString()?.takeIf { it.isNotBlank() } ?: "Scrolled $direction."
    }

    override suspend fun findInPage(query: String): String {
        val result = sendCommand("findInPage", extras = { put("query", query) })
        return result?.toString()?.takeIf { it.isNotBlank() } ?: "Search unavailable on current page."
    }

    override suspend fun setPageVisualMode(readerMode: Boolean, forceDark: Boolean) {
        sendCommand("visualMode", extras = {
            put("readerMode", readerMode)
            put("forceDark", forceDark)
        })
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
    adShieldEnabled: Boolean = true,
    onPageChanged: (url: String, title: String?) -> Unit,
    onProgressChanged: (Int) -> Unit,
    onHttpError: (statusCode: Int, url: String) -> Unit,
    onBlockedNavigation: (url: String) -> Unit,
    onTrackerBlocked: (url: String) -> Unit = {},
    onDownloadRequested: (PendingDownloadRequest) -> Unit,
    onSwitchToWebView: () -> Unit,
    savedLoginVault: SavedLoginVault? = null,
    onGoogleAccountDetected: (email: String, displayName: String) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier
) {
    controller.allowedHosts = allowedHosts
    controller.allowAnyPublicHttps = allowAnyPublicHttps
    controller.desktopMode = desktopMode
    controller.adShieldEnabled = adShieldEnabled
    controller.onGoogleAccountDetected = onGoogleAccountDetected

    var engineError by remember { mutableStateOf<String?>(null) }
    var loadErrorMessage by remember { mutableStateOf<String?>(null) }
    var retryToken by remember { mutableIntStateOf(0) }
    var activePrompt by remember(controller, retryToken) { mutableStateOf<ActiveGeckoPrompt?>(null) }
    var popupSession by remember(controller, retryToken) { mutableStateOf<GeckoSession?>(null) }
    var popupUrl by remember(controller, retryToken) { mutableStateOf("") }
    var popupProgress by remember(controller, retryToken) { mutableIntStateOf(0) }
    var popupLoadError by remember(controller, retryToken) { mutableStateOf<String?>(null) }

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
                            loadErrorMessage = null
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

    val closePopup: () -> Unit = {
        val closing = popupSession
        popupSession = null
        popupUrl = ""
        popupProgress = 0
        popupLoadError = null
        runCatching { closing?.close() }
    }

    fun evaluateRequest(
        s: GeckoSession,
        uri: String,
        isSubframe: Boolean,
        notifyBlocked: Boolean
    ): GeckoResult<AllowOrDeny> {
        if (controller.adShieldEnabled &&
            OriginValidator.isKnownTrackerOrAdHost(uri, controller.allowedHosts)
        ) {
            onTrackerBlocked(uri)
            return GeckoResult.fromValue(AllowOrDeny.DENY)
        }
        if (OriginValidator.isInternalFrameUriAllowed(uri) { controller.isAllowed(it) }) {
            return GeckoResult.fromValue(AllowOrDeny.ALLOW)
        }
        if (isSubframe && uri.startsWith("data:", ignoreCase = true)) {
            return GeckoResult.fromValue(AllowOrDeny.ALLOW)
        }
        if (controller.isAllowed(uri)) {
            return GeckoResult.fromValue(AllowOrDeny.ALLOW)
        }
        val fallback = OriginValidator.extractIntentFallbackHttpsUrl(uri)
        if (fallback != null && controller.isAllowed(fallback)) {
            s.loadUri(fallback)
            return GeckoResult.fromValue(AllowOrDeny.DENY)
        }
        if (notifyBlocked) {
            onBlockedNavigation(uri)
        }
        return GeckoResult.fromValue(AllowOrDeny.DENY)
    }

    val sharedPermissionDelegate = remember(controller, retryToken) {
        object : GeckoSession.PermissionDelegate {
            override fun onContentPermissionRequest(
                session: GeckoSession,
                perm: GeckoSession.PermissionDelegate.ContentPermission
            ): GeckoResult<Int> {
                val allow = when (perm.permission) {
                    GeckoSession.PermissionDelegate.PERMISSION_STORAGE_ACCESS,
                    GeckoSession.PermissionDelegate.PERMISSION_PERSISTENT_STORAGE,
                    GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE,
                    GeckoSession.PermissionDelegate.PERMISSION_MEDIA_KEY_SYSTEM_ACCESS -> true
                    else -> false
                }
                return GeckoResult.fromValue(
                    if (allow) GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW
                    else GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY
                )
            }
        }
    }

    Box(modifier = modifier) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                val rtResult = GeckoRuntimeHolder.getOrCreate(ctx)
                val runtime = rtResult.getOrElse { err ->
                    engineError = err.message ?: "GeckoView is unavailable on this device ABI."
                    return@AndroidView android.view.View(ctx)
                }
                GeckoRuntimeHolder.attachAutocompleteStorage(runtime, savedLoginVault)

                runCatching {
                    val sessionSettings = GeckoSessionSettings.Builder()
                        .contextId(GeckoRuntimeHolder.SESSION_CONTEXT_ID)
                        .useTrackingProtection(false)
                        .userAgentMode(
                            if (desktopMode) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP
                            else GeckoSessionSettings.USER_AGENT_MODE_MOBILE
                        )
                        .build()

                    val sharedPromptDelegate = createSessionFlowPromptDelegate(
                        controller = controller,
                        savedLoginVault = savedLoginVault,
                        onShowPrompt = { prompt ->
                            activePrompt?.dismissPending()
                            activePrompt = prompt
                        }
                    )

                    val session = GeckoSession(sessionSettings)
                    session.promptDelegate = sharedPromptDelegate
                    session.permissionDelegate = sharedPermissionDelegate

                    session.navigationDelegate = object : GeckoSession.NavigationDelegate {
                        override fun onLoadRequest(
                            session: GeckoSession,
                            request: GeckoSession.NavigationDelegate.LoadRequest
                        ): GeckoResult<AllowOrDeny> {
                            val isSubframe = request.target != GeckoSession.NavigationDelegate.TARGET_WINDOW_CURRENT &&
                                request.target != GeckoSession.NavigationDelegate.TARGET_WINDOW_NEW
                            return evaluateRequest(
                                s = session,
                                uri = request.uri,
                                isSubframe = isSubframe,
                                notifyBlocked = !isSubframe
                            )
                        }

                        override fun onSubframeLoadRequest(
                            session: GeckoSession,
                            request: GeckoSession.NavigationDelegate.LoadRequest
                        ): GeckoResult<AllowOrDeny> {
                            return evaluateRequest(
                                s = session,
                                uri = request.uri,
                                isSubframe = true,
                                notifyBlocked = false
                            )
                        }

                        override fun onNewSession(
                            session: GeckoSession,
                            uri: String
                        ): GeckoResult<GeckoSession> {
                            if (controller.adShieldEnabled &&
                                OriginValidator.isKnownTrackerOrAdHost(uri, controller.allowedHosts)
                            ) {
                                onTrackerBlocked(uri)
                                return GeckoResult.fromValue(null)
                            }
                            val uriAllowed = uri.isBlank() ||
                                OriginValidator.isInternalFrameUriAllowed(uri) { controller.isAllowed(it) } ||
                                controller.isAllowed(uri)
                            if (!uriAllowed) {
                                val fallback = OriginValidator.extractIntentFallbackHttpsUrl(uri)
                                if (fallback != null && controller.isAllowed(fallback)) {
                                    session.loadUri(fallback)
                                } else {
                                    onBlockedNavigation(uri)
                                }
                                return GeckoResult.fromValue(null)
                            }
                            // Create an unopened child session sharing the same contextId so
                            // OAuth "Continue with Google" popups preserve window.opener and cookies.
                            val childSettings = GeckoSessionSettings.Builder()
                                .contextId(GeckoRuntimeHolder.SESSION_CONTEXT_ID)
                                .useTrackingProtection(false)
                                .userAgentMode(
                                    if (controller.desktopMode) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP
                                    else GeckoSessionSettings.USER_AGENT_MODE_MOBILE
                                )
                                .build()
                            val child = GeckoSession(childSettings)
                            child.promptDelegate = sharedPromptDelegate
                            child.permissionDelegate = sharedPermissionDelegate
                            child.navigationDelegate = object : GeckoSession.NavigationDelegate {
                                override fun onLoadRequest(
                                    s: GeckoSession,
                                    req: GeckoSession.NavigationDelegate.LoadRequest
                                ): GeckoResult<AllowOrDeny> {
                                    val isSub = req.target != GeckoSession.NavigationDelegate.TARGET_WINDOW_CURRENT &&
                                        req.target != GeckoSession.NavigationDelegate.TARGET_WINDOW_NEW
                                    return evaluateRequest(
                                        s = s,
                                        uri = req.uri,
                                        isSubframe = isSub,
                                        notifyBlocked = !isSub
                                    )
                                }

                                override fun onSubframeLoadRequest(
                                    s: GeckoSession,
                                    req: GeckoSession.NavigationDelegate.LoadRequest
                                ): GeckoResult<AllowOrDeny> {
                                    return evaluateRequest(
                                        s = s,
                                        uri = req.uri,
                                        isSubframe = true,
                                        notifyBlocked = false
                                    )
                                }

                                override fun onLocationChange(
                                    s: GeckoSession,
                                    url: String?,
                                    perms: MutableList<GeckoSession.PermissionDelegate.ContentPermission>,
                                    hasUserGesture: Boolean
                                ) {
                                    if (!url.isNullOrBlank() && url != "about:blank") {
                                        popupLoadError = null
                                        popupUrl = url
                                    }
                                }

                                override fun onLoadError(
                                    s: GeckoSession,
                                    uri: String?,
                                    error: WebRequestError
                                ): GeckoResult<String>? {
                                    popupProgress = 100
                                    popupLoadError = formatGeckoLoadError(uri, error)
                                    return GeckoResult.fromValue(null)
                                }
                            }
                            child.progressDelegate = object : GeckoSession.ProgressDelegate {
                                override fun onProgressChange(s: GeckoSession, progress: Int) {
                                    popupProgress = progress
                                }

                                override fun onPageStop(s: GeckoSession, success: Boolean) {
                                    popupProgress = 100
                                }
                            }
                            child.contentDelegate = object : GeckoSession.ContentDelegate {
                                override fun onCloseRequest(s: GeckoSession) {
                                    if (popupSession === s) {
                                        popupSession = null
                                        popupUrl = ""
                                        popupProgress = 0
                                        popupLoadError = null
                                    }
                                    runCatching { s.close() }
                                }
                            }
                            GeckoRuntimeHolder.ensureExtensionInstalled(runtime) { ext ->
                                runCatching {
                                    child.webExtensionController.setMessageDelegate(
                                        ext,
                                        object : WebExtension.MessageDelegate {
                                            override fun onConnect(port: WebExtension.Port) {
                                                controller.attachPort(port, isPopup = true)
                                            }
                                        },
                                        GeckoRuntimeHolder.NATIVE_APP_NAME
                                    )
                                }
                            }
                            popupLoadError = null
                            popupProgress = 0
                            popupUrl = uri.takeIf { it.isNotBlank() && it != "about:blank" }.orEmpty()
                            val previousPopup = popupSession
                            popupSession = child
                            if (previousPopup != null && previousPopup !== child) {
                                runCatching { previousPopup.close() }
                            }
                            return GeckoResult.fromValue(child)
                        }

                        override fun onLocationChange(
                            session: GeckoSession,
                            url: String?,
                            perms: MutableList<GeckoSession.PermissionDelegate.ContentPermission>,
                            hasUserGesture: Boolean
                        ) {
                            if (!url.isNullOrBlank() && controller.isAllowed(url)) {
                                loadErrorMessage = null
                                controller.currentUrl = url
                                onPageChanged(url, controller.currentTitle.ifBlank { null })
                            }
                        }

                        override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) {
                            controller.canGoBackFlag = canGoBack
                        }

                        override fun onLoadError(
                            session: GeckoSession,
                            uri: String?,
                            error: WebRequestError
                        ): GeckoResult<String>? {
                            onProgressChanged(100)
                            loadErrorMessage = formatGeckoLoadError(uri, error)
                            return GeckoResult.fromValue(null)
                        }
                    }

                    session.progressDelegate = object : GeckoSession.ProgressDelegate {
                        override fun onProgressChange(session: GeckoSession, progress: Int) {
                            onProgressChanged(progress)
                        }

                        override fun onPageStart(session: GeckoSession, url: String) {
                            if (controller.isAllowed(url)) {
                                loadErrorMessage = null
                                controller.currentUrl = url
                                onPageChanged(url, controller.currentTitle.ifBlank { null })
                            }
                        }

                        override fun onPageStop(session: GeckoSession, success: Boolean) {
                            onProgressChanged(100)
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
                        setViewBackend(GeckoView.BACKEND_TEXTURE_VIEW)
                        setAutofillEnabled(true)
                        setSession(session)
                    }

                    controller.session = session
                    controller.attachedView = geckoView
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
            update = { view ->
                controller.allowedHosts = allowedHosts
                controller.allowAnyPublicHttps = allowAnyPublicHttps
                controller.adShieldEnabled = adShieldEnabled
                if (view is GeckoView) {
                    controller.attachedView = view
                }
                if (controller.desktopMode != desktopMode) {
                    controller.applyDesktopMode(desktopMode)
                }
                controller.onGoogleAccountDetected = onGoogleAccountDetected
                GeckoRuntimeHolder.getCachedRuntime()?.let { rt ->
                    GeckoRuntimeHolder.attachAutocompleteStorage(rt, savedLoginVault)
                }
            }
        )

        if (loadErrorMessage != null) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background
            ) {
                EmptyStateView(
                    icon = Icons.Outlined.CloudOff,
                    title = "Page Did Not Load",
                    message = loadErrorMessage.orEmpty(),
                    action = {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(onClick = {
                                loadErrorMessage = null
                                controller.reload()
                            }) {
                                Text("Retry")
                            }
                            OutlinedButton(onClick = onSwitchToWebView) {
                                Text("Use System WebView")
                            }
                        }
                    }
                )
            }
        }
    }

    // OAuth / Google Sign-In popup session overlay (preserves window.opener + cookies)
    popupSession?.let { activePopup ->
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
                    if (popupProgress in 1..99) {
                        androidx.compose.material3.LinearProgressIndicator(
                            progress = { popupProgress / 100f },
                            modifier = Modifier.fillMaxWidth().height(2.dp)
                        )
                    }
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        key(activePopup) {
                            AndroidView(
                                modifier = Modifier.fillMaxSize(),
                                factory = { ctx ->
                                    GeckoView(ctx).apply {
                                        setViewBackend(GeckoView.BACKEND_TEXTURE_VIEW)
                                        setAutofillEnabled(true)
                                        setSession(activePopup)
                                    }
                                },
                                onRelease = { view ->
                                    runCatching { view.releaseSession() }
                                }
                            )
                        }
                        if (popupLoadError != null) {
                            Surface(
                                modifier = Modifier.fillMaxSize(),
                                color = MaterialTheme.colorScheme.background
                            ) {
                                EmptyStateView(
                                    icon = Icons.Outlined.CloudOff,
                                    title = "Sign-In Page Did Not Load",
                                    message = popupLoadError.orEmpty(),
                                    action = {
                                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            Button(onClick = {
                                                popupLoadError = null
                                                runCatching { activePopup.reload() }
                                            }) { Text("Retry") }
                                            OutlinedButton(onClick = closePopup) { Text("Close") }
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    GeckoPromptHostDialogs(
        activePrompt = activePrompt,
        savedLoginVault = savedLoginVault,
        onDismissed = { activePrompt = null }
    )

    DisposableEffect(controller, retryToken) {
        onDispose {
            activePrompt?.dismissPending()
            activePrompt = null
            closePopup()
            controller.detachPort()
            controller.attachedView = null
            controller.session = null
            runCatching { heldView?.releaseSession() }
            runCatching { heldSession?.close() }
            heldView = null
            heldSession = null
        }
    }
}

private fun formatGeckoLoadError(uri: String?, error: WebRequestError): String {
    val host = SavedLoginVault.extractHost(uri) ?: "page"
    val reason = when (error.category) {
        WebRequestError.ERROR_CATEGORY_NETWORK -> "Network connection was interrupted or timed out while reaching $host."
        WebRequestError.ERROR_CATEGORY_SECURITY -> "TLS/security handshake failed for $host."
        WebRequestError.ERROR_CATEGORY_SAFEBROWSING -> "Safe Browsing blocked $host for safety."
        WebRequestError.ERROR_CATEGORY_URI -> "Unsupported or invalid link format."
        else -> "Could not load $host (code ${error.code})."
    }
    return "$reason Tap Retry or try System WebView."
}
