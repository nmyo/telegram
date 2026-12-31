package org.nerogram.client

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.io.File

internal data class UpdateIdentity(val name: String, val version: String, val code: Long,
                                  val signers: Set<String>, val history: List<String> = emptyList()) {
    fun accepts(candidate: UpdateIdentity, expected: String): Boolean {
        if (candidate.name != name || candidate.version != expected || candidate.code <= code || signers.isEmpty()) return false
        if (candidate.signers == signers) return true
        // Only accept forward rotation in the platform-verified signing lineage.
        return signers.size == 1 && candidate.signers.size == 1 &&
            candidate.history.lastOrNull() == candidate.signers.single() && signers.single() in candidate.history
    }
}

@Suppress("DEPRECATION")
private fun PackageInfo.identity(): UpdateIdentity {
    if (Build.VERSION.SDK_INT >= 28) {
        val info = requireNotNull(signingInfo)
        return UpdateIdentity(packageName, requireNotNull(versionName), longVersionCode,
            info.apkContentsSigners.map { it.toCharsString() }.toSet(),
            info.signingCertificateHistory.orEmpty().map { it.toCharsString() })
    }
    return UpdateIdentity(packageName, requireNotNull(versionName), versionCode.toLong(),
        signatures.orEmpty().map { it.toCharsString() }.toSet())
}

@Suppress("DEPRECATION")
internal fun Context.verifyUpdate(file: File, expected: String) {
    val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
    val installed = packageManager.getPackageInfo(packageName, flags).identity()
    val archive = requireNotNull(packageManager.getPackageArchiveInfo(file.absolutePath, flags)).identity()
    check(installed.accepts(archive, expected))
}
