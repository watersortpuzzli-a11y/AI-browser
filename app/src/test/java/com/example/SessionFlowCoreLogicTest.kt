package com.example

import com.example.data.local.AuditLogEntity
import com.example.data.local.AuditSanitizer
import com.example.data.local.QueueItemEntity
import com.example.data.local.WorkflowRuleEntity
import com.example.data.model.QueueItemState
import com.example.data.model.WorkflowMode
import com.example.data.security.KeystoreVault
import com.example.domain.OriginValidator
import com.example.domain.QueueEngine
import com.example.domain.TargetParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class SessionFlowCoreLogicTest {

    private fun sampleRule(
        mode: WorkflowMode = WorkflowMode.UNFOLLOW,
        dailyCap: Int = 40,
        dailyCompleted: Int = 0,
        minJitter: Int = 18,
        maxJitter: Int = 42,
        breakerLimit: Int = 3
    ) = WorkflowRuleEntity(
        mode = mode.name,
        batchSize = 15,
        minJitterSec = minJitter,
        maxJitterSec = maxJitter,
        dailyCap = dailyCap,
        dailyCompletedCount = dailyCompleted,
        dailyWindowDate = "2026-12-31",
        circuitBreakerLimit = breakerLimit
    )

    private fun sampleItem(
        handle: String = "creator_one",
        state: QueueItemState = QueueItemState.PENDING,
        attempts: Int = 0,
        nextEligibleAtMs: Long = 0L
    ) = QueueItemEntity(
        id = 1L,
        platformKey = "tiktok",
        normalizedHandle = handle,
        displayHandle = "@$handle",
        mode = WorkflowMode.UNFOLLOW.name,
        state = state.name,
        attemptCount = attempts,
        nextEligibleAtMs = nextEligibleAtMs
    )

    @Test
    fun `backoff scales exponentially with status multiplier and respects cap`() {
        val base = QueueEngine.computeBackoffMs(attemptCount = 1, statusCode = 500)
        val second = QueueEngine.computeBackoffMs(attemptCount = 2, statusCode = 500)
        val rateLimited = QueueEngine.computeBackoffMs(attemptCount = 1, statusCode = 429)
        val forbidden = QueueEngine.computeBackoffMs(attemptCount = 1, statusCode = 403)
        val capped = QueueEngine.computeBackoffMs(attemptCount = 15, statusCode = 429)

        assertEquals(30_000L, base)
        assertEquals(60_000L, second)
        assertEquals(60_000L, rateLimited)
        assertEquals(90_000L, forbidden)
        assertEquals(QueueEngine.MAX_BACKOFF_MS, capped)
    }

    @Test
    fun `jitter delay stays strictly inside configured min and max bounds`() {
        val rng = Random(42)
        repeat(50) {
            val delay = QueueEngine.computeJitterDelayMs(minJitterSec = 15, maxJitterSec = 30, random = rng)
            assertTrue("Delay $delay below min", delay >= 15_000L)
            assertTrue("Delay $delay above max", delay <= 30_000L)
        }
    }

    @Test
    fun `circuit breaker trips after N consecutive blocks and resets on success`() {
        val rule = sampleRule(breakerLimit = 3)
        val item = sampleItem()
        val now = 1_000_000L

        val firstBlock = QueueEngine.evaluateTransition(item, rule, statusCode = 429, isChallengeDetected = false, currentConsecutiveErrors = 0, nowMs = now)
        assertEquals(QueueItemState.COOLDOWN, firstBlock.nextState)
        assertFalse(firstBlock.shouldTripBreaker)
        assertEquals(1, firstBlock.newConsecutiveErrors)

        val secondBlock = QueueEngine.evaluateTransition(item, rule, statusCode = 403, isChallengeDetected = false, currentConsecutiveErrors = firstBlock.newConsecutiveErrors, nowMs = now)
        assertFalse(secondBlock.shouldTripBreaker)
        assertEquals(2, secondBlock.newConsecutiveErrors)

        val thirdBlock = QueueEngine.evaluateTransition(item, rule, statusCode = 429, isChallengeDetected = false, currentConsecutiveErrors = secondBlock.newConsecutiveErrors, nowMs = now)
        assertTrue(thirdBlock.shouldTripBreaker)
        assertEquals(QueueItemState.NEEDS_USER, thirdBlock.nextState)
        assertEquals(3, thirdBlock.newConsecutiveErrors)

        val recovered = QueueEngine.evaluateTransition(item, rule, statusCode = 200, isChallengeDetected = false, currentConsecutiveErrors = 2, nowMs = now)
        assertEquals(QueueItemState.DONE, recovered.nextState)
        assertEquals(0, recovered.newConsecutiveErrors)
        assertFalse(recovered.shouldTripBreaker)
    }

    @Test
    fun `challenge and 401 always require user intervention`() {
        val rule = sampleRule(breakerLimit = 5)
        val item = sampleItem()

        val challenge = QueueEngine.evaluateTransition(item, rule, statusCode = 200, isChallengeDetected = true, currentConsecutiveErrors = 0, nowMs = 1000L)
        assertEquals(QueueItemState.NEEDS_USER, challenge.nextState)
        assertTrue(challenge.isBlockOrChallenge)

        val unauth = QueueEngine.evaluateTransition(item, rule, statusCode = 401, isChallengeDetected = false, currentConsecutiveErrors = 0, nowMs = 1000L)
        assertEquals(QueueItemState.NEEDS_USER, unauth.nextState)
    }

    @Test
    fun `quota guard and override warnings trigger properly`() {
        val safeRule = sampleRule(dailyCap = 40, dailyCompleted = 39, minJitter = 18)
        assertFalse(QueueEngine.isQuotaReached(safeRule))
        assertFalse(QueueEngine.requiresOverrideWarning(WorkflowMode.UNFOLLOW, safeRule))

        val maxedRule = safeRule.copy(dailyCompletedCount = 40)
        assertTrue(QueueEngine.isQuotaReached(maxedRule))

        val riskyRule = safeRule.copy(dailyCap = 90)
        assertTrue(QueueEngine.requiresOverrideWarning(WorkflowMode.UNFOLLOW, riskyRule))
    }

    @Test
    fun `target parser deduplicates normalizes URLs filters whitelist and rejects invalid tokens`() {
        val raw = """
            handle
            # comment line
            @AlphaCreator
            https://www.tiktok.com/@alphaCreator?lang=en
            beta_studio, @GAMMA.dev
            @protected_vip
            existing_user
            javascript:alert(1)
            <script>bad</script>
            https://www.tiktok.com/explore
        """.trimIndent()

        val result = TargetParser.parseBatch(
            rawText = raw,
            existingHandles = setOf("existing_user"),
            whitelistHandles = setOf("@PROTECTED_VIP")
        )

        assertEquals(listOf("alphacreator", "beta_studio", "gamma.dev"), result.accepted.map { it.normalizedHandle })
        assertEquals(2, result.duplicateCount) // alphaCreator URL + existing_user
        assertEquals(1, result.whitelistedCount) // protected_vip
        assertEquals(3, result.invalidCount) // javascript, script tag, explore route
    }

    @Test
    fun `origin validator allows only strict HTTPS allowlisted hosts`() {
        val allowed = setOf("tiktok.com", "www.tiktok.com")

        assertTrue(OriginValidator.isUrlAllowed("https://www.tiktok.com/@creator", allowed))
        assertTrue(OriginValidator.isUrlAllowed("https://m.tiktok.com/login", allowed))
        assertFalse(OriginValidator.isUrlAllowed("http://www.tiktok.com/", allowed))
        assertFalse(OriginValidator.isUrlAllowed("javascript:alert(1)", allowed))
        assertFalse(OriginValidator.isUrlAllowed("file:///etc/passwd", allowed))
        assertFalse(OriginValidator.isUrlAllowed("https://tiktok.com.evil.example/", allowed))
        assertFalse(OriginValidator.isUrlAllowed("https://user:pass@www.tiktok.com/", allowed))
        assertFalse(OriginValidator.isUrlAllowed("https://127.0.0.1/admin", allowed))
        assertNull(OriginValidator.extractHttpsHost("http://example.com"))

        val effective = OriginValidator.effectiveAllowedHosts(allowed)
        assertTrue(OriginValidator.isUrlAllowed("https://accounts.google.com/o/oauth2/auth", effective))
        assertTrue(
            OriginValidator.isUrlAllowed(
                "https://accounts.google.com/o/oauth2/v2/auth?state={\"flow\":\"tiktok\"}|v1&redirect_uri=https://www.tiktok.com/login",
                effective
            )
        )
        assertTrue(OriginValidator.isUrlAllowed("https://ogs.google.com/u/0/widget/account", effective))
        assertTrue(OriginValidator.isUrlAllowed("https://challenges.tiktok.com/captcha/verify", effective))
        assertTrue(OriginValidator.isUrlAllowed("https://appleid.apple.com/auth/authorize", effective))
        assertTrue(OriginValidator.isUrlAllowed("https://m.facebook.com/login.php", effective))
        assertTrue(OriginValidator.isUrlAllowed("https://api.tiktokv.com/passport/web", effective))
        assertFalse(OriginValidator.isUrlAllowed("https://evil-oauth.example.com/login", effective))
        assertEquals("evil-oauth.example.com", OriginValidator.extractBlockedLabel("https://evil-oauth.example.com/login"))

        val customInvalid = OriginValidator.validateCustomOriginInput("http://threads.net", "Threads")
        assertFalse(customInvalid.isValid)
        val customLocal = OriginValidator.validateCustomOriginInput("https://192.168.1.5", "LAN")
        assertFalse(customLocal.isValid)
        val customValid = OriginValidator.validateCustomOriginInput("https://www.threads.net/login", "Threads")
        assertTrue(customValid.isValid)
        assertEquals("https://www.threads.net/", customValid.normalizedBaseUrl)
    }

    @Test
    fun `audit sanitizer strips cookies bearer tokens and API keys`() {
        val dirty = "error cookie=sessionid_secret123; Authorization: Bearer sk-1234567890abcdef123456 key=AIzaSyDummyKeyValue1234567890"
        val cleaned = AuditSanitizer.sanitize(dirty)

        assertFalse(cleaned.contains("sessionid_secret123"))
        assertFalse(cleaned.contains("sk-1234567890abcdef123456"))
        assertFalse(cleaned.contains("AIzaSyDummyKeyValue1234567890"))
        assertTrue(cleaned.contains("[REDACTED]"))

        val jsonLine = AuditSanitizer.toJsonLine(
            AuditLogEntity(
                timestampMs = 1_700_000_000_000L,
                platformKey = "tiktok",
                mode = "UNFOLLOW",
                targetId = "@creator",
                statusCode = 429,
                delayUsedMs = 60_000L,
                outcome = "COOLDOWN",
                stopReason = dirty
            )
        )
        assertFalse(jsonLine.contains("sessionid_secret123"))
        assertTrue(jsonLine.contains("\"status\":429"))
    }

    @Test
    fun `keystore secret masking never leaks middle characters`() {
        assertEquals("Not set", KeystoreVault.maskSecret(null))
        assertEquals("••••••••", KeystoreVault.maskSecret("short"))
        assertEquals("sk-p••••••6789", KeystoreVault.maskSecret("sk-proj-secretvalue123456789"))
    }

    @Test
    fun `browser agent parser parses raw and fenced JSON actions safely`() {
        val fenced = """
            Here is my next step:
            ```json
            {"thought":"Search Wikipedia for quantum computing","action":"SEARCH","query":"quantum computing wikipedia"}
            ```
        """.trimIndent()
        val parsed = com.example.domain.BrowserAgentParser.parseDecision(fenced)
        assertEquals(com.example.domain.AgentActionType.SEARCH, parsed?.action)
        assertEquals("quantum computing wikipedia", parsed?.query)

        val click = com.example.domain.BrowserAgentParser.parseDecision("""{"thought":"Open result","action":"CLICK","elementIndex":4}""")
        assertEquals(com.example.domain.AgentActionType.CLICK, click?.action)
        assertEquals(4, click?.elementIndex)

        assertNull(com.example.domain.BrowserAgentParser.parseDecision("Plain conversational reply without JSON"))

        val snap = com.example.domain.BrowserAgentParser.parseSnapshot(
            """{"url":"https://en.wikipedia.org/","title":"Wiki","visibleText":"Hello","elements":[{"index":1,"tag":"input","type":"password","label":"Password","isPassword":true}]}"""
        )
        assertTrue(snap.elements.first().isPassword)
        assertTrue(snap.toPromptSummary().contains("[PASSWORD-FIELD]"))

        assertTrue(OriginValidator.isPublicHttpsUrl("https://en.wikipedia.org/wiki/AI"))
        assertFalse(OriginValidator.isPublicHttpsUrl("http://en.wikipedia.org/"))
        assertFalse(OriginValidator.isPublicHttpsUrl("https://127.0.0.1/secret"))
    }

    @Test
    fun `dual browser engine defaults to geckoview and syncs HTTPS policies`() {
        assertEquals(
            com.example.ui.components.BrowserEngineType.GECKOVIEW,
            com.example.ui.components.BrowserEngineType.fromId(null)
        )
        assertEquals(
            com.example.ui.components.BrowserEngineType.GECKOVIEW,
            com.example.ui.components.BrowserEngineType.fromId("unknown_engine")
        )
        assertEquals(
            com.example.ui.components.BrowserEngineType.SYSTEM_WEBVIEW,
            com.example.ui.components.BrowserEngineType.fromId("system_webview")
        )

        val dual = com.example.ui.components.DualEngineBrowserController()
        assertEquals(com.example.ui.components.BrowserEngineType.GECKOVIEW, dual.engineType)

        dual.allowAnyPublicHttps = false
        dual.allowedHosts = setOf("en.wikipedia.org")
        assertTrue(dual.isAllowed("https://en.wikipedia.org/wiki/Mozilla"))
        assertFalse(dual.isAllowed("http://en.wikipedia.org/wiki/Mozilla"))
        assertFalse(dual.isAllowed("https://example.org/blocked"))

        dual.activeEngine = com.example.ui.components.BrowserEngineType.SYSTEM_WEBVIEW
        assertEquals(com.example.ui.components.BrowserEngineType.SYSTEM_WEBVIEW, dual.engineType)
        assertTrue(dual.isAllowed("https://en.wikipedia.org/wiki/Firefox"))
        assertFalse(dual.isAllowed("https://example.org/blocked"))

        dual.allowAnyPublicHttps = true
        assertTrue(dual.isAllowed("https://example.org/allowed"))
        assertFalse(dual.isAllowed("https://127.0.0.1/private"))
    }

    @Test
    fun `session manager allows Google OAuth sign-in URLs without triggering captcha challenge`() {
        assertFalse(
            com.example.domain.SessionManager.isChallengeUrl(
                "https://accounts.google.com/v3/signin/challenge/pwd?client_id=123"
            )
        )
        assertFalse(
            com.example.domain.SessionManager.isChallengeUrl(
                "https://accounts.google.com/o/oauth2/v2/auth?response_type=code&verify=1"
            )
        )
        assertTrue(
            com.example.domain.SessionManager.isLoginUrl(
                "https://accounts.google.com/v3/signin/identifier"
            )
        )
        assertTrue(
            com.example.domain.SessionManager.isChallengeUrl(
                "https://www.example.com/captcha?req=1"
            )
        )
        assertTrue(
            com.example.domain.SessionManager.isChallengeUrl(
                "https://www.example.com/checkpoint/verify"
            )
        )
    }

    @Test
    fun `ad shield blocks known tracker domains while preserving OAuth and allowlisted hosts`() {
        val allowed = setOf("tiktok.com", "www.tiktok.com")
        assertTrue(OriginValidator.isKnownTrackerOrAdHost("https://securepubads.g.doubleclick.net/tag/js/gpt.js", allowed))
        assertTrue(OriginValidator.isKnownTrackerOrAdHost("https://cdn.popads.net/pop.js", allowed))
        assertTrue(OriginValidator.isKnownTrackerOrAdHost("https://api.taboola.com/libtrc/feed.json", allowed))

        // Must never block Google Sign-In, CAPTCHA, or target platform hosts
        assertFalse(OriginValidator.isKnownTrackerOrAdHost("https://accounts.google.com/o/oauth2/v2/auth", allowed))
        assertFalse(OriginValidator.isKnownTrackerOrAdHost("https://www.tiktok.com/@creator", allowed))
        assertFalse(OriginValidator.isKnownTrackerOrAdHost("https://www.google.com/search?q=ai", allowed))
    }

    @Test
    fun `browser agent parser supports CLICK_AT coordinates PRESS_KEY and VisionMode`() {
        val tapDecision = com.example.domain.BrowserAgentParser.parseDecision(
            """{"thought":"Tap Compose button","action":"CLICK_AT","xPct":1450,"yPct":-20}"""
        )
        assertEquals(com.example.domain.AgentActionType.CLICK_AT, tapDecision?.action)
        assertEquals(1000, tapDecision?.xPct)
        assertEquals(0, tapDecision?.yPct)

        val keyDecision = com.example.domain.BrowserAgentParser.parseDecision(
            """{"thought":"Submit query","action":"PRESS_KEY","key":"Enter"}"""
        )
        assertEquals(com.example.domain.AgentActionType.PRESS_KEY, keyDecision?.action)
        assertEquals("Enter", keyDecision?.key)

        val snap = com.example.domain.BrowserAgentParser.parseSnapshot(
            """{"url":"https://example.org/","title":"Example","visibleText":"Hi","elements":[{"index":1,"tag":"button","type":"","label":"Go","xPct":480,"yPct":620}]}"""
        )
        assertEquals(480, snap.elements.first().xPct)
        assertEquals(620, snap.elements.first().yPct)
        assertTrue(snap.toPromptSummary().contains("@(480,620)"))

        assertEquals(com.example.domain.VisionMode.AUTO_QUOTA_SAVER, com.example.domain.VisionMode.fromId(null))
        assertEquals(com.example.domain.VisionMode.ALWAYS_ON, com.example.domain.VisionMode.fromId("always"))
        assertEquals(com.example.domain.VisionMode.DOM_ONLY, com.example.domain.VisionMode.fromId("dom_only"))
    }
}
