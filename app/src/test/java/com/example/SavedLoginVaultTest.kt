package com.example

import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.example.data.security.KeystoreVault
import com.example.data.security.SavedLoginVault
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.nio.charset.StandardCharsets
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@RunWith(RobolectricTestRunner::class)
class SavedLoginVaultTest {

    private class TestEncryptedVault(context: Context) : KeystoreVault(context) {
        private val store = mutableMapOf<String, String>()
        private val aesKey: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

        override fun putEncrypted(key: String, plainValue: String) {
            if (plainValue.isEmpty()) {
                store.remove(key)
                return
            }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, aesKey)
            val ct = cipher.doFinal(plainValue.toByteArray(StandardCharsets.UTF_8))
            store[key] = Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" +
                Base64.encodeToString(ct, Base64.NO_WRAP)
        }

        override fun getEncrypted(key: String): String? {
            val raw = store[key] ?: return null
            val parts = raw.split(":", limit = 2)
            if (parts.size != 2) return null
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val ct = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, aesKey, GCMParameterSpec(128, iv))
            return String(cipher.doFinal(ct), StandardCharsets.UTF_8)
        }

        override fun removeEncrypted(key: String) {
            store.remove(key)
        }
    }

    @Test
    fun normalizeHttpsOrigin_acceptsPublicHttpsAndRejectsHttpOrLocalhost() {
        assertEquals("https://accounts.google.com", SavedLoginVault.normalizeHttpsOrigin("https://Accounts.Google.com/v3/signin"))
        assertEquals("https://www.tiktok.com", SavedLoginVault.normalizeHttpsOrigin("https://www.tiktok.com/login"))
        assertEquals("https://example.com:8443", SavedLoginVault.normalizeHttpsOrigin("https://example.com:8443/auth"))

        assertNull(SavedLoginVault.normalizeHttpsOrigin("http://accounts.google.com/"))
        assertNull(SavedLoginVault.normalizeHttpsOrigin("http://127.0.0.1:8080"))
        assertNull(SavedLoginVault.normalizeHttpsOrigin("https://localhost/login"))
        assertNull(SavedLoginVault.normalizeHttpsOrigin("https://192.168.1.1/login"))
        assertNull(SavedLoginVault.normalizeHttpsOrigin(""))
        assertNull(SavedLoginVault.normalizeHttpsOrigin(null))
    }

    @Test
    fun hostsMatchForAutofill_matchesSubdomainsAndRejectsLookalikes() {
        assertTrue(SavedLoginVault.hostsMatchForAutofill("accounts.google.com", "google.com"))
        assertTrue(SavedLoginVault.hostsMatchForAutofill("accounts.google.com", "mail.google.com"))
        assertTrue(SavedLoginVault.hostsMatchForAutofill("www.tiktok.com", "m.tiktok.com"))

        assertFalse(SavedLoginVault.hostsMatchForAutofill("google.com", "evilgoogle.com"))
        assertFalse(SavedLoginVault.hostsMatchForAutofill("tiktok.com", "tiktok-login.example.com"))
    }

    @Test
    fun saveUpdateLookupAndGoogleCapture_roundTripsSafely() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val vault = SavedLoginVault(TestEncryptedVault(ctx))

        // HTTP credentials must be rejected
        assertNull(
            vault.saveOrUpdateLogin(
                origin = "http://accounts.google.com",
                username = "user@gmail.com",
                password = "secret"
            )
        )

        // Saving a Google login captures both the credential and the Google account entry
        val googleSaved = vault.saveOrUpdateLogin(
            origin = "https://accounts.google.com/v3/signin",
            username = "Champion@gmail.com",
            password = "initial-password"
        )
        assertNotNull(googleSaved)
        assertEquals(1, vault.getAllLogins().size)
        assertEquals(1, vault.googleAccounts.value.size)
        assertEquals("champion@gmail.com", vault.googleAccounts.value.first().email)

        // Subdomain lookup matches mail.google.com and google.com, never evilgoogle.com
        assertEquals(1, vault.findLoginsForOrigin("https://mail.google.com").size)
        assertEquals(0, vault.findLoginsForOrigin("https://evilgoogle.com").size)

        // Updating same host + username deduplicates instead of creating duplicates
        val updated = vault.saveOrUpdateLogin(
            origin = "https://accounts.google.com",
            username = "champion@gmail.com",
            password = "rotated-password"
        )
        assertNotNull(updated)
        assertEquals(1, vault.getAllLogins().size)
        assertEquals("rotated-password", vault.findLoginsForOrigin("accounts.google.com").single().password)

        // Never-save host tracking works & explicit save clears never-save
        vault.markNeverSaveHost("https://www.tiktok.com/login")
        assertTrue(vault.isNeverSaveHost("www.tiktok.com"))
        vault.saveOrUpdateLogin(origin = "https://www.tiktok.com", username = "@creator", password = "pw")
        assertFalse(vault.isNeverSaveHost("www.tiktok.com"))

        // Deletion & clearing
        vault.deleteLogin(googleSaved!!.guid)
        assertEquals(1, vault.getAllLogins().size)
        vault.removeGoogleAccount("champion@gmail.com")
        assertTrue(vault.googleAccounts.value.isEmpty())
        vault.clearAllLogins()
        assertTrue(vault.getAllLogins().isEmpty())
    }

    @Test
    fun internalFrameAndIntentFallbackValidators_workSafely() {
        val allowAnyPublic: (String) -> Boolean = { com.example.domain.OriginValidator.isPublicHttpsUrl(it) }

        assertTrue(com.example.domain.OriginValidator.isInternalFrameUriAllowed("about:blank", allowAnyPublic))
        assertTrue(com.example.domain.OriginValidator.isInternalFrameUriAllowed("about:srcdoc", allowAnyPublic))
        assertTrue(
            com.example.domain.OriginValidator.isInternalFrameUriAllowed(
                "blob:https://accounts.google.com/4b1c5f6a-1234",
                allowAnyPublic
            )
        )
        assertFalse(
            com.example.domain.OriginValidator.isInternalFrameUriAllowed(
                "blob:http://evil.example/123",
                allowAnyPublic
            )
        )
        assertFalse(
            com.example.domain.OriginValidator.isInternalFrameUriAllowed(
                "blob:https://localhost/123",
                allowAnyPublic
            )
        )

        val fallback = com.example.domain.OriginValidator.extractIntentFallbackHttpsUrl(
            "intent://signin#Intent;scheme=https;package=com.google.android.gms;S.browser_fallback_url=https%3A%2F%2Faccounts.google.com%2Fv3%2Fsignin;end"
        )
        assertEquals("https://accounts.google.com/v3/signin", fallback)

        assertNull(
            com.example.domain.OriginValidator.extractIntentFallbackHttpsUrl(
                "intent://local#Intent;S.browser_fallback_url=http%3A%2F%2F127.0.0.1%2Fhack;end"
            )
        )
    }
}
