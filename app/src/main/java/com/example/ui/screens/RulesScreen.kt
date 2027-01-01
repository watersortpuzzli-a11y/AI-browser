package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.local.SessionFlowDatabase
import com.example.data.local.WhitelistEntryEntity
import com.example.data.local.WorkflowRuleEntity
import com.example.data.model.WorkflowMode
import com.example.domain.ActionModules
import com.example.domain.QueueEngine
import com.example.ui.components.CautionBanner
import com.example.ui.components.MonoMetricTile
import com.example.ui.components.SectionCard
import com.example.ui.theme.MonoMetricStyle

@Composable
fun RulesScreen(
    selectedMode: WorkflowMode,
    rules: List<WorkflowRuleEntity>,
    whitelist: List<WhitelistEntryEntity>,
    activePlatformKey: String,
    onSelectMode: (WorkflowMode) -> Unit,
    onSaveRule: (WorkflowRuleEntity) -> Unit,
    onAddWhitelist: (handle: String, reason: String) -> Unit,
    onRemoveWhitelist: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val persistedRule = rules.firstOrNull { it.mode == selectedMode.name }
        ?: remember(selectedMode) { SessionFlowDatabase.defaultRules().first { it.mode == selectedMode.name } }

    var batchSize by remember(selectedMode) { mutableFloatStateOf(persistedRule.batchSize.toFloat()) }
    var minJitter by remember(selectedMode) { mutableFloatStateOf(persistedRule.minJitterSec.toFloat()) }
    var maxJitter by remember(selectedMode) { mutableFloatStateOf(persistedRule.maxJitterSec.toFloat()) }
    var dailyCap by remember(selectedMode) { mutableFloatStateOf(persistedRule.dailyCap.toFloat()) }
    var breakerLimit by remember(selectedMode) { mutableFloatStateOf(persistedRule.circuitBreakerLimit.toFloat()) }
    var overrideAck by remember(selectedMode) { mutableStateOf(persistedRule.overrideAcknowledged) }

    var newHandle by remember { mutableStateOf("") }
    var newReason by remember { mutableStateOf("") }

    LaunchedEffect(persistedRule) {
        batchSize = persistedRule.batchSize.toFloat()
        minJitter = persistedRule.minJitterSec.toFloat()
        maxJitter = persistedRule.maxJitterSec.toFloat()
        dailyCap = persistedRule.dailyCap.toFloat()
        breakerLimit = persistedRule.circuitBreakerLimit.toFloat()
        overrideAck = persistedRule.overrideAcknowledged
    }

    val draftRule = persistedRule.copy(
        batchSize = batchSize.toInt(),
        minJitterSec = minJitter.toInt().coerceAtMost(maxJitter.toInt()),
        maxJitterSec = maxJitter.toInt().coerceAtLeast(minJitter.toInt()),
        dailyCap = dailyCap.toInt(),
        circuitBreakerLimit = breakerLimit.toInt(),
        overrideAcknowledged = overrideAck
    )
    val needsOverrideWarning = QueueEngine.requiresOverrideWarning(selectedMode, draftRule)
    val runnerProfile = ActionModules.runnerFor(selectedMode).profileSummary()
    val platformWhitelist = whitelist.filter { it.platformKey == activePlatformKey || it.platformKey == "*" }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            modifier = Modifier.widthIn(max = 600.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Mode & Rule Configurator", style = MaterialTheme.typography.headlineSmall)
            Text(
                "Tune conservative quotas, randomized jitter, circuit-breaker limits, and protected whitelist handles.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            // Mode selector chips
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                WorkflowMode.entries.forEach { mode ->
                    FilterChip(
                        selected = mode == selectedMode,
                        onClick = { onSelectMode(mode) },
                        label = { Text(mode.shortLabel) },
                        modifier = Modifier.testTag("rule_mode_${mode.name.lowercase()}")
                    )
                }
            }

            // Risk profile summary
            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Outlined.Shield, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    Text(selectedMode.riskProfile.label, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(runnerProfile, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(modifier = Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MonoMetricTile("Today", "${persistedRule.dailyCompletedCount}/${draftRule.dailyCap}", Modifier.weight(1f))
                    MonoMetricTile("Jitter", "${draftRule.minJitterSec}–${draftRule.maxJitterSec}s", Modifier.weight(1f))
                    MonoMetricTile("Breaker", "${draftRule.circuitBreakerLimit} err", Modifier.weight(1f))
                }
            }

            // Override caution banner
            AnimatedVisibility(visible = needsOverrideWarning) {
                CautionBanner(
                    title = "Above Safe Default Thresholds",
                    body = "Recommended limits for ${selectedMode.shortLabel}: daily cap <= ${selectedMode.safeMaxDailyCap}, min jitter >= ${selectedMode.safeMinDelaySec}s, circuit breaker <= 5 errors.",
                    action = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = overrideAck,
                                onCheckedChange = { overrideAck = it }
                            )
                            Text("I understand the increased account-restriction risk", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                )
            }

            // Sliders card
            SectionCard {
                Text("Rate & Quota Guardrails", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(12.dp))

                LabeledSlider("Batch Size", "${batchSize.toInt()} items", batchSize, 1f..50f) { batchSize = it }
                LabeledSlider("Daily Cap", "${dailyCap.toInt()} / day", dailyCap, 5f..120f) { dailyCap = it }
                LabeledSlider("Min Jitter Delay", "${minJitter.toInt()} sec", minJitter, 3f..90f) {
                    minJitter = it
                    if (maxJitter < it) maxJitter = it
                }
                LabeledSlider("Max Jitter Delay", "${maxJitter.toInt()} sec", maxJitter, 5f..180f) {
                    maxJitter = it
                    if (minJitter > it) minJitter = it
                }
                LabeledSlider("Circuit Breaker Limit", "${breakerLimit.toInt()} consecutive blocks", breakerLimit, 1f..10f) {
                    breakerLimit = it
                }

                Spacer(modifier = Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { onSaveRule(draftRule) },
                        enabled = !needsOverrideWarning || overrideAck,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("save_rules_button")
                    ) {
                        Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Save Rules")
                    }
                    OutlinedButton(
                        onClick = {
                            batchSize = selectedMode.defaultBatchSize.toFloat()
                            minJitter = selectedMode.defaultMinJitterSec.toFloat()
                            maxJitter = selectedMode.defaultMaxJitterSec.toFloat()
                            dailyCap = selectedMode.defaultDailyCap.toFloat()
                            breakerLimit = selectedMode.defaultCircuitBreakerLimit.toFloat()
                            overrideAck = false
                        }
                    ) {
                        Icon(Icons.Outlined.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Safe Defaults")
                    }
                }
            }

            // Whitelist manager
            SectionCard {
                Text("Protected Whitelist ($activePlatformKey)", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Whitelisted handles are automatically excluded during import and re-verified right before any step runs.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = newHandle,
                        onValueChange = { newHandle = it },
                        label = { Text("@handle") },
                        singleLine = true,
                        modifier = Modifier.weight(1f).testTag("whitelist_handle_input")
                    )
                    OutlinedTextField(
                        value = newReason,
                        onValueChange = { newReason = it },
                        label = { Text("Reason") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        if (newHandle.isNotBlank()) {
                            onAddWhitelist(newHandle, newReason)
                            newHandle = ""
                            newReason = ""
                        }
                    },
                    modifier = Modifier.testTag("add_whitelist_button")
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Protect Handle")
                }

                Spacer(modifier = Modifier.height(8.dp))
                if (platformWhitelist.isEmpty()) {
                    Text(
                        "No protected handles yet for this platform.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    platformWhitelist.forEachIndexed { idx, entry ->
                        if (idx > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("@${entry.normalizedHandle}", style = MonoMetricStyle)
                                Text(entry.reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton(onClick = { onRemoveWhitelist(entry.id) }) {
                                Icon(Icons.Outlined.Close, contentDescription = "Remove @${entry.normalizedHandle} from whitelist", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LabeledSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(valueText, style = MonoMetricStyle, color = MaterialTheme.colorScheme.primary)
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range
        )
    }
}
