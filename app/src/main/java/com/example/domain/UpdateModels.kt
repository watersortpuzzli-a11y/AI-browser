package com.example.domain

/**
 * A single GitHub repository release feed for SessionFlow updates.
 * Tokens are never stored in this model — [tokenRef] points into [com.example.data.security.KeystoreVault].
 */
data class UpdateSource(
    val id: String,
    val owner: String,
    val repo: String,
    val label: String = "",
    val priority: Int = 0,
    val enabled: Boolean = true,
    val tokenRef: String = "",
    val isDefault: Boolean = false
) {
    val fullName: String
        get() = "${owner.trim()}/${repo.trim()}"

    val normalizedKey: String
        get() = "${owner.trim().lowercase(java.util.Locale.US)}/${repo.trim().lowercase(java.util.Locale.US)}"

    val displayName: String
        get() = label.trim().ifEmpty { fullName }

    fun isValid(): Boolean =
        OWNER_REGEX.matches(owner.trim()) && REPO_REGEX.matches(repo.trim())

    companion object {
        private val OWNER_REGEX = Regex("^[A-Za-z0-9](?:[A-Za-z0-9-]{0,37}[A-Za-z0-9])?$")
        private val REPO_REGEX = Regex("^[A-Za-z0-9._-]{1,100}$")
        private val ALLOWED_GITHUB_HOSTS = setOf("github.com", "www.github.com")

        fun isValidSlug(owner: String, repo: String): Boolean =
            OWNER_REGEX.matches(owner.trim()) && REPO_REGEX.matches(repo.trim())

        fun normalizeKey(owner: String, repo: String): String =
            "${owner.trim().lowercase(java.util.Locale.US)}/${repo.trim().lowercase(java.util.Locale.US)}"

        /**
         * Parses and normalizes either a pasted GitHub URL (e.g. https://github.com/owner/repo/releases)
         * or an `owner/repo` slug into a validated `(owner, repo)` pair. Returns `null` for invalid
         * formats or non-GitHub hosts.
         */
        fun parseInputToSlug(rawInput: String): Pair<String, String>? {
            val trimmed = rawInput.trim()
            if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return null

            val candidate = when {
                trimmed.startsWith("https://", ignoreCase = true) ||
                    trimmed.startsWith("http://", ignoreCase = true) -> trimmed
                trimmed.startsWith("github.com/", ignoreCase = true) ||
                    trimmed.startsWith("www.github.com/", ignoreCase = true) -> "https://$trimmed"
                else -> {
                    val parts = trimmed.trim('/').split('/')
                    if (parts.size != 2) return null
                    val owner = parts[0].trim()
                    val repo = parts[1].trim().removeSuffix(".git")
                    return if (isValidSlug(owner, repo)) owner to repo else null
                }
            }

            return runCatching {
                val uri = java.net.URI(candidate)
                val scheme = uri.scheme?.lowercase(java.util.Locale.US)
                if (scheme != "https" && scheme != "http") return@runCatching null
                val host = uri.host?.lowercase(java.util.Locale.US) ?: return@runCatching null
                if (host !in ALLOWED_GITHUB_HOSTS) return@runCatching null
                val segments = uri.path.orEmpty().trim('/').split('/').filter { it.isNotEmpty() }
                if (segments.size < 2) return@runCatching null
                val owner = segments[0].trim()
                val repo = segments[1].trim().removeSuffix(".git")
                if (owner == "." || owner == ".." || repo == "." || repo == "..") return@runCatching null
                if (isValidSlug(owner, repo)) owner to repo else null
            }.getOrNull()
        }

        fun tokenRefForId(id: String): String = "gh_update_token_${id.trim()}"
    }
}

enum class SourceCheckStatus {
    UPDATE_AVAILABLE,
    UP_TO_DATE,
    SKIPPED_DISABLED,
    SKIPPED_NOT_ALLOWLISTED,
    SKIPPED_DRAFT_OR_PRERELEASE,
    NO_APK_ASSET,
    NO_VERSION_CODE,
    ERROR
}

data class UpdateCandidate(
    val source: UpdateSource,
    val tagName: String,
    val releaseName: String,
    val versionCode: Int,
    val versionName: String,
    val publishedAtEpochMs: Long,
    val publishedAtIso: String,
    val releaseNotes: String,
    val apkAssetName: String,
    val apkDownloadUrl: String,
    val apkAssetApiUrl: String,
    val apkSizeBytes: Long,
    val expectedSha256: String = "",
    val usedAuthToken: Boolean = false,
    val patchAssetName: String = "",
    val patchDownloadUrl: String = "",
    val patchAssetApiUrl: String = "",
    val patchSizeBytes: Long = 0L,
    val patchBaseVersionCode: Int? = null,
    val patchExpectedSha256: String = ""
) {
    val hasMatchingPatch: Boolean
        get() = patchAssetName.isNotBlank() &&
            patchSizeBytes > 0L &&
            (patchDownloadUrl.isNotBlank() || patchAssetApiUrl.isNotBlank()) &&
            (apkSizeBytes <= 0L || patchSizeBytes < apkSizeBytes)
}

data class SourceCheckResult(
    val source: UpdateSource,
    val status: SourceCheckStatus,
    val candidate: UpdateCandidate? = null,
    val message: String = ""
)

data class UpdateCheckSummary(
    val installedVersionCode: Int,
    val installedVersionName: String,
    val checkedAtMs: Long,
    val winner: UpdateCandidate?,
    val results: List<SourceCheckResult>
)

data class VerifiedApkInfo(
    val filePath: String,
    val packageName: String,
    val versionCode: Long,
    val versionName: String,
    val sha256Hex: String,
    val expectedSha256Hex: String,
    val signerMatchesInstalled: Boolean,
    val isUpgrade: Boolean,
    val error: String = "",
    val usedDeltaPatch: Boolean = false,
    val downloadedBytes: Long = 0L
) {
    val isSafeToInstall: Boolean
        get() = error.isEmpty() && signerMatchesInstalled && isUpgrade
}
