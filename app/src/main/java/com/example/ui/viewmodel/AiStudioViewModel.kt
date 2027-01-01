package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.AiDraftEntity
import com.example.data.model.AiProvider
import com.example.data.model.AiTaskType
import com.example.data.model.DraftApprovalStatus
import com.example.data.model.WorkflowMode
import com.example.data.repository.SessionFlowRepository
import com.example.domain.AiGateway
import com.example.domain.SessionManager
import com.example.domain.TargetParser
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AiStudioUiState(
    val selectedTask: AiTaskType = AiTaskType.MESSAGE_DRAFTING,
    val selectedPreset: String = "Warm Creator Intro",
    val targetHandle: String = "",
    val promptInput: String = "",
    val isLoading: Boolean = false,
    val lastOutput: String = "",
    val lastError: String = "",
    val lastProviderLabel: String = "",
    val lastModel: String = "",
    val lastTokens: Int = 0,
    val lastLatencyMs: Long = 0L,
    val usedFallback: Boolean = false,
    val connectionTestMessage: String = "",
    val isTestingConnection: Boolean = false
)

class AiStudioViewModel(
    private val repository: SessionFlowRepository,
    private val aiGateway: AiGateway,
    private val sessionManager: SessionManager
) : ViewModel() {

    val drafts: StateFlow<List<AiDraftEntity>> = repository.aiDrafts
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _uiState = MutableStateFlow(AiStudioUiState())
    val uiState: StateFlow<AiStudioUiState> = _uiState.asStateFlow()

    val presetsByTask: Map<AiTaskType, List<Pair<String, String>>> = mapOf(
        AiTaskType.MESSAGE_DRAFTING to listOf(
            "Warm Creator Intro" to "Draft a concise, friendly 2-sentence DM complimenting their recent short-form content and asking an open question. Avoid salesy phrases.",
            "Collab Follow-Up" to "Write a respectful collaboration follow-up note keeping it under 45 words and suggesting a low-friction next step.",
            "Community Reply" to "Compose a natural, helpful reply thanking them for commenting and inviting conversation without promotional links."
        ),
        AiTaskType.LIST_FILTERING to listOf(
            "Score Niche Fit" to "Evaluate the listed handles for creator/tech niche fit and mark inactive or brand-risk accounts. Return one line per handle: @handle | score(0-100) | category.",
            "Prioritize Replies" to "Rank accounts likely to engage genuinely from highest to lowest priority. Output @handle | score(0-100) | category."
        ),
        AiTaskType.WORKFLOW_ASSISTANT to listOf(
            "Safe Quota Tuning" to "Review my current queue settings and recent run metrics. Suggest conservative batch sizes, min/max jitter, and cooldown improvements.",
            "Run Summary" to "Summarize recent completed actions, error rates, and any patterns worth investigating in 4 concise bullets."
        ),
        AiTaskType.ERROR_DIAGNOSIS to listOf(
            "Explain 401/403/429" to "Analyze the recent audit log entries, explain why blocks or rate limits occurred in plain language, and give safe step-by-step recovery actions.",
            "Challenge Recovery" to "Provide a safe checklist to resolve a verification challenge and prevent repeat trips."
        )
    )

    fun selectTask(task: AiTaskType) {
        val firstPreset = presetsByTask[task]?.firstOrNull()
        _uiState.update {
            it.copy(
                selectedTask = task,
                selectedPreset = firstPreset?.first.orEmpty(),
                promptInput = firstPreset?.second.orEmpty(),
                lastError = ""
            )
        }
    }

    fun selectPreset(name: String, prompt: String) {
        _uiState.update { it.copy(selectedPreset = name, promptInput = prompt, lastError = "") }
    }

    fun updatePrompt(value: String) {
        _uiState.update { it.copy(promptInput = value) }
    }

    fun updateTargetHandle(value: String) {
        _uiState.update { it.copy(targetHandle = value) }
    }

    fun runTask() {
        val snapshot = _uiState.value
        val trimmedPrompt = snapshot.promptInput.trim()
        if (trimmedPrompt.isEmpty()) {
            _uiState.update { it.copy(lastError = "Enter instructions or select a preset first.") }
            return
        }
        _uiState.update { it.copy(isLoading = true, lastError = "", lastOutput = "") }

        viewModelScope.launch {
            val platform = sessionManager.state.value.platformKey
            val (systemPrompt, userPayload) = buildTaskContext(snapshot, platform)
            val result = aiGateway.complete(systemPrompt, userPayload)

            if (!result.isSuccess) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        lastError = result.errorMessage,
                        lastProviderLabel = result.providerUsed.displayName,
                        lastModel = result.modelUsed,
                        lastLatencyMs = result.latencyMs
                    )
                }
                repository.logAudit(platform, "AI_${snapshot.selectedTask.name}", result.modelUsed, null, result.latencyMs, "AI_ERROR", result.errorMessage)
                return@launch
            }

            if (snapshot.selectedTask == AiTaskType.MESSAGE_DRAFTING) {
                val safeHandle = TargetParser.normalizeHandle(snapshot.targetHandle)?.let { "@$it" } ?: "@general"
                repository.saveDraft(
                    AiDraftEntity(
                        platformKey = platform,
                        targetHandle = safeHandle,
                        provider = result.providerUsed.displayName,
                        model = result.modelUsed,
                        promptPreset = snapshot.selectedPreset.ifEmpty { "Custom" },
                        draftBody = result.text,
                        approvalStatus = DraftApprovalStatus.PENDING_REVIEW.name,
                        tokenCount = result.tokenCount,
                        latencyMs = result.latencyMs
                    )
                )
            } else if (snapshot.selectedTask == AiTaskType.LIST_FILTERING) {
                val parsedScores = parseAiScores(result.text)
                if (parsedScores.isNotEmpty()) {
                    repository.applyAiScores(platform, parsedScores)
                }
            }

            repository.logAudit(
                platformKey = platform,
                mode = "AI_${snapshot.selectedTask.name}",
                targetId = result.modelUsed,
                statusCode = 200,
                delayUsedMs = result.latencyMs,
                outcome = if (result.usedFallback) "AI_OK_FALLBACK" else "AI_OK",
                stopReason = "tokens=${result.tokenCount}"
            )

            _uiState.update {
                it.copy(
                    isLoading = false,
                    lastOutput = result.text,
                    lastError = "",
                    lastProviderLabel = result.providerUsed.displayName,
                    lastModel = result.modelUsed,
                    lastTokens = result.tokenCount,
                    lastLatencyMs = result.latencyMs,
                    usedFallback = result.usedFallback
                )
            }
        }
    }

    private suspend fun buildTaskContext(state: AiStudioUiState, platform: String): Pair<String, String> {
        return when (state.selectedTask) {
            AiTaskType.MESSAGE_DRAFTING -> {
                val system = "You are a careful social media writing assistant. Produce authentic, human, non-spammy drafts that require user review before sending. Never include tracking links or manipulative urgency."
                val target = state.targetHandle.ifBlank { "a creator in this niche" }
                system to "Platform: $platform\nTarget: $target\nTask: ${state.promptInput}"
            }
            AiTaskType.LIST_FILTERING -> {
                val whitelist = repository.getWhitelistSet(platform)
                val queued = repository.getRecentAuditSnapshot(20).map { it.targetId }.distinct().take(15)
                val system = "You score and categorize social handles cleanly. Always output lines formatted as: @handle | score(0-100) | short_category."
                val extra = "Platform: $platform\nWhitelist (exclude): ${whitelist.joinToString(", ")}\nRecent handles: ${queued.joinToString(", ")}"
                system to "$extra\nRules: ${state.promptInput}"
            }
            AiTaskType.WORKFLOW_ASSISTANT -> {
                val unfollow = repository.getRule(WorkflowMode.UNFOLLOW)
                val follow = repository.getRule(WorkflowMode.FOLLOW)
                val draft = repository.getRule(WorkflowMode.AI_DRAFT)
                val recent = repository.getRecentAuditSnapshot(15)
                val system = "You are a conservative social account safety advisor. Recommend lower caps and longer randomized delays when error rates rise."
                val metrics = """
                    Platform: $platform
                    Unfollow: batch=${unfollow.batchSize}, jitter=${unfollow.minJitterSec}-${unfollow.maxJitterSec}s, daily=${unfollow.dailyCompletedCount}/${unfollow.dailyCap}, breaker=${unfollow.circuitBreakerLimit}
                    Follow: batch=${follow.batchSize}, jitter=${follow.minJitterSec}-${follow.maxJitterSec}s, daily=${follow.dailyCompletedCount}/${follow.dailyCap}, breaker=${follow.circuitBreakerLimit}
                    AI Drafts: batch=${draft.batchSize}, jitter=${draft.minJitterSec}-${draft.maxJitterSec}s, daily=${draft.dailyCompletedCount}/${draft.dailyCap}
                    Recent Outcomes: ${recent.groupingBy { it.outcome }.eachCount()}
                """.trimIndent()
                system to "$metrics\nQuestion: ${state.promptInput}"
            }
            AiTaskType.ERROR_DIAGNOSIS -> {
                val logs = repository.getRecentAuditSnapshot(25).joinToString("\n") {
                    "${it.mode} | ${it.targetId} | status=${it.statusCode ?: "-"} | ${it.outcome} | ${it.stopReason}"
                }
                val system = "You diagnose sanitized social workflow logs in plain language. Never ask for cookies or passwords. Focus on safe cooldowns and manual browser resolution."
                system to "Sanitized recent logs:\n${logs.ifBlank { "(No logs yet)" }}\nRequest: ${state.promptInput}"
            }
        }
    }

    private fun parseAiScores(raw: String): Map<String, Pair<Int, String>> {
        val result = mutableMapOf<String, Pair<Int, String>>()
        val regex = Regex("@?([a-zA-Z0-9._-]{2,40})\\s*\\|\\s*(\\d{1,3})\\s*\\|\\s*([^|\\n]{1,32})")
        for (match in regex.findAll(raw)) {
            val handle = match.groupValues[1]
            val score = match.groupValues[2].toIntOrNull()?.coerceIn(0, 100) ?: continue
            val category = match.groupValues[3].trim()
            result[handle] = score to category
        }
        return result
    }

    fun approveDraft(draft: AiDraftEntity, editedBody: String) {
        viewModelScope.launch {
            repository.updateDraftBodyAndStatus(draft.id, editedBody.trim(), DraftApprovalStatus.APPROVED)
            repository.logAudit(draft.platformKey, "AI_DRAFT", draft.targetHandle, 200, 0L, "DRAFT_APPROVED", "Reviewed and approved by user")
        }
    }

    fun rejectDraft(draft: AiDraftEntity) {
        viewModelScope.launch {
            repository.updateDraftStatus(draft.id, DraftApprovalStatus.REJECTED)
        }
    }

    fun deleteDraft(id: Long) {
        viewModelScope.launch { repository.deleteDraft(id) }
    }

    fun testConnection(provider: AiProvider) {
        _uiState.update { it.copy(isTestingConnection = true, connectionTestMessage = "") }
        viewModelScope.launch {
            val result = aiGateway.testConnection(provider)
            val msg = if (result.isSuccess) {
                "Connected to ${provider.displayName} (${result.modelUsed}) in ${result.latencyMs}ms."
            } else {
                result.errorMessage
            }
            _uiState.update { it.copy(isTestingConnection = false, connectionTestMessage = msg) }
        }
    }

    fun clearConnectionMessage() {
        _uiState.update { it.copy(connectionTestMessage = "") }
    }

    class Factory(
        private val repository: SessionFlowRepository,
        private val aiGateway: AiGateway,
        private val sessionManager: SessionManager
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            AiStudioViewModel(repository, aiGateway, sessionManager) as T
    }
}
