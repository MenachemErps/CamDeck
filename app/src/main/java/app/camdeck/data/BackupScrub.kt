package app.camdeck.data

/**
 * What may go into a backup file that sits in Download/CamDeck, where any file manager, USB or a cloud-sync app can read it (review AB-1).
 *
 * The automatic backup file never holds a camera password: each camera's password is blanked and any `user:pass@` inside its stream
 * addresses is taken out. On restore, [restoreCameras] puts this tablet's own password and stream-address login back for every camera
 * that is already on this tablet (matched by id), so restoring on the same tablet changes nothing. A camera that is new to this tablet
 * comes back without its password, and the restore message names it so the password can be typed again.
 *
 * Pure Kotlin (no Android) so the unit tests run on the build machine.
 */
object BackupScrub {
    /** `scheme://userinfo@` at the start of an address. The user info may not contain '/', so a '@' later in the path is left alone. */
    private val USERINFO = Regex("^([A-Za-z][A-Za-z0-9+.\\-]*://)[^/@\\s]*@")

    /** [url] without a `user:pass@` part. Anything that isn't an address with a login comes back unchanged. */
    fun stripLogin(url: String): String = USERINFO.replace(url, "$1")

    /** True when [url] carries a login (`user@` or `user:pass@`). */
    fun hasLogin(url: String): Boolean = USERINFO.containsMatchIn(url)

    /** A camera as written to a backup file: no password, no login inside its addresses. The username stays. */
    fun camera(c: CameraConfig): CameraConfig = c.copy(password = "", url = stripLogin(c.url), subUrl = stripLogin(c.subUrl))

    /** Settings as written to a backup file: no widgets (they belong to this tablet), no keys, no PIN and no camera passwords. */
    fun settings(s: AppSettings): AppSettings = s.copy(
        widgets = emptyList(), updateToken = "", googleWeatherKey = "", visionKey = "", pin = "",
        cameras = s.cameras.map { camera(it) },
    )

    /**
     * Cameras after a restore. For a camera this tablet already has (same id), a blank password in the file means "keep this tablet's",
     * and an address that is this tablet's address without its login gets the login back. A file that still carries a password or a
     * login (an older backup, or a settings copy made on purpose) is used as it is.
     */
    fun restoreCameras(restored: List<CameraConfig>, current: List<CameraConfig>): List<CameraConfig> {
        val mine = current.associateBy { it.id }
        return restored.map { r ->
            val c = mine[r.id] ?: return@map r
            r.copy(
                password = r.password.ifEmpty { c.password },
                url = keepLogin(r.url, c.url),
                subUrl = keepLogin(r.subUrl, c.subUrl),
            )
        }
    }

    private fun keepLogin(restored: String, current: String): String =
        if (!hasLogin(restored) && hasLogin(current) && stripLogin(current) == restored) current else restored

    /** Names of the cameras that have a username but no password: these need the password typed again. */
    fun needPassword(cameras: List<CameraConfig>): List<String> =
        cameras.filter { it.username.isNotBlank() && it.password.isEmpty() }.map { it.name }
}
