package com.riyadm.syncpipit.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException

sealed interface CheckResult {
    data class Available(val release: Release, val apk: ReleaseAsset) : CheckResult
    data class UpToDate(val latest: AppVersion) : CheckResult

    /** The project has not published anything yet. */
    data object NoRelease : CheckResult

    /** GitHub allows 60 unauthenticated requests an hour per address. */
    data class RateLimited(val until: Long) : CheckResult
    data object Offline : CheckResult

    /** A newer version exists but has no download for this device, or the reply made no sense. */
    data class Unusable(val detail: String) : CheckResult
}

/** Asks GitHub for the latest release. Holds no Android types, so it is tested on the JVM. */
class UpdateChecker(
    private val client: OkHttpClient,
    private val repo: String,
    private val currentVersion: String,
    private val abis: List<String>,
    private val cacheFile: File,
    private val api: HttpUrl = "https://api.github.com/".toHttpUrl(),
    private val now: () -> Long = System::currentTimeMillis,
) {
    suspend fun check(): CheckResult = withContext(Dispatchers.IO) {
        val cached = readCache()
        if (cached.blockedUntil > now()) return@withContext CheckResult.RateLimited(cached.blockedUntil)
        val request = Request.Builder()
            .url(api.newBuilder().addPathSegments("repos/$repo/releases/latest").build())
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", USER_AGENT)
        if (cached.etag.isNotEmpty() && cached.body.isNotEmpty()) request.header("If-None-Match", cached.etag)
        try {
            runInterruptible { client.newCall(request.build()).execute().use { read(it, cached) } }
        } catch (_: IOException) {
            CheckResult.Offline
        }
    }

    private fun read(response: Response, cached: Cache): CheckResult {
        val body = when {
            response.code == 304 -> cached.body
            response.code == 404 -> return CheckResult.NoRelease
            response.code == 429 || response.code == 403 && isRateLimit(response) -> {
                val until = retryAt(response)
                writeCache(cached.copy(blockedUntil = until))
                return CheckResult.RateLimited(until)
            }
            !response.isSuccessful -> return CheckResult.Unusable("HTTP ${response.code}")
            else -> response.body.string()
        }
        val release = try {
            parseRelease(body)
        } catch (e: SerializationException) {
            return CheckResult.Unusable(e.message.orEmpty())
        } ?: return CheckResult.NoRelease
        if (response.code != 304) writeCache(Cache(response.header("ETag").orEmpty(), body))

        val current = AppVersion.parse(currentVersion) ?: return CheckResult.Unusable("Installed version $currentVersion")
        if (release.version <= current) return CheckResult.UpToDate(release.version)
        val apk = release.apkFor(abis) ?: return CheckResult.Unusable("No download for ${abis.joinToString()}")
        return CheckResult.Available(release, apk)
    }

    private fun isRateLimit(response: Response) =
        response.header("x-ratelimit-remaining") == "0" || response.header("retry-after") != null

    private fun retryAt(response: Response): Long {
        val wait = response.header("retry-after")?.toLongOrNull()?.let { now() + it * 1000 }
        val reset = response.header("x-ratelimit-reset")?.toLongOrNull()?.let { it * 1000 }
        // Bounded, so that a wrong device clock cannot block checks for long.
        return (wait ?: reset ?: 0).coerceIn(now() + 60_000, now() + 3_600_000)
    }

    @Serializable
    private data class Cache(val etag: String = "", val body: String = "", val blockedUntil: Long = 0)

    /** The cache only saves a download, so a damaged one is the same as none. */
    private fun readCache(): Cache = try {
        if (cacheFile.exists()) Json.decodeFromString(cacheFile.readText()) else Cache()
    } catch (_: IOException) {
        Cache()
    } catch (_: SerializationException) {
        Cache()
    }

    private fun writeCache(cache: Cache) {
        cacheFile.parentFile?.mkdirs()
        cacheFile.writeText(Json.encodeToString(Cache.serializer(), cache))
    }

    companion object {
        const val USER_AGENT = "SyncPipit"
    }
}
