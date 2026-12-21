package app.camdeck.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import app.camdeck.BuildConfig
import app.camdeck.info.EventStore
import app.camdeck.motion.LocalMotionPrefs
import app.camdeck.motion.MotionJson
import app.camdeck.music.ShabbosGuard
import app.camdeck.protect.DetectionLimits
import app.camdeck.protect.ProtectPrefs
import app.camdeck.protect.StripSide
import app.camdeck.util.EventLog
import app.camdeck.spotify.SpotifyPrefs
import app.camdeck.zemer.ZemerPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.time.LocalDate
import java.util.UUID

/**
 * App settings and events are backed up separately from app-private storage. Backups also hold the
 * newer settings (music tile, Shabbos music lock, Shabbos zmanim, vort test mode) under "extras", and, since Dec 14, the settings that live in
 * their own stores under "more" ([BackupMore]): the UniFi detections settings, each camera's movement detection, the Zemer approved artists,
 * and the detection, color-shade and photo-search choices. The home layout is in the extras.
 *
 * Backup files sit in Download/CamDeck, where any file manager can open them, so they never hold
 * the Settings PIN, the Zemer PIN, keys or camera passwords ([BackupScrub]: each camera's password is blanked and any login inside its
 * stream addresses is taken out). Restoring keeps the tablet's current PINs, update settings and, for every camera it already has,
 * that camera's password and stream login. A camera that is new to the tablet needs its password typed again; the restore message says which.
 *
 * A change is in a backup file within [CHECK_MS] (5 minutes; it was 15, so a change made just before the file was copied to another tablet could
 * be missing from it). The check itself only builds the text and compares it with the last one; a file is written only when something changed.
 *
 * No automatic backup while the saved settings couldn't be read ([Prefs.loadFailed]): the app is then running on the
 * defaults, and backing those up every day would, after [KEEP] days, have pruned every good backup, exactly the ones
 * needed to restore. Backups resume once a backup is restored. "Back up now" in Settings still works if you ask for it.
 *
 * Dec 17: on Android 8 and 9 ([writeAppFolder]) the file is written under a temporary name and then renamed. If checking it or renaming it failed, the
 * temporary file stayed behind and nothing ever removed it. It is removed now on every way out, and any left by an earlier crash is removed before
 * a new one is written. (Android 10 and up write through the media store and don't use a temporary file.)
 */
object AutoBackup {
    private const val FOLDER = "CamDeck"
    private const val PREFIX = "CamDeck-backup-"
    /** Days kept: the newest backup of each of the last [KEEP] days that have one. */
    private const val KEEP = 7
    private const val CHECK_MS = 5 * 60_000L
    /** A backup file is a few tens of KB; anything bigger than this is not one and is refused while it is being read. */
    private const val MAX_RESTORE_BYTES = 10_000_000
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    @Volatile private var started = false
    @Volatile private var holdLogged = false
    private val _tick = MutableStateFlow(0)
    val tick: StateFlow<Int> = _tick

    fun fileBackupOn(): Boolean = Prefs.getCache("autobackup_on") != "0"
    fun calendarSyncOn(): Boolean = Prefs.getCache("calsync_on") != "0"
    fun lastLine(): String = Prefs.getCache("autobackup_last").orEmpty()
    fun lastError(): String = Prefs.getCache("autobackup_err").orEmpty()

    /** True while automatic backups must wait because the app is running on default settings. */
    private fun holdForUnreadableSettings(): Boolean {
        if (!Prefs.loadFailed) {
            holdLogged = false
            return false
        }
        if (!holdLogged) {
            holdLogged = true
            EventLog.log("Backup", "Automatic backup paused: saved settings couldn't be read, so backing up now would replace your good backups with the defaults. Restore a backup to resume.")
        }
        return true
    }

    fun setFileBackup(context: Context, on: Boolean) {
        Prefs.putCache("autobackup_on", if (on) "1" else "0")
        _tick.value++
        if (on && !holdForUnreadableSettings()) scope.launch { try { backupNow(context.applicationContext) } catch (_: Exception) {} }
    }

    fun setCalendarSync(context: Context, on: Boolean) {
        Prefs.putCache("calsync_on", if (on) "1" else "0")
        _tick.value++
        EventLog.log("Backup", "Calendar sync ${if (on) "enabled" else "disabled"}")
        if (on) EventStore.syncAll(context.applicationContext)
    }

    fun start(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        scope.launch {
            delay(60_000)
            while (true) {
                try {
                    if (fileBackupOn() && !holdForUnreadableSettings()) backupNow(app, force = false)
                    if (calendarSyncOn() && EventStore.canWrite(app) &&
                        Prefs.getCache("calsync_day") != LocalDate.now().toString()) {
                        // EventStore records the day only after a successful sync.
                        EventStore.syncAll(app)
                    }
                } catch (e: Exception) {
                    EventLog.log("Backup", "Scheduled check failed: ${e.javaClass.simpleName}")
                }
                delay(CHECK_MS)
            }
        }
    }

    /** Settings as written to the file: no widgets (device-specific), no keys, no PIN and no camera passwords or stream logins. */
    private fun safeSettings(): JSONObject = BackupScrub.settings(Prefs.current).toJson()

    private fun extrasJson(): JSONObject = ExtraPrefs.current.toJson()

    /**
     * The "more" part ([BackupMore]): UniFi detections settings (never the key), movement detection per camera, the Zemer settings (never the PIN)
     * and the small cache settings. Each piece is built on its own and left out, never replaced by defaults, when it can't be read.
     */
    private fun moreJson(context: Context): JSONObject {
        val more = JSONObject()
        try {
            ProtectPrefs.init(context)
            val c = ProtectPrefs.config.value
            more.put(
                "unifi",
                UnifiBackup(
                    enabled = c.enabled, host = c.host, peopleOnly = c.peopleOnly, sideRight = c.side == StripSide.RIGHT,
                    keepMinutes = c.keepMinutes, maxShown = c.maxShown, trustSelfSigned = c.trustSelfSigned,
                    closeSeconds = c.closeSeconds, links = c.links,
                ).toJson()
            )
        } catch (_: Throwable) {
        }
        try {
            LocalMotionPrefs.init(context)
            more.put("motion", JSONObject(MotionJson.encode(LocalMotionPrefs.config.value)))
        } catch (_: Throwable) {
        }
        try {
            more.put("zemer", BackupMore.zemerJson(ZemerPrefs.current()))
        } catch (_: Throwable) {
        }
        try {
            // Only once the saved Spotify settings were really read: defaults must never be written as if they were the settings.
            SpotifyPrefs.load()
            if (SpotifyPrefs.isLoaded) more.put("spotify", BackupMore.spotifyJson(SpotifyPrefs.current()))
        } catch (_: Throwable) {
        }
        try {
            more.put("cache", BackupMore.cacheJson { Prefs.getCache(it) })
        } catch (_: Throwable) {
        }
        return more
    }

    private fun backupJson(more: JSONObject): String = JSONObject()
        .put("app", "CamDeck")
        .put("schema", 3)
        .put("version", BuildConfig.VERSION_NAME)
        .put("createdAt", System.currentTimeMillis())
        .put("settings", safeSettings())
        .put("extras", extrasJson())
        .put("more", more)
        .toString(2)

    private fun digest(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }

    suspend fun backupNow(context: Context, force: Boolean = true): String = lock.withLock {
        val more = moreJson(context)
        val bytes = backupJson(more).toByteArray(Charsets.UTF_8)
        // Includes the extras and the more part, so changing only the layout, music, UniFi or movement settings also makes a new backup.
        val checksum = digest((safeSettings().toString() + extrasJson().toString() + more.toString()).toByteArray(Charsets.UTF_8))
        val today = LocalDate.now().toString()
        val name = "$PREFIX$today.json"
        if (!force && Prefs.getCache("autobackup_hash") == checksum &&
            Prefs.getCache("autobackup_day") == today) return@withLock name
        try {
            // Validate the complete payload before publishing it.
            val parsed = JSONObject(String(bytes, Charsets.UTF_8))
            require(parsed.optString("app") == "CamDeck" && parsed.optJSONObject("settings") != null)
            if (Build.VERSION.SDK_INT >= 29) writeDownloads(context, name, bytes)
            else writeAppFolder(context, name, bytes)
            Prefs.putCache("autobackup_hash", checksum)
            Prefs.putCache("autobackup_day", today)
            val at = java.text.SimpleDateFormat("MMM d, h:mm a", java.util.Locale.US).format(java.util.Date())
            Prefs.putCache("autobackup_last", "Download/$FOLDER/$name - $at")
            Prefs.putCache("autobackup_err", "")
            EventLog.log("Backup", "Backup completed ($name)")
            _tick.value++
            name
        } catch (e: Exception) {
            Prefs.putCache("autobackup_err", e.message ?: e.javaClass.simpleName)
            _tick.value++
            throw IOException("Backup failed: ${e.message}", e)
        }
    }

    /** Publish a new immutable file only after writing and validating it. Never truncate old backups. */
    @RequiresApi(29)
    private fun writeDownloads(context: Context, name: String, bytes: ByteArray) {
        val resolver = context.contentResolver
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val relative = Environment.DIRECTORY_DOWNLOADS + "/" + FOLDER + "/"
        val unique = name.removeSuffix(".json") + "-" + UUID.randomUUID().toString().take(8) + ".json"
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, unique)
            put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
            put(MediaStore.MediaColumns.RELATIVE_PATH, relative)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: throw IOException("Cannot create backup")
        try {
            resolver.openOutputStream(uri, "w")?.use { it.write(bytes) }
                ?: throw IOException("Cannot write backup")
            val verified = resolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw IOException("Cannot read back backup")
            if (!verified.contentEquals(bytes)) throw IOException("Backup verification failed")
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            try { resolver.delete(uri, null, null) } catch (_: Exception) {}
            throw e
        }
        // Only prune files owned by this installation, after a verified new backup exists.
        val own = mutableListOf<BackupPrune.Entry<Uri>>()
        resolver.query(collection,
            arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.DATE_ADDED),
            "${MediaStore.MediaColumns.RELATIVE_PATH}=?", arrayOf(relative), null)?.use { c ->
            while (c.moveToNext()) {
                val filename = c.getString(1) ?: continue
                if (filename.startsWith(PREFIX) && filename.endsWith(".json")) {
                    // DATE_ADDED is in seconds; the id breaks ties between files added in the same second.
                    val id = c.getLong(0)
                    val at = c.getLong(2) * 1_000_000L + id
                    own += BackupPrune.Entry(filename, at, ContentUris.withAppendedId(collection, id))
                }
            }
        }
        BackupPrune.toDelete(PREFIX, own, KEEP, uri).forEach { old ->
            try { resolver.delete(old.handle, null, null) } catch (_: Exception) {}
        }
    }

    private fun writeAppFolder(context: Context, name: String, bytes: ByteArray) {
        val dir = File(context.getExternalFilesDir(null), FOLDER).apply { mkdirs() }
        // A temporary file left by an earlier run that was cut off is never a backup (its name ends in .tmp), so it can go.
        dir.listFiles { f -> f.name.startsWith(PREFIX) && f.name.endsWith(".json.tmp") }?.forEach { try { it.delete() } catch (_: Exception) {} }
        val target = File(dir, name.removeSuffix(".json") + "-${UUID.randomUUID().toString().take(8)}.json")
        val tmp = File(dir, target.name + ".tmp")
        try {
            tmp.writeBytes(bytes)
            if (!tmp.readBytes().contentEquals(bytes)) throw IOException("Backup verification failed")
            if (!tmp.renameTo(target)) throw IOException("Could not publish backup")
        } finally {
            // After a good rename the temporary name no longer exists; after any failure it is removed here, so none is left behind.
            if (tmp.exists()) try { tmp.delete() } catch (_: Exception) {}
        }
        val own = dir.listFiles { f -> f.name.startsWith(PREFIX) && f.name.endsWith(".json") }
            ?.map { BackupPrune.Entry(it.name, it.lastModified(), it) }.orEmpty()
        BackupPrune.toDelete(PREFIX, own, KEEP, target).forEach { it.handle.delete() }
    }

    /**
     * Reads a backup file, refusing one over [MAX_RESTORE_BYTES] as soon as it grows past that. Before, the whole file was read
     * into memory first and measured afterwards, so a huge file picked by mistake could run the tablet out of memory.
     */
    private fun readBackup(context: Context, uri: Uri): String {
        val stream = context.contentResolver.openInputStream(uri) ?: throw IOException("Cannot open backup")
        stream.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val chunk = ByteArray(8192)
            var total = 0
            while (true) {
                val n = input.read(chunk)
                if (n < 0) break
                total += n
                if (total > MAX_RESTORE_BYTES) throw IOException("Backup too large")
                out.write(chunk, 0, n)
            }
            return out.toString("UTF-8")
        }
    }

    /**
     * Puts the "more" part of a backup back ([BackupMore]) and says what it put back (an empty text when nothing). Each piece is applied and caught on its
     * own: one that can't be applied is logged and doesn't stop the others or the rest of the restore. [cameraIds] are the cameras of the restored
     * settings: movement settings and UniFi camera links of any other id are left out. Keys and PINs are never in this part; the tablet keeps its own.
     * The cache choices are saved at once but the screens read them when the app starts, so the text says to restart.
     */
    private fun applyMore(context: Context, more: JSONObject, cameraIds: Set<String>): String {
        val done = ArrayList<String>()
        var spotifyMissed = false
        var restart = false
        try {
            UnifiBackup.fromJson(more.optJSONObject("unifi"))?.let { u ->
                ProtectPrefs.init(context)
                ProtectPrefs.update { c ->
                    c.copy(
                        enabled = u.enabled ?: c.enabled,
                        host = u.host ?: c.host,
                        peopleOnly = u.peopleOnly ?: c.peopleOnly,
                        side = when (u.sideRight) {
                            true -> StripSide.RIGHT
                            false -> StripSide.LEFT
                            null -> c.side
                        },
                        keepMinutes = u.keepMinutes?.let { DetectionLimits.clampKeep(it) } ?: c.keepMinutes,
                        maxShown = u.maxShown?.let { DetectionLimits.clampShown(it) } ?: c.maxShown,
                        trustSelfSigned = u.trustSelfSigned ?: c.trustSelfSigned,
                        closeSeconds = u.closeSeconds?.coerceIn(5, 300) ?: c.closeSeconds,
                        links = u.links?.filterKeys { it in cameraIds } ?: c.links,
                    )
                }
                done += "UniFi detections settings (type the API key again)"
            }
        } catch (e: Exception) {
            EventLog.log("Backup", "The UniFi settings couldn't be restored: ${e.javaClass.simpleName}")
        }
        try {
            more.optJSONObject("motion")?.let { m ->
                val cams = MotionJson.decode(m.toString()).filterKeys { it in cameraIds }
                if (cams.isNotEmpty()) {
                    LocalMotionPrefs.init(context)
                    cams.forEach { (id, cam) -> LocalMotionPrefs.update(id) { cam } }
                    done += "movement detection"
                }
            }
        } catch (e: Exception) {
            EventLog.log("Backup", "The movement detection settings couldn't be restored: ${e.javaClass.simpleName}")
        }
        try {
            more.optJSONObject("zemer")?.let { z ->
                if (ZemerPrefs.update { cur -> BackupMore.zemerMerged(cur, z) }) done += "Zemer approved artists (the Zemer PIN stays as it is here)"
            }
        } catch (e: Exception) {
            EventLog.log("Backup", "The Zemer settings couldn't be restored: ${e.javaClass.simpleName}")
        }
        try {
            val sp = more.optJSONObject("spotify")
            if (sp != null) {
                if (SpotifyPrefs.update { cur -> BackupMore.spotifyMerged(cur, sp) }) {
                    done += "Spotify approved artists (sign in to Spotify and choose this tablet's Spotify again)"
                } else {
                    spotifyMissed = true
                }
            }
        } catch (e: Exception) {
            EventLog.log("Backup", "The Spotify settings couldn't be restored: ${e.javaClass.simpleName}")
        }
        try {
            val entries = BackupMore.cacheEntries(more.optJSONObject("cache"))
            if (entries.isNotEmpty()) {
                entries.forEach { (k, v) -> Prefs.putCache(k, v) }
                done += "detection, color, photo and video clip choices"
                restart = true
            }
        } catch (e: Exception) {
            EventLog.log("Backup", "The detection and color choices couldn't be restored: ${e.javaClass.simpleName}")
        }
        val missed = if (spotifyMissed) " The Spotify settings were not restored (they had not loaded yet): restore the backup again." else ""
        if (done.isEmpty()) return missed
        return " Also restored: " + done.joinToString(", ") + "." +
            (if (restart) " Restart CamDeck to apply the detection, color, photo and video clip choices." else "") + missed
    }

    /** Validate before touching current settings; preserve existing calendar mirror IDs on matching events. */
    fun restore(context: Context, uri: Uri): String {
        val text = readBackup(context, uri)
        val root = JSONObject(text)
        val obj = root.optJSONObject("settings") ?: root
        if (root.has("app") && root.optString("app") != "CamDeck") throw IOException("Not a CamDeck backup")
        if (!obj.has("cameras") && !obj.has("customEvents")) throw IOException("Missing settings and events")
        val parsed = AppSettings.fromJson(obj)
        Prefs.update { current ->
            val ids = current.customEvents.associateBy { it.id }
            parsed.copy(
                // Backup files have no camera passwords or stream logins: each camera this tablet already has keeps its own.
                cameras = BackupScrub.restoreCameras(parsed.cameras, current.cameras),
                customEvents = parsed.customEvents.map { ev ->
                    val prior = ids[ev.id]
                    if (prior != null && prior.phoneEventId > 0) ev.copy(phoneEventId = prior.phoneEventId)
                    else ev.copy(phoneEventId = -1L)
                },
                widgets = current.widgets,
                updateToken = current.updateToken,
                googleWeatherKey = current.googleWeatherKey,
                visionKey = current.visionKey,
                // A backup file can be old or edited: it must never change the PIN or where
                // updates come from. Older backups that still contain a PIN are ignored here too.
                pin = current.pin,
                updateRepo = current.updateRepo,
                autoUpdate = current.autoUpdate,
                // Keep the current destination rather than silently moving restored events.
                eventsCalendarId = current.eventsCalendarId
            )
        }
        // The settings in use are the user's again: the red warning goes away and automatic backups resume.
        Prefs.clearLoadFailed()
        val needPw = try { BackupScrub.needPassword(Prefs.current.cameras) } catch (_: Exception) { emptyList() }
        val pwNote = if (needPw.isEmpty()) "" else
            " Backup files don't hold camera passwords: type the password again for ${needPw.joinToString(", ")} in Settings \u2192 Cameras."
        // Newer settings (older backups don't have them; then nothing changes, except on a brand new install, see below).
        var extrasNote = ""
        val extrasPart = root.optJSONObject("extras")
        if (extrasPart != null) {
            val restored = Extras.fromJson(extrasPart)
            // Restoring during Shabbos / Yom Tov must not switch the music lock off or shorten it.
            val locked = ShabbosGuard.blockedNow() != null
            ExtraPrefs.update { cur ->
                if (locked) restored.copy(
                    musicShabbosBlock = cur.musicShabbosBlock,
                    musicBlockBeforeMin = cur.musicBlockBeforeMin,
                    musicBlockAfterMin = cur.musicBlockAfterMin,
                ) else restored
            }
            extrasNote = (if (locked) " Music lock settings were kept until Shabbos / Yom Tov ends." else "") +
                // Says whether the file carried the home layout, so a layout that didn't come across can be told from one that wasn't in the file.
                (if (restored.homeTiles.isNotEmpty()) " Home layout: ${restored.homeTiles.size} tile(s)."
                else " This backup has no saved home layout, so the screen is laid out from the classic settings.")
        } else {
            // An old backup has the classic settings but no layout. A tablet whose screen is still the untouched starter screen (a new install)
            // would otherwise keep that and ignore the restored settings, so it goes back to a layout built from them. A tablet that has
            // a layout of its own keeps it, as before.
            var usedClassic = false
            ExtraPrefs.update { cur ->
                if (cur.homeTiles == HomeLayout.starter()) {
                    usedClassic = true
                    cur.copy(homeTiles = emptyList())
                } else cur
            }
            extrasNote = if (usedClassic) {
                " This backup has no home layout or newer settings: it was made by an older version, so the screen is laid out from its classic settings."
            } else {
                " This backup has no home layout or newer settings: it was made by an older version, so the home screen layout on this tablet was left as it is."
            }
        }
        val moreNote = root.optJSONObject("more")?.let { applyMore(context, it, parsed.cameras.map { c -> c.id }.toSet()) }.orEmpty()
        EventLog.log("Backup", "Backup restored: ${parsed.cameras.size} cameras, ${parsed.customEvents.size} events")
        // Do not automatically insert restored events. User can review then press Sync now.
        return "Restored ${parsed.cameras.size} camera(s) and ${parsed.customEvents.size} event(s). Review events before syncing.$pwNote$extrasNote$moreNote"
    }
}
