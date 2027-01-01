package com.example.domain

import com.example.data.local.QueueItemEntity
import com.example.data.model.WorkflowMode

data class ActionExecutionResult(
    val statusCode: Int?,
    val isChallengeDetected: Boolean,
    val detailMessage: String
)

interface WorkflowActionRunner {
    val mode: WorkflowMode
    fun profileSummary(): String
    fun evaluateStep(item: QueueItemEntity, sessionActive: Boolean, challengeActive: Boolean): ActionExecutionResult
}

class UnfollowActionRunner : WorkflowActionRunner {
    override val mode: WorkflowMode = WorkflowMode.UNFOLLOW
    override fun profileSummary(): String =
        "Conservative unfollow step runner · opens verified profile target · honors whitelist."

    override fun evaluateStep(item: QueueItemEntity, sessionActive: Boolean, challengeActive: Boolean): ActionExecutionResult {
        if (challengeActive) return ActionExecutionResult(403, true, "Challenge active in browser")
        if (!sessionActive) return ActionExecutionResult(401, false, "Session not verified — sign in first")
        return ActionExecutionResult(200, false, "Guided step queued for ${item.displayHandle} (confirm in browser)")
    }
}

class FollowActionRunner : WorkflowActionRunner {
    override val mode: WorkflowMode = WorkflowMode.FOLLOW
    override fun profileSummary(): String =
        "Tightly capped follow step runner · enforces longer randomized jitter."

    override fun evaluateStep(item: QueueItemEntity, sessionActive: Boolean, challengeActive: Boolean): ActionExecutionResult {
        if (challengeActive) return ActionExecutionResult(403, true, "Challenge active in browser")
        if (!sessionActive) return ActionExecutionResult(401, false, "Session not verified — sign in first")
        return ActionExecutionResult(200, false, "Guided follow check recorded for ${item.displayHandle}")
    }
}

class MessagingDraftActionRunner : WorkflowActionRunner {
    override val mode: WorkflowMode = WorkflowMode.AI_DRAFT
    override fun profileSummary(): String =
        "Draft-only messaging runner · requires explicit human review & approval before sending."

    override fun evaluateStep(item: QueueItemEntity, sessionActive: Boolean, challengeActive: Boolean): ActionExecutionResult {
        if (challengeActive) return ActionExecutionResult(403, true, "Challenge active in browser")
        if (!sessionActive) return ActionExecutionResult(401, false, "Session not verified — sign in first")
        return ActionExecutionResult(200, false, "Ready for AI draft review for ${item.displayHandle}")
    }
}

object ActionModules {
    private val runners: Map<WorkflowMode, WorkflowActionRunner> = mapOf(
        WorkflowMode.UNFOLLOW to UnfollowActionRunner(),
        WorkflowMode.FOLLOW to FollowActionRunner(),
        WorkflowMode.AI_DRAFT to MessagingDraftActionRunner()
    )

    fun runnerFor(mode: WorkflowMode): WorkflowActionRunner =
        runners[mode] ?: error("No runner registered for $mode")
}
