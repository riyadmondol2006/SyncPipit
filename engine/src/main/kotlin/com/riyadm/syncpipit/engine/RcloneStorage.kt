package com.riyadm.syncpipit.engine

import android.content.Context
import com.riyadm.syncpipit.core.contract.RemoteRoot
import com.riyadm.syncpipit.core.contract.RemoteStorage
import com.riyadm.syncpipit.core.contract.RemoteTraits
import com.riyadm.syncpipit.core.contract.TransferProgress
import com.riyadm.syncpipit.core.model.Account
import com.riyadm.syncpipit.core.model.ErrorKind
import com.riyadm.syncpipit.core.model.ProviderSpec
import com.riyadm.syncpipit.core.model.Quota
import com.riyadm.syncpipit.core.model.SyncError
import com.riyadm.syncpipit.core.model.SyncException
import com.riyadm.syncpipit.core.plan.Entry
import com.riyadm.syncpipit.core.util.ReservedNames
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.CRC32

/** [RemoteStorage] on top of the embedded rclone. One instance per process, shared with [RcloneConnector]. */
class RcloneStorage internal constructor(private val rc: RcClient, private val listings: File) : RemoteStorage {
    constructor(context: Context, rc: RcClient) : this(rc, File(context.cacheDir, "engine-lists"))

    /** The parts of an account's stored settings that decide how it is addressed. */
    internal class AccountSettings(val root: String, val smbEncrypt: Boolean, val driveType: String?)

    private val settings = ConcurrentHashMap<String, AccountSettings>()
    private val traits = ConcurrentHashMap<String, RemoteTraits>()

    override suspend fun traits(root: RemoteRoot): RemoteTraits {
        val fs = fs(root)
        return traits[fs] ?: readTraits(fs, spec(root.account)).also { traits[fs] = it }
    }

    private suspend fun readTraits(fs: String, spec: ProviderSpec): RemoteTraits {
        val info = rc.run("operations/fsinfo", objectOf("fs" to fs))
        val features = info["Features"]?.jsonObject.orEmpty()
        fun has(feature: String) = features[feature]?.jsonPrimitive?.booleanOrNull == true
        val precision = info["Precision"]?.jsonPrimitive?.longOrNull ?: 0
        return RemoteTraits(
            // S3 can only keep times in metadata that needs one extra request per file, so its upload times are used instead.
            timePrecisionMs = if (precision >= NO_TIMES_NS || spec.backend == "s3") null else (precision / 1_000_000).coerceAtLeast(1),
            hashes = (info["Hashes"] as? JsonArray)?.map { it.jsonPrimitive.content.lowercase() }?.toSet().orEmpty(),
            canServerSideMove = has("Move"),
            caseInsensitive = has("CaseInsensitive"),
            storesEmptyDirs = has("CanHaveEmptyDirectories"),
        )
    }

    override suspend fun list(root: RemoteRoot, recursive: Boolean, withHashes: Boolean): List<Entry> {
        requireEncryption(root.account)
        return list(fs(root), root.remotePath(""), recursive, withHashes)
    }

    override suspend fun folders(account: Account, path: String): List<String> {
        requireEncryption(account)
        return list(fs(RemoteRoot(account, "")), path.trim('/'), recursive = false, withHashes = false)
            .filter { it.isDir && !ReservedNames.isReserved(it.path) }.map { it.path }.distinct()
            .sortedWith(String.CASE_INSENSITIVE_ORDER)
    }

    internal suspend fun list(fs: String, path: String, recursive: Boolean, withHashes: Boolean): List<Entry> = withContext(Dispatchers.IO) {
        listings.mkdirs()
        val file = File.createTempFile("list", null, listings)
        try {
            rc.run("syncpipit/list", objectOf("fs" to fs, "remote" to path, "out" to file.path, "recurse" to recursive, "hash" to withHashes))
            val scope: CoroutineScope = this
            file.bufferedReader().use { Listing.parse(it) { scope.ensureActive() } }
        } finally {
            file.delete()
        }
    }

    override suspend fun stat(root: RemoteRoot, path: String): Entry? {
        val item = rc.run("syncpipit/stat", objectOf("fs" to fs(root), "remote" to root.remotePath(path), "hash" to true))["item"]
        return (item as? JsonObject)?.let { Listing.entry(it, path) }
    }

    override suspend fun sameContent(root: RemoteRoot, path: String, local: File): Boolean? {
        if (traits(root).hashes.isEmpty()) return null
        return rc.run("syncpipit/same", objectOf("local" to local.absolutePath, "fs" to fs(root), "remote" to root.remotePath(path)))["same"]
            ?.jsonPrimitive?.booleanOrNull
    }

    override suspend fun upload(root: RemoteRoot, local: File, path: String, isNew: Boolean, onProgress: (TransferProgress) -> Unit): Entry {
        val input = objectOf(
            "local" to local.absolutePath, "fs" to fs(root), "remote" to root.remotePath(path),
            "lenient" to (root.account.providerId == "sharepoint" && root.encryptedPairId == null && rewrittenBySharePoint(path)),
            "new" to isNew,
        )
        val stored = try {
            rc.run("syncpipit/upload", input, onProgress)
        } catch (e: SyncException) {
            // Nothing is written on the device here, so a full disk can only be the server's.
            if (e.error.kind == ErrorKind.DEVICE_FULL) throw SyncException(ErrorKind.QUOTA_FULL, e.error.detail, e)
            throw e
        }
        return Listing.entry(stored.getValue("item").jsonObject, path)
    }

    override suspend fun download(root: RemoteRoot, path: String, target: File, onProgress: (TransferProgress) -> Unit): Entry = withContext(Dispatchers.IO) {
        val part = partFile(target)
        try {
            val folder = target.absoluteFile.parentFile
            if (folder != null && !folder.isDirectory && !folder.mkdirs() && !folder.isDirectory) {
                throw SyncException(ErrorKind.LOCAL_NOT_WRITABLE, "Can't create ${folder.path}")
            }
            val source = rc.run("syncpipit/download", objectOf("fs" to fs(root), "remote" to root.remotePath(path), "local" to part.path), onProgress)
            val time = Listing.entry(source.getValue("item").jsonObject, path).time
            // Without this, a power cut could leave an empty file that the next sync would take for a change.
            FileOutputStream(part, true).use { it.fd.sync() }
            if (time > 0) part.setLastModified(time)
            Files.move(part.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            Entry(path, false, target.length(), target.lastModified())
        } catch (e: IOException) {
            throw SyncException(ErrorKind.LOCAL_NOT_WRITABLE, e.toString(), e)
        } finally {
            part.delete()
        }
    }

    override suspend fun move(root: RemoteRoot, from: String, to: String) {
        val fs = fs(root)
        val source = root.remotePath(from)
        val target = root.remotePath(to)
        try {
            rc.run(
                "operations/movefile",
                // Without IgnoreTimes, rclone skips the copy when an "equal" file is in the way and then deletes the source.
                objectOf("srcFs" to fs, "srcRemote" to source, "dstFs" to fs, "dstRemote" to target, "_config" to mapOf("IgnoreTimes" to true)),
            )
        } catch (e: SyncException) {
            if (e.error.kind != ErrorKind.REMOTE_FOLDER_MISSING && "is a directory" !in e.error.detail) throw e
            if (stat(root, from)?.isDir != true) throw e
            rc.run("syncpipit/movedir", objectOf("fs" to fs, "from" to source, "to" to target))
        }
    }

    override suspend fun delete(root: RemoteRoot, path: String) = ignoringMissing {
        rc.run("operations/deletefile", objectOf("fs" to fs(root, deleting = true), "remote" to root.remotePath(path)))
    }

    override suspend fun makeDir(root: RemoteRoot, path: String) {
        rc.run("operations/mkdir", objectOf("fs" to fs(root), "remote" to root.remotePath(path)))
    }

    override suspend fun removeDir(root: RemoteRoot, path: String) = ignoringMissing {
        try {
            rc.run("operations/rmdir", objectOf("fs" to fs(root, deleting = true), "remote" to root.remotePath(path)))
        } catch (e: SyncException) {
            // Something was added in the meantime; the folder stays.
            if (!NOT_EMPTY.containsMatchIn(e.error.detail)) throw e
        }
    }

    private suspend fun ignoringMissing(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: SyncException) {
            if (e.error.kind != ErrorKind.REMOTE_FOLDER_MISSING) throw e
        }
    }

    override suspend fun quota(account: Account): Quota? = quota(fs(RemoteRoot(account, "")))

    internal suspend fun quota(fs: String): Quota? {
        val about = try {
            rc.run("operations/about", objectOf("fs" to fs))
        } catch (e: SyncException) {
            if (UNSUPPORTED.containsMatchIn(e.error.detail)) return null
            throw e
        }
        fun number(key: String) = about[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.longOrNull
        val quota = Quota(number("used"), number("total"), number("free"), System.currentTimeMillis())
        return quota.takeIf { it.used != null || it.total != null || it.free != null }
    }

    override suspend fun publicLink(root: RemoteRoot, path: String): String? {
        if (root.encryptedPairId != null) return null // nobody else could read it
        return try {
            rc.run("operations/publiclink", objectOf("fs" to fs(root), "remote" to root.remotePath(path))).text("url")?.ifEmpty { null }
        } catch (e: SyncException) {
            if (UNSUPPORTED.containsMatchIn(e.error.detail)) null else throw e
        }
    }

    override suspend fun changeCursor(root: RemoteRoot): String? {
        if (!spec(root.account).supportsSmartChanges) return null
        return rc.run("syncpipit/cursor", changeInput(root)).text("cursor")
    }

    override suspend fun changedSince(root: RemoteRoot, cursor: String): Boolean {
        if (!spec(root.account).supportsSmartChanges) return true
        val reply = rc.run("syncpipit/changed", JsonObject(changeInput(root) + ("cursor" to JsonPrimitive(cursor))))
        return reply["changed"]?.jsonPrimitive?.booleanOrNull != false
    }

    private suspend fun changeInput(root: RemoteRoot): JsonObject {
        val path = Remotes.join(settings(root.account.id).root, root.path.trim('/'))
        return objectOf("fs" to Remotes.fs(Remotes.account(root.account.id)), "path" to path)
    }

    override suspend fun setBandwidthLimit(kibPerSecond: Int) {
        rc.call("core/bwlimit", objectOf("rate" to if (kibPerSecond > 0) "${kibPerSecond}Ki" else "off"))
    }

    override suspend fun drainLog(): List<String> {
        val format = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.ROOT)
        return (rc.call("syncpipit/logs")["lines"] as? JsonArray).orEmpty().map { line ->
            val fields = line.jsonObject
            val time = fields["t"]?.jsonPrimitive?.longOrNull ?: 0
            "${format.format(Date(time))} ${fields.text("l").orEmpty()} ${Scrubber.scrub(fields.text("m").orEmpty().trim())}"
        }
    }

    /** The account's settings were changed or removed. */
    internal fun forget(accountId: String) {
        settings.remove(accountId)
        traits.clear()
    }

    /**
     * An account is always addressed through its root, so that all pairs share one connection pool and
     * folder cache. An encrypted pair is a remote of its own whose root is the pair's folder.
     */
    private suspend fun fs(root: RemoteRoot, deleting: Boolean = false): String {
        val id = root.account.id
        val stored = settings(id)
        val options = if (deleting && root.permanentDelete) Remotes.permanentDelete(spec(root.account).backend, stored.driveType) else emptyMap()
        val pair = root.encryptedPairId ?: return Remotes.fs(Remotes.account(id), stored.root, options)
        val folder = Remotes.fs(Remotes.account(id), Remotes.join(stored.root, root.path.trim('/')), options)
        return Remotes.fs(Remotes.pair(pair), options = mapOf("remote" to folder))
    }

    private fun RemoteRoot.remotePath(path: String): String =
        if (encryptedPairId != null) path else Remotes.join(this.path.trim('/'), path)

    internal suspend fun settings(accountId: String): AccountSettings = settings[accountId] ?: run {
        val section = rc.call("config/get", objectOf("name" to Remotes.account(accountId)))
        if (section.text("type") == null) throw SyncException(ErrorKind.SIGN_IN_EXPIRED, "This account has no stored sign-in")
        AccountSettings(section.text(SettingKey.ROOT).orEmpty(), section.text(SettingKey.SMB_ENCRYPT) == "true", section.text("drive_type"))
            .also { settings[accountId] = it }
    }

    /** rclone cannot be told to insist on SMB encryption, so it is checked before every listing, and thus in every sync. */
    private suspend fun requireEncryption(account: Account) {
        val stored = settings(account.id)
        if (stored.smbEncrypt) requireSmbEncryption(Remotes.account(account.id), stored.root)
    }

    internal suspend fun requireSmbEncryption(name: String, root: String) {
        val reply = rc.run("syncpipit/probe-smb", objectOf("name" to name, "share" to root.trim('/').substringBefore('/')))
        if (reply["encrypted"]?.jsonPrimitive?.booleanOrNull != true) {
            throw SyncException(SyncError(ErrorKind.ACCESS_DENIED, "The server does not encrypt the connection"))
        }
    }

    private fun spec(account: Account): ProviderSpec =
        ProviderCatalog.find(account.providerId) ?: throw SyncException(ErrorKind.UNKNOWN, "Unknown service ${account.providerId}")

    internal companion object {
        /** rclone reports a century when a service cannot store times. */
        private const val NO_TIMES_NS = 1_000_000_000_000_000_000L
        private val UNSUPPORTED = Regex("doesn't support|not supported|unsupported", RegexOption.IGNORE_CASE)
        private val NOT_EMPTY = Regex("not empty", RegexOption.IGNORE_CASE)
        private val OFFICE = setOf("doc", "docx", "docm", "dotx", "xls", "xlsx", "xlsm", "xltx", "ppt", "pptx", "pptm", "potx", "vsdx", "one", "onepkg")

        /** SharePoint adds properties to Office files on arrival, which changes their size and hash. */
        fun rewrittenBySharePoint(path: String) = path.substringAfterLast('.', "").lowercase() in OFFICE

        /** Hidden, recognised by [ReservedNames], and short enough for the 255 bytes a name may have. */
        fun partFile(target: File): File {
            var name = target.name
            val room = 255 - ReservedNames.PART_SUFFIX.length - 1
            if (name.toByteArray().size > room) {
                // Two long names can share their beginning, so the shortened one carries a hash of the whole.
                val hash = "~%08x".format(CRC32().apply { update(target.name.toByteArray()) }.value)
                while (name.toByteArray().size > room - hash.length) name = name.dropLast(if (name.last().isLowSurrogate()) 2 else 1)
                name += hash
            }
            return File(target.absoluteFile.parentFile, ".$name${ReservedNames.PART_SUFFIX}")
        }
    }
}
