package com.manhwatranslate.data

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.security.MessageDigest

/**
 * The signing certificate this installed app carries, as the SHA-256 fingerprint the release page
 * publishes.
 *
 * Every published APK is signed with one pinned key, and an Android installer refuses to put an
 * APK over an install that was signed with a different one — the phone only says "gói không hợp
 * lệ" or "thiếu chứng chỉ nhà phát triển". A reader can open Settings → Về ứng dụng and read the
 * fingerprint: if it is not the one in the release notes, the app has to be removed once before
 * the new APK will install, and the report says so in one line instead of a screenshot.
 */
object AppSignature {

    /** Hex SHA-256 of the signing certificate, or null when the platform cannot say. */
    fun certificateSha256(context: Context): String? = runCatching {
        val manager = context.packageManager
        val packageName = context.packageName
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val info = manager.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            val signing = info.signingInfo ?: return@runCatching null
            if (signing.hasMultipleSigners()) {
                signing.apkContentsSigners
            } else {
                signing.signingCertificateHistory
            }
        } else {
            @Suppress("DEPRECATION")
            manager.getPackageInfo(packageName, PackageManager.GET_SIGNATURES).signatures ?: return@runCatching null
        }
        val certificate = signatures.firstOrNull() ?: return@runCatching null
        fingerprint(certificate.toByteArray())
    }.getOrNull()

    /** Lower-case hex SHA-256 of a DER certificate, the form `keytool` and the release report print. */
    fun fingerprint(der: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(der).joinToString("") { "%02x".format(it) }
}
