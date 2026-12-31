package com.riyadm.syncpipit.ui

import com.riyadm.syncpipit.core.model.Conflict
import com.riyadm.syncpipit.core.model.ConflictChoice
import com.riyadm.syncpipit.core.model.EventType
import com.riyadm.syncpipit.core.model.HoldReason
import com.riyadm.syncpipit.core.model.RunResult
import com.riyadm.syncpipit.core.model.SkipReason
import com.riyadm.syncpipit.core.model.SyncEvent
import com.riyadm.syncpipit.core.model.SyncRun
import com.riyadm.syncpipit.core.model.TrashItem
import com.riyadm.syncpipit.core.model.Trigger
import com.riyadm.syncpipit.core.plan.Action
import com.riyadm.syncpipit.core.plan.Entry
import com.riyadm.syncpipit.core.plan.Skipped
import com.riyadm.syncpipit.core.plan.SyncPlan
import com.riyadm.syncpipit.ui.main.activity.ActivityRow
import com.riyadm.syncpipit.ui.main.activity.activityDays
import com.riyadm.syncpipit.ui.main.activity.previousCopy
import com.riyadm.syncpipit.ui.main.common.DevicePlace
import com.riyadm.syncpipit.ui.main.common.DevicePlace.Storage
import com.riyadm.syncpipit.ui.main.review.BulkChoice
import com.riyadm.syncpipit.ui.main.review.PlanGroup
import com.riyadm.syncpipit.ui.main.review.asFirstRun
import com.riyadm.syncpipit.ui.main.review.planGroups
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class ListsTest {
    private val zone = ZoneId.of("Asia/Dhaka")
    private fun at(day: Int, hour: Int) = ZonedDateTime.of(2026, 12, day, hour, 0, 0, 0, zone).toInstant().toEpochMilli()
    private fun event(id: Long, run: Long, time: Long, type: EventType = EventType.UPLOAD) = SyncEvent(id, run, "p", time, type, "f$id")

    @Test fun `events are grouped by day, then by run`() {
        val run = SyncRun(7, "p", "P", Trigger.MANUAL, at(31, 9), at(31, 10), RunResult.SUCCESS)
        val days = activityDays(
            listOf(event(9, 7, at(31, 10), EventType.RUN_FINISHED), event(8, 7, at(31, 9)), event(7, 6, at(31, 1)), event(6, 6, at(30, 23)), event(5, 5, at(30, 22), EventType.RUN_FINISHED)),
            mapOf(7L to run), zone,
        )
        assertEquals(listOf(31, 30), days.map { it.date.dayOfMonth })
        val (first, second) = days
        assertEquals(listOf(7L, 6L), first.rows.filterIsInstance<ActivityRow.Run>().map { it.runId })
        assertEquals(run, (first.rows.first() as ActivityRow.Run).run)
        // A run over midnight gets a heading on both days, and unknown runs still get one.
        assertEquals(listOf(6L, 5L), second.rows.filterIsInstance<ActivityRow.Run>().map { it.runId })
        assertNull((second.rows.first() as ActivityRow.Run).run)
        // Start and finish are in the heading; a run without files is only a heading.
        assertEquals(listOf(8L, 7L), first.rows.filterIsInstance<ActivityRow.Event>().map { it.event.id })
        assertTrue((second.rows.last() as ActivityRow.Run).alone)
        assertTrue(days.flatMap { it.rows }.filterIsInstance<ActivityRow.Event>().all { it.last })
        val keys = days.flatMap { day -> day.rows.map { it.key } + day.key }
        assertEquals(keys.size, keys.toSet().size)
    }

    @Test fun `fifty thousand events are grouped quickly`() {
        val events = List(50_000) { event(50_000L - it, (50_000L - it) / 40, at(31, 12) - it * 60_000L) }
        val started = System.nanoTime()
        val days = activityDays(events, emptyMap(), zone)
        assertEquals(50_000, days.sumOf { day -> day.rows.count { it is ActivityRow.Event } })
        assertTrue((System.nanoTime() - started) / 1_000_000 < 2_000)
    }

    @Test fun `the preview separates new, replaced, deleted, held and skipped files`() {
        val e = Entry("x", false, 10)
        val plan = SyncPlan(
            listOf(
                Action.Upload("new", "2026/new", e), Action.Upload("old", "old", e, replaces = e), Action.Download("in", e), Action.DeleteLocal("gone", e),
                Action.DeleteRemote("moved", e, afterMove = true), Action.KeepBoth("both", "both 2", e, e), Action.Adopt("same", e, e), Action.Forget("nothing"), Action.MoveRemote("b", "a", e),
            ),
            skipped = listOf(Skipped("big", SkipReason.TOO_LARGE, 99)),
            hold = HoldReason.MASS_DELETE,
            withheld = listOf(Action.DeleteLocal("h1", e), Action.DeleteRemote("h2", e)),
        )
        val groups = planGroups(plan)
        assertEquals(
            mapOf(
                PlanGroup.HELD to listOf("h1", "h2"), PlanGroup.DELETE_DEVICE to listOf("gone"), PlanGroup.DELETE_REMOTE to listOf("moved"), PlanGroup.CONFLICT to listOf("both"),
                PlanGroup.REPLACE to listOf("old"), PlanGroup.UPLOAD to listOf("new"), PlanGroup.DOWNLOAD to listOf("in"), PlanGroup.MOVE to listOf("b"), PlanGroup.SKIPPED to listOf("big"),
            ),
            groups.mapValues { (_, rows) -> rows.map { it.path } },
        )
        // What can hurt is shown first.
        assertEquals(groups.keys.sorted(), groups.keys.toList())
        assertEquals(PlanGroup.HELD, groups.keys.first())
        val nothingChosen: PlanGroup? = null
        assertFalse(nothingChosen in groups)
    }

    @Test fun `keep the newer never guesses`() {
        fun conflict(local: Long, remote: Long) = Conflict(1, "p", "f", 1, local, 1, remote, 0)
        assertEquals(ConflictChoice.KEEP_DEVICE, BulkChoice.NEWER.choiceFor(conflict(20, 10)))
        assertEquals(ConflictChoice.KEEP_REMOTE, BulkChoice.NEWER.choiceFor(conflict(10, 20)))
        assertEquals(ConflictChoice.KEEP_BOTH, BulkChoice.NEWER.choiceFor(conflict(10, 10)))
        assertEquals(ConflictChoice.KEEP_BOTH, BulkChoice.NEWER.choiceFor(conflict(10, 0)))
    }

    @Test fun `restoring from an event brings back the copy of the right side`() {
        fun item(id: Long, onDevice: Boolean, pair: String = "p") = TrashItem(id, pair, onDevice, "a.txt", "t/a.txt", 1, 0, replaced = true)
        val trash = listOf(item(1, true, "other"), item(2, onDevice = false), item(3, onDevice = true))
        fun copyOf(type: EventType, path: String? = "t/a.txt") = SyncEvent(1, 1, "p", 0, type, "a.txt", trashPath = path).previousCopy(trash)?.id
        assertEquals(3L, copyOf(EventType.DOWNLOAD))
        assertEquals(3L, copyOf(EventType.DELETE_LOCAL))
        assertEquals(2L, copyOf(EventType.UPLOAD))
        assertEquals(2L, copyOf(EventType.DELETE_REMOTE))
        assertNull(copyOf(EventType.UPLOAD, path = null))
        assertNull(copyOf(EventType.UPLOAD, path = "t/gone.txt"))
    }

    @Test fun `device folders are named by storage and path`() {
        assertEquals(DevicePlace(Storage.INTERNAL, "DCIM/Camera"), DevicePlace.of("/storage/emulated/0/DCIM/Camera/"))
        assertEquals(DevicePlace(Storage.INTERNAL, ""), DevicePlace.of("/storage/emulated/0"))
        assertEquals(DevicePlace(Storage.INTERNAL, "Music"), DevicePlace.of("/sdcard/Music"))
        assertEquals(DevicePlace(Storage.REMOVABLE, "Music"), DevicePlace.of("/storage/1A2B-3C4D/Music"))
        assertEquals(DevicePlace(Storage.INTERNAL, "A b/c+d"), DevicePlace.of("content://com.android.externalstorage.documents/tree/primary%3AA%20b%2Fc+d"))
        assertEquals(DevicePlace(Storage.REMOVABLE, ""), DevicePlace.of("content://com.android.externalstorage.documents/tree/1A2B-3C4D%3A"))
        assertEquals(DevicePlace(Storage.OTHER_APP, "Notes"), DevicePlace.of("content://org.example.docs/tree/root%3Ax%2FNotes"))
    }

    @Test
    fun `before the first run planned deletes are not shown as held`() {
        val e = Entry("x", false, 1)
        val plan = SyncPlan(listOf(Action.Upload("a", "a", e)), hold = HoldReason.NOT_REVIEWED, withheld = listOf(Action.DeleteRemote("b", e), Action.Upload("c", "c", e, replaces = e)))
        assertEquals(setOf(PlanGroup.UPLOAD, PlanGroup.REPLACE, PlanGroup.DELETE_REMOTE), planGroups(plan.asFirstRun()).keys)
        val held = plan.copy(hold = HoldReason.MASS_DELETE)
        assertEquals(PlanGroup.HELD, planGroups(held.asFirstRun()).keys.first())
    }
}
