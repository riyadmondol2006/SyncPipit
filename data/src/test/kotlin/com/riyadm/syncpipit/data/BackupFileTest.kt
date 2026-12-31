package com.riyadm.syncpipit.data

import com.riyadm.syncpipit.core.contract.BackupException
import com.riyadm.syncpipit.core.contract.BackupProblem
import com.riyadm.syncpipit.core.contract.SecretStore
import com.riyadm.syncpipit.core.model.Account
import com.riyadm.syncpipit.core.model.AppSettings
import com.riyadm.syncpipit.core.model.FolderPair
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class BackupFileTest {
    @get:Rule val temp = TemporaryFolder()

    private val file = BackupFile(
        createdAt = 1_000,
        accounts = listOf(Account("a", "smb", "NAS")),
        pairs = listOf(FolderPair("p", "Docs", localRoot = "/storage/emulated/0/Docs", accountId = "a", remoteRoot = "Docs")),
        settings = AppSettings(historyDays = 12),
    )
    private val secrets = BackupSecrets("""{"nas":{"pass":"hunter2"}}""", "tasker", mapOf("pair.p" to "correct horse"))

    private fun read(text: String) = BackupFile.read(text.byteInputStream(), listOf("smb"))
    private fun problem(block: () -> Unit) = assertThrows(BackupException::class.java) { block() }.problem

    @Test fun `plain round trip`() = assertEquals(file, read(file.encode()))

    @Test fun `sealed round trip hides every secret`() {
        val text = file.seal(secrets, "pässword").encode()
        for (secret in listOf("hunter2", "tasker", "correct horse")) assertFalse(text.contains(secret))
        assertEquals(secrets, read(text).unseal("pässword"))
        assertEquals(BackupProblem.WRONG_PASSWORD, problem { read(text).unseal("password") })
    }

    @Test fun `a sealed file from a version with fewer settings still opens`() {
        // The readable part is authenticated as written, so models may gain fields later.
        val older = file.copy(settings = AppSettings())
        val element = AppJson.parseToJsonElement(older.seal(secrets, "pw").encode())
        assertEquals(secrets, read(element.toString()).unseal("pw"))
    }

    @Test fun `changing the readable part breaks the seal`() {
        val text = file.seal(secrets, "pw").encode()
        val moved = text.replace("\"remoteRoot\":\"Docs\"", "\"remoteRoot\":\"Elsewhere\"")
        assertEquals(BackupProblem.WRONG_PASSWORD, problem { read(moved).unseal("pw") })
    }

    @Test fun `files that are not backups are refused`() {
        for (text in listOf("", "hello", "{}", "[1]", """{"format":"other","version":1}""")) assertEquals(text, BackupProblem.NOT_A_BACKUP, problem { read(text) })
    }

    @Test fun `newer and damaged files are told apart`() {
        val text = file.encode()
        assertEquals(BackupProblem.NEWER_VERSION, problem { read(text.replace("\"version\":1", "\"version\":2")) })
        assertEquals(BackupProblem.NOT_A_BACKUP, problem { read(text.dropLast(20)) })
        assertEquals(BackupProblem.DAMAGED, problem { read("""{"format":"syncpipit-backup","version":1}""") })
        assertEquals("service that does not exist", BackupProblem.DAMAGED, problem { read(text.replace("\"providerId\":\"smb\"", "\"providerId\":\"x\"")) })
        assertEquals("pair without its account", BackupProblem.DAMAGED, problem { read(text.replace("\"accountId\":\"a\"", "\"accountId\":\"b\"")) })
    }

    @Test fun `only secrets of its own pairs and services are restored`() {
        val own = file.copy(settings = AppSettings(oauthClientIds = mapOf("gdrive" to "id")))
        val wanted = mapOf(SecretStore.pairPassword("p") to "a", SecretStore.oauthSecret("gdrive") to "b")
        val foreign = mapOf(SecretStore.ENGINE_CONFIG_PASSWORD to "known to the sender", SecretStore.pairPassword("other") to "c", SecretStore.oauthSecret("box") to "d")
        assertEquals(wanted, own.secretsToRestore(BackupSecrets(secrets = wanted + foreign)))
    }

    @Test fun `pairs that reach into the app's own folder are noticed`() {
        val app = File(temp.newFolder("data"), "app").apply { mkdirs() }
        val link = Files.createSymbolicLink(File(temp.root, "link").toPath(), app.toPath()).toFile()
        fun syncs(root: String) = file.copy(pairs = file.pairs.map { it.copy(localRoot = root) }).syncs(app)
        for (root in listOf(app.path, "$app/shared_prefs", "${temp.root}/x/../data/app", link.path, app.parent!!, "/")) assertTrue(root, syncs(root))
        for (root in listOf("${temp.root}/storage", "${app.path}2", "content://com.android.externalstorage.documents/tree/primary%3ADocs")) assertFalse(root, syncs(root))
    }

    /** Ids become names of config sections and of a cache folder that is deleted with everything in it. */
    @Test fun `ids that could lead somewhere else are refused`() {
        for (id in listOf("", "../../files", "../../../../../../storage/emulated/0", "a/b", "x,ssh=\"sh\"", "a:b", "a b")) {
            assertEquals(id, BackupProblem.DAMAGED, problem { read(file.copy(pairs = file.pairs.map { it.copy(id = id) }).encode()) })
            val account = file.copy(accounts = file.accounts.map { it.copy(id = id) }, pairs = file.pairs.map { it.copy(accountId = id) })
            assertEquals(id, BackupProblem.DAMAGED, problem { read(account.encode()) })
        }
    }
}
