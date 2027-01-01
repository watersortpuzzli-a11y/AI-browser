package com.example.domain

import com.example.data.model.SessionHealthState
import com.example.data.security.KeystoreVault
import com.example.data.security.SessionSnapshotMeta
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale

data class SessionUiState(
    val platformKey: String = "tiktok",
    val currentUrl: String = "https://www.tiktok.com/",
    val pageTitle: String = "TikTok",
    val health: SessionHealthState = SessionHealthState.SIGNED_OUT,
    val accountHint: String = "Not verified",
    val automationPaused: Boolean = true,
    val lastHttpStatus: Int? = null,
    val lastEventMessage: String = "Sign in directly inside the isolated browser.",
    val lastCheckedMs: Long = 0L
)

/**
 * Tracks embedded browser session health, login/challenge detection, HTTP 401/403/429 stops,
 * and encrypted session metadata without exposing raw cookies to logs.
 */
class SessionManager(private val vault: KeystoreVault) {
    private val _state = MutableStateFlow(
        SessionUiState(
            platformKey = vault.getActivePlatformKey(),
            accountHint = vault.getSessionMeta(vault.getActivePlatformKey())?.accountHint ?: "Not verified"
        )
    )
    val state: StateFlow<SessionUiState> = _state.asStateFlow()

    fun selectPlatform(platformKey: String, baseUrl: String, displayName: String) {
        vault.setActivePlatformKey(platformKey)
        val meta = vault.getSessionMeta(platformKey)
        _state.update {
            it.copy(
                platformKey = platformKey,
                currentUrl = baseUrl,
                pageTitle = displayName,
                accountHint = meta?.accountHint ?: "Not verified",
                health = if (meta != null && meta.lastVerifiedEpochMs > 0L) SessionHealthState.ACTIVE else SessionHealthState.SIGNED_OUT,
                lastHttpStatus = null,
                lastEventMessage = "Loaded $displayName in isolated session."
            )
        }
    }

    fun onPageNavigated(url: String, title: String?) {
        val now = System.currentTimeMillis()
        val lower = url.lowercase(Locale.US)
        val challengeDetected = isChallengeUrl(lower)
        val loginWallDetected = isLoginUrl(lower)

        _state.update { current ->
            val newHealth = when {
                challengeDetected -> SessionHealthState.CHALLENGE
                loginWallDetected -> SessionHealthState.SIGNED_OUT
                current.health == SessionHealthState.RATE_LIMITED -> current.health
                current.automationPaused -> SessionHealthState.PAUSED
                else -> current.health
            }
            val message = when {
                challengeDetected -> "Verification challenge detected — automation paused. Resolve manually."
                loginWallDetected -> "Sign-in screen detected. Complete login to activate workflows."
                else -> current.lastEventMessage
            }
            current.copy(
                currentUrl = url,
                pageTitle = title?.take(48).orEmpty().ifEmpty { current.pageTitle },
                health = newHealth,
                automationPaused = if (challengeDetected) true else current.automationPaused,
                lastEventMessage = message,
                lastCheckedMs = now
            )
        }
    }

    fun onHttpError(statusCode: Int, url: String) {
        if (statusCode != 401 && statusCode != 403 && statusCode != 429) return
        val newHealth = when (statusCode) {
            429 -> SessionHealthState.RATE_LIMITED
            401 -> SessionHealthState.SIGNED_OUT
            else -> SessionHealthState.CHALLENGE
        }
        val msg = when (statusCode) {
            401 -> "HTTP 401 — session expired or unauthorized. Please sign in again."
            403 -> "HTTP 403 — access challenged or forbidden. Automation paused."
            else -> "HTTP 429 — rate limit detected. Backing off safely."
        }
        _state.update {
            it.copy(
                health = newHealth,
                automationPaused = true,
                lastHttpStatus = statusCode,
                lastEventMessage = "$msg (${OriginValidator.extractHttpsHost(url).orEmpty()})",
                lastCheckedMs = System.currentTimeMillis()
            )
        }
    }

    fun markSessionVerified(accountHint: String) {
        val now = System.currentTimeMillis()
        val platformKey = _state.value.platformKey
        val cleanedHint = accountHint.trim().ifEmpty { "Verified session" }.take(40)
        vault.saveSessionMeta(
            SessionSnapshotMeta(
                platformKey = platformKey,
                accountHint = cleanedHint,
                lastVerifiedEpochMs = now,
                expiryHintMs = now + 7L * 24L * 60L * 60L * 1000L
            )
        )
        _state.update {
            it.copy(
                health = SessionHealthState.ACTIVE,
                accountHint = cleanedHint,
                lastHttpStatus = 200,
                lastEventMessage = "Session marked healthy for $cleanedHint.",
                lastCheckedMs = now
            )
        }
    }

    fun setAutomationPaused(paused: Boolean, reason: String? = null) {
        _state.update {
            val nextHealth = when {
                it.health == SessionHealthState.CHALLENGE || it.health == SessionHealthState.RATE_LIMITED -> it.health
                paused -> SessionHealthState.PAUSED
                it.accountHint != "Not verified" -> SessionHealthState.ACTIVE
                else -> it.health
            }
            it.copy(
                automationPaused = paused,
                health = nextHealth,
                lastEventMessage = reason ?: if (paused) "Automation paused by user." else "Automation ready."
            )
        }
    }

    fun triggerChallengeStop(reason: String, statusCode: Int? = null) {
        _state.update {
            it.copy(
                health = if (statusCode == 429) SessionHealthState.RATE_LIMITED else SessionHealthState.CHALLENGE,
                automationPaused = true,
                lastHttpStatus = statusCode ?: it.lastHttpStatus,
                lastEventMessage = reason,
                lastCheckedMs = System.currentTimeMillis()
            )
        }
    }

    fun resolveChallengeManually() {
        _state.update {
            it.copy(
                health = if (it.accountHint != "Not verified") SessionHealthState.ACTIVE else SessionHealthState.SIGNED_OUT,
                lastHttpStatus = null,
                lastEventMessage = "Challenge marked resolved. Review before resuming queue.",
                lastCheckedMs = System.currentTimeMillis()
            )
        }
    }

    fun onSessionCleared() {
        vault.clearSessionMeta()
        _state.update {
            it.copy(
                health = SessionHealthState.SIGNED_OUT,
                accountHint = "Not verified",
                automationPaused = true,
                lastHttpStatus = null,
                lastEventMessage = "Session cookies, WebView cache, and encrypted metadata cleared.",
                lastCheckedMs = System.currentTimeMillis()
            )
        }
    }

    companion object {
        private val TRUSTED_AUTH_HOST_MARKERS = listOf(
            "accounts.google.com",
            "appleid.apple.com",
            "m.facebook.com",
            "www.facebook.com/login",
            "www.facebook.com/dialog/oauth",
            "github.com/login",
            "login.microsoftonline.com"
        )

        fun isTrustedAuthUrl(urlLower: String): Boolean =
            TRUSTED_AUTH_HOST_MARKERS.any { urlLower.contains(it) } ||
                urlLower.contains("/v3/signin/") ||
                urlLower.contains("/o/oauth2/")

        fun isChallengeUrl(urlLower: String): Boolean {
            if (isTrustedAuthUrl(urlLower)) return false
            return listOf(
                "/captcha",
                "recaptcha/api2",
                "hcaptcha.com",
                "arkoselabs",
                "/checkpoint/",
                "/security-check",
                "/sorry/index",
                "two_factor",
                "/2fa/"
            ).any { urlLower.contains(it) }
        }

        fun isLoginUrl(urlLower: String): Boolean =
            isTrustedAuthUrl(urlLower) ||
                listOf("/login", "/signin", "/accounts/login", "/i/flow/login")
                    .any { urlLower.contains(it) }
    }
}
