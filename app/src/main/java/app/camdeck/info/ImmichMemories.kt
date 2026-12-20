package app.camdeck.info

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.LruCache
import app.camdeck.data.AppSettings
import app.camdeck.data.ExtraPrefs
import app.camdeck.data.HebChange
import app.camdeck.data.Prefs
import app.camdeck.util.CleartextRule
import app.camdeck.util.EventLog
import app.camdeck.util.HttpException
import app.camdeck.util.NetBudget
import app.camdeck.util.SunCalc
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Pictures for the photo card, in one of three ways (Settings \u2192 Photos \u2192 Pictures from, [PhotoSource]): from Immich (the default),
 * from a folder on a network share, or from a folder on this tablet. The folder sources are in [PhotoFiles]; they feed the same list,
 * card and viewer, and Hide, the Photo check, Picture labels and the overnight preload work on their pictures too. A picture of a
 * folder has an id of its own kind ([PhotoFileRules.isFileId]) that no Immich id can have, so the two never mix. Everything below this
 * paragraph is about Immich unless it says otherwise.
 *
 * Immich pictures, in one of two modes (Settings \u2192 Photos \u2192 Which photos):
 *
 *  1. Immich's own "on this day" memories (the default), for today or each day of the last week.
 *     Immich decides which pictures; the only calls are GET /api/memories and the thumbnails.
 *  2. The same Hebrew date in earlier years. CamDeck decides the days: it works out, offline, the
 *     civil date of today's Hebrew date in each earlier Hebrew year (Android's ICU Hebrew calendar),
 *     and asks Immich for the pictures taken in that one day's window with POST /api/search/metadata
 *     (takenAfter / takenBefore, nothing else). The window runs from the previous evening's
 *     shkiah (or tzeis, or midnight) to this one, following the "Moves to the next day" setting, so
 *     an evening simcha lands on the right Hebrew day. That call needs the API key to have
 *     asset.read as well.
 *
 *     How wide the search is ([HebSpan], Settings \u2192 Photos \u2192 Pictures from): the day only; the day, and the week around it
 *     when the day gives fewer pictures than a chosen number (the default); or always the week. The week is the date and the
 *     three days either side, asked as ONE question per earlier year, sorted into its days here (see [HebrewWeek]); each picture
 *     is shown with its own Hebrew date. The choice is made once for the whole list, from the number of pictures the days
 *     would show, so the extra questions are only asked on a day that came up short.
 *
 *     The list itself changes at midnight: it is for the Hebrew date of today's daytime, so the
 *     pictures on the dashboard don't swap in the evening while the family is still looking at them.
 *
 * Hidden pictures: [hide] takes a picture off the dashboard for good. Its id is remembered on the
 * tablet ([HIDDEN_KEY]), it is removed from the current list and deleted from the tablet at once, and
 * it is left out of every later list. [unhideAll] brings them all back at the next refresh.
 *
 * Private album: one Immich album can be chosen ([setPrivateAlbum]) whose pictures are never shown, for family-only
 * pictures such as swimming or bath time. Only that album's list of picture ids is read ([PrivateAlbumIds]: the album's
 * details, then its ids page by page with the read-only search, or the album's full list when the search isn't allowed; needs
 * album.read), each time the photo list is updated. It fails closed: an answer that doesn't clearly list the album's pictures is
 * an error, never an empty album (review IM-1), and while the album's ids have never been read, no photos are shown at all (the
 * list and the saved pictures are cleared), so a picture from it can't slip through.
 * Once read, the saved ids are used if a later read fails, and the problem is shown in Settings ([privateProblem]):
 * "no longer exists" when Immich says the album is gone (deleted, or this key can no longer see it), otherwise the
 * reason. The pictures that were in it stay off the dashboard until you choose again or stop using it.
 *
 * Photo check (optional, off by default): when a new list is built, every picture's small thumbnail is checked on the
 * tablet ([PhotoGuard], Google ML Kit) before the list is shown. Pictures it finds swimming, bathing and the like in are
 * left out; a picture that couldn't be checked is left out too (and tried again at the next update). The answer for each
 * picture is remembered ([CHECK_KEY]) so it is checked only once. With the check off, nothing of ML Kit runs.
 *
 * Either way nothing else in the library can be reached from CamDeck: there is no browsing, no originals, and [image]
 * refuses any picture that is not in the current list.
 *
 * The API key is encrypted with a key kept in the Android Keystore (like the network-share
 * passwords), never logged, never in backups or exports.
 *
 * Network use: memories mode downloads the list once a day (and again every 6 hours, or when you
 * tap Refresh). Hebrew-date mode asks one small question per earlier year (and, when the week is used, one more per
 * year, a little bigger), only when the Hebrew date changes (at midnight) or after 24 hours, paced with a short pause
 * between questions, and it skips years before your oldest picture (checked once a week). If the server is down, the last
 * list and the saved pictures keep showing. Every picture download is paced by [NetBudget.bulk]. Every text answer is read with
 * a size cap ([MAX_TEXT]), so a huge answer fails instead of running the tablet out of memory (review IM-2).
 *
 * Overnight preload: the small thumbnails are saved as soon as a list is built. The full-size
 * pictures (what the card slideshow and the viewer show) are downloaded between [NIGHT_START] and
 * [NIGHT_END] o'clock, once per list, while nobody is looking and the cameras are settled, so opening
 * the photos in the morning does not wait for the network. Anything not in the current list is
 * deleted from the tablet as soon as the list changes, so the folder holds one day's pictures at most.
 *
 * Stability: [refresh] never throws (it runs in the photo card's loop, where an error would close the app); [saveKey]
 * reports a Keystore failure instead of throwing out of the Save button; a picture too big for the memory left is
 * skipped instead of closing the app.
 */
object ImmichMemories {
    data class Photo(
        val id: String,
        /** The civil year the picture was taken. */
        val year: Int,
        /** The day this list is shown for (today). */
        val forDate: LocalDate,
        val takenAt: String,
        val isVideo: Boolean,
        val place: String,
        /** Hebrew-date mode only: day, month (ICU numbering) and year of the Hebrew date it was taken on. 0 = not set. */
        val hd: Int = 0,
        val hm: Int = 0,
        val hy: Int = 0,
        /** Hebrew-date mode only: how many Hebrew years ago. -1 = use the civil years. */
        val ago: Int = -1,
        /** Videos only: the length in whole seconds as Immich reports it. 0 = not known (or not a video). */
        val durSec: Int = 0,
    ) {
        val yearsAgo: Int get() = if (ago >= 0) ago else (forDate.year - year).coerceAtLeast(0)
        fun toJson(): JSONObject = JSONObject().put("id", id).put("y", year).put("d", forDate.toString())
            .put("t", takenAt).put("v", isVideo).put("p", place)
            .put("hd", hd).put("hm", hm).put("hy", hy).put("a", ago).put("dur", durSec)

        companion object {
            fun fromJson(o: JSONObject) = Photo(
                o.getString("id"), o.optInt("y"), LocalDate.parse(o.getString("d")),
                o.optString("t"), o.optBoolean("v"), o.optString("p"),
                o.optInt("hd"), o.optInt("hm"), o.optInt("hy"), o.optInt("a", -1), o.optInt("dur"),
            )
        }
    }

    data class State(
        val photos: List<Photo> = emptyList(),
        val status: String = "",
        val loading: Boolean = false,
        /** When the list was last downloaded (0 = never). */
        val updatedAt: Long = 0,
        /** Which day (or the last day of the week) the list is for. */
        val forDate: LocalDate? = null,
        val week: Boolean = false,
        /** True when the list is for a Hebrew date rather than Immich's memories. */
        val hebrew: Boolean = false,
        /** Hebrew-date mode: the list comes from the week around the date, not the day itself (see [HebSpan]). */
        val hebWeek: Boolean = false,
    )

    /** An Immich album, for choosing the private album. [count] is how many pictures Immich says it holds. */
    data class Album(val id: String, val name: String, val count: Int)

    private class HebTag(val d: Int, val m: Int, val y: Int, val ago: Int)

    /** The pictures for the Hebrew date, and whether they came from the week around it rather than the day itself. */
    private class HebList(val photos: List<Photo>, val week: Boolean)

    /** One earlier Hebrew year: how many years ago, its Hebrew year and month, and the civil date of the date being looked for. */
    private class HebYear(val k: Int, val hy: Int, val month: Int, val day: LocalDate)

    private const val KEY_ALIAS = "camdeck_immich"
    private const val CACHE_KEY = "immich_memories"
    private const val EARLIEST_KEY = "immich_earliest"
    private const val SECRET_KEY = "immich_key"
    private const val PRELOAD_KEY = "immich_preloaded"
    /** Like [PRELOAD_KEY], for the overnight video download, so a failed video never makes the pictures start over. */
    private const val PRELOAD_VIDEO_KEY = "immich_preloaded_v"
    private const val HIDDEN_KEY = "immich_hidden"
    private const val PRIVATE_ALBUM_KEY = "immich_private_album"
    private const val PRIVATE_IDS_KEY = "immich_private_ids"
    private const val CHECK_KEY = "immich_checked"
    /** Plenty for years of hiding; the oldest ids drop off past this so the saved list stays small. */
    private const val MAX_HIDDEN = 2000
    /** Remembered photo-check answers; the oldest drop off past this. */
    private const val MAX_CHECKED = 4000
    private const val MAX_PHOTOS = 80
    private const val MAX_PICTURE_DISK = 300L * 1024 * 1024
    /** Largest text answer read from Immich (characters) unless a call says otherwise. Past it the call fails. */
    private const val MAX_TEXT = 8 * 1024 * 1024
    /** Largest error answer kept (characters). */
    private const val MAX_ERROR_TEXT = 4000
    private const val REFRESH_MS = 6 * 3600_000L
    private const val HEB_REFRESH_MS = 24 * 3600_000L
    /** A folder source's daily set is made again after this long (and at midnight, because the date is part of its signature). */
    private const val FILES_REFRESH_MS = 24 * 3600_000L
    private const val EARLIEST_MS = 7 * 86_400_000L
    /** The overnight preload runs from 2:00 to 5:59. */
    private const val NIGHT_START = 2
    private const val NIGHT_END = 5
    private const val VIDEO_GONE = "This video isn't in today's list any more."
    private const val VIDEO_NOT_HERE = "Videos from a folder aren't played here."
    private const val VIDEO_NO_SERVER = "CamDeck needs the Immich address and key to fetch this video."
    private val VIDEO_TOO_BIG = "This video is larger than ${VideoRules.MAX_BYTES / (1024 * 1024)} MiB, so only its picture is shown."
    private val VIDEO_NO_ROOM = "The tablet's ${VideoRules.BUDGET_BYTES / (1024 * 1024)} MiB video cache is full, so only this video's picture is shown."
    private const val VIDEO_LOW_DISK = "The tablet has too little free storage to save this video safely."
    private const val VIDEO_NOT_VIDEO = "Immich didn't send a video for this one, so only its picture is shown."
    private const val NEEDS_READ = "To find photos by Hebrew date, the API key also needs the asset.read permission (Immich \u2192 Account settings \u2192 API keys)."
    private const val NEEDS_ALBUM = "To keep an album off the dashboard, the API key also needs the album.read permission (Immich \u2192 Account settings \u2192 API keys)."
    private const val NO_ALBUM = "That album no longer exists in Immich, or this API key can't see it any more."
    /** Written in two parts so upload tools that rewrite web addresses leave this line alone. */
    private const val SCHEME_SEP = ":" + "//"

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private val _keyTick = MutableStateFlow(0)
    /** Goes up when the API key is saved or removed, so screens re-check [configured]. */
    val keyTick: StateFlow<Int> = _keyTick
    private val _hiddenCount = MutableStateFlow(-1)
    /** How many pictures are hidden, for the Settings line (-1 until first read). */
    val hiddenCount: StateFlow<Int> = _hiddenCount
    private val _privateAlbum = MutableStateFlow<Album?>(null)
    /** The album whose pictures are never shown, or null. Call [privateAlbumNow] once so it is read from the tablet. */
    val privateAlbum: StateFlow<Album?> = _privateAlbum
    private val _privateProblem = MutableStateFlow("")
    /** Why the private album couldn't be read at the last update ("" = it was read fine). Shown in Settings \u2192 Photos. */
    val privateProblem: StateFlow<String> = _privateProblem
    private val _checkHidden = MutableStateFlow(-1)
    /** How many pictures the photo check has kept off so far (-1 until first read). */
    val checkHidden: StateFlow<Int> = _checkHidden
    private val lock = Mutex()
    private val preloadLock = Mutex()
    private val keyLock = Any()
    private val hiddenLock = Any()
    private val privateLock = Any()
    private val checkLock = Any()
    private var restored = false
    @Volatile private var hiddenCache: LinkedHashSet<String>? = null
    @Volatile private var privateLoaded = false
    /** The private album's picture ids, and which album they were read for ("" = never read). */
    @Volatile private var privateIds: Set<String> = emptySet()
    @Volatile private var privateIdsAlbum: String = ""
    /** Photo-check answers: picture id \u2192 true when it was kept off. Oldest first. */
    @Volatile private var checkCache: LinkedHashMap<String, Boolean>? = null

    private val mem = object : LruCache<String, Bitmap>(40 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    // ------------------------------------------------------------ server address and key

    /** Server name or IP with an optional port and scheme (e.g. 192.168.1.5:2283) \u2192 base address without a trailing slash or /api. No scheme means plain http. */
    fun cleanUrl(raw: String): String {
        var s = raw.trim().trimEnd('/')
        if (s.isEmpty()) return ""
        if (!s.contains(SCHEME_SEP)) s = "http" + SCHEME_SEP + s
        if (s.endsWith("/api", ignoreCase = true)) s = s.dropLast(4)
        return s.trimEnd('/')
    }

    fun hasKey(): Boolean = Prefs.getCache(SECRET_KEY) != null

    /** True when the chosen source is set up: Immich has an address and key, a folder source has a folder. */
    fun configured(): Boolean {
        PhotoSourcePrefs.load()
        val cfg = PhotoSourcePrefs.config.value
        return if (cfg.source == PhotoSource.IMMICH) ExtraPrefs.current.immichUrl.isNotBlank() && hasKey() else PhotoFiles.configured(cfg)
    }

    /**
     * Encrypts and saves the API key. Returns false when the tablet's key store couldn't encrypt it (a rare device fault):
     * the key is then not saved, and the screen says so. Before, that error was thrown out of the Save button and closed the app.
     */
    fun saveKey(key: String): Boolean {
        val k = key.trim()
        if (k.isEmpty()) return true
        return try {
            Prefs.putCache(SECRET_KEY, encrypt(k))
            _keyTick.value = _keyTick.value + 1
            EventLog.log("Photos", "Immich API key saved")
            true
        } catch (e: Exception) {
            EventLog.log("Photos", "Couldn't store the Immich API key: ${e.javaClass.simpleName}")
            false
        }
    }

    /**
     * Removes the key and the saved list. The hidden pictures and the private album stay (they are your choice, not the
     * server's); the private album's saved ids stay too, so a new key can't show its pictures before they are read again.
     */
    fun forget() {
        Prefs.removeCache(SECRET_KEY)
        Prefs.removeCache(CACHE_KEY)
        Prefs.removeCache(EARLIEST_KEY)
        Prefs.removeCache(PRELOAD_KEY)
        Prefs.removeCache(PRELOAD_VIDEO_KEY)
        _state.value = State()
        mem.evictAll()
        _keyTick.value = _keyTick.value + 1
        EventLog.log("Photos", "Immich API key removed")
    }

    /** Locked so two threads can't both find no key and each make one (the second would replace the first, and the saved API key could no longer be read). */
    private fun secretKey(): SecretKey {
        synchronized(keyLock) {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
            val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            g.init(
                KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            return g.generateKey()
        }
    }

    private fun encrypt(s: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, secretKey())
        val ct = c.doFinal(s.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(c.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(ct, Base64.NO_WRAP)
    }

    private fun apiKey(): String? {
        val s = Prefs.getCache(SECRET_KEY) ?: return null
        return try {
            val parts = s.split(":", limit = 2)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)))
            String(c.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    // ------------------------------------------------------------ hidden pictures

    /** The ids hidden from the dashboard, oldest first. Read once from the tablet, then kept in memory. */
    private fun hiddenIds(): LinkedHashSet<String> {
        hiddenCache?.let { return it }
        synchronized(hiddenLock) {
            hiddenCache?.let { return it }
            val set = LinkedHashSet<String>()
            try {
                val a = JSONArray(Prefs.getCache(HIDDEN_KEY) ?: "[]")
                for (i in 0 until a.length()) a.optString(i).takeIf { it.isNotBlank() }?.let { set += it }
            } catch (_: Exception) {
            }
            hiddenCache = set
            _hiddenCount.value = set.size
            return set
        }
    }

    private fun saveHidden(set: LinkedHashSet<String>) {
        while (set.size > MAX_HIDDEN) set.remove(set.first())
        val a = JSONArray()
        set.forEach { a.put(it) }
        Prefs.putCache(HIDDEN_KEY, a.toString())
        hiddenCache = set
        _hiddenCount.value = set.size
    }

    fun isHidden(id: String): Boolean = id in hiddenIds()

    /** Reads the hidden count for the Settings screen. */
    fun loadHiddenCount(): Int = hiddenIds().size

    /** Takes the pictures in [ids] out of the current list (and the saved list) and deletes their saved copies. */
    private fun dropFromList(context: Context, ids: Set<String>) {
        if (ids.isEmpty()) return
        val cur = _state.value
        val left = cur.photos.filterNot { it.id in ids }
        val gone = cur.photos.filter { it.id in ids }.map { it.id }
        if (gone.isNotEmpty()) {
            val next = cur.copy(photos = left)
            _state.value = next
            try { persist(next, savedSig()) } catch (_: Exception) {}
        }
        val keys = mem.snapshot().keys
        for (id in gone) {
            keys.filter { it.startsWith("$id|") }.forEach { mem.remove(it) }
            try {
                file(context, id, true).delete()
                file(context, id, false).delete()
                videoFile(context, id).delete()
            } catch (_: Exception) {
            }
            videoNotes.remove(id)
        }
    }

    /**
     * Fail-closed for the private album: takes every picture off the dashboard and deletes the saved list and the saved
     * pictures, so nothing from an album that couldn't be read stays on screen. The next successful update fills it again.
     */
    private fun blankList(context: Context, status: String) {
        _state.value = State(status = status)
        try {
            Prefs.removeCache(CACHE_KEY)
            Prefs.removeCache(PRELOAD_KEY)
            Prefs.removeCache(PRELOAD_VIDEO_KEY)
        } catch (_: Exception) {
        }
        mem.evictAll()
        try { dir(context).listFiles()?.forEach { it.delete() } } catch (_: Exception) {}
    }

    /**
     * Takes a picture off the dashboard for good: remembered on the tablet, removed from the current list at once
     * (and the saved list), and its saved copies deleted. Nothing is changed in Immich (or in the folder a picture came from).
     */
    fun hide(context: Context, id: String) {
        if (id.isBlank()) return
        synchronized(hiddenLock) {
            val next = LinkedHashSet(hiddenIds())
            next.remove(id)
            next += id
            saveHidden(next)
        }
        mem.snapshot().keys.filter { it.startsWith("$id|") }.forEach { mem.remove(it) }
        try {
            file(context, id, true).delete()
            file(context, id, false).delete()
            videoFile(context, id).delete()
        } catch (_: Exception) {
        }
        dropFromList(context, setOf(id))
        EventLog.log("Photos", "A picture was hidden from the dashboard")
    }

    /** Shows every hidden picture again. The list is downloaded again at the next refresh so they can come back. */
    fun unhideAll() {
        synchronized(hiddenLock) { saveHidden(LinkedHashSet()) }
        // Marks the list as old so the photo card's next check downloads it again.
        _state.value = _state.value.copy(updatedAt = 0)
        EventLog.log("Photos", "All hidden pictures shown again")
    }

    // ------------------------------------------------------------ photo check

    /** "|c:60" with the check on at 60 %, "|c:0" with it off. Part of the list's signature, so switching it rebuilds the list. */
    private fun checkTag(): String {
        val x = ExtraPrefs.current
        return "|c:" + (if (x.immichCheck) x.immichCheckLevel else 0)
    }

    /** The remembered photo-check answers, for the current level. Read once from the tablet. */
    private fun checked(): LinkedHashMap<String, Boolean> {
        checkCache?.let { return it }
        synchronized(checkLock) {
            checkCache?.let { return it }
            val m = LinkedHashMap<String, Boolean>()
            try {
                val o = JSONObject(Prefs.getCache(CHECK_KEY) ?: "{}")
                if (o.optInt("level", -1) == ExtraPrefs.current.immichCheckLevel) {
                    val v = o.optJSONObject("v")
                    v?.keys()?.forEach { k -> m[k] = v.optBoolean(k) }
                }
            } catch (_: Exception) {
            }
            checkCache = m
            _checkHidden.value = m.values.count { it }
            return m
        }
    }

    private fun saveChecked(m: LinkedHashMap<String, Boolean>) {
        synchronized(checkLock) {
            while (m.size > MAX_CHECKED) m.remove(m.keys.first())
            val v = JSONObject()
            m.forEach { (k, b) -> v.put(k, b) }
            Prefs.putCache(CHECK_KEY, JSONObject().put("level", ExtraPrefs.current.immichCheckLevel).put("v", v).toString())
            _checkHidden.value = m.values.count { it }
        }
    }

    /** Reads the photo-check count for the Settings screen. */
    fun loadCheckCount(): Int = checked().values.count { it }

    /** Forgets every photo-check answer (for example after the level changed), so pictures are checked again at the next update. */
    fun forgetChecks() {
        synchronized(checkLock) {
            checkCache = LinkedHashMap()
            Prefs.removeCache(CHECK_KEY)
            _checkHidden.value = 0
        }
        _state.value = _state.value.copy(updatedAt = 0)
    }

    /**
     * The pictures of [list] that the photo check lets through. Each one not checked before is downloaded as a small
     * thumbnail (as the list would anyway) and checked on the tablet. Fail closed: a picture that couldn't be checked is
     * left out this time and not remembered, so it is tried again at the next update. The model is unloaded when done.
     * A folder picture is made into its copies instead of downloaded ([fetchToDisk]); [base] and [key] are then unused.
     */
    private suspend fun checkList(context: Context, base: String, key: String, list: List<Photo>, level: Int): List<Photo> {
        val m = checked()
        val out = ArrayList<Photo>(list.size)
        var kept = 0
        var unknown = 0
        var newly = 0
        try {
            for (p in list) {
                val known = synchronized(checkLock) { m[p.id] }
                val keepOff: Boolean? = known ?: run {
                    val v = try {
                        NetBudget.awaitQuiet(20_000)
                        val bmp = withContext(Dispatchers.IO) { decode(fetchToDisk(context, base, key, p.id, false), 320) }
                        if (bmp == null) null else PhotoGuard.matches(context, bmp, level / 100f).isNotEmpty()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        null
                    }
                    if (v != null) {
                        synchronized(checkLock) { m[p.id] = v }
                        newly++
                    }
                    v
                }
                when (keepOff) {
                    false -> out += p
                    true -> kept++
                    null -> unknown++
                }
                if (known == null) delay(30)   // a breath between pictures, so the cameras keep running smoothly
            }
        } finally {
            try { saveChecked(m) } catch (_: Exception) {}
            withContext(NonCancellable) { try { PhotoGuard.release() } catch (_: Exception) {} }
        }
        EventLog.log("Photos", "Photo check: $newly checked now, $kept kept off" + if (unknown > 0) ", $unknown couldn't be checked (left out)" else "")
        return out
    }

    // ------------------------------------------------------------ private album

    private fun loadPrivate() {
        if (privateLoaded || !Prefs.ready) return
        synchronized(privateLock) {
            if (privateLoaded) return
            privateLoaded = true
            try {
                val o = JSONObject(Prefs.getCache(PRIVATE_ALBUM_KEY) ?: "{}")
                val id = o.optString("id")
                if (id.isNotBlank()) _privateAlbum.value = Album(id, o.optString("name"), o.optInt("n"))
            } catch (_: Exception) {
            }
            try {
                val o = JSONObject(Prefs.getCache(PRIVATE_IDS_KEY) ?: "{}")
                val album = o.optString("album")
                if (album.isNotBlank() && album == _privateAlbum.value?.id) {
                    val a = o.optJSONArray("ids")
                    privateIds = (0 until (a?.length() ?: 0)).map { a!!.optString(it) }.filter { it.isNotBlank() }.toSet()
                    privateIdsAlbum = album
                }
            } catch (_: Exception) {
            }
        }
    }

    /** The private album, read from the tablet the first time. */
    fun privateAlbumNow(): Album? {
        loadPrivate()
        return _privateAlbum.value
    }

    /** True when a private album is chosen but its picture ids have never been read: nothing may be shown then. */
    private fun privateUnread(): Boolean {
        val a = _privateAlbum.value ?: return false
        return privateIdsAlbum != a.id
    }

    /**
     * Reads the private album's picture ids from Immich ([PrivateAlbumIds]) and saves them. Throws on failure, including an answer
     * that doesn't clearly list the album's pictures (review IM-1), so the caller's fail-closed path runs.
     *
     * The album's details come first, so an album that is gone answers 400 or 404 as before ([albumMissing]). The search is only a
     * faster way to the ids: when the key may not search (403, no asset.read) or this Immich doesn't know the album filter (400),
     * the album's full list is read instead, as before this change.
     */
    private fun fetchPrivateIds(base: String, key: String, album: Album) {
        val r = PrivateAlbumIds.read(
            info = { JSONObject(getText("$base/api/albums/${album.id}?withoutAssets=true", key)) },
            search = { page ->
                try {
                    JSONObject(postText("$base/api/search/metadata", key, PrivateAlbumIds.searchBody(album.id, page).toString(), PrivateAlbumIds.MAX_PAGE_CHARS))
                } catch (e: HttpException) {
                    if (e.code == 400 || e.code == 403) null else throw e
                }
            },
            full = { JSONObject(getText("$base/api/albums/${album.id}?withoutAssets=false", key, PrivateAlbumIds.MAX_ALBUM_CHARS)) },
        )
        val ids = r.ids
        val name = r.name.ifBlank { album.name }
        synchronized(privateLock) {
            if (_privateAlbum.value?.id != album.id) return   // changed meanwhile
            privateIds = ids
            privateIdsAlbum = album.id
            Prefs.putCache(PRIVATE_IDS_KEY, JSONObject().put("album", album.id).put("at", System.currentTimeMillis())
                .put("ids", JSONArray(ids.toList())).toString())
            val updated = Album(album.id, name, ids.size)
            _privateAlbum.value = updated
            Prefs.putCache(PRIVATE_ALBUM_KEY, JSONObject().put("id", updated.id).put("name", updated.name).put("n", updated.count).toString())
            _privateProblem.value = ""
        }
    }

    /** Immich answers 400 ("not found or no access") or 404 for an album id that doesn't exist (deleted) or this key can't see. */
    private fun albumMissing(e: Throwable): Boolean = e is HttpException && (e.code == 400 || e.code == 404)

    private fun albumError(e: Throwable): String = when {
        albumMissing(e) -> NO_ALBUM
        e is HttpException && (e.code == 401 || e.code == 403) -> NEEDS_ALBUM
        e is PrivateAlbumIds.Unclear -> (e.message ?: "Immich's answer didn't list the album's pictures.") + " Update Immich or CamDeck if this keeps happening."
        else -> friendly(e)
    }

    /** The albums on the server (yours and shared with you), for choosing the private album. Returns the list, or an error line. */
    suspend fun listAlbums(): Pair<List<Album>, String?> = withContext(Dispatchers.IO) {
        val base = cleanUrl(ExtraPrefs.current.immichUrl)
        val key = apiKey()
        if (base.isEmpty() || key == null) return@withContext emptyList<Album>() to "Save the server address and API key first."
        try {
            val a = JSONArray(getText("$base/api/albums", key))
            val list = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map {
                Album(it.optString("id"), it.optString("albumName").ifBlank { "(no name)" }, it.optInt("assetCount"))
            }.filter { it.id.isNotBlank() }.sortedBy { it.name.lowercase() }
            list to null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Listing all albums: a 400/404 here is not "album missing".
            emptyList<Album>() to if (e is HttpException && (e.code == 401 || e.code == 403)) NEEDS_ALBUM else friendly(e)
        }
    }

    /**
     * Chooses the album whose pictures are never shown ([album] = null: stop using one). Its picture ids are read at once, and
     * any of them in the current list are taken off the dashboard and deleted from the tablet. If they can't be read, every
     * picture is taken off the dashboard until they can (fail closed). Returns a line for the screen.
     */
    suspend fun setPrivateAlbum(context: Context, album: Album?): String {
        loadPrivate()
        synchronized(privateLock) {
            _privateAlbum.value = album
            _privateProblem.value = ""
            privateIds = emptySet()
            privateIdsAlbum = ""
            Prefs.removeCache(PRIVATE_IDS_KEY)
            if (album == null) Prefs.removeCache(PRIVATE_ALBUM_KEY)
            else Prefs.putCache(PRIVATE_ALBUM_KEY, JSONObject().put("id", album.id).put("name", album.name).put("n", album.count).toString())
        }
        if (album == null) {
            // Pictures it kept out can come back at the next update.
            _state.value = _state.value.copy(updatedAt = 0)
            EventLog.log("Photos", "Private album turned off")
            return "No album is kept off the dashboard now."
        }
        val base = cleanUrl(ExtraPrefs.current.immichUrl)
        val key = apiKey()
        if (base.isEmpty() || key == null) {
            _privateProblem.value = "Save the Immich address and API key, then choose the album again."
            blankList(context, _privateProblem.value)
            return "Save the API key first."
        }
        return try {
            withContext(Dispatchers.IO) { fetchPrivateIds(base, key, album) }
            dropFromList(context, privateIds)
            EventLog.log("Photos", "Private album chosen (${privateIds.size} pictures)")
            "Pictures in \u201C${album.name}\u201D won't show on the dashboard."
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            EventLog.log("Photos", "Couldn't read the private album: ${e.javaClass.simpleName}")
            val why = albumError(e)
            _privateProblem.value = "Couldn't read \u201C${album.name}\u201D: $why No photos are shown until it can be read."
            blankList(context, _privateProblem.value)
            "Couldn't read that album: $why No photos are shown until it can be read."
        }
    }

    // ------------------------------------------------------------ HTTP

    private fun friendly(e: Throwable): String {
        val m = generateSequence(e) { it.cause }.mapNotNull { it.message }.joinToString(" ").lowercase()
        return when {
            e is HttpException && e.code == 400 -> "Immich rejected the request (400" + validationDetail(e).let { if (it.isBlank()) "" else ": $it" } + "). Update CamDeck or Immich if this keeps happening."
            e is HttpException && e.code == 401 -> "The API key was refused. Create a new one in Immich (Account settings \u2192 API keys)."
            e is HttpException && e.code == 403 -> "The API key isn't allowed to read memories. Give it the memory.read and asset.view permissions."
            e is HttpException && e.code == 404 -> "That address answered, but it doesn't look like an Immich server (or it's too old for memories)."
            "too large" in m -> "Immich's answer was too large for this tablet."
            "cleartext" in m -> "This tablet blocks plain http for this address. Use the https address of your Immich server."
            "timed out" in m || "timeout" in m -> "The Immich server didn't answer. Check the address and that it's switched on."
            "unable to resolve" in m || "unknownhost" in m || "no address" in m -> "Server name not found. Try its IP address, e.g. 192.168.1.5:2283."
            "refused" in m -> "The server refused the connection. Check the port (Immich uses 2283 by default)."
            "certificate" in m || "trust anchor" in m || "ssl" in m -> "The server's HTTPS certificate isn't trusted by this tablet."
            else -> e.message ?: e.javaClass.simpleName
        }
    }

    /** Which field Immich's "Validation failed" answer complains about, e.g. "for: Invalid input". */
    private fun validationDetail(e: HttpException): String = try {
        val o = JSONObject(e.body)
        val errs = o.optJSONArray("errors")
        val list = (0 until (errs?.length() ?: 0)).mapNotNull { i ->
            val x = errs!!.optJSONObject(i) ?: return@mapNotNull null
            val path = x.optJSONArray("path")?.let { p -> (0 until p.length()).joinToString(".") { p.optString(it) } }.orEmpty()
            listOf(path, x.optString("message")).filter { it.isNotBlank() }.joinToString(": ")
        }
        val msg = o.opt("message")
        when {
            list.isNotEmpty() -> list.joinToString("; ")
            msg is JSONArray -> (0 until msg.length()).joinToString("; ") { msg.optString(it) }
            else -> o.optString("message")
        }.take(200)
    } catch (_: Exception) {
        ""
    }

    private fun open(url: String, key: String, timeoutMs: Int): HttpURLConnection {
        CleartextRule.requireAllowed(url)
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = timeoutMs
        c.instanceFollowRedirects = false   // never follow a redirect away from the server you set
        c.setRequestProperty("x-api-key", key)
        c.setRequestProperty("User-Agent", "CamDeck/1.0 (personal home display)")
        return c
    }

    /**
     * Reads [input] as UTF-8 text, at most [max] characters. Past that it throws (review IM-2: an answer was read whole, with no
     * limit, so a huge album could run the tablet out of memory). [cut] = true keeps the first [max] characters instead.
     */
    private fun readCapped(input: InputStream, max: Int, cut: Boolean = false): String =
        input.bufferedReader(Charsets.UTF_8).use { r ->
            val sb = StringBuilder()
            val buf = CharArray(8192)
            while (true) {
                val n = r.read(buf)
                if (n < 0) break
                if (sb.length + n > max) {
                    if (cut) {
                        sb.append(buf, 0, max - sb.length)
                        break
                    }
                    throw IOException("Immich's answer is too large")
                }
                sb.append(buf, 0, n)
            }
            sb.toString()
        }

    private fun readText(c: HttpURLConnection, max: Int): String {
        val code = c.responseCode
        if (code !in 200..299) {
            val body = try { c.errorStream?.let { readCapped(it, MAX_ERROR_TEXT, cut = true) } } catch (_: Exception) { null }
            val reason = body?.let { Regex("\"message\"\\s*:\\s*\"([^\"]+)").find(it)?.groupValues?.get(1) }.orEmpty().take(200)
            throw HttpException(code, reason, body.orEmpty())
        }
        return readCapped(c.inputStream, max)
    }

    private fun getText(url: String, key: String, max: Int = MAX_TEXT): String {
        val c = open(url, key, 20_000)
        c.setRequestProperty("Accept", "application/json")
        try {
            return readText(c, max)
        } finally {
            c.disconnect()
        }
    }

    private fun postText(url: String, key: String, json: String, max: Int = MAX_TEXT): String {
        val c = open(url, key, 30_000)
        c.requestMethod = "POST"
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json")
        c.setRequestProperty("Accept", "application/json")
        try {
            c.outputStream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
            return readText(c, max)
        } finally {
            c.disconnect()
        }
    }

    /** Downloads a picture, paced with the other background downloads ([NetBudget.bulk]). */
    private fun getBytes(url: String, key: String, max: Int): ByteArray {
        val c = open(url, key, 30_000)
        try {
            val code = c.responseCode
            if (code !in 200..299) throw HttpException(code, "", "")
            return c.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(NetBudget.CHUNK)
                while (true) {
                    NetBudget.bulk.acquireBlocking(buf.size)
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > max) throw IOException("Picture is too large")
                }
                out.toByteArray()
            }
        } finally {
            c.disconnect()
        }
    }

    // ------------------------------------------------------------ memories

    /** Noon local time of [d] as a UTC time with milliseconds (2026-12-08T17:00:00.000Z), the form Immich documents for "for". */
    private fun forParam(d: LocalDate): String =
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'")
            .format(ZonedDateTime.of(d, LocalTime.NOON, ZoneId.systemDefault()).withZoneSameInstant(ZoneOffset.UTC))

    private fun memoriesUrl(base: String, d: LocalDate): String =
        "$base/api/memories?type=on_this_day&for=" + java.net.URLEncoder.encode(forParam(d), "UTF-8")

    /** The local day of an ISO date-time from Immich ("\u2026Z", "\u2026+02:00", with or without milliseconds). */
    private fun localDay(iso: String): LocalDate? = try {
        if (iso.isBlank() || iso == "null") null
        else OffsetDateTime.parse(iso).atZoneSameInstant(ZoneId.systemDefault()).toLocalDate()
    } catch (_: Exception) {
        null
    }

    /**
     * Memories from the full list that belong to [d]: the memory is for that calendar day, or Immich
     * set it to show on that day. Used when the server rejects the "for" date (some Immich 3.0
     * releases did), so it is still only Immich's own memories.
     */
    private fun memoriesFor(all: JSONArray, d: LocalDate): JSONArray {
        val out = JSONArray()
        for (i in 0 until all.length()) {
            val m = all.optJSONObject(i) ?: continue
            val at = localDay(m.optString("memoryAt"))
            val show = localDay(m.optString("showAt"))
            val hide = localDay(m.optString("hideAt"))
            val sameDay = at != null && at.monthValue == d.monthValue && at.dayOfMonth == d.dayOfMonth
            val shownThen = show != null && !d.isBefore(show) && (hide == null || d.isBefore(hide))
            if (sameDay || shownThen) out.put(m)
        }
        return out
    }

    private fun parseMemories(a: JSONArray, day: LocalDate, out: MutableList<Photo>, seen: MutableSet<String>) {
        for (i in 0 until a.length()) {
            val m = a.optJSONObject(i) ?: continue
            val type = m.optString("type")
            if (type.isNotEmpty() && type != "on_this_day") continue
            if (!m.isNull("deletedAt")) continue
            val year = m.optJSONObject("data")?.optInt("year", 0) ?: 0
            val assets = m.optJSONArray("assets") ?: continue
            for (j in 0 until assets.length()) {
                val x = assets.optJSONObject(j) ?: continue
                addAsset(x, year, day, out, seen)
            }
        }
    }

    /** Older Immich servers (before /memories): GET /assets/memory-lane \u2192 [{yearsAgo, assets}]. */
    private fun parseMemoryLane(raw: String, day: LocalDate, out: MutableList<Photo>, seen: MutableSet<String>) {
        val a = JSONArray(raw)
        for (i in 0 until a.length()) {
            val m = a.optJSONObject(i) ?: continue
            val year = day.year - m.optInt("yearsAgo", 0)
            val assets = m.optJSONArray("assets") ?: continue
            for (j in 0 until assets.length()) addAsset(assets.optJSONObject(j) ?: continue, year, day, out, seen)
        }
    }

    /**
     * Not deleted, not hidden or locked (in Immich or on this dashboard), not in the private album, and (Hebrew-date mode
     * only) not archived.
     */
    private fun usable(x: JSONObject, hebrew: Boolean): Boolean {
        val id = x.optString("id")
        if (id.isBlank() || x.optBoolean("isTrashed")) return false
        if (id in hiddenIds()) return false
        if (id in privateIds) return false
        val vis = x.optString("visibility")
        if (vis == "hidden" || vis == "locked") return false
        if (hebrew && (vis == "archive" || x.optBoolean("isArchived"))) return false
        return true
    }

    private fun addAsset(x: JSONObject, memYear: Int, day: LocalDate, out: MutableList<Photo>, seen: MutableSet<String>, tag: HebTag? = null) {
        val id = x.optString("id")
        if (id.isBlank() || !seen.add(id)) return
        if (!usable(x, tag != null)) return
        val taken = x.optString("localDateTime").ifBlank { x.optString("fileCreatedAt") }
        val year = if (memYear > 0) memYear else taken.take(4).toIntOrNull() ?: day.year
        val exif = x.optJSONObject("exifInfo")
        val place = listOfNotNull(
            exif?.optString("city")?.takeIf { it.isNotBlank() && it != "null" },
            exif?.optString("country")?.takeIf { it.isNotBlank() && it != "null" },
        ).joinToString(", ")
        val video = x.optString("type") == "VIDEO"
        out += Photo(
            id, year, day, taken, video, place, tag?.d ?: 0, tag?.m ?: 0, tag?.y ?: 0, tag?.ago ?: -1,
            if (video) VideoRules.parseDuration(x.optString("duration")) else 0,
        )
    }

    private fun restore() {
        if (restored || !Prefs.ready) return
        restored = true
        loadPrivate()
        PhotoSourcePrefs.load()
        val files = PhotoSourcePrefs.config.value.source != PhotoSource.IMMICH
        // A private album whose ids were never read: the saved Immich list could hold its pictures, so it isn't shown.
        if (!files && privateUnread()) return
        try {
            val o = JSONObject(Prefs.getCache(CACHE_KEY) ?: return)
            // A list saved for another source (Immich versus a folder) isn't shown for this one.
            val savedSig = o.optString("sig")
            if (savedSig.startsWith("files|") != files) return
            // With the photo check on, a saved list that wasn't checked (or at another level) isn't shown either.
            if (ExtraPrefs.current.immichCheck && !savedSig.endsWith(checkTag())) return
            val a = o.getJSONArray("photos")
            val hidden = hiddenIds()
            val priv = privateIds
            val list = (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let { j -> try { Photo.fromJson(j) } catch (_: Exception) { null } } }
                .filterNot { it.id in hidden || it.id in priv }
            _state.value = State(
                photos = list, updatedAt = o.optLong("at"),
                forDate = o.optString("for").takeIf { it.isNotBlank() }?.let { LocalDate.parse(it) },
                week = o.optBoolean("week"), hebrew = o.optBoolean("heb"), hebWeek = o.optBoolean("hw"),
            )
        } catch (_: Exception) {
        }
    }

    private fun persist(s: State, sig: String) {
        val a = JSONArray()
        s.photos.forEach { a.put(it.toJson()) }
        Prefs.putCache(
            CACHE_KEY,
            JSONObject().put("photos", a).put("at", s.updatedAt).put("for", s.forDate?.toString() ?: "")
                .put("week", s.week).put("heb", s.hebrew).put("hw", s.hebWeek).put("sig", sig).toString()
        )
    }

    private fun savedSig(): String = try { JSONObject(Prefs.getCache(CACHE_KEY) ?: "{}").optString("sig") } catch (_: Exception) { "" }

    /**
     * Downloads the list when it is due, then (only between [NIGHT_START] and [NIGHT_END] o'clock, or when [force] is
     * set) saves the full-size pictures on the tablet. Without a due list and outside the night window this does no
     * network work at all.
     *
     * Never throws (except to cancel): it runs in the photo card's loop, where an unexpected error (working out the Hebrew
     * date, the settings store) would have closed the app.
     */
    suspend fun refresh(context: Context, force: Boolean = false) {
        try {
            refreshList(context, force)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            EventLog.log("Photos", "Photo refresh error: ${e.javaClass.simpleName}: ${e.message}")
            _state.value = _state.value.copy(loading = false)
        }
        try {
            preloadPreviews(context, anyTime = force)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            EventLog.log("Photos", "Photo preload error: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    private fun inNightWindow(): Boolean = LocalTime.now().hour in NIGHT_START..NIGHT_END

    /**
     * Changes to another source (Settings \u2192 Photos \u2192 Pictures from): the old list and every saved copy of its pictures go, and the
     * new source's list is made at once. Never throws (except to cancel).
     */
    suspend fun switchSource(context: Context) {
        try {
            withContext(Dispatchers.IO) { lock.withLock { blankList(context, "") } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            EventLog.log("Photos", "Couldn't clear the old photos: ${e.javaClass.simpleName}")
        }
        refresh(context, force = true)
    }

    /**
     * Downloads the list when it is due, otherwise only the saved list is shown (no network at all).
     * Memories mode: a new day, 6 hours old, a different server or range, or [force]. Hebrew-date
     * mode: a different Hebrew date (at midnight), different settings (including how wide the search is), 24 hours old, or [force].
     * A folder source ([PhotoSource.NETWORK], [PhotoSource.DEVICE]) is handled by [refreshFromFiles] instead.
     *
     * With a private album chosen, its picture ids are read first. If that fails and they were never read for this album,
     * every picture is taken off the dashboard (fail closed) until they can be read. If they were read before (for
     * example the album was deleted since), the saved ids keep those pictures off and [privateProblem] says why.
     *
     * With the photo check on, the new list is checked before it is shown ([checkList]); the old list stays on screen while
     * that runs, unless it wasn't checked itself (the check was just switched on), in which case it comes off at once.
     *
     * Once the new list is shown it stays: a failure afterwards (saving it, cleaning the folder, a thumbnail) is only logged.
     * Before, such a failure put the old list back on screen with an error.
     */
    private suspend fun refreshList(context: Context, force: Boolean) {
        lock.withLock {
            restore()
            PhotoSourcePrefs.load()
            if (PhotoSourcePrefs.config.value.source != PhotoSource.IMMICH) {
                refreshFromFiles(context, force)
                return
            }
            val x = ExtraPrefs.current
            val s = Prefs.current
            val base = cleanUrl(x.immichUrl)
            val hebrew = x.immichMode == 1
            val week = !hebrew && x.immichRange == 1
            val today = LocalDate.now()
            // The Hebrew date of today's daytime, so the list changes at midnight. Before, it followed the
            // dashboard's Hebrew date, which moves on at shkiah, and the pictures swapped in the evening.
            // Each earlier year's search still covers the whole Hebrew day (evening to evening), see [window].
            val target = if (hebrew) HebrewDate.partsOf(today) else null
            val album = privateAlbumNow()
            val tag = checkTag()
            // How wide the Hebrew-date search is. Part of the signature, so changing it rebuilds the list.
            HebSpanPrefs.load()
            val span = HebSpanPrefs.span.value
            val minDay = HebSpanPrefs.min.value
            val sig = (if (target != null) "$base|heb|${target.year}.${target.month}.${target.day}|${x.immichHebYears}|${x.immichHebPerYear}|${s.hebChange}" + HebSpanPrefs.tag()
                else "$base|$week") + "|p:" + (album?.id ?: "") + tag
            val cur = _state.value
            if (base.isEmpty()) return
            val key = apiKey()
            if (key == null) {
                _state.value = cur.copy(status = "Add your Immich API key in Settings \u2192 Photos.")
                return
            }
            val age = System.currentTimeMillis() - cur.updatedAt
            val due = force || privateUnread() || savedSig() != sig ||
                if (hebrew) age > HEB_REFRESH_MS else (cur.forDate != today || age > REFRESH_MS)
            if (!due) return
            if (x.immichCheck && !savedSig().endsWith(tag)) {
                // The check was just switched on (or its level changed): the pictures on screen weren't checked, so they go now.
                _state.value = State(loading = true, status = "Checking pictures\u2026")
            }
            // A scheduled refresh waits for the cameras to settle; Refresh in Settings goes now.
            if (!force) NetBudget.awaitQuiet()
            if (album != null) {
                try {
                    withContext(Dispatchers.IO) { fetchPrivateIds(base, key, album) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    EventLog.log("Photos", "Couldn't read the private album: ${e.javaClass.simpleName}" + if (albumMissing(e)) " (album gone)" else "")
                    if (privateIdsAlbum != album.id) {
                        _privateProblem.value = "Couldn't read \u201C${album.name}\u201D: " + albumError(e) + " No photos are shown until it can be read."
                        blankList(context, _privateProblem.value)
                        return
                    }
                    // Read before: the saved ids keep its pictures off, and Settings says what's wrong.
                    _privateProblem.value = if (albumMissing(e)) {
                        "\u201C${album.name}\u201D no longer exists in Immich (or this API key can't see it). The ${privateIds.size} " +
                            "pictures that were in it are still kept off the dashboard. Choose an album again, or tap Stop using it."
                    } else {
                        "Couldn't read \u201C${album.name}\u201D just now: " + albumError(e) + " Its last saved list of pictures is still kept off."
                    }
                }
                // Anything from the album that is still on screen goes now, even if the download below fails.
                dropFromList(context, privateIds)
            }
            val shown = _state.value
            _state.value = shown.copy(loading = true)
            var usedWeek = false
            val raw = try {
                withContext(Dispatchers.IO) {
                    if (target != null) {
                        val r = downloadHebrew(base, key, target, today, x.immichHebYears, x.immichHebPerYear, s, span, minDay)
                        usedWeek = r.week
                        r.photos
                    } else {
                        download(base, key, today, week)
                    }
                }
            } catch (e: CancellationException) {
                _state.value = _state.value.copy(loading = false)
                throw e
            } catch (e: Exception) {
                EventLog.log("Photos", "Immich photos failed: ${e.javaClass.simpleName}")
                val why = if (hebrew && e is HttpException && e.code == 403) NEEDS_READ else friendly(e)
                _state.value = shown.copy(loading = false, status = why + if (shown.photos.isNotEmpty()) " Showing the last saved photos." else "")
                return
            }
            val list = if (x.immichCheck && raw.isNotEmpty()) {
                _state.value = _state.value.copy(loading = true, status = "Checking pictures\u2026")
                try {
                    checkList(context, base, key, raw, x.immichCheckLevel)
                } catch (e: CancellationException) {
                    _state.value = _state.value.copy(loading = false)
                    throw e
                } catch (e: Exception) {
                    // Fail closed: nothing unchecked is shown.
                    EventLog.log("Photos", "Photo check failed: ${e.javaClass.simpleName}")
                    emptyList()
                }
            } else raw
            val next = State(photos = list, updatedAt = System.currentTimeMillis(), forDate = today, week = week, hebrew = hebrew,
                hebWeek = usedWeek, status = _privateProblem.value)
            _state.value = next
            try {
                persist(next, sig)
            } catch (e: Exception) {
                EventLog.log("Photos", "Couldn't save the photo list: ${e.javaClass.simpleName}")
            }
            EventLog.log("Photos", "Immich photos: ${list.size} for " + if (hebrew) (if (usedWeek) "the week around the Hebrew date" else "the Hebrew date") else if (week) "the last 7 days" else "today")
            try {
                withContext(Dispatchers.IO) {
                    // The previous list's pictures go now, so the folder never holds more than the current list.
                    prune(context, list)
                    // Small thumbnails for the strip in the big viewer, saved ahead of time, at the
                    // background pace and only while the video is settled.
                    list.take(MAX_PHOTOS).forEach { p ->
                        NetBudget.awaitQuiet(20_000)
                        try { fetchToDisk(context, base, key, p.id, false) } catch (e: CancellationException) { throw e } catch (_: Exception) {}
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                EventLog.log("Photos", "Saving photo thumbnails failed: ${e.javaClass.simpleName}")
            }
        }
    }

    /**
     * The daily set from a folder on a network share or on this tablet ([PhotoFiles]). Called inside [refreshList]'s lock.
     *
     * Due when: the choice or the photo check changed, the date changed (a new random set at midnight), it is 24 hours old, or
     * [force]. Then it looks at the folder (names and dates only, nothing downloaded), picks the day's pictures, reads each one's
     * date from the start of its file (paced), and shows the list. The pictures themselves are read when first needed ([fetchToDisk]),
     * so a big folder is never fetched all at once. With the photo check on, each picture of the new set is made and checked before
     * the list is shown, like Immich's.
     *
     * A folder that can't be reached keeps the last saved list on screen with a line saying why. Never throws except to cancel.
     */
    private suspend fun refreshFromFiles(context: Context, force: Boolean) {
        val x = ExtraPrefs.current
        val cfg = PhotoSourcePrefs.config.value
        val today = LocalDate.now()
        val tag = checkTag()
        val sig = "files|" + cfg.tag() + "|" + today + tag
        val cur = _state.value
        if (!PhotoFiles.configured(cfg)) {
            val why = PhotoFiles.notConfiguredText(cfg)
            if (cur.photos.isNotEmpty()) {
                withContext(Dispatchers.IO) { blankList(context, why) }
            } else {
                _state.value = cur.copy(status = why, loading = false)
            }
            return
        }
        val age = System.currentTimeMillis() - cur.updatedAt
        val due = force || savedSig() != sig || age > FILES_REFRESH_MS
        if (!due) return
        if (x.immichCheck && !savedSig().endsWith(tag)) {
            _state.value = State(loading = true, status = "Checking pictures\u2026")
        }
        // A scheduled refresh waits for the cameras to settle; Refresh in Settings goes now.
        if (!force) NetBudget.awaitQuiet()
        val shown = _state.value
        _state.value = shown.copy(loading = true)
        val found = try {
            withContext(Dispatchers.IO) { PhotoFiles.list(context, cfg) }
        } catch (e: CancellationException) {
            _state.value = _state.value.copy(loading = false)
            throw e
        } catch (e: Exception) {
            EventLog.log("Photos", "Photos from a folder failed: ${e.javaClass.simpleName}")
            val why = e.message ?: "Couldn't read that folder."
            _state.value = shown.copy(loading = false, status = why + if (shown.photos.isNotEmpty()) " Showing the last saved photos." else "")
            return
        }
        val hidden = hiddenIds()
        val candidates = found.entries.filterNot { PhotoFileRules.idFor(it.ref) in hidden }
        val seed = today.toEpochDay() * 31L + cfg.tag().hashCode()
        val chosen = PhotoFileRules.pick(candidates, cfg.count, seed) { it.ref }
        var list: List<Photo> = emptyList()
        try {
            val refs = HashMap<String, String>()
            val raw = ArrayList<Photo>(chosen.size)
            withContext(Dispatchers.IO) {
                for (e in chosen) {
                    val taken = PhotoFiles.takenOf(context, e)
                    val id = PhotoFileRules.idFor(e.ref)
                    refs[id] = e.ref
                    raw += Photo(id, taken.year, today, PhotoFileRules.takenText(taken), false, e.folder)
                    delay(20)   // a breath between pictures, so the cameras keep running smoothly
                }
            }
            PhotoFiles.rememberRefs(refs)
            val sorted = raw.sortedByDescending { it.takenAt }
            list = if (x.immichCheck && sorted.isNotEmpty()) {
                _state.value = _state.value.copy(loading = true, status = "Checking pictures\u2026")
                try {
                    checkList(context, "", "", sorted, x.immichCheckLevel)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Fail closed: nothing unchecked is shown.
                    EventLog.log("Photos", "Photo check failed: ${e.javaClass.simpleName}")
                    emptyList()
                }
            } else sorted
        } catch (e: CancellationException) {
            _state.value = _state.value.copy(loading = false)
            throw e
        }
        val note = when {
            found.entries.isEmpty() -> "No pictures were found in that folder (jpg, png and webp are read)."
            candidates.isEmpty() -> "Every picture there is hidden. Show them again in Settings \u2192 Photos."
            found.truncated -> "Only the first ${"%,d".format(PhotoFiles.scanLimit)} pictures of that folder were looked at. Choose a smaller folder for a fairer mix."
            else -> ""
        }
        val next = State(photos = list, updatedAt = System.currentTimeMillis(), forDate = today, status = note)
        _state.value = next
        try {
            persist(next, sig)
        } catch (e: Exception) {
            EventLog.log("Photos", "Couldn't save the photo list: ${e.javaClass.simpleName}")
        }
        EventLog.log("Photos", "Photos from a " + (if (cfg.source == PhotoSource.NETWORK) "network folder" else "folder on this tablet") +
            ": looked at ${found.entries.size}, showing ${list.size}" + if (found.truncated) " (stopped looking early)" else "")
        try {
            // The previous set's copies go now, so the cache never holds more than the current list.
            withContext(Dispatchers.IO) { prune(context, list) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            EventLog.log("Photos", "Cleaning the old pictures failed: ${e.javaClass.simpleName}")
        }
    }

    /**
     * Saves the full-size picture of every photo in the current list on the tablet, so the card and the viewer
     * open instantly. Runs only inside the night window unless [anyTime]; once per list; pictures that are already
     * saved are skipped, and each download waits for the cameras to settle. If the window closes before the list is
     * finished it continues the next night, and the viewer simply fetches whatever is missing when you open it.
     * For a folder source the same: each picture is read and made into its copies ([PhotoFiles.ensure]), one at a time.
     */
    suspend fun preloadPreviews(context: Context, anyTime: Boolean = false) {
        if (!anyTime && !inNightWindow()) return
        if (!preloadLock.tryLock()) return
        try {
            val photos = _state.value.photos.take(MAX_PHOTOS)
            if (photos.isEmpty()) return
            PhotoSourcePrefs.load()
            val files = PhotoSourcePrefs.config.value.source != PhotoSource.IMMICH
            val base = if (files) "" else cleanUrl(ExtraPrefs.current.immichUrl)
            val key = if (files) "" else (apiKey() ?: return)
            if (!files && base.isEmpty()) return
            val marker = _state.value.updatedAt.toString()
            if (Prefs.getCache(PRELOAD_KEY) != marker) {
                var saved = 0
                var failed = 0
                var stopped = false
                withContext(Dispatchers.IO) {
                    for (p in photos) {
                        if (!anyTime && !inNightWindow()) { stopped = true; break }
                        if (_state.value.photos.none { it.id == p.id }) continue   // hidden meanwhile, or the list changed
                        NetBudget.awaitQuiet(20_000)
                        try {
                            fetchToDisk(context, base, key, p.id, true)
                            saved++
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            failed++
                        }
                    }
                }
                if (!stopped && failed == 0) Prefs.putCache(PRELOAD_KEY, marker)
                EventLog.log("Photos", "Preloaded $saved of ${photos.size} full-size pictures" + if (failed > 0) " ($failed failed, will retry)" else if (stopped) " (stopped early)" else "")
            }
            // Videos have their own once-per-list marker and only ever run in the night window.
            if (!files) preloadVideos(context, photos, marker)
        } finally {
            preloadLock.unlock()
        }
    }

    private fun download(base: String, key: String, today: LocalDate, week: Boolean): List<Photo> {
        val days = if (week) (0L..6L).map { today.minusDays(it) } else listOf(today)
        val out = ArrayList<Photo>()
        val seen = HashSet<String>()
        // 0: ask per day with "for"; 1: server rejected the date (400), so fetch the memory list once
        // and pick the days here; 2: server too old for /memories (404), use memory-lane.
        var mode = 0
        for (d in days) {
            if (mode == 0) {
                try {
                    parseMemories(JSONArray(getText(memoriesUrl(base, d), key)), d, out, seen)
                    continue
                } catch (e: HttpException) {
                    when (e.code) {
                        400 -> {
                            EventLog.log("Photos", "Immich rejected the date filter (" + validationDetail(e).ifBlank { "400" } + "); reading the memory list instead")
                            mode = 1
                        }
                        404 -> mode = 2
                        else -> throw e
                    }
                }
            }
            if (mode == 1) break
            val raw = getText("$base/api/assets/memory-lane?day=${d.dayOfMonth}&month=${d.monthValue}", key)
            parseMemoryLane(raw, d, out, seen)
        }
        if (mode == 1) {
            out.clear()
            seen.clear()
            val all = JSONArray(getText("$base/api/memories", key))
            for (d in days) parseMemories(memoriesFor(all, d), d, out, seen)
        }
        // Today first, then newer memories before older ones.
        return out.sortedWith(compareByDescending<Photo> { it.forDate }.thenBy { it.yearsAgo }.thenBy { it.takenAt }).take(MAX_PHOTOS)
    }

    // ------------------------------------------------------------ Hebrew-date mode

    private fun isoUtc(t: LocalDateTime): String =
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'")
            .format(t.atZone(ZoneId.systemDefault()).withZoneSameInstant(ZoneOffset.UTC))

    /**
     * The span of one Hebrew day whose daytime is on the civil date [day]: from the evening before to
     * the evening of [day] (shkiah, or tzeis, as set in "Moves to the next day"), or the plain civil
     * day when that is set to midnight. Without a location it falls back to 6 PM. The windows of consecutive days join up
     * (the end of one is the start of the next), which is what lets one question cover a whole week.
     */
    private fun window(day: LocalDate, mode: HebChange, lat: Double?, lon: Double?): Pair<LocalDateTime, LocalDateTime> {
        fun edge(d: LocalDate): LocalDateTime {
            if (lat != null && lon != null) {
                val t = if (mode == HebChange.TZEIS) SunCalc.tzeis(d, lat, lon) else SunCalc.sunset(d, lat, lon)
                if (t != null) return t
            }
            return d.atTime(18, 0)
        }
        return if (mode == HebChange.MIDNIGHT) day.atStartOfDay() to day.plusDays(1).atStartOfDay()
        else edge(day.minusDays(1)) to edge(day)
    }

    /** One search for pictures taken between [from] and [to]. Only those two dates and a size are sent. */
    private fun searchWindow(base: String, key: String, from: LocalDateTime, to: LocalDateTime, size: Int): List<JSONObject> {
        val body = JSONObject().put("takenAfter", isoUtc(from)).put("takenBefore", isoUtc(to))
            .put("withExif", true).put("order", "asc").put("size", size)
        val items = JSONObject(postText("$base/api/search/metadata", key, body.toString())).optJSONObject("assets")?.optJSONArray("items")
            ?: return emptyList()
        return (0 until items.length()).mapNotNull { items.optJSONObject(it) }
    }

    /** The year of the oldest picture, so years before it are never asked about. Checked once a week; null if unknown. */
    private fun earliestYear(base: String, key: String): Int? {
        try {
            val o = JSONObject(Prefs.getCache(EARLIEST_KEY) ?: "{}")
            if (o.optString("base") == base && System.currentTimeMillis() - o.optLong("at") < EARLIEST_MS) {
                return o.optInt("y").takeIf { it > 0 }
            }
        } catch (_: Exception) {
        }
        return try {
            val body = JSONObject().put("order", "asc").put("size", 1)
            val first = JSONObject(postText("$base/api/search/metadata", key, body.toString()))
                .optJSONObject("assets")?.optJSONArray("items")?.optJSONObject(0)
            val y = (first?.optString("localDateTime")?.take(4)?.toIntOrNull()) ?: first?.optString("fileCreatedAt")?.take(4)?.toIntOrNull()
            if (y != null && y > 1900) {
                Prefs.putCache(EARLIEST_KEY, JSONObject().put("base", base).put("at", System.currentTimeMillis()).put("y", y).toString())
                y
            } else null
        } catch (_: Exception) {
            null
        }
    }

    private fun <T> sample(list: List<T>, n: Int): List<T> =
        if (n <= 0) emptyList() else if (list.size <= n) list else List(n) { i -> list[i * list.size / n] }

    /** Keeps the list within [MAX_PHOTOS] by taking a fair share from every year instead of dropping the oldest years. */
    private fun capPhotos(list: List<Photo>): List<Photo> {
        if (list.size <= MAX_PHOTOS) return list
        val byYear = list.groupBy { it.yearsAgo }
        val quota = (MAX_PHOTOS / byYear.size).coerceAtLeast(1)
        return byYear.values.flatMap { sample(it, quota) }.take(MAX_PHOTOS)
    }

    private fun count(n: Int, word: String): String = "$n " + if (n == 1) word else word + "s"

    /**
     * Pictures from the same Hebrew date in each of the last [years] Hebrew years. At most [perYear] from
     * any year, spread evenly across that day when there are more. Hidden and private-album pictures are left out
     * before sampling, so leaving one out lets another from that day take its place.
     *
     * [span] and [minDay] say how wide the search is (see [HebSpan]). The day is asked about first, one question per year, unless
     * the week is always wanted. When the day gave fewer than [minDay] pictures in all (the number that would be shown), or the
     * week is always wanted, the week around the date is asked about instead, again ONE question per year (the seven Hebrew days
     * join up), and its pictures are sorted into their days here: each is shown with its own Hebrew date. The week is used for
     * every year or for none, and the answers are held one year at a time, so the tablet and the server are never asked for more
     * than one small answer at once. Any failure ends the whole refresh (the last saved list stays and it is tried again later).
     */
    private suspend fun downloadHebrew(
        base: String, key: String, target: HebrewDate.Parts, today: LocalDate, years: Int, perYear: Int, s: AppSettings,
        span: HebSpan, minDay: Int,
    ): HebList {
        val earliest = earliestYear(base, key)
        val plan = ArrayList<HebYear>()
        for (k in 1..years) {
            val hy = target.year - k
            val month = HebrewDate.monthIn(hy, target.month)
            // 30 Cheshvan / 30 Kislev and a missing Adar I do not exist every year; those years are skipped.
            val day = HebrewDate.civilDate(hy, month, target.day) ?: continue
            if (!day.isBefore(today)) continue
            if (earliest != null && day.year < earliest) continue
            plan.add(HebYear(k, hy, month, day))
        }
        val out = ArrayList<Photo>()
        val seen = HashSet<String>()
        var dayAsked = 0
        var weekAsked = 0
        // 1. The day itself in each earlier year (skipped when the week is always wanted).
        val dayPicked = ArrayList<Pair<HebYear, List<JSONObject>>>()
        if (span != HebSpan.WEEK) {
            for (y in plan) {
                val (from, to) = window(y.day, s.hebChange, s.weatherLat, s.weatherLon)
                val found = searchWindow(base, key, from, to, HebrewWeek.DAY_SIZE).filter { usable(it, true) }
                dayAsked++
                dayPicked.add(y to sample(found, perYear))
                delay(150)   // a short pause between questions, so the server never sees a burst
            }
        }
        val dayCount = dayPicked.sumOf { it.second.size }
        val useWeek = HebrewWeek.needsWeek(span, dayCount, minDay)
        if (!useWeek) {
            for ((y, items) in dayPicked) {
                val tag = HebTag(target.day, y.month, y.hy, y.k)
                items.forEach { addAsset(it, 0, today, out, seen, tag) }
            }
        } else {
            // 2. The week around the date: one question per year, sorted into its days here.
            for (y in plan) {
                val days = HebrewWeek.days(y.day)
                val windows = days.map { window(it, s.hebChange, s.weatherLat, s.weatherLon) }
                val found = searchWindow(base, key, windows.first().first, windows.last().second, HebrewWeek.WEEK_SIZE)
                    .filter { usable(it, true) }
                weekAsked++
                val byDay = List(days.size) { ArrayList<JSONObject>() }
                for (item in found) {
                    val t = HebrewWeek.parseTaken(item.optString("localDateTime").ifBlank { item.optString("fileCreatedAt") })
                    byDay[if (t == null) HebrewWeek.HALF else HebrewWeek.bucket(t, windows)].add(item)
                }
                // Falling back: the date's own day first. Always the week: spread across all of it.
                val chosen = HebrewWeek.pick(byDay, HebrewWeek.HALF, perYear, centerFirst = span == HebSpan.FALLBACK)
                for ((i, item) in chosen) {
                    // Each picture carries the Hebrew date of the day it was really taken on.
                    val p = HebrewDate.partsOf(days[i])
                    addAsset(item, 0, today, out, seen, HebTag(p.day, p.month, p.year, (target.year - p.year).coerceAtLeast(0)))
                }
                delay(250)   // a little longer: a week's answer is bigger than a day's
            }
        }
        val asked = "asked Immich about " + count(dayAsked, "day") + if (weekAsked > 0) " and " + count(weekAsked, "week") else ""
        val why = if (useWeek && span == HebSpan.FALLBACK) " (only $dayCount for the day itself, fewer than $minDay, so the week around it was used)" else ""
        EventLog.log("Photos", "Hebrew date ${target.day}/${target.month}: $asked$why, kept ${out.size} pictures")
        return HebList(capPhotos(out).sortedWith(compareByDescending<Photo> { it.forDate }.thenBy { it.yearsAgo }.thenBy { it.takenAt }), useWeek)
    }

    /** Checks the address and key without saving anything. Returns a line to show under the fields. */
    suspend fun test(rawUrl: String, typedKey: String): String = withContext(Dispatchers.IO) {
        val base = cleanUrl(rawUrl)
        if (base.isEmpty()) return@withContext "Enter the server address."
        val key = typedKey.trim().ifEmpty { apiKey() ?: "" }
        if (key.isEmpty()) return@withContext "Enter the API key."
        try {
            val hebrew = ExtraPrefs.current.immichMode == 1
            val summary: String
            if (hebrew) {
                try {
                    searchWindow(base, key, LocalDateTime.now().minusHours(1), LocalDateTime.now(), 1)
                } catch (e: HttpException) {
                    if (e.code == 403) return@withContext "\u274C " + NEEDS_READ
                    throw e
                }
                summary = "\u2705 Connected. This key can look up photos by date."
            } else {
                val n = download(base, key, LocalDate.now(), false).size
                summary = "\u2705 Connected. Immich features $n ${if (n == 1) "photo" else "photos"} for today."
            }
            var warn = ""
            try {
                val me = JSONObject(getText("$base/api/api-keys/me", key))
                val perms = me.optJSONArray("permissions")
                val list = (0 until (perms?.length() ?: 0)).map { perms!!.optString(it) }
                if ("all" in list || list.size > 4) {
                    warn = "\n\u26A0 This key can do much more than CamDeck needs. For safety, create a key with only memory.read, asset.view, asset.read (Hebrew-date photos) and album.read (private album)."
                }
            } catch (_: Exception) {
            }
            summary + warn
        } catch (e: Exception) {
            "\u274C " + friendly(e)
        }
    }

    // ------------------------------------------------------------ pictures

    private fun dir(context: Context): File = File(context.cacheDir, "immich").apply { mkdirs() }

    private fun file(context: Context, id: String, big: Boolean): File {
        val safe = id.filter { it.isLetterOrDigit() || it == '-' }.take(64)
        return File(dir(context), safe + if (big) "_p" else "_t")
    }

    /** The saved video of [id]. Named like the pictures (id, underscore, letter) so [prune] and the hide / clear code treat it the same way. */
    private fun videoFile(context: Context, id: String): File {
        val safe = id.filter { it.isLetterOrDigit() || it == '-' }.take(64)
        return File(dir(context), safe + "_v")
    }

    /**
     * The saved picture file, made first when it isn't there. For an Immich picture it is downloaded ([base] and [key] are the
     * server's); for a folder picture ([PhotoFileRules.isFileId]) both sizes are made from the original in the folder
     * ([PhotoFiles.ensure]) and [base] and [key] are unused.
     */
    private fun fetchToDisk(context: Context, base: String, key: String, id: String, big: Boolean): File {
        val f = file(context, id, big)
        if (f.exists() && f.length() > 0) return f
        if (PhotoFileRules.isFileId(id)) {
            PhotoFiles.ensure(context, id, file(context, id, false), file(context, id, true))
            if (f.exists() && f.length() > 0) return f
            throw IOException("That picture isn't available")
        }
        val bytes = getBytes("$base/api/assets/$id/thumbnail?size=" + if (big) "preview" else "thumbnail", key, 25 * 1024 * 1024)
        // A name of its own, so the overnight preload and a picture opened at the same moment never write the same temporary file.
        val tmp = File(f.parentFile, f.name + "." + System.nanoTime() + ".tmp")
        try {
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(f)) tmp.delete()
        } catch (e: Exception) {
            // Storage full or the folder was cleared: no half-written file is left behind.
            tmp.delete()
            throw e
        }
        return f
    }

    /**
     * Deletes every saved picture that is not in [keep] right away (yesterday's list, or a list that was replaced),
     * plus old half-downloaded files. Still pictures have their own 300 MiB cap; video downloads enforce the separate video budget.
     */
    private fun prune(context: Context, keep: List<Photo>) {
        val ids = keep.map { it.id.filter { c -> c.isLetterOrDigit() || c == '-' } }.toSet()
        val files = dir(context).listFiles()?.toList() ?: return
        files.forEach { f ->
            val stale = f.name.substringBefore('_') !in ids
            val partial = f.name.endsWith(".tmp") && f.lastModified() < System.currentTimeMillis() - 3600_000L
            if (stale || partial) f.delete()
        }
        // Never evict a video just because it is larger than the still-picture cache, or delete an active temp file.
        val left = files.filter { it.exists() && (it.name.endsWith("_p") || it.name.endsWith("_t")) }
        var total = left.sumOf { it.length() }
        if (total > MAX_PICTURE_DISK) {
            for (f in left.sortedBy { it.lastModified() }) {
                if (total <= MAX_PICTURE_DISK * 3 / 4) break
                total -= f.length()
                f.delete()
            }
        }
    }

    /**
     * A picture from the current list: [big] = the preview size for the viewer and the card,
     * otherwise the small thumbnail. Saved on the tablet after the first download. Any id that
     * isn't in the current list is refused, so nothing else from the library can be shown.
     */
    suspend fun image(context: Context, id: String, big: Boolean, maxPx: Int): Bitmap? {
        if (_state.value.photos.none { it.id == id }) return null
        val mk = "$id|$big|$maxPx"
        mem.get(mk)?.let { return it }
        return withContext(Dispatchers.IO) {
            try {
                var f = file(context, id, big)
                if (!(f.exists() && f.length() > 0)) {
                    f = if (PhotoFileRules.isFileId(id)) {
                        fetchToDisk(context, "", "", id, big)
                    } else {
                        val base = cleanUrl(ExtraPrefs.current.immichUrl)
                        val key = apiKey() ?: return@withContext null
                        if (base.isEmpty()) return@withContext null
                        fetchToDisk(context, base, key, id, big)
                    }
                }
                f.setLastModified(System.currentTimeMillis())
                val b = decode(f, maxPx)
                if (b != null) mem.put(mk, b)
                b
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
    }

    /** Starts saving the next pictures of a slideshow, so the next slide appears without waiting. */
    suspend fun warm(context: Context, ids: List<String>) {
        val wanted = ids.filter { id -> _state.value.photos.any { it.id == id } }
        if (wanted.isEmpty()) return
        val base = cleanUrl(ExtraPrefs.current.immichUrl)
        val key = apiKey()
        withContext(Dispatchers.IO) {
            wanted.forEach { id ->
                NetBudget.awaitQuiet(20_000)
                try {
                    if (PhotoFileRules.isFileId(id)) fetchToDisk(context, "", "", id, true)
                    else if (key != null && base.isNotEmpty()) fetchToDisk(context, base, key, id, true)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                }
            }
        }
    }

    /**
     * The picture in [f], scaled down to about [maxPx], or null. A picture the tablet hasn't the memory for is skipped (the
     * memory cache is emptied so the next one fits) instead of closing the app: OutOfMemoryError isn't an Exception, so the
     * callers' error handling didn't catch it.
     */
    private fun decode(f: File, maxPx: Int): Bitmap? {
        return try {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.path, o)
            if (o.outWidth <= 0 || o.outHeight <= 0) {
                f.delete()   // a broken download; fetched again next time
                return null
            }
            var sample = 1
            while (o.outWidth / (sample * 2) >= maxPx && o.outHeight / (sample * 2) >= maxPx) sample *= 2
            BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })
        } catch (e: OutOfMemoryError) {
            mem.evictAll()
            EventLog.log("Photos", "Not enough memory to show a picture; skipped")
            null
        }
    }

    // ------------------------------------------------------------ videos

    /**
     * The answer to "play this video": [file] is the saved video, or null with a [note] the viewer shows instead (the picture
     * keeps showing). [retry] is true when trying again later could work (network trouble), false when this video will not be
     * saved (too big, no room, not a video).
     */
    class VideoResult(val file: File?, val note: String = "", val retry: Boolean = false)

    /** The server answered, but this video can't be kept. [remember] = the answer will be the same next time, so it is kept for the session. */
    private class VideoRefused(val note: String, val remember: Boolean) : IOException(note)

    /** One video download at a time, so the overnight preload and a video opened in the viewer never write the same file or double the traffic. */
    private val videoLock = Mutex()

    /** Videos that were refused or couldn't be played this session (id to the reason shown), so a second tap doesn't ask the server again. */
    private val videoNotes = ConcurrentHashMap<String, String>()

    /** Its own pace for a video someone is waiting for in the viewer: faster than the background pace, and a separate bucket so it never delays music. */
    private val viewerLimiter by lazy { NetBudget.Limiter(normal = 640L * 1024, struggling = 64L * 1024, label = "A video") }

    private fun videoBytesOnDisk(context: Context): Long =
        dir(context).listFiles()?.filter { it.name.endsWith("_v") }?.sumOf { it.length() } ?: 0L

    /** The saved video of [id] when it is in the current list and already on the tablet, else null. Only a file check; call it off the main thread. */
    fun savedVideo(context: Context, id: String): File? {
        if (_state.value.photos.none { it.id == id && it.isVideo }) return null
        val f = videoFile(context, id)
        return if (f.isFile && f.length() > 0) f else null
    }

    /** What is already known about why [id] won't play here, or "". */
    fun videoNote(id: String): String = videoNotes[id].orEmpty()

    /** The player couldn't play [id] (for example a format this tablet can't decode): remembered so the viewer shows the picture and says why. */
    fun noteVideoProblem(id: String, note: String) {
        if (id.isNotBlank()) videoNotes[id] = note
    }

    /**
     * The saved video of [id], downloaded first when it isn't on the tablet. Only a video from the current list is ever asked for
     * (like [image]), and only a short, small one is kept ([VideoRules]). Never throws except to cancel; [onProgress] gets the bytes
     * written and the announced size (0 when the server didn't announce one), from a background thread. [background] = the overnight
     * preload, which uses the slow shared pace; a person waiting in the viewer gets a faster one.
     */
    suspend fun ensureVideo(context: Context, id: String, background: Boolean = false, onProgress: (Long, Long) -> Unit = { _, _ -> }): VideoResult {
        val photo = _state.value.photos.firstOrNull { it.id == id && it.isVideo } ?: return VideoResult(null, VIDEO_GONE)
        if (PhotoFileRules.isFileId(id)) return VideoResult(null, VIDEO_NOT_HERE)
        if (!VideoRules.lengthOk(photo.durSec)) return VideoResult(null, videoTooLong())
        videoNotes[id]?.let { return VideoResult(null, it) }
        val base = cleanUrl(ExtraPrefs.current.immichUrl)
        val key = apiKey()
        if (key == null || base.isEmpty()) return VideoResult(null, VIDEO_NO_SERVER, retry = true)
        return try {
            videoLock.withLock {
                withContext(Dispatchers.IO) {
                    savedVideo(context, id)?.let { return@withContext VideoResult(it) }
                    VideoResult(downloadVideo(context, base, key, id, if (background) NetBudget.bulk else viewerLimiter, onProgress))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: VideoRefused) {
            if (e.remember) videoNotes[id] = e.note
            if (!background) EventLog.log("Photos", "A video wasn't saved: " + e.note.take(120))
            VideoResult(null, e.note)
        } catch (e: Exception) {
            val note = videoProblem(e)
            if (!background) EventLog.log("Photos", "A video couldn't be downloaded: " + note.take(120))
            VideoResult(null, note, retry = true)
        }
    }

    fun videoTooLong(): String = "This video is longer than ${VideoRules.MAX_SECONDS} seconds, so only its picture is shown."

    private fun videoProblem(e: Exception): String = when {
        e is HttpException && e.code == 403 -> "Immich wouldn't send this video (the API key needs the asset.view permission)."
        e is HttpException && e.code == 404 -> "Immich has no playable copy of this video."
        else -> friendly(e)
    }

    /**
     * Streams the video to a temporary file in pieces (never the whole video in memory), checks the size announced by the server
     * before reading and the bytes written while reading, and renames the file into place only when every byte arrived. Runs on
     * a background thread with [videoLock] held. Any failure leaves no partial file behind.
     */
    private suspend fun downloadVideo(context: Context, base: String, key: String, id: String, limiter: NetBudget.Limiter, onProgress: (Long, Long) -> Unit): File {
        val f = videoFile(context, id)
        val tmp = File(f.parentFile, f.name + "." + System.nanoTime() + ".tmp")
        val c = open("$base/api/assets/$id/video/playback", key, 30_000)
        try {
            val code = c.responseCode
            if (code !in 200..299) throw HttpException(code, "", "")
            if (!VideoRules.looksLikeVideo(c.contentType)) throw VideoRefused(VIDEO_NOT_VIDEO, true)
            val announced = c.contentLengthLong
            val used = videoBytesOnDisk(context)
            refuseIfOver(announced, used)
            if (!VideoRules.fitsFreeSpace(announced, f.parentFile?.usableSpace ?: 0L)) {
                throw VideoRefused(VIDEO_LOW_DISK, false)
            }
            var written = 0L
            c.inputStream.use { input ->
                FileOutputStream(tmp).use { out ->
                    val buf = ByteArray(NetBudget.CHUNK)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        limiter.acquireBlocking(buf.size)
                        val n = input.read(buf)
                        if (n < 0) break
                        refuseIfOver(written + n, used)
                        if (!VideoRules.fitsFreeSpace(n.toLong(), f.parentFile?.usableSpace ?: 0L)) {
                            throw VideoRefused(VIDEO_LOW_DISK, false)
                        }
                        out.write(buf, 0, n)
                        written += n
                        onProgress(written, announced)
                    }
                }
            }
            if (written <= 0L) throw IOException("The server sent an empty video")
            if (announced > 0 && written != announced) throw IOException("The video download was cut short")
            // Hidden, or the list changed, while it downloaded: nothing is kept.
            if (_state.value.photos.none { it.id == id }) throw VideoRefused(VIDEO_GONE, false)
            if (!tmp.renameTo(f)) throw IOException("The video couldn't be saved on the tablet")
            return f
        } finally {
            c.disconnect()
            if (tmp.exists()) tmp.delete()
        }
    }

    private fun refuseIfOver(size: Long, used: Long) {
        when (VideoRules.verdict(size, used)) {
            VideoRules.Verdict.TOO_BIG -> throw VideoRefused(VIDEO_TOO_BIG, true)
            VideoRules.Verdict.NO_ROOM -> throw VideoRefused(VIDEO_NO_ROOM, false)
            VideoRules.Verdict.OK -> {}
        }
    }

    /**
     * Saves the short videos of the current list on the tablet, one at a time, behind [NetBudget.awaitQuiet] and at the slow
     * background pace. Only inside the night window (a forced refresh doesn't start it), once per list (own marker), after the
     * pictures. A video that is too big or has no room is left as its picture and doesn't count as a failure; a network failure
     * is tried again on the next tick.
     */
    private suspend fun preloadVideos(context: Context, photos: List<Photo>, marker: String) {
        if (!inNightWindow()) return
        val policyMarker = VideoRules.preloadMarker(marker)
        if (Prefs.getCache(PRELOAD_VIDEO_KEY) == policyMarker) return
        val wanted = photos.filter { it.isVideo && VideoRules.lengthOk(it.durSec) && !PhotoFileRules.isFileId(it.id) }
        if (wanted.isEmpty()) {
            Prefs.putCache(PRELOAD_VIDEO_KEY, policyMarker)
            return
        }
        var saved = 0
        var skipped = 0
        var failed = 0
        var stopped = false
        for (p in wanted) {
            if (!inNightWindow()) { stopped = true; break }
            if (_state.value.photos.none { it.id == p.id }) continue   // hidden meanwhile, or the list changed
            if (savedVideo(context, p.id) != null) { saved++; continue }
            NetBudget.awaitQuiet(20_000)
            val r = ensureVideo(context, p.id, background = true)
            when {
                r.file != null -> saved++
                r.retry -> failed++
                else -> skipped++
            }
        }
        if (!stopped && failed == 0) Prefs.putCache(PRELOAD_VIDEO_KEY, policyMarker)
        EventLog.log(
            "Photos",
            "Videos: $saved of ${wanted.size} saved on the tablet" + (if (skipped > 0) ", $skipped left as pictures (too big or no room)" else "") +
                (if (failed > 0) ", $failed failed, will retry" else if (stopped) " (stopped early)" else "")
        )
    }

    fun clearPictures(context: Context) {
        mem.evictAll()
        videoNotes.clear()
        Prefs.removeCache(PRELOAD_KEY)
        Prefs.removeCache(PRELOAD_VIDEO_KEY)
        dir(context).listFiles()?.forEach { it.delete() }
    }
}
