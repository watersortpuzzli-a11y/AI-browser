package com.example.ui.components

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
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.SourceCheckStatus
import com.example.domain.UpdateSource
import com.example.ui.theme.LocalSemanticColors
import com.example.ui.theme.MonoBodyStyle
import com.example.ui.theme.MonoMetricStyle
import com.example.ui.viewmodel.UpdateUiState

@Composable
fun UpdateSourcesSection(
    state: UpdateUiState,
    onCheckUpdates: () -> Unit,
    onQuickAddRepo: (String) -> Unit,
    onSaveSource: (
        existingId: String?,
        rawInput: String,
        label: String,
        priority: Int,
        enabled: Boolean,
        newTokenInput: String
    ) -> String?,
    onToggleEnabled: (String, Boolean) -> Unit,
    onRemoveSource: (String) -> Unit,
    onDeleteToken: (UpdateSource) -> Unit,
    onResetDefaults: () -> Unit,
    onReviewWinner: () -> Unit
) {
    val sem = LocalSemanticColors.current
    var quickInput by remember { mutableStateOf("") }
    var editingSource by remember { mutableStateOf<UpdateSource?>(null) }
    var showEditDialog by remember { mutableStateOf(false) }

    SectionCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Trusted Update Repositories", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Installed: v${state.installedVersionName} (code ${state.installedVersionCode}) · Allowlist only · Highest wins",
                    style = MonoMetricStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(
                onClick = onResetDefaults,
                modifier = Modifier.testTag("updates_reset_defaults_button")
            ) {
                Icon(Icons.Outlined.RestartAlt, contentDescription = "Reset default allowlist")
            }
        }

        Spacer(modifier = Modifier.height(6.dp))
        Text(
            "Only repositories on this allowlist can deliver updates. Public GitHub repos require no API key or token.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(modifier = Modifier.height(8.dp))

        // Simple inline add bar (accepts full GitHub URL or owner/repo)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = quickInput,
                onValueChange = { quickInput = it },
                label = { Text("GitHub URL or owner/repo") },
                placeholder = { Text("watersortpuzzli-a11y/AI-browser") },
                singleLine = true,
                modifier = Modifier.weight(1f).testTag("quick_add_repo_input")
            )
            Button(
                onClick = {
                    val trimmed = quickInput.trim()
                    if (trimmed.isNotEmpty()) {
                        val valid = UpdateSource.parseInputToSlug(trimmed) != null
                        onQuickAddRepo(trimmed)
                        if (valid) quickInput = ""
                    }
                },
                modifier = Modifier.testTag("quick_add_repo_button")
            ) {
                Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Add")
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Button(
            onClick = onCheckUpdates,
            enabled = !state.isChecking,
            modifier = Modifier.fillMaxWidth().testTag("check_updates_button")
        ) {
            if (state.isChecking) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            } else {
                Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
            }
            Spacer(modifier = Modifier.width(6.dp))
            Text(if (state.isChecking) "Checking allowlisted repos..." else "Check Updates")
        }

        if (state.errorMessage.isNotBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                state.errorMessage,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        } else if (state.statusMessage.isNotBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                state.statusMessage,
                style = MaterialTheme.typography.bodySmall,
                color = if (state.summary?.winner != null) sem.healthy else MaterialTheme.colorScheme.primary
            )
        }

        val winner = state.summary?.winner
        if (winner != null) {
            Spacer(modifier = Modifier.height(8.dp))
            CautionBanner(
                title = "Winner: ${winner.source.fullName}",
                body = "v${winner.versionName} (code ${winner.versionCode}) — tap to verify applicationId, signature & install.",
                action = {
                    Button(
                        onClick = onReviewWinner,
                        modifier = Modifier.testTag("review_winning_update_button")
                    ) {
                        Icon(Icons.Outlined.SystemUpdate, null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Review & Install")
                    }
                }
            )
        }

        Spacer(modifier = Modifier.height(8.dp))
        val resultsById = state.summary?.results?.associateBy { it.source.id }.orEmpty()

        if (state.sources.isEmpty()) {
            Text(
                "Allowlist is empty — add a GitHub repo above or tap reset to restore defaults.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        state.sources.forEach { src ->
            val result = resultsById[src.id]
            val hasToken = src.tokenRef in state.maskedTokensByRef
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = src.fullName,
                        style = MonoMetricStyle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val metaText = buildString {
                        if (src.isDefault) append("Default · ")
                        else if (src.label.isNotBlank()) append("${src.label} · ")
                        append("P${src.priority} · ")
                        append(if (hasToken) "Private token" else "Public")
                    }
                    Text(
                        text = metaText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (result != null) {
                        val color = when (result.status) {
                            SourceCheckStatus.UPDATE_AVAILABLE -> sem.healthy
                            SourceCheckStatus.ERROR,
                            SourceCheckStatus.SKIPPED_NOT_ALLOWLISTED -> MaterialTheme.colorScheme.error
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        Text(
                            text = result.message,
                            style = MaterialTheme.typography.labelSmall,
                            color = color,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Switch(
                    checked = src.enabled,
                    onCheckedChange = { onToggleEnabled(src.id, it) }
                )
                IconButton(
                    onClick = {
                        editingSource = src
                        showEditDialog = true
                    }
                ) {
                    Icon(Icons.Outlined.Edit, contentDescription = "Edit repository", modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = { onRemoveSource(src.id) }) {
                    Icon(
                        Icons.Outlined.Delete,
                        contentDescription = "Remove repository",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }

    if (showEditDialog) {
        val existing = editingSource
        if (existing != null) {
            EditUpdateSourceDialog(
                existing = existing,
                maskedToken = state.maskedTokensByRef[existing.tokenRef],
                onDismiss = { showEditDialog = false },
                onDeleteToken = { onDeleteToken(existing) },
                onSave = { rawInput, label, priority, enabled, token ->
                    val err = onSaveSource(existing.id, rawInput, label, priority, enabled, token)
                    if (err == null) showEditDialog = false
                    err
                }
            )
        }
    }
}

@Composable
private fun EditUpdateSourceDialog(
    existing: UpdateSource,
    maskedToken: String?,
    onDismiss: () -> Unit,
    onDeleteToken: () -> Unit,
    onSave: (rawInput: String, label: String, priority: Int, enabled: Boolean, token: String) -> String?
) {
    var repoInput by remember(existing) { mutableStateOf(existing.fullName) }
    var label by remember(existing) { mutableStateOf(existing.label) }
    var priorityText by remember(existing) { mutableStateOf(existing.priority.toString()) }
    var enabled by remember(existing) { mutableStateOf(existing.enabled) }
    var showTokenField by remember { mutableStateOf(!maskedToken.isNullOrBlank()) }
    var tokenInput by remember(existing) { mutableStateOf("") }
    var showToken by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit Repository") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = repoInput,
                    onValueChange = { repoInput = it; errorMsg = null },
                    label = { Text("GitHub URL or owner/repo") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("update_repo_input")
                )
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Label (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = priorityText,
                    onValueChange = { priorityText = it.filter(Char::isDigit).take(3) },
                    label = { Text("Priority (tie-breaker, higher wins)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Enabled", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = enabled, onCheckedChange = { enabled = it })
                }

                if (!showTokenField) {
                    TextButton(onClick = { showTokenField = true }) {
                        Icon(Icons.Outlined.Key, null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Optional private-repo token")
                    }
                } else {
                    OutlinedTextField(
                        value = tokenInput,
                        onValueChange = { tokenInput = it },
                        label = { Text("Optional read-only token") },
                        placeholder = { Text(maskedToken ?: "Not needed for public repos") },
                        singleLine = true,
                        visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                        leadingIcon = { Icon(Icons.Outlined.Key, null, modifier = Modifier.size(18.dp)) },
                        trailingIcon = {
                            IconButton(onClick = { showToken = !showToken }) {
                                Icon(
                                    if (showToken) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    contentDescription = "Toggle token visibility"
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (!maskedToken.isNullOrBlank()) {
                        TextButton(onClick = onDeleteToken) {
                            Text("Remove saved token ($maskedToken)", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }

                if (!errorMsg.isNullOrBlank()) {
                    Text(errorMsg.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    errorMsg = onSave(
                        repoInput,
                        label,
                        priorityText.toIntOrNull() ?: 10,
                        enabled,
                        tokenInput
                    )
                },
                modifier = Modifier.testTag("save_update_source_button")
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun UpdateConfirmationDialog(
    state: UpdateUiState,
    onDismiss: () -> Unit,
    onDownloadAndVerify: () -> Unit,
    onInstallVerified: () -> Unit
) {
    val candidate = state.pendingCandidate ?: return
    val verified = state.verifiedApk
    val sem = LocalSemanticColors.current

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Update Available") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "Winning repository: ${candidate.source.fullName}" +
                        if (candidate.source.label.isNotBlank()) " (${candidate.source.label})" else "",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    "v${state.installedVersionName} (${state.installedVersionCode}) → v${candidate.versionName} (${candidate.versionCode})",
                    style = MonoMetricStyle
                )
                if (state.installedApplicationId.isNotBlank()) {
                    Text(
                        "Package ID: ${state.installedApplicationId}",
                        style = MonoBodyStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (candidate.hasMatchingPatch) {
                    val patchMb = candidate.patchSizeBytes / (1024f * 1024f)
                    val fullMb = candidate.apkSizeBytes / (1024f * 1024f)
                    Text(
                        text = "Delta Patch: ${"%.1f".format(patchMb)} MB" +
                            if (candidate.apkSizeBytes > 0L) " (instead of ${"%.1f".format(fullMb)} MB full APK)" else "",
                        style = MaterialTheme.typography.labelMedium,
                        color = sem.healthy
                    )
                } else if (candidate.apkSizeBytes > 0L) {
                    val mb = candidate.apkSizeBytes / (1024f * 1024f)
                    Text(
                        "Asset: ${candidate.apkAssetName} (${"%.1f".format(mb)} MB)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    "Application ID and signing key are verified before installing so Room data, Keystore secrets, and login state remain intact.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (candidate.releaseNotes.isNotBlank()) {
                    Text(
                        candidate.releaseNotes.take(400),
                        style = MonoBodyStyle,
                        maxLines = 6,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (state.isDownloading) {
                    LinearProgressIndicator(
                        progress = { state.downloadProgress / 100f },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        if (candidate.hasMatchingPatch) "Downloading delta patch & rebuilding APK… ${state.downloadProgress}%"
                        else "Downloading & verifying… ${state.downloadProgress}%",
                        style = MaterialTheme.typography.labelSmall
                    )
                }
                if (verified != null && verified.isSafeToInstall) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Outlined.CheckCircle, null, tint = sem.healthy, modifier = Modifier.size(18.dp))
                        Text(
                            if (verified.usedDeltaPatch) {
                                "Delta patch applied (${"%.1f".format(verified.downloadedBytes / (1024f * 1024f))} MB downloaded) · Key verified"
                            } else {
                                "Verified: ${verified.packageName} & signing key match"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = sem.healthy
                        )
                    }
                    Text(
                        "SHA-256: ${verified.sha256Hex.take(24)}…",
                        style = MonoBodyStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (state.errorMessage.isNotBlank()) {
                    Text(
                        state.errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            if (verified != null && verified.isSafeToInstall) {
                Button(
                    onClick = onInstallVerified,
                    modifier = Modifier.testTag("confirm_install_update_button")
                ) {
                    Icon(Icons.Outlined.VerifiedUser, null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Install Update")
                }
            } else {
                Button(
                    onClick = onDownloadAndVerify,
                    enabled = !state.isDownloading,
                    modifier = Modifier.testTag("download_verify_update_button")
                ) {
                    Icon(Icons.Outlined.Download, null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (state.isDownloading) "Verifying…" else "Download & Verify")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !state.isDownloading) { Text("Later") }
        }
    )
}
