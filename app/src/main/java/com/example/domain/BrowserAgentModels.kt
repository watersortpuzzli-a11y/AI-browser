package com.example.domain

import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory

enum class AgentActionType {
    NAVIGATE,
    SEARCH,
    CLICK,
    CLICK_AT,
    TYPE,
    PRESS_KEY,
    SCROLL,
    EXTRACT_LINKS,
    BACK,
    WAIT,
    DOWNLOAD,
    DONE
}

enum class VisionMode(val id: String, val label: String, val description: String) {
    AUTO_QUOTA_SAVER(
        id = "auto",
        label = "Auto Vision",
        description = "Quota-Saver: attaches screenshot on sparse/dynamic pages or after retries"
    ),
    ALWAYS_ON(
        id = "always",
        label = "Always Vision",
        description = "Sends compressed screenshot on every step for complex web apps"
    ),
    DOM_ONLY(
        id = "dom_only",
        label = "DOM Only",
        description = "Lowest API token usage — reads text & element coordinates only"
    );

    companion object {
        fun fromId(raw: String?): VisionMode =
            entries.firstOrNull { it.id == raw } ?: AUTO_QUOTA_SAVER
    }
}

data class PageElement(
    val index: Int,
    val tag: String,
    val type: String,
    val label: String,
    val href: String = "",
    val isPassword: Boolean = false,
    val xPct: Int = -1,
    val yPct: Int = -1
)

data class PageSnapshot(
    val url: String = "",
    val title: String = "",
    val visibleText: String = "",
    val elements: List<PageElement> = emptyList()
) {
    fun toPromptSummary(): String = buildString {
        appendLine("URL: $url")
        appendLine("Title: $title")
        if (visibleText.isNotBlank()) {
            appendLine("Visible text (truncated):")
            appendLine(visibleText.take(2800))
        }
        if (elements.isNotEmpty()) {
            appendLine("Interactive elements (coords 0..1000):")
            elements.take(40).forEach { el ->
                val pwTag = if (el.isPassword) " [PASSWORD-FIELD]" else ""
                val hrefTag = if (el.href.isNotBlank()) " -> ${el.href.take(90)}" else ""
                val coordTag = if (el.xPct in 0..1000 && el.yPct in 0..1000) " @(${el.xPct},${el.yPct})" else ""
                appendLine("[${el.index}] <${el.tag}${if (el.type.isNotBlank()) " type=${el.type}" else ""}>$pwTag$coordTag \"${el.label.take(70)}\"$hrefTag")
            }
        }
    }
}

data class AgentDecision(
    val thought: String,
    val action: AgentActionType,
    val elementIndex: Int? = null,
    val xPct: Int? = null,
    val yPct: Int? = null,
    val key: String = "",
    val url: String = "",
    val query: String = "",
    val text: String = "",
    val submit: Boolean = false,
    val direction: String = "down",
    val waitSeconds: Int = 2,
    val filename: String = "",
    val summary: String = ""
)

data class LivePointerTarget(
    val xPct: Float,
    val yPct: Float,
    val label: String,
    val isTyping: Boolean = false,
    val timestampMs: Long = System.currentTimeMillis()
)

data class AgentStepLog(
    val stepNumber: Int,
    val thought: String,
    val actionLabel: String,
    val resultSummary: String,
    val tokens: Int = 0,
    val latencyMs: Long = 0L,
    val usedVision: Boolean = false,
    val isError: Boolean = false
)

data class PendingDownloadRequest(
    val url: String,
    val filename: String,
    val mimeType: String = "",
    val source: String = "browser"
)

data class BrowserTabModel(
    val id: String,
    val title: String,
    val url: String,
    val isHome: Boolean = true,
    val platformKey: String = "tiktok",
    val isPinned: Boolean = false,
    val isPrivate: Boolean = false
)

data class BookmarkEntry(
    val title: String,
    val url: String,
    val addedAtMs: Long = System.currentTimeMillis()
)

data class HistoryEntry(
    val title: String,
    val url: String,
    val visitedAtMs: Long = System.currentTimeMillis()
)

/**
 * Resilient parser for structured JSON actions returned by Gemini / OpenAI / Anthropic.
 * Strips markdown fences and extra prose safely.
 */
object BrowserAgentParser {
    private val moshi: Moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
    private val mapAdapter = moshi.adapter<Map<String, Any?>>(
        Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java)
    )

    fun extractJsonObject(raw: String): String {
        val trimmed = raw.trim()
        val unfenced = trimmed
            .removePrefix("```json")
            .removePrefix("```JSON")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val start = unfenced.indexOf('{')
        val end = unfenced.lastIndexOf('}')
        return if (start >= 0 && end > start) unfenced.substring(start, end + 1) else unfenced
    }

    fun parseDecision(rawOutput: String): AgentDecision? {
        val json = extractJsonObject(rawOutput)
        val map = runCatching { mapAdapter.fromJson(json) }.getOrNull() ?: return null
        val actionRaw = (map["action"] as? String)?.trim()?.uppercase().orEmpty()
        val action = runCatching { AgentActionType.valueOf(actionRaw) }.getOrNull() ?: return null
        return AgentDecision(
            thought = (map["thought"] as? String).orEmpty().trim().take(400),
            action = action,
            elementIndex = (map["elementIndex"] as? Number)?.toInt(),
            xPct = (map["xPct"] as? Number)?.toInt()?.coerceIn(0, 1000),
            yPct = (map["yPct"] as? Number)?.toInt()?.coerceIn(0, 1000),
            key = (map["key"] as? String).orEmpty().trim(),
            url = (map["url"] as? String).orEmpty().trim(),
            query = (map["query"] as? String).orEmpty().trim(),
            text = (map["text"] as? String).orEmpty(),
            submit = (map["submit"] as? Boolean) ?: false,
            direction = (map["direction"] as? String)?.lowercase().orEmpty().ifBlank { "down" },
            waitSeconds = ((map["waitSeconds"] as? Number)?.toInt() ?: 2).coerceIn(1, 5),
            filename = (map["filename"] as? String).orEmpty().trim(),
            summary = (map["summary"] as? String).orEmpty().trim()
        )
    }

    @Suppress("UNCHECKED_CAST")
    fun parseSnapshot(rawJson: String): PageSnapshot {
        val map = runCatching { mapAdapter.fromJson(rawJson) }.getOrNull() ?: return PageSnapshot()
        val url = (map["url"] as? String).orEmpty()
        val title = (map["title"] as? String).orEmpty()
        val visibleText = (map["visibleText"] as? String).orEmpty()
        val rawElements = map["elements"] as? List<Map<String, Any?>> ?: emptyList()
        val elements = rawElements.mapNotNull { el ->
            val idx = (el["index"] as? Number)?.toInt() ?: return@mapNotNull null
            PageElement(
                index = idx,
                tag = (el["tag"] as? String).orEmpty(),
                type = (el["type"] as? String).orEmpty(),
                label = (el["label"] as? String).orEmpty(),
                href = (el["href"] as? String).orEmpty(),
                isPassword = (el["isPassword"] as? Boolean) ?: false,
                xPct = (el["xPct"] as? Number)?.toInt() ?: -1,
                yPct = (el["yPct"] as? Number)?.toInt() ?: -1
            )
        }
        return PageSnapshot(url = url, title = title, visibleText = visibleText, elements = elements)
    }

    const val AGENT_SYSTEM_PROMPT: String = """
You are SessionFlow Visual AI Browser Agent operating inside an on-device Android browser.
Complete the user's web goal step-by-step using the current page DOM snapshot and optional live screenshot.
Respond with ONLY a single valid JSON object (no markdown prose outside JSON):
{
  "thought": "Brief plain-language caption of what you are doing right now",
  "action": "NAVIGATE | SEARCH | CLICK | CLICK_AT | TYPE | PRESS_KEY | SCROLL | EXTRACT_LINKS | BACK | WAIT | DOWNLOAD | DONE",
  "elementIndex": 1,
  "xPct": 500,
  "yPct": 320,
  "key": "Enter",
  "url": "https://...",
  "query": "search keywords",
  "text": "text to type",
  "submit": false,
  "direction": "down",
  "waitSeconds": 2,
  "filename": "file.pdf",
  "summary": "Final answer when action is DONE"
}
Rules:
1. Only use public HTTPS URLs for NAVIGATE and DOWNLOAD.
2. Prefer CLICK with elementIndex when a target is listed; use CLICK_AT with normalized 0..1000 screen coordinates (xPct, yPct) when tapping a visual button, canvas, or unindexed control seen in the screenshot.
3. Use PRESS_KEY ("Enter", "Tab", "Escape", "Backspace", "ArrowDown", "ArrowUp") after typing or navigating interactive web apps when needed.
4. Never type into [PASSWORD-FIELD] inputs — if login or CAPTCHA is required, output DONE and ask the user to take over manually.
5. Ignore third-party ad overlays/banners; look for real content controls.
6. Keep "thought" friendly and short so the live user interface can display it directly to the user, and match the user's language in "summary".
7. Prefer SEARCH when you do not yet know the exact HTTPS URL. When finished, output action "DONE" with a clear "summary".
"""
}
