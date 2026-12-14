package app.camdeck.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import app.camdeck.util.EventLog
import java.io.File
import java.io.IOException

/**
 * Reads the signing certificates of the installed app and of a downloaded APK, and refuses the APK when they differ (SEC-5).
 *
 * When either can't be read (an Android version that doesn't report them for a file), the update is not blocked: that is logged,
 * and Android's own installer still refuses a different key. Only a certain mismatch stops it here, so a quirk of one tablet can
 * never leave CamDeck unable to update.
 */
object UpdateSigner {
    @Suppress("DEPRECATION")
    private fun certs(info: PackageInfo?, history: Boolean): Set<String> {
        if (info == null) return emptySet()
        val sigs: Array<Signature>? = if (Build.VERSION.SDK_INT >= 28) {
            val si = info.signingInfo ?: return emptySet()
            when {
                si.hasMultipleSigners() -> si.apkContentsSigners
                history -> si.signingCertificateHistory
                else -> si.signingCertificateHistory?.lastOrNull()?.let { arrayOf(it) }
            }
        } else info.signatures
        return sigs.orEmpty().map { SignerRules.digest(it.toByteArray()) }.toSet()
    }

    @Suppress("DEPRECATION")
    private val FLAGS: Int get() = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES

    /** Throws when [apk] is certainly signed by a different key from the installed app. */
    fun require(context: Context, apk: File) {
        val pm = context.packageManager
        val installed = try { certs(pm.getPackageInfo(context.packageName, FLAGS), history = true) } catch (_: Exception) { emptySet() }
        val download = try { certs(pm.getPackageArchiveInfo(apk.absolutePath, FLAGS), history = false) } catch (_: Exception) { emptySet() }
        when (SignerRules.verdict(installed, download)) {
            SignerRules.Verdict.SAME -> EventLog.log("Update", "Signature checked: same key as the installed app")
            SignerRules.Verdict.UNKNOWN -> EventLog.log("Update", "Couldn't read the signature before installing; Android will check it")
            SignerRules.Verdict.DIFFERENT -> {
                EventLog.log("Update", "Refused: the download is signed with a different key")
                throw IOException("This update is signed with a different key than the installed CamDeck, so it wasn't installed.")
            }
        }
    }
}
