package com.riyadm.syncpipit.data

import androidx.room.withTransaction
import com.riyadm.syncpipit.core.contract.AccountConnector
import com.riyadm.syncpipit.core.contract.BackupException
import com.riyadm.syncpipit.core.contract.BackupManager
import com.riyadm.syncpipit.core.contract.BackupProblem
import com.riyadm.syncpipit.core.contract.BackupSummary
import com.riyadm.syncpipit.core.contract.SecretStore
import com.riyadm.syncpipit.core.contract.SettingsRepository
import com.riyadm.syncpipit.core.model.AccountStatus
import com.riyadm.syncpipit.core.model.LockSettings
import com.riyadm.syncpipit.core.model.SyncException
import com.riyadm.syncpipit.data.db.SyncDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream

class JsonBackupManager internal constructor(
    private val db: SyncDatabase,
    private val accounts: RoomAccountRepository,
    private val pairs: RoomPairRepository,
    private val settings: SettingsRepository,
    private val secrets: SecretStore,
    private val connector: AccountConnector,
    private val appFolder: File,
    private val now: () -> Long = System::currentTimeMillis,
) : BackupManager {

    override suspend fun export(out: OutputStream, password: String?) = withContext(Dispatchers.IO) {
        val current = settings.current()
        val allPairs = pairs.all()
        val open = BackupFile(
            createdAt = now(),
            accounts = db.accounts().all().map { it.toModel() },
            // What this installation knows about both sides is not true anywhere else.
            pairs = allPairs.map { it.copy(reviewed = false, hold = null) },
            // The PIN stays on this device, and the automation secret must not be readable in the file.
            settings = current.copy(lock = LockSettings(), automation = current.automation.copy(enabled = false, secret = "")),
        )
        val file = if (password == null) open else {
            val names = current.oauthClientIds.keys.map(SecretStore::oauthSecret) + allPairs.filter { it.encryption != null }.map { SecretStore.pairPassword(it.id) }
            val values = names.mapNotNull { name -> secrets.get(name)?.let { name to it } }.toMap()
            open.seal(BackupSecrets(connector.exportConfig(), current.automation.secret, values), password)
        }
        out.write(file.encode().toByteArray())
        out.flush()
    }

    override suspend fun inspect(input: InputStream) = withContext(Dispatchers.IO) { read(input).summary() }

    override suspend fun restore(input: InputStream, password: String?) = withContext(Dispatchers.IO) {
        // Everything is read and decrypted before anything is changed.
        val file = read(input)
        val sealed = if (password != null && file.sealed != null) file.unseal(password) else null
        if (sealed != null) {
            try {
                connector.importConfig(sealed.engineConfig)
            } catch (e: SyncException) {
                throw BackupException(BackupProblem.DAMAGED, e.message.orEmpty(), e)
            }
            file.secretsToRestore(sealed).forEach { (name, value) -> secrets.put(name, value) }
        }
        db.withTransaction {
            file.accounts.forEach { account ->
                val status = if (sealed != null) account.status else accounts.get(account.id)?.status ?: AccountStatus.SIGN_IN_REQUIRED
                accounts.save(account.copy(status = status))
            }
            file.pairs.forEach { pair ->
                val options = (pair.options ?: file.settings.syncOptions).copy(autosync = false)
                pairs.replace(pair.copy(reviewed = false, hold = null, options = options))
            }
            if (sealed != null) {
                // Their account signs in as it did at the time of the backup, which may be to another place than now.
                val accountIds = file.accounts.mapTo(HashSet()) { it.id }
                val pairIds = file.pairs.mapTo(HashSet()) { it.id }
                pairs.all().filter { it.accountId in accountIds && it.id !in pairIds }.forEach { pairs.startOver(it.id) }
            }
        }
        settings.update { current ->
            file.settings.copy(
                onboardingDone = true,
                lock = current.lock,
                automation = if (sealed != null) file.settings.automation.copy(secret = sealed.automationSecret) else current.automation,
                updates = file.settings.updates.copy(lastCheck = current.updates.lastCheck),
            )
        }
        file.summary()
    }

    private fun read(input: InputStream) = BackupFile.read(input, connector.providers.map { it.id }).also {
        if (it.syncs(appFolder)) throw BackupException(BackupProblem.DAMAGED, "A folder pair of this backup leads into the app's own folder")
    }

    private fun BackupFile.summary() = BackupSummary(accounts.size, pairs.size, createdAt, sealed != null)
}
