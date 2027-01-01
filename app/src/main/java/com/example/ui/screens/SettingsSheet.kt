package com.example.ui.screens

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
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.NetworkCheck
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.AiProvider
import com.example.data.security.SavedBrowserLogin
import com.example.data.security.SavedGoogleAccount
import com.example.domain.UpdateSource
import com.example.ui.components.BrowserEngineType
import com.example.ui.components.SavedLoginsSection
import com.example.ui.components.SectionCard
import com.example.ui.components.UpdateSourcesSection
import com.example.ui.theme.MonoMetricStyle
import com.example.ui.theme.ThemeMode
import com.example.ui.viewmodel.SettingsUiState
import com.example.ui.viewmodel.UpdateUiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(
    settingsState: SettingsUiState,
    connectionTestMessage: String,
    isTestingConnection: Boolean,
    onDismiss: () -> Unit,
    onSetActiveProvider: (AiProvider) -> Unit,
    onSetFallbackProvider: (AiProvider?) -> Unit,
    onSaveProvider: (
        provider: AiProvider,
        apiKeyInput: String,
        model: String,
        baseUrl: String,
        timeoutSec: Int,
        maxTokens: Int
    ) -> Unit,
    onDeleteKey: (AiProvider) -> Unit,
    onTestConnection: (AiProvider) -> Unit,
    onSetThemeMode: (ThemeMode) -> Unit,
    activeBrowserEngine: BrowserEngineType,
    onSetBrowserEngine: (BrowserEngineType) -> Unit,
    onClearTestMessage: () -> Unit,
    updateState: UpdateUiState,
    onCheckUpdates: () -> Unit,
    onQuickAddUpdateRepo: (String) -> Unit,
    onSaveUpdateSource: (
        existingId: String?,
        rawInput: String,
        label: String,
        priority: Int,
        enabled: Boolean,
        newTokenInput: String
    ) -> String?,
    onToggleUpdateSourceEnabled: (String, Boolean) -> Unit,
    onRemoveUpdateSource: (String) -> Unit,
    onDeleteUpdateSourceToken: (UpdateSource) -> Unit,
    onResetUpdateSources: () -> Unit,
    onReviewWinningUpdate: () -> Unit,
    savedGoogleAccounts: List<SavedGoogleAccount> = emptyList(),
    savedLogins: List<SavedBrowserLogin> = emptyList(),
    onDeleteSavedLogin: (String) -> Unit = {},
    onRemoveGoogleAccount: (String) -> Unit = {},
    onClearAllSavedLogins: () -> Unit = {}
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var editingProvider by remember { mutableStateOf(settingsState.activeProvider) }
    val currentCfg = settingsState.configs[editingProvider]

    var apiKeyInput by remember(editingProvider) { mutableStateOf("") }
    var showKey by remember { mutableStateOf(false) }
    var modelInput by remember(editingProvider) { mutableStateOf(currentCfg?.model ?: editingProvider.defaultModel) }
    var baseUrlInput by remember(editingProvider) { mutableStateOf(currentCfg?.baseUrl ?: editingProvider.defaultBaseUrl) }
    var timeoutInput by remember(editingProvider) { mutableStateOf((currentCfg?.timeoutSec ?: 25).toString()) }
    var maxTokensInput by remember(editingProvider) { mutableStateOf((currentCfg?.maxTokens ?: 600).toString()) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(editingProvider, currentCfg) {
        modelInput = currentCfg?.model ?: editingProvider.defaultModel
        baseUrlInput = currentCfg?.baseUrl ?: editingProvider.defaultBaseUrl
        timeoutInput = (currentCfg?.timeoutSec ?: 25).toString()
        maxTokensInput = (currentCfg?.maxTokens ?: 600).toString()
        onClearTestMessage()
    }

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
                Column {
                    Text("Settings & App Updates", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Trusted updates · Keys encrypted with Keystore AES-256-GCM",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.cd_close_settings))
                }
            }

            // Multi-source GitHub Releases updater (allowlist only) — pinned near top for easy access
            UpdateSourcesSection(
                state = updateState,
                onCheckUpdates = onCheckUpdates,
                onQuickAddRepo = onQuickAddUpdateRepo,
                onSaveSource = onSaveUpdateSource,
                onToggleEnabled = onToggleUpdateSourceEnabled,
                onRemoveSource = onRemoveUpdateSource,
                onDeleteToken = onDeleteUpdateSourceToken,
                onResetDefaults = onResetUpdateSources,
                onReviewWinner = onReviewWinningUpdate
            )

            // Theme Mode selector
            SectionCard {
                Text("Appearance", style = MaterialTheme.typography.titleSmall)
                Spacer(modifier = Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settingsState.themeMode == mode,
                            onClick = { onSetThemeMode(mode) },
                            label = { Text(mode.label) }
                        )
                    }
                }
            }

            // On-Device Browser Engine selector
            SectionCard {
                Text("On-Device Browser Engine", style = MaterialTheme.typography.titleSmall)
                Text(
                    activeBrowserEngine.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    BrowserEngineType.entries.forEach { engine ->
                        FilterChip(
                            selected = activeBrowserEngine == engine,
                            onClick = { onSetBrowserEngine(engine) },
                            label = { Text(engine.displayName) },
                            modifier = Modifier.testTag("settings_engine_chip_${engine.id}")
                        )
                    }
                }
            }

            // Encrypted Browser Accounts & Saved Passwords
            SavedLoginsSection(
                googleAccounts = savedGoogleAccounts,
                savedLogins = savedLogins,
                onDeleteLogin = onDeleteSavedLogin,
                onRemoveGoogleAccount = onRemoveGoogleAccount,
                onClearAllLogins = onClearAllSavedLogins
            )

            // Provider tabs
            SectionCard {
                Text("AI Provider (Active: ${settingsState.activeProvider.displayName})", style = MaterialTheme.typography.titleSmall)
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AiProvider.entries.forEach { provider ->
                        val hasKey = settingsState.configs[provider]?.hasKey == true
                        FilterChip(
                            selected = editingProvider == provider,
                            onClick = {
                                editingProvider = provider
                                onSetActiveProvider(provider)
                            },
                            label = { Text(if (hasKey) "${provider.displayName} •" else provider.displayName) },
                            modifier = Modifier.testTag("provider_chip_${provider.name.lowercase()}")
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    "Stored key: ${currentCfg?.maskedKey ?: "Not set"}",
                    style = MonoMetricStyle,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.height(6.dp))

                OutlinedTextField(
                    value = apiKeyInput,
                    onValueChange = { apiKeyInput = it },
                    label = { Text("Enter new API key (blank keeps saved)") },
                    singleLine = true,
                    visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showKey = !showKey }) {
                            Icon(
                                if (showKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = stringResource(R.string.cd_toggle_key_visibility)
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("byok_key_input")
                )

                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = modelInput,
                    onValueChange = { modelInput = it },
                    label = { Text("Model ID") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    editingProvider.suggestedModels.forEach { preset ->
                        AssistChip(onClick = { modelInput = preset }, label = { Text(preset) })
                    }
                }

                OutlinedTextField(
                    value = baseUrlInput,
                    onValueChange = { baseUrlInput = it },
                    label = { Text("HTTPS Base URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = timeoutInput,
                        onValueChange = { timeoutInput = it.filter(Char::isDigit).take(3) },
                        label = { Text("Timeout (s)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = maxTokensInput,
                        onValueChange = { maxTokensInput = it.filter(Char::isDigit).take(4) },
                        label = { Text("Max Tokens") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            onSaveProvider(
                                editingProvider,
                                apiKeyInput,
                                modelInput,
                                baseUrlInput,
                                timeoutInput.toIntOrNull() ?: 25,
                                maxTokensInput.toIntOrNull() ?: 600
                            )
                            apiKeyInput = ""
                        },
                        modifier = Modifier.weight(1f).testTag("save_byok_button")
                    ) {
                        Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Save")
                    }
                    OutlinedButton(
                        onClick = { onTestConnection(editingProvider) },
                        enabled = !isTestingConnection,
                        modifier = Modifier.testTag("test_byok_button")
                    ) {
                        if (isTestingConnection) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Outlined.NetworkCheck, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Test")
                    }
                    if (currentCfg?.hasKey == true) {
                        IconButton(onClick = { showDeleteConfirm = true }) {
                            Icon(Icons.Outlined.Delete, contentDescription = "Delete API key", tint = MaterialTheme.colorScheme.error)
                        }
                    }
                }

                if (connectionTestMessage.isNotBlank()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        connectionTestMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            // Fallback provider selector
            SectionCard {
                Text("Fallback Provider (optional)", style = MaterialTheme.typography.titleSmall)
                Text(
                    "If the active provider fails, retry once using another configured BYOK provider.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = settingsState.fallbackProvider == null,
                        onClick = { onSetFallbackProvider(null) },
                        label = { Text("None") }
                    )
                    AiProvider.entries.filter { it != editingProvider }.forEach { provider ->
                        FilterChip(
                            selected = settingsState.fallbackProvider == provider,
                            onClick = { onSetFallbackProvider(provider) },
                            label = { Text(provider.displayName) }
                        )
                    }
                }
            }
        }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete ${editingProvider.displayName} Key?") },
            text = { Text("This immediately removes the encrypted key from Android Keystore storage.") },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirm = false
                        onDeleteKey(editingProvider)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("Delete Key") }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") }
            }
        )
    }
}
