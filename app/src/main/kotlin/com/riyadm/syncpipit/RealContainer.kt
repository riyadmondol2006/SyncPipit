package com.riyadm.syncpipit

import android.content.Context
import com.riyadm.syncpipit.core.contract.SecretStore
import com.riyadm.syncpipit.data.DataModule
import com.riyadm.syncpipit.engine.RcClient
import com.riyadm.syncpipit.engine.RcloneConnector
import com.riyadm.syncpipit.engine.RcloneStorage
import com.riyadm.syncpipit.sync.SyncModule

/** The app as it ships: Room and DataStore, rclone, and the background sync runtime. */
class RealContainer(context: Context) : AppContainer {
    private val data = DataModule(context)
    private val rc = RcClient(context, data.secrets)

    override val accounts = data.accounts
    override val pairs = data.pairs
    override val activity = data.activity
    override val conflicts = data.conflicts
    override val trash = data.trash
    override val settings = data.settings
    override val secrets = data.secrets
    override val remote = RcloneStorage(context, rc)
    override val connector = RcloneConnector(context, rc, remote, ::oauthClient)
    override val backup = data.backup(connector)
    override val sync = SyncModule.create(
        context, accounts, pairs, data.baseline, activity, conflicts, trash, settings, remote, connector::provider,
    )

    /** The user's own OAuth client comes first, then the one this build was made with. Null uses rclone's shared one. */
    private suspend fun oauthClient(providerId: String): Pair<String, String>? {
        val own = settings.current().oauthClientIds[providerId].orEmpty()
        if (own.isNotBlank()) return own to secrets.get(SecretStore.oauthSecret(providerId)).orEmpty()
        if (providerId == "gdrive" && BuildConfig.GOOGLE_CLIENT_ID.isNotEmpty()) return BuildConfig.GOOGLE_CLIENT_ID to BuildConfig.GOOGLE_CLIENT_SECRET
        return null
    }
}
