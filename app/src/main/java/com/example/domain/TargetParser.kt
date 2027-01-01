package com.example.domain

import java.net.URI
import java.util.Locale

data class ParsedTarget(
    val normalizedHandle: String,
    val displayHandle: String
)

data class TargetImportResult(
    val accepted: List<ParsedTarget>,
    val duplicateCount: Int,
    val whitelistedCount: Int,
    val invalidCount: Int
) {
    val totalProcessed: Int
        get() = accepted.size + duplicateCount + whitelistedCount + invalidCount
}

/**
 * Normalizes, sanitizes, deduplicates, and whitelist-filters imported handles
 * from pasted text, SAF documents (.txt / .csv), or extracted profile URLs.
 */
object TargetParser {
    private val validHandleRegex = Regex("^[a-z0-9._-]{2,40}$")
    private val urlSegmentSplitRegex = Regex("[/\\s?#]+")

    fun normalizeHandle(raw: String): String? {
        var candidate = raw.trim()
        if (candidate.isEmpty()) return null

        // Strip wrapping quotes/CSV delimiters
        candidate = candidate.trim('"', '\'', '`', ',', ';', ' ')
        if (candidate.isEmpty()) return null

        // If full HTTPS profile URL, extract the handle path segment
        if (candidate.startsWith("https://", ignoreCase = true) ||
            candidate.startsWith("http://", ignoreCase = true)
        ) {
            val uri = runCatching { URI(candidate) }.getOrNull() ?: return null
            val path = uri.path.orEmpty()
            val segments = path.split(urlSegmentSplitRegex).filter { it.isNotBlank() }
            if (segments.isEmpty()) return null
            // Prefer @handle segment when present (e.g., tiktok.com/@creator)
            candidate = segments.firstOrNull { it.startsWith("@") } ?: segments.first()
            // Ignore obvious non-profile route keywords
            val lower = candidate.lowercase(Locale.US)
            if (lower in setOf("explore", "search", "login", "signup", "home", "settings", "messages", "notifications", "foryou", "following")) {
                return null
            }
        }

        // Reject script/injection markers explicitly
        if (candidate.contains('<') || candidate.contains('>') || candidate.contains(':') || candidate.contains(' ')) {
            return null
        }

        val cleaned = candidate.removePrefix("@").lowercase(Locale.US).trim()
        if (!validHandleRegex.matches(cleaned)) return null
        return cleaned
    }

    fun parseBatch(
        rawText: String,
        existingHandles: Set<String> = emptySet(),
        whitelistHandles: Set<String> = emptySet(),
        maxItems: Int = 500
    ): TargetImportResult {
        val normalizedExisting = existingHandles.mapNotNull { normalizeHandle(it) }.toSet()
        val normalizedWhitelist = whitelistHandles.mapNotNull { normalizeHandle(it) }.toSet()
        val seenInBatch = mutableSetOf<String>()

        val accepted = mutableListOf<ParsedTarget>()
        var duplicateCount = 0
        var whitelistedCount = 0
        var invalidCount = 0

        val tokens = rawText
            .lineSequence()
            .flatMap { line ->
                val trimmed = line.trim()
                if (trimmed.startsWith("#")) emptySequence()
                else trimmed.split(Regex("[,;\\t]")).asSequence()
            }
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        for (token in tokens) {
            if (accepted.size >= maxItems) break
            // Skip CSV header rows gracefully
            if (token.lowercase(Locale.US) in setOf("handle", "username", "account", "user", "profile")) {
                continue
            }
            val normalized = normalizeHandle(token)
            if (normalized == null) {
                invalidCount++
                continue
            }
            if (normalized in normalizedWhitelist) {
                whitelistedCount++
                continue
            }
            if (normalized in normalizedExisting || !seenInBatch.add(normalized)) {
                duplicateCount++
                continue
            }
            accepted.add(ParsedTarget(normalizedHandle = normalized, displayHandle = "@$normalized"))
        }

        return TargetImportResult(
            accepted = accepted,
            duplicateCount = duplicateCount,
            whitelistedCount = whitelistedCount,
            invalidCount = invalidCount
        )
    }
}
