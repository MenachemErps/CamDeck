package app.camdeck.update

import java.security.MessageDigest

/**
 * Whether a downloaded update was signed by the same key as the installed app (review SEC-5). Pure, so it is unit tested.
 *
 * Android itself refuses an update signed by another key, but only at the very end, after the install prompt. Checking first means a
 * wrong or tampered APK is refused with a clear message and never handed to the installer at all.
 *
 * [installed] = every certificate the installed app is known by (its current one, plus older ones if the key was ever rotated);
 * [apk] = the certificates the download is signed with now. The update is accepted when every one of [apk] is known.
 */
object SignerRules {
    enum class Verdict { SAME, DIFFERENT, UNKNOWN }

    fun verdict(installed: Set<String>, apk: Set<String>): Verdict = when {
        installed.isEmpty() || apk.isEmpty() -> Verdict.UNKNOWN
        installed.containsAll(apk) -> Verdict.SAME
        else -> Verdict.DIFFERENT
    }

    /** SHA-256 of a certificate, as lowercase hex. */
    fun digest(cert: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(cert).joinToString("") { "%02x".format(it) }
}
