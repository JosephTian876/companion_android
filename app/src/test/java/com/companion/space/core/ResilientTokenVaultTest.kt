package com.companion.space.core

import android.security.keystore.KeyPermanentlyInvalidatedException
import com.companion.space.core.security.InMemoryVaultStorage
import com.companion.space.core.security.ResilientTokenVault
import com.companion.space.core.security.VaultCryptoBackend
import com.companion.space.core.security.VaultReadResult
import com.companion.space.core.security.VaultTokens
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class ResilientTokenVaultTest {

    private class FakeAesGcmCryptoBackend : VaultCryptoBackend {
        private var key: SecretKey = generateKey()
        private val random = SecureRandom()

        var failNextDecryptCount: Int = 0
        var decryptExceptionFactory: () -> Exception = { IOException("Transient Keystore Binder timeout") }
        var decryptCalls: Int = 0
        var keyDeletedCount: Int = 0

        override fun encrypt(plaintext: ByteArray): ByteArray {
            val iv = ByteArray(12).also { random.nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
            val encrypted = cipher.doFinal(plaintext)
            return ByteArray(1 + iv.size + encrypted.size).apply {
                this[0] = iv.size.toByte()
                System.arraycopy(iv, 0, this, 1, iv.size)
                System.arraycopy(encrypted, 0, this, 1 + iv.size, encrypted.size)
            }
        }

        override fun decrypt(ciphertext: ByteArray): ByteArray {
            decryptCalls++
            if (failNextDecryptCount > 0) {
                failNextDecryptCount--
                throw decryptExceptionFactory()
            }
            val ivLen = ciphertext[0].toInt() and 0xFF
            val iv = ciphertext.copyOfRange(1, 1 + ivLen)
            val data = ciphertext.copyOfRange(1 + ivLen, ciphertext.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            return cipher.doFinal(data)
        }

        override fun deleteKeyQuietly() {
            keyDeletedCount++
            key = generateKey()
        }

        private fun generateKey(): SecretKey =
            KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    }

    @Test
    fun encryptDecryptRoundTripPreservesAllTokenFields() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val crypto = FakeAesGcmCryptoBackend()
        val storage = InMemoryVaultStorage()
        val vault = ResilientTokenVault(
            cryptoBackend = crypto,
            storageBackend = storage,
            ioDispatcher = dispatcher,
            retryDelaysMs = listOf(1L, 2L),
        )

        val expected = VaultTokens(
            sessionToken = "sess_v2_abcdef123456",
            refreshToken = "refr_v2_9876543210xyz",
            pairingToken = null,
            deviceId = "android-aabbccddeeff",
            sessionExpiresAt = 1796754900.0,
            refreshExpiresAt = 1798742100.0,
        )

        assertTrue(vault.saveTokens(expected).isSuccess)
        vault.clearMemoryCacheOnly()

        val result = vault.readTokens(useCache = false)
        assertTrue(result is VaultReadResult.Success)
        assertEquals(expected, (result as VaultReadResult.Success).value)
        assertNotNull(storage.readString("vault_tokens_blob_v1"))
    }

    @Test
    fun transientErrorPreservesStoredCiphertextAndRecoversAfterRetry() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val crypto = FakeAesGcmCryptoBackend()
        val storage = InMemoryVaultStorage()
        val vault = ResilientTokenVault(
            cryptoBackend = crypto,
            storageBackend = storage,
            ioDispatcher = dispatcher,
            retryDelaysMs = listOf(1L, 2L),
        )

        val saved = VaultTokens(
            sessionToken = "sess_keep_me",
            refreshToken = "refr_keep_me",
            deviceId = "android-dev-02",
        )
        assertTrue(vault.saveTokens(saved).isSuccess)
        val rawBlobBefore = storage.readString("vault_tokens_blob_v1")
        assertNotNull(rawBlobBefore)

        // Force all 3 attempts (initial + 2 retries) to fail with transient IO/Binder error
        vault.clearMemoryCacheOnly()
        crypto.failNextDecryptCount = 3
        val transientRes = vault.readTokens(useCache = false)

        assertTrue("Expected TransientError, got $transientRes", transientRes is VaultReadResult.TransientError)
        assertEquals(3, crypto.decryptCalls)
        assertEquals(0, crypto.keyDeletedCount)
        // CRITICAL: Stored ciphertext MUST STILL BE INTACT!
        assertEquals(rawBlobBefore, storage.readString("vault_tokens_blob_v1"))

        // Once Keystore recovers, the next read MUST succeed and return the original tokens
        val recovered = vault.readTokens(useCache = false)
        assertTrue(recovered is VaultReadResult.Success)
        assertEquals(saved, (recovered as VaultReadResult.Success).value)
    }

    @Test
    fun transientErrorRecoversMidRetryBackoff() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val crypto = FakeAesGcmCryptoBackend()
        val storage = InMemoryVaultStorage()
        val vault = ResilientTokenVault(
            cryptoBackend = crypto,
            storageBackend = storage,
            ioDispatcher = dispatcher,
            retryDelaysMs = listOf(1L, 2L, 4L),
        )

        val saved = VaultTokens(sessionToken = "sess_mid_retry", refreshToken = "refr_mid_retry")
        vault.saveTokens(saved)
        vault.clearMemoryCacheOnly()

        // Fail twice, succeed on 3rd attempt
        crypto.failNextDecryptCount = 2
        val result = vault.readTokens(useCache = false)
        assertTrue(result is VaultReadResult.Success)
        assertEquals(saved, (result as VaultReadResult.Success).value)
        assertEquals(3, crypto.decryptCalls)
    }

    @Test
    fun permanentInvalidationClearsStoredCiphertextAndRotatesKey() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val crypto = FakeAesGcmCryptoBackend()
        val storage = InMemoryVaultStorage()
        val vault = ResilientTokenVault(
            cryptoBackend = crypto,
            storageBackend = storage,
            ioDispatcher = dispatcher,
            retryDelaysMs = listOf(1L, 2L),
        )

        vault.saveTokens(VaultTokens(sessionToken = "sess_invalidated"))
        vault.clearMemoryCacheOnly()

        crypto.failNextDecryptCount = 1
        crypto.decryptExceptionFactory = { KeyPermanentlyInvalidatedException() }

        val res = vault.readTokens(useCache = false)
        assertTrue(res is VaultReadResult.PermanentlyInvalidated)
        assertEquals(1, crypto.keyDeletedCount)
        assertNull(storage.readString("vault_tokens_blob_v1"))
        assertEquals(VaultReadResult.Empty, vault.readTokens(useCache = false))
    }

    @Test
    fun clearAllExplicitlyWipesStoredTokens() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val crypto = FakeAesGcmCryptoBackend()
        val storage = InMemoryVaultStorage()
        val vault = ResilientTokenVault(
            cryptoBackend = crypto,
            storageBackend = storage,
            ioDispatcher = dispatcher,
            retryDelaysMs = listOf(1L),
        )

        vault.saveTokens(VaultTokens(sessionToken = "sess_to_clear"))
        assertNotNull(storage.readString("vault_tokens_blob_v1"))

        vault.clearAll()
        assertNull(storage.readString("vault_tokens_blob_v1"))
        assertEquals(VaultReadResult.Empty, vault.readTokens(useCache = false))
    }
}
