package app.camdeck.music

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.MediaStore
import app.camdeck.data.Prefs
import app.camdeck.music.ZemerNasPlan.LocalSong
import app.camdeck.music.ZemerNasSchedule.Outcome
import app.camdeck.rip.RipDest
import app.camdeck.rip.RipNas
import app.camdeck.rip.RipPrefs
import app.camdeck.util.EventLog
import app.camdeck.util.NetBudget
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.smbj.share.DiskShare
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.time.LocalDateTime
import java.util.EnumSet
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

internal data class SwapProbePaths(val oldPath: String, val newPath: String)

internal fun unusedSwapProbePaths(
    folder: String,
    exists: (String) -> Boolean,
    nextToken: () -> String = { UUID.randomUUID().toString() },
): SwapProbePaths {
    repeat(8) {
        val token = nextToken()
        val oldPath = RipNas.join(folder, ".camdeck-swap-test-$token-old")
        val newPath = RipNas.join(folder, ".camdeck-swap-test-$token-new")
        if (listOf(oldPath, newPath, "$oldPath.part", "$newPath.part").none(exists)) {
            return SwapProbePaths(oldPath, newPath)
        }
    }
    throw IOException("Couldn't find unused names for the file replacement test.")
}

/** Settings → Music → Zemer downloads to the NAS. Everything off by default. Saved in the small cache store. */
data class ZemerNasConfig(
    val on: Boolean = false,
    /** Folder under the write share's folder (Settings → Rip CDs, or the login on this card) that gets Artist\Album folders. */
    val folder: String = "Zemer",
    /** Offer to remove songs from the tablet once their NAS copy has been checked. Android asks to confirm every time. */
    val deleteAfter: Boolean = false,
    /** Turn each song into an MP3 (tags and cover inside) on the way to the NAS ([Mp3Convert]). Off: the Ogg file is copied as it is. */
    val mp3: Boolean = false,
    /** Recopy as MP3 is under way ([ZemerNasCopy.recopyAsMp3]): songs on the NAS as their Ogg file are made into MP3s too. Off when done. */
    val recopy: Boolean = false,
    /** With [recopy]: each old Ogg copy is removed from the NAS once its MP3 there has been checked. */
    val dropOld: Boolean = false,
    /**
     * Quick check for MP3s: an MP3 is not read back from the NAS after it is written (the server's size and the bytes sent are still
     * checked). Halves the Wi-Fi use of each MP3. Those songs are never offered for removal from the tablet and their old Ogg copies
     * are kept. Off by default.
     */
    val quickCheck: Boolean = false,
    /**
     * With [mp3] on: copy the original Ogg file of a song that can't be made into an MP3. Off (the default, Dec 16): such a song is not
     * copied; it stays on the tablet, the card says how many wait, and it is tried again (Try them again, or after the app restarts).
     * Before, it was always copied as Ogg, so a few songs that failed to convert ended up on the NAS as Ogg next to the MP3s.
     */
    val oggFallback: Boolean = false,
) {
    fun toJson(): String = JSONObject().put("on", on).put("folder", folder).put("del", deleteAfter).put("mp3", mp3)
        .put("re", recopy).put("drop", dropOld).put("quick", quickCheck).put("ogg", oggFallback).toString()

    companion object {
        fun fromJson(t: String?): ZemerNasConfig = try {
            if (t.isNullOrBlank()) ZemerNasConfig() else JSONObject(t).let {
                ZemerNasConfig(
                    it.optBoolean("on", false), it.optString("folder", "Zemer").ifBlank { "Zemer" }, it.optBoolean("del", false),
                    it.optBoolean("mp3", false), it.optBoolean("re", false), it.optBoolean("drop", false), it.optBoolean("quick", false),
                    it.optBoolean("ogg", false),
                )
            }
        } catch (_: Exception) {
            ZemerNasConfig()
        }
    }
}

/**
 * Copies the songs Zemer has downloaded on this tablet (its `Music/Zemer` folder, Android's shared music storage) to the NAS, as
 * `<folder>\<album artist>\<album>\NN Title.ext` with a `cover.jpg` in each album folder ([ZemerNasPlan]). MediaStore rows whose files
 * can no longer be opened are skipped. Off until switched on.
 *
 * Safe by design:
 *  - every file is written by [RipNas.write] (a `.part` file, the server's size checked, then renamed), then read back from the NAS
 *    and compared byte for byte (SHA-256) with the tablet's file; only a match is recorded as checked ([ZemerNasPlan.Ledger]).
 *    Quick check (MP3s only, off by default) skips the read-back; see [ZemerNasConfig.quickCheck];
 *  - a file already on the NAS under that name is compared, never overwritten: the same file is adopted, a different one gets "(2)";
 *  - one file at a time, paced by [NetBudget.bulk] like the CD ripper, so the cameras keep their Wi-Fi; nothing runs during
 *    Shabbos / Yom Tov; switching it off stops the copy at the next piece;
 *  - only one copy runs at a time ([runLock]): before, Copy now and the automatic run could both copy the same song at once, and the
 *    one that failed deleted the other's half-written file;
 *  - the copy has an NAS connection of its own ([RipNas.connect]); if it drops anyway (the NAS restarted, Wi-Fi blinked), it connects
 *    again and retries that song, up to [MAX_RECONNECTS] times a run. Before, one dropped connection failed every song left in a second
 *    (Dec 15 log: 456 "DiskShare has already been closed");
 *  - connecting again is itself tried a few times, a little apart ([connectAgain], review pass 9). Before, one failed attempt ended the
 *    whole run ("Couldn't reach the NAS") and the rest waited about an hour, even though the NAS was back seconds later. A failure of
 *    the cover check at the end no longer turns a run that copied songs into a failed one either;
 *  - a run that keeps failing stops early ([ZemerNasRun.Streak]): after 3 failures in a row with nothing copied yet, or 5 after some
 *    songs went through; the rest is left for the next run. Only failures to copy count: a song of Recopy as MP3 that can't be made
 *    into an MP3 is passed over (its Ogg copy on the NAS is fine) and the run goes on;
 *  - every error is caught and shown on the card; a failed file is retried on a later run; the app is never brought down;
 *  - nothing is deleted by this job, with one exception the user has to ask for: Recopy as MP3 with "Remove Ogg" takes a song's old
 *    Ogg copy off the NAS once its MP3 there was read back and matched, and only when that Ogg is still exactly the file that was
 *    copied ([removeOldCopy]). Removing songs from the tablet is a separate step ([deletable]) that only offers songs whose NAS copy
 *    was read back, is unchanged on the tablet, and is still on the NAS at the right size, and Android itself asks to confirm.
 *
 * Album artists (Dec 16): most of Zemer's files have none, so an album with a guest song was split into two folders. They are filled in
 * from the album's other songs before anything is planned ([ZemerNasTags]); this changes where new copies go, never files already copied.
 * Recopy as MP3 puts each MP3 next to the Ogg it replaces ([ZemerNasPlan.inOldFolders]), so an album already on the NAS stays where it is.
 *
 * Zemer's folders (Dec 16): the list of songs says which artist and album folder Zemer saved each one in (`Music/Zemer/<artist>/<album>/`,
 * [localSongs]), and a song whose tags have no artist (it used to be filed under "Unknown artist") or no album is filed by those folders
 * instead ([ZemerNasTags]). Tags that are there always win.
 *
 * Recheck (Dec 16): the ledger is what says a song is "on the NAS"; nothing asks the NAS again, so files removed from it by hand (the Ogg
 * files, an album folder) still counted as copied and were never copied again. [recheckNas] asks the NAS about every copied song and
 * forgets the ones whose file is gone ([ZemerNasRecheck]), so the next copy sends them again. Files that are there are never touched.
 *
 * Covers (Dec 15): Zemer's Ogg downloads carry no picture, so the cover comes from [ZemerCovers] (inside a song, else the one Zemer shows
 * for the album, else a saved copy of it). Every run looks at every album folder it has copied to, not only those that got songs in that
 * run, and writes a missing `cover.jpg`; a failure is logged (once per album) instead of being swallowed, and tried again on a later run.
 * When nothing is left to copy, the check runs at most every [SWEEP_EVERY_MS] (Copy now always does it). An album folder that is no longer
 * on the NAS (moved or removed by hand after its songs were copied) is skipped quietly and counted: one line says how many, not an error
 * for each every run ([sweepCovers]); Check the NAS for missing songs and then Copy now put them back.
 *
 * Covers inside MP3s (Dec 16): an MP3 made while no picture could be found for its album has none inside it, and nothing went back to
 * it when one turned up later (only the folder's `cover.jpg` was written). [addMissingCovers] does that, only when asked: for each MP3
 * CamDeck made whose tag has no picture and whose album now has one, it writes a copy with the picture added ([Id3Scan]), reads that copy
 * back from the NAS, compares its audio with the original's byte for byte, and only then swaps it in for the original in one step (a
 * rename that replaces). Anything that doesn't match, or a tag that isn't exactly the one CamDeck writes, is left alone.
 * Before it touches a song it proves, with two tiny files of its own in one of the album folders, that this NAS lets a rename replace a
 * file ([swapProbe]); if not, it stops with that said and nothing is changed. And like the copy it gives up after a few failures in a row
 * ([ZemerNasRun.Streak]) instead of writing a full copy of every song just to find the swap refused each time.
 *
 * MP3 (optional, off by default): with "Convert to MP3" on, each Ogg song is decoded, made into a 256 kbps MP3 with its title, artists,
 * album artist, album, track number and cover inside ([Mp3Convert], [Id3Tag]) and that file is what goes to the NAS, as `NN Title.mp3`.
 * A song that can't be converted is NOT copied as Ogg (Dec 16, [ZemerNasConfig.oggFallback] off by default): it waits on the tablet, the
 * card says how many, and it is tried again after Try them again or when the app restarts ([mp3Failed]). Turn Copy the Ogg instead on to get
 * the old behaviour, where such a song's original Ogg is copied. When the encoder library itself is missing on this tablet
 * ([Mp3Convert.problem]) MP3 can't be used at all, so the originals are copied as before and the card says why. A song that is already an
 * MP3 is copied as it is. The MP3 is made in the app's cache folder, at background priority, and deleted as soon as it is on the NAS.
 * Why MP3 isn't used is shown on the card ([Status.mp3Note]).
 *
 * The MP3 of a song is made before the NAS is used for it ([makeMp3]), and a connection that closed in the meantime is replaced before
 * the upload without counting as a dropped connection (Dec 16 log: the connection sat unused while each MP3 was made and was closed).
 * While one song is sent and checked, the MP3 of the next one is already being made ([Ahead]): the encoder uses the processor and the
 * upload uses the Wi-Fi, so they overlap. There is still only one encoder at a time (the library has one): the next one is only
 * started once the MP3 before it is finished, and one that is no longer wanted is told to stop and waited for before anything else.
 * The card shows how far the copy is and roughly how long is left ([ZemerNasRun.etaText]); the log says how long the first songs took
 * to make and to send, and the totals at the end.
 *
 * Recopy as MP3 (Dec 16): songs copied before Convert to MP3 was on are on the NAS as Ogg, and the ledger says they are done, so turning
 * MP3 on alone never touched them. [recopyAsMp3] marks them to be done again: every song still on the tablet whose checked NAS copy is
 * its Ogg file ([ZemerNasPlan.Ledger.copiedAsOriginal]) is made into an MP3 and copied next to it, and the ledger then points at the
 * MP3. Only an MP3 counts for these songs: if one can't be converted, its Ogg copy stays as it is and the ledger is not changed. It goes
 * on over later runs until none is left, then switches itself off. Songs go album by album, so each album is finished before the next.
 *
 * In the background: it runs inside CamDeck's own process, which the keep-alive service keeps running, so it goes on with the screen
 * off. A run holds a partial wake lock ([WAKE_MS] at most) so the processor doesn't go to sleep in the middle of it. After an update or
 * a reboot Android starts CamDeck again (BootReceiver, MY_PACKAGE_REPLACED), the app starts this loop, and the first look is a few
 * minutes later. Each song is recorded as soon as it is checked, so a copy cut off by an update carries on with the next song; a
 * half-written `.part` file is simply written again.
 *
 * How often ([ZemerNasSchedule]): every 6 hours once everything is copied (one look at the tablet's music list, no NAS connection).
 * While songs are waiting it looks sooner: hourly during Shabbos (clock only) and after a run that made progress, and 2, 4, then 6
 * hours after runs that copied nothing (NAS off, or every file refused). Copy now runs at once.
 */
object ZemerNasCopy {
    private const val TAG = "ZemerNAS"
    private const val CFG = "zemer_nas"
    private const val LEDGER = "zemer_nas_ledger"
    private const val FIRST_MS = 5 * 60_000L
    private const val BUF = 64 * 1024
    /** How often one run connects again after the NAS connection dropped in the middle of a song. */
    private const val MAX_RECONNECTS = 3
    /** Waits before each try of [connectAgain]: at once, then after 5 and 20 seconds. */
    private val RECONNECT_WAIT_MS = longArrayOf(0L, 5_000L, 20_000L)
    /** Most album folders one run looks for a missing cover in (each may need a picture fetched). */
    private const val MAX_COVER_TRIES = 60
    /** When nothing is left to copy, albums without a cover are looked at again at most this often. */
    private const val SWEEP_EVERY_MS = 20 * 3600_000L
    /** An album folder that no picture could be found for is not looked at again for this long (Copy now ignores it). */
    private const val COVER_RETRY_MS = 12 * 3600_000L
    /** Where the MP3 being made waits (the app's cache folder; emptied at the start of each MP3 run). */
    private const val TMP_DIR = "zemer_mp3"
    /** Size of the cover picture saved inside an MP3. */
    private const val EMBED_PX = 800
    /** Longest a run keeps the processor awake; Android lets go of the lock by itself after this even if the run is still going. */
    private const val WAKE_MS = 6 * 3600_000L
    /** How many songs of a run get a line in the log saying how long they took to make and to send. */
    private const val TIMED_SONGS = 5

    /** A song of Recopy as MP3 that couldn't be made into an MP3: its Ogg copy on the NAS stays. Not a failure of the copy. */
    private class SongSkipped(message: String) : IOException(message)

    /** The MP3 of the song at [index] of the plan, being made while the song before it is sent. [stop] tells it to give up. */
    private class Ahead(val index: Int, val stop: AtomicBoolean, val job: Deferred<File?>)

    data class Status(
        val running: Boolean = false,
        val text: String = "",
        /** Songs whose NAS copy is checked ([ZemerNasPlan.Ledger.onNas]). */
        val copied: Int = 0,
        /** Songs Zemer has on the tablet right now. */
        val onTablet: Int = 0,
        val lastRun: Long = 0L,
        /** Why Convert to MP3 isn't being used, for the card (Diagnostics alone was easy to miss). Empty when it works or nobody asked. */
        val mp3Note: String = "",
        /** Songs still on the tablet that are on the NAS as their Ogg file: what Recopy as MP3 would redo. */
        val ogg: Int = 0,
        /** Songs whose NAS copy was read back and matched, so they may be removed from the tablet ([ZemerNasPlan.Ledger.mayDelete]). */
        val deletable: Int = 0,
        /** Songs held back because no MP3 could be made of them (Convert to MP3 on, Copy the Ogg instead off). They stay on the tablet. */
        val noMp3: Int = 0,
    )

    private val handler = CoroutineExceptionHandler { _, e -> EventLog.log(TAG, "Unexpected error: " + e.javaClass.simpleName) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + handler)
    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status
    private val _config = MutableStateFlow(ZemerNasConfig())
    val config: StateFlow<ZemerNasConfig> = _config
    @Volatile private var loaded = false
    @Volatile private var job: Job? = null
    @Volatile private var loop: Job? = null
    private val lock = Any()
    /** One copy at a time, whether it was started by the loop or by Copy now. [recheckNas] and [addMissingCovers] hold it too. */
    private val runLock = Mutex()
    /** When the cover check last ran with nothing to copy. */
    @Volatile private var lastSweepAt = 0L
    /** Album folders no picture was found for, and when it was looked for (kept until the app restarts). Used only while [runLock] is held. */
    private val noCoverAt = HashMap<String, Long>()
    /** How many album folders missing from the NAS the cover check last said so about, so the same line isn't repeated every run. */
    @Volatile private var lastGoneLogged = 0
    /** Set when the MP3 encoder itself failed during a run: the rest of that run copies the originals and doesn't try again. */
    @Volatile private var encoderDown = false
    /** How many "MP3 made" lines this run has logged (only the first few, so the log isn't flooded). One MP3 is made at a time. */
    @Volatile private var convertedLogged = 0
    /** Album folders known to have a cover on the NAS, so later runs don't ask the NAS again. Used only while [runLock] is held. */
    private val hasCover = HashSet<String>()
    /** Songs that couldn't be made into an MP3 (the song itself, not the encoder): skipped until the app restarts or Try them again. */
    private val mp3Failed: MutableSet<Long> = ConcurrentHashMap.newKeySet<Long>()

    fun load() {
        if (loaded || !Prefs.ready) return
        synchronized(lock) {
            if (loaded) return
            loaded = true
            _config.value = ZemerNasConfig.fromJson(try { Prefs.getCache(CFG) } catch (_: Exception) { null })
        }
    }

    fun update(change: (ZemerNasConfig) -> ZemerNasConfig) {
        load()
        val next = change(_config.value)
        _config.value = next
        try { Prefs.putCache(CFG, next.toJson()) } catch (_: Exception) {}
    }

    /** Starts the background copy (does nothing while switched off). Safe to call more than once. */
    fun start(context: Context) {
        val app = context.applicationContext
        synchronized(lock) {
            if (loop?.isActive == true) return
            loop = scope.launch {
                delay(FIRST_MS)
                var streak = 0
                while (isActive) {
                    var outcome = Outcome(left = 0)
                    try {
                        load()
                        if (_config.value.on) outcome = runLock.withLock { runOnce(app, "automatic") }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        EventLog.log(TAG, "Copy failed: " + e.javaClass.simpleName)
                        outcome = Outcome(left = 1)
                    }
                    streak = ZemerNasSchedule.nextStreak(outcome, streak)
                    delay(ZemerNasSchedule.nextDelay(outcome, streak))
                }
            }
        }
    }

    /** Copy now. Returns the job, or null when a copy is already running. */
    fun runNow(context: Context): Job? {
        val app = context.applicationContext
        synchronized(lock) {
            if (job?.isActive == true || runLock.isLocked) return null
            val j = scope.launch { runLock.withLock { runOnce(app, "Copy now") } }
            job = j
            return j
        }
    }

    /**
     * Try them again: the songs that couldn't be made into an MP3 (and so wait on the tablet) are forgotten as failures and a copy starts
     * now, so each is tried once more. Returns the copy's job, or null when one is already running (then nothing is changed).
     * The list is cleared before the copy starts, so the run can't read it first; if another copy slips in between, it just gets the
     * songs a little early, which is what was asked for.
     */
    fun retryMp3(context: Context): Job? {
        synchronized(lock) { if (job?.isActive == true || runLock.isLocked) return null }
        mp3Failed.clear()
        EventLog.log(TAG, "Trying the songs that couldn't be made into an MP3 again")
        return runNow(context)
    }

    /**
     * Recopy as MP3: every song still on the tablet that is on the NAS as its Ogg file is made into an MP3 and copied next to it.
     * With [dropOld] each old Ogg copy is then removed from the NAS once its MP3 there is checked; without it both stay.
     * Turns Convert to MP3 on, and starts a copy now unless one is running (then the next run picks it up). Returns that job or null.
     */
    fun recopyAsMp3(context: Context, dropOld: Boolean): Job? {
        update { it.copy(mp3 = true, recopy = true, dropOld = dropOld) }
        mp3Failed.clear()
        EventLog.log(TAG, "Recopy as MP3 asked for (old Ogg files " + (if (dropOld) "removed once each MP3 is checked" else "kept") + ")")
        return runNow(context)
    }

    /** Stops Recopy as MP3: songs already redone stay MP3, the rest stay Ogg. */
    fun stopRecopy() {
        update { it.copy(recopy = false) }
        EventLog.log(TAG, "Recopy as MP3 stopped")
    }

    /** True when a song that can't be made into an MP3 is held back instead of being copied as Ogg: MP3 on and the Ogg fallback off. */
    private fun mp3Only(cfg: ZemerNasConfig): Boolean = cfg.mp3 && !cfg.oggFallback

    /** How many of [songs] are held back right now: they need an MP3, couldn't get one this time, and aren't on the NAS. */
    private fun heldBack(songs: List<LocalSong>, l: ZemerNasPlan.Ledger): Int =
        songs.count { ZemerNasPlan.needsMp3(it) && it.id in mp3Failed && !l.isCopied(it) }

    /**
     * Check the NAS for missing songs: asks the NAS about the file of every song the ledger says is copied ([ZemerNasRecheck]), and
     * forgets the ones whose file is gone, so the next copy sends them again. Files that are there are never touched, and nothing is
     * written to the NAS. Returns what to tell the person. Waits for nothing: when a copy is running it says so and does nothing, because
     * the copy is saving to the same ledger. Also lets the cover check look again at every album folder (a folder removed from the NAS
     * is looked at again when it comes back), so covers are rewritten with the songs.
     *
     * Only the ledger changes (and only when something was found missing); if the NAS can't be reached, nothing changes at all.
     * Never throws (except for a cancelled coroutine). Never call on the main thread.
     */
    suspend fun recheckNas(context: Context): String = withContext(Dispatchers.IO) {
        load()
        if (!runLock.tryLock()) return@withContext "A copy is running right now. Try again when it has finished."
        try {
            val dest = RipPrefs.current()
            if (!dest.ready) return@withContext "Set the NAS login first."
            val pw = RipPrefs.password() ?: return@withContext "The saved NAS password can't be read. Type it again on this card."
            try {
                val songs = localSongs(context)
                val l = ledger()
                val result = try {
                    RipNas.connect(dest, pw).use { link ->
                        ZemerNasRecheck.check(l, songs) { path ->
                            if (RipNas.exists(link.disk, path)) RipNas.sizeOf(link.disk, path) else null
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    return@withContext "Couldn't reach the NAS: " + RipNas.friendly(e)
                }
                if (result.missing.isNotEmpty()) {
                    for (id in result.missing) l.remove(id)
                    saveLedger(l)
                    // Folders that were removed come back with the songs: look for their covers again.
                    hasCover.clear()
                    noCoverAt.clear()
                    lastSweepAt = 0L
                    lastGoneLogged = 0
                }
                val text = ZemerNasRecheck.message(result, result.stoppedBy?.let { RipNas.friendly(it) })
                EventLog.log(TAG, "NAS recheck: $text")
                refreshNow(context)
                set(text)
                text
            } finally {
                pw.fill('\u0000')
            }
        } finally {
            runLock.unlock()
        }
    }

    private enum class RetagKind { ADDED, HAS, UNKNOWN, GONE, FAILED }

    private class RetagResult(val kind: RetagKind, val size: Long = 0L)

    /**
     * Add covers to MP3s that have none (asked for by a button, never automatic). For every MP3 CamDeck made from an Ogg song (a song that
     * was an MP3 already is never touched): if its tag is exactly the plain one [Id3Tag] writes, has no picture, and a cover for its album has
     * been found since ([coverBytes]), a copy with the picture added is written next to it ([retagOne]), read back from the NAS, and swapped in
     * for the original only when its audio is the original's audio byte for byte. The ledger then has the new size.
     *
     * Before the first song, [swapProbe] proves with two tiny files of its own that this NAS lets a rename replace a file; if it doesn't,
     * nothing is touched and the answer says why. While it runs, [ZemerNasRun.Streak] stops it after a few failures in a row (3 before the
     * first success, 5 after), so a NAS that refuses the swap costs a few songs' worth of Wi-Fi, not all of them.
     *
     * Everything else is left alone and counted: an MP3 that has a picture, a tag of another kind, an album with no picture yet, a file
     * that isn't on the NAS. Like the copy it stops for Shabbos / Yom Tov, and it waits for nothing: with a copy running it says so and does
     * nothing, since both save the same ledger. Reads each MP3's first few hundred bytes to look; only an MP3 that needs a cover is read
     * and written whole. Never throws (except for a cancelled coroutine). Never call on the main thread.
     */
    suspend fun addMissingCovers(context: Context): String = withContext(Dispatchers.IO) {
        load()
        if (!runLock.tryLock()) return@withContext "A copy is running right now. Try again when it has finished."
        try {
            if (shabbos()) return@withContext "Not during Shabbos / Yom Tov. Try again after it."
            val dest = RipPrefs.current()
            if (!dest.ready) return@withContext "Set the NAS login first."
            val pw = RipPrefs.password() ?: return@withContext "The saved NAS password can't be read. Type it again on this card."
            try {
                val songs = ZemerNasTags.fillAlbumArtists(localSongs(context))
                val l = ledger()
                // Only the MP3s CamDeck made (their song on the tablet isn't an MP3, its copy on the NAS is).
                val candidates = songs.filter { s ->
                    l.onNas(s) && ZemerNasPlan.needsMp3(s) && l.entries[s.id]?.path?.endsWith(".mp3", ignoreCase = true) == true
                }
                if (candidates.isEmpty()) return@withContext Id3Scan.message(Id3Scan.Tally(total = 0))
                val index = CoverIndex.ofZemerLibrary()
                val byFolder = candidates.groupBy { l.entries[it.id]?.path?.substringBeforeLast('\\', "").orEmpty() }
                val tally = Id3Scan.Tally(total = candidates.size)
                val stop = { shabbos() }
                var swapProblem: String? = null
                EventLog.log(TAG, "Adding covers to MP3s: looking at ${candidates.size} MP3(s) in ${byFolder.size} album folder(s)")
                try {
                    RipNas.connect(dest, pw).use { link ->
                        // Prove the NAS lets a rename replace a file before a single song is touched.
                        val probeFolder = byFolder.keys.firstOrNull { it.isNotEmpty() }
                        if (probeFolder != null) swapProblem = swapProbe(link.disk, probeFolder, stop)
                        if (swapProblem != null) return@use
                        val streak = ZemerNasRun.Streak()
                        var giveUp = false
                        for ((_, list) in byFolder) {
                            if (stop()) { tally.stopped = true; break }
                            // The album's picture, asked for once. None yet: nothing is opened on the NAS for these songs.
                            val cover = coverBytes(context, list, index)
                            if (cover == null) {
                                tally.noPicture += list.size
                                continue
                            }
                            for (s in list) {
                                if (stop()) { tally.stopped = true; break }
                                val e = l.entries[s.id] ?: continue
                                val r = try {
                                    retagOne(link.disk, e.path, cover, stop)
                                } catch (x: CancellationException) {
                                    throw x
                                } catch (x: Exception) {
                                    if (stop()) { tally.stopped = true; break }
                                    EventLog.log(TAG, "Couldn't add a cover to \"${s.title}\": " + RipNas.friendly(x))
                                    RetagResult(RetagKind.FAILED)
                                }
                                when (r.kind) {
                                    RetagKind.ADDED -> {
                                        tally.added++
                                        l.put(s, e.path, verified = true, nasSize = r.size, readBack = true)
                                        saveLedger(l)
                                        if (tally.added <= TIMED_SONGS) EventLog.log(TAG, "Added a cover to \"${s.title}\" (now ${r.size / 1024} KB)")
                                    }
                                    RetagKind.HAS -> tally.had++
                                    RetagKind.UNKNOWN -> tally.unknown++
                                    RetagKind.GONE -> tally.gone++
                                    RetagKind.FAILED -> tally.failed++
                                }
                                // Several failures in a row say the NAS (not one song) is the problem: stop instead of writing a full copy of every song.
                                if (r.kind == RetagKind.FAILED) {
                                    if (streak.record(ZemerNasRun.Result.FAILED, tally.added)) { giveUp = true; break }
                                } else if (r.kind == RetagKind.ADDED) {
                                    streak.record(ZemerNasRun.Result.COPIED, tally.added)
                                }
                            }
                            if (tally.stopped || giveUp) break
                        }
                        if (giveUp) {
                            tally.error = "${streak.inRow} files in a row couldn't be changed, so it stopped to save time and Wi-Fi. " +
                                "Every original is as it was. The reason is in Settings \u2192 Diagnostics."
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    tally.error = RipNas.friendly(e)
                }
                val probe = swapProblem
                if (probe != null) {
                    val text = "This NAS didn't let CamDeck swap a file for a new copy ($probe), so no MP3 was touched. Nothing was changed."
                    EventLog.log(TAG, "Adding covers to MP3s: the swap test failed ($probe); nothing was changed")
                    set(text)
                    return@withContext text
                }
                val text = Id3Scan.message(tally)
                EventLog.log(TAG, "Adding covers to MP3s: $text")
                refreshNow(context)
                set(text)
                text
            } finally {
                pw.fill('\u0000')
            }
        } finally {
            runLock.unlock()
        }
    }

    private fun readFully(inp: InputStream, n: Int): ByteArray? {
        val b = ByteArray(n)
        var got = 0
        while (got < n) {
            val r = inp.read(b, got, n - got)
            if (r < 0) return null
            got += r
        }
        return b
    }

    /**
     * One MP3 for [addMissingCovers]. Reads the start of the file; unless its tag is the plain one with no picture, nothing more is read and
     * nothing is written. Otherwise the new file (the tag with the picture added, then the old audio) is written next to it under a name
     * ending ".cover.mp3" ([RipNas.write]: a `.part` file, the server's size checked, renamed), read back, and its audio compared with the
     * old file's audio as it was read (SHA-256). Only a match replaces the original, with one rename that replaces ([replaceFile]): there is
     * never a moment with neither file. Any other outcome removes the new file and leaves the original as it was, and says why in the log.
     */
    private fun retagOne(disk: DiskShare, path: String, cover: ByteArray, cancelled: () -> Boolean): RetagResult {
        if (!RipNas.exists(disk, path)) return RetagResult(RetagKind.GONE)
        val name = path.substringAfterLast('\\')
        val oldSize = RipNas.sizeOf(disk, path)
        val temp = path.substringBeforeLast('.') + ".cover.mp3"
        // A new file left by a run that was cut off is never the original, so it can go.
        try { if (RipNas.exists(disk, temp)) disk.rm(temp) } catch (_: Exception) {}
        var audioHash: ByteArray? = null
        var newSize = 0L
        var newTagSize = 0
        val f = disk.openFile(
            path,
            EnumSet.of(AccessMask.GENERIC_READ),
            EnumSet.noneOf(FileAttributes::class.java),
            EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ),
            SMB2CreateDisposition.FILE_OPEN,
            EnumSet.noneOf(SMB2CreateOptions::class.java),
        )
        try {
            f.inputStream.use { inp ->
                val head = readFully(inp, 10) ?: return RetagResult(RetagKind.UNKNOWN)
                val tagLen = Id3Scan.tagLength(head)
                // A big tag is a tag with a picture in it (the ones CamDeck writes without one are a few hundred bytes).
                if (tagLen > Id3Scan.MAX_TAG) return RetagResult(RetagKind.HAS)
                if (tagLen <= 10 || tagLen >= oldSize) return RetagResult(RetagKind.UNKNOWN)
                val rest = readFully(inp, tagLen - 10) ?: return RetagResult(RetagKind.UNKNOWN)
                val tag = head + rest
                val has = Id3Scan.hasPicture(tag) ?: return RetagResult(RetagKind.UNKNOWN)
                if (has) return RetagResult(RetagKind.HAS)
                val newTag = Id3Scan.withPicture(tag, Id3Tag.pictureFrame(cover)) ?: return RetagResult(RetagKind.UNKNOWN)
                val audio = oldSize - tagLen
                val md = MessageDigest.getInstance("SHA-256")
                var copied = 0L
                val sent = RipNas.write(disk, temp, cancelled) { out ->
                    out.write(newTag)
                    val buf = ByteArray(NetBudget.CHUNK)
                    while (true) {
                        if (cancelled()) throw IOException("Cancelled")
                        NetBudget.bulk.acquireBlocking(buf.size)
                        val r = inp.read(buf)
                        if (r < 0) break
                        md.update(buf, 0, r)
                        out.write(buf, 0, r)
                        copied += r
                    }
                }
                if (copied != audio || sent != newTag.size + audio) {
                    try { disk.rm(temp) } catch (_: Exception) {}
                    EventLog.log(TAG, "Couldn't add a cover to \"$name\": the new copy came out a different size than expected; the original stays")
                    return RetagResult(RetagKind.FAILED)
                }
                audioHash = md.digest()
                newSize = sent
                newTagSize = newTag.size
            }
        } finally {
            try { f.close() } catch (_: Exception) {}
        }
        val expected = audioHash ?: return RetagResult(RetagKind.FAILED)
        // The new file's audio, as the NAS holds it now, must be the old file's audio byte for byte.
        val got = try {
            hashRemoteFrom(disk, temp, newTagSize.toLong(), cancelled)
        } catch (e: Throwable) {
            try { disk.rm(temp) } catch (_: Exception) {}
            EventLog.log(TAG, "Couldn't add a cover to \"$name\": reading the new copy back failed (" + RipNas.friendly(e) + "); the original stays")
            return RetagResult(RetagKind.FAILED)
        }
        if (!got.contentEquals(expected)) {
            try { disk.rm(temp) } catch (_: Exception) {}
            EventLog.log(TAG, "Couldn't add a cover to \"$name\": the sound of the new copy didn't match the original's; the original stays")
            return RetagResult(RetagKind.FAILED)
        }
        try {
            replaceFile(disk, temp, path)
        } catch (e: Throwable) {
            // The original is untouched when the rename fails.
            try { disk.rm(temp) } catch (_: Exception) {}
            EventLog.log(TAG, "Couldn't swap in the new copy of \"$name\" (" + RipNas.friendly(e) + "); the original stays")
            return RetagResult(RetagKind.FAILED)
        }
        return RetagResult(RetagKind.ADDED, newSize)
    }

    /** Renames [from] to [to], replacing [to] in the same step. */
    private fun replaceFile(disk: DiskShare, from: String, to: String) {
        val f = disk.openFile(
            from,
            EnumSet.of(AccessMask.DELETE, AccessMask.FILE_READ_ATTRIBUTES),
            EnumSet.noneOf(FileAttributes::class.java),
            EnumSet.noneOf(SMB2ShareAccess::class.java),
            SMB2CreateDisposition.FILE_OPEN,
            EnumSet.noneOf(SMB2CreateOptions::class.java),
        )
        try {
            f.rename(to, true)
        } finally {
            try { f.close() } catch (_: Exception) {}
        }
    }

    /**
     * Proves, before any song is touched, that this NAS lets a rename replace a file the way [replaceFile] does it: two tiny files of our
     * own are written in [folder] (a real album folder, so its permissions are the ones that count), one is renamed over the other, and
     * the result is checked (the old name is gone, the other name holds the new content). Both are removed again whatever happens.
     * Null when it works; else why not, in words. Never touches anything of the user's.
     */
    private fun swapProbe(disk: DiskShare, folder: String, cancelled: () -> Boolean): String? {
        val paths = unusedSwapProbePaths(folder, { RipNas.exists(disk, it) })
        val a = paths.newPath
        val b = paths.oldPath
        var ownsA = false
        var ownsB = false
        fun clean() {
            if (ownsA) try { if (RipNas.exists(disk, a)) disk.rm(a) } catch (_: Exception) {}
            if (ownsB) try { if (RipNas.exists(disk, b)) disk.rm(b) } catch (_: Exception) {}
        }
        try {
            // b is the "old" file (3 bytes), a the "new" one (8 bytes): after the swap b must be 8 bytes and a must be gone.
            RipNas.write(disk, b, cancelled) { it.write("old".toByteArray()) }
            ownsB = true
            RipNas.write(disk, a, cancelled) { it.write("new-copy".toByteArray()) }
            ownsA = true
            replaceFile(disk, a, b)
            val ok = RipNas.exists(disk, b) && !RipNas.exists(disk, a) && RipNas.sizeOf(disk, b) == 8L
            return if (ok) null else "the test file wasn't replaced as expected"
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            return RipNas.friendly(e)
        } finally {
            clean()
        }
    }

    /**
     * True during Shabbos and Yom Tov: the player's lock, or (when the music screen hasn't been opened since the app started, so the
     * player hasn't worked it out) the next lock window from [ShabbosGuard] when it has already begun.
     */
    private fun shabbos(): Boolean {
        if (MusicPlayer.state.value.lockUntil != null) return true
        return try {
            val w = ShabbosGuard.nextWindow() ?: return false
            val now = LocalDateTime.now()
            !now.isBefore(w.start) && now.isBefore(w.end)
        } catch (_: Throwable) {
            false
        }
    }

    private fun set(text: String, running: Boolean? = null) {
        _status.value = _status.value.copy(text = text, running = running ?: _status.value.running)
    }

    private fun ledger(): ZemerNasPlan.Ledger = ZemerNasPlan.Ledger.fromJson(try { Prefs.getCache(LEDGER) } catch (_: Exception) { null })

    private fun saveLedger(l: ZemerNasPlan.Ledger) {
        try { Prefs.putCache(LEDGER, l.toJson()) } catch (_: Exception) {}
    }

    /**
     * A new NAS connection, tried up to [RECONNECT_WAIT_MS] times a little apart (review pass 9: one failed attempt used to end the
     * whole run). Null when [stop] said so between tries. Throws the last error when every try failed.
     */
    private suspend fun connectAgain(dest: RipDest, pw: CharArray, stop: () -> Boolean): RipNas.Link? {
        var last: Throwable? = null
        for ((n, wait) in RECONNECT_WAIT_MS.withIndex()) {
            if (wait > 0) delay(wait)
            if (stop()) return null
            try {
                return RipNas.connect(dest, pw)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                last = e
                EventLog.log(TAG, "Couldn't connect to the NAS again (try ${n + 1} of ${RECONNECT_WAIT_MS.size}): " + RipNas.friendly(e))
            }
        }
        throw last ?: IOException("Couldn't connect to the NAS again.")
    }

    // ------------------------------------------------------------ the songs Zemer saved on the tablet

    /**
     * Zemer's downloads, from Android's music list, each with the artist and album folder Zemer saved it in ([ZemerNasPlan.zemerFolders]).
     * Empty when there is no permission or nothing there. Never throws.
     */
    private data class LocalSongScan(val result: ZemerNasSource.Result, val listingError: String? = null)

    fun localSongs(context: Context): List<LocalSong> = scanLocalSongs(context).result.songs

    private fun scanLocalSongs(context: Context): LocalSongScan {
        if (!MusicPlayer.hasAudioPermission(context)) return LocalSongScan(ZemerNasSource.Result(emptyList(), 0), "permission")
        val out = ArrayList<LocalSong>()
        var listingError: String? = null
        try {
            val uri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            val modern = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
            // Where the file is: the folder (Music/Zemer/<artist>/<album>/) on Android 10 and up, the whole path before that.
            val whereCol = if (modern) MediaStore.MediaColumns.RELATIVE_PATH else MediaStore.MediaColumns.DATA
            val proj = arrayOf(
                MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST, "album_artist",
                MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.TRACK, MediaStore.Audio.Media.DISPLAY_NAME,
                MediaStore.Audio.Media.SIZE, MediaStore.Audio.Media.DATE_MODIFIED, whereCol,
            )
            val (sel, args) = if (modern) {
                "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? AND ${MediaStore.MediaColumns.IS_PENDING} = 0" to arrayOf("Music/Zemer/%")
            } else {
                "${MediaStore.MediaColumns.DATA} LIKE ?" to arrayOf("%/Music/Zemer/%")
            }
            val cursor = context.contentResolver.query(uri, proj, sel, args, null)
                ?: throw IOException("MediaStore returned no Zemer download list")
            cursor.use { c ->
                while (c.moveToNext()) {
                    val size = c.getLong(7)
                    if (size <= 0) continue
                    val where = c.getString(9).orEmpty().let { if (modern) it else (File(it).parent ?: "") }
                    val (folderArtist, folderAlbum) = ZemerNasPlan.zemerFolders(where)
                    out += LocalSong(
                        id = c.getLong(0),
                        title = c.getString(1).orEmpty(),
                        artist = c.getString(2).orEmpty().let { if (it == "<unknown>") "" else it },
                        albumArtist = c.getString(3).orEmpty(),
                        album = c.getString(4).orEmpty(),
                        track = (c.getInt(5) % 1000).coerceAtLeast(0),
                        displayName = c.getString(6).orEmpty(),
                        size = size,
                        modified = c.getLong(8),
                        folderArtist = folderArtist,
                        folderAlbum = folderAlbum,
                    )
                }
            }
        } catch (e: Exception) {
            listingError = e.javaClass.simpleName
            EventLog.log(TAG, "Couldn't list Zemer's downloads: " + e.javaClass.simpleName)
        }
        var accessProblemLogged = false
        val result = ZemerNasSource.available(out) { id ->
            try {
                context.contentResolver.openFileDescriptor(contentUri(id), "r")?.use { true } ?: false
            } catch (e: IOException) {
                false
            } catch (e: SecurityException) {
                if (!accessProblemLogged) {
                    accessProblemLogged = true
                    EventLog.log(TAG, "Couldn't open a listed Zemer download: " + e.javaClass.simpleName)
                }
                false
            }
        }
        if (result.unavailable > 0) {
            EventLog.log(TAG, "Skipped ${result.unavailable} Zemer download(s) whose files could not be opened")
        }
        return LocalSongScan(result, listingError)
    }

    /** Re-reads the Zemer downloads and checks that every listed file can still be opened. Does not connect to or change the NAS. */
    suspend fun refreshDownloads(context: Context): String = withContext(Dispatchers.IO) {
        load()
        if (!runLock.tryLock()) return@withContext "A copy is running right now. Try again when it has finished."
        try {
            val app = context.applicationContext
            if (!MusicPlayer.hasAudioPermission(app)) {
                return@withContext "Allow CamDeck to access audio files before refreshing Zemer downloads."
            }
            val scan = scanLocalSongs(app)
            if (scan.listingError != null) {
                return@withContext "Couldn't refresh Zemer downloads. Check CamDeck's audio-file access and try again."
            }
            val l = ledger()
            val forgotten = l.forgetMissing(scan.result.songs.mapTo(HashSet()) { it.id })
            if (forgotten > 0) saveLedger(l)
            updateCounts(scan.result.songs)
            val count = scan.result.songs.size
            val inaccessible = scan.result.unavailable
            val parts = ArrayList<String>()
            parts += if (count == 0 && inaccessible == 0) "No Zemer downloads found."
                else "Refreshed Zemer downloads: found $count accessible song(s)."
            if (inaccessible > 0) {
                parts += "Skipped $inaccessible file(s) Android still lists but CamDeck couldn't open."
            }
            if (forgotten > 0) {
                parts += "Forgot copy history for $forgotten removed song(s); existing NAS files were left untouched."
            }
            val text = parts.joinToString(" ")
            EventLog.log(TAG, text)
            set(text)
            text
        } finally {
            runLock.unlock()
        }
    }

    private fun contentUri(id: Long): Uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)

    // ------------------------------------------------------------ copying

    /**
     * One run, with the processor kept awake for it (see the class comment). Returns how many songs are still not on the NAS, for
     * [ZemerNasSchedule]. Call only while holding [runLock].
     */
    private suspend fun runOnce(context: Context, why: String): Outcome {
        val wake: PowerManager.WakeLock? = try {
            context.getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CamDeck:ZemerNasCopy")
                ?.apply { setReferenceCounted(false); acquire(WAKE_MS) }
        } catch (e: Exception) {
            EventLog.log(TAG, "Couldn't keep the tablet awake for the copy: " + e.javaClass.simpleName)
            null
        }
        try {
            return copyRun(context, why)
        } finally {
            try { if (wake?.isHeld == true) wake.release() } catch (_: Exception) {}
        }
    }

    private suspend fun copyRun(context: Context, why: String): Outcome {
        load()
        val cfg = _config.value
        if (!cfg.on) return Outcome(left = 0)
        if (shabbos()) { set("Waiting: Shabbos / Yom Tov."); return Outcome(left = 1, waiting = true) }
        val dest = RipPrefs.current()
        // Nothing can be copied until the login is set; checked again at the normal 6-hour pace.
        if (!dest.ready) { set("Set the NAS login on this card first."); return Outcome(left = 0) }
        val raw = localSongs(context)
        // Missing album artists filled in from the album's other songs, so an album with a guest song stays in one folder.
        val songs = ZemerNasTags.fillAlbumArtists(raw)
        val filledIn = songs.indices.count { songs[it].albumArtist != raw[it].albumArtist }
        // Songs whose tags had no artist and are filed by the folder Zemer saved them in.
        val fromFolders = songs.indices.count { raw[it].artist.isBlank() && songs[it].artist.isNotBlank() }
        val l = ledger()
        l.prune(songs.map { it.id }.toSet())
        val mp3Problem = if (cfg.mp3) Mp3Convert.problem() else null
        val toMp3 = cfg.mp3 && mp3Problem == null
        // MP3 only (Dec 16): a song that couldn't be made into an MP3 this time waits on the tablet instead of being copied as Ogg.
        val onlyMp3 = toMp3 && !cfg.oggFallback
        val fresh = songs.filter { !l.isCopied(it) && !(onlyMp3 && ZemerNasPlan.needsMp3(it) && it.id in mp3Failed) }
        val mp3Note = if (mp3Problem != null) "MP3 isn't available on this tablet ($mp3Problem), so the original files are copied." else ""
        // Recopy as MP3: the songs on the NAS as their Ogg file are done again as MP3s, but only while the encoder works.
        val asOriginal = songs.filter { l.copiedAsOriginal(it) }
        if (cfg.recopy && asOriginal.isEmpty()) {
            update { it.copy(recopy = false) }
            EventLog.log(TAG, "Recopy as MP3 finished: every song still on the tablet is on the NAS as an MP3")
        }
        val redo = if (cfg.recopy && toMp3) asOriginal.filter { it.id !in mp3Failed } else emptyList()
        // Every song left couldn't be made into an MP3 this time the app runs: stop, so the card shows the button again (a new tap tries
        // them again) instead of "recopying" forever.
        if (cfg.recopy && toMp3 && asOriginal.isNotEmpty() && redo.isEmpty()) {
            update { it.copy(recopy = false) }
            EventLog.log(TAG, "Recopy as MP3 stopped: ${asOriginal.size} song(s) couldn't be made into an MP3 and stay Ogg on the NAS")
        }
        val redoIds = redo.map { it.id }.toHashSet()
        val todo = fresh + redo
        val heldAtStart = if (onlyMp3) heldBack(songs, l) else 0
        _status.value = _status.value.copy(
            onTablet = songs.size, copied = songs.count { l.onNas(it) }, deletable = songs.count { l.mayDelete(it) },
            ogg = asOriginal.size, mp3Note = mp3Note, noMp3 = heldAtStart,
        )
        if (todo.isEmpty()) {
            saveLedger(l)
            // Nothing to copy, but an album copied earlier may still have no cover: look for them now and then (one NAS connection).
            if (songs.isNotEmpty() && (why == "Copy now" || System.currentTimeMillis() - lastSweepAt > SWEEP_EVERY_MS)) {
                lastSweepAt = System.currentTimeMillis()
                val pw0 = RipPrefs.password()
                if (pw0 != null) {
                    try {
                        RipNas.connect(dest, pw0).use { link0 ->
                            sweepCovers(context, link0.disk, songs, l, why == "Copy now") { !_config.value.on || shabbos() }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        EventLog.log(TAG, "The cover check couldn't reach the NAS: " + RipNas.friendly(e))
                    } finally {
                        pw0.fill('\u0000')
                    }
                }
            }
            _status.value = _status.value.copy(
                text = when {
                    songs.isEmpty() -> "No Zemer downloads on the tablet."
                    heldAtStart > 0 -> "Everything else is on the NAS. $heldAtStart song(s) couldn't be made into MP3s and wait on the tablet."
                    else -> "Everything is on the NAS."
                },
                lastRun = System.currentTimeMillis(),
            )
            return Outcome(left = 0)
        }
        val pw = RipPrefs.password() ?: run { set("The saved NAS password can't be read. Type it again on this card."); return Outcome(left = 0) }
        set("Connecting\u2026", running = true)
        if (mp3Problem != null) EventLog.log(TAG, "MP3 is switched on but isn't available ($mp3Problem); copying the original files")
        encoderDown = false
        convertedLogged = 0
        if (toMp3) clearTemp(context)
        val quick = toMp3 && cfg.quickCheck
        EventLog.log(
            TAG,
            "Copy started ($why): ${todo.size} song(s); on the tablet ${songs.size}, without an album name ${songs.count { it.album.isBlank() }}, " +
                "album artist filled in for $filledIn, artist taken from Zemer's folder for $fromFolders, still without an album artist ${songs.count { it.albumArtist.isBlank() }}" +
                (if (toMp3) "; as MP3" + (if (onlyMp3) " only (a song that can't be made into one waits on the tablet)" else ", the Ogg when one can't be made") else "") +
                (if (quick) ", quick check" else "") +
                (if (heldAtStart > 0) "; $heldAtStart held back from an earlier try" else "") +
                (if (redo.isNotEmpty()) "; ${redo.size} of them already on the NAS as Ogg, redone as MP3" else "")
        )
        var done = 0
        var asMp3 = 0
        var redone = 0
        var dropped = 0
        var failed = 0
        // Songs passed over this run because no MP3 could be made of them: for Recopy as MP3 their Ogg copies stay on the NAS; for the
        // others (MP3 only, [heldCount]) they wait on the tablet.
        var skipped = 0
        var heldCount = 0
        var encoderToldOnce = false
        // Connections replaced because they had closed while an MP3 was being made (not counted as drops).
        var refreshed = 0
        // Old Ogg copies kept because their MP3 was only quick-checked.
        var keptForQuick = 0
        var gaveUp: String? = null
        val streak = ZemerNasRun.Streak()
        val root = RipNas.join(dest.folder, cfg.folder)
        val cancelled = { !_config.value.on || MusicPlayer.state.value.lockUntil != null }
        // Checked once per file too, so a copy that runs into Shabbos stops there.
        val stopNow = { cancelled() || shabbos() }
        var stoppedForShabbos = false
        // For the cover picture inside each MP3: the songs of each album (by the folder a new copy of it would go to), Zemer's list,
        // and one picture per album. Keyed by that folder, not the copy's own folder, which for Recopy as MP3 is the old Ogg's.
        val albumSongs: Map<String, List<LocalSong>> = if (toMp3) songs.groupBy { ZemerNasPlan.folderOf(root, it) } else emptyMap()
        val coverIndex: CoverIndex? = if (toMp3) CoverIndex.ofZemerLibrary() else null
        val covers = HashMap<String, ByteArray?>()
        // Time spent making MP3s (all of them, also those made while another song was sent) and sending and checking songs.
        val encodeMs = AtomicLong(0L)
        var sendMs = 0L
        var sentLogged = 0

        /** The picture inside the MP3s of [x]'s album: looked for once per album (null = none found, and not looked for again). */
        suspend fun coverFor(x: ZemerNasPlan.Copy): ByteArray? {
            val key = ZemerNasPlan.folderOf(root, x.song)
            if (!covers.containsKey(key)) covers[key] = coverBytes(context, albumSongs[key].orEmpty(), coverIndex)
            return covers[key]
        }

        try {
            var link = RipNas.connect(dest, pw)
            try {
                var reconnects = 0
                val plan = ZemerNasPlan.inOldFolders(ZemerNasPlan.plan(todo, root, toMp3), redoIds, l)
                val loopStarted = SystemClock.elapsedRealtime()
                var ahead: Ahead? = null

                /** Starts making the MP3 of the song at [j] of the plan, when it will need one. Only call when no MP3 is being made. */
                suspend fun startAhead(j: Int): Ahead? {
                    if (j >= plan.size || encoderDown || stopNow()) return null
                    val n = plan[j]
                    if (!n.convert) return null
                    val nAgain = n.song.id in redoIds
                    if (nAgain && !_config.value.recopy) return null
                    val nCover = coverFor(n)
                    val flag = AtomicBoolean(false)
                    val made = scope.async { makeMp3(context, n, nCover, nAgain, { stopNow() || flag.get() }, encodeMs) }
                    return Ahead(j, flag, made)
                }

                try {
                    for ((i, c) in plan.withIndex()) {
                        // The MP3 made for this song while the one before was sent, if any. Anything else being made is not wanted.
                        val pre = ahead?.takeIf { it.index == i }
                        if (pre == null) discard(ahead)
                        ahead = null
                        if (stopNow()) {
                            discard(pre)
                            stoppedForShabbos = _config.value.on
                            set("Stopped.")
                            break
                        }
                        // Already on the NAS as its Ogg file (Recopy as MP3): only its MP3 is copied.
                        val again = c.song.id in redoIds
                        if (again && !_config.value.recopy) {
                            discard(pre)
                            continue
                        }
                        // The encoder stopped working during this run: the songs of Recopy as MP3 wait for the next run (their Ogg copies are
                        // fine) instead of each being tried and counted as a failure. With MP3 only, the other songs that need an MP3 wait
                        // too, instead of being copied as Ogg.
                        if (encoderDown && pre == null && c.convert && (again || onlyMp3)) {
                            skipped++
                            if (!again) heldCount++
                            if (!encoderToldOnce) {
                                encoderToldOnce = true
                                EventLog.log(
                                    TAG,
                                    "The MP3 encoder stopped working; the rest " + (if (onlyMp3) "waits on the tablet" else "of Recopy as MP3 waits") + " for the next run"
                                )
                            }
                            continue
                        }
                        val eta = ZemerNasRun.etaMs(SystemClock.elapsedRealtime() - loopStarted, i, plan.size)?.let { " \u00B7 " + ZemerNasRun.etaText(it) }.orEmpty()
                        set((if (again) "Making MP3 " else "Copying ") + "${i + 1} of ${plan.size}: ${c.song.title}" + eta)
                        // The MP3 is made before the NAS is used for this song (or was made while the song before was sent). Null: none.
                        val mp3: File? = if (c.convert && (pre != null || !encoderDown)) {
                            try {
                                pre?.job?.await() ?: if (pre == null) makeMp3(context, c, coverFor(c), again, stopNow, encodeMs) else null
                            } catch (e: CancellationException) {
                                pre?.stop?.set(true)
                                throw e
                            } catch (e: Throwable) {
                                if (stopNow()) {
                                    stoppedForShabbos = _config.value.on
                                    set("Stopped.")
                                    break
                                }
                                EventLog.log(TAG, "Couldn't make an MP3 of \"${c.song.title}\" (" + (e.message ?: e.javaClass.simpleName) + ")")
                                null
                            }
                        } else {
                            discard(pre)
                            null
                        }
                        try {
                            // The next song's MP3 is made while this one is sent and checked.
                            ahead = startAhead(i + 1)
                            if (again && mp3 == null) {
                                // No MP3 could be made of it (the reason is logged): its Ogg copy stays. Not a failure of the copy.
                                skipped++
                                continue
                            }
                            if (onlyMp3 && c.convert && mp3 == null) {
                                // MP3 only: no MP3 could be made of it (the reason is logged), so it is not copied as Ogg. It stays on the tablet
                                // and is tried again after Try them again or when the app restarts. Not a failure of the copy.
                                skipped++
                                heldCount++
                                mp3Failed.add(c.song.id)
                                continue
                            }
                            // The connection may have closed while the MP3 was being made: open a new one before using it. This is
                            // expected after a long wait, so it doesn't use up the reconnects meant for drops in the middle of a song.
                            if (!link.alive) {
                                refreshed++
                                try { link.close() } catch (_: Exception) {}
                                val fresh1 = connectAgain(dest, pw, stopNow)
                                if (fresh1 == null) {
                                    stoppedForShabbos = _config.value.on
                                    set("Stopped.")
                                    break
                                }
                                link = fresh1
                            }
                            // Where the song was before (for Recopy as MP3: its Ogg copy).
                            val before = l.entries[c.song.id]
                            var placed: Placed? = null
                            fun attempt(lk: RipNas.Link): Throwable? = try {
                                RipNas.ensureDir(lk.disk, c.folder)
                                placed = copyOne(context, lk.disk, c, mp3, again, cancelled, quick)
                                null
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Throwable) {
                                e
                            }
                            val sendStarted = SystemClock.elapsedRealtime()
                            var err = attempt(link)
                            // The connection itself dropped (not just this one file): connect again and send this song once more (the MP3
                            // already made is sent again; it isn't made a second time).
                            if (err != null && ZemerNasRun.mayReconnect(err is SongSkipped, stopNow(), reconnects, MAX_RECONNECTS) &&
                                RipNas.connectionLost(err, link)
                            ) {
                                reconnects++
                                EventLog.log(TAG, "The NAS connection dropped (" + RipNas.friendly(err) + "); connecting again ($reconnects of $MAX_RECONNECTS)")
                                try { link.close() } catch (_: Exception) {}
                                val fresh2 = connectAgain(dest, pw, stopNow)
                                if (fresh2 != null) {
                                    link = fresh2
                                    err = attempt(link)
                                }
                            }
                            val sendTook = SystemClock.elapsedRealtime() - sendStarted
                            // Stopped in the middle of this song (switched off, Shabbos): that is not a failure of the song.
                            if (err != null && stopNow()) {
                                stoppedForShabbos = _config.value.on
                                set("Stopped.")
                                break
                            }
                            val p = placed
                            if (err == null && p != null) {
                                l.put(c.song, p.path, verified = true, nasSize = p.nasSize, readBack = p.checked)
                                saveLedger(l)
                                done++
                                sendMs += sendTook
                                if (p.converted) asMp3++
                                streak.record(ZemerNasRun.Result.COPIED, done)
                                if (sentLogged < TIMED_SONGS) {
                                    sentLogged++
                                    EventLog.log(
                                        TAG,
                                        "Sent \"${c.song.title}\" (${p.nasSize / 1024} KB) in ${sendTook / 1000} s" +
                                            (if (p.checked) ", read back and matched" else ", quick check")
                                    )
                                }
                                if (again) {
                                    redone++
                                    // The ledger points at the MP3 now; the old Ogg goes only when asked, only when the MP3 was read back,
                                    // and only when the Ogg is still the same file.
                                    if (_config.value.dropOld && before != null && !before.path.equals(p.path, ignoreCase = true)) {
                                        if (!p.checked) {
                                            keptForQuick++
                                        } else if (removeOldCopy(context, link.disk, before.path, before.nasSize, c.song.id, cancelled)) {
                                            dropped++
                                        }
                                    }
                                }
                            } else if (err is SongSkipped) {
                                skipped++
                                streak.record(ZemerNasRun.Result.SKIPPED, done)
                            } else {
                                val e = err ?: IOException("Unknown error")
                                failed++
                                EventLog.log(TAG, "Couldn't copy \"${c.song.title}\": " + (e.message ?: e.javaClass.simpleName))
                                // Several in a row failed: the rest would most likely fail the same way. Stop and leave them for the next run.
                                if (streak.record(ZemerNasRun.Result.FAILED, done)) {
                                    gaveUp = "Stopped: ${streak.inRow} songs in a row failed (" + RipNas.friendly(e) + "). It tries again later."
                                    EventLog.log(TAG, "Stopped after ${streak.inRow} failures in a row; the rest waits for the next run")
                                    break
                                }
                            }
                        } finally {
                            try { mp3?.delete() } catch (_: Exception) {}
                        }
                    }
                } finally {
                    // An MP3 still being made for a song that won't be sent now: told to stop, waited for, and thrown away.
                    discard(ahead)
                    ahead = null
                }
                if (refreshed > 0) EventLog.log(TAG, "Opened a new NAS connection $refreshed time(s) after it closed while an MP3 was being made")
                // A cover for every album folder that has none yet: this run's albums and the ones copied earlier. Tried again on later runs.
                // Not after the run gave up (the NAS is refusing files, so it would only fail again) or when it was stopped. A failure here
                // is only logged: the songs of this run are on the NAS and recorded.
                if (gaveUp == null && !stopNow()) {
                    try {
                        if (!link.alive) {
                            try { link.close() } catch (_: Exception) {}
                            connectAgain(dest, pw, stopNow)?.let { link = it }
                        }
                        if (link.alive) sweepCovers(context, link.disk, songs, l, why == "Copy now", stopNow)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        EventLog.log(TAG, "The cover check couldn't reach the NAS: " + RipNas.friendly(e))
                    }
                }
            } finally {
                try { link.close() } catch (_: Exception) {}
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            set("Couldn't reach the NAS: " + RipNas.friendly(e), running = false)
            EventLog.log(TAG, "Copy stopped: " + RipNas.friendly(e))
            return Outcome(left = (todo.size - done - skipped).coerceAtLeast(0), copied = done)
        } finally {
            pw.fill('\u0000')
            if (_status.value.running) _status.value = _status.value.copy(running = false)
        }
        val oggLeft = songs.count { l.copiedAsOriginal(it) }
        if (_config.value.recopy && oggLeft == 0) {
            update { it.copy(recopy = false) }
            EventLog.log(TAG, "Recopy as MP3 finished: every song still on the tablet is on the NAS as an MP3")
        }
        val heldNow = if (onlyMp3) heldBack(songs, l) else 0
        val redoneText = if (redone > 0) " ($redone redone as MP3" + (if (dropped > 0) ", $dropped old Ogg file(s) removed" else "") + ")" else ""
        val recopySkipped = (skipped - heldCount).coerceAtLeast(0)
        val skippedText = if (recopySkipped > 0) ", $recopySkipped left as Ogg (no MP3 could be made)" else ""
        val heldText = if (heldNow > 0) ", $heldNow waiting on the tablet (no MP3 could be made)" else ""
        _status.value = Status(
            running = false,
            text = gaveUp ?: ("Copied $done$redoneText$skippedText$heldText" + (if (failed > 0) ", $failed failed (tried again later)" else "") + "."),
            copied = songs.count { l.onNas(it) }, onTablet = songs.size, lastRun = System.currentTimeMillis(),
            mp3Note = if (toMp3 && encoderDown) "The MP3 encoder stopped working during this copy, so the rest were copied as they are. See Diagnostics." else mp3Note,
            ogg = oggLeft, deletable = songs.count { l.mayDelete(it) }, noMp3 = heldNow,
        )
        EventLog.log(
            TAG,
            "Copy done: $done copied" + (if (toMp3) " ($asMp3 as MP3)" else "") + ", $failed failed" +
                (if (heldNow > 0) ", $heldNow waiting on the tablet because no MP3 could be made" else "") +
                (if (redo.isNotEmpty()) "; $redone redone as MP3, $recopySkipped left as Ogg, $dropped old Ogg file(s) removed, $oggLeft still Ogg" else "")
        )
        if (done > 0) {
            EventLog.log(
                TAG,
                "Time spent: " + (if (toMp3) "${encodeMs.get() / 60_000} min making MP3s (each while the song before was sent), " else "") +
                    "${sendMs / 60_000} min sending and checking"
            )
        }
        if (keptForQuick > 0) {
            EventLog.log(TAG, "Kept $keptForQuick old Ogg file(s) on the NAS: with Quick check their MP3s weren't read back, so the Oggs aren't removed")
        }
        if (done > 0) try { MusicPlayer.loadLibrary(context, force = true) } catch (e: CancellationException) { throw e } catch (_: Throwable) {}
        // Songs passed over (no MP3 could be made) are not counted as waiting: they are on the NAS already as Ogg, or held back on purpose.
        return Outcome(left = (todo.size - done - skipped).coerceAtLeast(0), copied = done, waiting = stoppedForShabbos)
    }

    /**
     * Tells an MP3 that is being made ahead to stop, waits for it (it stops within a moment: the encoder asks [Ahead.stop] all the
     * time) so no two MP3s are ever made at once, and deletes what it made. Never throws.
     */
    private suspend fun discard(a: Ahead?) {
        if (a == null) return
        a.stop.set(true)
        val f: File? = try {
            withContext(NonCancellable) { a.job.await() }
        } catch (_: Throwable) {
            null
        }
        try { f?.delete() } catch (_: Exception) {}
    }

    /**
     * Where a song ended up on the NAS, how big the file there is, whether it is the MP3 made on the tablet, and whether it was read
     * back and matched ([checked]; false only with Quick check).
     */
    private class Placed(val path: String, val nasSize: Long, val converted: Boolean, val checked: Boolean)

    /**
     * Makes the MP3 of [c] in the cache folder, before the NAS is used for it. Null when none could be made (the reason is logged): a new
     * song is then copied as its original (or, with MP3 only, held back), a song of Recopy as MP3 ([again]) is passed over. The caller
     * deletes the file. [spent] gets the time it took. Throws [Mp3Convert.Cancelled] when [stop] said so.
     */
    private fun makeMp3(context: Context, c: ZemerNasPlan.Copy, cover: ByteArray?, again: Boolean, stop: () -> Boolean, spent: AtomicLong): File? {
        val dir = File(context.cacheDir, TMP_DIR)
        dir.mkdirs()
        val tmp = File(dir, "${c.song.id}.mp3")
        val started = SystemClock.elapsedRealtime()
        try {
            Mp3Convert.convert(context, contentUri(c.song.id), tagOf(c.song), cover, tmp, stop)
        } catch (e: Mp3Convert.Failed) {
            spent.addAndGet(SystemClock.elapsedRealtime() - started)
            if (e.encoder) {
                encoderDown = true
            } else {
                mp3Failed.add(c.song.id)
            }
            val what = when {
                again -> "; its Ogg copy on the NAS stays"
                _config.value.oggFallback -> "; copying the original instead"
                else -> "; it waits on the tablet"
            }
            EventLog.log(TAG, "Couldn't make an MP3 of \"${c.song.title}\" (${e.message})$what")
            try { tmp.delete() } catch (_: Exception) {}
            return null
        } catch (e: Throwable) {
            spent.addAndGet(SystemClock.elapsedRealtime() - started)
            try { tmp.delete() } catch (_: Exception) {}
            throw e
        }
        val took = SystemClock.elapsedRealtime() - started
        spent.addAndGet(took)
        val size = tmp.length()
        if (size <= 0) {
            try { tmp.delete() } catch (_: Exception) {}
            return null
        }
        if (convertedLogged < TIMED_SONGS) {
            convertedLogged++
            EventLog.log(TAG, "MP3 made of \"${c.song.title}\": ${size / 1024} KB in ${took / 1000} s" + (if (cover != null) ", with its cover" else ", no cover found"))
        }
        return tmp
    }

    /**
     * Copies one song and checks it. With [mp3] (made by [makeMp3]) that file is what is copied, read back unless [quick]; without it
     * the original is copied under its own name and always read back, except for [again] (Recopy as MP3: its Ogg is on the NAS already),
     * which then throws [SongSkipped] so the Ogg copy and the ledger stay as they are. Throws when the file couldn't be copied or didn't match.
     */
    private fun copyOne(
        context: Context, disk: DiskShare, c: ZemerNasPlan.Copy, mp3: File?, again: Boolean, cancelled: () -> Boolean, quick: Boolean,
    ): Placed {
        if (mp3 != null) {
            val size = mp3.length()
            val (path, checked) = place(disk, c.path, size, hashFile(mp3), { FileInputStream(mp3) }, cancelled, readBack = !quick)
            return Placed(path, size, converted = true, checked = checked)
        }
        if (again) throw SongSkipped("Couldn't make an MP3 of it; its Ogg copy on the NAS stays.")
        val song = c.song
        // A song planned as MP3 that couldn't be converted keeps its own type (and so its own name).
        val wanted = if (c.convert) c.path.substringBeforeLast('.') + "." + ZemerNasPlan.ext(song.displayName) else c.path
        val (path, checked) = place(disk, wanted, song.size, hashLocal(context, song.id), { openSong(context, song.id) }, cancelled, readBack = true)
        return Placed(path, song.size, converted = false, checked = checked)
    }

    /**
     * Recopy as MP3 with "Remove Ogg": takes a song's old Ogg copy at [path] off the NAS after its MP3 there was read back. Only when that
     * file is still exactly what was copied: the size recorded for it ([size]) and the same bytes as the song on the tablet. Anything
     * else is left alone and logged. True when it was removed. Never throws (except for a cancelled coroutine).
     */
    private fun removeOldCopy(context: Context, disk: DiskShare, path: String, size: Long, songId: Long, cancelled: () -> Boolean): Boolean {
        val name = path.substringAfterLast('\\')
        return try {
            if (!RipNas.exists(disk, path)) {
                false
            } else if (RipNas.sizeOf(disk, path) != size || !hashRemote(disk, path, cancelled).contentEquals(hashLocal(context, songId))) {
                EventLog.log(TAG, "Left the old \"$name\" on the NAS: it isn't the same file that was copied")
                false
            } else {
                disk.rm(path)
                true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            EventLog.log(TAG, "Couldn't remove the old \"$name\" from the NAS: " + RipNas.friendly(e))
            false
        }
    }

    /**
     * Puts a file on the NAS at [wanted] and checks it: a file already there that is the same (size and SHA-256 of [hash]) is adopted,
     * a different one is never overwritten (the new file gets " (2)", " (3)"); the new file is written under a temporary name, its
     * size and the hash of what was sent checked, then (with [readBack]) read back from the NAS and compared again. Returns where it is,
     * and whether it was compared byte for byte with what is on the NAS (an adopted file always is). [open] gives the bytes to send.
     */
    private fun place(
        disk: DiskShare, wanted: String, size: Long, hash: ByteArray, open: () -> InputStream, cancelled: () -> Boolean, readBack: Boolean,
    ): Pair<String, Boolean> {
        var path = wanted
        var n = 1
        while (RipNas.exists(disk, path)) {
            // Already there: the same file is adopted, a different one is never overwritten.
            if (RipNas.sizeOf(disk, path) == size && hashRemote(disk, path, cancelled).contentEquals(hash)) return path to true
            n++
            if (n > 50) throw IOException("Too many files with this name on the NAS.")
            path = wanted.substringBeforeLast('.') + " ($n)." + wanted.substringAfterLast('.')
        }
        val md = MessageDigest.getInstance("SHA-256")
        val sent = RipNas.write(disk, path, cancelled) { out ->
            open().use { inp ->
                val buf = ByteArray(BUF)
                while (true) {
                    val r = inp.read(buf)
                    if (r < 0) break
                    md.update(buf, 0, r)
                    out.write(buf, 0, r)
                }
            }
        }
        val sentHash = md.digest()
        if (sent != size || !sentHash.contentEquals(hash)) {
            try { disk.rm(path) } catch (_: Exception) {}
            throw IOException("The file changed while it was copied.")
        }
        if (!readBack) return path to false
        // Read it back from the NAS: only a byte-for-byte match counts.
        if (!hashRemote(disk, path, cancelled).contentEquals(hash)) {
            try { disk.rm(path) } catch (_: Exception) {}
            throw IOException("The copy on the NAS didn't match.")
        }
        return path to true
    }

    private fun openSong(context: Context, id: Long): InputStream =
        context.contentResolver.openInputStream(contentUri(id)) ?: throw IOException("The file can't be opened.")

    private fun tagOf(s: LocalSong): Id3Tag.Fields {
        val stem = s.displayName.substringBeforeLast('.', s.displayName)
        return Id3Tag.Fields(
            title = s.title.ifBlank { stem },
            artist = s.artist,
            albumArtist = s.albumArtist.ifBlank { s.artist },
            album = s.album,
            track = s.track,
        )
    }

    /** The MP3s made in an earlier run that was cut off (an update, a reboot) are removed; nothing else lives in that folder. */
    private fun clearTemp(context: Context) {
        try {
            File(context.cacheDir, TMP_DIR).listFiles()?.forEach { try { it.delete() } catch (_: Exception) {} }
        } catch (_: Exception) {
        }
    }

    /** The cover for the MP3s of one album: Zemer's or a saved picture ([ZemerCovers.find]) as a small JPEG. Null when there is none. */
    private suspend fun coverBytes(context: Context, songs: List<LocalSong>, index: CoverIndex?): ByteArray? {
        if (index == null || songs.isEmpty() || songs.all { CoverNames.isSingles(it.album) }) return null
        val bmp: Bitmap? = try {
            ZemerCovers.find(context, songs, index)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
        if (bmp == null) return null
        return try {
            val bytes = ByteArrayOutputStream().use { o ->
                ArtDiskCache.fitTo(bmp, EMBED_PX).compress(Bitmap.CompressFormat.JPEG, 90, o)
                o.toByteArray()
            }
            if (bytes.isEmpty()) null else bytes
        } catch (_: Throwable) {
            null
        }
    }

    private fun hashFile(f: File): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(f).use { inp ->
            val buf = ByteArray(BUF)
            while (true) {
                val r = inp.read(buf)
                if (r < 0) break
                md.update(buf, 0, r)
            }
        }
        return md.digest()
    }

    private fun hashLocal(context: Context, id: Long): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        openSong(context, id).use { inp ->
            val buf = ByteArray(BUF)
            while (true) {
                val r = inp.read(buf)
                if (r < 0) break
                md.update(buf, 0, r)
            }
        }
        return md.digest()
    }

    private fun hashRemote(disk: DiskShare, path: String, cancelled: () -> Boolean): ByteArray = hashRemoteFrom(disk, path, 0L, cancelled)

    /** SHA-256 of the NAS file at [path] without its first [skip] bytes (0 = the whole file). Paced like every other read from the NAS. */
    private fun hashRemoteFrom(disk: DiskShare, path: String, skip: Long, cancelled: () -> Boolean): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        val f = disk.openFile(
            path,
            EnumSet.of(AccessMask.GENERIC_READ),
            EnumSet.noneOf(FileAttributes::class.java),
            EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ),
            SMB2CreateDisposition.FILE_OPEN,
            EnumSet.noneOf(SMB2CreateOptions::class.java),
        )
        try {
            f.inputStream.use { inp ->
                val buf = ByteArray(NetBudget.CHUNK)
                var toSkip = skip
                while (true) {
                    if (cancelled()) throw IOException("Cancelled")
                    NetBudget.bulk.acquireBlocking(buf.size)
                    val r = inp.read(buf)
                    if (r < 0) break
                    var from = 0
                    if (toSkip > 0) {
                        from = minOf(toSkip, r.toLong()).toInt()
                        toSkip -= from
                    }
                    if (r > from) md.update(buf, from, r - from)
                }
            }
        } finally {
            try { f.close() } catch (_: Exception) {}
        }
        return md.digest()
    }

    // ------------------------------------------------------------ covers

    /**
     * Looks at every album folder the ledger says songs were copied to, and writes a `cover.jpg` into the ones that have neither a
     * `cover.jpg` nor a `folder.jpg`. At most [MAX_COVER_TRIES] folders without a cover are tried per call; the rest wait for the next run.
     * Folders of songs with no album name (the "Singles" folder) or Zemer's "Other songs" are left alone: their songs are different
     * albums, so one picture would be wrong. A folder no picture was found for is not tried again for [COVER_RETRY_MS] unless
     * [force] (Copy now). Only songs still on the tablet can be looked at for a picture inside them. Call only while holding [runLock].
     *
     * Dec 16: a folder that isn't on the NAS (moved or removed by hand after its songs were copied) is not tried at all: writing a cover
     * there only failed with "path not found", one error line per folder on every run. They are counted and said once ([lastGoneLogged]);
     * Check the NAS for missing songs, then Copy now, puts the songs (and then the cover) back.
     * Never throws (except for a cancelled coroutine).
     */
    private suspend fun sweepCovers(
        context: Context, disk: DiskShare, songs: List<LocalSong>, l: ZemerNasPlan.Ledger, force: Boolean, cancelled: () -> Boolean,
    ) {
        val byFolder = LinkedHashMap<String, MutableList<LocalSong>>()
        for (s in songs) {
            if (!l.isCopied(s)) continue
            val p = l.entries[s.id]?.path ?: continue
            val f = p.substringBeforeLast('\\', "")
            if (f.isEmpty()) continue
            byFolder.getOrPut(f) { ArrayList() } += s
        }
        val index = CoverIndex.ofZemerLibrary()
        val now = System.currentTimeMillis()
        var tried = 0
        var written = 0
        var without = 0
        var gone = 0
        for ((f, list) in byFolder) {
            if (cancelled() || tried >= MAX_COVER_TRIES) break
            if (f in hasCover) continue
            if (list.all { CoverNames.isSingles(it.album) }) continue
            if (!force && (noCoverAt[f]?.let { now - it < COVER_RETRY_MS } == true)) continue
            try {
                // The album folder itself is gone: nothing to put a cover in.
                if (!disk.folderExists(f)) {
                    gone++
                    continue
                }
                if (RipNas.exists(disk, RipNas.join(f, "cover.jpg")) || RipNas.exists(disk, RipNas.join(f, "folder.jpg"))) {
                    hasCover += f
                    continue
                }
                tried++
                if (writeCover(context, disk, f, list, index, cancelled)) written++ else without++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                without++
                EventLog.log(TAG, "Couldn't write the cover in \"" + f.substringAfterLast('\\') + "\": " + RipNas.friendly(e))
            }
        }
        if (tried > 0) EventLog.log(TAG, "Covers: $written written, $without without a picture (of $tried album folders that had none)")
        if (gone > 0 && gone != lastGoneLogged) {
            lastGoneLogged = gone
            EventLog.log(
                TAG,
                "Covers: $gone album folder(s) the songs were copied to aren't on the NAS any more (moved or removed). No cover is tried for them. " +
                    "Tap Check the NAS for missing songs, then Copy now, to copy them again."
            )
        }
        if (gone == 0) lastGoneLogged = 0
    }

    /** cover.jpg for an album folder that has none ([ZemerCovers.find] says where the picture comes from). True when it was written. */
    private suspend fun writeCover(
        context: Context, disk: DiskShare, folder: String, songs: List<LocalSong>, index: CoverIndex, cancelled: () -> Boolean,
    ): Boolean {
        val path = RipNas.join(folder, "cover.jpg")
        val name = folder.substringAfterLast('\\')
        val bmp = ZemerCovers.find(context, songs, index)
        if (bmp == null) {
            // Said once per folder (not on every retry).
            if (!noCoverAt.containsKey(folder)) {
                EventLog.log(TAG, "No picture found for the album in \"$name\" (none inside its songs, none Zemer shows for it, none saved from another copy)")
            }
            noCoverAt[folder] = System.currentTimeMillis()
            return false
        }
        val bytes = ByteArrayOutputStream().use { o ->
            ArtDiskCache.fitTo(bmp, 1000).compress(Bitmap.CompressFormat.JPEG, 90, o)
            o.toByteArray()
        }
        if (bytes.isEmpty()) {
            noCoverAt[folder] = System.currentTimeMillis()
            return false
        }
        RipNas.write(disk, path, cancelled) { it.write(bytes) }
        noCoverAt.remove(folder)
        hasCover += folder
        EventLog.log(TAG, "Cover written in \"$name\"")
        return true
    }

    // ------------------------------------------------------------ removing from the tablet

    /**
     * The songs that may be removed from the tablet now: their NAS copy was read back and matched, they are unchanged on the tablet, and
     * the NAS still has the file at the right size (asked again here, just before). Empty on any doubt. Never call on the main thread.
     */
    suspend fun deletable(context: Context): List<Uri> = withContext(Dispatchers.IO) {
        load()
        val songs = localSongs(context)
        val l = ledger()
        val candidates = songs.filter { l.mayDelete(it) }
        if (candidates.isEmpty()) return@withContext emptyList()
        val dest = RipPrefs.current()
        val pw = RipPrefs.password() ?: return@withContext emptyList()
        try {
            RipNas.connect(dest, pw).use { link ->
                candidates.filter { s ->
                    val e = l.entries[s.id] ?: return@filter false
                    // The size of what is on the NAS: the same as the tablet's file, or the MP3's size when the song was converted.
                    try { RipNas.exists(link.disk, e.path) && RipNas.sizeOf(link.disk, e.path) == e.nasSize } catch (_: Exception) { false }
                }.take(500).map { contentUri(it.id) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            set("Couldn't check the NAS before removing: " + RipNas.friendly(e))
            emptyList()
        } finally {
            pw.fill('\u0000')
        }
    }

    /** After Android removed songs: the library is read again so the albums play from the NAS. */
    fun afterDelete(context: Context, removed: Int) {
        EventLog.log(TAG, "Removed $removed song(s) from the tablet after copying them to the NAS")
        set("Removed $removed song(s) from the tablet.")
        val app = context.applicationContext
        scope.launch {
            try { MusicPlayer.loadLibrary(app, force = true) } catch (e: CancellationException) { throw e } catch (_: Throwable) {}
            refreshNow(app)
        }
    }

    /** Fills in the counts on the card without copying anything. */
    fun refreshCounts(context: Context) {
        val app = context.applicationContext
        scope.launch { refreshNow(app) }
    }

    private fun refreshNow(app: Context) {
        updateCounts(localSongs(app))
    }

    private fun updateCounts(songs: List<LocalSong>) {
        val l = ledger()
        _status.value = _status.value.copy(
            onTablet = songs.size, copied = songs.count { l.onNas(it) }, deletable = songs.count { l.mayDelete(it) },
            ogg = songs.count { l.copiedAsOriginal(it) },
            noMp3 = if (mp3Only(_config.value)) heldBack(songs, l) else 0,
        )
    }
}
