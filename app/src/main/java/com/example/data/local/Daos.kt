package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface QueueItemDao {
    @Query("SELECT * FROM queue_items ORDER BY CASE state WHEN 'RUNNING' THEN 0 WHEN 'NEEDS_USER' THEN 1 WHEN 'COOLDOWN' THEN 2 WHEN 'PENDING' THEN 3 WHEN 'SKIPPED' THEN 4 ELSE 5 END, priorityScore DESC, id ASC")
    fun observeAll(): Flow<List<QueueItemEntity>>

    @Query("SELECT * FROM queue_items WHERE platformKey = :platformKey AND mode = :mode ORDER BY priorityScore DESC, id ASC")
    suspend fun getForPlatformAndMode(platformKey: String, mode: String): List<QueueItemEntity>

    @Query("SELECT normalizedHandle FROM queue_items WHERE platformKey = :platformKey AND mode = :mode")
    suspend fun getExistingHandles(platformKey: String, mode: String): List<String>

    @Query("SELECT * FROM queue_items WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): QueueItemEntity?

    @Query("SELECT * FROM queue_items WHERE platformKey = :platformKey AND mode = :mode AND (state = 'PENDING' OR (state = 'COOLDOWN' AND nextEligibleAtMs <= :nowMs)) ORDER BY priorityScore DESC, id ASC LIMIT 1")
    suspend fun findNextEligible(platformKey: String, mode: String, nowMs: Long): QueueItemEntity?

    @Query("SELECT COUNT(*) FROM queue_items WHERE platformKey = :platformKey AND mode = :mode AND state = 'PENDING'")
    suspend fun countPending(platformKey: String, mode: String): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(items: List<QueueItemEntity>): List<Long>

    @Update
    suspend fun update(item: QueueItemEntity)

    @Query("UPDATE queue_items SET state = :state, updatedAtMs = :updatedAtMs WHERE id = :id")
    suspend fun updateState(id: Long, state: String, updatedAtMs: Long = System.currentTimeMillis())

    @Query("UPDATE queue_items SET priorityScore = :score, aiCategory = :category, updatedAtMs = :updatedAtMs WHERE platformKey = :platformKey AND normalizedHandle = :normalizedHandle")
    suspend fun applyAiScore(
        platformKey: String,
        normalizedHandle: String,
        score: Int,
        category: String,
        updatedAtMs: Long = System.currentTimeMillis()
    )

    @Query("UPDATE queue_items SET state = 'PENDING', nextEligibleAtMs = 0, lastStopReason = '', updatedAtMs = :updatedAtMs WHERE state = 'RUNNING'")
    suspend fun resetStuckRunningItems(updatedAtMs: Long = System.currentTimeMillis())

    @Query("DELETE FROM queue_items WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM queue_items WHERE state = 'DONE' OR state = 'SKIPPED'")
    suspend fun clearCompleted()

    @Query("DELETE FROM queue_items")
    suspend fun clearAll()
}

@Dao
interface WorkflowRuleDao {
    @Query("SELECT * FROM workflow_rules ORDER BY mode ASC")
    fun observeAll(): Flow<List<WorkflowRuleEntity>>

    @Query("SELECT * FROM workflow_rules WHERE mode = :mode LIMIT 1")
    suspend fun getByMode(mode: String): WorkflowRuleEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(rule: WorkflowRuleEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertDefaults(rules: List<WorkflowRuleEntity>)
}

@Dao
interface WhitelistDao {
    @Query("SELECT * FROM whitelist_entries ORDER BY platformKey ASC, normalizedHandle ASC")
    fun observeAll(): Flow<List<WhitelistEntryEntity>>

    @Query("SELECT normalizedHandle FROM whitelist_entries WHERE platformKey = :platformKey OR platformKey = '*'")
    suspend fun getHandlesForPlatform(platformKey: String): List<String>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entry: WhitelistEntryEntity): Long

    @Query("DELETE FROM whitelist_entries WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface AiDraftDao {
    @Query("SELECT * FROM ai_drafts ORDER BY updatedAtMs DESC")
    fun observeAll(): Flow<List<AiDraftEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(draft: AiDraftEntity): Long

    @Query("UPDATE ai_drafts SET draftBody = :body, approvalStatus = :status, updatedAtMs = :updatedAtMs WHERE id = :id")
    suspend fun updateBodyAndStatus(
        id: Long,
        body: String,
        status: String,
        updatedAtMs: Long = System.currentTimeMillis()
    )

    @Query("UPDATE ai_drafts SET approvalStatus = :status, updatedAtMs = :updatedAtMs WHERE id = :id")
    suspend fun updateStatus(id: Long, status: String, updatedAtMs: Long = System.currentTimeMillis())

    @Query("DELETE FROM ai_drafts WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface AuditLogDao {
    @Query("SELECT * FROM audit_logs ORDER BY timestampMs DESC LIMIT 500")
    fun observeRecent(): Flow<List<AuditLogEntity>>

    @Query("SELECT * FROM audit_logs ORDER BY timestampMs DESC LIMIT :limit")
    suspend fun getRecentSnapshot(limit: Int = 200): List<AuditLogEntity>

    @Insert
    suspend fun insert(entry: AuditLogEntity)

    @Query("DELETE FROM audit_logs")
    suspend fun wipeAll()
}

@Dao
interface PlatformOriginDao {
    @Query("SELECT * FROM platform_origins ORDER BY isBuiltIn DESC, createdAtMs ASC")
    fun observeAll(): Flow<List<PlatformOriginEntity>>

    @Query("SELECT * FROM platform_origins WHERE platformKey = :platformKey LIMIT 1")
    suspend fun getByKey(platformKey: String): PlatformOriginEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(origin: PlatformOriginEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertDefaults(origins: List<PlatformOriginEntity>)

    @Query("DELETE FROM platform_origins WHERE platformKey = :platformKey AND isBuiltIn = 0")
    suspend fun deleteCustom(platformKey: String)
}

@Dao
interface UpdateRepositoryDao {
    @Query("SELECT * FROM update_repositories ORDER BY priority DESC, createdAtMs ASC")
    fun observeAll(): Flow<List<UpdateRepositoryEntity>>

    @Query("SELECT * FROM update_repositories ORDER BY priority DESC, createdAtMs ASC")
    suspend fun getAll(): List<UpdateRepositoryEntity>

    @Query("SELECT * FROM update_repositories WHERE normalizedKey = :normalizedKey LIMIT 1")
    suspend fun findByNormalizedKey(normalizedKey: String): UpdateRepositoryEntity?

    @Query("SELECT COUNT(*) FROM update_repositories")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: UpdateRepositoryEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnoreAll(entities: List<UpdateRepositoryEntity>)

    @Update
    suspend fun update(entity: UpdateRepositoryEntity)

    @Query("UPDATE update_repositories SET enabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: String, enabled: Boolean)

    @Query("DELETE FROM update_repositories WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM update_repositories")
    suspend fun clearAll()
}
