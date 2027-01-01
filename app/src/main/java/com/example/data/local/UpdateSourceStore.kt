package com.example.data.local

import android.content.Context
import android.content.SharedPreferences
import com.example.domain.UpdateSource
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.UUID

sealed class RepoMutationResult {
    data class Success(val source: UpdateSource) : RepoMutationResult()
    data class Error(val message: String) : RepoMutationResult()
}

/**
 * Room-backed store for the user's allowlisted GitHub Releases update repositories.
 * Contains NO secrets — optional private-repo tokens live strictly in KeystoreVault.
 * Public repositories require zero API keys or tokens.
 */
class UpdateSourceStore(
    private val context: Context,
    private val dao: UpdateRepositoryDao,
    private val legacyPrefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
) {
    private val moshi: Moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
    private val listAdapter = moshi.adapter<List<UpdateSource>>(
        Types.newParameterizedType(List::class.java, UpdateSource::class.java)
    )

    val sourcesFlow: Flow<List<UpdateSource>> = dao.observeAll().map { entities ->
        entities.map { it.toDomain() }
    }

    suspend fun ensureSeeded() {
        val migratedKey = "migrated_to_room_v2"
        if (!legacyPrefs.getBoolean(migratedKey, false)) {
            val legacyRaw = legacyPrefs.getString(KEY_SOURCES, null)
            val legacyValid = legacyRaw?.let { raw ->
                runCatching { listAdapter.fromJson(raw) }.getOrNull()
            }.orEmpty().filter { src ->
                src.isValid() &&
                    !src.owner.equals("your-github-owner", ignoreCase = true) &&
                    !src.owner.equals("your-mirror-owner", ignoreCase = true)
            }
            if (legacyValid.isNotEmpty()) {
                dao.insertIgnoreAll(legacyValid.map { it.toEntity() })
            }
            if (dao.count() == 0) {
                dao.insertIgnoreAll(SessionFlowDatabase.defaultUpdateRepositories)
            }
            legacyPrefs.edit().putBoolean(migratedKey, true).apply()
        }
    }

    suspend fun getAll(): List<UpdateSource> {
        ensureSeeded()
        return dao.getAll().map { it.toDomain() }
    }

    suspend fun addFromInput(
        rawInput: String,
        label: String = "",
        priority: Int = 10,
        enabled: Boolean = true
    ): RepoMutationResult {
        val parsed = UpdateSource.parseInputToSlug(rawInput)
            ?: return RepoMutationResult.Error("Enter a valid GitHub URL or owner/repo (e.g. watersortpuzzli-a11y/AI-browser).")
        val (owner, repo) = parsed
        val normalizedKey = UpdateSource.normalizeKey(owner, repo)

        if (dao.findByNormalizedKey(normalizedKey) != null) {
            return RepoMutationResult.Error("Repository '$owner/$repo' is already in the allowlist.")
        }

        val id = "src_${UUID.randomUUID().toString().take(8)}"
        val source = UpdateSource(
            id = id,
            owner = owner,
            repo = repo,
            label = label.trim().take(36),
            priority = priority.coerceIn(0, 999),
            enabled = enabled,
            tokenRef = UpdateSource.tokenRefForId(id),
            isDefault = false
        )
        return runCatching {
            dao.insert(source.toEntity())
            RepoMutationResult.Success(source)
        }.getOrElse {
            RepoMutationResult.Error("Repository '$owner/$repo' is already in the allowlist.")
        }
    }

    suspend fun updateExisting(
        existingId: String,
        rawInput: String,
        label: String,
        priority: Int,
        enabled: Boolean
    ): RepoMutationResult {
        val parsed = UpdateSource.parseInputToSlug(rawInput)
            ?: return RepoMutationResult.Error("Enter a valid GitHub URL or owner/repo.")
        val (owner, repo) = parsed
        val normalizedKey = UpdateSource.normalizeKey(owner, repo)

        val duplicate = dao.findByNormalizedKey(normalizedKey)
        if (duplicate != null && duplicate.id != existingId) {
            return RepoMutationResult.Error("Repository '$owner/$repo' is already in the allowlist.")
        }

        val existing = dao.getAll().firstOrNull { it.id == existingId }
            ?: return RepoMutationResult.Error("Repository no longer exists.")

        val updated = existing.copy(
            normalizedKey = normalizedKey,
            owner = owner,
            repo = repo,
            label = label.trim().take(36),
            priority = priority.coerceIn(0, 999),
            enabled = enabled
        )
        dao.update(updated)
        return RepoMutationResult.Success(updated.toDomain())
    }

    suspend fun setEnabled(id: String, enabled: Boolean) {
        dao.setEnabled(id, enabled)
    }

    suspend fun remove(id: String) {
        dao.deleteById(id)
    }

    suspend fun resetToDefaults(): List<UpdateSource> {
        dao.clearAll()
        dao.insertIgnoreAll(SessionFlowDatabase.defaultUpdateRepositories)
        return dao.getAll().map { it.toDomain() }
    }

    private fun UpdateRepositoryEntity.toDomain() = UpdateSource(
        id = id,
        owner = owner,
        repo = repo,
        label = label,
        priority = priority,
        enabled = enabled,
        tokenRef = tokenRef,
        isDefault = isDefault
    )

    private fun UpdateSource.toEntity() = UpdateRepositoryEntity(
        id = id,
        normalizedKey = normalizedKey,
        owner = owner.trim(),
        repo = repo.trim(),
        label = label.trim().take(36),
        priority = priority.coerceIn(0, 999),
        enabled = enabled,
        tokenRef = tokenRef.ifBlank { UpdateSource.tokenRefForId(id) },
        isDefault = isDefault
    )

    companion object {
        private const val PREFS_NAME = "sessionflow_update_sources"
        private const val KEY_SOURCES = "sources_json"
    }
}
