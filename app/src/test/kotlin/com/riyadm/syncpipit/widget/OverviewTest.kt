package com.riyadm.syncpipit.widget

import com.riyadm.syncpipit.core.contract.SyncPhase
import com.riyadm.syncpipit.core.contract.SyncState
import com.riyadm.syncpipit.core.model.Account
import com.riyadm.syncpipit.core.model.AccountStatus
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.core.model.HoldReason
import com.riyadm.syncpipit.core.model.PairHold
import com.riyadm.syncpipit.core.model.RunResult
import com.riyadm.syncpipit.core.model.SyncRun
import com.riyadm.syncpipit.core.model.Trigger
import org.junit.Assert.assertEquals
import org.junit.Test

class OverviewTest {
    private fun pair(id: String, account: String = "a") = FolderPair(id, "Pair $id", localRoot = "/x/$id", accountId = account, remoteRoot = id)
    private fun run(id: String, result: RunResult) = id to SyncRun(1, id, id, Trigger.MANUAL, 1, 2, result)
    private val account = Account("a", "smb", "NAS")

    private fun of(
        pairs: List<FolderPair>, accounts: List<Account> = listOf(account), runs: Map<String, SyncRun> = emptyMap(),
        success: Map<String, Long> = pairs.associate { it.id to 5L }, autosync: Boolean = true, state: SyncState = SyncState(),
    ) = overviewOf(state, pairs, accounts, runs, success, autosync)

    @Test fun `all well`() = assertEquals(OverviewState.OK, of(listOf(pair("1"), pair("2"))).state)
    @Test fun `nothing set up`() = assertEquals(OverviewState.NO_PAIRS, of(emptyList()).state)
    @Test fun `never synced`() = assertEquals(OverviewState.WAITING_FIRST_RUN, of(listOf(pair("1")), success = emptyMap()).state)

    @Test fun `what needs a decision comes before failures, and names the pair`() {
        val held = pair("2").copy(hold = PairHold(HoldReason.MASS_DELETE, deletes = 9))
        val result = of(listOf(pair("1"), held), runs = mapOf(run("1", RunResult.FAILED)))
        assertEquals(OverviewState.HELD, result.state)
        assertEquals("Pair 2", result.pairName)
    }

    @Test fun `expired sign-in is not hidden behind a success from yesterday`() {
        val expired = account.copy(status = AccountStatus.SIGN_IN_REQUIRED)
        assertEquals(OverviewState.SIGN_IN, of(listOf(pair("1")), listOf(expired)).state)
    }

    @Test fun `partly failed run counts as failed`() = assertEquals(OverviewState.FAILED, of(listOf(pair("1")), runs = mapOf(run("1", RunResult.PARTIAL))).state)

    @Test fun `switched off pairs do not raise alarms`() {
        val off = pair("1").copy(enabled = false)
        assertEquals(OverviewState.OK, of(listOf(off, pair("2")), runs = mapOf(run("1", RunResult.FAILED))).state)
        assertEquals(OverviewState.PAUSED, of(listOf(off)).state)
        assertEquals(OverviewState.PAUSED, of(listOf(pair("2")), autosync = false).state)
    }

    @Test fun `running sync names its pair`() {
        val result = of(listOf(pair("1"), pair("2")), state = SyncState(SyncPhase.TRANSFERRING, "2"))
        assertEquals(OverviewState.SYNCING, result.state)
        assertEquals("Pair 2", result.pairName)
        assertEquals(listOf(OverviewState.OK, OverviewState.SYNCING), result.pairs.map { it.state })
    }
}
