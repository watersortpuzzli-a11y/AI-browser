package com.example.ui.components

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.domain.VisionMode
import com.example.ui.theme.LocalSemanticColors
import com.example.ui.theme.MonoBodyStyle
import com.example.ui.theme.MonoMetricStyle
import com.example.ui.viewmodel.BrowserAgentUiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserAgentPanel(
    state: BrowserAgentUiState,
    hasConfiguredKey: Boolean,
    activeProviderName: String,
    onDismiss: () -> Unit,
    onUpdateGoal: (String) -> Unit,
    onRunGoal: (overrideGoal: String?) -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onSetConfirmEach: (Boolean) -> Unit,
    onSetOpenWeb: (Boolean) -> Unit,
    onSetAdShield: (Boolean) -> Unit,
    onSetVisionMode: (VisionMode) -> Unit,
    onSetMaxSteps: (Int) -> Unit,
    onSetBrowserEngine: (BrowserEngineType) -> Unit,
    onApproveStep: () -> Unit,
    onSkipStep: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val sem = LocalSemanticColors.current

    // Zero-permission Android system voice recognition launcher
    val speechLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val matches = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val spoken = matches?.firstOrNull()?.trim().orEmpty()
            if (spoken.isNotEmpty()) {
                onUpdateGoal(spoken)
            }
        }
    }

    val quickPrompts = listOf(
        "Summarize this page",
        "List top HTTPS links",
        "Search Wikipedia for AI and summarize",
        "Scroll down and extract headings"
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Outlined.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Column {
                        Text("Visual AI Browser Lab", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "${state.browserEngine.shortName} · $activeProviderName · ${state.totalTokensUsed} tok",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Outlined.Close, contentDescription = "Close agent panel")
                }
            }

            if (!hasConfiguredKey) {
                CautionBanner(
                    title = "Add a BYOK API Key First",
                    body = "Enter your Gemini, OpenAI-compatible, or Anthropic API key in Settings to let the AI agent observe and control the browser.",
                    action = {
                        Button(onClick = onOpenSettings) {
                            Icon(Icons.Outlined.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Open Key Settings")
                        }
                    }
                )
            }

            // Quick experiment chips
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                quickPrompts.forEach { preset ->
                    AssistChip(
                        onClick = { onUpdateGoal(preset) },
                        label = { Text(preset) }
                    )
                }
            }

            // Voice + text goal input
            OutlinedTextField(
                value = state.goalInput,
                onValueChange = onUpdateGoal,
                label = { Text("Tell the AI what to do in the browser (any language)") },
                minLines = 2,
                maxLines = 4,
                trailingIcon = {
                    IconButton(
                        onClick = {
                            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak your browser task")
                            }
                            runCatching { speechLauncher.launch(intent) }
                        },
                        modifier = Modifier.testTag("agent_voice_button")
                    ) {
                        Icon(
                            Icons.Outlined.Mic,
                            contentDescription = "Speak task",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth().testTag("agent_goal_input")
            )

            // Controls row (Run auto-collapses sheet so user watches live browser!)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.isRunning) {
                    if (state.isPaused) {
                        Button(
                            onClick = {
                                onResume()
                                onDismiss()
                            },
                            modifier = Modifier.weight(1f).testTag("agent_resume_button")
                        ) {
                            Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Resume Live View")
                        }
                    } else {
                        OutlinedButton(
                            onClick = onPause,
                            modifier = Modifier.weight(1f).testTag("agent_pause_button")
                        ) {
                            Icon(Icons.Outlined.Pause, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Pause")
                        }
                    }
                    Button(
                        onClick = onStop,
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.testTag("agent_stop_button")
                    ) {
                        Icon(Icons.Outlined.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Stop")
                    }
                } else {
                    Button(
                        onClick = {
                            onRunGoal(null)
                            if (state.goalInput.isNotBlank()) onDismiss()
                        },
                        modifier = Modifier.weight(1f).testTag("agent_run_button")
                    ) {
                        Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Run Live in Browser")
                    }
                }
            }

            // Status strip
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = state.statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (state.isRunning) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                if (state.isRunning && !state.isPaused) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                }
            }

            // Brain & Vision options
            SectionCard {
                Text("Vision Perception (Quota-Saver)", style = MaterialTheme.typography.titleSmall)
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    VisionMode.entries.forEach { mode ->
                        FilterChip(
                            selected = state.visionMode == mode,
                            onClick = { onSetVisionMode(mode) },
                            label = { Text(mode.label) },
                            modifier = Modifier.testTag("agent_vision_chip_${mode.id}")
                        )
                    }
                }
                Text(
                    text = state.visionMode.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Ad & Popup Shield", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Blocks third-party ad/tracker domains (${state.blockedTrackersCount} blocked)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = state.adShieldEnabled,
                        onCheckedChange = onSetAdShield,
                        modifier = Modifier.testTag("agent_ad_shield_switch")
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Open Web Mode (HTTPS)", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Allows browsing any public HTTPS website",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = state.openWebExperimentEnabled,
                        onCheckedChange = onSetOpenWeb,
                        modifier = Modifier.testTag("agent_open_web_switch")
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Confirm Each Action", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Pause before clicking, typing, or navigating",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = state.confirmEachAction,
                        onCheckedChange = onSetConfirmEach,
                        modifier = Modifier.testTag("agent_confirm_switch")
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Max steps:", style = MaterialTheme.typography.bodySmall)
                    listOf(4, 8, 12).forEach { count ->
                        FilterChip(
                            selected = state.maxSteps == count,
                            onClick = { onSetMaxSteps(count) },
                            label = { Text("$count") }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text("On-Device Engine", style = MaterialTheme.typography.titleSmall)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    BrowserEngineType.entries.forEach { engine ->
                        FilterChip(
                            selected = state.browserEngine == engine,
                            onClick = { onSetBrowserEngine(engine) },
                            label = { Text(engine.displayName) },
                            modifier = Modifier.testTag("agent_engine_chip_${engine.id}")
                        )
                    }
                }
            }

            // Pending step approval card
            AnimatedVisibility(visible = state.pendingDecision != null) {
                val pending = state.pendingDecision
                if (pending != null) {
                    CautionBanner(
                        title = "Approve Next Action: ${pending.action.name}",
                        body = pending.thought.ifBlank { "Agent proposes ${pending.action.name}" },
                        action = {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = onApproveStep) {
                                    Icon(Icons.Outlined.Check, null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Approve")
                                }
                                OutlinedButton(onClick = onSkipStep) {
                                    Icon(Icons.Outlined.SkipNext, null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Skip")
                                }
                            }
                        }
                    )
                }
            }

            // Error banner
            AnimatedVisibility(visible = state.lastError.isNotBlank()) {
                CautionBanner(title = "Agent Error", body = state.lastError, isDanger = true)
            }

            // Final summary card
            AnimatedVisibility(visible = state.finalSummary.isNotBlank()) {
                SectionCard {
                    Text("Final Result", style = MaterialTheme.typography.titleSmall, color = sem.healthy)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(state.finalSummary, style = MaterialTheme.typography.bodyMedium)
                }
            }

            // Live step trace
            if (state.steps.isNotEmpty()) {
                Text("Step Trace (${state.steps.size})", style = MaterialTheme.typography.titleSmall)
                state.steps.forEach { step ->
                    SectionCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val visionTag = if (step.usedVision) " · Vision" else ""
                            Text(
                                "Step ${step.stepNumber} · ${step.actionLabel}$visionTag",
                                style = MonoMetricStyle,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text("${step.tokens} tok · ${step.latencyMs}ms", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (step.thought.isNotBlank()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(step.thought, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(step.resultSummary, style = MonoBodyStyle)
                    }
                }
            }
        }
    }
}
