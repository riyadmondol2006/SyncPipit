package com.riyadm.syncpipit.data

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import com.riyadm.syncpipit.core.contract.SecretStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.MessageDigest
import java.security.ProviderException
import java.security.SecureRandom
import java.security.UnrecoverableKeyException
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Secrets as AES-GCM blobs in private preferences, with the key in the Android Keystore.
 *
 * The Keystore can lose its key (some devices do so after a system update or a changed screen lock). The values are gone
 * then: reads return null, the next write makes a new key, and the user signs in again. A Keystore that is only busy
 * must not have that effect, so other failures are retried and never delete anything.
 */
class KeystoreSecretStore internal constructor(context: Context, private val alias: String, prefsName: String) : SecretStore {
    constructor(context: Context) : this(context, "syncpipit.secrets", "secrets")

    private val prefs: SharedPreferences by lazy { context.applicationContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE) }
    private val lock = Mutex()

    override suspend fun get(key: String): String? = locked {
        val stored = prefs.getString(SECRET + key, null) ?: return@locked null
        try {
            withRetry { decrypt(key, Base64.decode(stored, Base64.NO_WRAP)) }
        } catch (e: KeyLost) {
            Log.w(TAG, "A stored secret can no longer be decrypted", e)
            prefs.edit().remove(SECRET + key).commit()
            null
        } catch (e: GeneralSecurityException) {
            Log.w(TAG, "Keystore is not available", e)
            null
        }
    }

    override suspend fun has(key: String): Boolean = locked { prefs.contains(SECRET + key) }

    override suspend fun put(key: String, value: String?) = locked {
        if (value == null) {
            prefs.edit().remove(SECRET + key).commit()
            return@locked
        }
        val blob = try {
            withRetry { encrypt(key, value) }
        } catch (_: KeyLost) {
            // Nothing written with the old key can be read any more.
            keyStore().deleteEntry(alias)
            encrypt(key, value)
        }
        prefs.edit().putString(SECRET + key, Base64.encodeToString(blob, Base64.NO_WRAP)).commit()
        Unit
    }

    /** The PIN hash does not depend on the Keystore key, so losing that key does not remove the app lock. */
    override suspend fun setPin(pin: String?) = locked {
        if (pin == null) {
            prefs.edit().remove(PIN).commit()
            return@locked
        }
        val salt = ByteArray(16).also(SecureRandom()::nextBytes)
        val hash = Pbkdf2.derive(pin.toCharArray(), salt, PIN_ITERATIONS)
        prefs.edit().putString(PIN, "$PIN_ITERATIONS:${encode(salt)}:${encode(hash)}").commit()
        Unit
    }

    override suspend fun checkPin(pin: String): Boolean = locked {
        val parts = prefs.getString(PIN, null)?.split(':')?.takeIf { it.size == 3 } ?: return@locked false
        val expected = Base64.decode(parts[2], Base64.NO_WRAP)
        MessageDigest.isEqual(expected, Pbkdf2.derive(pin.toCharArray(), Base64.decode(parts[1], Base64.NO_WRAP), parts[0].toInt()))
    }

    override suspend fun hasPin(): Boolean = locked { prefs.contains(PIN) }

    private suspend fun <T> locked(block: suspend () -> T): T = withContext(Dispatchers.IO) { lock.withLock { block() } }

    private class KeyLost(cause: Throwable) : GeneralSecurityException(cause)

    private suspend fun <T> withRetry(block: () -> T): T {
        repeat(RETRIES) { attempt ->
            try {
                return attempt(block)
            } catch (e: KeyLost) {
                throw e
            } catch (_: GeneralSecurityException) {
                delay(100L shl attempt)
            }
        }
        return attempt(block)
    }

    private fun <T> attempt(block: () -> T): T = try {
        block()
    } catch (e: AEADBadTagException) {
        throw KeyLost(e)
    } catch (e: KeyPermanentlyInvalidatedException) {
        throw KeyLost(e)
    } catch (e: UnrecoverableKeyException) {
        throw KeyLost(e)
    } catch (e: IllegalArgumentException) {
        throw KeyLost(e) // the stored blob itself is damaged
    } catch (e: ProviderException) {
        throw GeneralSecurityException(e) // how the Keystore reports being busy or out of memory
    }

    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun existingKey(): SecretKey? = keyStore().getKey(alias, null) as? SecretKey

    private fun newKey(): SecretKey = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
        init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        generateKey()
    }

    /** The name is authenticated too, so one secret cannot be passed off as another. */
    private fun encrypt(name: String, value: String): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, existingKey() ?: newKey())
        cipher.updateAAD(name.toByteArray())
        return cipher.iv + cipher.doFinal(value.toByteArray())
    }

    private fun decrypt(name: String, blob: ByteArray): String {
        require(blob.size > IV_BYTES) { "Damaged secret" }
        val key = existingKey() ?: throw KeyLost(IllegalStateException("The Keystore has no key"))
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, blob, 0, IV_BYTES))
        cipher.updateAAD(name.toByteArray())
        return cipher.doFinal(blob, IV_BYTES, blob.size - IV_BYTES).decodeToString()
    }

    private fun encode(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_WRAP)

    private companion object {
        const val TAG = "SecretStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val RETRIES = 3
        const val PIN_ITERATIONS = 200_000
        const val SECRET = "s."
        const val PIN = "pin"
    }
}
