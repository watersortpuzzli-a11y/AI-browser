package com.example.data.model

enum class WorkflowMode(
    val displayName: String,
    val shortLabel: String,
    val riskProfile: RiskProfile,
    val defaultBatchSize: Int,
    val defaultMinJitterSec: Int,
    val defaultMaxJitterSec: Int,
    val defaultDailyCap: Int,
    val safeMaxDailyCap: Int,
    val safeMinDelaySec: Int,
    val defaultCircuitBreakerLimit: Int
) {
    UNFOLLOW(
        displayName = "Unfollow Queue",
        shortLabel = "Unfollow",
        riskProfile = RiskProfile.MODERATE,
        defaultBatchSize = 15,
        defaultMinJitterSec = 18,
        defaultMaxJitterSec = 42,
        defaultDailyCap = 40,
        safeMaxDailyCap = 60,
        safeMinDelaySec = 12,
        defaultCircuitBreakerLimit = 3
    ),
    FOLLOW(
        displayName = "Follow Queue",
        shortLabel = "Follow",
        riskProfile = RiskProfile.ELEVATED,
        defaultBatchSize = 12,
        defaultMinJitterSec = 25,
        defaultMaxJitterSec = 55,
        defaultDailyCap = 30,
        safeMaxDailyCap = 50,
        safeMinDelaySec = 15,
        defaultCircuitBreakerLimit = 3
    ),
    AI_DRAFT(
        displayName = "AI Message Drafts",
        shortLabel = "AI Drafts",
        riskProfile = RiskProfile.CONSERVATIVE,
        defaultBatchSize = 10,
        defaultMinJitterSec = 30,
        defaultMaxJitterSec = 70,
        defaultDailyCap = 20,
        safeMaxDailyCap = 35,
        safeMinDelaySec = 20,
        defaultCircuitBreakerLimit = 2
    )
}

enum class RiskProfile(val label: String) {
    CONSERVATIVE("Conservative · Human Review"),
    MODERATE("Moderate · Rate Guarded"),
    ELEVATED("Elevated · Tight Caps")
}

enum class QueueItemState(val label: String) {
    PENDING("Pending"),
    RUNNING("Running"),
    DONE("Done"),
    SKIPPED("Skipped"),
    COOLDOWN("Cooldown"),
    NEEDS_USER("Needs User")
}

enum class SessionHealthState(val label: String) {
    SIGNED_OUT("Signed Out"),
    ACTIVE("Active"),
    CHALLENGE("Challenge"),
    RATE_LIMITED("Rate Limited"),
    PAUSED("Paused")
}

enum class AiProvider(
    val displayName: String,
    val defaultModel: String,
    val suggestedModels: List<String>,
    val defaultBaseUrl: String,
    val requiresCustomBaseUrl: Boolean = false
) {
    GEMINI(
        displayName = "Google Gemini",
        defaultModel = "gemini-2.5-flash",
        suggestedModels = listOf("gemini-2.5-flash", "gemini-2.5-pro", "gemini-2.0-flash"),
        defaultBaseUrl = "https://generativelanguage.googleapis.com"
    ),
    OPENAI_COMPATIBLE(
        displayName = "OpenAI-Compatible",
        defaultModel = "gpt-4o-mini",
        suggestedModels = listOf("gpt-4o-mini", "gpt-4.1-mini", "llama-3.3-70b-versatile"),
        defaultBaseUrl = "https://api.openai.com/v1",
        requiresCustomBaseUrl = true
    ),
    ANTHROPIC(
        displayName = "Anthropic Claude",
        defaultModel = "claude-3-5-sonnet-latest",
        suggestedModels = listOf("claude-3-5-sonnet-latest", "claude-3-5-haiku-latest"),
        defaultBaseUrl = "https://api.anthropic.com"
    )
}

enum class AiTaskType(val label: String, val description: String) {
    MESSAGE_DRAFTING(
        label = "Drafts",
        description = "Personalized, non-spammy outreach or reply drafts with human review."
    ),
    LIST_FILTERING(
        label = "Score & Filter",
        description = "Prioritize or categorize target handles based on your rules."
    ),
    WORKFLOW_ASSISTANT(
        label = "Advisor",
        description = "Recommend safe batch sizes, cooldowns, and summarize recent runs."
    ),
    ERROR_DIAGNOSIS(
        label = "Diagnose",
        description = "Explain rate limits, blocks, or challenge logs in plain language."
    )
}

enum class DraftApprovalStatus(val label: String) {
    PENDING_REVIEW("Needs Review"),
    APPROVED("Approved"),
    REJECTED("Rejected"),
    SENT("Sent")
}
