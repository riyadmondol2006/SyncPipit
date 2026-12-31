package com.riyadm.syncpipit.sync

import com.riyadm.syncpipit.core.contract.Blocker
import com.riyadm.syncpipit.core.contract.DeviceConditions
import com.riyadm.syncpipit.core.model.*
import com.riyadm.syncpipit.sync.device.Blockers
import com.riyadm.syncpipit.sync.device.CaptureTime
import com.riyadm.syncpipit.sync.device.ConditionMonitor.Companion.cleanSsid
import com.riyadm.syncpipit.sync.device.WakeOnLan
import com.riyadm.syncpipit.sync.fs.PathFs
import com.riyadm.syncpipit.sync.watch.SettledFiles
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class BlockersTest {
    private val pair = FolderPair("p", "P", localRoot = "/storage/emulated/0/P", accountId = "a", remoteRoot = "")
    private val account = Account("a", "smb", "NAS")
    private val good = DeviceConditions(online = true, wifi = true, metered = false, ssid = "Home", batteryPercent = 80, storageAccess = true)

    private fun of(device: DeviceConditions = good, options: SyncOptions = SyncOptions(), account: Account? = this.account, pair: FolderPair = this.pair, settings: AppSettings = AppSettings(), picked: Boolean = false) =
        Blockers.of(pair.copy(options = options), account, settings, device, picked)

    @Test fun `nothing in the way`() = assertEquals(emptyList<Blocker>(), of())

    @Test fun `switches and holds come first, in order`() = assertEquals(
        listOf(Blocker.AUTOSYNC_OFF, Blocker.PAIR_OFF, Blocker.PAIR_AUTOSYNC_OFF, Blocker.NEEDS_REVIEW, Blocker.STORAGE_PERMISSION, Blocker.SIGN_IN_REQUIRED, Blocker.NO_INTERNET, Blocker.BATTERY_LOW),
        of(
            DeviceConditions(batteryPercent = 3), SyncOptions(autosync = false), account.copy(status = AccountStatus.SIGN_IN_REQUIRED),
            pair.copy(enabled = false, hold = PairHold(HoldReason.MASS_DELETE)), AppSettings(autosync = false),
        ),
    )

    @Test fun `an unknown Wi-Fi name matters only when there is a rule`() {
        val unknown = good.copy(ssid = null)
        assertEquals(emptyList<Blocker>(), of(unknown))
        assertEquals(listOf(Blocker.WIFI_NAME_UNKNOWN), of(unknown, SyncOptions(allowedSsids = listOf("Home"))))
        assertEquals(listOf(Blocker.WIFI_NAME_UNKNOWN), of(unknown, SyncOptions(blockedSsids = listOf("Hotel"))))
        assertEquals(listOf(Blocker.WIFI_NAME_UNKNOWN), of(unknown, account = account.copy(onlyOnSsids = listOf("Home"))))
    }

    @Test fun `Wi-Fi rules`() {
        assertEquals(emptyList<Blocker>(), of(options = SyncOptions(allowedSsids = listOf("Home", "Work"))))
        assertEquals(listOf(Blocker.WIFI_NOT_ALLOWED), of(options = SyncOptions(allowedSsids = listOf("Work"))))
        assertEquals(listOf(Blocker.WIFI_NOT_ALLOWED), of(options = SyncOptions(blockedSsids = listOf("Home"))))
        assertEquals(listOf(Blocker.METERED_WIFI), of(good.copy(metered = true), SyncOptions(allowMeteredWifi = false)))
        assertEquals(listOf(Blocker.ACCOUNT_WIFI_ONLY), of(account = account.copy(onlyOnSsids = listOf("Work"))))
    }

    @Test fun `mobile data`() {
        val mobile = good.copy(wifi = false, metered = true, ssid = null, roaming = true, slowMobile = true)
        val any = SyncOptions(network = NetworkChoice.ANY, allowSlowMobile = false)
        assertEquals(listOf(Blocker.WAITING_FOR_WIFI, Blocker.ROAMING), of(mobile))
        assertEquals(listOf(Blocker.ROAMING, Blocker.SLOW_MOBILE), of(mobile, any))
        assertEquals(emptyList<Blocker>(), of(mobile, any.copy(allowRoaming = true, allowSlowMobile = true, allowedSsids = listOf("Home"))))
        assertEquals(listOf(Blocker.ACCOUNT_WIFI_ONLY), of(mobile.copy(roaming = false), SyncOptions(network = NetworkChoice.ANY), account.copy(onlyOnSsids = listOf("Home"))))
    }

    @Test fun `power`() {
        val low = good.copy(batteryPercent = 10)
        assertEquals(listOf(Blocker.BATTERY_LOW), of(low))
        assertEquals(emptyList<Blocker>(), of(low.copy(charging = true)))
        assertEquals(listOf(Blocker.NOT_CHARGING), of(options = SyncOptions(chargingOnly = true)))
        assertEquals(emptyList<Blocker>(), of(good.copy(batterySaver = true)))
        assertEquals(listOf(Blocker.BATTERY_SAVER), of(good.copy(batterySaver = true), SyncOptions(pauseInBatterySaver = true)))
    }

    @Test fun `picked folders do not need all-files access`() = assertEquals(emptyList<Blocker>(), of(good.copy(storageAccess = false), picked = true))
}

class RedactorTest {
    private val pairs = listOf(FolderPair("p", "Taxes", localRoot = "/storage/emulated/0/Taxes", accountId = "a", remoteRoot = "Taxes"))
    private val accounts = listOf(Account("a", "smb", "Home NAS", "maria", "nas.example.org"))

    @Test fun `secrets go whatever they are wrapped in`() {
        val lines = listOf(
            """{"type":"smb","pass":"Tr0ub4dor","user":"x"}""", "password = Tr0ub4dor", "refresh_token: 'Tr0ub4dor'", "Authorization: Bearer Tr0ub4dor.abc",
            "https://maria:Tr0ub4dor@example.org/dav", "client_secret=Tr0ub4dor&grant=1", "Basic Tr0ub4dorTr0ub4dor==", """"access_token":"Tr0ub4dor\"more"""", "X-Api-Key: Tr0ub4dor",
        )
        for (line in lines) assertFalse(line, Redactor.secrets(line).contains("Tr0ub4dor"))
        assertEquals("a.txt: Copied (new)", Redactor.secrets("a.txt: Copied (new)"))
        assertEquals("no_check_token=true", Redactor.secrets("no_check_token=true"))
    }

    @Test fun `names stay readable unless asked otherwise`() {
        val open = Redactor(false, pairs, accounts)
        assertEquals("Taxes/2026.pdf", open.path("Taxes/2026.pdf"))
        assertEquals("Taxes", open.pair("p"))
    }

    @Test fun `paths become codes that can still be followed`() {
        val r = Redactor(true, pairs, accounts)
        val path = r.path("Taxes/Divorce papers.pdf")
        assertTrue(path, Regex("x[0-9a-f]+/x[0-9a-f]+\\.pdf").matches(path))
        assertEquals(path, r.path("Taxes/Divorce papers.pdf"))
        assertEquals("pair 1", r.pair("p"))
        for (line in listOf(
            "ERROR : Taxes/Divorce papers.pdf: Failed to copy: permission denied", "NOTICE: Divorce papers.pdf: Duplicate", "open \"/storage/emulated/0/Taxes/Divorce papers.pdf\": no such file",
            "dial tcp nas.example.org:445 for maria at 192.168.1.20", "mail maria.doe@example.org",
        )) {
            val text = r.text(line)
            for (name in listOf("Divorce", "papers", "nas.example", "maria", "192.168", "Taxes")) assertFalse("$name in $text", text.contains(name))
        }
        assertTrue(r.text("ERROR : a b.txt: Failed to copy: permission denied").endsWith("Failed to copy: permission denied"))
    }

    /** As they come out of the engine, with its time and ours in front. */
    @Test fun `names in the lines of the engine are hidden`() {
        val r = Redactor(true, pairs, accounts)
        val time = "2026-12-31 10:00:00.123 INFO+2 2026/12/31 10:00:00"
        for ((line, message) in listOf(
            "NOTICE: Divorce papers.pdf: Duplicate object found" to "Duplicate object found",
            "ERROR : My old diary: Failed to copy: permission denied" to "Failed to copy: permission denied",
            "ERROR : My big divorce/the letter.pdf: Failed to copy: open /storage/emulated/0/My big divorce/the letter.pdf: permission denied" to "permission denied",
            "ERROR : Encrypted drive 'acc_a:My old diary': error reading source" to "error reading source",
        )) {
            val text = r.text("$time $line")
            for (name in listOf("ivorce", "papers", "letter", "diary", "old", "big")) assertFalse("$name in $text", text.contains(name))
            assertTrue(text, text.endsWith(message))
        }
        assertEquals("[path]: Permission denied", r.text("My big divorce letter.pdf: Permission denied", about = "My big divorce letter.pdf"))
    }
}

class LogExporterTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun `the exported file has no secrets and no names`() = runBlocking {
        val settings = AppSettings(automation = AutomationSettings(true, "automation-secret"), oauthClientIds = mapOf("gdrive" to "client-id-1"), syncOptions = SyncOptions(allowedSsids = listOf("My Home")), excludePatterns = AppSettings.DEFAULT_EXCLUDES + "Lover*")
        val pair = FolderPair("p", "Taxes", localRoot = "/storage/emulated/0/Taxes", accountId = "a", remoteRoot = "Private")
        val activity = FakeActivity()
        activity.startRun(SyncRun(0, "p", "Taxes", Trigger.MANUAL, 1, 2, RunResult.FAILED, error = SyncError(ErrorKind.UNKNOWN, "open Private/plan.doc: token=abcdef")))
        activity.log(listOf(SyncEvent(runId = 1, pairId = "p", time = 1, type = EventType.UPLOAD, path = "Private/plan.doc", size = 3)))
        val exporter = LogExporter(temp.newFolder(), temp.newFolder(), { "header" }) { 1_800_000_000_000L }
        val file = exporter.export(true, settings, listOf(pair), listOf(Account("a", "smb", "NAS", "maria", "nas.example.org")), DeviceConditions(ssid = "My Home"), activity, FakeRemote(temp.newFolder()))
        val text = file.readText()
        for (secret in listOf("automation-secret", "client-id-1", "My Home", "Taxes", "Private", "plan", "maria", "nas.example", "abcdef", "Lover")) assertFalse(secret, text.contains(secret))
        assertTrue(text.contains("header") && text.contains("UPLOAD") && text.contains(".doc"))
    }
}

class SettledFilesTest {
    private var now = 100_000L
    private val files = HashMap<String, SettledFiles.Look>()
    private val settled = SettledFiles<String>({ files[it] }, { now })

    @Test fun `a growing file is reported once, when it stops growing`() {
        files["a"] = SettledFiles.Look(1, now)
        settled.touched("a")
        assertEquals(emptyList<String>(), settled.take())
        now += 1_500
        files["a"] = SettledFiles.Look(2, now)
        assertEquals(emptyList<String>(), settled.take())
        now += 1_500
        assertEquals("same, but too fresh", emptyList<String>(), settled.take())
        now += 1_500
        assertEquals(listOf("a"), settled.take())
        assertTrue(settled.isEmpty)
        settled.touched("a")
        assertFalse(settled.isEmpty)
    }

    @Test fun `files that disappear are dropped`() {
        files["a"] = SettledFiles.Look(1, 0)
        settled.touched("a")
        settled.take()
        files.clear()
        assertEquals(emptyList<String>(), settled.take())
        assertTrue(settled.isEmpty)
    }

    @Test fun `a moved file with an old time needs two looks only`() {
        files["a"] = SettledFiles.Look(1, 5)
        settled.touched("a")
        settled.take()
        assertEquals(listOf("a"), settled.take())
    }
}

class PathFsTest {
    @get:Rule val temp = TemporaryFolder()

    private fun scan(root: File, recursive: Boolean = true) = runBlocking { PathFs(root).scan(recursive) }.associateBy { it.path }

    @Test fun `links are reported, never followed`() {
        val root = temp.newFolder("root")
        val outside = temp.newFolder("outside").also { File(it, "secret.txt").writeText("x") }
        Files.createSymbolicLink(File(root, "link").toPath(), outside.toPath())
        Files.createSymbolicLink(File(root, "loop").toPath(), root.toPath())
        val entries = scan(root)
        assertEquals(setOf("link", "loop"), entries.keys)
        assertTrue(entries.values.all { it.blocked == SkipReason.SYMLINK })
    }

    @Test fun `trash and unfinished files are left out at any depth, folders can be limited to the top`() {
        val root = temp.newFolder("root")
        for (path in listOf("a.txt", "Sub/b.txt", ".syncpipit-trash/x/c.txt", "Sub/.syncpipit-trash/d.txt", "Sub/e.jpg.syncpipit-part")) File(root, path).apply { parentFile!!.mkdirs(); writeText("x"); setLastModified(5_000) }
        assertEquals(setOf("a.txt", "Sub", "Sub/b.txt"), scan(root).keys)
        assertEquals(setOf("a.txt", "Sub"), scan(root, recursive = false).keys)
        assertTrue(scan(root, recursive = false).getValue("Sub").isDir)
    }

    @Test fun `paths cannot lead out of the folder`() {
        val root = temp.newFolder("root")
        val outside = File(root.parentFile, "outside.txt").apply { writeText("x") }
        val fs = PathFs(root)
        for (path in listOf("../outside.txt", "a/../../outside.txt", "..")) {
            for (step in listOf({ fs.delete(path) }, { fs.makeDir(path) }, { fs.stat(path); Unit }, { fs.commit(fs.stage("x").apply { writeText("y") }, path, 0); Unit })) {
                assertEquals(ErrorKind.INVALID_NAME, assertThrows(SyncException::class.java) { step() }.error.kind)
            }
        }
        assertEquals("x", outside.readText())
    }

    @Test fun `nothing is ever overwritten by a move`() {
        val root = temp.newFolder("root")
        File(root, "a").writeText("a"); File(root, "b").writeText("b")
        val error = assertThrows(SyncException::class.java) { PathFs(root).move("a", "b") }
        assertEquals(ErrorKind.FILE_CHANGED, error.error.kind)
        assertEquals("b", File(root, "b").readText())
        File(root, "A").writeText("other case")
        assertEquals(ErrorKind.FILE_CHANGED, assertThrows(SyncException::class.java) { PathFs(root).move("a", "A") }.error.kind)
        PathFs(root).move("b", "B")
        assertEquals(setOf("a", "A", "B"), root.list()!!.toSet())
        assertEquals("a" to "other case", File(root, "a").readText() to File(root, "A").readText())
    }

    @Test fun `two pairs on one folder do not touch each other's downloads`() {
        val root = temp.newFolder("root")
        val one = PathFs(root, staging = "incoming-1")
        val other = PathFs(root, staging = "incoming-2")
        val staged = one.stage("a.txt").also { it.writeText("for one") }
        // Every run cleans up first, also the short one that settles a conflict.
        other.cleanUp()
        other.commit(other.stage("b.txt").also { it.writeText("for the other") }, "b.txt", 5_000)
        one.commit(staged, "a.txt", 5_000)
        assertEquals("for one" to "for the other", File(root, "a.txt").readText() to File(root, "b.txt").readText())
        one.cleanUp(); other.cleanUp()
        assertEquals(setOf("a.txt", "b.txt"), root.list()!!.toSet())
    }

    @Test fun `a folder renamed during a run is not created again`() {
        val root = temp.newFolder("root").also { File(it, "a.txt").writeText("x") }
        val fs = PathFs(root)
        val staged = fs.stage("Sub/b.txt").also { it.writeText("new") }
        root.renameTo(File(temp.root, "renamed"))
        // It would hold next to nothing, and the next run would take everything else for deleted.
        for (step in listOf({ fs.commit(staged, "Sub/b.txt", 5_000); Unit }, { fs.move("a.txt", ".syncpipit-trash/a.txt") })) {
            assertEquals(ErrorKind.LOCAL_FOLDER_MISSING, assertThrows(SyncException::class.java) { step() }.error.kind)
            assertFalse(root.exists())
        }
    }

    @Test fun `a volume that goes away during the scan is an error`() {
        val root = temp.newFolder("root").also { File(it, "a.txt").writeText("x") }
        var checks = 0
        val fs = PathFs(root, { if (++checks > 1) throw SyncException(ErrorKind.LOCAL_FOLDER_MISSING, "unmounted") })
        assertThrows(SyncException::class.java) { runBlocking { fs.scan(true) } }
    }
}

class ParsersTest {
    @Test fun `magic packet`() {
        val packet = WakeOnLan.packet("00:1a:2B-3c4d5e")
        assertEquals(102, packet.size)
        assertArrayEquals(ByteArray(6) { -1 }, packet.copyOf(6))
        assertArrayEquals(byteArrayOf(0, 0x1a, 0x2b, 0x3c, 0x4d, 0x5e), packet.copyOfRange(96, 102))
        for (bad in listOf("", "00:11:22:33:44", "zz:11:22:33:44:55", "00112233445566")) assertThrows(bad, IllegalArgumentException::class.java) { WakeOnLan.packet(bad) }
    }

    @Test fun `capture times`() {
        val zone = ZoneId.of("Europe/Berlin")
        assertEquals(Instant.parse("2026-05-01T10:30:00Z").toEpochMilli(), CaptureTime.parse("2026:05:01 12:30:00", zone))
        for (bad in listOf(null, "", "0000:00:00 00:00:00", "    :  :     :  :  ", "yesterday")) assertNull(CaptureTime.parse(bad, ZoneOffset.UTC))
    }

    @Test fun `network names`() {
        assertEquals("Home", "\"Home\"".cleanSsid())
        assertEquals("a \"b\"", "\"a \"b\"\"".cleanSsid())
        assertEquals("c3a9ff", "c3a9ff".cleanSsid())
        for (none in listOf(null, "", "<unknown ssid>", "0x", "\"\"")) assertNull(none.cleanSsid())
    }
}
