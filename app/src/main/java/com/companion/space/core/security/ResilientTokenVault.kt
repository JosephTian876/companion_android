package com.companion.space.core.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.KeyStore
import java.util.Base64
import java.util.UUID
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/** Thrown when the AndroidKeyStore secret key alias no longer exists for stored ciphertext. */
class VaultKeyMissingException(message: String) : IllegalStateException(message)

@Serializable
data class VaultTokens(
    val sessionToken: String? = null,
    val refreshToken: String? = null,
    val pairingToken: String? = null,
    val deviceId: String? = null,
    val sessionExpiresAt: Double = 0.0,
    val refreshExpiresAt: Double = 0.0,
    val pairingId: String = "",
    val gatewayId: String = "",
    val userId: String = "",
    val personaId: String = "",
    val refreshRetryNonce: Boolean = false,
    val momentReceipts: Boolean = false,
    val locationReceipts: Boolean = false,
    val travelPlanRevision: Boolean = false,
    val healthSnapshotPatch: Boolean = false,
) {
    val hasAnyCredential: Boolean
        get() = !sessionToken.isNullOrBlank() || !refreshToken.isNullOrBlank()
}

sealed interface VaultReadResult<out T> {
    data class Success<T>(val value: T) : VaultReadResult<T>
    data object Empty : VaultReadResult<Nothing>
    data class TransientError(val cause: Throwable, val message: String) : VaultReadResult<Nothing>
    data class PermanentlyInvalidated(val cause: Throwable) : VaultReadResult<Nothing>
}

/**
 * Injectable crypto backend so ResilientTokenVault is 100% deterministic in JVM unit tests.
 */
interface VaultCryptoBackend {
    @Throws(Exception::class)
    fun encrypt(plaintext: ByteArray): ByteArray

    @Throws(Exception::class)
    fun decrypt(ciphertext: ByteArray): ByteArray

    fun deleteKeyQuietly() {}
}

interface VaultStorageBackend {
    fun readString(key: String): String?
    fun writeString(key: String, value: String)
    fun remove(key: String)
    fun clear()
}

class SharedPreferencesVaultStorage(
    context: Context,
    prefsName: String = PREFS_NAME,
) : VaultStorageBackend {
    private val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    override fun readString(key: String): String? = prefs.getString(key, null)

    override fun writeString(key: String, value: String) {
        // Synchronous commit on Dispatchers.IO guarantees newly rotated refresh_token survives
        // immediate process kills (preventing RFC 6819 replay revocation on next cold start).
        check(prefs.edit().putString(key, value).commit()) { "无法保存凭证" }
    }

    override fun remove(key: String) {
        prefs.edit().remove(key).commit()
    }

    override fun clear() {
        check(prefs.edit().clear().commit()) { "无法清除凭证" }
    }

    companion object {
        const val PREFS_NAME = "companion_space_token_vault_v1"
    }
}

class InMemoryVaultStorage : VaultStorageBackend {
    private val map = LinkedHashMap<String, String>()

    @Synchronized
    override fun readString(key: String): String? = map[key]

    @Synchronized
    override fun writeString(key: String, value: String) {
        map[key] = value
    }

    @Synchronized
    override fun remove(key: String) {
        map.remove(key)
    }

    @Synchronized
    override fun clear() {
        map.clear()
    }
}

/**
 * Hardware-backed AndroidKeyStore AES-256-GCM crypto backend.
 * Does NOT require screen unlock so Doze heartbeats & boot recovery remain operational.
 */
class AndroidKeyStoreCryptoBackend(
    private val keyAlias: String = DEFAULT_KEY_ALIAS,
) : VaultCryptoBackend {

    override fun encrypt(plaintext: ByteArray): ByteArray {
        val secretKey = getOrCreateSecretKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext)
        val packed = ByteArray(1 + iv.size + ciphertext.size)
        packed[0] = iv.size.toByte()
        System.arraycopy(iv, 0, packed, 1, iv.size)
        System.arraycopy(ciphertext, 0, packed, 1 + iv.size, ciphertext.size)
        return packed
    }

    override fun decrypt(ciphertext: ByteArray): ByteArray {
        require(ciphertext.size > 2) { "Encrypted payload is truncated" }
        val ivLen = ciphertext[0].toInt() and 0xFF
        require(ivLen in 12..16 && ciphertext.size > 1 + ivLen) { "Invalid GCM IV length: $ivLen" }
        val iv = ciphertext.copyOfRange(1, 1 + ivLen)
        val encrypted = ciphertext.copyOfRange(1 + ivLen, ciphertext.size)
        val secretKey = getExistingSecretKey()
            ?: throw VaultKeyMissingException("Keystore key missing for alias $keyAlias")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(encrypted)
    }

    override fun deleteKeyQuietly() {
        runCatching {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (ks.containsAlias(keyAlias)) {
                ks.deleteEntry(keyAlias)
            }
        }
    }

    private fun getExistingSecretKey(): SecretKey? {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        return ks.getKey(keyAlias, null) as? SecretKey
    }

    private fun getOrCreateSecretKey(): SecretKey {
        getExistingSecretKey()?.let { return it }
        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val DEFAULT_KEY_ALIAS = "companion_space_aes256_gcm_vault_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
    }
}

/**
 * Resilient AES-256-GCM token vault.
 *
 * CRITICAL INVARIANT:
 * - On ANY transient Keystore/Binder/IO error, stored ciphertext is NEVER wiped or deleted.
 *   We retry with exponential backoff and return VaultReadResult.TransientError so callers
 *   keep the user's pairing intact and retry once Keystore recovers.
 * - Stored ciphertext is cleared ONLY on explicit KeyPermanentlyInvalidatedException or
 *   explicit clearAll().
 */
@Singleton
class ResilientTokenVault(
    private val cryptoBackend: VaultCryptoBackend,
    private val storageBackend: VaultStorageBackend,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val retryDelaysMs: List<Long> = DEFAULT_RETRY_DELAYS_MS,
) {

    @Inject
    constructor(@ApplicationContext context: Context) : this(
        cryptoBackend = AndroidKeyStoreCryptoBackend(),
        storageBackend = SharedPreferencesVaultStorage(context),
        ioDispatcher = Dispatchers.IO,
        retryDelaysMs = DEFAULT_RETRY_DELAYS_MS,
    )

    private val mutex = Mutex()
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    @Volatile
    private var cachedTokens: VaultTokens? = null

    suspend fun readTokens(useCache: Boolean = true): VaultReadResult<VaultTokens> = mutex.withLock {
        if (useCache) {
            cachedTokens?.let { return VaultReadResult.Success(it) }
        }
        return readTokensLocked()
    }

    private suspend fun readTokensLocked(): VaultReadResult<VaultTokens> = withContext(ioDispatcher) {
        val encoded = try {
            storageBackend.readString(BLOB_KEY)
        } catch (t: Throwable) {
            return@withContext VaultReadResult.TransientError(t, "读取加密存储失败：${t.message.orEmpty()}")
        }

        if (encoded.isNullOrBlank()) {
            return@withContext VaultReadResult.Empty
        }

        val rawCiphertext = try {
            Base64.getDecoder().decode(encoded)
        } catch (t: Throwable) {
            // Preserve raw blob on unexpected decode failure rather than silently wiping
            return@withContext VaultReadResult.TransientError(t, "密钥密文解码异常")
        }

        var lastError: Throwable? = null
        val totalAttempts = retryDelaysMs.size + 1
        for (attempt in 0 until totalAttempts) {
            try {
                val plaintext = cryptoBackend.decrypt(rawCiphertext)
                val parsed = json.decodeFromString<VaultTokens>(plaintext.decodeToString())
                cachedTokens = parsed
                return@withContext VaultReadResult.Success(parsed)
            } catch (invalidated: KeyPermanentlyInvalidatedException) {
                // ONLY permanent invalidation clears stored ciphertext and rotates the key.
                cachedTokens = null
                runCatching { storageBackend.remove(BLOB_KEY) }
                cryptoBackend.deleteKeyQuietly()
                return@withContext VaultReadResult.PermanentlyInvalidated(invalidated)
            } catch (badTag: AEADBadTagException) {
                // Permanent GCM authentication tag mismatch (key regenerated or blob corrupted):
                // transition cleanly to PermanentlyInvalidated so user can re-pair instead of looping forever.
                cachedTokens = null
                runCatching { storageBackend.remove(BLOB_KEY) }
                cryptoBackend.deleteKeyQuietly()
                return@withContext VaultReadResult.PermanentlyInvalidated(badTag)
            } catch (missingKey: VaultKeyMissingException) {
                cachedTokens = null
                runCatching { storageBackend.remove(BLOB_KEY) }
                cryptoBackend.deleteKeyQuietly()
                return@withContext VaultReadResult.PermanentlyInvalidated(missingKey)
            } catch (t: Throwable) {
                lastError = t
                if (attempt < retryDelaysMs.size) {
                    val waitMs = retryDelaysMs[attempt]
                    if (waitMs > 0L) delay(waitMs)
                }
            }
        }

        // CRITICAL: Never wipe storageBackend on transient failures!
        VaultReadResult.TransientError(
            cause = lastError ?: IllegalStateException("Keystore temporarily unavailable"),
            message = "系统密钥库暂时不可用，已保留本地凭证待自动重试",
        )
    }

    suspend fun saveTokens(tokens: VaultTokens): Result<Unit> = mutex.withLock {
        saveTokensLocked(tokens)
    }

    private suspend fun saveTokensLocked(tokens: VaultTokens): Result<Unit> = withContext(ioDispatcher) {
        val plaintext = json.encodeToString(tokens).encodeToByteArray()
        var lastError: Throwable? = null
        val totalAttempts = retryDelaysMs.size + 1

        for (attempt in 0 until totalAttempts) {
            try {
                val encrypted = cryptoBackend.encrypt(plaintext)
                val encoded = Base64.getEncoder().encodeToString(encrypted)
                storageBackend.writeString(BLOB_KEY, encoded)
                cachedTokens = tokens
                return@withContext Result.success(Unit)
            } catch (invalidated: KeyPermanentlyInvalidatedException) {
                cryptoBackend.deleteKeyQuietly()
                lastError = invalidated
                if (attempt < retryDelaysMs.size) {
                    val waitMs = retryDelaysMs[attempt]
                    if (waitMs > 0L) delay(waitMs)
                }
            } catch (t: Throwable) {
                lastError = t
                if (attempt < retryDelaysMs.size) {
                    val waitMs = retryDelaysMs[attempt]
                    if (waitMs > 0L) delay(waitMs)
                }
            }
        }

        Result.failure(lastError ?: IllegalStateException("Failed to encrypt vault tokens"))
    }

    suspend fun updateTokens(transform: (VaultTokens) -> VaultTokens): VaultReadResult<VaultTokens> =
        mutex.withLock {
            val base = when (val current = cachedTokens?.let { VaultReadResult.Success(it) } ?: readTokensLocked()) {
                is VaultReadResult.Success -> current.value
                VaultReadResult.Empty -> VaultTokens()
                is VaultReadResult.PermanentlyInvalidated -> VaultTokens()
                is VaultReadResult.TransientError -> return@withLock current
            }
            val updated = transform(base)
            val saveResult = saveTokensLocked(updated)
            if (saveResult.isSuccess) {
                VaultReadResult.Success(updated)
            } else {
                VaultReadResult.TransientError(
                    cause = saveResult.exceptionOrNull() ?: IllegalStateException("Save failed"),
                    message = "保存加密凭证失败，已保留原凭证",
                )
            }
        }

    suspend fun getOrCreateDeviceId(): String = mutex.withLock {
        val existing = cachedTokens?.deviceId?.takeIf { it.isNotBlank() }
        if (existing != null) return existing

        when (val read = readTokensLocked()) {
            is VaultReadResult.Success -> {
                val id = read.value.deviceId?.takeIf { it.isNotBlank() }
                if (id != null) return id
                val generated = generateDeviceId()
                saveTokensLocked(read.value.copy(deviceId = generated)).getOrThrow()
                return generated
            }
            VaultReadResult.Empty, is VaultReadResult.PermanentlyInvalidated -> {
                val generated = generateDeviceId()
                saveTokensLocked(VaultTokens(deviceId = generated)).getOrThrow()
                return generated
            }
            is VaultReadResult.TransientError -> {
                // Do not overwrite vault while keystore is transiently unavailable.
                throw read.cause
            }
        }
    }

    suspend fun clearAll() = mutex.withLock {
        withContext(ioDispatcher) {
            cachedTokens = null
            storageBackend.clear()
        }
    }

    /**
     * Clears only the in-memory cache (for lifecycle/test verification against encrypted storage).
     */
    fun clearMemoryCacheOnly() {
        cachedTokens = null
    }

    private fun generateDeviceId(): String = "android-${UUID.randomUUID().toString().replace("-", "").take(12)}"

    companion object {
        private const val BLOB_KEY = "vault_tokens_blob_v1"
        val DEFAULT_RETRY_DELAYS_MS = listOf(120L, 300L, 750L)
    }
}
