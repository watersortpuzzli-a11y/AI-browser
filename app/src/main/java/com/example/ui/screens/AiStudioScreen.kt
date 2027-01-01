package com.example.ui.screens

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
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.local.AiDraftEntity
import com.example.data.model.AiTaskType
import com.example.data.model.DraftApprovalStatus
import com.example.ui.components.CautionBanner
import com.example.ui.components.EmptyStateView
import com.example.ui.components.SectionCard
import com.example.ui.components.StatusPill
import com.example.ui.theme.LocalSemanticColors
import com.example.ui.theme.MonoMetricStyle
import com.example.ui.viewmodel.AiStudioUiState

@Composable
fun AiStudioScreen(
    uiState: AiStudioUiState,
    drafts: List<AiDraftEntity>,
    presetsByTask: Map<AiTaskType, List<Pair<String, String>>>,
    hasConfiguredKey: Boolean,
    activeProviderName: String,
    onSelectTask: (AiTaskType) -> Unit,
    onSelectPreset: (String, String) -> Unit,
    onUpdatePrompt: (String) -> Unit,
    onUpdateTargetHandle: (String) -> Unit,
    onRunTask: () -> Unit,
    onApproveDraft: (AiDraftEntity, String) -> Unit,
    onRejectDraft: (AiDraftEntity) -> Unit,
    onDeleteDraft: (Long) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val presets = presetsByTask[uiState.selectedTask].orEmpty()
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
                Column(modifier = Modifier.weight(1f)) {
                    Text("AI Studio", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        "BYOK Provider: $activeProviderName · Human review required before sending.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                OutlinedButton(onClick = onOpenSettings, modifier = Modifier.testTag("ai_open_settings_button")) {
                    Icon(Icons.Outlined.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Keys")
                }
            }
        }

        if (!hasConfiguredKey) {
            item {
                CautionBanner(
                    title = "No API Key Configured for $activeProviderName",
                    body = "Add your Gemini, OpenAI-compatible, or Anthropic API key in Settings. Keys stay encrypted inside Android Keystore.",
                    action = {
                        Button(onClick = onOpenSettings) { Text("Configure BYOK Key") }
                    }
                )
            }
        }

        // 4 AI capability switcher
        item {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AiTaskType.entries.forEach { task ->
                    FilterChip(
                        selected = task == uiState.selectedTask,
                        onClick = { onSelectTask(task) },
                        label = { Text(task.label) },
                        modifier = Modifier.testTag("ai_task_${task.name.lowercase()}")
                    )
                }
            }
        }

        item {
            SectionCard {
                Text(uiState.selectedTask.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(modifier = Modifier.height(8.dp))

                // Preset chips
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    presets.forEach { (name, prompt) ->
                        AssistChip(
                            onClick = { onSelectPreset(name, prompt) },
                            label = { Text(name) }
                        )
                    }
                }

                if (uiState.selectedTask == AiTaskType.MESSAGE_DRAFTING) {
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = uiState.targetHandle,
                        onValueChange = onUpdateTargetHandle,
                        label = { Text("Target handle (e.g., @creator)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = uiState.promptInput,
                    onValueChange = onUpdatePrompt,
                    label = { Text("Instructions / custom prompt") },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth().testTag("ai_prompt_input")
                )

                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = onRunTask,
                    enabled = !uiState.isLoading,
                    modifier = Modifier.fillMaxWidth().testTag("ai_run_button")
                ) {
                    if (uiState.isLoading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Running ${uiState.selectedTask.label}...")
                    } else {
                        Icon(Icons.Outlined.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Run ${uiState.selectedTask.label}")
                    }
                }
            }
        }

        // Token & error feedback
        item {
            AnimatedVisibility(visible = uiState.lastError.isNotBlank()) {
                CautionBanner(
                    title = "AI Request Failed (${uiState.lastProviderLabel.ifBlank { activeProviderName }})",
                    body = uiState.lastError,
                    isDanger = true
                )
            }
        }

        item {
            AnimatedVisibility(visible = uiState.lastOutput.isNotBlank() && uiState.selectedTask != AiTaskType.MESSAGE_DRAFTING) {
                SectionCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            if (uiState.usedFallback) "${uiState.lastProviderLabel} (fallback)" else uiState.lastProviderLabel,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            "${uiState.lastTokens} tok · ${uiState.lastLatencyMs}ms",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(uiState.lastOutput, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }

        // Draft review & approval cards
        item {
            Text("Draft Approval Queue (${drafts.size})", style = MaterialTheme.typography.titleMedium)
        }

        if (drafts.isEmpty()) {
            item {
                EmptyStateView(
                    icon = Icons.Outlined.AutoAwesome,
                    title = "No drafts yet",
                    message = "Generate personalized drafts above. Nothing is ever sent without your explicit edit and approval."
                )
            }
        } else {
            items(drafts, key = { it.id }) { draft ->
                DraftApprovalCard(
                    draft = draft,
                    healthyColor = sem.healthy,
                    healthyBg = sem.healthyContainer,
                    warningColor = sem.warning,
                    warningBg = sem.warningContainer,
                    dangerColor = sem.danger,
                    dangerBg = sem.dangerContainer,
                    onApprove = { body -> onApproveDraft(draft, body) },
                    onReject = { onRejectDraft(draft) },
                    onDelete = { onDeleteDraft(draft.id) }
                )
            }
        }
    }
}

@Composable
private fun DraftApprovalCard(
    draft: AiDraftEntity,
    healthyColor: androidx.compose.ui.graphics.Color,
    healthyBg: androidx.compose.ui.graphics.Color,
    warningColor: androidx.compose.ui.graphics.Color,
    warningBg: androidx.compose.ui.graphics.Color,
    dangerColor: androidx.compose.ui.graphics.Color,
    dangerBg: androidx.compose.ui.graphics.Color,
    onApprove: (String) -> Unit,
    onReject: () -> Unit,
    onDelete: () -> Unit
) {
    var editableBody by remember(draft.id, draft.draftBody) { mutableStateOf(draft.draftBody) }
    val statusEnum = runCatching { DraftApprovalStatus.valueOf(draft.approvalStatus) }
        .getOrDefault(DraftApprovalStatus.PENDING_REVIEW)

    val (fg, bg) = when (statusEnum) {
        DraftApprovalStatus.APPROVED, DraftApprovalStatus.SENT -> healthyColor to healthyBg
        DraftApprovalStatus.PENDING_REVIEW -> warningColor to warningBg
        DraftApprovalStatus.REJECTED -> dangerColor to dangerBg
    }

    SectionCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(draft.targetHandle, style = MonoMetricStyle)
                Text(
                    "${draft.provider} · ${draft.model} · ${draft.tokenCount} tok",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            StatusPill(label = statusEnum.label, dotColor = fg, containerColor = bg)
        }
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(
            value = editableBody,
            onValueChange = { editableBody = it },
            minLines = 2,
            maxLines = 6,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onApprove(editableBody) }) {
                    Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Approve")
                }
                OutlinedButton(onClick = onReject) {
                    Icon(Icons.Outlined.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Reject")
                }
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Outlined.Delete, contentDescription = "Delete draft", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
            }
        }
    }
}
