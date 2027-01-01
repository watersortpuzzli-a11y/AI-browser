package com.example.domain

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.example.data.security.KeystoreVault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Downloads either a compact SFP1 binary delta patch (applied locally against the installed APK
 * for ~95–98% smaller code updates) or the slim arm64-v8a fallback APK into internal app cache.
 * Verifies SHA-256 integrity, package name (applicationId), upgrade versionCode, and signing
 * certificate match before launching Android's standard user-confirmed installer.
 */
class ApkInstaller(
    private val context: Context,
    private val vault: KeystoreVault,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()
) {
    private val updatesDir: File
        get() = File(context.cacheDir, "updates").apply { mkdirs() }

    suspend fun downloadAndVerify(
        candidate: UpdateCandidate,
        installedVersionCode: Long,
        allowlistKeys: Set<String> = emptySet(),
        onProgress: (Int) -> Unit
    ): VerifiedApkInfo = withContext(Dispatchers.IO) {
        if (allowlistKeys.isNotEmpty() && candidate.source.normalizedKey !in allowlistKeys.map { it.trim().lowercase(Locale.US) }.toSet()) {
            return@withContext VerifiedApkInfo(
                filePath = "",
                packageName = "",
                versionCode = 0L,
                versionName = "",
                sha256Hex = "",
                expectedSha256Hex = candidate.expectedSha256,
                signerMatchesInstalled = false,
                isUpgrade = false,
                error = "Blocked update from non-allowlisted repository (${candidate.source.fullName})."
            )
        }

        // Keep cache clean before starting
        updatesDir.listFiles()?.forEach { runCatching { it.delete() } }

        val token = if (candidate.usedAuthToken && candidate.source.tokenRef.isNotBlank()) {
            vault.getUpdateToken(candidate.source.tokenRef)
        } else null

        val safeApkName = candidate.apkAssetName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "update.apk" }
        val outputApk = File(updatesDir, safeApkName)

        // 1. Fast path: try tiny SFP1 binary delta patch when one matches our installed versionCode
        if (candidate.hasMatchingPatch) {
            val patchInfo = tryDownloadAndApplyPatch(
                candidate = candidate,
                token = token,
                outputApk = outputApk,
                installedVersionCode = installedVersionCode,
                onProgress = onProgress
            )
            if (patchInfo != null && patchInfo.isSafeToInstall) {
                return@withContext patchInfo
            }
            // If patch failed because base APK differed (or truncated), clean up and fall back to slim full APK
            runCatching { outputApk.delete() }
        }

        // 2. Fallback path: download slim arm64-v8a full APK
        val useApiAssetUrl = !token.isNullOrBlank() && UpdateEngine.isAllowedDownloadUrl(candidate.apkAssetApiUrl)
        val targetUrl = if (useApiAssetUrl) candidate.apkAssetApiUrl else candidate.apkDownloadUrl

        val (sha256Hex, downloadedBytes, downloadError) = downloadToFile(
            url = targetUrl,
            token = if (useApiAssetUrl) token else null,
            expectedSize = candidate.apkSizeBytes,
            destFile = outputApk,
            onProgress = onProgress
        )

        if (downloadError != null) {
            runCatching { outputApk.delete() }
            return@withContext VerifiedApkInfo(
                filePath = "",
                packageName = "",
                versionCode = 0L,
                versionName = "",
                sha256Hex = "",
                expectedSha256Hex = candidate.expectedSha256,
                signerMatchesInstalled = false,
                isUpgrade = false,
                error = downloadError
            )
        }

        if (candidate.expectedSha256.isNotBlank() &&
            !sha256Hex.equals(candidate.expectedSha256, ignoreCase = true)
        ) {
            runCatching { outputApk.delete() }
            return@withContext VerifiedApkInfo(
                filePath = "",
                packageName = "",
                versionCode = 0L,
                versionName = "",
                sha256Hex = sha256Hex,
                expectedSha256Hex = candidate.expectedSha256,
                signerMatchesInstalled = false,
                isUpgrade = false,
                error = "SHA-256 integrity check failed. Deleted downloaded APK."
            )
        }

        verifyArchiveAgainstInstalled(
            apkFile = outputApk,
            sha256Hex = sha256Hex,
            expectedSha256Hex = candidate.expectedSha256,
            installedVersionCode = installedVersionCode,
            usedDeltaPatch = false,
            downloadedBytes = downloadedBytes
        )
    }

    private fun tryDownloadAndApplyPatch(
        candidate: UpdateCandidate,
        token: String?,
        outputApk: File,
        installedVersionCode: Long,
        onProgress: (Int) -> Unit
    ): VerifiedApkInfo? {
        val baseApkPath = context.applicationInfo.sourceDir ?: return null
        val baseApkFile = File(baseApkPath)
        if (!baseApkFile.isFile || !baseApkFile.canRead()) return null

        val useApiAssetUrl = !token.isNullOrBlank() && UpdateEngine.isAllowedDownloadUrl(candidate.patchAssetApiUrl)
        val patchUrl = if (useApiAssetUrl) candidate.patchAssetApiUrl else candidate.patchDownloadUrl
        if (!UpdateEngine.isAllowedDownloadUrl(patchUrl)) return null

        val patchFile = File(updatesDir, "delta_update.sfp")
        val (patchSha, downloadedBytes, dlErr) = downloadToFile(
            url = patchUrl,
            token = if (useApiAssetUrl) token else null,
            expectedSize = candidate.patchSizeBytes,
            destFile = patchFile,
            onProgress = { pct -> onProgress((pct * 0.75f).toInt().coerceIn(0, 75)) }
        )

        if (dlErr != null) {
            runCatching { patchFile.delete() }
            return null
        }
        if (candidate.patchExpectedSha256.isNotBlank() &&
            !patchSha.equals(candidate.patchExpectedSha256, ignoreCase = true)
        ) {
            runCatching { patchFile.delete() }
            return null
        }

        val patchResult = DeltaPatchApplier.apply(
            baseApk = baseApkFile,
            patchFile = patchFile,
            outputApk = outputApk,
            expectedBaseVersionCode = candidate.patchBaseVersionCode,
            expectedTargetVersionCode = candidate.versionCode,
            onProgress = { pct -> onProgress(75 + (pct * 0.25f).toInt().coerceIn(0, 25)) }
        )
        runCatching { patchFile.delete() }

        return when (patchResult) {
            is DeltaPatchResult.Success -> {
                if (candidate.expectedSha256.isNotBlank() &&
                    !patchResult.targetSha256Hex.equals(candidate.expectedSha256, ignoreCase = true)
                ) {
                    runCatching { outputApk.delete() }
                    return null
                }
                verifyArchiveAgainstInstalled(
                    apkFile = outputApk,
                    sha256Hex = patchResult.targetSha256Hex,
                    expectedSha256Hex = candidate.expectedSha256,
                    installedVersionCode = installedVersionCode,
                    usedDeltaPatch = true,
                    downloadedBytes = downloadedBytes
                )
            }
            is DeltaPatchResult.Failure -> null
        }
    }

    private data class DownloadResult(val sha256Hex: String, val bytesRead: Long, val error: String?)

    private fun downloadToFile(
        url: String,
        token: String?,
        expectedSize: Long,
        destFile: File,
        onProgress: (Int) -> Unit
    ): DownloadResult {
        if (!UpdateEngine.isAllowedDownloadUrl(url)) {
            return DownloadResult("", 0L, "Blocked untrusted download URL host.")
        }

        val requestBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", "SessionFlow-Android-Updater")
            .header("Accept", if (!token.isNullOrBlank()) "application/octet-stream" else "*/*")
            .get()
        if (!token.isNullOrBlank()) {
            requestBuilder.header("Authorization", "Bearer $token")
        }

        val digest = MessageDigest.getInstance("SHA-256")
        var downloaded = 0L
        val err = runCatching {
            client.newCall(requestBuilder.build()).execute().use { response ->
                if (!response.isSuccessful) {
                    error("Download failed (HTTP ${response.code}).")
                }
                val body = response.body ?: error("Empty download response.")
                val total = if (body.contentLength() > 0) body.contentLength() else expectedSize
                val buffer = ByteArray(16 * 1024)
                body.byteStream().use { input ->
                    FileOutputStream(destFile).use { output ->
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            downloaded += read
                            if (total > 0) {
                                val pct = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                                onProgress(pct)
                            }
                        }
                    }
                }
            }
        }.exceptionOrNull()?.message

        val hex = if (err == null) digest.digest().joinToString("") { "%02x".format(it) } else ""
        return DownloadResult(hex, downloaded, err)
    }

    @Suppress("DEPRECATION")
    private fun verifyArchiveAgainstInstalled(
        apkFile: File,
        sha256Hex: String,
        expectedSha256Hex: String,
        installedVersionCode: Long,
        usedDeltaPatch: Boolean,
        downloadedBytes: Long
    ): VerifiedApkInfo {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }

        val archiveInfo = pm.getPackageArchiveInfo(apkFile.absolutePath, flags)
            ?: run {
                runCatching { apkFile.delete() }
                return VerifiedApkInfo("", "", 0L, "", sha256Hex, expectedSha256Hex, false, false, "Downloaded file is not a valid Android APK.")
            }

        val pkgName = archiveInfo.packageName.orEmpty()
        if (pkgName != context.packageName) {
            runCatching { apkFile.delete() }
            return VerifiedApkInfo("", pkgName, 0L, "", sha256Hex, expectedSha256Hex, false, false, "Package mismatch ($pkgName). Expected ${context.packageName}.")
        }

        val archiveVersionCode = versionCodeOf(archiveInfo)
        val archiveVersionName = archiveInfo.versionName.orEmpty()
        val isUpgrade = archiveVersionCode > installedVersionCode

        val installedInfo = runCatching { pm.getPackageInfo(context.packageName, flags) }.getOrNull()
        val installedSigners = installedInfo?.let { signerFingerprints(it) }.orEmpty()
        val archiveSigners = signerFingerprints(archiveInfo)
        val signerMatch = installedSigners.isNotEmpty() &&
            archiveSigners.isNotEmpty() &&
            installedSigners.intersect(archiveSigners).isNotEmpty()

        val errorMsg = when {
            !signerMatch -> {
                runCatching { apkFile.delete() }
                "Signing certificate mismatch — refused install to protect your Room database, Keystore secrets, and logins."
            }
            !isUpgrade -> {
                runCatching { apkFile.delete() }
                "APK versionCode ($archiveVersionCode) is not newer than installed ($installedVersionCode)."
            }
            else -> ""
        }

        return VerifiedApkInfo(
            filePath = if (errorMsg.isEmpty()) apkFile.absolutePath else "",
            packageName = pkgName,
            versionCode = archiveVersionCode,
            versionName = archiveVersionName,
            sha256Hex = sha256Hex,
            expectedSha256Hex = expectedSha256Hex,
            signerMatchesInstalled = signerMatch,
            isUpgrade = isUpgrade,
            error = errorMsg,
            usedDeltaPatch = usedDeltaPatch,
            downloadedBytes = downloadedBytes
        )
    }

    @Suppress("DEPRECATION")
    private fun signerFingerprints(info: PackageInfo): Set<String> {
        val rawSignatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo ?: return emptySet()
            if (signingInfo.hasMultipleSigners()) signingInfo.apkContentsSigners
            else signingInfo.signingCertificateHistory
        } else {
            info.signatures
        } ?: return emptySet()

        return rawSignatures.mapNotNull { sig ->
            runCatching {
                MessageDigest.getInstance("SHA-256")
                    .digest(sig.toByteArray())
                    .joinToString("") { "%02x".format(it) }
                    .lowercase(Locale.US)
            }.getOrNull()
        }.toSet()
    }

    /**
     * Launches Android's standard user-confirmed system package installer via FileProvider.
     * Never performs silent installation.
     */
    fun launchSystemInstaller(apkFilePath: String): String? {
        val apkFile = File(apkFilePath)
        if (!apkFile.exists()) return "Verified APK file is no longer available. Please download again."

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(permIntent) }
            return "Enable 'Install unknown apps' for SessionFlow, then tap Install Update again."
        }

        return runCatching {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(installIntent)
            null
        }.getOrElse { ex ->
            ex.message ?: "Unable to open Android package installer."
        }
    }

    companion object {
        @Suppress("DEPRECATION")
        fun versionCodeOf(info: PackageInfo): Long =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode
            else info.versionCode.toLong()
    }
}
