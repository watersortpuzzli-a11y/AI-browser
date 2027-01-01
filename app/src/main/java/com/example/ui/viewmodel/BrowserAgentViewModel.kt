package com.example.ui.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.BrowserStorage
import com.example.data.repository.SessionFlowRepository
import com.example.domain.AgentActionType
import com.example.domain.AgentDecision
import com.example.domain.AgentStepLog
import com.example.domain.AiGateway
import com.example.domain.BookmarkEntry
import com.example.domain.BrowserAgentParser
import com.example.domain.BrowserTabModel
import com.example.domain.HistoryEntry
import com.example.domain.LivePointerTarget
import com.example.domain.OriginValidator
import com.example.domain.PendingDownloadRequest
import com.example.domain.SessionManager
import com.example.domain.VisionMode
import com.example.ui.components.BrowserEngineController
import com.example.ui.components.BrowserEngineType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

data class BrowserAgentUiState(
    val tabs: List<BrowserTabModel> = listOf(
        BrowserTabModel(id = "tab_initial", title = "Home", url = "https://www.tiktok.com/", isHome = true)
    ),
    val activeTabId: String = "tab_initial",
    val recentlyClosedTab: BrowserTabModel? = null,
    val bookmarks: List<BookmarkEntry> = emptyList(),
    val history: List<HistoryEntry> = emptyList(),
    val openWebExperimentEnabled: Boolean = true,
    val desktopModeEnabled: Boolean = false,
    val browserEngine: BrowserEngineType = BrowserEngineType.GECKOVIEW,
    val adShieldEnabled: Boolean = true,
    val blockedTrackersCount: Int = 0,
    val visionMode: VisionMode = VisionMode.AUTO_QUOTA_SAVER,
    val bottomOmniboxEnabled: Boolean = false,
    val readerModeEnabled: Boolean = false,
    val forceDarkEnabled: Boolean = false,
    // Agent loop state
    val goalInput: String = "",
    val confirmEachAction: Boolean = false,
    val maxSteps: Int = 8,
    val isRunning: Boolean = false,
    val isPaused: Boolean = false,
    val currentStep: Int = 0,
    val statusText: String = "Ready — speak or type a task to watch the AI operate live.",
    val steps: List<AgentStepLog> = emptyList(),
    val totalTokensUsed: Int = 0,
    val finalSummary: String = "",
    val showLiveResultCard: Boolean = false,
    val lastError: String = "",
    val humanHandoverReason: String? = null,
    val livePointer: LivePointerTarget? = null,
    val pendingDecision: AgentDecision? = null,
    val pendingDownload: PendingDownloadRequest? = null
) {
    val activeTab: BrowserTabModel
        get() = tabs.firstOrNull { it.id == activeTabId } ?: tabs.first()
}

class BrowserAgentViewModel(
    private val aiGateway: AiGateway,
    private val storage: BrowserStorage,
    private val repository: SessionFlowRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        BrowserAgentUiState(
            bookmarks = storage.loadBookmarks(),
            history = storage.loadHistory(),
            openWebExperimentEnabled = storage.isOpenWebExperimentEnabled(),
            desktopModeEnabled = storage.isDesktopModeEnabled(),
            browserEngine = BrowserEngineType.fromId(storage.getBrowserEngineId()),
            adShieldEnabled = storage.isAdShieldEnabled(),
            visionMode = VisionMode.fromId(storage.getVisionModeId()),
            bottomOmniboxEnabled = storage.isBottomOmniboxEnabled()
        )
    )
    val uiState: StateFlow<BrowserAgentUiState> = _uiState.asStateFlow()

    private var agentJob: Job? = null
    private var approvalDeferred: CompletableDeferred<Boolean>? = null
    private var resumeDeferred: CompletableDeferred<Unit>? = null

    // === Tab Management ===
    fun openNewTab(
        url: String = "https://www.google.com/",
        isHome: Boolean = true,
        title: String = "New Tab",
        isPrivate: Boolean = false
    ): BrowserTabModel {
        val tab = BrowserTabModel(
            id = "tab_${UUID.randomUUID().toString().take(8)}",
            title = if (isHome) (if (isPrivate) "Private" else "Home") else title,
            url = url,
            isHome = isHome,
            isPrivate = isPrivate
        )
        _uiState.update { it.copy(tabs = it.tabs + tab, activeTabId = tab.id) }
        return tab
    }

    fun switchTab(tabId: String) {
        _uiState.update { state ->
            if (state.tabs.any { it.id == tabId }) state.copy(activeTabId = tabId) else state
        }
    }

    fun togglePinTab(tabId: String) {
        _uiState.update { state ->
            state.copy(
                tabs = state.tabs.map { tab ->
                    if (tab.id == tabId) tab.copy(isPinned = !tab.isPinned) else tab
                }
            )
        }
    }

    fun closeTab(tabId: String) {
        _uiState.update { state ->
            val target = state.tabs.firstOrNull { it.id == tabId }
            if (target?.isPinned == true) return@update state
            val remaining = state.tabs.filterNot { it.id == tabId }
            if (remaining.isEmpty()) {
                val fresh = BrowserTabModel(
                    id = "tab_home_${UUID.randomUUID().toString().take(6)}",
                    title = "Home",
                    url = "https://www.tiktok.com/",
                    isHome = true
                )
                state.copy(
                    tabs = listOf(fresh),
                    activeTabId = fresh.id,
                    recentlyClosedTab = target
                )
            } else {
                val nextActive = if (state.activeTabId == tabId) remaining.last().id else state.activeTabId
                state.copy(
                    tabs = remaining,
                    activeTabId = nextActive,
                    recentlyClosedTab = target
                )
            }
        }
    }

    fun restoreLastClosedTab() {
        _uiState.update { state ->
            val closed = state.recentlyClosedTab ?: return@update state
            if (state.tabs.any { it.id == closed.id }) {
                state.copy(recentlyClosedTab = null, activeTabId = closed.id)
            } else {
                state.copy(
                    tabs = state.tabs + closed,
                    activeTabId = closed.id,
                    recentlyClosedTab = null
                )
            }
        }
    }

    fun setActiveTabBrowserState(
        isHome: Boolean,
        url: String? = null,
        title: String? = null,
        platformKey: String? = null
    ) {
        _uiState.update { state ->
            state.copy(
                tabs = state.tabs.map { tab ->
                    if (tab.id == state.activeTabId) {
                        tab.copy(
                            isHome = isHome,
                            url = url ?: tab.url,
                            title = if (isHome) (if (tab.isPrivate) "Private" else "Home")
                            else (title?.take(42)?.ifBlank { tab.title } ?: tab.title),
                            platformKey = platformKey ?: tab.platformKey
                        )
                    } else tab
                }
            )
        }
    }

    fun recordPageVisit(url: String, title: String?) {
        if (!OriginValidator.isPublicHttpsUrl(url)) return
        val cleanTitle = title?.trim()?.take(60).orEmpty().ifEmpty {
            OriginValidator.extractHttpsHost(url) ?: url
        }
        setActiveTabBrowserState(isHome = false, url = url, title = cleanTitle)
        _uiState.update { state ->
            if (state.activeTab.isPrivate) return@update state
            val deduped = (listOf(HistoryEntry(cleanTitle, url)) + state.history.filterNot { it.url == url }).take(100)
            storage.saveHistory(deduped)
            state.copy(history = deduped)
        }
    }

    // === Bookmarks, History & Browser Settings ===
    fun toggleBookmark(url: String, title: String) {
        if (!OriginValidator.isPublicHttpsUrl(url)) return
        _uiState.update { state ->
            val exists = state.bookmarks.any { it.url == url }
            val updated = if (exists) {
                state.bookmarks.filterNot { it.url == url }
            } else {
                listOf(BookmarkEntry(title.ifBlank { OriginValidator.extractHttpsHost(url) ?: url }.take(40), url)) + state.bookmarks
            }
            storage.saveBookmarks(updated)
            state.copy(bookmarks = updated)
        }
    }

    fun clearHistory() {
        storage.clearHistory()
        _uiState.update { it.copy(history = emptyList()) }
    }

    fun setOpenWebExperiment(enabled: Boolean) {
        storage.setOpenWebExperimentEnabled(enabled)
        _uiState.update { it.copy(openWebExperimentEnabled = enabled) }
    }

    fun setDesktopMode(enabled: Boolean) {
        storage.setDesktopModeEnabled(enabled)
        _uiState.update { it.copy(desktopModeEnabled = enabled) }
    }

    fun setBrowserEngine(engine: BrowserEngineType) {
        storage.setBrowserEngineId(engine.id)
        _uiState.update { it.copy(browserEngine = engine) }
    }

    fun setAdShieldEnabled(enabled: Boolean) {
        storage.setAdShieldEnabled(enabled)
        _uiState.update { it.copy(adShieldEnabled = enabled) }
    }

    fun incrementTrackerBlocked() {
        _uiState.update { it.copy(blockedTrackersCount = it.blockedTrackersCount + 1) }
    }

    fun setVisionMode(mode: VisionMode) {
        storage.setVisionModeId(mode.id)
        _uiState.update { it.copy(visionMode = mode) }
    }

    fun setBottomOmniboxEnabled(enabled: Boolean) {
        storage.setBottomOmniboxEnabled(enabled)
        _uiState.update { it.copy(bottomOmniboxEnabled = enabled) }
    }

    fun setVisualModes(readerMode: Boolean, forceDark: Boolean) {
        _uiState.update { it.copy(readerModeEnabled = readerMode, forceDarkEnabled = forceDark) }
    }

    // === Agent Controls ===
    fun updateGoal(value: String) {
        _uiState.update { it.copy(goalInput = value) }
    }

    fun setConfirmEachAction(enabled: Boolean) {
        _uiState.update { it.copy(confirmEachAction = enabled) }
    }

    fun setMaxSteps(steps: Int) {
        _uiState.update { it.copy(maxSteps = steps.coerceIn(3, 12)) }
    }

    fun approvePendingDecision() {
        approvalDeferred?.complete(true)
        _uiState.update { it.copy(pendingDecision = null) }
    }

    fun skipPendingDecision() {
        approvalDeferred?.complete(false)
        _uiState.update { it.copy(pendingDecision = null) }
    }

    fun pauseAgent(reason: String? = null) {
        if (!_uiState.value.isRunning) return
        if (resumeDeferred == null || resumeDeferred?.isCompleted == true) {
            resumeDeferred = CompletableDeferred()
        }
        _uiState.update {
            it.copy(
                isPaused = true,
                livePointer = null,
                humanHandoverReason = reason,
                statusText = reason ?: "Paused — you have manual control. Tap Resume when ready."
            )
        }
    }

    fun resumeAgent() {
        _uiState.update {
            it.copy(
                isPaused = false,
                humanHandoverReason = null,
                statusText = "Resuming live AI execution..."
            )
        }
        resumeDeferred?.complete(Unit)
        resumeDeferred = null
    }

    fun dismissFinalSummaryCard() {
        _uiState.update { it.copy(showLiveResultCard = false) }
    }

    fun requestDownload(req: PendingDownloadRequest) {
        _uiState.update { it.copy(pendingDownload = req) }
    }

    fun dismissDownload() {
        _uiState.update { it.copy(pendingDownload = null) }
    }

    fun stopAgent() {
        approvalDeferred?.complete(false)
        resumeDeferred?.complete(Unit)
        resumeDeferred = null
        agentJob?.cancel()
        agentJob = null
        _uiState.update {
            it.copy(
                isRunning = false,
                isPaused = false,
                pendingDecision = null,
                humanHandoverReason = null,
                livePointer = null,
                statusText = "Stopped by user."
            )
        }
    }

    fun runAgentGoal(
        browserController: BrowserEngineController,
        ensureBrowserVisible: (targetUrl: String) -> Unit,
        overrideGoal: String? = null
    ) {
        val goal = (overrideGoal ?: _uiState.value.goalInput).trim()
        if (goal.isEmpty()) {
            _uiState.update { it.copy(lastError = "Enter or speak a task first.") }
            return
        }
        if (_uiState.value.isRunning) return

        _uiState.update {
            it.copy(
                goalInput = goal,
                isRunning = true,
                isPaused = false,
                currentStep = 0,
                steps = emptyList(),
                finalSummary = "",
                showLiveResultCard = false,
                lastError = "",
                humanHandoverReason = null,
                livePointer = null,
                pendingDecision = null,
                statusText = "Starting Visual AI browser agent..."
            )
        }

        agentJob?.cancel()
        agentJob = viewModelScope.launch {
            val maxSteps = _uiState.value.maxSteps
            val transcript = mutableListOf<String>()
            var lastStepHadWeakOutcome = false

            try {
                for (step in 1..maxSteps) {
                    if (_uiState.value.isPaused) {
                        val waitGate = resumeDeferred ?: CompletableDeferred<Unit>().also { resumeDeferred = it }
                        waitGate.await()
                    }

                    _uiState.update {
                        it.copy(
                            currentStep = step,
                            livePointer = null,
                            statusText = "Step $step/$maxSteps · Reading current page..."
                        )
                    }

                    val snapshot = if (browserController.isAttached) {
                        browserController.capturePageSnapshot()
                    } else null

                    // Automatic Human-in-the-Loop Handover if CAPTCHA or security checkpoint appears
                    if (snapshot != null && SessionManager.isChallengeUrl(snapshot.url)) {
                        pauseAgent("Verification challenge detected on page. Complete it manually, then tap Resume.")
                        val waitGate = resumeDeferred ?: CompletableDeferred<Unit>().also { resumeDeferred = it }
                        waitGate.await()
                    }

                    val shouldAttachScreenshot = when (_uiState.value.visionMode) {
                        VisionMode.ALWAYS_ON -> browserController.isAttached && snapshot?.url?.startsWith("https://") == true
                        VisionMode.DOM_ONLY -> false
                        VisionMode.AUTO_QUOTA_SAVER -> {
                            browserController.isAttached &&
                                snapshot?.url?.startsWith("https://") == true &&
                                (step == 1 || snapshot.elements.size < 6 || lastStepHadWeakOutcome)
                        }
                    }

                    val screenshotBase64 = if (shouldAttachScreenshot) {
                        _uiState.update { it.copy(statusText = "Step $step/$maxSteps · Capturing visual view...") }
                        browserController.captureScreenshotBase64()
                    } else null

                    val contextPrompt = buildString {
                        appendLine("USER GOAL: $goal")
                        appendLine("STEP: $step of $maxSteps")
                        appendLine("OPEN WEB MODE: ${_uiState.value.openWebExperimentEnabled}")
                        appendLine("VISUAL SNAPSHOT ATTACHED: ${screenshotBase64 != null}")
                        if (transcript.isNotEmpty()) {
                            appendLine("PREVIOUS ACTIONS:")
                            transcript.takeLast(6).forEach { appendLine("- $it") }
                        }
                        if (snapshot != null && snapshot.url.startsWith("https://")) {
                            appendLine("CURRENT PAGE SNAPSHOT:")
                            appendLine(snapshot.toPromptSummary())
                        } else {
                            appendLine("CURRENT PAGE SNAPSHOT: On Home launcher (no web page open yet). Start with SEARCH or NAVIGATE to a public HTTPS URL.")
                        }
                    }

                    _uiState.update {
                        it.copy(
                            statusText = if (screenshotBase64 != null) {
                                "Step $step/$maxSteps · Thinking with Vision + DOM..."
                            } else {
                                "Step $step/$maxSteps · Thinking (Quota-Saver DOM)..."
                            }
                        )
                    }

                    val aiResult = aiGateway.complete(
                        systemPrompt = BrowserAgentParser.AGENT_SYSTEM_PROMPT,
                        userPrompt = contextPrompt,
                        imageBase64 = screenshotBase64
                    )

                    if (!aiResult.isSuccess) {
                        _uiState.update {
                            it.copy(
                                isRunning = false,
                                isPaused = false,
                                livePointer = null,
                                lastError = aiResult.errorMessage,
                                statusText = "Stopped — ${aiResult.errorMessage}"
                            )
                        }
                        break
                    }

                    val decision = BrowserAgentParser.parseDecision(aiResult.text)
                    if (decision == null) {
                        _uiState.update {
                            it.copy(
                                isRunning = false,
                                isPaused = false,
                                livePointer = null,
                                finalSummary = aiResult.text,
                                showLiveResultCard = true,
                                totalTokensUsed = it.totalTokensUsed + aiResult.tokenCount,
                                statusText = "Completed with AI answer.",
                                steps = it.steps + AgentStepLog(
                                    stepNumber = step,
                                    thought = "Model returned direct answer",
                                    actionLabel = "DONE",
                                    resultSummary = aiResult.text.take(160),
                                    tokens = aiResult.tokenCount,
                                    latencyMs = aiResult.latencyMs,
                                    usedVision = screenshotBase64 != null
                                )
                            )
                        }
                        break
                    }

                    val actionLabel = formatActionLabel(decision)

                    if (_uiState.value.confirmEachAction && decision.action != AgentActionType.DONE) {
                        val deferred = CompletableDeferred<Boolean>()
                        approvalDeferred = deferred
                        _uiState.update {
                            it.copy(
                                pendingDecision = decision,
                                statusText = decision.thought.ifBlank { "Approve: $actionLabel" }
                            )
                        }
                        val approved = deferred.await()
                        approvalDeferred = null
                        if (!approved) {
                            _uiState.update {
                                it.copy(
                                    totalTokensUsed = it.totalTokensUsed + aiResult.tokenCount,
                                    steps = it.steps + AgentStepLog(
                                        stepNumber = step,
                                        thought = decision.thought,
                                        actionLabel = actionLabel,
                                        resultSummary = "Skipped by user",
                                        tokens = aiResult.tokenCount,
                                        latencyMs = aiResult.latencyMs,
                                        usedVision = screenshotBase64 != null
                                    )
                                )
                            }
                            transcript.add("$actionLabel -> skipped by user")
                            continue
                        }
                    }

                    // Show friendly live caption + glowing pointer before executing
                    val targetElement = decision.elementIndex?.let { idx ->
                        snapshot?.elements?.firstOrNull { it.index == idx }
                    }
                    val pointerTarget = when (decision.action) {
                        AgentActionType.CLICK -> targetElement?.takeIf { it.xPct in 0..1000 && it.yPct in 0..1000 }?.let {
                            LivePointerTarget(
                                xPct = it.xPct / 1000f,
                                yPct = it.yPct / 1000f,
                                label = "Tap: ${it.label.take(20).ifBlank { "#${it.index}" }}"
                            )
                        }
                        AgentActionType.CLICK_AT -> {
                            val x = decision.xPct ?: 500
                            val y = decision.yPct ?: 500
                            LivePointerTarget(
                                xPct = x / 1000f,
                                yPct = y / 1000f,
                                label = "Tap ($x, $y)"
                            )
                        }
                        AgentActionType.TYPE -> targetElement?.takeIf { it.xPct in 0..1000 && it.yPct in 0..1000 }?.let {
                            LivePointerTarget(
                                xPct = it.xPct / 1000f,
                                yPct = it.yPct / 1000f,
                                label = "Typing...",
                                isTyping = true
                            )
                        }
                        else -> null
                    }
                    _uiState.update {
                        it.copy(
                            livePointer = pointerTarget,
                            statusText = decision.thought.takeIf { t -> t.isNotBlank() } ?: "Step $step/$maxSteps · $actionLabel"
                        )
                    }

                    val executionOutcome = when (decision.action) {
                        AgentActionType.DONE -> {
                            val finalText = decision.summary.ifBlank { decision.thought }
                            _uiState.update {
                                it.copy(
                                    isRunning = false,
                                    isPaused = false,
                                    livePointer = null,
                                    finalSummary = finalText,
                                    showLiveResultCard = true,
                                    totalTokensUsed = it.totalTokensUsed + aiResult.tokenCount,
                                    statusText = "Completed in $step step(s).",
                                    steps = it.steps + AgentStepLog(
                                        stepNumber = step,
                                        thought = decision.thought,
                                        actionLabel = "DONE",
                                        resultSummary = finalText.ifBlank { "Finished" },
                                        tokens = aiResult.tokenCount,
                                        latencyMs = aiResult.latencyMs,
                                        usedVision = screenshotBase64 != null
                                    )
                                )
                            }
                            repository.logAudit(
                                platformKey = _uiState.value.activeTab.platformKey,
                                mode = "AI_AGENT",
                                targetId = aiResult.modelUsed,
                                statusCode = 200,
                                delayUsedMs = aiResult.latencyMs,
                                outcome = "AGENT_DONE",
                                stopReason = "steps=$step"
                            )
                            return@launch
                        }

                        AgentActionType.NAVIGATE -> {
                            val target = normalizeHttpsUrl(decision.url)
                            if (target == null || !browserController.isAllowed(target)) {
                                "Blocked URL (only allowed public HTTPS URLs)."
                            } else {
                                ensureBrowserVisible(target)
                                delay(350L)
                                browserController.loadAllowedUrl(target)
                                delay(2200L)
                                "Opened $target"
                            }
                        }

                        AgentActionType.SEARCH -> {
                            val q = decision.query.ifBlank { goal }
                            val searchUrl = "https://www.google.com/search?q=${Uri.encode(q)}"
                            ensureBrowserVisible(searchUrl)
                            delay(350L)
                            browserController.loadAllowedUrl(searchUrl)
                            delay(2200L)
                            "Searched Google for \"$q\""
                        }

                        AgentActionType.CLICK -> {
                            val idx = decision.elementIndex ?: -1
                            if (idx <= 0) "Missing elementIndex."
                            else {
                                val res = browserController.clickElement(idx)
                                delay(1700L)
                                res
                            }
                        }

                        AgentActionType.CLICK_AT -> {
                            val x = decision.xPct ?: -1
                            val y = decision.yPct ?: -1
                            if (x !in 0..1000 || y !in 0..1000) "Missing valid xPct/yPct coordinates."
                            else {
                                val res = browserController.clickAt(x, y)
                                delay(1700L)
                                res
                            }
                        }

                        AgentActionType.TYPE -> {
                            val idx = decision.elementIndex ?: -1
                            if (idx <= 0) "Missing elementIndex."
                            else {
                                val res = browserController.typeIntoElement(idx, decision.text, decision.submit)
                                delay(if (decision.submit) 2100L else 600L)
                                res
                            }
                        }

                        AgentActionType.PRESS_KEY -> {
                            val k = decision.key.ifBlank { "Enter" }
                            val res = browserController.pressKey(k)
                            delay(1100L)
                            res
                        }

                        AgentActionType.SCROLL -> {
                            val res = browserController.scrollPage(decision.direction)
                            delay(750L)
                            res
                        }

                        AgentActionType.EXTRACT_LINKS -> {
                            val links = browserController.extractLinksSummary()
                            transcript.add("LINKS:\n${links.take(900)}")
                            "Extracted links (${links.lines().size} lines)"
                        }

                        AgentActionType.BACK -> {
                            val ok = browserController.goBack()
                            delay(1000L)
                            if (ok) "Navigated back." else "No history to go back."
                        }

                        AgentActionType.WAIT -> {
                            delay(decision.waitSeconds * 1000L)
                            "Waited ${decision.waitSeconds}s for page load."
                        }

                        AgentActionType.DOWNLOAD -> {
                            if (OriginValidator.isPublicHttpsUrl(decision.url)) {
                                _uiState.update {
                                    it.copy(
                                        pendingDownload = PendingDownloadRequest(
                                            url = decision.url,
                                            filename = decision.filename.ifBlank { guessFileNameFromUrl(decision.url) },
                                            source = "ai_agent"
                                        )
                                    )
                                }
                                "Requested user approval to download ${decision.filename.ifBlank { "file" }}"
                            } else {
                                "Blocked non-HTTPS download URL."
                            }
                        }
                    }

                    lastStepHadWeakOutcome = executionOutcome.contains("not found", ignoreCase = true) ||
                        executionOutcome.contains("unavailable", ignoreCase = true) ||
                        executionOutcome.contains("Blocked", ignoreCase = true)

                    if (executionOutcome.contains("Password field detected", ignoreCase = true) ||
                        executionOutcome.contains("refused to auto-type into password", ignoreCase = true)
                    ) {
                        pauseAgent("Sign-in field requires your manual input. Enter credentials on screen, then tap Resume.")
                    }

                    transcript.add("$actionLabel -> $executionOutcome")
                    _uiState.update {
                        it.copy(
                            livePointer = null,
                            totalTokensUsed = it.totalTokensUsed + aiResult.tokenCount,
                            steps = it.steps + AgentStepLog(
                                stepNumber = step,
                                thought = decision.thought,
                                actionLabel = actionLabel,
                                resultSummary = executionOutcome,
                                tokens = aiResult.tokenCount,
                                latencyMs = aiResult.latencyMs,
                                usedVision = screenshotBase64 != null,
                                isError = lastStepHadWeakOutcome
                            )
                        )
                    }
                }

                _uiState.update {
                    if (it.isRunning) {
                        it.copy(
                            isRunning = false,
                            isPaused = false,
                            livePointer = null,
                            statusText = "Reached step limit ($maxSteps). Review or continue with a follow-up goal."
                        )
                    } else it
                }
            } catch (ex: Exception) {
                if (ex is kotlinx.coroutines.CancellationException) throw ex
                _uiState.update {
                    it.copy(
                        isRunning = false,
                        isPaused = false,
                        livePointer = null,
                        lastError = ex.message ?: "Agent interrupted.",
                        statusText = "Agent stopped due to an error."
                    )
                }
            }
        }
    }

    private fun normalizeHttpsUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val withScheme = if (trimmed.startsWith("https://", true) || trimmed.startsWith("http://", true)) {
            trimmed
        } else "https://$trimmed"
        return withScheme.takeIf { OriginValidator.isPublicHttpsUrl(it) }
    }

    private fun guessFileNameFromUrl(url: String): String =
        url.substringAfterLast('/').substringBefore('?').take(60).ifBlank { "download" }

    private fun formatActionLabel(d: AgentDecision): String = when (d.action) {
        AgentActionType.NAVIGATE -> "NAVIGATE ${d.url.take(40)}"
        AgentActionType.SEARCH -> "SEARCH \"${d.query.take(36)}\""
        AgentActionType.CLICK -> "CLICK [${d.elementIndex ?: "?"}]"
        AgentActionType.CLICK_AT -> "TAP (${d.xPct ?: "?"}, ${d.yPct ?: "?"})"
        AgentActionType.TYPE -> "TYPE [${d.elementIndex ?: "?"}]"
        AgentActionType.PRESS_KEY -> "KEY ${d.key.ifBlank { "Enter" }}"
        AgentActionType.SCROLL -> "SCROLL ${d.direction}"
        AgentActionType.EXTRACT_LINKS -> "EXTRACT_LINKS"
        AgentActionType.BACK -> "BACK"
        AgentActionType.WAIT -> "WAIT ${d.waitSeconds}s"
        AgentActionType.DOWNLOAD -> "DOWNLOAD ${d.filename.ifBlank { "file" }}"
        AgentActionType.DONE -> "DONE"
    }

    override fun onCleared() {
        agentJob?.cancel()
        super.onCleared()
    }

    class Factory(
        private val aiGateway: AiGateway,
        private val storage: BrowserStorage,
        private val repository: SessionFlowRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            BrowserAgentViewModel(aiGateway, storage, repository) as T
    }
}
