package com.example.data.repository

import com.example.data.local.AiDraftDao
import com.example.data.local.AiDraftEntity
import com.example.data.local.AuditJsonlStore
import com.example.data.local.AuditLogDao
import com.example.data.local.AuditLogEntity
import com.example.data.local.AuditSanitizer
import com.example.data.local.PlatformOriginDao
import com.example.data.local.PlatformOriginEntity
import com.example.data.local.QueueItemDao
import com.example.data.local.QueueItemEntity
import com.example.data.local.SessionFlowDatabase
import com.example.data.local.WhitelistDao
import com.example.data.local.WhitelistEntryEntity
import com.example.data.local.WorkflowRuleDao
import com.example.data.local.WorkflowRuleEntity
import com.example.data.model.DraftApprovalStatus
import com.example.data.model.WorkflowMode
import com.example.domain.TargetParser
import kotlinx.coroutines.flow.Flow

class SessionFlowRepository(
    private val db: SessionFlowDatabase,
    private val auditJsonlStore: AuditJsonlStore
) {
    private val queueDao: QueueItemDao = db.queueItemDao()
    private val ruleDao: WorkflowRuleDao = db.workflowRuleDao()
    private val whitelistDao: WhitelistDao = db.whitelistDao()
    private val draftDao: AiDraftDao = db.aiDraftDao()
    private val auditDao: AuditLogDao = db.auditLogDao()
    private val originDao: PlatformOriginDao = db.platformOriginDao()

    val queueItems: Flow<List<QueueItemEntity>> = queueDao.observeAll()
    val workflowRules: Flow<List<WorkflowRuleEntity>> = ruleDao.observeAll()
    val whitelistEntries: Flow<List<WhitelistEntryEntity>> = whitelistDao.observeAll()
    val aiDrafts: Flow<List<AiDraftEntity>> = draftDao.observeAll()
    val auditLogs: Flow<List<AuditLogEntity>> = auditDao.observeRecent()
    val platformOrigins: Flow<List<PlatformOriginEntity>> = originDao.observeAll()

    suspend fun ensureSeeded() {
        originDao.insertDefaults(SessionFlowDatabase.defaultOrigins)
        // Ensure existing installs pick up expanded built-in regional auth hosts for TikTok
        val tiktok = originDao.getByKey("tiktok")
        val latestTiktok = SessionFlowDatabase.defaultOrigins.firstOrNull { it.platformKey == "tiktok" }
        if (tiktok != null && latestTiktok != null) {
            val merged = (tiktok.allowedHostsCsv.split(',') + latestTiktok.allowedHostsCsv.split(','))
                .map { it.trim().lowercase() }
                .filter { it.isNotEmpty() }
                .distinct()
                .joinToString(",")
            if (merged != tiktok.allowedHostsCsv) {
                originDao.upsert(tiktok.copy(allowedHostsCsv = merged))
            }
        }
        ruleDao.insertDefaults(SessionFlowDatabase.defaultRules())
        queueDao.resetStuckRunningItems()
    }

    suspend fun getOrigin(platformKey: String): PlatformOriginEntity? =
        originDao.getByKey(platformKey)

    suspend fun upsertCustomOrigin(origin: PlatformOriginEntity) =
        originDao.upsert(origin)

    suspend fun allowHostForOrigin(platformKey: String, host: String) {
        val current = originDao.getByKey(platformKey) ?: return
        val normalized = host.trim().lowercase()
        val merged = (current.allowedHostsCsv.split(',') + normalized)
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .distinct()
            .joinToString(",")
        originDao.upsert(current.copy(allowedHostsCsv = merged))
    }

    suspend fun deleteCustomOrigin(platformKey: String) =
        originDao.deleteCustom(platformKey)

    suspend fun getRule(mode: WorkflowMode): WorkflowRuleEntity {
        val existing = ruleDao.getByMode(mode.name)
        val today = SessionFlowDatabase.currentDateKey()
        if (existing != null) {
            return if (existing.dailyWindowDate != today) {
                existing.copy(dailyWindowDate = today, dailyCompletedCount = 0).also {
                    ruleDao.upsert(it)
                }
            } else {
                existing
            }
        }
        return SessionFlowDatabase.defaultRules(today).first { it.mode == mode.name }.also {
            ruleDao.upsert(it)
        }
    }

    suspend fun saveRule(rule: WorkflowRuleEntity) {
        ruleDao.upsert(rule.copy(updatedAtMs = System.currentTimeMillis()))
    }

    suspend fun incrementDailyCompleted(mode: WorkflowMode) {
        val current = getRule(mode)
        ruleDao.upsert(
            current.copy(
                dailyCompletedCount = current.dailyCompletedCount + 1,
                updatedAtMs = System.currentTimeMillis()
            )
        )
    }

    suspend fun addWhitelistEntry(platformKey: String, rawHandle: String, reason: String): Boolean {
        val normalized = TargetParser.normalizeHandle(rawHandle) ?: return false
        val id = whitelistDao.insert(
            WhitelistEntryEntity(
                platformKey = platformKey,
                normalizedHandle = normalized,
                reason = reason.trim().ifEmpty { "Protected" }
            )
        )
        return id > 0L
    }

    suspend fun removeWhitelistEntry(id: Long) = whitelistDao.deleteById(id)

    suspend fun getWhitelistSet(platformKey: String): Set<String> =
        whitelistDao.getHandlesForPlatform(platformKey).toSet()

    suspend fun getExistingQueueHandles(platformKey: String, mode: WorkflowMode): Set<String> =
        queueDao.getExistingHandles(platformKey, mode.name).toSet()

    suspend fun insertQueueItems(items: List<QueueItemEntity>): Int =
        queueDao.insertAll(items).count { it != -1L }

    suspend fun findNextEligible(platformKey: String, mode: WorkflowMode, nowMs: Long): QueueItemEntity? =
        queueDao.findNextEligible(platformKey, mode.name, nowMs)

    suspend fun updateQueueItem(item: QueueItemEntity) = queueDao.update(item)

    suspend fun updateQueueItemState(id: Long, state: String) = queueDao.updateState(id, state)

    suspend fun deleteQueueItem(id: Long) = queueDao.deleteById(id)

    suspend fun clearCompletedQueueItems() = queueDao.clearCompleted()

    suspend fun clearAllQueueItems() = queueDao.clearAll()

    suspend fun applyAiScores(platformKey: String, scores: Map<String, Pair<Int, String>>) {
        scores.forEach { (handle, pair) ->
            TargetParser.normalizeHandle(handle)?.let { normalized ->
                queueDao.applyAiScore(platformKey, normalized, pair.first.coerceIn(0, 100), pair.second.take(32))
            }
        }
    }

    suspend fun saveDraft(draft: AiDraftEntity): Long = draftDao.insert(draft)

    suspend fun updateDraftBodyAndStatus(id: Long, body: String, status: DraftApprovalStatus) =
        draftDao.updateBodyAndStatus(id, body, status.name)

    suspend fun updateDraftStatus(id: Long, status: DraftApprovalStatus) =
        draftDao.updateStatus(id, status.name)

    suspend fun deleteDraft(id: Long) = draftDao.deleteById(id)

    suspend fun logAudit(
        platformKey: String,
        mode: String,
        targetId: String,
        statusCode: Int? = null,
        delayUsedMs: Long = 0L,
        outcome: String,
        stopReason: String = ""
    ) {
        val entry = AuditLogEntity(
            timestampMs = System.currentTimeMillis(),
            platformKey = AuditSanitizer.sanitize(platformKey),
            mode = AuditSanitizer.sanitize(mode),
            targetId = AuditSanitizer.sanitize(targetId),
            statusCode = statusCode,
            delayUsedMs = delayUsedMs.coerceAtLeast(0L),
            outcome = AuditSanitizer.sanitize(outcome),
            stopReason = AuditSanitizer.sanitize(stopReason)
        )
        auditDao.insert(entry)
        auditJsonlStore.append(entry)
    }

    suspend fun getRecentAuditSnapshot(limit: Int = 200): List<AuditLogEntity> =
        auditDao.getRecentSnapshot(limit)

    suspend fun wipeAllAuditLogs() {
        auditDao.wipeAll()
        auditJsonlStore.wipeAll()
    }
}
