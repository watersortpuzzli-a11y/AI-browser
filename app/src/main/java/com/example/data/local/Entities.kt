package com.example.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "queue_items",
    indices = [
        Index(value = ["platformKey", "mode", "normalizedHandle"], unique = true),
        Index(value = ["state", "nextEligibleAtMs"])
    ]
)
data class QueueItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val platformKey: String,
    val normalizedHandle: String,
    val displayHandle: String,
    val mode: String,
    val state: String,
    val priorityScore: Int = 50,
    val aiCategory: String = "",
    val note: String = "",
    val attemptCount: Int = 0,
    val nextEligibleAtMs: Long = 0L,
    val lastStatusCode: Int? = null,
    val lastStopReason: String = "",
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "workflow_rules")
data class WorkflowRuleEntity(
    @PrimaryKey val mode: String,
    val batchSize: Int,
    val minJitterSec: Int,
    val maxJitterSec: Int,
    val dailyCap: Int,
    val dailyCompletedCount: Int,
    val dailyWindowDate: String,
    val circuitBreakerLimit: Int,
    val overrideAcknowledged: Boolean = false,
    val updatedAtMs: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "whitelist_entries",
    indices = [Index(value = ["platformKey", "normalizedHandle"], unique = true)]
)
data class WhitelistEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val platformKey: String,
    val normalizedHandle: String,
    val reason: String = "Protected",
    val createdAtMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "ai_drafts")
data class AiDraftEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val queueItemId: Long? = null,
    val platformKey: String,
    val targetHandle: String,
    val provider: String,
    val model: String,
    val promptPreset: String,
    val draftBody: String,
    val approvalStatus: String,
    val tokenCount: Int = 0,
    val latencyMs: Long = 0L,
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "audit_logs",
    indices = [Index(value = ["timestampMs"]), Index(value = ["mode"])]
)
data class AuditLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val timestampMs: Long = System.currentTimeMillis(),
    val platformKey: String,
    val mode: String,
    val targetId: String,
    val statusCode: Int? = null,
    val delayUsedMs: Long = 0L,
    val outcome: String,
    val stopReason: String = ""
)

@Entity(tableName = "platform_origins")
data class PlatformOriginEntity(
    @PrimaryKey val platformKey: String,
    val displayName: String,
    val baseUrl: String,
    val allowedHostsCsv: String,
    val isBuiltIn: Boolean = true,
    val createdAtMs: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "update_repositories",
    indices = [Index(value = ["normalizedKey"], unique = true)]
)
data class UpdateRepositoryEntity(
    @PrimaryKey val id: String,
    val normalizedKey: String,
    val owner: String,
    val repo: String,
    val label: String = "",
    val priority: Int = 0,
    val enabled: Boolean = true,
    val tokenRef: String = "",
    val isDefault: Boolean = false,
    val createdAtMs: Long = System.currentTimeMillis()
)
