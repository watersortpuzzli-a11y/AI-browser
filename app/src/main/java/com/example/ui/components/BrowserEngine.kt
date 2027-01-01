package com.example.ui.components

import com.example.domain.PageSnapshot

/**
 * Supported on-device browser engines inside the SessionFlow APK.
 * No remote server or cloud browser is used — only BYOK AI API calls leave the device.
 */
enum class BrowserEngineType(
    val id: String,
    val displayName: String,
    val shortName: String,
    val subtitle: String
) {
    GECKOVIEW(
        id = "geckoview",
        displayName = "GeckoView (Firefox)",
        shortName = "GeckoView",
        subtitle = "Full standalone on-device Firefox engine with WebExtension AI bridge"
    ),
    SYSTEM_WEBVIEW(
        id = "system_webview",
        displayName = "System WebView",
        shortName = "WebView",
        subtitle = "Lightweight Android system Chromium WebView fallback"
    );

    companion object {
        fun fromId(raw: String?): BrowserEngineType =
            entries.firstOrNull { it.id == raw } ?: GECKOVIEW
    }
}

/**
 * Unified contract implemented by both [SafeBrowserController] (System WebView)
 * and [GeckoBrowserController] (Mozilla GeckoView / Firefox engine).
 */
interface BrowserEngineController {
    val engineType: BrowserEngineType
    val isAttached: Boolean
    var allowedHosts: Set<String>
    var allowAnyPublicHttps: Boolean
    var desktopMode: Boolean
    var adShieldEnabled: Boolean

    fun isAllowed(url: String?): Boolean
    fun loadAllowedUrl(url: String)
    fun applyDesktopMode(enabled: Boolean)
    fun reload()
    fun goBack(): Boolean
    fun clearSessionAndCache()

    suspend fun capturePageSnapshot(): PageSnapshot
    suspend fun captureScreenshotBase64(): String?
    suspend fun clickElement(index: Int): String
    suspend fun clickAt(xPct: Int, yPct: Int): String
    suspend fun typeIntoElement(index: Int, text: String, submit: Boolean): String
    suspend fun pressKey(keyName: String): String
    suspend fun scrollPage(direction: String): String
    suspend fun findInPage(query: String): String
    suspend fun setPageVisualMode(readerMode: Boolean, forceDark: Boolean)
    suspend fun extractLinksSummary(): String
    fun extractVisibleHandles(onResult: (String) -> Unit)
}

/**
 * Router that exposes a single [BrowserEngineController] handle to ViewModels and UI,
 * transparently dispatching actions to either GeckoView or System WebView.
 */
class DualEngineBrowserController(
    val webViewController: SafeBrowserController = SafeBrowserController(),
    val geckoController: GeckoBrowserController = GeckoBrowserController(),
    initialEngine: BrowserEngineType = BrowserEngineType.GECKOVIEW
) : BrowserEngineController {

    @Volatile
    var activeEngine: BrowserEngineType = initialEngine

    private val current: BrowserEngineController
        get() = when (activeEngine) {
            BrowserEngineType.GECKOVIEW -> geckoController
            BrowserEngineType.SYSTEM_WEBVIEW -> webViewController
        }

    override val engineType: BrowserEngineType
        get() = activeEngine

    override val isAttached: Boolean
        get() = current.isAttached

    override var allowedHosts: Set<String>
        get() = current.allowedHosts
        set(value) {
            webViewController.allowedHosts = value
            geckoController.allowedHosts = value
        }

    override var allowAnyPublicHttps: Boolean
        get() = current.allowAnyPublicHttps
        set(value) {
            webViewController.allowAnyPublicHttps = value
            geckoController.allowAnyPublicHttps = value
        }

    override var desktopMode: Boolean
        get() = current.desktopMode
        set(value) {
            webViewController.desktopMode = value
            geckoController.desktopMode = value
        }

    override var adShieldEnabled: Boolean
        get() = current.adShieldEnabled
        set(value) {
            webViewController.adShieldEnabled = value
            geckoController.adShieldEnabled = value
        }

    override fun isAllowed(url: String?): Boolean = current.isAllowed(url)

    override fun loadAllowedUrl(url: String) {
        current.loadAllowedUrl(url)
    }

    override fun applyDesktopMode(enabled: Boolean) {
        desktopMode = enabled
        current.applyDesktopMode(enabled)
    }

    override fun reload() {
        current.reload()
    }

    override fun goBack(): Boolean = current.goBack()

    override fun clearSessionAndCache() {
        geckoController.clearSessionAndCache()
        if (activeEngine == BrowserEngineType.SYSTEM_WEBVIEW || webViewController.hasEverAttached) {
            webViewController.clearSessionAndCache()
        }
    }

    override suspend fun capturePageSnapshot(): PageSnapshot = current.capturePageSnapshot()

    override suspend fun captureScreenshotBase64(): String? = current.captureScreenshotBase64()

    override suspend fun clickElement(index: Int): String = current.clickElement(index)

    override suspend fun clickAt(xPct: Int, yPct: Int): String = current.clickAt(xPct, yPct)

    override suspend fun typeIntoElement(index: Int, text: String, submit: Boolean): String =
        current.typeIntoElement(index, text, submit)

    override suspend fun pressKey(keyName: String): String = current.pressKey(keyName)

    override suspend fun scrollPage(direction: String): String = current.scrollPage(direction)

    override suspend fun findInPage(query: String): String = current.findInPage(query)

    override suspend fun setPageVisualMode(readerMode: Boolean, forceDark: Boolean) {
        current.setPageVisualMode(readerMode, forceDark)
    }

    override suspend fun extractLinksSummary(): String = current.extractLinksSummary()

    override fun extractVisibleHandles(onResult: (String) -> Unit) {
        current.extractVisibleHandles(onResult)
    }
}

internal fun bitmapToScaledJpegBase64(
    source: android.graphics.Bitmap,
    maxDimension: Int = 720,
    jpegQuality: Int = 62
): String? = runCatching {
    val w = source.width.coerceAtLeast(1)
    val h = source.height.coerceAtLeast(1)
    val scale = maxDimension.toFloat() / maxOf(w, h).toFloat()
    val scaled = if (scale < 1f) {
        android.graphics.Bitmap.createScaledBitmap(
            source,
            (w * scale).toInt().coerceAtLeast(1),
            (h * scale).toInt().coerceAtLeast(1),
            true
        )
    } else {
        source
    }
    val out = java.io.ByteArrayOutputStream()
    scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, jpegQuality, out)
    if (scaled !== source) scaled.recycle()
    android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
}.getOrNull()
