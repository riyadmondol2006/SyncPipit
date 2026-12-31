package com.riyadm.syncpipit.update

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A published version with its downloads. */
data class Release(
    val version: AppVersion,
    val notes: String,
    val pageUrl: String,
    val publishedAt: String,
    val assets: List<ReleaseAsset>,
) {
    val checksums: ReleaseAsset? get() = assets.find { it.name == CHECKSUM_FILE }

    /** The smallest download that runs on this device. [abis] is in the device's order of preference. */
    fun apkFor(abis: List<String>): ReleaseAsset? =
        (abis + "universal").firstNotNullOfOrNull { abi -> assets.find { it.name == "SyncPipit-$version-$abi.apk" } }

    companion object {
        const val CHECKSUM_FILE = "SHA256SUMS.txt"
    }
}

data class ReleaseAsset(val name: String, val url: String, val size: Long, /** Lower-case hex, when the server states it. */ val sha256: String?)

private val json = Json { ignoreUnknownKeys = true }
private val hexDigest = Regex("[0-9a-f]{64}")

/** Reads the reply of GitHub's "latest release" call. Null when it does not describe a usable release. */
internal fun parseRelease(body: String): Release? {
    val reply = json.decodeFromString<ReleaseReply>(body)
    if (reply.draft || reply.prerelease) return null
    val version = AppVersion.parse(reply.tag) ?: return null
    return Release(
        version = version,
        notes = reply.body.orEmpty().trim(),
        pageUrl = reply.pageUrl,
        publishedAt = reply.publishedAt.orEmpty(),
        assets = reply.assets.filter { it.state == "uploaded" }.map { asset ->
            val digest = asset.digest?.removePrefix("sha256:")?.lowercase()?.takeIf(hexDigest::matches)
            ReleaseAsset(asset.name, asset.url, asset.size, digest)
        },
    )
}

/** Finds [fileName] in the output of `sha256sum`: "<hex>  <name>", with "*" before the name in binary mode. */
internal fun parseChecksums(text: String, fileName: String): String? =
    text.lineSequence().firstNotNullOfOrNull { line ->
        val (digest, name) = line.trim().split(Regex("\\s+"), limit = 2).takeIf { it.size == 2 } ?: return@firstNotNullOfOrNull null
        digest.lowercase().takeIf { hexDigest.matches(it) && name.removePrefix("*").substringAfterLast('/') == fileName }
    }

@Serializable
private data class ReleaseReply(
    @SerialName("tag_name") val tag: String,
    val body: String? = null,
    @SerialName("html_url") val pageUrl: String = "",
    @SerialName("published_at") val publishedAt: String? = null,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val assets: List<AssetReply> = emptyList(),
)

@Serializable
private data class AssetReply(
    val name: String,
    val size: Long = 0,
    val digest: String? = null,
    val state: String = "uploaded",
    @SerialName("browser_download_url") val url: String,
)
