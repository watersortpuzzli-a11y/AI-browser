package com.example

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.RepoMutationResult
import com.example.data.local.SessionFlowDatabase
import com.example.data.local.UpdateSourceStore
import com.example.data.security.KeystoreVault
import com.example.domain.SourceCheckStatus
import com.example.domain.UpdateCandidate
import com.example.domain.UpdateEngine
import com.example.domain.UpdateSource
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class UpdateEngineTest {

    private fun source(
        id: String = "s1",
        owner: String = "octocat",
        repo: String = "sessionflow",
        priority: Int = 0
    ) = UpdateSource(id = id, owner = owner, repo = repo, priority = priority, enabled = true)

    private fun candidate(
        owner: String = "octocat",
        repo: String = "sessionflow",
        versionCode: Int,
        publishedAtMs: Long = 1_000L,
        priority: Int = 0
    ) = UpdateCandidate(
        source = source(id = "${owner}_$repo", owner = owner, repo = repo, priority = priority),
        tagName = "v1.0.$versionCode",
        releaseName = "SessionFlow v1.0.$versionCode",
        versionCode = versionCode,
        versionName = "1.0.$versionCode",
        publishedAtEpochMs = publishedAtMs,
        publishedAtIso = "2026-12-31T00:00:00Z",
        releaseNotes = "",
        apkAssetName = "SessionFlow-debug-v1.0.$versionCode.apk",
        apkDownloadUrl = "https://github.com/$owner/$repo/releases/download/v1.0.$versionCode/app.apk",
        apkAssetApiUrl = "https://api.github.com/repos/$owner/$repo/releases/assets/123",
        apkSizeBytes = 10_000_000L
    )

    @Test
    fun parseInputToSlug_normalizesUrlsAndRejectsInvalidOrNonGitHub() {
        val expected = "watersortpuzzli-a11y" to "AI-browser"
        assertEquals(expected, UpdateSource.parseInputToSlug("watersortpuzzli-a11y/AI-browser"))
        assertEquals(expected, UpdateSource.parseInputToSlug("https://github.com/watersortpuzzli-a11y/AI-browser"))
        assertEquals(expected, UpdateSource.parseInputToSlug("https://github.com/watersortpuzzli-a11y/AI-browser/"))
        assertEquals(expected, UpdateSource.parseInputToSlug("https://github.com/watersortpuzzli-a11y/AI-browser.git"))
        assertEquals(expected, UpdateSource.parseInputToSlug("https://github.com/watersortpuzzli-a11y/AI-browser/releases/latest"))
        assertEquals(expected, UpdateSource.parseInputToSlug("http://www.github.com/watersortpuzzli-a11y/AI-browser/tree/main"))
        assertEquals(expected, UpdateSource.parseInputToSlug("github.com/watersortpuzzli-a11y/AI-browser"))

        assertNull(UpdateSource.parseInputToSlug(""))
        assertNull(UpdateSource.parseInputToSlug("onlyowner"))
        assertNull(UpdateSource.parseInputToSlug("a/b/c"))
        assertNull(UpdateSource.parseInputToSlug("https://gitlab.com/watersortpuzzli-a11y/AI-browser"))
        assertNull(UpdateSource.parseInputToSlug("https://evil.example/github.com/a/b"))
        assertNull(UpdateSource.parseInputToSlug("https://github.com/onlyowner"))
        assertNull(UpdateSource.parseInputToSlug("owner with space/repo"))
        assertNull(UpdateSource.parseInputToSlug("https://github.com/../repo"))
    }

    @Test
    fun updateSource_validatesGitHubSlugsStrictly() {
        assertTrue(UpdateSource.isValidSlug("octocat", "sessionflow"))
        assertTrue(UpdateSource.isValidSlug("my-org-123", "SessionFlow_Android.v2"))
        assertTrue(UpdateSource.isValidSlug("watersortpuzzli-a11y", "AI-browser"))

        assertFalse(UpdateSource.isValidSlug("", "repo"))
        assertFalse(UpdateSource.isValidSlug("owner", ""))
        assertFalse(UpdateSource.isValidSlug("-badowner", "repo"))
        assertFalse(UpdateSource.isValidSlug("badowner-", "repo"))
        assertFalse(UpdateSource.isValidSlug("owner/evil", "repo"))
        assertFalse(UpdateSource.isValidSlug("owner", "repo/../../etc"))
    }

    @Test
    fun isAllowedDownloadUrl_enforcesHttpsGitHubHosts() {
        assertTrue(UpdateEngine.isAllowedDownloadUrl("https://github.com/a/b/releases/download/v1/app.apk"))
        assertTrue(UpdateEngine.isAllowedDownloadUrl("https://api.github.com/repos/a/b/releases/assets/1"))
        assertTrue(UpdateEngine.isAllowedDownloadUrl("https://objects.githubusercontent.com/bucket/app.apk"))
        assertTrue(UpdateEngine.isAllowedDownloadUrl("https://release-assets.githubusercontent.com/bucket/app.apk"))

        assertFalse(UpdateEngine.isAllowedDownloadUrl("http://github.com/a/b/releases/download/v1/app.apk"))
        assertFalse(UpdateEngine.isAllowedDownloadUrl("https://evil.example.com/app.apk"))
        assertFalse(UpdateEngine.isAllowedDownloadUrl("https://github.com.evil.com/app.apk"))
        assertFalse(UpdateEngine.isAllowedDownloadUrl(""))
        assertFalse(UpdateEngine.isAllowedDownloadUrl(null))
    }

    @Test
    fun parseVersionCode_prioritizesExplicitMetadataThenTags() {
        assertEquals(
            42,
            UpdateEngine.parseVersionCode(
                tagName = "v1.0.5",
                releaseName = "Release versionCode=19",
                releaseBody = "versionCode: 42\nversionName: 1.0.42"
            )
        )
        assertEquals(19, UpdateEngine.parseVersionCode("custom", "SessionFlow versionCode=19", ""))
        assertEquals(7, UpdateEngine.parseVersionCode(tagName = "v1.0.7"))
        assertEquals(20103, UpdateEngine.parseVersionCode(tagName = "v2.1.3"))
        assertNull(UpdateEngine.parseVersionCode(tagName = "nightly-latest"))
        assertNull(UpdateEngine.parseVersionCode(tagName = "v0.0.0"))
    }

    @Test
    fun parseReleaseJson_filtersInvalidReleasesAndExtractsSha256() {
        val draftJson = """{"draft": true, "prerelease": false, "tag_name": "v1.0.10", "assets": []}"""
        assertEquals(
            SourceCheckStatus.SKIPPED_DRAFT_OR_PRERELEASE,
            UpdateEngine.parseReleaseJson(source(), draftJson, installedVersionCode = 1).status
        )

        val preJson = """{"draft": false, "prerelease": true, "tag_name": "v1.0.10", "assets": []}"""
        assertEquals(
            SourceCheckStatus.SKIPPED_DRAFT_OR_PRERELEASE,
            UpdateEngine.parseReleaseJson(source(), preJson, installedVersionCode = 1).status
        )

        val digest = "a".repeat(64)
        val validJson = """
            {
              "draft": false,
              "prerelease": false,
              "tag_name": "v1.0.12",
              "name": "SessionFlow v1.0.12",
              "body": "versionCode: 12\nversionName: 1.0.12\napplicationId: com.aistudio.sessionflow.qrmxpk",
              "published_at": "2026-12-31T12:00:00Z",
              "assets": [
                {
                  "name": "SessionFlow-arm64-v8a-v1.0.12.apk",
                  "browser_download_url": "https://github.com/octocat/sessionflow/releases/download/v1.0.12/arm64.apk",
                  "url": "https://api.github.com/repos/octocat/sessionflow/releases/assets/2",
                  "size": 2000,
                  "digest": "sha256:$digest"
                }
              ]
            }
        """.trimIndent()

        val upgrade = UpdateEngine.parseReleaseJson(source(), validJson, installedVersionCode = 11)
        assertEquals(SourceCheckStatus.UPDATE_AVAILABLE, upgrade.status)
        assertEquals(12, upgrade.candidate?.versionCode)
        assertEquals(digest, upgrade.candidate?.expectedSha256)

        val downgrade = UpdateEngine.parseReleaseJson(source(), validJson, installedVersionCode = 20)
        assertEquals(SourceCheckStatus.UP_TO_DATE, downgrade.status)
    }

    @Test
    fun selectWinner_enforcesAllowlistAndHighestVersionRule() {
        val allowed = candidate(owner = "watersortpuzzli-a11y", repo = "AI-browser", versionCode = 12)
        val untrusted = candidate(owner = "attacker", repo = "fake-fork", versionCode = 999)

        val winner = UpdateEngine.selectWinner(
            installedVersionCode = 10,
            candidates = listOf(allowed, untrusted),
            allowlistKeys = setOf("watersortpuzzli-a11y/ai-browser")
        )
        assertEquals("watersortpuzzli-a11y/AI-browser", winner?.source?.fullName)

        // Highest versionCode wins among allowlisted repos
        val mirror = candidate(owner = "trusted-mirror", repo = "SessionFlow", versionCode = 15, publishedAtMs = 1_000L, priority = 0)
        val official = candidate(owner = "watersortpuzzli-a11y", repo = "AI-browser", versionCode = 12, publishedAtMs = 9_000L, priority = 100)
        val bothAllowedWinner = UpdateEngine.selectWinner(
            installedVersionCode = 10,
            candidates = listOf(official, mirror),
            allowlistKeys = setOf("watersortpuzzli-a11y/ai-browser", "trusted-mirror/sessionflow")
        )
        assertEquals("trusted-mirror/SessionFlow", bothAllowedWinner?.source?.fullName)

        // Tie-break: publishedAt -> priority -> alphabetical slug
        val tieWinner = UpdateEngine.selectWinner(
            installedVersionCode = 1,
            candidates = listOf(
                candidate(owner = "zeta", repo = "app", versionCode = 12, publishedAtMs = 2_000L, priority = 10),
                candidate(owner = "alpha", repo = "app", versionCode = 12, publishedAtMs = 2_000L, priority = 10)
            )
        )
        assertEquals("alpha/app", tieWinner?.source?.fullName)
    }

    @Test
    fun checkAllSources_skipsNonAllowlistedRepository() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val engine = UpdateEngine(KeystoreVault(context))
        val untrusted = source(id = "u1", owner = "stranger", repo = "repo")
        val summary = engine.checkAllSources(
            sources = listOf(untrusted),
            installedVersionCode = 1,
            installedVersionName = "1.0",
            allowlistKeys = setOf("watersortpuzzli-a11y/ai-browser")
        )
        assertNull(summary.winner)
        assertEquals(SourceCheckStatus.SKIPPED_NOT_ALLOWLISTED, summary.results.single().status)
    }

    @Test
    fun updateSourceStore_seedsDefaultAllowlistAndRejectsDuplicatesInRoom() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val db = Room.inMemoryDatabaseBuilder(context, SessionFlowDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val store = UpdateSourceStore(context, db.updateRepositoryDao())
            val seeded = store.getAll()
            assertEquals(1, seeded.size)
            assertEquals("watersortpuzzli-a11y/AI-browser", seeded.first().fullName)
            assertTrue(seeded.first().enabled)

            // Reject case-insensitive duplicate pasted as full URL
            val dup = store.addFromInput("https://github.com/WATERSORTPUZZLI-A11Y/ai-browser/releases")
            assertTrue(dup is RepoMutationResult.Error)

            // Accept new valid GitHub URL & normalize it
            val added = store.addFromInput("https://github.com/octocat/sessionflow.git")
            assertTrue(added is RepoMutationResult.Success)
            assertEquals("octocat/sessionflow", (added as RepoMutationResult.Success).source.fullName)

            // Toggle disable & remove
            store.setEnabled(added.source.id, false)
            assertFalse(store.getAll().first { it.id == added.source.id }.enabled)

            store.remove(added.source.id)
            assertEquals(1, store.getAll().size)

            // Reset restores default seed
            store.remove(seeded.first().id)
            assertTrue(store.getAll().isEmpty())
            val reset = store.resetToDefaults()
            assertEquals("watersortpuzzli-a11y/AI-browser", reset.single().fullName)
        } finally {
            db.close()
        }
    }

    @Test
    fun parseReleaseJson_detectsMatchingDeltaPatchAssetOnly() {
        val patchSha = "b".repeat(64)
        val json = """
            {
              "draft": false,
              "prerelease": false,
              "tag_name": "v1.0.7",
              "body": "versionCode: 7\nversionName: 1.0.7\napplicationId: com.aistudio.sessionflow.qrmxpk",
              "assets": [
                {
                  "name": "SessionFlow-arm64-v8a-v1.0.7.apk",
                  "browser_download_url": "https://github.com/octocat/sessionflow/releases/download/v1.0.7/app.apk",
                  "url": "https://api.github.com/repos/octocat/sessionflow/releases/assets/1",
                  "size": 190000000
                },
                {
                  "name": "SessionFlow-patch-from-6-to-7.sfp",
                  "browser_download_url": "https://github.com/octocat/sessionflow/releases/download/v1.0.7/patch.sfp",
                  "url": "https://api.github.com/repos/octocat/sessionflow/releases/assets/2",
                  "size": 4200000,
                  "digest": "sha256:$patchSha"
                }
              ]
            }
        """.trimIndent()

        val matching = UpdateEngine.parseReleaseJson(source(), json, installedVersionCode = 6).candidate!!
        assertTrue(matching.hasMatchingPatch)
        assertEquals("SessionFlow-patch-from-6-to-7.sfp", matching.patchAssetName)
        assertEquals(6, matching.patchBaseVersionCode)
        assertEquals(patchSha, matching.patchExpectedSha256)

        val skippedVersion = UpdateEngine.parseReleaseJson(source(), json, installedVersionCode = 5).candidate!!
        assertFalse(skippedVersion.hasMatchingPatch)
        assertEquals("", skippedVersion.patchAssetName)
    }

    @Test
    fun deltaPatchApplier_reconstructsExactBytesAndRejectsTamperedBase() {
        val tempDir = java.nio.file.Files.createTempDirectory("sfp_test").toFile()
        try {
            val baseFile = java.io.File(tempDir, "base.apk")
            val targetFile = java.io.File(tempDir, "target.apk")
            val patchFile = java.io.File(tempDir, "update.sfp")
            val outFile = java.io.File(tempDir, "rebuilt.apk")

            val sharedPrefix = "UNMODIFIED_NATIVE_LIBRARY_BLOCK_".repeat(2000).toByteArray()
            val oldTail = "OLD_DEX_CODE_V6".toByteArray()
            val newTail = "NEW_DEX_CODE_V7_UPDATED".toByteArray()

            baseFile.writeBytes(sharedPrefix + oldTail)
            targetFile.writeBytes(sharedPrefix + newTail)

            val baseSha = com.example.domain.DeltaPatchApplier.sha256File(baseFile)
            val targetSha = com.example.domain.DeltaPatchApplier.sha256File(targetFile)
            val compressedTail = java.io.ByteArrayOutputStream().also { baos ->
                java.util.zip.GZIPOutputStream(baos).use { it.write(newTail) }
            }.toByteArray()

            java.io.DataOutputStream(java.io.FileOutputStream(patchFile)).use { dos ->
                dos.write("SFP1".toByteArray())
                dos.writeInt(6)
                dos.writeInt(7)
                dos.write(baseSha)
                dos.write(targetSha)
                dos.writeLong(targetFile.length())
                dos.writeInt(2) // COPY + LITERAL_GZIP
                dos.writeByte(1)
                dos.writeLong(0L)
                dos.writeLong(sharedPrefix.size.toLong())
                dos.writeByte(2)
                dos.writeInt(compressedTail.size)
                dos.write(compressedTail)
            }

            val ok = com.example.domain.DeltaPatchApplier.apply(
                baseApk = baseFile,
                patchFile = patchFile,
                outputApk = outFile,
                expectedBaseVersionCode = 6,
                expectedTargetVersionCode = 7
            )
            assertTrue(ok is com.example.domain.DeltaPatchResult.Success)
            assertTrue(targetFile.readBytes().contentEquals(outFile.readBytes()))

            // Tampered base must fail cleanly and delete output
            baseFile.writeBytes(sharedPrefix + "WRONG_BASE".toByteArray())
            val fail = com.example.domain.DeltaPatchApplier.apply(
                baseApk = baseFile,
                patchFile = patchFile,
                outputApk = outFile,
                expectedBaseVersionCode = 6,
                expectedTargetVersionCode = 7
            )
            assertTrue(fail is com.example.domain.DeltaPatchResult.Failure)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
