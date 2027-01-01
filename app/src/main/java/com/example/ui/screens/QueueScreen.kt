package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.material.icons.outlined.ClearAll
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.PlaylistAdd
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import com.example.data.local.QueueItemEntity
import com.example.data.local.WorkflowRuleEntity
import com.example.data.model.QueueItemState
import com.example.data.model.WorkflowMode
import com.example.ui.components.CautionBanner
import com.example.ui.components.EmptyStateView
import com.example.ui.components.MonoMetricTile
import com.example.ui.components.QueueStateBadge
import com.example.ui.components.SectionCard
import com.example.ui.theme.LocalSemanticColors
import com.example.ui.theme.MonoMetricStyle
import com.example.ui.viewmodel.QueueRunnerUiState

@Composable
fun QueueScreen(
    runnerState: QueueRunnerUiState,
    rules: List<WorkflowRuleEntity>,
    queueItems: List<QueueItemEntity>,
    activePlatformKey: String,
    onSelectMode: (WorkflowMode) -> Unit,
    onStartQueue: () -> Unit,
    onPauseQueue: () -> Unit,
    onStepOne: () -> Unit,
    onImportTargets: (rawText: String, sourceLabel: String) -> Unit,
    onRetryItem: (QueueItemEntity) -> Unit,
    onSkipItem: (QueueItemEntity) -> Unit,
    onDeleteItem: (Long) -> Unit,
    onClearCompleted: () -> Unit,
    onJumpToSession: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var showPasteDialog by remember { mutableStateOf(false) }

    val openDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val content = runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
            }.getOrDefault("")
            if (content.isNotBlank()) {
                onImportTargets(content, "file_import")
            }
        }
    }

    val filteredItems = remember(queueItems, runnerState.selectedMode, activePlatformKey) {
        queueItems.filter { it.platformKey == activePlatformKey && it.mode == runnerState.selectedMode.name }
    }
    val rule = rules.firstOrNull { it.mode == runnerState.selectedMode.name }
    val pendingCount = filteredItems.count { it.state == QueueItemState.PENDING.name }
    val doneCount = filteredItems.count { it.state == QueueItemState.DONE.name }
    val needsUserCount = filteredItems.count { it.state == QueueItemState.NEEDS_USER.name }
    val cooldownCount = filteredItems.count { it.state == QueueItemState.COOLDOWN.name }
    val totalCount = filteredItems.size.coerceAtLeast(1)
    val sem = LocalSemanticColors.current

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Queue & Runner Console", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        "Platform: $activePlatformKey · ${runnerState.selectedMode.displayName}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        item {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                WorkflowMode.entries.forEach { mode ->
                    FilterChip(
                        selected = mode == runnerState.selectedMode,
                        onClick = { onSelectMode(mode) },
                        label = { Text(mode.shortLabel) },
                        modifier = Modifier.testTag("queue_mode_${mode.name.lowercase()}")
                    )
                }
            }
        }

        // Circuit breaker alert
        item {
            AnimatedVisibility(visible = !runnerState.circuitBreakerTrippedMessage.isNullOrBlank()) {
                CautionBanner(
                    title = "Circuit Breaker Tripped",
                    body = runnerState.circuitBreakerTrippedMessage.orEmpty(),
                    isDanger = true,
                    action = {
                        OutlinedButton(onClick = onJumpToSession) {
                            Text("Open Session Hub")
                        }
                    }
                )
            }
        }

        // Live progress & runner controls
        item {
            SectionCard {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MonoMetricTile("Pending", "$pendingCount", Modifier.weight(1f))
                    MonoMetricTile("Done", "$doneCount", Modifier.weight(1f), accent = sem.healthy)
                    MonoMetricTile(
                        "Quota",
                        "${rule?.dailyCompletedCount ?: 0}/${rule?.dailyCap ?: runnerState.selectedMode.defaultDailyCap}",
                        Modifier.weight(1f)
                    )
                    MonoMetricTile(
                        "Attention",
                        "${needsUserCount + cooldownCount}",
                        Modifier.weight(1f),
                        accent = if (needsUserCount > 0) sem.danger else MaterialTheme.colorScheme.onSurface
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))
                LinearProgressIndicator(
                    progress = { doneCount.toFloat() / totalCount.toFloat() },
                    modifier = Modifier.fillMaxWidth()
                )

                // Active cooldown indicator
                AnimatedVisibility(visible = runnerState.cooldownRemainingSec > 0) {
                    Column(modifier = Modifier.padding(top = 10.dp)) {
                        val cdTotal = runnerState.cooldownTotalSec.coerceAtLeast(1)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Adaptive jitter cooldown", style = MaterialTheme.typography.bodySmall, color = sem.warning)
                            Text("${runnerState.cooldownRemainingSec}s left", style = MonoMetricStyle, color = sem.warning)
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        LinearProgressIndicator(
                            progress = { runnerState.cooldownRemainingSec.toFloat() / cdTotal.toFloat() },
                            color = sem.warning,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                if (runnerState.activeHandle.isNotEmpty() && runnerState.isRunning) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        "Last active target: ${runnerState.activeHandle} · Errors: ${runnerState.consecutiveErrors}/${rule?.circuitBreakerLimit ?: 3}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (runnerState.isRunning) {
                        Button(
                            onClick = onPauseQueue,
                            modifier = Modifier.weight(1f).testTag("pause_queue_button")
                        ) {
                            Icon(Icons.Outlined.Pause, contentDescription = stringResource(R.string.cd_pause_queue), modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Pause")
                        }
                    } else {
                        Button(
                            onClick = onStartQueue,
                            modifier = Modifier.weight(1f).testTag("start_queue_button")
                        ) {
                            Icon(Icons.Outlined.PlayArrow, contentDescription = stringResource(R.string.cd_start_queue), modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Start")
                        }
                    }
                    OutlinedButton(
                        onClick = onStepOne,
                        enabled = !runnerState.isRunning,
                        modifier = Modifier.testTag("step_one_button")
                    ) {
                        Icon(Icons.Outlined.SkipNext, contentDescription = stringResource(R.string.cd_step_queue), modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Step 1")
                    }
                }
            }
        }

        // Import toolbar
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = { showPasteDialog = true },
                    modifier = Modifier.weight(1f).testTag("paste_targets_button")
                ) {
                    Icon(Icons.Outlined.PlaylistAdd, contentDescription = stringResource(R.string.cd_paste_targets), modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Paste List", maxLines = 1)
                }
                OutlinedButton(
                    onClick = { openDocLauncher.launch(arrayOf("text/plain", "text/csv", "text/*")) },
                    modifier = Modifier.weight(1f).testTag("import_file_button")
                ) {
                    Icon(Icons.Outlined.UploadFile, contentDescription = stringResource(R.string.cd_import_targets), modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Import File", maxLines = 1)
                }
                IconButton(onClick = onClearCompleted) {
                    Icon(Icons.Outlined.ClearAll, contentDescription = "Clear done and skipped items")
                }
            }
        }

        if (filteredItems.isEmpty()) {
            item {
                EmptyStateView(
                    icon = Icons.Outlined.Description,
                    title = "No items in ${runnerState.selectedMode.shortLabel} queue",
                    message = "Paste handles, import a .txt/.csv file via the system picker, or extract visible handles from the Session Hub.",
                    action = {
                        Button(onClick = { showPasteDialog = true }) { Text("Add Targets") }
                    }
                )
            }
        } else {
            items(filteredItems, key = { it.id }) { item ->
                val stateEnum = runCatching { QueueItemState.valueOf(item.state) }.getOrDefault(QueueItemState.PENDING)
                SectionCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(item.displayHandle, style = MonoMetricStyle)
                                if (item.aiCategory.isNotBlank()) {
                                    Text(
                                        "${item.priorityScore} · ${item.aiCategory}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                            if (item.lastStopReason.isNotBlank()) {
                                Text(
                                    item.lastStopReason,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else if (item.note.isNotBlank()) {
                                Text(
                                    item.note,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        QueueStateBadge(state = stateEnum)
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Attempts: ${item.attemptCount} · HTTP: ${item.lastStatusCode ?: "—"}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row {
                            if (stateEnum != QueueItemState.PENDING) {
                                IconButton(onClick = { onRetryItem(item) }) {
                                    Icon(Icons.Outlined.Replay, contentDescription = "Reset to pending", modifier = Modifier.size(18.dp))
                                }
                            }
                            if (stateEnum == QueueItemState.PENDING || stateEnum == QueueItemState.COOLDOWN) {
                                IconButton(onClick = { onSkipItem(item) }) {
                                    Icon(Icons.Outlined.SkipNext, contentDescription = "Skip item", modifier = Modifier.size(18.dp))
                                }
                            }
                            IconButton(onClick = { onDeleteItem(item.id) }) {
                                Icon(Icons.Outlined.Delete, contentDescription = "Delete item", modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showPasteDialog) {
        var rawText by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showPasteDialog = false },
            title = { Text("Paste Handles or Profile URLs") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "One per line or comma-separated. Duplicates, invalid tokens, and whitelisted accounts are filtered automatically.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = rawText,
                        onValueChange = { rawText = it },
                        label = { Text("@creator1\nhttps://www.tiktok.com/@creator2") },
                        minLines = 5,
                        maxLines = 9,
                        modifier = Modifier.fillMaxWidth().testTag("paste_targets_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (rawText.isNotBlank()) onImportTargets(rawText, "manual_paste")
                        showPasteDialog = false
                    },
                    modifier = Modifier.testTag("confirm_paste_targets_button")
                ) { Text("Sanitize & Import") }
            },
            dismissButton = {
                TextButton(onClick = { showPasteDialog = false }) { Text("Cancel") }
            }
        )
    }
}
