package com.riyadm.syncpipit.data

import com.riyadm.syncpipit.core.contract.BackupException
import com.riyadm.syncpipit.core.contract.BackupProblem
import com.riyadm.syncpipit.core.contract.SecretStore
import com.riyadm.syncpipit.core.model.Account
import com.riyadm.syncpipit.core.model.AppSettings
import com.riyadm.syncpipit.core.model.FolderPair
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Transient
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.io.InputStream
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** The backup container. Everything but [sealed] is readable, so the app can say what is inside before asking for a password. */
@Serializable
internal data class BackupFile(
    val format: String = FORMAT,
    val version: Int = VERSION,
    val createdAt: Long,
    val accounts: List<Account>,
    val pairs: List<FolderPair>,
    val settings: AppSettings,
    val sealed: SealedSecrets? = null,
) {
    /** The readable part exactly as it stands in the file. A later version would encode the same model differently. */
    @Transient
    private var openPart: String = ""

    fun encode(): String = AppJson.encodeToString(this)

    fun seal(secrets: BackupSecrets, password: String): BackupFile {
        val salt = random(16)
        val iv = random(12)
        openPart = openPart(AppJson.encodeToJsonElement(serializer(), this).jsonObject)
        val cipher = cipher(Cipher.ENCRYPT_MODE, password, salt, iv, ITERATIONS)
        val data = cipher.doFinal(AppJson.encodeToString(secrets).toByteArray())
        return copy(sealed = SealedSecrets(Pbkdf2.ALGORITHM, ITERATIONS, encode(salt), encode(iv), encode(data)))
    }

    fun unseal(password: String): BackupSecrets {
        val box = sealed ?: throw damaged()
        if (box.kdf != Pbkdf2.ALGORITHM || box.iterations !in 1..MAX_ITERATIONS) throw damaged()
        val text = try {
            cipher(Cipher.DECRYPT_MODE, password, decode(box.salt), decode(box.iv), box.iterations).doFinal(decode(box.data))
        } catch (e: GeneralSecurityException) {
            throw BackupException(BackupProblem.WRONG_PASSWORD, "Wrong password, or the backup was changed after it was made", e)
        } catch (e: IllegalArgumentException) {
            throw damaged(e)
        }
        return try {
            AppJson.decodeFromString(text.decodeToString())
        } catch (e: SerializationException) {
            throw damaged(e)
        }
    }

    /** Whether a pair would sync [folder], or something in it, however its path is written. The app's own folder holds its settings and sign-ins. */
    fun syncs(folder: File): Boolean = pairs.filterNot { it.localRoot.startsWith("content://") }.any {
        val root = File(it.localRoot).canonicalFile
        root.startsWith(folder.canonicalFile) || folder.canonicalFile.startsWith(root)
    }

    /** The passwords and client secrets that belong to this file's pairs and services. Any other name, such as the engine's own password, is ignored. */
    fun secretsToRestore(from: BackupSecrets): Map<String, String> {
        val names = settings.oauthClientIds.keys.map(SecretStore::oauthSecret) + pairs.map { SecretStore.pairPassword(it.id) }
        return from.secrets.filterKeys { it in names }
    }

    /** The readable part is authenticated together with the secrets: nobody can point a pair elsewhere and keep the sign-ins. */
    private fun cipher(mode: Int, password: String, salt: ByteArray, iv: ByteArray, iterations: Int): Cipher {
        val key = SecretKeySpec(Pbkdf2.derive(password.toCharArray(), salt, iterations), "AES")
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, key, GCMParameterSpec(128, iv))
            updateAAD(MessageDigest.getInstance("SHA-256").digest(openPart.toByteArray()))
        }
    }

    companion object {
        const val FORMAT = "syncpipit-backup"
        const val VERSION = 1
        const val ITERATIONS = 600_000
        private const val MAX_ITERATIONS = 10_000_000
        private const val MAX_BYTES = 32 * 1024 * 1024
        private val validId = Regex("[A-Za-z0-9_-]+")

        /** [services] are the ids of the providers this version knows; no screen can show an account of another one. */
        fun read(input: InputStream, services: Collection<String>): BackupFile {
            val bytes = input.readAtMost(MAX_BYTES) ?: throw notABackup()
            val root = try {
                AppJson.parseToJsonElement(bytes.decodeToString()) as? JsonObject
            } catch (e: SerializationException) {
                throw notABackup(e)
            } ?: throw notABackup()
            if ((root["format"] as? JsonPrimitive)?.contentOrNull != FORMAT) throw notABackup()
            val version = (root["version"] as? JsonPrimitive)?.intOrNull ?: throw damaged()
            if (version > VERSION) {
                throw BackupException(BackupProblem.NEWER_VERSION, "This backup was made by a newer version of SyncPipit. Update the app first.")
            }
            val file = try {
                AppJson.decodeFromJsonElement(serializer(), root)
            } catch (e: IllegalArgumentException) { // includes SerializationException
                throw damaged(e)
            }
            val ids = file.accounts.mapTo(HashSet()) { it.id }
            file.openPart = openPart(root)
            // Ids become names of config sections and of cache folders, so nothing but our own form gets in.
            if (file.pairs.any { it.accountId !in ids || !validId.matches(it.id) } || !ids.all(validId::matches)) throw damaged()
            if (file.accounts.any { it.providerId !in services }) throw damaged()
            return file
        }

        private fun openPart(root: JsonObject) = JsonObject(root - "sealed").toString()
        private fun notABackup(cause: Throwable? = null) = BackupException(BackupProblem.NOT_A_BACKUP, "This file is not a SyncPipit backup", cause)
        private fun damaged(cause: Throwable? = null) = BackupException(BackupProblem.DAMAGED, "This backup is damaged or incomplete", cause)
        private fun random(size: Int) = ByteArray(size).also(SecureRandom()::nextBytes)
        private fun encode(bytes: ByteArray) = Base64.getEncoder().encodeToString(bytes)
        private fun decode(text: String) = Base64.getDecoder().decode(text)

        private fun InputStream.readAtMost(limit: Int): ByteArray? {
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = read(buffer)
                if (n < 0) return out.toByteArray()
                if (out.size() + n > limit) return null
                out.write(buffer, 0, n)
            }
        }
    }
}

@Serializable
internal data class SealedSecrets(val kdf: String, val iterations: Int, val salt: String, val iv: String, val data: String)

@Serializable
internal data class BackupSecrets(val engineConfig: String = "", val automationSecret: String = "", val secrets: Map<String, String> = emptyMap())
