package com.example.domain

import com.example.data.local.PlatformOriginEntity
import java.util.Locale

data class CustomOriginValidationResult(
    val isValid: Boolean,
    val normalizedBaseUrl: String = "",
    val host: String = "",
    val platformKey: String = "",
    val error: String = ""
)

/**
 * Strict HTTPS-only origin allowlist validator used by WebView navigation guards,
 * the JS-to-native safe message bridge, and custom origin creation.
 */
object OriginValidator {
    private val blockedHostLiterals = setOf("localhost", "127.0.0.1", "0.0.0.0", "::1")
    private val privateIpv4Regex = Regex("^(10\\.|127\\.|169\\.254\\.|192\\.168\\.|172\\.(1[6-9]|2[0-9]|3[0-1])\\.).*")
    private val validDomainRegex = Regex("^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)+$")

    /**
     * Curated public HTTPS identity, OAuth/SSO, and anti-bot verification hosts required
     * for legitimate web logins (TikTok, Google, Facebook, Apple, X, Instagram, LinkedIn).
     * Never includes wildcards, HTTP, localhost, or private IP ranges.
     */
    val sharedAuthHosts: Set<String> = setOf(
        // Google OAuth & BotGuard / Identity Services
        "accounts.google.com",
        "accounts.youtube.com",
        "oauth2.googleapis.com",
        "myaccount.google.com",
        "consent.google.com",
        "apis.google.com",
        "clients6.google.com",
        "ogs.google.com",
        "people-pa.googleapis.com",
        "encrypted-tbn0.gstatic.com",
        "play.google.com",
        "ssl.gstatic.com",
        "www.gstatic.com",
        "gsi.gstatic.com",
        "fonts.googleapis.com",
        "fonts.gstatic.com",
        "lh3.googleusercontent.com",
        // Apple Sign-In
        "appleid.apple.com",
        "idmsa.apple.com",
        // Facebook / Meta Sign-In
        "facebook.com",
        "www.facebook.com",
        "m.facebook.com",
        "web.facebook.com",
        "graph.facebook.com",
        "accountscenter.instagram.com",
        "accountscenter.facebook.com",
        // TikTok auth, regional & captcha/verification domains
        "tiktok.com",
        "www.tiktok.com",
        "m.tiktok.com",
        "vm.tiktok.com",
        "vt.tiktok.com",
        "challenges.tiktok.com",
        "tiktokv.com",
        "tiktokv.us",
        "tiktokv.eu",
        "tiktokw.us",
        "tiktokcdn.com",
        "tiktokcdn-us.com",
        "tiktokcdn-eu.com",
        "byteoversea.com",
        "ibytedtos.com",
        "ttwstatic.com",
        "muscdn.com",
        "sgsnssdk.com",
        // X / Twitter / LinkedIn auth
        "x.com",
        "api.twitter.com",
        "twitter.com",
        "accounts.x.com",
        "linkedin.com",
        "www.linkedin.com",
        // Verification challenges
        "www.google.com",
        "recaptcha.net",
        "hcaptcha.com",
        "challenges.cloudflare.com",
        "arkoselabs.com"
    )

    fun parseAllowedHosts(csv: String): Set<String> =
        csv.split(',')
            .map { it.trim().lowercase(Locale.US) }
            .filter { it.isNotEmpty() }
            .toSet()

    fun effectiveAllowedHosts(platformHosts: Set<String>): Set<String> =
        platformHosts + sharedAuthHosts

    fun extractHttpsHost(rawUrl: String?): String? {
        if (rawUrl.isNullOrBlank()) return null
        val trimmed = rawUrl.trim()
        if (!trimmed.startsWith("https://", ignoreCase = true)) return null
        // Use URL instead of URI so unencoded query characters ({}, |, ^) common in OAuth state
        // parameters don't abort parsing, while still checking authority strictly.
        val url = runCatching { java.net.URL(trimmed) }.getOrNull() ?: return null
        if (!url.protocol.equals("https", ignoreCase = true)) return null
        if (!url.userInfo.isNullOrEmpty()) return null
        val host = url.host?.lowercase(Locale.US)?.trimEnd('.') ?: return null
        if (host.isEmpty() || host.any { it.isWhitespace() }) return null
        if (host in blockedHostLiterals || host == "[::1]" || privateIpv4Regex.matches(host)) return null
        if (host.startsWith("[") && (host.contains("fe80", true) || host.contains("::1"))) return null
        return host
    }

    fun extractBlockedLabel(rawUrl: String?): String {
        if (rawUrl.isNullOrBlank()) return "unknown"
        val httpsHost = extractHttpsHost(rawUrl)
        if (httpsHost != null) return httpsHost
        val scheme = rawUrl.trim().substringBefore(':').lowercase(Locale.US).take(20)
        return if (scheme.isNotEmpty()) "$scheme link" else "unknown"
    }

    fun isPublicHttpsUrl(rawUrl: String?): Boolean =
        extractHttpsHost(rawUrl) != null

    fun isUrlAllowed(rawUrl: String?, allowedHosts: Set<String>): Boolean {
        val host = extractHttpsHost(rawUrl) ?: return false
        return allowedHosts.any { allowed ->
            val cleanAllowed = allowed.lowercase(Locale.US).trim().trimEnd('.')
            cleanAllowed.isNotEmpty() && (host == cleanAllowed || host.endsWith(".$cleanAllowed"))
        }
    }

    fun isUrlAllowed(rawUrl: String?, origin: PlatformOriginEntity): Boolean =
        isUrlAllowed(rawUrl, effectiveAllowedHosts(parseAllowedHosts(origin.allowedHostsCsv)))

    fun isOriginHeaderTrusted(originHeader: String?, allowedHosts: Set<String>): Boolean {
        if (originHeader.isNullOrBlank() || originHeader == "null") return false
        return isUrlAllowed(originHeader, allowedHosts)
    }

    private val knownTrackerHosts: Set<String> = setOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "adservice.google.com",
        "taboola.com",
        "outbrain.com",
        "criteo.com",
        "popads.net",
        "popcash.net",
        "propellerads.com",
        "adsterra.com",
        "exoclick.com",
        "juicyads.com",
        "mgid.com",
        "revcontent.com",
        "scorecardresearch.com",
        "quantserve.com",
        "rubiconproject.com",
        "pubmatic.com",
        "openx.net",
        "adnxs.com",
        "amazon-adsystem.com",
        "adsrvr.org",
        "smartadserver.com",
        "clickadu.com"
    )

    fun isKnownTrackerOrAdHost(
        rawUrl: String?,
        exemptHosts: Set<String> = sharedAuthHosts
    ): Boolean {
        val host = extractHttpsHost(rawUrl) ?: return false
        val isExempt = exemptHosts.any { allowed ->
            val clean = allowed.lowercase(Locale.US).trim().trimEnd('.')
            clean.isNotEmpty() && (host == clean || host.endsWith(".$clean"))
        }
        if (isExempt) return false
        return knownTrackerHosts.any { tracker ->
            host == tracker || host.endsWith(".$tracker")
        }
    }

    /**
     * Allows safe browser-internal subframes/workers required by Google BotGuard,
     * OAuth bridges, ReCaptcha, and TikTok web login (`about:blank`, `about:srcdoc`,
     * and `blob:https://...` whose embedded origin passes [hostMatcher]).
     */
    fun isInternalFrameUriAllowed(
        rawUrl: String?,
        hostMatcher: (String) -> Boolean
    ): Boolean {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isEmpty()) return false
        val lower = trimmed.lowercase(Locale.US)
        if (lower == "about:blank" || lower == "about:srcdoc") return true
        if (lower.startsWith("blob:https://")) {
            val innerUrl = trimmed.substring(5)
            return hostMatcher(innerUrl)
        }
        return false
    }

    /**
     * Extracts `S.browser_fallback_url=...` from an `intent://` redirect if it points
     * to a valid public HTTPS URL so web login flows don't stall on app-launch intents.
     */
    fun extractIntentFallbackHttpsUrl(rawUrl: String?): String? {
        val trimmed = rawUrl?.trim().orEmpty()
        if (!trimmed.startsWith("intent://", ignoreCase = true)) return null
        val key = "S.browser_fallback_url="
        val start = trimmed.indexOf(key)
        if (start < 0) return null
        val afterKey = trimmed.substring(start + key.length)
        val encoded = afterKey.substringBefore(';')
        val decoded = runCatching { java.net.URLDecoder.decode(encoded, "UTF-8") }.getOrNull() ?: return null
        return decoded.takeIf { isPublicHttpsUrl(it) }
    }

    fun validateCustomOriginInput(rawUrl: String, label: String): CustomOriginValidationResult {
        val trimmed = rawUrl.trim()
        val withScheme = if (trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("http://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "https://$trimmed"
        }
        if (withScheme.startsWith("http://", ignoreCase = true)) {
            return CustomOriginValidationResult(false, error = "Only HTTPS origins are permitted.")
        }
        val host = extractHttpsHost(withScheme)
            ?: return CustomOriginValidationResult(false, error = "Enter a valid public HTTPS domain.")
        if (!validDomainRegex.matches(host)) {
            return CustomOriginValidationResult(false, error = "Domain format is invalid.")
        }
        val baseKey = (label.ifBlank { host.substringBefore('.') })
            .lowercase(Locale.US)
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
            .take(24)
            .ifEmpty { "custom" }
        val normalizedUrl = "https://$host/"
        return CustomOriginValidationResult(
            isValid = true,
            normalizedBaseUrl = normalizedUrl,
            host = host,
            platformKey = "custom_$baseKey"
        )
    }
}
