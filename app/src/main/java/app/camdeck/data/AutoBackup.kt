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
import app.camdeck.music.ShabbosGuard
import app.camdeck.util.EventLog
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
 * newer settings (music tile, Shabbos music lock, Shabbos zmanim, vort test mode) under "extras".
 */
object AutoBackup {
    private const val FOLDER = "CamDeck"
    private const val PREFIX = "CamDeck-backup-"
    private const val KEEP = 7
    private const val CHECK_MS = 15 * 60_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    @Volatile private var started = false
    private val _tick = MutableStateFlow(0)
    val tick: StateFlow<Int> = _tick

    fun fileBackupOn(): Boolean = Prefs.getCache("autobackup_on") != "0"
    fun calendarSyncOn(): Boolean = Prefs.getCache("calsync_on") != "0"
    fun lastLine(): String = Prefs.getCache("autobackup_last").orEmpty()
    fun lastError(): String = Prefs.getCache("autobackup_err").orEmpty()

    fun setFileBackup(context: Context, on: Boolean) {
        Prefs.putCache("autobackup_on", if (on) "1" else "0")
        _tick.value++
        if (on) scope.launch { try { backupNow(context.applicationContext) } catch (_: Exception) {} }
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
                    if (fileBackupOn()) backupNow(app, force = false)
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

    private fun safeSettings(): JSONObject = Prefs.current.copy(
        widgets = emptyList(), updateToken = "", googleWeatherKey = "", visionKey = ""
    ).toJson()

    private fun extrasJson(): JSONObject = ExtraPrefs.current.toJson()

    private fun backupJson(): String = JSONObject()
        .put("app", "CamDeck")
        .put("schema", 3)
        .put("version", BuildConfig.VERSION_NAME)
        .put("createdAt", System.currentTimeMillis())
        .put("settings", safeSettings())
        .put("extras", extrasJson())
        .toString(2)

    private fun digest(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }

    suspend fun backupNow(context: Context, force: Boolean = true): String = lock.withLock {
        val bytes = backupJson().toByteArray(Charsets.UTF_8)
        // Includes the extras, so changing only music / lock settings also makes a new backup.
        val checksum = digest((safeSettings().toString() + extrasJson().toString()).toByteArray(Charsets.UTF_8))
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
        val own = mutableListOf<Pair<String, Uri>>()
        resolver.query(collection,
            arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME),
            "${MediaStore.MediaColumns.RELATIVE_PATH}=?", arrayOf(relative),
            "${MediaStore.MediaColumns.DISPLAY_NAME} DESC")?.use { c ->
            while (c.moveToNext()) {
                val filename = c.getString(1) ?: continue
                if (filename.startsWith(PREFIX) && filename.endsWith(".json"))
                    own += filename to ContentUris.withAppendedId(collection, c.getLong(0))
            }
        }
        own.sortedByDescending { it.first }.drop(KEEP).forEach { (_, old) ->
            try { resolver.delete(old, null, null) } catch (_: Exception) {}
        }
    }

    private fun writeAppFolder(context: Context, name: String, bytes: ByteArray) {
        val dir = File(context.getExternalFilesDir(null), FOLDER).apply { mkdirs() }
        val target = File(dir, name.removeSuffix(".json") + "-${UUID.randomUUID().toString().take(8)}.json")
        val tmp = File(dir, target.name + ".tmp")
        tmp.writeBytes(bytes)
        if (!tmp.readBytes().contentEquals(bytes)) throw IOException("Backup verification failed")
        if (!tmp.renameTo(target)) throw IOException("Could not publish backup")
        dir.listFiles { f -> f.name.startsWith(PREFIX) && f.name.endsWith(".json") }
            ?.sortedByDescending { it.name }?.drop(KEEP)?.forEach { it.delete() }
    }

    /** Validate before touching current settings; preserve existing calendar mirror IDs on matching events. */
    fun restore(context: Context, uri: Uri): String {
        val text = context.contentResolver.openInputStream(uri)?.use { stream ->
            stream.readBytes().also { if (it.size > 10_000_000) throw IOException("Backup too large") }
                .toString(Charsets.UTF_8)
        } ?: throw IOException("Cannot open backup")
        val root = JSONObject(text)
        val obj = root.optJSONObject("settings") ?: root
        if (root.has("app") && root.optString("app") != "CamDeck") throw IOException("Not a CamDeck backup")
        if (!obj.has("cameras") && !obj.has("customEvents")) throw IOException("Missing settings and events")
        val parsed = AppSettings.fromJson(obj)
        Prefs.update { current ->
            val ids = current.customEvents.associateBy { it.id }
            parsed.copy(
                customEvents = parsed.customEvents.map { ev ->
                    val prior = ids[ev.id]
                    if (prior != null && prior.phoneEventId > 0) ev.copy(phoneEventId = prior.phoneEventId)
                    else ev.copy(phoneEventId = -1L)
                },
                widgets = current.widgets,
                updateToken = current.updateToken,
                googleWeatherKey = current.googleWeatherKey,
                visionKey = current.visionKey,
                // Keep the current destination rather than silently moving restored events.
                eventsCalendarId = current.eventsCalendarId
            )
        }
        // Newer settings (older backups don't have them; then nothing changes).
        var extrasNote = ""
        root.optJSONObject("extras")?.let { ex ->
            val restored = Extras.fromJson(ex)
            // Restoring during Shabbos / Yom Tov must not switch the music lock off or shorten it.
            val locked = ShabbosGuard.blockedNow() != null
            ExtraPrefs.update { cur ->
                if (locked) restored.copy(
                    musicShabbosBlock = cur.musicShabbosBlock,
                    musicBlockBeforeMin = cur.musicBlockBeforeMin,
                    musicBlockAfterMin = cur.musicBlockAfterMin,
                ) else restored
            }
            extrasNote = if (locked) " Music lock settings were kept until Shabbos / Yom Tov ends." else ""
        }
        EventLog.log("Backup", "Backup restored: ${parsed.cameras.size} cameras, ${parsed.customEvents.size} events")
        // Do not automatically insert restored events. User can review then press Sync now.
        return "Restored ${parsed.cameras.size} camera(s) and ${parsed.customEvents.size} event(s). Review events before syncing.$extrasNote"
    }
}
