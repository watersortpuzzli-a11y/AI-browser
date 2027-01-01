package com.example.data.local

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Sanitizes audit entries and exports them as safe JSONL or plain-text summaries.
 * Strictly strips cookies, authorization headers, and API keys before persistence or export.
 */
object AuditSanitizer {
    private val secretPatterns = listOf(
        Regex("(?i)(cookie|set-cookie|authorization|bearer|api[_-]?key|x-api-key|sessionid|csrf[_-]?token)\\s*[:=]\\s*[^\\s,;\"'}]+"),
        Regex("\\b(sk-[A-Za-z0-9_-]{12,}|AIza[A-Za-z0-9_-]{16,}|sk-ant-[A-Za-z0-9_-]{12,})\\b")
    )

    fun sanitize(raw: String): String {
        var cleaned = raw.replace("\r", " ").replace("\n", " ").trim()
        for (pattern in secretPatterns) {
            cleaned = pattern.replace(cleaned, "[REDACTED]")
        }
        return cleaned.take(240)
    }

    fun toJsonLine(entry: AuditLogEntity): String {
        val isoTime = isoFormat(entry.timestampMs)
        val safeTarget = escapeJson(sanitize(entry.targetId))
        val safeOutcome = escapeJson(sanitize(entry.outcome))
        val safeReason = escapeJson(sanitize(entry.stopReason))
        val safePlatform = escapeJson(sanitize(entry.platformKey))
        val safeMode = escapeJson(sanitize(entry.mode))
        val statusPart = entry.statusCode?.toString() ?: "null"
        return "{\"ts\":\"$isoTime\",\"platform\":\"$safePlatform\",\"mode\":\"$safeMode\",\"target\":\"$safeTarget\",\"status\":$statusPart,\"delayMs\":${entry.delayUsedMs},\"outcome\":\"$safeOutcome\",\"stopReason\":\"$safeReason\"}"
    }

    fun buildExportDocument(entries: List<AuditLogEntity>): String {
        val header = "# SessionFlow Sanitized Audit Export (no cookies, tokens, or API keys)"
        return buildString {
            appendLine(header)
            entries.forEach { appendLine(toJsonLine(it)) }
        }
    }

    fun isoFormat(epochMs: Long): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        return sdf.format(Date(epochMs))
    }

    private fun escapeJson(value: String): String =
        value.replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\t", "\\t")
}

class AuditJsonlStore(context: Context) {
    private val auditDir = File(context.filesDir, "audit").apply { mkdirs() }
    private val currentFile = File(auditDir, "audit.jsonl")
    private val archiveFile = File(auditDir, "audit.prev.jsonl")
    private val lock = Any()

    fun append(entry: AuditLogEntity) {
        synchronized(lock) {
            runCatching {
                if (currentFile.exists() && currentFile.length() > MAX_FILE_BYTES) {
                    if (archiveFile.exists()) archiveFile.delete()
                    currentFile.renameTo(archiveFile)
                }
                currentFile.appendText(AuditSanitizer.toJsonLine(entry) + "\n")
            }
        }
    }

    fun wipeAll() {
        synchronized(lock) {
            if (currentFile.exists()) currentFile.delete()
            if (archiveFile.exists()) archiveFile.delete()
        }
    }

    companion object {
        private const val MAX_FILE_BYTES = 1_024_000L // 1 MB rotation cap
    }
}
