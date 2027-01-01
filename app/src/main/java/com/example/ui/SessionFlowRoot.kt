package com.example.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.PlaylistPlay
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.security.SavedLoginVault
import com.example.ui.components.BrowserEngineType
import com.example.ui.components.DualEngineBrowserController
import com.example.ui.components.SessionHealthBadge
import com.example.ui.components.UpdateConfirmationDialog
import com.example.ui.screens.AiStudioScreen
import com.example.ui.screens.LogsScreen
import com.example.ui.screens.QueueScreen
import com.example.ui.screens.RulesScreen
import com.example.ui.screens.SessionHubScreen
import com.example.ui.screens.SettingsSheet
import com.example.ui.viewmodel.AiStudioViewModel
import com.example.ui.viewmodel.AppUiEvent
import com.example.ui.viewmodel.BrowserAgentViewModel
import com.example.ui.viewmodel.SessionFlowViewModel
import com.example.ui.viewmodel.UpdateViewModel

enum class AppDestination(
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val route: String
) {
    SESSION(R.string.nav_session, Icons.Filled.Language, Icons.Outlined.Language, "session"),
    RULES(R.string.nav_rules, Icons.Filled.Tune, Icons.Outlined.Tune, "rules"),
    QUEUE(R.string.nav_queue, Icons.Filled.PlaylistPlay, Icons.Outlined.PlaylistPlay, "queue"),
    AI(R.string.nav_ai, Icons.Filled.AutoAwesome, Icons.Outlined.AutoAwesome, "ai"),
    LOGS(R.string.nav_logs, Icons.Filled.ReceiptLong, Icons.Outlined.ReceiptLong, "logs")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionFlowRoot(
    mainViewModel: SessionFlowViewModel,
    aiViewModel: AiStudioViewModel,
    browserAgentViewModel: BrowserAgentViewModel,
    updateViewModel: UpdateViewModel,
    savedLoginVault: SavedLoginVault? = null
) {
    val sessionState by mainViewModel.sessionState.collectAsStateWithLifecycle()
    val origins by mainViewModel.platformOrigins.collectAsStateWithLifecycle()
    val rules by mainViewModel.workflowRules.collectAsStateWithLifecycle()
    val whitelist by mainViewModel.whitelistEntries.collectAsStateWithLifecycle()
    val queueItems by mainViewModel.queueItems.collectAsStateWithLifecycle()
    val logs by mainViewModel.auditLogs.collectAsStateWithLifecycle()
    val runnerState by mainViewModel.runnerState.collectAsStateWithLifecycle()
    val settingsState by mainViewModel.settingsState.collectAsStateWithLifecycle()

    val aiState by aiViewModel.uiState.collectAsStateWithLifecycle()
    val drafts by aiViewModel.drafts.collectAsStateWithLifecycle()
    val agentState by browserAgentViewModel.uiState.collectAsStateWithLifecycle()
    val updateState by updateViewModel.uiState.collectAsStateWithLifecycle()
    val savedLogins = savedLoginVault?.logins?.collectAsStateWithLifecycle()?.value.orEmpty()
    val savedGoogleAccounts = savedLoginVault?.googleAccounts?.collectAsStateWithLifecycle()?.value.orEmpty()

    var currentTab by remember { mutableStateOf(AppDestination.SESSION) }
    var showSettings by remember { mutableStateOf(false) }

    val snackbarHostState = remember { SnackbarHostState() }
    val browserController = remember {
        DualEngineBrowserController(initialEngine = agentState.browserEngine)
    }
    LaunchedEffect(agentState.browserEngine) {
        browserController.activeEngine = agentState.browserEngine
    }

    LaunchedEffect(Unit) {
        mainViewModel.events.collect { event ->
            when (event) {
                is AppUiEvent.ShowMessage -> snackbarHostState.showSnackbar(event.text)
                is AppUiEvent.ShowBlockedHost -> {
                    val result = snackbarHostState.showSnackbar(
                        message = event.message,
                        actionLabel = "Allow"
                    )
                    if (result == androidx.compose.material3.SnackbarResult.ActionPerformed) {
                        browserController.allowedHosts = browserController.allowedHosts + event.host
                        mainViewModel.allowBlockedHost(event.host, event.fullUrl)
                    }
                }
                AppUiEvent.JumpToSessionHub -> currentTab = AppDestination.SESSION
                AppUiEvent.ClearWebViewData -> browserController.clearSessionAndCache()
                is AppUiEvent.LoadUrlInBrowser -> browserController.loadAllowedUrl(event.url)
            }
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                if (currentTab != AppDestination.SESSION) {
                    TopAppBar(
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.surface,
                            titleContentColor = MaterialTheme.colorScheme.onSurface
                        ),
                        title = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = stringResource(R.string.app_name),
                                    style = MaterialTheme.typography.titleLarge
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                SessionHealthBadge(health = sessionState.health)
                            }
                        },
                        actions = {
                            IconButton(
                                onClick = { showSettings = true },
                                modifier = Modifier.testTag("top_settings_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Settings,
                                    contentDescription = stringResource(R.string.cd_settings)
                                )
                            }
                        }
                    )
                }
            },
            bottomBar = {
                if (!useRail) {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                        AppDestination.entries.forEach { dest ->
                            val selected = dest == currentTab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { currentTab = dest },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = stringResource(dest.labelRes)
                                    )
                                },
                                label = { Text(stringResource(dest.labelRes), maxLines = 1) },
                                modifier = Modifier.testTag("nav_${dest.route}")
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                        AppDestination.entries.forEach { dest ->
                            val selected = dest == currentTab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { currentTab = dest },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = stringResource(dest.labelRes)
                                    )
                                },
                                label = { Text(stringResource(dest.labelRes), maxLines = 1) },
                                modifier = Modifier.testTag("rail_${dest.route}")
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                    when (currentTab) {
                        AppDestination.SESSION -> SessionHubScreen(
                            sessionState = sessionState,
                            agentState = agentState,
                            agentViewModel = browserAgentViewModel,
                            origins = origins,
                            pendingQueueCount = queueItems.count { it.state == "PENDING" || it.state == "COOLDOWN" },
                            hasConfiguredAiKey = settingsState.configs[settingsState.activeProvider]?.hasKey == true,
                            activeProviderName = settingsState.activeProvider.displayName,
                            browserController = browserController,
                            onSelectPlatform = mainViewModel::selectPlatform,
                            onAddCustomOrigin = mainViewModel::addCustomOrigin,
                            onPauseAutomation = mainViewModel::pauseAutomationQuick,
                            onClearSession = mainViewModel::clearSessionAndCache,
                            onMarkVerified = mainViewModel::markSessionVerified,
                            onResolveChallenge = mainViewModel::resolveChallengeManually,
                            onExtractHandles = { raw ->
                                if (raw.isNotBlank()) {
                                    mainViewModel.importTargets(raw, "active_view")
                                    currentTab = AppDestination.QUEUE
                                }
                            },
                            onPageChanged = { url, title ->
                                mainViewModel.onPageNavigated(url, title)
                                browserAgentViewModel.recordPageVisit(url, title)
                            },
                            onHttpError = mainViewModel::onBrowserHttpError,
                            onBlockedNavigation = mainViewModel::onBlockedExternalNavigation,
                            onOpenAiTab = { currentTab = AppDestination.AI },
                            onOpenQueueTab = { currentTab = AppDestination.QUEUE },
                            onOpenSettings = { showSettings = true },
                            installedVersionName = updateState.installedVersionName,
                            installedVersionCode = updateState.installedVersionCode,
                            isCheckingUpdates = updateState.isChecking,
                            winningUpdate = updateState.summary?.winner,
                            onCheckUpdatesQuick = {
                                showSettings = true
                                updateViewModel.checkForUpdates()
                            },
                            onReviewWinningUpdate = {
                                updateState.summary?.winner?.let(updateViewModel::openCandidateDialog)
                            },
                            savedLoginVault = savedLoginVault,
                            savedGoogleAccounts = savedGoogleAccounts,
                            savedLoginsCount = savedLogins.size,
                            onGoogleAccountDetected = { email, displayName ->
                                savedLoginVault?.recordGoogleAccount(email, displayName)
                                if (sessionState.accountHint == "Not verified") {
                                    mainViewModel.markSessionVerified(email)
                                }
                            },
                            onRemoveGoogleAccount = { email ->
                                savedLoginVault?.removeGoogleAccount(email)
                            }
                        )

                        AppDestination.RULES -> RulesScreen(
                            selectedMode = runnerState.selectedMode,
                            rules = rules,
                            whitelist = whitelist,
                            activePlatformKey = sessionState.platformKey,
                            onSelectMode = mainViewModel::selectMode,
                            onSaveRule = mainViewModel::saveRule,
                            onAddWhitelist = mainViewModel::addWhitelist,
                            onRemoveWhitelist = mainViewModel::removeWhitelist
                        )

                        AppDestination.QUEUE -> QueueScreen(
                            runnerState = runnerState,
                            rules = rules,
                            queueItems = queueItems,
                            activePlatformKey = sessionState.platformKey,
                            onSelectMode = mainViewModel::selectMode,
                            onStartQueue = mainViewModel::startQueue,
                            onPauseQueue = { mainViewModel.pauseQueue() },
                            onStepOne = mainViewModel::stepOneItem,
                            onImportTargets = mainViewModel::importTargets,
                            onRetryItem = mainViewModel::retryQueueItem,
                            onSkipItem = mainViewModel::skipQueueItem,
                            onDeleteItem = mainViewModel::deleteQueueItem,
                            onClearCompleted = mainViewModel::clearCompletedQueueItems,
                            onJumpToSession = { currentTab = AppDestination.SESSION }
                        )

                        AppDestination.AI -> AiStudioScreen(
                            uiState = aiState,
                            drafts = drafts,
                            presetsByTask = aiViewModel.presetsByTask,
                            hasConfiguredKey = settingsState.configs[settingsState.activeProvider]?.hasKey == true,
                            activeProviderName = settingsState.activeProvider.displayName,
                            onSelectTask = aiViewModel::selectTask,
                            onSelectPreset = aiViewModel::selectPreset,
                            onUpdatePrompt = aiViewModel::updatePrompt,
                            onUpdateTargetHandle = aiViewModel::updateTargetHandle,
                            onRunTask = aiViewModel::runTask,
                            onApproveDraft = aiViewModel::approveDraft,
                            onRejectDraft = aiViewModel::rejectDraft,
                            onDeleteDraft = aiViewModel::deleteDraft,
                            onOpenSettings = { showSettings = true }
                        )

                        AppDestination.LOGS -> LogsScreen(
                            logs = logs,
                            onBuildExport = mainViewModel::buildSanitizedExport,
                            onWipeLogs = mainViewModel::wipeAllAuditLogs
                        )
                    }
                }
            }
        }
    }

    if (showSettings) {
        SettingsSheet(
            settingsState = settingsState,
            connectionTestMessage = aiState.connectionTestMessage,
            isTestingConnection = aiState.isTestingConnection,
            onDismiss = { showSettings = false },
            onSetActiveProvider = mainViewModel::setActiveProvider,
            onSetFallbackProvider = mainViewModel::setFallbackProvider,
            onSaveProvider = mainViewModel::saveProviderSettings,
            onDeleteKey = mainViewModel::deleteApiKey,
            onTestConnection = aiViewModel::testConnection,
            onSetThemeMode = mainViewModel::setThemeMode,
            activeBrowserEngine = agentState.browserEngine,
            onSetBrowserEngine = { engine ->
                browserController.activeEngine = engine
                browserAgentViewModel.setBrowserEngine(engine)
            },
            onClearTestMessage = aiViewModel::clearConnectionMessage,
            updateState = updateState,
            onCheckUpdates = updateViewModel::checkForUpdates,
            onQuickAddUpdateRepo = updateViewModel::quickAddRepository,
            onSaveUpdateSource = updateViewModel::saveSource,
            onToggleUpdateSourceEnabled = updateViewModel::toggleSourceEnabled,
            onRemoveUpdateSource = updateViewModel::removeSource,
            onDeleteUpdateSourceToken = updateViewModel::deleteSourceToken,
            onResetUpdateSources = updateViewModel::resetDefaultSources,
            onReviewWinningUpdate = {
                updateState.summary?.winner?.let(updateViewModel::openCandidateDialog)
            },
            savedGoogleAccounts = savedGoogleAccounts,
            savedLogins = savedLogins,
            onDeleteSavedLogin = { guid -> savedLoginVault?.deleteLogin(guid) },
            onRemoveGoogleAccount = { email -> savedLoginVault?.removeGoogleAccount(email) },
            onClearAllSavedLogins = { savedLoginVault?.clearAllLogins() }
        )
    }

    if (updateState.pendingCandidate != null) {
        UpdateConfirmationDialog(
            state = updateState,
            onDismiss = updateViewModel::dismissCandidateDialog,
            onDownloadAndVerify = updateViewModel::downloadAndVerifyWinner,
            onInstallVerified = updateViewModel::confirmInstallVerifiedApk
        )
    }
}
