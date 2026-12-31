package com.riyadm.syncpipit.data

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.riyadm.syncpipit.core.contract.AccountConnector
import com.riyadm.syncpipit.core.contract.BackupException
import com.riyadm.syncpipit.core.contract.BackupProblem
import com.riyadm.syncpipit.core.contract.SecretStore
import com.riyadm.syncpipit.core.contract.SettingsRepository
import com.riyadm.syncpipit.core.model.*
import com.riyadm.syncpipit.core.plan.BaseEntry
import com.riyadm.syncpipit.data.db.SyncDatabase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

@RunWith(AndroidJUnit4::class)
class BackupRoundTripTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private inner class Phone {
        val db = Room.inMemoryDatabaseBuilder(context, SyncDatabase::class.java).build().also(open::add)
        val secrets = MemorySecrets()
        val pairs = RoomPairRepository(db, secrets)
        val accounts = RoomAccountRepository(db, pairs)
        val baseline = RoomBaselineRepository(db)
        val connector = FakeConnector()
        val settings = object : SettingsRepository {
            override val settings = MutableStateFlow(AppSettings())
            override suspend fun current() = settings.value
            override suspend fun update(change: (AppSettings) -> AppSettings) { settings.value = change(settings.value) }
        }
        val backup = JsonBackupManager(db, accounts, pairs, settings, secrets, connector, context.dataDir) { 42 }
    }

    private val open = mutableListOf<SyncDatabase>()

    @After fun close() = open.forEach { it.close() }

    private val pair = FolderPair(
        "p", "Docs", localRoot = "/sdcard/Docs", accountId = "a", remoteRoot = "Docs", encryption = PairEncryption(), reviewed = true,
        hold = PairHold(HoldReason.MASS_DELETE), instantUpload = true,
    )

    private suspend fun fill(phone: Phone) = with(phone) {
        accounts.save(Account("a", "smb", "NAS"))
        pairs.save(pair)
        baseline.put(pair, listOf(BaseEntry("private-name.txt", false)))
        secrets.put(SecretStore.pairPassword("p"), "crypt-password")
        secrets.put(SecretStore.oauthSecret("gdrive"), "client-secret")
        connector.config = """{"a":{"pass":"nas-password"}}"""
        settings.update {
            it.copy(
                historyDays = 12, oauthClientIds = mapOf("gdrive" to "id"), automation = AutomationSettings(true, "automation-secret"),
                lock = LockSettings(enabled = true),
            )
        }
    }

    private suspend fun export(phone: Phone, password: String?) = ByteArrayOutputStream().also { phone.backup.export(it, password) }.toByteArray()

    @Test fun withPassword() = runBlocking {
        val old = Phone().also { fill(it) }
        val bytes = export(old, "pw")
        val text = bytes.decodeToString()
        for (secret in listOf("crypt-password", "client-secret", "nas-password", "automation-secret", "private-name")) {
            assertFalse(secret, text.contains(secret))
        }

        val new = Phone()
        assertTrue(new.backup.inspect(bytes.inputStream()).includesSecrets)
        val summary = new.backup.restore(bytes.inputStream(), "pw")
        assertEquals(listOf(1, 1), listOf(summary.accounts, summary.pairs))
        assertEquals(42L, summary.createdAt)

        val restored = new.pairs.get("p")!!
        assertFalse(restored.reviewed)
        assertNull(restored.hold)
        assertFalse(restored.options!!.autosync)
        assertEquals(pair.encryption, restored.encryption)
        assertTrue(new.baseline.load("p").isEmpty())
        assertEquals(old.connector.config, new.connector.config)
        assertEquals("crypt-password", new.secrets.get(SecretStore.pairPassword("p")))
        assertEquals("client-secret", new.secrets.get(SecretStore.oauthSecret("gdrive")))
        assertEquals(AccountStatus.CONNECTED, new.accounts.get("a")!!.status)
        with(new.settings.current()) {
            assertEquals(12, historyDays)
            assertEquals("automation-secret", automation.secret)
            assertFalse("automation stays off until the user turns it on", automation.enabled)
            assertFalse("no PIN is restored, so no lock either", lock.enabled)
        }
    }

    @Test fun withoutPassword() = runBlocking {
        val old = Phone().also { fill(it) }
        val bytes = export(old, null)
        val new = Phone()
        assertFalse(new.backup.inspect(bytes.inputStream()).includesSecrets)
        new.backup.restore(bytes.inputStream(), null)
        assertEquals(AccountStatus.SIGN_IN_REQUIRED, new.accounts.get("a")!!.status)
        assertNotNull(new.pairs.get("p"))
        assertNull(new.connector.config)
        assertEquals("", new.settings.current().automation.secret)
    }

    @Test fun restoringOverAKnownPairForgetsItsBaseline() = runBlocking {
        val phone = Phone().also { fill(it) }
        val bytes = export(phone, null)
        phone.backup.restore(bytes.inputStream(), null)
        assertTrue(phone.baseline.load("p").isEmpty())
        assertFalse(phone.pairs.get("p")!!.reviewed)
        assertTrue("this device keeps its own lock", phone.settings.current().lock.enabled)
        assertEquals("already signed in here", AccountStatus.CONNECTED, phone.accounts.get("a")!!.status)
    }

    @Test fun pairsAddedAfterTheBackupStartOverWhenTheirAccountIsReplaced() = runBlocking {
        val phone = Phone().also { fill(it) }
        val open = export(phone, null)
        val sealed = export(phone, "pw")
        val later = FolderPair("later", "Music", localRoot = "/sdcard/Music", accountId = "a", remoteRoot = "Music")
        phone.pairs.save(later)
        phone.baseline.put(later, listOf(BaseEntry("x", false)))
        phone.backup.restore(open.inputStream(), null)
        assertEquals("the sign-in stayed", 1, phone.baseline.load("later").size)
        // The account may have led to another server when the backup was made. What is missing there was not deleted.
        phone.backup.restore(sealed.inputStream(), "pw")
        assertTrue(phone.baseline.load("later").isEmpty())
        assertNotNull(phone.pairs.get("later"))
    }

    @Test fun aWrongPasswordChangesNothing() = runBlocking {
        val bytes = export(Phone().also { fill(it) }, "pw")
        val new = Phone()
        try {
            new.backup.restore(bytes.inputStream(), "wrong")
            fail("Accepted")
        } catch (e: BackupException) {
            assertEquals(BackupProblem.WRONG_PASSWORD, e.problem)
        }
        assertTrue(new.pairs.all().isEmpty())
        assertEquals(AppSettings(), new.settings.current())
    }

    @Test fun signInsTheEngineRefusesChangeNothing() = runBlocking {
        val bytes = export(Phone().also { fill(it) }, "pw")
        val new = Phone().also { it.connector.refuses = true }
        try {
            new.backup.restore(bytes.inputStream(), "pw")
            fail("Accepted")
        } catch (e: BackupException) {
            assertEquals(BackupProblem.DAMAGED, e.problem)
        }
        assertTrue(new.pairs.all().isEmpty())
        assertNull(new.secrets.get(SecretStore.pairPassword("p")))
    }

    private class FakeConnector : AccountConnector {
        var config: String? = null
        var refuses = false
        override val providers = listOf(ProviderSpec("smb", "SMB", ProviderGroup.NETWORK, AuthKind.FORM, "smb"))
        override fun provider(id: String) = error("not used")
        override fun connect(spec: ProviderSpec, values: Map<String, String>, existing: Account?) = emptyFlow<Nothing>()
        override suspend fun answer(value: String) = Unit
        override suspend fun disconnect(account: Account) = Unit
        override suspend fun setPairPassword(pairId: String, account: Account, remoteRoot: String, password: String?, encryptNames: Boolean) = Unit
        override suspend fun exportConfig() = config.orEmpty()
        override suspend fun importConfig(json: String) { if (refuses) throw SyncException(ErrorKind.UNKNOWN) else config = json }
    }
}
