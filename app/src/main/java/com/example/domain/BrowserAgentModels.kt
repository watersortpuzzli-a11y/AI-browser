package com.example.domain

import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory

enum class AgentActionType {
    NAVIGATE,
    SEARCH,
    CLICK,
    TYPE,
    SCROLL,
    EXTRACT_LINKS,
    BACK,
    WAIT,
    DOWNLOAD,
    DONE
}

data class PageElement(
    val index: Int,
    val tag: String,
    val type: String,
    val label: String,
    val href: String = "",
    val isPassword: Boolean = false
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
            appendLine(visibleText.take(3000))
        }
        if (elements.isNotEmpty()) {
            appendLine("Interactive elements:")
            elements.take(40).forEach { el ->
                val pwTag = if (el.isPassword) " [PASSWORD-FIELD]" else ""
                val hrefTag = if (el.href.isNotBlank()) " -> ${el.href.take(90)}" else ""
                appendLine("[${el.index}] <${el.tag}${if (el.type.isNotBlank()) " type=${el.type}" else ""}>$pwTag \"${el.label.take(70)}\"$hrefTag")
            }
        }
    }
}

data class AgentDecision(
    val thought: String,
    val action: AgentActionType,
    val elementIndex: Int? = null,
    val url: String = "",
    val query: String = "",
    val text: String = "",
    val submit: Boolean = false,
    val direction: String = "down",
    val waitSeconds: Int = 2,
    val filename: String = "",
    val summary: String = ""
)

data class AgentStepLog(
    val stepNumber: Int,
    val thought: String,
    val actionLabel: String,
    val resultSummary: String,
    val tokens: Int = 0,
    val latencyMs: Long = 0L,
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
    val platformKey: String = "tiktok"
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
                isPassword = (el["isPassword"] as? Boolean) ?: false
            )
        }
        return PageSnapshot(url = url, title = title, visibleText = visibleText, elements = elements)
    }

    const val AGENT_SYSTEM_PROMPT: String = """
You are SessionFlow AI Browser Agent operating inside an on-device Android browser (Mozilla GeckoView / Firefox engine or System WebView).
Your job is to complete the user's web browsing goal step-by-step using the current page snapshot.
Respond with ONLY a single valid JSON object (no markdown prose outside JSON):
{
  "thought": "Brief reasoning about what you see and what to do next",
  "action": "NAVIGATE | SEARCH | CLICK | TYPE | SCROLL | EXTRACT_LINKS | BACK | WAIT | DOWNLOAD | DONE",
  "elementIndex": 1,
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
2. Never type into [PASSWORD-FIELD] inputs — if login is required, choose DONE and ask the user to sign in manually.
3. For DOWNLOAD, only propose direct public/legal HTTPS file links (PDFs, docs, images, open media). The user approves every download.
4. Keep replies concise and reply in the same language as the user's goal inside "summary".
5. Prefer SEARCH when you do not yet know the exact HTTPS URL.
6. When the goal is answered or completed, output action "DONE" with a clear "summary".
"""
}
