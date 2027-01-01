package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.AuditLogEntity
import com.example.data.local.AuditSanitizer
import com.example.data.local.PlatformOriginEntity
import com.example.data.local.QueueItemEntity
import com.example.data.local.SessionFlowDatabase
import com.example.data.local.WhitelistEntryEntity
import com.example.data.local.WorkflowRuleEntity
import com.example.data.model.AiProvider
import com.example.data.model.QueueItemState
import com.example.data.model.SessionHealthState
import com.example.data.model.WorkflowMode
import com.example.data.repository.SessionFlowRepository
import com.example.data.security.KeystoreVault
import com.example.data.security.ProviderConfig
import com.example.domain.ActionModules
import com.example.domain.OriginValidator
import com.example.domain.QueueEngine
import com.example.domain.SessionManager
import com.example.domain.SessionUiState
import com.example.domain.TargetImportResult
import com.example.domain.TargetParser
import com.example.ui.theme.ThemeMode
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class QueueRunnerUiState(
    val selectedMode: WorkflowMode = WorkflowMode.UNFOLLOW,
    val isRunning: Boolean = false,
    val activeItemId: Long? = null,
    val activeHandle: String = "",
    val cooldownRemainingSec: Int = 0,
    val cooldownTotalSec: Int = 0,
    val consecutiveErrors: Int = 0,
    val circuitBreakerTrippedMessage: String? = null,
    val lastImportSummary: TargetImportResult? = null
)

data class SettingsUiState(
    val activeProvider: AiProvider = AiProvider.GEMINI,
    val fallbackProvider: AiProvider? = null,
    val configs: Map<AiProvider, ProviderConfig> = emptyMap(),
    val themeMode: ThemeMode = ThemeMode.SYSTEM
)

sealed interface AppUiEvent {
    data class ShowMessage(val text: String) : AppUiEvent
    data class ShowBlockedHost(val message: String, val host: String, val fullUrl: String) : AppUiEvent
    data object JumpToSessionHub : AppUiEvent
    data object ClearWebViewData : AppUiEvent
    data class LoadUrlInBrowser(val url: String) : AppUiEvent
}

class SessionFlowViewModel(
    private val repository: SessionFlowRepository,
    val vault: KeystoreVault,
    val sessionManager: SessionManager
) : ViewModel() {

    val sessionState: StateFlow<SessionUiState> = sessionManager.state

    val platformOrigins: StateFlow<List<PlatformOriginEntity>> = repository.platformOrigins
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SessionFlowDatabase.defaultOrigins)

    val workflowRules: StateFlow<List<WorkflowRuleEntity>> = repository.workflowRules
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val whitelistEntries: StateFlow<List<WhitelistEntryEntity>> = repository.whitelistEntries
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val queueItems: StateFlow<List<QueueItemEntity>> = repository.queueItems
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val auditLogs: StateFlow<List<AuditLogEntity>> = repository.auditLogs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _runnerState = MutableStateFlow(QueueRunnerUiState())
    val runnerState: StateFlow<QueueRunnerUiState> = _runnerState.asStateFlow()

    private val _settingsState = MutableStateFlow(loadSettingsSnapshot())
    val settingsState: StateFlow<SettingsUiState> = _settingsState.asStateFlow()

    private val _events = MutableSharedFlow<AppUiEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<AppUiEvent> = _events.asSharedFlow()

    private var runnerJob: Job? = null
    private var lastChallengeLogHost: String = ""
    private var lastChallengeLogMs: Long = 0L

    init {
        viewModelScope.launch {
            repository.ensureSeeded()
            val savedKey = vault.getActivePlatformKey()
            val origin = repository.getOrigin(savedKey) ?: SessionFlowDatabase.defaultOrigins.first()
            sessionManager.selectPlatform(origin.platformKey, origin.baseUrl, origin.displayName)
        }
    }

    private fun loadSettingsSnapshot(): SettingsUiState = SettingsUiState(
        activeProvider = vault.getActiveProvider(),
        fallbackProvider = vault.getFallbackProvider(),
        configs = AiProvider.entries.associateWith { vault.getProviderConfig(it) },
        themeMode = vault.getThemeMode()
    )

    fun refreshSettings() {
        _settingsState.value = loadSettingsSnapshot()
    }

    fun selectPlatform(origin: PlatformOriginEntity) {
        pauseQueue("Switched platform to ${origin.displayName}")
        sessionManager.selectPlatform(origin.platformKey, origin.baseUrl, origin.displayName)
        _events.tryEmit(AppUiEvent.LoadUrlInBrowser(origin.baseUrl))
        viewModelScope.launch {
            repository.logAudit(
                platformKey = origin.platformKey,
                mode = "SESSION",
                targetId = origin.platformKey,
                statusCode = 200,
                outcome = "SWITCHED_ORIGIN",
                stopReason = "Isolated allowlist set to ${origin.allowedHostsCsv}"
            )
        }
    }

    fun addCustomOrigin(label: String, rawUrl: String, onError: (String) -> Unit, onSuccess: (normalizedUrl: String) -> Unit) {
        val result = OriginValidator.validateCustomOriginInput(rawUrl, label)
        if (!result.isValid) {
            onError(result.error)
            return
        }
        val entity = PlatformOriginEntity(
            platformKey = result.platformKey,
            displayName = label.trim().ifEmpty { result.host.substringBefore('.') }.take(24),
            baseUrl = result.normalizedBaseUrl,
            allowedHostsCsv = result.host,
            isBuiltIn = false
        )
        viewModelScope.launch {
            repository.upsertCustomOrigin(entity)
            selectPlatform(entity)
            onSuccess(entity.baseUrl)
        }
    }

    fun removeCustomOrigin(platformKey: String) {
        viewModelScope.launch {
            repository.deleteCustomOrigin(platformKey)
            if (sessionState.value.platformKey == platformKey) {
                SessionFlowDatabase.defaultOrigins.firstOrNull()?.let { selectPlatform(it) }
            }
        }
    }

    fun onPageNavigated(url: String, title: String?) {
        sessionManager.onPageNavigated(url, title)
        val health = sessionManager.state.value.health
        // Only treat challenge URLs as blocking stops when a workflow queue is actively running.
        // Manual browsing and SSO sign-in flows inside the full browser must stay uninterrupted.
        if (health == SessionHealthState.CHALLENGE && _runnerState.value.isRunning) {
            pauseQueue("Verification challenge detected")
            val host = OriginValidator.extractHttpsHost(url) ?: "browser"
            val now = System.currentTimeMillis()
            if (host != lastChallengeLogHost || now - lastChallengeLogMs > 15_000L) {
                lastChallengeLogHost = host
                lastChallengeLogMs = now
                viewModelScope.launch {
                    repository.logAudit(
                        platformKey = sessionState.value.platformKey,
                        mode = "SESSION",
                        targetId = host,
                        statusCode = 0,
                        outcome = "CHALLENGE_PAUSED",
                        stopReason = "Verification page detected while queue was running"
                    )
                }
            }
        }
    }

    fun onBrowserHttpError(statusCode: Int, url: String) {
        if (statusCode != 401 && statusCode != 403 && statusCode != 429) return
        sessionManager.onHttpError(statusCode, url)
        pauseQueue("HTTP $statusCode detected in embedded browser")
        viewModelScope.launch {
            repository.logAudit(
                platformKey = sessionState.value.platformKey,
                mode = _runnerState.value.selectedMode.name,
                targetId = OriginValidator.extractHttpsHost(url) ?: "browser",
                statusCode = statusCode,
                outcome = "HTTP_STOP",
                stopReason = "Auto-paused on HTTP $statusCode"
            )
        }
    }

    fun onBlockedExternalNavigation(url: String) {
        val httpsHost = OriginValidator.extractHttpsHost(url)
        if (httpsHost != null) {
            _events.tryEmit(
                AppUiEvent.ShowBlockedHost(
                    message = "Blocked: $httpsHost",
                    host = httpsHost,
                    fullUrl = url
                )
            )
        } else {
            val label = OriginValidator.extractBlockedLabel(url)
            _events.tryEmit(
                AppUiEvent.ShowMessage("Stayed inside SessionFlow (skipped $label). Use web login options.")
            )
        }
    }

    fun allowBlockedHost(host: String, fullUrl: String) {
        val platformKey = sessionState.value.platformKey
        viewModelScope.launch {
            repository.allowHostForOrigin(platformKey, host)
            repository.logAudit(
                platformKey = platformKey,
                mode = "SESSION",
                targetId = host,
                statusCode = 200,
                outcome = "HOST_ALLOWED",
                stopReason = "Added by user from blocked prompt"
            )
            _events.tryEmit(AppUiEvent.LoadUrlInBrowser(fullUrl))
        }
    }

    fun markSessionVerified(accountHint: String) {
        sessionManager.markSessionVerified(accountHint)
        _events.tryEmit(AppUiEvent.ShowMessage("Session verified for $accountHint"))
        viewModelScope.launch {
            repository.logAudit(
                platformKey = sessionState.value.platformKey,
                mode = "SESSION",
                targetId = accountHint.ifBlank { "account" },
                statusCode = 200,
                outcome = "SESSION_VERIFIED"
            )
        }
    }

    fun resolveChallengeManually() {
        sessionManager.resolveChallengeManually()
        _runnerState.update { it.copy(consecutiveErrors = 0, circuitBreakerTrippedMessage = null) }
        _events.tryEmit(AppUiEvent.ShowMessage("Challenge cleared — review queue before resuming."))
    }

    fun pauseAutomationQuick() {
        pauseQueue("Quick pause from Session Hub")
        sessionManager.setAutomationPaused(true, "Automation paused safely.")
    }

    fun clearSessionAndCache() {
        pauseQueue("Session cleared by user")
        sessionManager.onSessionCleared()
        _events.tryEmit(AppUiEvent.ClearWebViewData)
        viewModelScope.launch {
            repository.logAudit(
                platformKey = sessionState.value.platformKey,
                mode = "SESSION",
                targetId = "cookie_jar",
                statusCode = 200,
                outcome = "SESSION_CLEARED",
                stopReason = "Cookies, WebView storage, and encrypted session metadata wiped"
            )
        }
    }

    fun selectMode(mode: WorkflowMode) {
        if (_runnerState.value.isRunning) pauseQueue("Switched workflow mode")
        _runnerState.update { it.copy(selectedMode = mode, circuitBreakerTrippedMessage = null) }
    }

    fun saveRule(rule: WorkflowRuleEntity) {
        viewModelScope.launch {
            repository.saveRule(rule)
            _events.tryEmit(AppUiEvent.ShowMessage("Saved ${rule.mode.replace('_', ' ')} rules"))
        }
    }

    fun addWhitelist(rawHandle: String, reason: String) {
        viewModelScope.launch {
            val added = repository.addWhitelistEntry(sessionState.value.platformKey, rawHandle, reason)
            _events.tryEmit(
                AppUiEvent.ShowMessage(
                    if (added) "Added handle to whitelist" else "Invalid or duplicate handle"
                )
            )
        }
    }

    fun removeWhitelist(id: Long) {
        viewModelScope.launch { repository.removeWhitelistEntry(id) }
    }

    fun importTargets(rawText: String, sourceLabel: String) {
        viewModelScope.launch {
            val platform = sessionState.value.platformKey
            val mode = _runnerState.value.selectedMode
            val existing = repository.getExistingQueueHandles(platform, mode)
            val whitelist = repository.getWhitelistSet(platform)
            val parsed = TargetParser.parseBatch(rawText, existing, whitelist)
            if (parsed.accepted.isNotEmpty()) {
                val entities = parsed.accepted.map {
                    QueueItemEntity(
                        platformKey = platform,
                        normalizedHandle = it.normalizedHandle,
                        displayHandle = it.displayHandle,
                        mode = mode.name,
                        state = QueueItemState.PENDING.name,
                        note = "Imported via $sourceLabel"
                    )
                }
                repository.insertQueueItems(entities)
            }
            _runnerState.update { it.copy(lastImportSummary = parsed) }
            repository.logAudit(
                platformKey = platform,
                mode = mode.name,
                targetId = sourceLabel,
                statusCode = 200,
                outcome = "IMPORTED_${parsed.accepted.size}",
                stopReason = "dup=${parsed.duplicateCount}, wl=${parsed.whitelistedCount}, invalid=${parsed.invalidCount}"
            )
            _events.tryEmit(
                AppUiEvent.ShowMessage(
                    "Added ${parsed.accepted.size} · Skipped ${parsed.duplicateCount} dup, ${parsed.whitelistedCount} whitelisted, ${parsed.invalidCount} invalid"
                )
            )
        }
    }

    fun startQueue() {
        if (_runnerState.value.isRunning) return
        val health = sessionState.value.health
        if (health == SessionHealthState.CHALLENGE || health == SessionHealthState.RATE_LIMITED) {
            _events.tryEmit(AppUiEvent.ShowMessage("Resolve the active browser challenge before starting."))
            _events.tryEmit(AppUiEvent.JumpToSessionHub)
            return
        }
        sessionManager.setAutomationPaused(false, "Queue running with conservative delays.")
        _runnerState.update { it.copy(isRunning = true, circuitBreakerTrippedMessage = null) }
        runnerJob?.cancel()
        runnerJob = viewModelScope.launch {
            var processedInBatch = 0
            while (_runnerState.value.isRunning) {
                val mode = _runnerState.value.selectedMode
                val rule = repository.getRule(mode)
                if (processedInBatch >= rule.batchSize) {
                    pauseQueue("Batch limit (${rule.batchSize}) completed")
                    _events.tryEmit(AppUiEvent.ShowMessage("Batch complete (${rule.batchSize} items). Review before starting next batch."))
                    break
                }
                val delayNextMs = executeSingleItemInternal() ?: break
                processedInBatch++
                if (!_runnerState.value.isRunning) break
                runCooldownCountdown(delayNextMs)
            }
        }
    }

    fun pauseQueue(reason: String = "Paused by user") {
        runnerJob?.cancel()
        runnerJob = null
        val wasRunning = _runnerState.value.isRunning
        _runnerState.update {
            it.copy(
                isRunning = false,
                activeItemId = null,
                cooldownRemainingSec = 0,
                cooldownTotalSec = 0
            )
        }
        if (wasRunning) {
            sessionManager.setAutomationPaused(true, reason)
            viewModelScope.launch {
                repository.logAudit(
                    platformKey = sessionState.value.platformKey,
                    mode = _runnerState.value.selectedMode.name,
                    targetId = "queue",
                    outcome = "PAUSED",
                    stopReason = reason
                )
            }
        }
    }

    fun stepOneItem() {
        if (_runnerState.value.isRunning) return
        viewModelScope.launch {
            executeSingleItemInternal()
        }
    }

    private suspend fun executeSingleItemInternal(): Long? {
        val mode = _runnerState.value.selectedMode
        val platform = sessionState.value.platformKey
        val rule = repository.getRule(mode)

        if (QueueEngine.isQuotaReached(rule)) {
            pauseQueue("Daily quota cap reached (${rule.dailyCompletedCount}/${rule.dailyCap})")
            _events.tryEmit(AppUiEvent.ShowMessage("Daily cap reached (${rule.dailyCap}). Resets tomorrow."))
            return null
        }

        val now = System.currentTimeMillis()
        val item = repository.findNextEligible(platform, mode, now)
        if (item == null) {
            pauseQueue("No eligible pending items left")
            _events.tryEmit(AppUiEvent.ShowMessage("No eligible ${mode.shortLabel} items ready to run."))
            return null
        }

        // Re-check whitelist dynamically right before running
        val whitelist = repository.getWhitelistSet(platform)
        if (item.normalizedHandle in whitelist) {
            repository.updateQueueItem(
                item.copy(
                    state = QueueItemState.SKIPPED.name,
                    lastStopReason = "Protected by whitelist",
                    updatedAtMs = now
                )
            )
            repository.logAudit(platform, mode.name, item.displayHandle, 200, 0L, "SKIPPED_WHITELIST", "Protected by whitelist")
            return 2_000L
        }

        _runnerState.update { it.copy(activeItemId = item.id, activeHandle = item.displayHandle) }
        repository.updateQueueItemState(item.id, QueueItemState.RUNNING.name)

        val session = sessionState.value
        val sessionActive = session.health == SessionHealthState.ACTIVE || session.accountHint != "Not verified"
        val challengeActive = session.health == SessionHealthState.CHALLENGE || session.health == SessionHealthState.RATE_LIMITED

        val runner = ActionModules.runnerFor(mode)
        val execResult = runner.evaluateStep(item, sessionActive, challengeActive)

        val transition = QueueEngine.evaluateTransition(
            item = item,
            rule = rule,
            statusCode = execResult.statusCode,
            isChallengeDetected = execResult.isChallengeDetected,
            currentConsecutiveErrors = _runnerState.value.consecutiveErrors,
            nowMs = System.currentTimeMillis()
        )

        repository.updateQueueItem(
            item.copy(
                state = transition.nextState.name,
                attemptCount = item.attemptCount + 1,
                nextEligibleAtMs = transition.nextEligibleAtMs,
                lastStatusCode = transition.statusCode,
                lastStopReason = transition.stopReason.ifEmpty { execResult.detailMessage },
                updatedAtMs = System.currentTimeMillis()
            )
        )

        if (transition.nextState == QueueItemState.DONE) {
            repository.incrementDailyCompleted(mode)
        }

        repository.logAudit(
            platformKey = platform,
            mode = mode.name,
            targetId = item.displayHandle,
            statusCode = transition.statusCode,
            delayUsedMs = transition.delayUsedMs,
            outcome = transition.nextState.name,
            stopReason = transition.stopReason.ifEmpty { execResult.detailMessage }
        )

        _runnerState.update {
            it.copy(
                activeItemId = null,
                consecutiveErrors = transition.newConsecutiveErrors,
                circuitBreakerTrippedMessage = if (transition.shouldTripBreaker) transition.stopReason else null
            )
        }

        if (transition.shouldTripBreaker || transition.isBlockOrChallenge) {
            sessionManager.triggerChallengeStop(transition.stopReason, transition.statusCode)
            pauseQueue(transition.stopReason)
            _events.tryEmit(AppUiEvent.ShowMessage(transition.stopReason))
            _events.tryEmit(AppUiEvent.JumpToSessionHub)
            return null
        }

        return transition.delayUsedMs
    }

    private suspend fun runCooldownCountdown(delayMs: Long) {
        // Keep UI responsive while showing live adaptive cooldown ticker
        val totalSec = ((delayMs + 999L) / 1000L).toInt().coerceAtLeast(1)
        _runnerState.update { it.copy(cooldownTotalSec = totalSec, cooldownRemainingSec = totalSec) }
        for (sec in totalSec downTo 1) {
            if (!_runnerState.value.isRunning) break
            _runnerState.update { it.copy(cooldownRemainingSec = sec) }
            delay(1000L)
        }
        _runnerState.update { it.copy(cooldownRemainingSec = 0, cooldownTotalSec = 0) }
    }

    fun retryQueueItem(item: QueueItemEntity) {
        viewModelScope.launch {
            repository.updateQueueItem(
                item.copy(
                    state = QueueItemState.PENDING.name,
                    nextEligibleAtMs = 0L,
                    lastStopReason = "",
                    updatedAtMs = System.currentTimeMillis()
                )
            )
        }
    }

    fun skipQueueItem(item: QueueItemEntity) {
        viewModelScope.launch {
            repository.updateQueueItem(
                item.copy(
                    state = QueueItemState.SKIPPED.name,
                    lastStopReason = "Skipped manually",
                    updatedAtMs = System.currentTimeMillis()
                )
            )
        }
    }

    fun deleteQueueItem(id: Long) {
        viewModelScope.launch { repository.deleteQueueItem(id) }
    }

    fun clearCompletedQueueItems() {
        viewModelScope.launch { repository.clearCompletedQueueItems() }
    }

    fun buildSanitizedExport(): String = AuditSanitizer.buildExportDocument(auditLogs.value)

    fun wipeAllAuditLogs() {
        viewModelScope.launch {
            repository.wipeAllAuditLogs()
            _events.tryEmit(AppUiEvent.ShowMessage("Audit logs and JSONL history wiped."))
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        vault.setThemeMode(mode)
        refreshSettings()
    }

    fun setActiveProvider(provider: AiProvider) {
        vault.setActiveProvider(provider)
        refreshSettings()
    }

    fun setFallbackProvider(provider: AiProvider?) {
        vault.setFallbackProvider(provider)
        refreshSettings()
    }

    fun saveProviderSettings(
        provider: AiProvider,
        apiKeyInput: String,
        model: String,
        baseUrl: String,
        timeoutSec: Int,
        maxTokens: Int
    ) {
        if (apiKeyInput.isNotBlank()) {
            vault.setApiKey(provider, apiKeyInput)
        }
        vault.setProviderConfig(provider, model, baseUrl, timeoutSec, maxTokens)
        refreshSettings()
        _events.tryEmit(AppUiEvent.ShowMessage("Saved ${provider.displayName} settings in Keystore vault."))
    }

    fun deleteApiKey(provider: AiProvider) {
        vault.deleteApiKey(provider)
        refreshSettings()
        _events.tryEmit(AppUiEvent.ShowMessage("Deleted ${provider.displayName} key from Keystore."))
    }

    override fun onCleared() {
        runnerJob?.cancel()
        super.onCleared()
    }

    class Factory(
        private val repository: SessionFlowRepository,
        private val vault: KeystoreVault,
        private val sessionManager: SessionManager
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            SessionFlowViewModel(repository, vault, sessionManager) as T
    }
}
