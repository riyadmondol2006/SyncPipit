package com.riyadm.syncpipit.ui

import com.riyadm.syncpipit.core.model.AuthKind
import com.riyadm.syncpipit.core.model.FolderPair
import com.riyadm.syncpipit.core.model.PairEncryption
import com.riyadm.syncpipit.core.model.ProviderGroup
import com.riyadm.syncpipit.core.model.ProviderSpec
import com.riyadm.syncpipit.core.model.SyncMethod
import com.riyadm.syncpipit.ui.main.editor.Finding
import com.riyadm.syncpipit.ui.main.editor.Finding.Kind
import com.riyadm.syncpipit.ui.main.editor.PairInput
import com.riyadm.syncpipit.ui.main.editor.deviceKey
import com.riyadm.syncpipit.ui.main.editor.findings
import com.riyadm.syncpipit.ui.main.editor.nearestExisting
import com.riyadm.syncpipit.ui.main.editor.tidy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class PairRulesTest {
    private val root = "/storage/emulated/0"
    private fun pair(id: String, local: String, remote: String, method: SyncMethod = SyncMethod.TWO_WAY, account: String = "a", flat: Boolean = false) =
        FolderPair(id, id, localRoot = local, accountId = account, remoteRoot = remote, method = method, excludeSubfolders = flat)

    private fun check(pair: FolderPair, vararg others: FolderPair, chosen: Boolean = true, writable: Boolean? = true, password: String? = null, again: String? = null) =
        findings(PairInput(pair, chosen, writable, password, again), others.toList()).map { it.kind }

    @Test fun `every missing field is named`() {
        assertEquals(listOf(Kind.NO_DEVICE_FOLDER, Kind.NO_ACCOUNT), check(pair("n", "", "", account = ""), chosen = false, writable = null))
        assertEquals(listOf(Kind.NO_REMOTE_FOLDER), check(pair("n", "$root/A", ""), chosen = false))
        // The whole account is a valid choice once it was made.
        assertEquals(emptyList<Kind>(), check(pair("n", "$root/A", "")))
    }

    @Test fun `the same two folders are refused, whatever the spelling`() {
        val old = pair("old", "$root/DCIM", "Photos")
        assertEquals(listOf(Kind.SAME_PAIR), check(pair("n", "$root/dcim/", "photos"), old))
        val picked = "content://com.android.externalstorage.documents/tree/primary%3ADCIM"
        assertEquals(listOf(Kind.SAME_PAIR), check(pair("n", picked, "Photos"), old))
        // Editing a pair must not report the pair itself.
        assertEquals(emptyList<Kind>(), check(old.copy(name = "x"), old))
    }

    @Test fun `a mirror may not share its target with another writer`() {
        val mirror = pair("m", "$root/Music", "Music", SyncMethod.DOWNLOAD_MIRROR)
        assertEquals(listOf(Kind.MIRROR_DELETES_DEVICE), check(pair("n", "$root/Music/Live", "Live", SyncMethod.DOWNLOAD_ONLY), mirror))
        assertEquals(listOf(Kind.MIRROR_DELETES_DEVICE), check(mirror, pair("n", "$root/Music/Live", "Live", SyncMethod.TWO_WAY)))
        val up = pair("u", "$root/DCIM", "Photos", SyncMethod.UPLOAD_MIRROR)
        assertEquals(listOf(Kind.MIRROR_DELETES_REMOTE), check(pair("n", "$root/Pictures", "Photos/Phone", SyncMethod.UPLOAD_ONLY), up))
        // The same path on another account is another folder.
        assertEquals(emptyList<Kind>(), check(pair("n", "$root/Pictures", "Photos/Phone", SyncMethod.UPLOAD_ONLY, account = "b"), up))
    }

    @Test fun `overlaps that only pass deletes on are a caution`() {
        val docs = pair("d", "$root/Documents", "Docs")
        val found = findings(PairInput(pair("n", "$root/Documents/Work", "Work", SyncMethod.UPLOAD_ONLY), true, true), listOf(docs))
        assertEquals(listOf(Finding(Kind.SHARED_DEVICE, docs)), found)
        assertFalse(found.single().kind.blocking)
        assertEquals(listOf(Kind.SHARED_REMOTE), check(pair("n", "$root/Other", "Docs/Sub", SyncMethod.DOWNLOAD_ONLY), docs))
    }

    @Test fun `copies of one folder to several places are fine`() {
        val a = pair("a", "$root/DCIM", "Photos", SyncMethod.UPLOAD_ONLY)
        assertEquals(emptyList<Kind>(), check(pair("n", "$root/DCIM", "Photos", SyncMethod.UPLOAD_ONLY, account = "b"), a))
        // Similar names are not nested folders.
        assertEquals(emptyList<Kind>(), check(pair("n", "$root/DCIM2", "Photos2"), pair("b", "$root/DCIM", "Photos")))
    }

    @Test fun `a pair without subfolders does not reach into nested ones`() {
        val flat = pair("f", "$root/Documents", "Docs", flat = true)
        assertEquals(emptyList<Kind>(), check(pair("n", "$root/Documents/Work", "Work"), flat))
        assertEquals(listOf(Kind.SHARED_DEVICE), check(pair("n", root, "All"), flat))
    }

    @Test fun `a read-only folder rules out methods that write to it`() {
        val writes = SyncMethod.entries.filter { Kind.DEVICE_READ_ONLY in check(pair("n", "/storage/1A2B-3C4D/X", "X", it), writable = false) }
        assertEquals(SyncMethod.entries - SyncMethod.UPLOAD_ONLY - SyncMethod.UPLOAD_MIRROR, writes)
        assertEquals(emptyList<Kind>(), check(pair("n", "/storage/1A2B-3C4D/X", "X"), writable = null))
    }

    @Test fun `passwords are checked only when one has to be entered`() {
        val pair = pair("n", "$root/A", "A").copy(encryption = PairEncryption())
        assertEquals(listOf(Kind.PASSWORD_SHORT), check(pair, password = "short", again = "short"))
        assertEquals(listOf(Kind.PASSWORD_DIFFERENT), check(pair, password = "long enough", again = "long enougj"))
        assertEquals(emptyList<Kind>(), check(pair, password = "long enough", again = "long enough"))
        assertEquals(emptyList<Kind>(), check(pair))
        assertEquals(emptyList<Kind>(), check(pair.copy(encryption = null), password = ""))
    }

    @Test fun `a broken date folder is refused only where it is used`() {
        val pair = pair("n", "$root/A", "A", SyncMethod.UPLOAD_ONLY).copy(dateFolderTemplate = "{year}")
        assertEquals(listOf(Kind.BAD_DATE_FOLDER), check(pair))
        assertEquals(emptyList<Kind>(), check(pair.copy(method = SyncMethod.TWO_WAY)))
    }

    @Test fun `tidy drops what the method and the service do not use`() {
        val trash = ProviderSpec("p", "P", ProviderGroup.CLOUD, AuthKind.FORM, "p", supportsPermanentDelete = true)
        val full = pair("n", "$root/A/Camera", "A", SyncMethod.DOWNLOAD_ONLY).copy(
            name = " ", deleteDelayDays = 7, instantUpload = true, dateFolderTemplate = "{yyyy}", permanentRemoteDelete = true, excludePatterns = listOf(" *.tmp ", "", "*.tmp"),
        )
        val tidy = full.tidy(trash)
        assertEquals("Camera", tidy.name)
        assertEquals(0, tidy.deleteDelayDays)
        assertFalse(tidy.instantUpload)
        assertNull(tidy.dateFolderTemplate)
        assertFalse(tidy.permanentRemoteDelete)
        assertEquals(listOf("*.tmp"), tidy.excludePatterns)

        val move = full.copy(method = SyncMethod.UPLOAD_THEN_DELETE).tidy(trash)
        assertEquals(7, move.deleteDelayDays)
        assertTrue(move.instantUpload)
        assertEquals("{yyyy}", move.dateFolderTemplate)
        assertTrue(full.copy(method = SyncMethod.TWO_WAY).tidy(trash).permanentRemoteDelete)
        assertFalse(full.copy(method = SyncMethod.TWO_WAY).tidy(trash.copy(supportsPermanentDelete = false)).permanentRemoteDelete)
    }

    @Test fun `picker addresses and paths of one folder share a key`() {
        assertEquals("$root/My Files/a+b", deviceKey("content://com.android.externalstorage.documents/tree/primary%3AMy%20Files%2Fa+b"))
        assertEquals("/storage/1A2B-3C4D", deviceKey("content://com.android.externalstorage.documents/tree/1A2B-3C4D%3A"))
        assertEquals("content://org.other/tree/x", deviceKey("content://org.other/tree/x"))
    }

    @Test fun `a missing folder opens the picker at the nearest one that is left`() {
        val top = Files.createTempDirectory("pipit").toFile()
        val left = File(top, "DCIM").apply { mkdir() }
        assertEquals(left.path, nearestExisting(left))
        assertEquals(left.path, nearestExisting(File(left, "Camera/2026")))
        // A storage that is gone leaves only folders of the system above it.
        assertEquals("", nearestExisting(File("/no-such-volume/Music")))
        top.deleteRecursively()
    }
}
