package com.example.ui.viewmodel

import android.content.Context
import android.content.pm.PackageInfo
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.RepoMutationResult
import com.example.data.local.UpdateSourceStore
import com.example.data.security.KeystoreVault
import com.example.domain.ApkInstaller
import com.example.domain.UpdateCandidate
import com.example.domain.UpdateCheckSummary
import com.example.domain.UpdateEngine
import com.example.domain.UpdateSource
import com.example.domain.VerifiedApkInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class UpdateUiState(
    val installedVersionCode: Int = 1,
    val installedVersionName: String = "1.0",
    val installedApplicationId: String = "",
    val sources: List<UpdateSource> = emptyList(),
    val maskedTokensByRef: Map<String, String> = emptyMap(),
    val isChecking: Boolean = false,
    val summary: UpdateCheckSummary? = null,
    val isDownloading: Boolean = false,
    val downloadProgress: Int = 0,
    val pendingCandidate: UpdateCandidate? = null,
    val verifiedApk: VerifiedApkInfo? = null,
    val statusMessage: String = "",
    val errorMessage: String = ""
)

class UpdateViewModel(
    private val context: Context,
    private val sourceStore: UpdateSourceStore,
    private val vault: KeystoreVault,
    private val updateEngine: UpdateEngine,
    private val apkInstaller: ApkInstaller
) : ViewModel() {

    private val initialPkgInfo: PackageInfo? = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0)
    }.getOrNull()

    private val installedVersionCode: Int =
        initialPkgInfo?.let { ApkInstaller.versionCodeOf(it).toInt() } ?: 1
    private val installedVersionName: String =
        initialPkgInfo?.versionName?.takeIf { it.isNotBlank() } ?: "1.0"
    private val installedApplicationId: String = context.packageName

    private val _uiState = MutableStateFlow(
        UpdateUiState(
            installedVersionCode = installedVersionCode,
            installedVersionName = installedVersionName,
            installedApplicationId = installedApplicationId
        )
    )
    val uiState: StateFlow<UpdateUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            sourceStore.ensureSeeded()
            sourceStore.sourcesFlow.collect { list ->
                _uiState.update { state ->
                    state.copy(
                        sources = list,
                        maskedTokensByRef = buildTokenMasks(list)
                    )
                }
            }
        }
    }

    private fun buildTokenMasks(sources: List<UpdateSource>): Map<String, String> =
        sources.mapNotNull { src ->
            if (src.tokenRef.isBlank()) null
            else if (vault.hasUpdateToken(src.tokenRef)) src.tokenRef to vault.getMaskedUpdateToken(src.tokenRef)
            else null
        }.toMap()

    fun quickAddRepository(rawInput: String) {
        val parsed = UpdateSource.parseInputToSlug(rawInput)
        if (parsed == null) {
            _uiState.update {
                it.copy(
                    errorMessage = "Enter a valid GitHub URL or owner/repo (e.g. watersortpuzzli-a11y/AI-browser).",
                    statusMessage = ""
                )
            }
            return
        }
        viewModelScope.launch {
            when (val result = sourceStore.addFromInput(rawInput = rawInput, priority = 10, enabled = true)) {
                is RepoMutationResult.Success -> _uiState.update {
                    it.copy(
                        statusMessage = "Added ${result.source.fullName} to trusted allowlist.",
                        errorMessage = ""
                    )
                }
                is RepoMutationResult.Error -> _uiState.update {
                    it.copy(errorMessage = result.message, statusMessage = "")
                }
            }
        }
    }

    fun saveSource(
        existingId: String?,
        rawInput: String,
        label: String,
        priority: Int,
        enabled: Boolean,
        newTokenInput: String
    ): String? {
        val parsed = UpdateSource.parseInputToSlug(rawInput)
            ?: return "Enter a valid GitHub URL or owner/repo."
        val normalizedKey = UpdateSource.normalizeKey(parsed.first, parsed.second)
        val duplicate = _uiState.value.sources.firstOrNull {
            it.normalizedKey == normalizedKey && it.id != existingId
        }
        if (duplicate != null) {
            return "Repository '${parsed.first}/${parsed.second}' is already in the allowlist."
        }

        viewModelScope.launch {
            val result = if (existingId == null) {
                sourceStore.addFromInput(rawInput, label, priority, enabled)
            } else {
                sourceStore.updateExisting(existingId, rawInput, label, priority, enabled)
            }
            when (result) {
                is RepoMutationResult.Success -> {
                    val trimmedToken = newTokenInput.trim()
                    if (trimmedToken.isNotEmpty() && result.source.tokenRef.isNotBlank()) {
                        vault.setUpdateToken(result.source.tokenRef, trimmedToken)
                    }
                    _uiState.update {
                        it.copy(
                            maskedTokensByRef = buildTokenMasks(it.sources),
                            errorMessage = "",
                            statusMessage = if (existingId == null) {
                                "Added ${result.source.fullName}"
                            } else {
                                "Updated ${result.source.fullName}"
                            }
                        )
                    }
                }
                is RepoMutationResult.Error -> _uiState.update {
                    it.copy(errorMessage = result.message)
                }
            }
        }
        return null
    }

    fun toggleSourceEnabled(sourceId: String, enabled: Boolean) {
        viewModelScope.launch {
            sourceStore.setEnabled(sourceId, enabled)
        }
    }

    fun removeSource(sourceId: String) {
        val target = _uiState.value.sources.firstOrNull { it.id == sourceId }
        viewModelScope.launch {
            if (target != null && target.tokenRef.isNotBlank()) {
                vault.deleteUpdateToken(target.tokenRef)
            }
            sourceStore.remove(sourceId)
            _uiState.update { state ->
                val remaining = state.sources.filterNot { it.id == sourceId }
                val winnerRemoved = state.summary?.winner?.source?.id == sourceId
                state.copy(
                    summary = if (winnerRemoved) state.summary?.copy(winner = null) else state.summary,
                    pendingCandidate = if (state.pendingCandidate?.source?.id == sourceId) null else state.pendingCandidate,
                    maskedTokensByRef = buildTokenMasks(remaining),
                    errorMessage = "",
                    statusMessage = target?.let { "Removed ${it.fullName} from allowlist." }.orEmpty()
                )
            }
        }
    }

    fun deleteSourceToken(source: UpdateSource) {
        if (source.tokenRef.isNotBlank()) {
            vault.deleteUpdateToken(source.tokenRef)
        }
        _uiState.update { state ->
            state.copy(
                maskedTokensByRef = buildTokenMasks(state.sources),
                statusMessage = "Removed stored token for ${source.fullName}"
            )
        }
    }

    fun resetDefaultSources() {
        val current = _uiState.value.sources
        viewModelScope.launch {
            current.forEach { if (it.tokenRef.isNotBlank()) vault.deleteUpdateToken(it.tokenRef) }
            val defaults = sourceStore.resetToDefaults()
            _uiState.update {
                it.copy(
                    sources = defaults,
                    maskedTokensByRef = emptyMap(),
                    summary = null,
                    pendingCandidate = null,
                    verifiedApk = null,
                    statusMessage = "Reset allowlist to default trusted repositories.",
                    errorMessage = ""
                )
            }
        }
    }

    fun checkForUpdates() {
        if (_uiState.value.isChecking) return
        val allowlistedSources = _uiState.value.sources
        val allowlistKeys = allowlistedSources.map { it.normalizedKey }.toSet()
        _uiState.update {
            it.copy(
                isChecking = true,
                errorMessage = "",
                statusMessage = "Checking ${allowlistedSources.count { s -> s.enabled }} allowlisted repository(ies)..."
            )
        }
        viewModelScope.launch {
            val summary = updateEngine.checkAllSources(
                sources = allowlistedSources,
                installedVersionCode = installedVersionCode,
                installedVersionName = installedVersionName,
                allowlistKeys = allowlistKeys
            )
            val winner = summary.winner
            _uiState.update {
                it.copy(
                    isChecking = false,
                    summary = summary,
                    pendingCandidate = winner,
                    verifiedApk = null,
                    statusMessage = if (winner != null) {
                        "Update available from ${winner.source.fullName} (v${winner.versionName}, code ${winner.versionCode})"
                    } else if (allowlistedSources.none { s -> s.enabled }) {
                        "No enabled repositories — enable or add a GitHub repo above."
                    } else {
                        "All enabled allowlisted repos checked — you're up to date."
                    }
                )
            }
        }
    }

    fun openCandidateDialog(candidate: UpdateCandidate) {
        _uiState.update {
            it.copy(pendingCandidate = candidate, verifiedApk = null, errorMessage = "")
        }
    }

    fun dismissCandidateDialog() {
        if (_uiState.value.isDownloading) return
        _uiState.update {
            it.copy(pendingCandidate = null, verifiedApk = null, downloadProgress = 0, errorMessage = "")
        }
    }

    fun downloadAndVerifyWinner() {
        val candidate = _uiState.value.pendingCandidate ?: return
        if (_uiState.value.isDownloading) return
        val allowlistKeys = _uiState.value.sources.map { it.normalizedKey }.toSet()
        _uiState.update {
            it.copy(
                isDownloading = true,
                downloadProgress = 0,
                verifiedApk = null,
                errorMessage = "",
                statusMessage = "Downloading APK from ${candidate.source.fullName}..."
            )
        }
        viewModelScope.launch {
            val verified = apkInstaller.downloadAndVerify(
                candidate = candidate,
                installedVersionCode = installedVersionCode.toLong(),
                allowlistKeys = allowlistKeys,
                onProgress = { pct ->
                    _uiState.update { it.copy(downloadProgress = pct) }
                }
            )
            _uiState.update {
                it.copy(
                    isDownloading = false,
                    downloadProgress = if (verified.isSafeToInstall) 100 else 0,
                    verifiedApk = verified,
                    errorMessage = verified.error,
                    statusMessage = if (verified.isSafeToInstall) {
                        "Verified ${verified.packageName} & signing key — ready to install."
                    } else {
                        "Verification failed — install blocked."
                    }
                )
            }
        }
    }

    fun confirmInstallVerifiedApk() {
        val verified = _uiState.value.verifiedApk ?: return
        if (!verified.isSafeToInstall) return
        val err = apkInstaller.launchSystemInstaller(verified.filePath)
        if (err != null) {
            _uiState.update { it.copy(errorMessage = err) }
        } else {
            _uiState.update {
                it.copy(
                    statusMessage = "Opened Android installer — confirm on screen to finish updating.",
                    pendingCandidate = null
                )
            }
        }
    }

    fun clearFeedback() {
        _uiState.update { it.copy(errorMessage = "", statusMessage = "") }
    }

    class Factory(
        private val context: Context,
        private val sourceStore: UpdateSourceStore,
        private val vault: KeystoreVault,
        private val updateEngine: UpdateEngine,
        private val apkInstaller: ApkInstaller
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            UpdateViewModel(context.applicationContext, sourceStore, vault, updateEngine, apkInstaller) as T
    }
}
