package com.riyadm.syncpipit.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest

class DigestMismatchException(val expected: String, val actual: String) : IOException("SHA-256 is $actual, expected $expected")

/** The release states no digest for the file, so it cannot be checked and must not be installed. */
class NoDigestException : IOException("No SHA-256 published")

/** Downloads release files into [dir]. An interrupted download continues where it stopped. */
class UpdateDownloader(private val client: OkHttpClient, private val dir: File) {

    /** The digest the server states for [apk], or the one in the release's checksum file. */
    suspend fun expectedDigest(release: Release, apk: ReleaseAsset): String {
        apk.sha256?.let { return it }
        val list = release.checksums ?: throw NoDigestException()
        val text = withContext(Dispatchers.IO) {
            runInterruptible {
                client.newCall(request(list.url).build()).execute().use {
                    if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
                    it.body.string()
                }
            }
        }
        return parseChecksums(text, apk.name) ?: throw NoDigestException()
    }

    /** Returns the finished file. Its digest has been checked; a file that fails the check is deleted. */
    suspend fun download(apk: ReleaseAsset, sha256: String, onProgress: (done: Long, total: Long) -> Unit): File = withContext(Dispatchers.IO) {
        dir.mkdirs()
        val target = File(dir, apk.name)
        if (target.exists()) {
            if (sha256(target) == sha256) return@withContext target
            target.delete()
        }
        // The digest is part of the name: a rebuilt release must not continue the old file.
        val partial = File(dir, "${apk.name}.${sha256.take(12)}.part")
        dir.listFiles()?.forEach { if (it != partial) it.delete() }
        if (apk.size <= 0 || partial.length() < apk.size) fetch(apk, partial, onProgress)

        val actual = sha256(partial)
        if (actual != sha256) {
            partial.delete()
            throw DigestMismatchException(sha256, actual)
        }
        if (!partial.renameTo(target)) throw IOException("Cannot rename ${partial.name}")
        target
    }

    private suspend fun fetch(apk: ReleaseAsset, partial: File, onProgress: (Long, Long) -> Unit) {
        val have = partial.length()
        val request = request(apk.url).apply { if (have > 0) header("Range", "bytes=$have-") }.build()
        val call = client.newCall(request)
        val job = currentCoroutineContext()
        runInterruptible { call.execute() }.use { response ->
            if (response.code == 416) {
                partial.delete()
                throw IOException("HTTP 416")
            }
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val resumed = response.code == 206
            var done = if (resumed) have else 0
            val length = response.body.contentLength()
            val total = if (length >= 0) done + length else apk.size
            FileOutputStream(partial, resumed).use { out ->
                val input = response.body.byteStream()
                val buffer = ByteArray(64 * 1024)
                var reported = 0L
                while (true) {
                    job.ensureActive()
                    val read = input.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                    done += read
                    if (done - reported >= 256 * 1024 || done == total) {
                        reported = done
                        onProgress(done, total)
                    }
                }
            }
        }
    }

    fun clear() {
        dir.listFiles()?.forEach(File::delete)
    }

    private fun request(url: String) = Request.Builder().url(url).header("User-Agent", UpdateChecker.USER_AGENT)
}

internal fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().toHexString()
}
