package com.example.data.security

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.example.data.model.AiProvider
import com.example.ui.theme.ThemeMode
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class ProviderConfig(
    val provider: AiProvider,
    val model: String,
    val baseUrl: String,
    val timeoutSec: Int,
    val maxTokens: Int,
    val hasKey: Boolean,
    val maskedKey: String
)

data class SessionSnapshotMeta(
    val platformKey: String,
    val accountHint: String,
    val lastVerifiedEpochMs: Long,
    val expiryHintMs: Long
)

/**
 * Hardware-backed (where available) Android Keystore AES-256-GCM vault.
 * Values are encrypted with fresh random 12-byte IVs and stored in MODE_PRIVATE prefs
 * excluded from cloud backup and device transfer.
 */
open class KeystoreVault(
    context: Context,
    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
) {

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    open fun putEncrypted(key: String, plainValue: String) {
        if (plainValue.isEmpty()) {
            prefs.edit().remove(ENCRYPTED_PREFIX + key).apply()
            return
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plainValue.toByteArray(StandardCharsets.UTF_8))
        val encoded = Base64.encodeToString(iv, Base64.NO_WRAP) + ":" +
            Base64.encodeToString(ciphertext, Base64.NO_WRAP)
        prefs.edit().putString(ENCRYPTED_PREFIX + key, encoded).apply()
    }

    open fun getEncrypted(key: String): String? {
        val stored = prefs.getString(ENCRYPTED_PREFIX + key, null) ?: return null
        val parts = stored.split(":", limit = 2)
        if (parts.size != 2) return null
        return runCatching {
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val ciphertext = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8)
        }.getOrNull()
    }

    open fun removeEncrypted(key: String) {
        prefs.edit().remove(ENCRYPTED_PREFIX + key).apply()
    }

    fun setApiKey(provider: AiProvider, rawKey: String) {
        putEncrypted("api_key_${provider.name}", rawKey.trim())
    }

    fun getApiKey(provider: AiProvider): String? = getEncrypted("api_key_${provider.name}")

    fun deleteApiKey(provider: AiProvider) {
        removeEncrypted("api_key_${provider.name}")
    }

    fun setProviderConfig(
        provider: AiProvider,
        model: String,
        baseUrl: String,
        timeoutSec: Int,
        maxTokens: Int
    ) {
        val safeBase = baseUrl.trim().ifEmpty { provider.defaultBaseUrl }
        prefs.edit()
            .putString("model_${provider.name}", model.trim().ifEmpty { provider.defaultModel })
            .putString("base_url_${provider.name}", safeBase)
            .putInt("timeout_${provider.name}", timeoutSec.coerceIn(5, 120))
            .putInt("max_tokens_${provider.name}", maxTokens.coerceIn(64, 4096))
            .apply()
    }

    fun getProviderConfig(provider: AiProvider): ProviderConfig {
        val key = getApiKey(provider)
        return ProviderConfig(
            provider = provider,
            model = prefs.getString("model_${provider.name}", null) ?: provider.defaultModel,
            baseUrl = prefs.getString("base_url_${provider.name}", null) ?: provider.defaultBaseUrl,
            timeoutSec = prefs.getInt("timeout_${provider.name}", 25).coerceIn(5, 120),
            maxTokens = prefs.getInt("max_tokens_${provider.name}", 600).coerceIn(64, 4096),
            hasKey = !key.isNullOrBlank(),
            maskedKey = maskSecret(key)
        )
    }

    fun getActiveProvider(): AiProvider {
        val raw = prefs.getString("active_provider", AiProvider.GEMINI.name)
        return runCatching { AiProvider.valueOf(raw ?: AiProvider.GEMINI.name) }
            .getOrDefault(AiProvider.GEMINI)
    }

    fun setActiveProvider(provider: AiProvider) {
        prefs.edit().putString("active_provider", provider.name).apply()
    }

    fun getFallbackProvider(): AiProvider? {
        val raw = prefs.getString("fallback_provider", null) ?: return null
        if (raw == "NONE") return null
        return runCatching { AiProvider.valueOf(raw) }.getOrNull()
    }

    fun setFallbackProvider(provider: AiProvider?) {
        prefs.edit().putString("fallback_provider", provider?.name ?: "NONE").apply()
    }

    fun getThemeMode(): ThemeMode {
        val raw = prefs.getString("theme_mode", ThemeMode.SYSTEM.name)
        return runCatching { ThemeMode.valueOf(raw ?: ThemeMode.SYSTEM.name) }
            .getOrDefault(ThemeMode.SYSTEM)
    }

    fun setThemeMode(mode: ThemeMode) {
        prefs.edit().putString("theme_mode", mode.name).apply()
    }

    fun saveSessionMeta(meta: SessionSnapshotMeta) {
        putEncrypted("session_account_${meta.platformKey}", meta.accountHint)
        prefs.edit()
            .putLong("session_verified_${meta.platformKey}", meta.lastVerifiedEpochMs)
            .putLong("session_expiry_${meta.platformKey}", meta.expiryHintMs)
            .apply()
    }

    fun getSessionMeta(platformKey: String): SessionSnapshotMeta? {
        val account = getEncrypted("session_account_$platformKey") ?: return null
        val verified = prefs.getLong("session_verified_$platformKey", 0L)
        val expiry = prefs.getLong("session_expiry_$platformKey", 0L)
        return SessionSnapshotMeta(platformKey, account, verified, expiry)
    }

    fun clearSessionMeta(platformKey: String? = null) {
        val editor = prefs.edit()
        if (platformKey != null) {
            editor.remove(ENCRYPTED_PREFIX + "session_account_$platformKey")
            editor.remove("session_verified_$platformKey")
            editor.remove("session_expiry_$platformKey")
        } else {
            prefs.all.keys.filter {
                it.startsWith("${ENCRYPTED_PREFIX}session_account_") ||
                    it.startsWith("session_verified_") ||
                    it.startsWith("session_expiry_")
            }.forEach { editor.remove(it) }
        }
        editor.apply()
    }

    fun getActivePlatformKey(): String = prefs.getString("active_platform_key", "tiktok") ?: "tiktok"

    fun setActivePlatformKey(platformKey: String) {
        prefs.edit().putString("active_platform_key", platformKey).apply()
    }

    // === Optional fine-grained read-only tokens for private GitHub update repos ===
    fun setUpdateToken(tokenRef: String, rawToken: String) {
        val safeRef = tokenRef.trim()
        if (safeRef.isEmpty()) return
        putEncrypted("upd_tok_$safeRef", rawToken.trim())
    }

    fun getUpdateToken(tokenRef: String): String? {
        val safeRef = tokenRef.trim()
        if (safeRef.isEmpty()) return null
        return getEncrypted("upd_tok_$safeRef")
    }

    fun deleteUpdateToken(tokenRef: String) {
        val safeRef = tokenRef.trim()
        if (safeRef.isEmpty()) return
        removeEncrypted("upd_tok_$safeRef")
    }

    fun hasUpdateToken(tokenRef: String): Boolean = !getUpdateToken(tokenRef).isNullOrBlank()

    fun getMaskedUpdateToken(tokenRef: String): String = maskSecret(getUpdateToken(tokenRef))

    companion object {
        const val PREFS_NAME = "sessionflow_vault"
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "sessionflow_master_aes_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private const val ENCRYPTED_PREFIX = "enc_"

        fun maskSecret(secret: String?): String {
            val trimmed = secret?.trim().orEmpty()
            if (trimmed.isEmpty()) return "Not set"
            if (trimmed.length <= 8) return "••••••••"
            return "${trimmed.take(4)}••••••${trimmed.takeLast(4)}"
        }
    }
}
