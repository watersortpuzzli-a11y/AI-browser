package com.example.domain

import com.example.data.security.KeystoreVault
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/**
 * Multi-source GitHub Releases checker using a strict highest-version-wins rule.
 * Public repositories require NO API key or token. Optional fine-grained read-only
 * tokens for private repos or higher rate limits are read strictly from [KeystoreVault].
 */
class UpdateEngine(
    private val vault: KeystoreVault,
    private val client: OkHttpClient = defaultClient()
) {
    suspend fun checkAllSources(
        sources: List<UpdateSource>,
        installedVersionCode: Int,
        installedVersionName: String,
        allowlistKeys: Set<String> = sources.map { it.normalizedKey }.toSet()
    ): UpdateCheckSummary = withContext(Dispatchers.IO) {
        val normalizedAllowlist = allowlistKeys.map { it.trim().lowercase(Locale.US) }.toSet()
        val results = coroutineScope {
            sources.map { source ->
                async { checkSingleSource(source, installedVersionCode, normalizedAllowlist) }
            }.awaitAll()
        }

        val validCandidates = results
            .filter { it.status == SourceCheckStatus.UPDATE_AVAILABLE && it.candidate != null }
            .mapNotNull { it.candidate }

        val winner = selectWinner(installedVersionCode, validCandidates, normalizedAllowlist)
        UpdateCheckSummary(
            installedVersionCode = installedVersionCode,
            installedVersionName = installedVersionName,
            checkedAtMs = System.currentTimeMillis(),
            winner = winner,
            results = results
        )
    }

    private fun checkSingleSource(
        source: UpdateSource,
        installedVersionCode: Int,
        normalizedAllowlist: Set<String>
    ): SourceCheckResult {
        if (!source.isValid()) {
            return SourceCheckResult(source, SourceCheckStatus.ERROR, message = "Invalid owner/repo format")
        }
        if (source.normalizedKey !in normalizedAllowlist) {
            return SourceCheckResult(source, SourceCheckStatus.SKIPPED_NOT_ALLOWLISTED, message = "Ignored — not on trusted allowlist")
        }
        if (!source.enabled) {
            return SourceCheckResult(source, SourceCheckStatus.SKIPPED_DISABLED, message = "Disabled")
        }

        val apiUrl = "https://api.github.com/repos/${source.owner.trim()}/${source.repo.trim()}/releases/latest"
        val optionalToken = if (source.tokenRef.isNotBlank()) vault.getUpdateToken(source.tokenRef) else null
        val usedAuth = !optionalToken.isNullOrBlank()

        val requestBuilder = Request.Builder()
            .url(apiUrl)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "SessionFlow-Android-Updater")
            .get()

        if (usedAuth) {
            requestBuilder.header("Authorization", "Bearer $optionalToken")
        }

        return runCatching {
            client.newCall(requestBuilder.build()).execute().use { response ->
                when (response.code) {
                    in 200..299 -> {
                        val body = response.body?.string().orEmpty()
                        parseReleaseJson(source, body, installedVersionCode, usedAuth)
                    }
                    401 -> SourceCheckResult(source, SourceCheckStatus.ERROR, message = "HTTP 401 — check token")
                    403 -> SourceCheckResult(source, SourceCheckStatus.ERROR, message = "HTTP 403 — rate limit or access denied")
                    404 -> SourceCheckResult(source, SourceCheckStatus.ERROR, message = "HTTP 404 — no release or private repo")
                    else -> SourceCheckResult(source, SourceCheckStatus.ERROR, message = "HTTP ${response.code}")
                }
            }
        }.getOrElse { ex ->
            SourceCheckResult(
                source = source,
                status = SourceCheckStatus.ERROR,
                message = ex.message?.take(80).orEmpty().ifBlank { "Network error" }
            )
        }
    }

    companion object {
        private val moshi: Moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
        private val mapAdapter = moshi.adapter<Map<String, Any?>>(
            Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java)
        )

        private val EXPLICIT_VERSION_CODE_REGEX = Regex(
            pattern = """versionCode\s*[:=]\s*(\d+)""",
            option = RegexOption.IGNORE_CASE
        )
        private val V_ONE_ZERO_TAG_REGEX = Regex("""^v?1\.0\.(\d+)$""", RegexOption.IGNORE_CASE)
        private val SEMVER_TAG_REGEX = Regex("""^v?(\d+)\.(\d+)\.(\d+)$""", RegexOption.IGNORE_CASE)

        val ALLOWED_DOWNLOAD_HOSTS: Set<String> = setOf(
            "github.com",
            "api.github.com",
            "objects.githubusercontent.com",
            "release-assets.githubusercontent.com"
        )

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()

        fun isAllowedDownloadUrl(rawUrl: String?): Boolean {
            if (rawUrl.isNullOrBlank()) return false
            return runCatching {
                val uri = URI(rawUrl.trim())
                if (!uri.scheme.equals("https", ignoreCase = true)) return@runCatching false
                val host = uri.host?.lowercase(Locale.US) ?: return@runCatching false
                host in ALLOWED_DOWNLOAD_HOSTS
            }.getOrDefault(false)
        }

        /**
         * Determines a comparable integer versionCode from release metadata.
         * Priority order:
         * 1. Explicit `versionCode: N` or `versionCode=N` in release body or title (emitted by our CI workflow).
         * 2. `v1.0.N` tag matching CI's `versionCode = github.run_number` convention.
         * 3. Standard semantic `vM.m.p` -> `M * 10000 + m * 100 + p`.
         */
        fun parseVersionCode(
            tagName: String,
            releaseName: String = "",
            releaseBody: String = ""
        ): Int? {
            val fromBody = EXPLICIT_VERSION_CODE_REGEX.find(releaseBody)?.groupValues?.getOrNull(1)?.toIntOrNull()
            if (fromBody != null && fromBody > 0) return fromBody

            val fromName = EXPLICIT_VERSION_CODE_REGEX.find(releaseName)?.groupValues?.getOrNull(1)?.toIntOrNull()
            if (fromName != null && fromName > 0) return fromName

            val cleanTag = tagName.trim()
            val oneZero = V_ONE_ZERO_TAG_REGEX.matchEntire(cleanTag)?.groupValues?.getOrNull(1)?.toIntOrNull()
            if (oneZero != null && oneZero > 0) return oneZero

            val semver = SEMVER_TAG_REGEX.matchEntire(cleanTag)
            if (semver != null) {
                val major = semver.groupValues[1].toIntOrNull() ?: return null
                val minor = semver.groupValues[2].toIntOrNull() ?: return null
                val patch = semver.groupValues[3].toIntOrNull() ?: return null
                val computed = major * 10_000 + minor * 100 + patch
                return computed.takeIf { it > 0 }
            }
            return null
        }

        fun parseIso8601Utc(raw: String?): Long {
            if (raw.isNullOrBlank()) return 0L
            val patterns = listOf(
                "yyyy-MM-dd'T'HH:mm:ss'Z'",
                "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'"
            )
            for (p in patterns) {
                val parsed = runCatching {
                    SimpleDateFormat(p, Locale.US).apply {
                        timeZone = TimeZone.getTimeZone("UTC")
                    }.parse(raw.trim())?.time
                }.getOrNull()
                if (parsed != null) return parsed
            }
            return 0L
        }

        @Suppress("UNCHECKED_CAST")
        fun parseReleaseJson(
            source: UpdateSource,
            rawJson: String,
            installedVersionCode: Int,
            usedAuthToken: Boolean = false
        ): SourceCheckResult {
            val map = runCatching { mapAdapter.fromJson(rawJson) }.getOrNull()
                ?: return SourceCheckResult(source, SourceCheckStatus.ERROR, message = "Malformed release JSON")

            val isDraft = (map["draft"] as? Boolean) ?: false
            val isPrerelease = (map["prerelease"] as? Boolean) ?: false
            if (isDraft || isPrerelease) {
                return SourceCheckResult(
                    source = source,
                    status = SourceCheckStatus.SKIPPED_DRAFT_OR_PRERELEASE,
                    message = if (isDraft) "Skipped draft release" else "Skipped prerelease"
                )
            }

            val tagName = (map["tag_name"] as? String).orEmpty().trim()
            val releaseName = (map["name"] as? String).orEmpty().trim()
            val body = (map["body"] as? String).orEmpty()
            val publishedIso = (map["published_at"] as? String).orEmpty()
            val publishedMs = parseIso8601Utc(publishedIso)

            val versionCode = parseVersionCode(tagName, releaseName, body)
                ?: return SourceCheckResult(
                    source = source,
                    status = SourceCheckStatus.NO_VERSION_CODE,
                    message = "Could not parse versionCode from '$tagName'"
                )

            val assets = (map["assets"] as? List<Map<String, Any?>>).orEmpty()
            val apkAsset = pickBestApkAsset(assets)
                ?: return SourceCheckResult(
                    source = source,
                    status = SourceCheckStatus.NO_APK_ASSET,
                    message = "No HTTPS .apk asset found in $tagName"
                )

            val assetName = (apkAsset["name"] as? String).orEmpty().ifBlank { "SessionFlow.apk" }
            val downloadUrl = (apkAsset["browser_download_url"] as? String).orEmpty()
            val assetApiUrl = (apkAsset["url"] as? String).orEmpty()
            val sizeBytes = (apkAsset["size"] as? Number)?.toLong() ?: 0L
            val rawDigest = (apkAsset["digest"] as? String).orEmpty()
            val expectedSha256 = rawDigest.removePrefix("sha256:").trim()
                .takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F' } }
                ?.lowercase(Locale.US)
                .orEmpty()

            if (!isAllowedDownloadUrl(downloadUrl) && !isAllowedDownloadUrl(assetApiUrl)) {
                return SourceCheckResult(
                    source = source,
                    status = SourceCheckStatus.ERROR,
                    message = "Blocked untrusted APK download host"
                )
            }

            val patchAsset = pickMatchingPatchAsset(assets, installedVersionCode, versionCode)
            val patchName = patchAsset?.let { (it["name"] as? String).orEmpty() }.orEmpty()
            val patchDlUrl = patchAsset?.let { (it["browser_download_url"] as? String).orEmpty() }
                ?.takeIf { isAllowedDownloadUrl(it) }.orEmpty()
            val patchApiUrl = patchAsset?.let { (it["url"] as? String).orEmpty() }
                ?.takeIf { isAllowedDownloadUrl(it) }.orEmpty()
            val patchSize = patchAsset?.let { (it["size"] as? Number)?.toLong() ?: 0L } ?: 0L
            val patchRawDigest = patchAsset?.let { (it["digest"] as? String).orEmpty() }.orEmpty()
            val patchSha256 = patchRawDigest.removePrefix("sha256:").trim()
                .takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F' } }
                ?.lowercase(Locale.US)
                .orEmpty()
            val patchBaseCode = if (patchName.isNotBlank() && (patchDlUrl.isNotBlank() || patchApiUrl.isNotBlank())) {
                installedVersionCode
            } else null

            val versionName = tagName.removePrefix("v").removePrefix("V").ifBlank { releaseName.ifBlank { "1.0.$versionCode" } }
            val candidate = UpdateCandidate(
                source = source,
                tagName = tagName,
                releaseName = releaseName.ifBlank { tagName },
                versionCode = versionCode,
                versionName = versionName,
                publishedAtEpochMs = publishedMs,
                publishedAtIso = publishedIso,
                releaseNotes = body.trim().take(1200),
                apkAssetName = assetName,
                apkDownloadUrl = downloadUrl,
                apkAssetApiUrl = assetApiUrl,
                apkSizeBytes = sizeBytes,
                expectedSha256 = expectedSha256,
                usedAuthToken = usedAuthToken,
                patchAssetName = if (patchBaseCode != null) patchName else "",
                patchDownloadUrl = patchDlUrl,
                patchAssetApiUrl = patchApiUrl,
                patchSizeBytes = if (patchBaseCode != null) patchSize else 0L,
                patchBaseVersionCode = patchBaseCode,
                patchExpectedSha256 = patchSha256
            )

            return if (versionCode > installedVersionCode) {
                SourceCheckResult(
                    source = source,
                    status = SourceCheckStatus.UPDATE_AVAILABLE,
                    candidate = candidate,
                    message = if (candidate.hasMatchingPatch) {
                        "Delta patch ready: $tagName (${"%.1f".format(candidate.patchSizeBytes / (1024f * 1024f))} MB)"
                    } else {
                        "Update found: $tagName (code $versionCode)"
                    }
                )
            } else {
                SourceCheckResult(
                    source = source,
                    status = SourceCheckStatus.UP_TO_DATE,
                    candidate = candidate,
                    message = "Up to date ($tagName, code $versionCode)"
                )
            }
        }

        private val PATCH_NAME_REGEX = Regex("""from-(\d+)-to-(\d+)\.sfp$""", RegexOption.IGNORE_CASE)

        private fun pickMatchingPatchAsset(
            assets: List<Map<String, Any?>>,
            installedVersionCode: Int,
            targetVersionCode: Int
        ): Map<String, Any?>? = assets.firstOrNull { asset ->
            val name = (asset["name"] as? String).orEmpty()
            val match = PATCH_NAME_REGEX.find(name) ?: return@firstOrNull false
            val base = match.groupValues[1].toIntOrNull()
            val target = match.groupValues[2].toIntOrNull()
            base == installedVersionCode && target == targetVersionCode
        }

        private fun pickBestApkAsset(assets: List<Map<String, Any?>>): Map<String, Any?>? {
            val apks = assets.filter { asset ->
                val name = (asset["name"] as? String).orEmpty().lowercase(Locale.US)
                name.endsWith(".apk")
            }
            if (apks.isEmpty()) return null
            return apks.firstOrNull { (it["name"] as? String).orEmpty().contains("arm64", ignoreCase = true) }
                ?: apks.firstOrNull { (it["name"] as? String).orEmpty().contains("sessionflow", ignoreCase = true) }
                ?: apks.first()
        }

        /**
         * Highest-version-wins selector across all configured sources.
         * Never returns downgrades or equal versionCodes.
         * Tie-breakers: newest published_at, then highest source.priority, then alphabetical fullName.
         */
        fun selectWinner(
            installedVersionCode: Int,
            candidates: List<UpdateCandidate>,
            allowlistKeys: Set<String>? = null
        ): UpdateCandidate? {
            val normalizedAllowlist = allowlistKeys?.map { it.trim().lowercase(Locale.US) }?.toSet()
            return candidates
                .filter { cand ->
                    cand.versionCode > installedVersionCode &&
                        (normalizedAllowlist == null || cand.source.normalizedKey in normalizedAllowlist)
                }
                .maxWithOrNull(
                    compareBy<UpdateCandidate>(
                        { it.versionCode },
                        { it.publishedAtEpochMs },
                        { it.source.priority }
                    ).thenByDescending { it.source.fullName.lowercase(Locale.US) }
                )
        }
    }
}
