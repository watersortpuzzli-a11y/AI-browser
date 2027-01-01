package com.example.data.local

import android.content.Context
import android.content.SharedPreferences
import com.example.domain.BookmarkEntry
import com.example.domain.HistoryEntry
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory

/**
 * Lightweight local JSON storage for browser bookmarks, history, and experiment toggles
 * without requiring a destructive Room schema migration.
 */
class BrowserStorage(
    context: Context,
    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
) {
    private val moshi: Moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
    private val bookmarkListAdapter = moshi.adapter<List<BookmarkEntry>>(
        Types.newParameterizedType(List::class.java, BookmarkEntry::class.java)
    )
    private val historyListAdapter = moshi.adapter<List<HistoryEntry>>(
        Types.newParameterizedType(List::class.java, HistoryEntry::class.java)
    )

    fun loadBookmarks(): List<BookmarkEntry> {
        val raw = prefs.getString(KEY_BOOKMARKS, null) ?: return defaultBookmarks
        return runCatching { bookmarkListAdapter.fromJson(raw) }.getOrNull() ?: defaultBookmarks
    }

    fun saveBookmarks(items: List<BookmarkEntry>) {
        prefs.edit().putString(KEY_BOOKMARKS, bookmarkListAdapter.toJson(items.take(80))).apply()
    }

    fun loadHistory(): List<HistoryEntry> {
        val raw = prefs.getString(KEY_HISTORY, null) ?: return emptyList()
        return runCatching { historyListAdapter.fromJson(raw) }.getOrNull() ?: emptyList()
    }

    fun saveHistory(items: List<HistoryEntry>) {
        prefs.edit().putString(KEY_HISTORY, historyListAdapter.toJson(items.take(100))).apply()
    }

    fun clearHistory() {
        prefs.edit().remove(KEY_HISTORY).apply()
    }

    fun isOpenWebExperimentEnabled(): Boolean =
        prefs.getBoolean(KEY_OPEN_WEB_MODE, true)

    fun setOpenWebExperimentEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_OPEN_WEB_MODE, enabled).apply()
    }

    fun isDesktopModeEnabled(): Boolean =
        prefs.getBoolean(KEY_DESKTOP_MODE, false)

    fun setDesktopModeEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_DESKTOP_MODE, enabled).apply()
    }

    fun getBrowserEngineId(): String =
        prefs.getString(KEY_BROWSER_ENGINE, DEFAULT_ENGINE_ID) ?: DEFAULT_ENGINE_ID

    fun setBrowserEngineId(engineId: String) {
        prefs.edit().putString(KEY_BROWSER_ENGINE, engineId).apply()
    }

    fun isAdShieldEnabled(): Boolean =
        prefs.getBoolean(KEY_AD_SHIELD, true)

    fun setAdShieldEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AD_SHIELD, enabled).apply()
    }

    fun getVisionModeId(): String =
        prefs.getString(KEY_VISION_MODE, "auto") ?: "auto"

    fun setVisionModeId(modeId: String) {
        prefs.edit().putString(KEY_VISION_MODE, modeId).apply()
    }

    fun isBottomOmniboxEnabled(): Boolean =
        prefs.getBoolean(KEY_BOTTOM_OMNIBOX, false)

    fun setBottomOmniboxEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_BOTTOM_OMNIBOX, enabled).apply()
    }

    companion object {
        private const val PREFS_NAME = "sessionflow_browser_meta"
        private const val KEY_BOOKMARKS = "bookmarks_json"
        private const val KEY_HISTORY = "history_json"
        private const val KEY_OPEN_WEB_MODE = "open_web_experiment"
        private const val KEY_DESKTOP_MODE = "desktop_mode"
        private const val KEY_BROWSER_ENGINE = "browser_engine"
        private const val KEY_AD_SHIELD = "ad_shield_enabled"
        private const val KEY_VISION_MODE = "vision_mode_id"
        private const val KEY_BOTTOM_OMNIBOX = "bottom_omnibox"
        const val DEFAULT_ENGINE_ID = "geckoview"

        val defaultBookmarks: List<BookmarkEntry> = listOf(
            BookmarkEntry("Wikipedia", "https://en.wikipedia.org/"),
            BookmarkEntry("GitHub", "https://github.com/"),
            BookmarkEntry("TikTok", "https://www.tiktok.com/")
        )
    }
}
