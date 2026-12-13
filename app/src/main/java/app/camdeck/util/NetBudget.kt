package app.camdeck.util

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.SystemClock
import kotlinx.coroutines.delay
import java.util.concurrent.ConcurrentHashMap

/**
 * Keeps the camera video first on a weak Wi-Fi link. Everything else CamDeck downloads can wait a
 * few seconds; the live picture can't.
 *
 *  - Every camera reports whether its picture is healthy ([report]). While one is starting,
 *    reconnecting or frozen, the video is "struggling" ([videoStruggling]).
 *  - Small background requests (weather, zmanim, Hebcal, update check) call [awaitQuiet] first:
 *    they wait until the cameras are live and settled (up to a limit), so they never land on top
 *    of a stream that is just opening and buffering its first keyframe.
 *  - Big transfers (next music track, Immich pictures, app update download, music art) go through
 *    [bulk]: one shared, smooth rate limit for all of them together, cut to a trickle while the
 *    video is struggling. Before, each of these ran at full Wi-Fi speed and could crowd out the
 *    video for seconds at a time.
 *  - Music that is playing right now goes through [playback]: faster than any music file needs,
 *    but never a full-speed burst.
 *  - While cameras are on screen, a low-latency Wi-Fi lock keeps Android's Wi-Fi power saving
 *    from adding delay and jitter to the stream ([holdWifi]).
 *
 * With "Background network pacing" switched on in Settings > Diagnostics > More logging ([DebugLog]), it writes when a camera's
 * picture goes live or not, how long a background request waited for the video, and when a transfer is slowed. Off, that costs nothing.
 */
object NetBudget {
    /** Camera key → elapsedRealtime since when its picture has been healthy (0 = not healthy). */
    private val cams = ConcurrentHashMap<String, Long>()

    /** A camera only counts as settled after its picture has been live this long. */
    private const val SETTLE_MS = 8_000L

    /** Called by each camera session whenever its health changes. [healthy] = live picture. */
    fun report(key: String, healthy: Boolean) {
        val before = cams[key]
        if (healthy) cams.compute(key) { _, v -> if (v == null || v == 0L) SystemClock.elapsedRealtime() else v }
        else cams[key] = 0L
        val wasHealthy = before != null && before != 0L
        if (wasHealthy != healthy) {
            DebugLog.d(DebugArea.NETWORK) {
                "Camera " + key.take(12) + ": " + (if (healthy) "the picture is live" else "the picture is not live (background requests wait for it)")
            }
        }
    }

    /** The camera stopped (screen off, removed, offline for good): it no longer holds anything back. */
    fun forget(key: String) {
        cams.remove(key)
    }

    /** True while any running camera is starting, reconnecting, frozen, or live for less than a few seconds. */
    val videoStruggling: Boolean
        get() {
            val now = SystemClock.elapsedRealtime()
            return cams.values.any { since -> since == 0L || now - since < SETTLE_MS }
        }

    /** How many running cameras are not settled yet (for the detailed log). */
    private fun notSettled(): Int {
        val now = SystemClock.elapsedRealtime()
        return cams.values.count { since -> since == 0L || now - since < SETTLE_MS }
    }

    /**
     * Waits until the video is settled, at most [maxWaitMs]. For background requests that can run
     * a little later. Never waits forever: a camera that stays down (for example during a
     * 10-minute firmware update) doesn't stop the weather or zmanim from loading.
     */
    suspend fun awaitQuiet(maxWaitMs: Long = 45_000L) {
        val start = SystemClock.elapsedRealtime()
        val until = start + maxWaitMs
        var waited = false
        while (videoStruggling && SystemClock.elapsedRealtime() < until) {
            waited = true
            delay(1_000)
        }
        if (waited) {
            DebugLog.d(DebugArea.NETWORK) {
                "A background request waited " + (SystemClock.elapsedRealtime() - start) + " ms for the video to settle (" + notSettled() +
                    " camera(s) not settled)" + (if (videoStruggling) " and went ahead anyway after the " + maxWaitMs / 1000 + " s limit" else "")
            }
        }
    }

    /**
     * A smooth byte-rate limit (token bucket). [normal] bytes per second while the video is fine,
     * [struggling] while it isn't. The bucket holds at most a quarter second of data, so a transfer
     * is spread out evenly instead of arriving in bursts. [label] only names it in the detailed log.
     */
    class Limiter(private val normal: Long, private val struggling: Long, private val label: String = "A") {
        private var available = 0.0
        private var last = SystemClock.elapsedRealtime()

        /** Takes [bytes] from the bucket; returns how long to wait (ms) before sending them. */
        @Synchronized
        private fun reserve(bytes: Int): Long {
            val rate = (if (videoStruggling) struggling else normal).coerceAtLeast(1L).toDouble()
            val now = SystemClock.elapsedRealtime()
            available = minOf(rate / 4.0, available + (now - last) * rate / 1000.0)
            last = now
            available -= bytes
            return if (available >= 0) 0L else (-available * 1000.0 / rate).toLong()
        }

        /** A long wait (the trickle rate while the video struggles) is worth a line in the detailed log; short ones are normal pacing. */
        private fun noteWait(w: Long, bytes: Int) {
            if (w >= 250L) {
                DebugLog.d(DebugArea.NETWORK) {
                    label + " transfer paced: waiting " + w + " ms before the next " + bytes / 1024 + " KB piece" +
                        (if (videoStruggling) " (the video is struggling, so the trickle rate applies)" else "")
                }
            }
        }

        /** For blocking reader threads (Media3 data sources, plain streams). */
        fun acquireBlocking(bytes: Int) {
            val w = reserve(bytes)
            if (w > 0) {
                noteWait(w, bytes)
                try { Thread.sleep(w) } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
            }
        }

        /** For coroutines. */
        suspend fun acquire(bytes: Int) {
            val w = reserve(bytes)
            if (w > 0) {
                noteWait(w, bytes)
                delay(w)
            }
        }
    }

    /**
     * All background downloads together: about 3 Mbit/s normally, 0.5 Mbit/s while the video is
     * struggling (a trickle, not a stop, so servers don't time out).
     */
    val bulk = Limiter(normal = 384L * 1024, struggling = 64L * 1024, label = "A background")

    /**
     * Music being played from a network share: about 6 Mbit/s normally (several times what even a
     * hi-res FLAC file needs), 2 Mbit/s while the video is struggling (still above any music file's
     * bit rate, so the music never stutters).
     */
    val playback = Limiter(normal = 768L * 1024, struggling = 256L * 1024, label = "A music")

    /** Read size for paced transfers: small pieces keep the pacing smooth. */
    const val CHUNK = 64 * 1024

    // ------------------------------------------------------------ Wi-Fi power saving

    private var wifiLock: WifiManager.WifiLock? = null
    private val holders = HashSet<String>()

    /**
     * While any camera is playing, keep Wi-Fi out of power-save mode. In power-save the tablet's
     * Wi-Fi radio naps between beacons and packets wait for it, which shows up as a jerky,
     * lagging picture on an otherwise good link.
     */
    @Synchronized
    fun holdWifi(context: Context, key: String) {
        holders.add(key)
        if (wifiLock?.isHeld == true) return
        try {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
            @Suppress("DEPRECATION")
            val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
            val lock = wifiLock ?: wm.createWifiLock(mode, "CamDeck:video").apply { setReferenceCounted(false) }
            lock.acquire()
            wifiLock = lock
        } catch (e: Exception) {
            EventLog.log("Net", "Couldn't keep Wi-Fi in low-latency mode: ${e.javaClass.simpleName}")
        }
    }

    @Synchronized
    fun releaseWifi(key: String) {
        holders.remove(key)
        if (holders.isEmpty()) try { wifiLock?.let { if (it.isHeld) it.release() } } catch (_: Exception) {}
    }
}
