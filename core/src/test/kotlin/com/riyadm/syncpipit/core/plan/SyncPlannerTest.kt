package com.riyadm.syncpipit.core.plan

import com.riyadm.syncpipit.core.contract.RemoteTraits
import com.riyadm.syncpipit.core.model.AppSettings
import com.riyadm.syncpipit.core.model.ConflictPolicy
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.core.model.HoldReason
import com.riyadm.syncpipit.core.model.PairHold
import com.riyadm.syncpipit.core.model.SkipReason
import com.riyadm.syncpipit.core.model.SyncMethod
import com.riyadm.syncpipit.core.model.SyncOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

class SyncPlannerTest {
    private val t0 = 1_700_000_000_000L
    private val now = t0 + 10L * 86_400_000
    private val full = RemoteTraits(1, setOf("md5"), canServerSideMove = true, caseInsensitive = false, storesEmptyDirs = true)
    private val dumb = RemoteTraits(null, emptySet(), canServerSideMove = false, caseInsensitive = false, storesEmptyDirs = true)
    private val twoWay = FolderPair("p", "Pair", localRoot = "/x", accountId = "a", remoteRoot = "r", reviewed = true)

    private fun f(path: String, size: Long = 10, time: Long = t0) = Entry(path, false, size, time)
    private fun d(path: String) = Entry(path, true)
    private fun b(path: String, size: Long = 10, time: Long = t0, synced: Long = t0) =
        BaseEntry(path, false, size, time, size, time, syncedAt = synced)
    private fun bd(path: String) = BaseEntry(path, true)

    private fun plan(
        pair: FolderPair = twoWay, local: List<Entry> = emptyList(), remote: List<Entry> = emptyList(), base: List<BaseEntry> = emptyList(),
        traits: RemoteTraits = full, settings: AppSettings = AppSettings(), mobile: Boolean = false, compared: Map<String, Boolean> = emptyMap(),
        attended: Boolean = false, capture: Map<String, Long> = emptyMap(),
    ) = SyncPlanner.plan(PlanRequest(pair, local, remote, base.associateBy { it.path }, traits, settings, mobile, now, compared, attended, "Pixel 6", capture, ZoneOffset.UTC))

    private fun SyncPlan.text() = actions.map {
        when (it) {
            is Action.Upload -> "up ${it.path}" + if (it.remotePath != it.path) " -> ${it.remotePath}" else ""
            is Action.Download -> "down ${it.path}"
            is Action.DeleteLocal -> "del-local ${it.path}"
            is Action.DeleteRemote -> "del-remote ${it.path}"
            is Action.MoveRemote -> "move-remote ${it.from} -> ${it.path}"
            is Action.MoveLocal -> "move-local ${it.from} -> ${it.path}"
            is Action.MakeLocalDir -> "mkdir-local ${it.path}"
            is Action.MakeRemoteDir -> "mkdir-remote ${it.path}"
            is Action.RemoveLocalDir -> "rmdir-local ${it.path}"
            is Action.RemoveRemoteDir -> "rmdir-remote ${it.path}"
            is Action.KeepBoth -> "both ${it.path} -> ${it.renamedTo}"
            is Action.ReportConflict -> "conflict ${it.path}"
            is Action.Adopt -> "adopt ${it.path}"
            is Action.Forget -> "forget ${it.path}"
        }
    }
    private fun expect(plan: SyncPlan, vararg lines: String) = assertEquals(lines.toList(), plan.text())
    private fun method(m: SyncMethod) = twoWay.copy(method = m)

    // Two-way

    @Test fun `new files go both ways`() =
        expect(plan(local = listOf(f("a")), remote = listOf(f("b"))), "up a", "down b")

    @Test fun `nothing to do when nothing changed`() =
        expect(plan(local = listOf(f("a")), remote = listOf(f("a")), base = listOf(b("a"))))

    @Test fun `edits travel to the other side`() {
        expect(plan(local = listOf(f("a", 11, t0 + 9_000)), remote = listOf(f("a")), base = listOf(b("a"))), "up a")
        expect(plan(local = listOf(f("a")), remote = listOf(f("a", 10, t0 + 9_000)), base = listOf(b("a"))), "down a")
    }

    @Test fun `deletes travel to the other side`() {
        expect(plan(remote = listOf(f("a"), f("k")), local = listOf(f("k")), base = listOf(b("a"), b("k"))), "del-remote a")
        expect(plan(local = listOf(f("a"), f("k")), remote = listOf(f("k")), base = listOf(b("a"), b("k"))), "del-local a")
    }

    @Test fun `an edit beats a delete`() {
        expect(plan(local = listOf(f("a", 12)), base = listOf(b("a"))), "up a")
        expect(plan(remote = listOf(f("a", 12)), base = listOf(b("a"))), "down a")
    }

    @Test fun `gone on both sides is forgotten`() = expect(plan(base = listOf(b("a"))), "forget a")

    @Test fun `first sync adopts identical files without copying`() =
        expect(plan(local = listOf(f("a")), remote = listOf(f("a", 10, t0 + 1_500))), "adopt a")

    @Test fun `same size but another time asks for a comparison first`() {
        val local = listOf(f("a"), f("new")); val remote = listOf(f("a", 10, t0 + 60_000))
        val first = plan(local = local, remote = remote)
        assertEquals(listOf("a"), first.compare.map { it.path })
        assertTrue("nothing may run before the answer", first.actions.isEmpty())
        expect(plan(local = local, remote = remote, compared = mapOf("a" to true)), "adopt a", "up new")
        assertEquals(1, plan(local = local, remote = remote, compared = mapOf("a" to false)).conflicts.size)
    }

    @Test fun `service without times or hashes compares by size`() {
        expect(plan(local = listOf(f("a")), remote = listOf(f("a", 10, t0 + 9_999_999)), traits = dumb), "adopt a")
        assertEquals(1, plan(local = listOf(f("a")), remote = listOf(f("a", 11)), traits = dumb).conflicts.size)
    }

    @Test fun `an edit that keeps the size is synced even without times and hashes`() {
        val base = listOf(b("k"))
        val old = listOf(f("k"))
        val edited = listOf(f("k", 10, t0 + 60_000))
        for (m in listOf(SyncMethod.TWO_WAY, SyncMethod.UPLOAD_ONLY, SyncMethod.UPLOAD_MIRROR)) expect(plan(method(m), edited, old, base, dumb), "up k")
        for (m in listOf(SyncMethod.TWO_WAY, SyncMethod.DOWNLOAD_ONLY, SyncMethod.DOWNLOAD_MIRROR)) expect(plan(method(m), old, edited, base, dumb), "down k")
        expect(plan(twoWay, edited, listOf(f("k", 10, t0 + 90_000)), base, dumb), "both k -> k (conflict, Pixel 6, 2023-11-24 22.13)")
        // Before the first sync, and for a server that touches its files, the size has to do.
        expect(plan(method(SyncMethod.UPLOAD_ONLY), edited, old, traits = dumb), "adopt k")
        expect(plan(method(SyncMethod.UPLOAD_MIRROR), old, edited, base, dumb), "adopt k")
    }

    @Test fun `both edited keeps both by default`() =
        expect(plan(local = listOf(f("d/a.txt", 11)), remote = listOf(f("d/a.txt", 12)), base = listOf(b("d/a.txt"))),
            "both d/a.txt -> d/a (conflict, Pixel 6, 2023-11-24 22.13).txt")

    @Test fun `conflict policies`() {
        fun run(policy: ConflictPolicy, lt: Long = t0 + 50_000, rt: Long = t0 + 90_000) =
            plan(twoWay.copy(conflictPolicy = policy), listOf(f("a", 11, lt)), listOf(f("a", 12, rt)), listOf(b("a")))
        expect(run(ConflictPolicy.DEVICE_WINS), "up a")
        expect(run(ConflictPolicy.REMOTE_WINS), "down a")
        expect(run(ConflictPolicy.NEWEST_WINS), "down a")
        expect(run(ConflictPolicy.NEWEST_WINS, lt = t0 + 99_000), "up a")
        expect(run(ConflictPolicy.ASK), "conflict a")
        assertEquals("no clock, no winner", 1, plan(twoWay.copy(conflictPolicy = ConflictPolicy.NEWEST_WINS),
            listOf(f("a", 11)), listOf(f("a", 12)), traits = dumb).conflicts.size)
    }

    @Test fun `unknown remote time after an upload is filled in, not treated as an edit`() =
        expect(plan(local = listOf(f("a")), remote = listOf(f("a", 10, t0 + 999_999)), base = listOf(b("a").copy(remoteTime = null))), "adopt a")

    // One-way

    @Test fun `upload only never touches the device or resends deleted files`() {
        val up = method(SyncMethod.UPLOAD_ONLY)
        expect(plan(up, listOf(f("a")), listOf(f("r"))), "up a")
        expect(plan(up, listOf(f("a")), emptyList(), listOf(b("a"))))
        expect(plan(up, emptyList(), listOf(f("a")), listOf(b("a"))))
        expect(plan(up, listOf(f("a", 11)), listOf(f("a")), listOf(b("a"))), "up a")
    }

    @Test fun `download only never touches the remote or refetches deleted files`() {
        val down = method(SyncMethod.DOWNLOAD_ONLY)
        expect(plan(down, listOf(f("l")), listOf(f("a"))), "down a")
        expect(plan(down, emptyList(), listOf(f("a")), listOf(b("a"))))
        expect(plan(down, listOf(f("a")), emptyList(), listOf(b("a"))))
    }

    @Test fun `upload mirror restores the remote to match the device`() {
        val m = method(SyncMethod.UPLOAD_MIRROR)
        expect(plan(m, listOf(f("a"), f("b"), f("c")), listOf(f("b", 77), f("x")), listOf(b("a"), b("b"))), "up a", "up b", "up c", "del-remote x")
    }

    @Test fun `download mirror restores the device to match the remote`() {
        val m = method(SyncMethod.DOWNLOAD_MIRROR)
        expect(plan(m, listOf(f("b", 77), f("x")), listOf(f("a"), f("b")), listOf(b("b"))), "down a", "down b", "del-local x")
    }

    @Test fun `then delete uploads first and deletes last`() {
        val p = plan(method(SyncMethod.UPLOAD_THEN_DELETE), listOf(f("a")))
        expect(p, "up a", "del-local a")
        assertTrue(p.localDeletes.single().afterMove)
    }

    @Test fun `then delete leaves a file alone that changed minutes ago`() {
        val up = method(SyncMethod.UPLOAD_THEN_DELETE)
        val recording = f("a", time = now - 60_000)
        expect(plan(up, listOf(recording)), "up a")
        assertEquals(SkipReason.WAITING_TO_DELETE, plan(up, listOf(recording)).skipped.single().reason)
        expect(plan(up, listOf(f("a", time = now - SyncPlanner.QUIET_BEFORE_DELETE_MS))), "up a", "del-local a")
        expect(plan(method(SyncMethod.DOWNLOAD_THEN_DELETE), emptyList(), listOf(recording)), "down a")
        // A wrong clock must not keep a file for ever.
        expect(plan(up, listOf(f("a", time = now + 90 * 86_400_000L))), "up a", "del-local a")
    }

    @Test fun `then delete waits the chosen days`() {
        val m = method(SyncMethod.UPLOAD_THEN_DELETE).copy(deleteDelayDays = 7)
        val fresh = plan(m, listOf(f("a")))
        expect(fresh, "up a")
        assertEquals(SkipReason.WAITING_TO_DELETE, fresh.skipped.single().reason)
        expect(plan(m, listOf(f("a")), listOf(f("a")), listOf(b("a", synced = now - 6 * 86_400_000L))))
        expect(plan(m, listOf(f("a")), listOf(f("a")), listOf(b("a", synced = now - 7 * 86_400_000L))), "del-local a")
    }

    @Test fun `then delete never deletes a file whose copy vanished or changed`() {
        val m = method(SyncMethod.UPLOAD_THEN_DELETE).copy(deleteDelayDays = 7)
        val old = listOf(b("a", synced = now - 30 * 86_400_000L))
        expect(plan(m, listOf(f("a")), emptyList(), old), "up a")
        // Edited on the remote: overwriting would lose the edit, deleting would lose the original.
        expect(plan(m, listOf(f("a")), listOf(f("a", 3)), old), "conflict a")
        val down = method(SyncMethod.DOWNLOAD_THEN_DELETE).copy(deleteDelayDays = 7)
        expect(plan(down, listOf(f("a", 3)), listOf(f("a")), old), "conflict a")
        expect(plan(down, emptyList(), listOf(f("a")), old), "down a")
    }

    @Test fun `then delete accepts a remote copy whose time moved but whose content did not`() {
        val m = method(SyncMethod.UPLOAD_THEN_DELETE)
        val touched = listOf(f("a", 10, t0 + 900_000))
        assertEquals(1, plan(m, listOf(f("a")), touched, listOf(b("a"))).compare.size)
        expect(plan(m, listOf(f("a")), touched, listOf(b("a")), compared = mapOf("a" to true)), "adopt a")
    }

    @Test fun `then delete wants proof before deleting a file that was already there`() {
        val m = method(SyncMethod.UPLOAD_THEN_DELETE)
        assertEquals(1, plan(m, listOf(f("a")), listOf(f("a"))).compare.size)
        expect(plan(m, listOf(f("a")), listOf(f("a")), compared = mapOf("a" to true)), "adopt a", "del-local a")
        expect(plan(m, listOf(f("a")), listOf(f("a", 10, t0 + 9_000_000)), traits = dumb), "up a", "del-local a")
    }

    @Test fun `a file too large to send is never deleted`() {
        val limited = AppSettings(syncOptions = SyncOptions(maxUploadWifi = 5))
        val p = plan(method(SyncMethod.UPLOAD_THEN_DELETE), listOf(f("a")), settings = limited)
        expect(p)
        assertEquals(SkipReason.TOO_LARGE, p.skipped.single().reason)
    }

    @Test fun `download then delete`() {
        val p = plan(method(SyncMethod.DOWNLOAD_THEN_DELETE), emptyList(), listOf(f("a")))
        expect(p, "down a", "del-remote a")
        assertTrue(p.remoteDeletes.single().afterMove)
    }

    // Filters

    @Test fun `then delete does not take a new file for the one it moved`() {
        val up = method(SyncMethod.UPLOAD_THEN_DELETE)
        val down = method(SyncMethod.DOWNLOAD_THEN_DELETE)
        val gone = listOf(b("Voice 1.m4a").copy(moved = true))
        val both = "both Voice 1.m4a -> Voice 1 (conflict, Pixel 6, 2023-11-24 22.13).m4a"
        val old = listOf(f("Voice 1.m4a"))
        val other = listOf(f("Voice 1.m4a", 77, t0 + 99_000))
        expect(plan(up, other, old, gone), both)
        expect(plan(down, old, other, gone), both)
        // Some storage reports no times. The same size alone says nothing.
        val untimed = listOf(f("Voice 1.m4a", 10, 0))
        val different = mapOf("Voice 1.m4a" to false)
        expect(plan(up, untimed, old, gone, compared = different), both)
        expect(plan(down, old, untimed, gone, compared = different), both)
        expect(plan(up, untimed, emptyList(), gone), "up Voice 1.m4a", "del-local Voice 1.m4a")
        // The very file, brought back.
        expect(plan(up, old, old, gone, compared = mapOf("Voice 1.m4a" to true)), "adopt Voice 1.m4a", "del-local Voice 1.m4a")
        expect(plan(down, emptyList(), other, gone), "down Voice 1.m4a", "del-remote Voice 1.m4a")
    }

    @Test fun `a reused name gets its own place in the date folders`() {
        val m = method(SyncMethod.UPLOAD_THEN_DELETE).copy(dateFolderTemplate = "{yyyy}/{MM}")
        val gone = listOf(b("IMG_1.jpg").copy(moved = true, remotePath = "2023/11/IMG_1.jpg"))
        val archive = listOf(f("2023/11/IMG_1.jpg"))
        expect(plan(m, listOf(f("IMG_1.jpg", 77, t0 + 99_000)), archive, gone), "up IMG_1.jpg -> 2023/11/IMG_1 (2).jpg", "del-local IMG_1.jpg")
        expect(plan(m, listOf(f("IMG_1.jpg", 77, t0 + 40L * 86_400_000)), archive, gone), "up IMG_1.jpg -> 2023/12/IMG_1.jpg", "del-local IMG_1.jpg")
    }

    @Test fun `excluded and hidden paths are invisible on both sides`() {
        val p = plan(twoWay.copy(excludePatterns = listOf("*.bak")), listOf(f("a.bak"), f(".h/x"), d(".h")), listOf(f("b.bak"), f(".cache")))
        expect(p)
        assertEquals(mapOf("a.bak" to SkipReason.EXCLUDED, ".h" to SkipReason.HIDDEN, "b.bak" to SkipReason.EXCLUDED, ".cache" to SkipReason.HIDDEN),
            p.skipped.associate { it.path to it.reason }.filterKeys { it != ".h/x" })
    }

    @Test fun `excluding a synced file deletes nothing`() =
        expect(plan(twoWay.copy(excludePatterns = listOf("a")), emptyList(), listOf(f("a")), listOf(b("a"))), "forget a")

    @Test fun `include list`() {
        val p = plan(twoWay.copy(includePatterns = listOf("*.jpg", "/Keep")), listOf(f("a.jpg"), f("b.txt"), f("Keep/c.txt")))
        expect(p, "up Keep/c.txt", "up a.jpg")
    }

    @Test fun `subfolders can be left out`() =
        expect(plan(twoWay.copy(excludeSubfolders = true), listOf(f("a"), d("s"), f("s/b"))), "up a")

    @Test fun `trash and unfinished files are never synced`() =
        expect(plan(twoWay.copy(excludeHidden = false), listOf(f(".syncpipit-trash/2026/a"), f("Camera/.syncpipit-trash/2026/a"), f("m.mp4.syncpipit-part"), f("m.0a1b2c3d.partial")), listOf(d(".syncpipit-trash"))))

    @Test fun `mobile limits apply on mobile only`() {
        val s = AppSettings(syncOptions = SyncOptions(maxUploadMobile = 5))
        expect(plan(local = listOf(f("a")), settings = s), "up a")
        assertEquals(SkipReason.TOO_LARGE, plan(local = listOf(f("a")), settings = s, mobile = true).skipped.single().reason)
        expect(plan(local = listOf(f("a")), settings = AppSettings(syncOptions = SyncOptions(maxUploadMobile = 5, mobileLimitsSameAsWifi = true)), mobile = true), "up a")
    }

    // Things that must not be touched

    @Test fun `unreadable and changing files block every action on that path`() {
        val blocked = f("a", 99).copy(blocked = SkipReason.CHANGING)
        expect(plan(local = listOf(blocked), remote = listOf(f("a")), base = listOf(b("a"))))
        expect(plan(method(SyncMethod.UPLOAD_MIRROR), listOf(blocked, f("b")), listOf(f("a"), f("b")), listOf(b("a"), b("b"))))
        val dir = d("s").copy(blocked = SkipReason.UNREADABLE)
        expect(plan(local = listOf(dir, f("k")), remote = listOf(f("s/x"), f("k")), base = listOf(b("s/x"), b("k"))))
    }

    @Test fun `duplicates on the service are left alone`() {
        val p = plan(local = listOf(f("a")), remote = listOf(f("a"), f("a", 20)), base = listOf(b("a")))
        expect(p)
        assertEquals(SkipReason.DUPLICATE_ON_REMOTE, p.skipped.single().reason)
    }

    @Test fun `names that differ only in case do not overwrite each other`() {
        val p = plan(local = listOf(f("photo.jpg", 5)), remote = listOf(f("Photo.JPG", 9)))
        expect(p)
        assertEquals(setOf("photo.jpg", "Photo.JPG"), p.skipped.map { it.path }.toSet())
        assertEquals("two remote twins", 1, plan(remote = listOf(f("A"), f("a"))).skipped.count { it.reason == SkipReason.CASE_COLLISION }.coerceAtMost(1))
    }

    @Test fun `one file under two spellings on a service that ignores case`() {
        val nocase = full.copy(caseInsensitive = true)
        // Sent apart from the delete, the file would be gone on both sides after the next run.
        expect(plan(local = listOf(f("A")), remote = listOf(f("a")), base = listOf(b("a")), traits = nocase), "move-remote a -> A")
        expect(plan(local = listOf(f("A", 0)), remote = listOf(f("a", 0)), base = listOf(b("a", 0)), traits = nocase.copy(canServerSideMove = false)), "adopt A")
        expect(plan(local = listOf(f("a")), remote = listOf(f("A")), base = listOf(b("a")), traits = nocase), "move-local a -> A")
        expect(plan(local = listOf(f("d/a")), remote = listOf(f("D/a")), base = listOf(b("D/a")), traits = nocase), "adopt d/a")
        expect(plan(local = listOf(f("d/a")), remote = listOf(f("D/a")), base = listOf(b("d/a")), traits = nocase))
        expect(plan(remote = listOf(f("D/a")), base = listOf(b("d/a")), traits = nocase), "del-remote D/a")
        // The newer of two rows counts; the other is left over from the old name.
        expect(plan(local = listOf(f("A", 12)), remote = listOf(f("a", 12)), base = listOf(b("a"), b("A", 12, synced = now)), traits = nocase), "forget a", "move-local A -> a")
        val edited = plan(local = listOf(f("A", 12)), remote = listOf(f("a")), base = listOf(b("a")), traits = nocase)
        expect(edited, "up A")
        assertEquals("the old version is known to be replaced", "a", edited.uploads.single().replaces!!.path)
        // Elsewhere they are two files.
        expect(plan(method(SyncMethod.UPLOAD_ONLY), listOf(f("A", 12)), listOf(f("a"))), "up A")
    }

    @Test fun `names Android cannot store are reported`() =
        assertEquals(SkipReason.INVALID_NAME, plan(remote = listOf(f("what?.txt"))).skipped.single().reason)

    @Test fun `file against folder of the same name`() {
        val p = plan(local = listOf(f("x")), remote = listOf(d("x"), f("x/a")))
        expect(p)
        assertEquals(SkipReason.CONFLICT_PENDING, p.skipped.single().reason)
    }

    // Renames

    @Test fun `a rename moves instead of uploading again`() {
        expect(plan(local = listOf(f("new/a", 500)), remote = listOf(f("old/a", 500)), base = listOf(b("old/a", 500))), "move-remote old/a -> new/a")
        expect(plan(local = listOf(f("old/a", 500)), remote = listOf(f("new/a", 500)), base = listOf(b("old/a", 500))), "move-local old/a -> new/a")
        expect(plan(local = listOf(f("A.jpg")), remote = listOf(f("a.jpg")), base = listOf(b("a.jpg"))), "move-remote a.jpg -> A.jpg")
    }

    @Test fun `ambiguous renames are copied, not guessed`() =
        expect(plan(local = listOf(f("n1"), f("n2")), remote = listOf(f("o1"), f("o2")), base = listOf(b("o1"), b("o2"))),
            "up n1", "up n2", "del-remote o1", "del-remote o2")

    // Folders

    @Test fun `empty folders are created and removed`() {
        expect(plan(local = listOf(d("s"))), "mkdir-remote s")
        expect(plan(local = listOf(d("s"), d("s/t")), base = listOf(bd("s"), bd("s/t"))), "rmdir-local s/t", "rmdir-local s")
        expect(plan(local = listOf(d("s"), f("s/new")), base = listOf(bd("s"))), "mkdir-remote s", "up s/new")
        expect(plan(local = listOf(d("s")), base = listOf(bd("s")), traits = full.copy(storesEmptyDirs = false)))
    }

    @Test fun `then delete clears emptied folders only`() {
        val m = method(SyncMethod.UPLOAD_THEN_DELETE).copy(deleteEmptyFolders = true, excludePatterns = listOf("*.bak"))
        expect(plan(m, listOf(d("s"), f("s/a"), d("t"), f("t/x.bak"))), "up s/a", "del-local s/a", "rmdir-local s")
    }

    @Test fun `two-way clears a folder that lost its last file, on both sides, over two runs`() {
        val m = twoWay.copy(deleteEmptyFolders = true)
        val base = listOf(bd("s"), bd("s/t"), b("s/t/a"), b("k"))
        expect(plan(m, listOf(d("s"), d("s/t"), f("k")), listOf(d("s"), d("s/t"), f("s/t/a"), f("k")), base),
            "del-remote s/t/a", "rmdir-remote s/t", "rmdir-remote s")
        expect(plan(m, listOf(d("s"), d("s/t"), f("k")), listOf(f("k")), listOf(bd("s"), bd("s/t"), b("k"))), "rmdir-local s/t", "rmdir-local s")
        expect(plan(m, listOf(d("s"), f("s/new", 11), f("k")), listOf(d("s"), f("s/a"), f("k")), listOf(bd("s"), b("s/a"), b("k"))),
            "up s/new", "del-remote s/a")
        expect(plan(twoWay, listOf(d("s"), f("k")), listOf(d("s"), f("s/a"), f("k")), listOf(bd("s"), b("s/a"), b("k"))), "del-remote s/a")
    }

    // Safety

    @Test fun `mass delete is withheld while safe work continues`() {
        val names = (1..50).map { "f$it" }
        val p = plan(local = names.drop(20).map { f(it) } + f("new", 3), remote = names.map { f(it) }, base = names.map { b(it) })
        assertEquals(HoldReason.MASS_DELETE, p.hold)
        assertEquals(20, p.withheld.size)
        expect(p, "up new")
        val approved = plan(local = names.drop(20).map { f(it) }, remote = names.map { f(it) }, base = names.map { b(it) }, attended = true)
        assertEquals(20, approved.remoteDeletes.size)
    }

    @Test fun `a hold lasts until the user decides or nothing is left to delete`() {
        val base = (1..40).map { b("f$it") }
        val held = twoWay.copy(hold = PairHold(HoldReason.MASS_DELETE, 12))
        val p = plan(held, base.drop(2).map { f(it.path) }, base.map { f(it.path) }, base)
        assertEquals(HoldReason.MASS_DELETE, p.hold)
        assertEquals(2, p.withheld.size)
        assertEquals(null, plan(held, base.map { f(it.path) }, base.map { f(it.path) }, base).hold)
        assertEquals(null, plan(held, base.drop(2).map { f(it.path) }, base.map { f(it.path) }, base, attended = true).hold)
    }

    @Test fun `few deletes pass the guard`() {
        val names = (1..100).map { "f$it" }
        assertEquals(null, plan(local = names.drop(12).map { f(it) }, remote = names.map { f(it) }, base = names.map { b(it) }).hold)
        assertEquals(null, plan(local = names.take(3).drop(2).map { f(it) }, remote = names.take(3).map { f(it) }, base = names.take(3).map { b(it) }).hold)
    }

    @Test fun `an empty device folder never empties the remote`() {
        val names = (1..6).map { "f$it" }
        for (m in listOf(SyncMethod.TWO_WAY, SyncMethod.UPLOAD_MIRROR)) {
            val p = plan(method(m), emptyList(), names.map { f(it) }, names.map { b(it) })
            assertEquals(HoldReason.SOURCE_EMPTY, p.hold)
            assertTrue(p.actions.isEmpty())
        }
        assertEquals(HoldReason.SOURCE_EMPTY, plan(method(SyncMethod.UPLOAD_MIRROR), emptyList(), listOf(f("only"))).hold)
    }

    @Test fun `an unreviewed mirror only adds`() {
        val m = method(SyncMethod.DOWNLOAD_MIRROR).copy(reviewed = false)
        val p = plan(m, listOf(f("mine"), f("both", 5)), listOf(f("theirs"), f("both", 6)))
        assertEquals(HoldReason.NOT_REVIEWED, p.hold)
        expect(p, "down theirs")
    }

    @Test fun `an unreviewed one-way pair never replaces files it did not write`() {
        val up = method(SyncMethod.UPLOAD_ONLY).copy(reviewed = false)
        val p = plan(up, listOf(f("a", 5), f("new")), listOf(f("a", 6)))
        assertEquals(HoldReason.NOT_REVIEWED, p.hold)
        expect(p, "up new")
        expect(plan(up, listOf(f("a", 5)), listOf(f("a")), listOf(b("a"))), "up a")
        expect(plan(up, listOf(f("a", 5)), listOf(f("a", 6)), attended = true), "up a")
        val down = method(SyncMethod.DOWNLOAD_ONLY).copy(reviewed = false)
        expect(plan(down, listOf(f("a", 5)), listOf(f("a", 6), f("new"))), "down new")
    }

    @Test fun `unattended first two-way sync never deletes`() {
        val p = plan(local = listOf(f("a"), f("c", 1)), remote = listOf(f("b"), f("c", 2)))
        assertTrue(p.localDeletes.isEmpty() && p.remoteDeletes.isEmpty())
    }

    // Date folders

    @Test fun `photos land in date folders by capture time`() {
        val m = method(SyncMethod.UPLOAD_ONLY).copy(dateFolderTemplate = "{yyyy}/{MM}")
        val p = plan(m, listOf(f("x/a.jpg"), f("y/a.jpg"), f("b.jpg")), capture = mapOf("b.jpg" to 0L))
        expect(p, "up b.jpg -> 1970/01/b.jpg", "up x/a.jpg -> 2023/11/a.jpg", "up y/a.jpg -> 2023/11/a (2).jpg")
        // Another phone already uploaded a different photo under this name.
        val other = listOf(f("2023/11/A.JPG", 99))
        expect(plan(m, listOf(f("a.jpg")), other), "up a.jpg -> 2023/11/a (2).jpg")
        // The same photo from before a reinstall is recognised, not sent twice.
        val mine = listOf(f("2023/11/a.jpg"))
        assertEquals(listOf("2023/11/a.jpg"), plan(m, listOf(f("a.jpg")), mine).compare.map { it.remote.path })
        expect(plan(m, listOf(f("a.jpg")), mine, compared = mapOf("a.jpg" to true)), "adopt a.jpg")
        expect(plan(m, listOf(f("a.jpg")), mine, compared = mapOf("a.jpg" to false)), "up a.jpg -> 2023/11/a (2).jpg")
        val sent = listOf(b("x/a.jpg").copy(remotePath = "2020/01/a.jpg"))
        expect(plan(m, listOf(f("x/a.jpg")), listOf(f("2020/01/a.jpg")), sent))
    }

    @Test fun `a file that already lies in its date folder keeps its place`() {
        val here = listOf(b("2023/11/a.jpg"))
        val sent = listOf(f("2023/11/a.jpg"))
        val m = method(SyncMethod.UPLOAD_ONLY).copy(dateFolderTemplate = "{yyyy}/{MM}")
        for (traits in listOf(full, dumb)) {
            val quiet = plan(m, listOf(f("2023/11/a.jpg")), sent, here, traits)
            expect(quiet)
            assertTrue("nothing to compare", quiet.compare.isEmpty())
            expect(plan(m, listOf(f("2023/11/a.jpg", 11, t0 + 9_000)), sent, here, traits), "up 2023/11/a.jpg")
        }
        val twice = plan(m.copy(method = SyncMethod.UPLOAD_THEN_DELETE), listOf(f("2023/11/a.jpg")), sent, here, dumb)
        expect(twice, "del-local 2023/11/a.jpg")
    }

    @Test fun `date folders keep clear of names the service has twice`() {
        val twice = listOf(f("2023/11/a.jpg", 1), f("2023/11/a.jpg", 2))
        val m = method(SyncMethod.UPLOAD_THEN_DELETE).copy(dateFolderTemplate = "{yyyy}/{MM}")
        expect(plan(m, listOf(f("a.jpg")), twice), "up a.jpg -> 2023/11/a (2).jpg", "del-local a.jpg")
        // Nobody can tell which of the two is the copy of this one, so it is neither sent again nor deleted.
        expect(plan(m, listOf(f("a.jpg")), twice, listOf(b("a.jpg").copy(remotePath = "2023/11/a.jpg"))))
    }

    // Random histories: whatever happens, content is never lost and both sides converge.

    @Test fun `random two-way histories converge without losing content`() {
        repeat(3_000) { seed ->
            val random = java.util.Random(seed.toLong())
            var clock = t0
            var localFiles = mapOf<String, Pair<Long, Long>>()
            var remoteFiles = mapOf<String, Pair<Long, Long>>()
            var base = mapOf<String, BaseEntry>()
            repeat(4) {
                fun mutate(side: Map<String, Pair<Long, Long>>) = side.toMutableMap().apply {
                    repeat(random.nextInt(4)) {
                        clock += 10_000
                        val name = "f${random.nextInt(6)}"
                        when (random.nextInt(3)) { 0 -> remove(name); else -> put(name, (1000L + random.nextInt(100_000)) to clock) }
                    }
                }
                localFiles = mutate(localFiles); remoteFiles = mutate(remoteFiles)
                val edited = (localFiles.filter { (k, v) -> base[k]?.let { it.localSize to it.localTime } != v }.values +
                    remoteFiles.filter { (k, v) -> base[k]?.let { it.remoteSize to it.remoteTime } != v }.values).toSet()

                fun request() = PlanRequest(twoWay, localFiles.map { (k, v) -> f(k, v.first, v.second) }, remoteFiles.map { (k, v) -> f(k, v.first, v.second) },
                    base, full, AppSettings(), false, now, attended = true, zone = ZoneOffset.UTC)
                var plan = SyncPlanner.plan(request())
                val l = localFiles.toMutableMap(); val r = remoteFiles.toMutableMap()
                for (a in plan.actions) when (a) {
                    is Action.Upload -> r[a.remotePath] = l.getValue(a.path)
                    is Action.Download -> l[a.path] = r.getValue(a.path)
                    is Action.DeleteLocal -> l.remove(a.path)
                    is Action.DeleteRemote -> r.remove(a.path)
                    is Action.MoveRemote -> r[a.path] = r.remove(a.from)!!
                    is Action.MoveLocal -> l[a.path] = l.remove(a.from)!!
                    is Action.KeepBoth -> { l[a.renamedTo] = l.getValue(a.path); r[a.renamedTo] = l.getValue(a.path); l[a.path] = r.getValue(a.path) }
                    else -> Unit
                }
                localFiles = l; remoteFiles = r
                assertEquals("seed $seed: sides differ", l, r)
                assertTrue("seed $seed: an edit was lost", l.values.containsAll(edited))
                base = l.mapValues { (k, v) -> BaseEntry(k, false, v.first, v.second, v.first, v.second) }
                plan = SyncPlanner.plan(request())
                assertTrue("seed $seed: second run is not quiet: ${plan.text()}", plan.actions.isEmpty())
            }
        }
    }

    /** Names that ignore case, as on the device and on many services. A file keeps the spelling it was created with. */
    private class Folder(private val respells: Boolean) {
        val files = java.util.TreeMap<String, Pair<String, Pair<Long, Long>>>()
        operator fun get(path: String) = files[path.lowercase()]?.second
        fun put(path: String, content: Pair<Long, Long>) { files[path.lowercase()] = (files[path.lowercase()]?.first?.takeUnless { respells } ?: path) to content }
        fun remove(path: String) = files.remove(path.lowercase())?.second
        fun rename(from: String, to: String) { files.remove(from.lowercase())?.let { files[to.lowercase()] = to to it.second } }
        fun entries() = files.values.map { (path, content) -> Entry(path, false, content.first, content.second) }
        fun contents() = files.mapValues { it.value.second }
    }

    @Test fun `random histories on a service that ignores case lose nothing and settle`() {
        repeat(6_000) { seed ->
            val random = java.util.Random(seed.toLong())
            val pair = method(if (seed % 3 == 0) SyncMethod.UPLOAD_MIRROR else SyncMethod.TWO_WAY)
            val traits = full.copy(caseInsensitive = true, canServerSideMove = random.nextBoolean())
            val local = Folder(respells = true)
            val remote = Folder(respells = random.nextBoolean())
            val base = java.util.TreeMap<String, BaseEntry>()
            val names = listOf("a", "A", "b", "B", "x/c", "X/c", "X/C", "x/d", "X/D")
            repeat(4) { round ->
                var newest = emptySet<Pair<Long, Long>>()
                // Few sizes and times, so that files are often alike and a move cannot be recognised.
                fun change(side: Folder) = repeat(random.nextInt(4)) {
                    val name = names[random.nextInt(names.size)]
                    when (random.nextInt(4)) {
                        0 -> side.remove(name)
                        1 -> side.rename(name, names[random.nextInt(names.size)].takeIf { it.equals(name, true) } ?: name)
                        else -> (1L + random.nextInt(3) to t0 + (round * 4 + random.nextInt(2)) * 10_000).let { side.put(name, it); newest += it }
                    }
                }
                change(local)
                if (pair.method == SyncMethod.TWO_WAY) change(remote)
                newest = newest.filterTo(HashSet()) { it in local.contents().values || it in remote.contents().values }
                fun run(): SyncPlan {
                    val request = { compared: Map<String, Boolean> ->
                        SyncPlanner.plan(PlanRequest(pair, local.entries(), remote.entries(), base.toMap(), traits, AppSettings(), false, now, compared, true, "Pixel 6", emptyMap(), ZoneOffset.UTC))
                    }
                    val first = request(emptyMap())
                    val plan = if (first.compare.isEmpty()) first else request(first.compare.associate { it.path to (it.local.size == it.remote.size && it.local.time == it.remote.time) })
                    fun row(path: String, content: Pair<Long, Long>) { base[path] = BaseEntry(path, false, content.first, content.second, content.first, content.second, syncedAt = now + round) }
                    for (a in plan.actions) when (a) {
                        is Action.Upload -> { remote.put(a.remotePath, local[a.path]!!); row(a.path, local[a.path]!!) }
                        is Action.Download -> { assertEquals("replaces only what it names", a.replaces?.size, local[a.path]?.first); local.put(a.path, remote[a.source.path]!!); row(a.path, local[a.path]!!) }
                        is Action.DeleteLocal -> { local.remove(a.path); base.remove(a.path) }
                        is Action.DeleteRemote -> { if (remote[a.entry.path] == a.entry.size to a.entry.time) remote.remove(a.entry.path); base.remove(a.path) }
                        is Action.MoveRemote -> { remote.rename(a.from, a.path); base[a.path] = base.remove(a.from)!!.copy(path = a.path) }
                        is Action.MoveLocal -> { local.rename(a.from, a.path); base[a.path] = base.remove(a.from)!!.copy(path = a.path) }
                        is Action.KeepBoth -> {
                            val mine = local[a.path]!!
                            local.rename(a.path, a.renamedTo); remote.put(a.renamedTo, mine); row(a.renamedTo, mine)
                            local.put(a.path, remote[a.remote.path]!!); row(a.path, local[a.path]!!)
                        }
                        is Action.Adopt -> row(a.path, a.local.size to a.local.time)
                        is Action.Forget -> base.remove(a.path)
                        else -> Unit
                    }
                    return plan
                }
                repeat(3) { run() }
                assertEquals("seed $seed: sides differ", local.contents(), remote.contents())
                assertTrue("seed $seed: an edit was lost", local.contents().values.containsAll(newest))
                val last = run()
                assertTrue("seed $seed: does not settle: ${last.text()}", last.actions.isEmpty())
            }
        }
    }
}
