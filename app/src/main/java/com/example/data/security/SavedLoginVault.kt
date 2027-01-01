package com.example.data.security

import com.example.domain.OriginValidator
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.URI
import java.util.Locale
import java.util.UUID

data class SavedBrowserLogin(
    val guid: String,
    val origin: String,
    val formActionOrigin: String = "",
    val httpRealm: String = "",
    val username: String,
    val password: String,
    val lastUsedMs: Long = System.currentTimeMillis(),
    val createdMs: Long = System.currentTimeMillis()
)

data class SavedGoogleAccount(
    val email: String,
    val displayName: String = "",
    val lastSeenMs: Long = System.currentTimeMillis()
)

/**
 * Chrome-like encrypted browser credential & Google-account store backed by Android Keystore
 * AES-256-GCM ([KeystoreVault]). Passwords and account emails are never stored in plaintext,
 * never logged, and excluded from cloud backups.
 */
class SavedLoginVault(private val vault: KeystoreVault) {
    private val moshi: Moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
    private val loginListAdapter = moshi.adapter<List<SavedBrowserLogin>>(
        Types.newParameterizedType(List::class.java, SavedBrowserLogin::class.java)
    )
    private val googleListAdapter = moshi.adapter<List<SavedGoogleAccount>>(
        Types.newParameterizedType(List::class.java, SavedGoogleAccount::class.java)
    )
    private val stringSetAdapter = moshi.adapter<List<String>>(
        Types.newParameterizedType(List::class.java, String::class.java)
    )

    private val lock = Any()

    private val _logins = MutableStateFlow(readLoginsLocked())
    val logins: StateFlow<List<SavedBrowserLogin>> = _logins.asStateFlow()

    private val _googleAccounts = MutableStateFlow(readGoogleAccountsLocked())
    val googleAccounts: StateFlow<List<SavedGoogleAccount>> = _googleAccounts.asStateFlow()

    private fun readLoginsLocked(): List<SavedBrowserLogin> {
        val raw = vault.getEncrypted(KEY_SAVED_LOGINS) ?: return emptyList()
        return runCatching { loginListAdapter.fromJson(raw) }.getOrNull().orEmpty()
    }

    private fun writeLoginsLocked(items: List<SavedBrowserLogin>) {
        val trimmed = items.sortedByDescending { it.lastUsedMs }.take(MAX_LOGINS)
        if (trimmed.isEmpty()) {
            vault.removeEncrypted(KEY_SAVED_LOGINS)
        } else {
            vault.putEncrypted(KEY_SAVED_LOGINS, loginListAdapter.toJson(trimmed))
        }
        _logins.value = trimmed
    }

    private fun readGoogleAccountsLocked(): List<SavedGoogleAccount> {
        val raw = vault.getEncrypted(KEY_GOOGLE_ACCOUNTS) ?: return emptyList()
        return runCatching { googleListAdapter.fromJson(raw) }.getOrNull().orEmpty()
    }

    private fun writeGoogleAccountsLocked(items: List<SavedGoogleAccount>) {
        val trimmed = items.sortedByDescending { it.lastSeenMs }.take(MAX_GOOGLE_ACCOUNTS)
        if (trimmed.isEmpty()) {
            vault.removeEncrypted(KEY_GOOGLE_ACCOUNTS)
        } else {
            vault.putEncrypted(KEY_GOOGLE_ACCOUNTS, googleListAdapter.toJson(trimmed))
        }
        _googleAccounts.value = trimmed
    }

    private fun readNeverHostsLocked(): Set<String> {
        val raw = vault.getEncrypted(KEY_NEVER_SAVE_HOSTS) ?: return emptySet()
        return runCatching { stringSetAdapter.fromJson(raw) }.getOrNull().orEmpty().toSet()
    }

    private fun writeNeverHostsLocked(hosts: Set<String>) {
        val cleaned = hosts.take(100)
        if (cleaned.isEmpty()) {
            vault.removeEncrypted(KEY_NEVER_SAVE_HOSTS)
        } else {
            vault.putEncrypted(KEY_NEVER_SAVE_HOSTS, stringSetAdapter.toJson(cleaned))
        }
    }

    fun getAllLogins(): List<SavedBrowserLogin> = synchronized(lock) { readLoginsLocked() }

    fun findLoginsForOrigin(originOrHost: String): List<SavedBrowserLogin> = synchronized(lock) {
        val queryHost = extractHost(originOrHost) ?: return@synchronized emptyList()
        readLoginsLocked().filter { entry ->
            val savedHost = extractHost(entry.origin) ?: return@filter false
            hostsMatchForAutofill(savedHost, queryHost)
        }
    }

    fun isNeverSaveHost(originOrHost: String): Boolean = synchronized(lock) {
        val host = extractHost(originOrHost) ?: return@synchronized false
        host in readNeverHostsLocked()
    }

    fun markNeverSaveHost(originOrHost: String) = synchronized(lock) {
        val host = extractHost(originOrHost) ?: return@synchronized
        writeNeverHostsLocked(readNeverHostsLocked() + host)
    }

    fun saveOrUpdateLogin(
        origin: String,
        formActionOrigin: String = "",
        httpRealm: String = "",
        username: String,
        password: String,
        guid: String = ""
    ): SavedBrowserLogin? {
        val normalizedOrigin = normalizeHttpsOrigin(origin) ?: return null
        val cleanUser = username.trim()
        if (cleanUser.isEmpty() || password.isEmpty()) return null

        val cleanFormOrigin = normalizeHttpsOrigin(formActionOrigin).orEmpty()
        val now = System.currentTimeMillis()
        val saved = synchronized(lock) {
            // Saving explicitly clears any prior "Never save" flag for this host
            extractHost(normalizedOrigin)?.let { host ->
                val never = readNeverHostsLocked()
                if (host in never) writeNeverHostsLocked(never - host)
            }

            val current = readLoginsLocked().toMutableList()
            val idx = current.indexOfFirst { existing ->
                (guid.isNotBlank() && existing.guid == guid) ||
                    (extractHost(existing.origin) == extractHost(normalizedOrigin) &&
                        existing.username.equals(cleanUser, ignoreCase = true))
            }
            val nextEntry = if (idx >= 0) {
                current[idx].copy(
                    origin = normalizedOrigin,
                    formActionOrigin = cleanFormOrigin.ifBlank { current[idx].formActionOrigin },
                    httpRealm = httpRealm.ifBlank { current[idx].httpRealm },
                    username = cleanUser,
                    password = password,
                    lastUsedMs = now
                ).also { current[idx] = it }
            } else {
                SavedBrowserLogin(
                    guid = guid.ifBlank { "sf_${UUID.randomUUID().toString().take(12)}" },
                    origin = normalizedOrigin,
                    formActionOrigin = cleanFormOrigin,
                    httpRealm = httpRealm,
                    username = cleanUser,
                    password = password,
                    lastUsedMs = now,
                    createdMs = now
                ).also { current.add(0, it) }
            }
            writeLoginsLocked(current)
            nextEntry
        }

        // If the user logged into Google directly, remember their Google email for Account switcher
        val host = extractHost(normalizedOrigin).orEmpty()
        if ((host == "accounts.google.com" || host.endsWith(".google.com")) &&
            cleanUser.contains("@")
        ) {
            recordGoogleAccount(cleanUser)
        }
        return saved
    }

    fun markLoginUsed(guid: String) = synchronized(lock) {
        if (guid.isBlank()) return@synchronized
        val current = readLoginsLocked().toMutableList()
        val idx = current.indexOfFirst { it.guid == guid }
        if (idx >= 0) {
            current[idx] = current[idx].copy(lastUsedMs = System.currentTimeMillis())
            writeLoginsLocked(current)
        }
    }

    fun deleteLogin(guid: String) = synchronized(lock) {
        val next = readLoginsLocked().filterNot { it.guid == guid }
        writeLoginsLocked(next)
    }

    fun clearAllLogins() = synchronized(lock) {
        writeLoginsLocked(emptyList())
        writeNeverHostsLocked(emptySet())
    }

    fun recordGoogleAccount(email: String, displayName: String = "") {
        val cleanEmail = email.trim().lowercase(Locale.US)
        if (!EMAIL_REGEX.matches(cleanEmail)) return
        val now = System.currentTimeMillis()
        synchronized(lock) {
            val current = readGoogleAccountsLocked().toMutableList()
            val idx = current.indexOfFirst { it.email.equals(cleanEmail, ignoreCase = true) }
            if (idx >= 0) {
                current[idx] = current[idx].copy(
                    email = cleanEmail,
                    displayName = displayName.trim().ifBlank { current[idx].displayName },
                    lastSeenMs = now
                )
            } else {
                current.add(0, SavedGoogleAccount(cleanEmail, displayName.trim(), now))
            }
            writeGoogleAccountsLocked(current)
        }
    }

    fun removeGoogleAccount(email: String) = synchronized(lock) {
        val next = readGoogleAccountsLocked().filterNot { it.email.equals(email.trim(), ignoreCase = true) }
        writeGoogleAccountsLocked(next)
    }

    fun clearGoogleAccounts() = synchronized(lock) {
        writeGoogleAccountsLocked(emptyList())
    }

    companion object {
        private const val KEY_SAVED_LOGINS = "saved_browser_logins_v1"
        private const val KEY_GOOGLE_ACCOUNTS = "saved_google_accounts_v1"
        private const val KEY_NEVER_SAVE_HOSTS = "never_save_login_hosts_v1"
        private const val MAX_LOGINS = 120
        private const val MAX_GOOGLE_ACCOUNTS = 12
        private val EMAIL_REGEX = Regex("""^[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}$""")

        fun normalizeHttpsOrigin(rawOrigin: String?): String? {
            val host = extractHost(rawOrigin) ?: return null
            val uri = runCatching { URI(addHttpsIfBareHost(rawOrigin!!)) }.getOrNull() ?: return null
            val port = uri.port
            return if (port > 0 && port != 443) "https://$host:$port" else "https://$host"
        }

        fun extractHost(rawOriginOrHost: String?): String? {
            val trimmed = rawOriginOrHost?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            if (trimmed.startsWith("http://", ignoreCase = true)) return null
            val withScheme = addHttpsIfBareHost(trimmed)
            return OriginValidator.extractHttpsHost(withScheme)
        }

        private fun addHttpsIfBareHost(raw: String): String =
            if (raw.contains("://")) raw.trim() else "https://${raw.trim()}"

        /**
         * Matches identical hosts or subdomain relationships sharing a parent domain
         * (e.g. `accounts.google.com` <-> `google.com`, `m.tiktok.com` <-> `www.tiktok.com`),
         * while rejecting unrelated suffixes (`evilgoogle.com`).
         */
        fun hostsMatchForAutofill(savedHost: String, queryHost: String): Boolean {
            val a = savedHost.lowercase(Locale.US)
            val b = queryHost.lowercase(Locale.US)
            if (a == b) return true
            if (a.endsWith(".$b") || b.endsWith(".$a")) return true
            val regA = registrableDomain(a)
            val regB = registrableDomain(b)
            return regA != null && regA == regB
        }

        private fun registrableDomain(host: String): String? {
            val parts = host.split('.').filter { it.isNotEmpty() }
            if (parts.size < 2) return null
            return "${parts[parts.size - 2]}.${parts[parts.size - 1]}"
        }
    }
}
