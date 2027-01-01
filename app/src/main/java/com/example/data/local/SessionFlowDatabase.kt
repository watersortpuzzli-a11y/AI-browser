package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.example.data.model.WorkflowMode
import java.time.LocalDate

@Database(
    entities = [
        QueueItemEntity::class,
        WorkflowRuleEntity::class,
        WhitelistEntryEntity::class,
        AiDraftEntity::class,
        AuditLogEntity::class,
        PlatformOriginEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class SessionFlowDatabase : RoomDatabase() {
    abstract fun queueItemDao(): QueueItemDao
    abstract fun workflowRuleDao(): WorkflowRuleDao
    abstract fun whitelistDao(): WhitelistDao
    abstract fun aiDraftDao(): AiDraftDao
    abstract fun auditLogDao(): AuditLogDao
    abstract fun platformOriginDao(): PlatformOriginDao

    companion object {
        const val DB_NAME = "sessionflow.db"

        @Volatile
        private var instance: SessionFlowDatabase? = null

        fun getInstance(context: Context): SessionFlowDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    SessionFlowDatabase::class.java,
                    DB_NAME
                )
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { instance = it }
            }
        }

        val defaultOrigins: List<PlatformOriginEntity> = listOf(
            PlatformOriginEntity(
                platformKey = "tiktok",
                displayName = "TikTok",
                baseUrl = "https://www.tiktok.com/",
                allowedHostsCsv = "tiktok.com,www.tiktok.com,m.tiktok.com,vm.tiktok.com,vt.tiktok.com,tiktokv.com,tiktokw.us,byteoversea.com",
                isBuiltIn = true,
                createdAtMs = 1L
            ),
            PlatformOriginEntity(
                platformKey = "instagram",
                displayName = "Instagram",
                baseUrl = "https://www.instagram.com/",
                allowedHostsCsv = "instagram.com,www.instagram.com",
                isBuiltIn = true,
                createdAtMs = 2L
            ),
            PlatformOriginEntity(
                platformKey = "x",
                displayName = "X",
                baseUrl = "https://x.com/",
                allowedHostsCsv = "x.com,www.x.com,twitter.com,mobile.twitter.com",
                isBuiltIn = true,
                createdAtMs = 3L
            ),
            PlatformOriginEntity(
                platformKey = "bluesky",
                displayName = "Bluesky",
                baseUrl = "https://bsky.app/",
                allowedHostsCsv = "bsky.app",
                isBuiltIn = true,
                createdAtMs = 4L
            ),
            PlatformOriginEntity(
                platformKey = "linkedin",
                displayName = "LinkedIn",
                baseUrl = "https://www.linkedin.com/",
                allowedHostsCsv = "linkedin.com,www.linkedin.com,m.linkedin.com",
                isBuiltIn = true,
                createdAtMs = 5L
            )
        )

        fun defaultRules(todayKey: String = currentDateKey()): List<WorkflowRuleEntity> =
            WorkflowMode.entries.map { mode ->
                WorkflowRuleEntity(
                    mode = mode.name,
                    batchSize = mode.defaultBatchSize,
                    minJitterSec = mode.defaultMinJitterSec,
                    maxJitterSec = mode.defaultMaxJitterSec,
                    dailyCap = mode.defaultDailyCap,
                    dailyCompletedCount = 0,
                    dailyWindowDate = todayKey,
                    circuitBreakerLimit = mode.defaultCircuitBreakerLimit,
                    overrideAcknowledged = false
                )
            }

        fun currentDateKey(): String = LocalDate.now().toString()
    }
}
