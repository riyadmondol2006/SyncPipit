package com.riyadm.syncpipit.ui

import com.riyadm.syncpipit.core.contract.Blocker
import com.riyadm.syncpipit.core.contract.DeviceConditions
import com.riyadm.syncpipit.core.contract.SyncPhase
import com.riyadm.syncpipit.core.contract.SyncState
import com.riyadm.syncpipit.core.model.Account
import com.riyadm.syncpipit.core.model.AccountStatus
import com.riyadm.syncpipit.core.model.AppSettings
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.core.model.HoldReason
import com.riyadm.syncpipit.core.model.PairHold
import com.riyadm.syncpipit.core.model.RunResult
import com.riyadm.syncpipit.core.model.SyncRun
import com.riyadm.syncpipit.core.model.Trigger
import com.riyadm.syncpipit.ui.main.common.PairFacts
import com.riyadm.syncpipit.ui.main.common.PairStatus
import com.riyadm.syncpipit.ui.main.common.status
import com.riyadm.syncpipit.ui.main.home.Attention
import com.riyadm.syncpipit.ui.main.home.Headline
import com.riyadm.syncpipit.ui.main.home.attentionFor
import com.riyadm.syncpipit.ui.main.home.headlineFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StatusTest {
    private val now = 1_800_000_000_000
    private val hour = 3_600_000L
    private val idle = SyncState()
    private val account = Account("a", "p", "Drive")
    private val fine = DeviceConditions(online = true, wifi = true, storageAccess = true)
    private fun facts(id: String = "p1", enabled: Boolean = true, success: Long? = now - hour, blockers: List<Blocker> = emptyList()) =
        PairFacts(FolderPair(id, id, enabled, localRoot = "/x/$id", accountId = "a", remoteRoot = id), account, blockers, lastSuccess = success)
    private fun run(result: RunResult, failed: Int = 0) = SyncRun(1, "p1", "p1", Trigger.MANUAL, now, now, result, failed = failed)

    private fun headline(vararg facts: PairFacts, accounts: List<Account> = listOf(account), settings: AppSettings = AppSettings(), conditions: DeviceConditions = fine, sync: SyncState = idle): Headline {
        val list = facts.toList()
        return headlineFor(list, attentionFor(list, accounts, settings, conditions, now), settings, sync)
    }

    @Test fun `says up to date only when every active pair has synced and nothing is open`() {
        assertEquals(Headline.UpToDate, headline(facts()))
        assertEquals(Headline.UpToDate, headline(facts(), facts("p2", enabled = false, success = null)))
        assertEquals(Headline.FirstSync, headline(facts(), facts("p2", success = null)))
        assertEquals(Headline.NothingSetUp, headline())
    }

    @Test fun `problems win over pauses`() {
        val held = facts().let { it.copy(pair = it.pair.copy(hold = PairHold(HoldReason.MASS_DELETE, 20))) }
        assertEquals(Headline.NeedsAttention, headline(held, settings = AppSettings(autosync = false)))
        assertEquals(Headline.NeedsAttention, headline(facts().copy(conflicts = 1)))
        assertEquals(Headline.NeedsAttention, headline(facts().copy(lastRun = run(RunResult.FAILED))))
        assertEquals(Headline.NeedsAttention, headline(facts(), conditions = fine.copy(storageAccess = false)))
        assertEquals(Headline.NeedsAttention, headline(facts(), accounts = listOf(account.copy(status = AccountStatus.SIGN_IN_REQUIRED))))
        assertEquals(Headline.NeedsAttention, headline(facts(success = now - 4 * 24 * hour)))
    }

    @Test fun `a paused headline names the most important common blocker`() {
        assertEquals(Headline.Paused(Blocker.AUTOSYNC_OFF), headline(facts(), settings = AppSettings(autosync = false)))
        assertEquals(Headline.Paused(Blocker.PAIR_OFF), headline(facts(enabled = false)))
        val power = facts(blockers = listOf(Blocker.NOT_CHARGING))
        val wifi = facts("p2", blockers = listOf(Blocker.WAITING_FOR_WIFI, Blocker.BATTERY_LOW))
        assertEquals(Headline.Paused(Blocker.WAITING_FOR_WIFI), headline(power, wifi))
        // One pair can still sync, so the app as a whole is not paused.
        assertEquals(Headline.UpToDate, headline(power, facts("p2")))
    }

    @Test fun `advice does not change the headline`() {
        val tired = fine.copy(batteryOptimised = true)
        assertEquals(listOf(Attention.Battery), attentionFor(listOf(facts()), listOf(account), AppSettings(), tired, now))
        assertEquals(Headline.UpToDate, headline(facts(), conditions = tired))
    }

    @Test fun `a signed-out account is reported once, not again for each stale pair`() {
        val out = account.copy(status = AccountStatus.SIGN_IN_REQUIRED)
        val stale = facts(success = now - 30 * 24 * hour).copy(account = out)
        assertEquals(listOf(Attention.SignIn(out)), attentionFor(listOf(stale, stale.copy(pair = stale.pair.copy(id = "p2"))), listOf(out), AppSettings(), fine, now))
    }

    @Test fun `folders from the system picker do not need file access`() {
        val none = fine.copy(storageAccess = false)
        val picked = facts().let { it.copy(pair = it.pair.copy(localRoot = "content://com.android.externalstorage.documents/tree/primary%3AX")) }
        assertTrue(attentionFor(listOf(picked), listOf(account), AppSettings(), none, now).isEmpty())
        assertEquals(listOf(Attention.StoragePermission), attentionFor(listOf(picked, facts("p2")), listOf(account), AppSettings(), none, now))
    }

    @Test fun `stale warnings can be turned off and skip disabled pairs`() {
        val old = facts(success = now - 30 * 24 * hour)
        val off = AppSettings().let { it.copy(notifications = it.notifications.copy(staleDays = 0)) }
        assertTrue(attentionFor(listOf(old), listOf(account), off, fine, now).isEmpty())
        assertTrue(attentionFor(listOf(old.copy(pair = old.pair.copy(enabled = false))), listOf(account), AppSettings(), fine, now).isEmpty())
    }

    @Test fun `pair status shows the state that matters most`() {
        val syncing = SyncState(SyncPhase.TRANSFERRING, "p1", queued = listOf("p2"))
        val held = facts().let { it.copy(pair = it.pair.copy(hold = PairHold(HoldReason.SOURCE_EMPTY))) }
        assertEquals(PairStatus.Syncing, held.status(syncing))
        assertEquals(PairStatus.Queued, facts("p2").status(syncing))
        assertEquals(PairStatus.Held, held.status(idle))
        val unseen = held.copy(pair = held.pair.copy(hold = PairHold(HoldReason.NOT_REVIEWED)))
        assertEquals(PairStatus.NeedsReview, unseen.status(idle))
        assertEquals(PairStatus.Off, held.copy(pair = held.pair.copy(enabled = false)).status(idle))
        assertEquals(PairStatus.StoragePermission, facts(blockers = listOf(Blocker.NEEDS_REVIEW, Blocker.STORAGE_PERMISSION)).status(idle))
        assertEquals(PairStatus.NeedsReview, facts(blockers = listOf(Blocker.AUTOSYNC_OFF, Blocker.NEEDS_REVIEW)).status(idle))
        assertEquals(PairStatus.Waiting(Blocker.WAITING_FOR_WIFI), facts(blockers = listOf(Blocker.WAITING_FOR_WIFI)).status(idle))
        assertEquals(PairStatus.NeverSynced, facts(success = null).status(idle))
        // Partly done only because of conflicts is not a failure.
        assertEquals(PairStatus.Conflicts(2), facts().copy(lastRun = run(RunResult.PARTIAL), conflicts = 2).status(idle))
        assertEquals(PairStatus.Failed(run(RunResult.PARTIAL, 3)), facts().copy(lastRun = run(RunResult.PARTIAL, 3), conflicts = 2).status(idle))
    }
}
