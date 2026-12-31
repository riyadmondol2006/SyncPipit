package com.riyadm.syncpipit.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import java.io.File

enum class ApkProblem { UNREADABLE, OTHER_APP, NOT_NEWER, OTHER_SIGNER }

/** What decides whether a downloaded file may replace the installed app. */
data class ApkIdentity(val packageName: String, val versionCode: Long, val signers: Set<String>)

/** Null when [candidate] is a newer build of [installed] signed with the same key. */
fun compareIdentity(installed: ApkIdentity, candidate: ApkIdentity?): ApkProblem? = when {
    candidate == null || candidate.signers.isEmpty() -> ApkProblem.UNREADABLE
    candidate.packageName != installed.packageName -> ApkProblem.OTHER_APP
    candidate.signers != installed.signers -> ApkProblem.OTHER_SIGNER
    candidate.versionCode <= installed.versionCode -> ApkProblem.NOT_NEWER
    else -> null
}

/** The checksum proves the download is complete; the signing certificate proves who made it. */
class ApkVerifier(private val context: Context) {
    private val packages: PackageManager = context.packageManager

    fun check(apk: File): ApkProblem? = compareIdentity(installed(), read(apk))

    private fun installed(): ApkIdentity =
        requireNotNull(identity(packages.getPackageInfo(context.packageName, SIGNER_FLAGS)) ?: legacyInstalled()) { "Own signature unreadable" }

    private fun read(apk: File): ApkIdentity? =
        packages.getPackageArchiveInfo(apk.path, SIGNER_FLAGS)?.let(::identity)
            // Android 9 and 10 can leave signingInfo empty for files that are not installed.
            ?: packages.getPackageArchiveInfo(apk.path, LEGACY_FLAGS)?.let(::identity)

    private fun legacyInstalled() = identity(packages.getPackageInfo(context.packageName, LEGACY_FLAGS))

    @Suppress("DEPRECATION")
    private fun identity(info: PackageInfo): ApkIdentity? {
        val modern = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else null
        val signers = (modern ?: info.signatures)?.map(::fingerprint)?.toSet().orEmpty()
        if (signers.isEmpty()) return null
        return ApkIdentity(info.packageName, PackageInfoCompat.getLongVersionCode(info), signers)
    }

    private fun fingerprint(signature: Signature) =
        java.security.MessageDigest.getInstance("SHA-256").digest(signature.toByteArray()).toHexString()

    private companion object {
        @Suppress("DEPRECATION")
        const val LEGACY_FLAGS = PackageManager.GET_SIGNATURES
        val SIGNER_FLAGS = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else LEGACY_FLAGS
    }
}
