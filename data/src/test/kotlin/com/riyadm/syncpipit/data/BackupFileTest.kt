package com.riyadm.syncpipit.data

import com.riyadm.syncpipit.core.contract.BackupException
import com.riyadm.syncpipit.core.contract.BackupProblem
import com.riyadm.syncpipit.core.model.Account
import com.riyadm.syncpipit.core.model.AppSettings
import com.riyadm.syncpipit.core.model.FolderPair
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class BackupFileTest {
    private val file = BackupFile(
        createdAt = 1_000,
        accounts = listOf(Account("a", "smb", "NAS")),
        pairs = listOf(FolderPair("p", "Docs", localRoot = "/storage/emulated/0/Docs", accountId = "a", remoteRoot = "Docs")),
        settings = AppSettings(historyDays = 12),
    )
    private val secrets = BackupSecrets("""{"nas":{"pass":"hunter2"}}""", "tasker", mapOf("pair.p" to "correct horse"))

    private fun read(text: String) = BackupFile.read(text.byteInputStream())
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
        assertEquals("pair without its account", BackupProblem.DAMAGED, problem { read(text.replace("\"accountId\":\"a\"", "\"accountId\":\"b\"")) })
    }
}
