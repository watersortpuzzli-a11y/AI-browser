package com.example.ui.screens

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.AuditLogEntity
import com.example.data.local.AuditSanitizer
import com.example.ui.components.EmptyStateView
import com.example.ui.components.SectionCard
import com.example.ui.components.StatusPill
import com.example.ui.theme.LocalSemanticColors
import com.example.ui.theme.MonoBodyStyle
import com.example.ui.theme.MonoMetricStyle

@Composable
fun LogsScreen(
    logs: List<AuditLogEntity>,
    onBuildExport: () -> String,
    onWipeLogs: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var filterMode by remember { mutableStateOf("ALL") }
    var searchQuery by remember { mutableStateOf("") }
    var showWipeDialog by remember { mutableStateOf(false) }

    val saveDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/jsonl")
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(onBuildExport().toByteArray(Charsets.UTF_8))
                }
            }
        }
    }

    val modes = remember { listOf("ALL", "UNFOLLOW", "FOLLOW", "AI_DRAFT", "SESSION", "AI") }
    val filteredLogs = remember(logs, filterMode, searchQuery) {
        logs.filter { entry ->
            val modeMatch = when (filterMode) {
                "ALL" -> true
                "AI" -> entry.mode.startsWith("AI_")
                else -> entry.mode == filterMode
            }
            val query = searchQuery.trim().lowercase()
            val queryMatch = query.isEmpty() ||
                entry.targetId.lowercase().contains(query) ||
                entry.outcome.lowercase().contains(query) ||
                entry.stopReason.lowercase().contains(query) ||
                (entry.statusCode?.toString()?.contains(query) == true)
            modeMatch && queryMatch
        }
    }

    val sem = LocalSemanticColors.current

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Text("Logs & Diagnostics", style = MaterialTheme.typography.headlineSmall)
            Text(
                "Sanitized local audit trail (Room DB + rotated JSONL). Cookies, tokens, and API keys are never logged or exported.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = { saveDocLauncher.launch("sessionflow-audit.jsonl") },
                    modifier = Modifier.weight(1f).testTag("export_logs_button")
                ) {
                    Icon(Icons.Outlined.Download, contentDescription = stringResource(R.string.cd_export_logs), modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Export JSONL", maxLines = 1)
                }
                OutlinedButton(
                    onClick = {
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, "SessionFlow Sanitized Audit Summary")
                            putExtra(Intent.EXTRA_TEXT, onBuildExport())
                        }
                        runCatching {
                            context.startActivity(Intent.createChooser(shareIntent, "Share sanitized summary"))
                        }
                    },
                    modifier = Modifier.testTag("share_logs_button")
                ) {
                    Icon(Icons.Outlined.Share, contentDescription = "Share sanitized summary", modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Share")
                }
                OutlinedButton(
                    onClick = { showWipeDialog = true },
                    modifier = Modifier.testTag("wipe_logs_button")
                ) {
                    Icon(Icons.Outlined.DeleteForever, contentDescription = stringResource(R.string.cd_wipe_logs), tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                }
            }
        }

        item {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                label = { Text("Search target, status code, or stop reason") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }

        item {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                modes.forEach { mode ->
                    FilterChip(
                        selected = filterMode == mode,
                        onClick = { filterMode = mode },
                        label = { Text(mode.replace('_', ' ')) }
                    )
                }
            }
        }

        if (filteredLogs.isEmpty()) {
            item {
                EmptyStateView(
                    icon = Icons.Outlined.ReceiptLong,
                    title = "No matching audit entries",
                    message = "Actions, challenge stops, AI calls, and session events appear here automatically."
                )
            }
        } else {
            items(filteredLogs, key = { it.id }) { entry ->
                val isError = entry.statusCode in listOf(401, 403, 429) || entry.outcome.contains("ERROR") || entry.outcome.contains("CHALLENGE")
                val isWarn = entry.outcome == "COOLDOWN" || entry.outcome == "PAUSED"
                val (fg, bg) = when {
                    isError -> sem.danger to sem.dangerContainer
                    isWarn -> sem.warning to sem.warningContainer
                    else -> sem.healthy to sem.healthyContainer
                }
                SectionCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${entry.mode} · ${entry.targetId}", style = MonoMetricStyle)
                            Text(
                                "${AuditSanitizer.isoFormat(entry.timestampMs)} · ${entry.platformKey} · delay=${entry.delayUsedMs}ms",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        StatusPill(
                            label = entry.statusCode?.let { "HTTP $it" } ?: entry.outcome.take(10),
                            dotColor = fg,
                            containerColor = bg
                        )
                    }
                    if (entry.stopReason.isNotBlank()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(entry.stopReason, style = MonoBodyStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }

    if (showWipeDialog) {
        AlertDialog(
            onDismissRequest = { showWipeDialog = false },
            title = { Text("Wipe All Audit Logs?") },
            text = { Text("This permanently deletes all local Room log rows and rotated JSONL audit files.") },
            confirmButton = {
                Button(
                    onClick = {
                        showWipeDialog = false
                        onWipeLogs()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("Wipe Logs") }
            },
            dismissButton = {
                TextButton(onClick = { showWipeDialog = false }) { Text("Cancel") }
            }
        )
    }
}
