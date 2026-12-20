package app.camdeck

import android.app.Application
import android.os.Process
import android.util.Log
import app.camdeck.data.AutoBackup
import app.camdeck.data.PlayerEngine
import app.camdeck.data.Prefs
import app.camdeck.kiosk.CrashGuard
import app.camdeck.kiosk.Notifications
import app.camdeck.kiosk.Watchdog
import app.camdeck.lights.LightSync
import app.camdeck.music.ZemerNasCopy
import app.camdeck.spotify.SpotifyRemote
import app.camdeck.player.VlcEngine
import app.camdeck.util.EventLog
import app.camdeck.util.NetworkMonitor
import kotlin.system.exitProcess

class CamDeckApp : Application() {
    override fun onCreate() {
        super.onCreate()
        EventLog.init(this)
        CrashGuard.init(this)
        installCrashHandler()
        // Settings are needed by everything else; if they can't load, crashing (and being counted by CrashGuard) is right.
        Prefs.init(this)
        // The rest are helpers. One of them failing at start-up must not stop the display from opening, and must not turn
        // into a crash on every start (which CrashGuard's safe mode can't skip, because none of them are widgets).
        startSafely("Network monitor") { NetworkMonitor.init(this) }
        startSafely("Notifications") { Notifications.ensureChannel(this) }
        startSafely("Watchdog alarm") { Watchdog.schedulePeriodic(this) }
        // Backup file in Download/CamDeck and daily calendar re-sync (each has a switch in Settings).
        startSafely("Auto backup") { AutoBackup.start(this) }
        // Shabbos lighting: keeps the Kasa switches' own schedules matching the plan (when turned on).
        startSafely("Lights") { LightSync.start(this) }
        // Zemer downloads to the NAS: every 6 hours, only while switched on in Settings \u2192 Music (off by default).
        startSafely("Zemer to NAS") { ZemerNasCopy.start(this) }
        startSafely("Spotify") { SpotifyRemote.start(this) }
        startSafely("Video warm-up") { warmUpVideo() }
        EventLog.log("App", "Process started (v${BuildConfig.VERSION_NAME})")
    }

    private inline fun startSafely(what: String, block: () -> Unit) {
        try {
            block()
        } catch (e: Throwable) {
            EventLog.log("App", "$what couldn't start: ${e.javaClass.simpleName} ${e.message}")
        }
    }

    /**
     * Starts the shared libVLC engine on a background thread while the app opens, so the first
     * camera doesn't have to build it on the main thread. Only when a camera uses VLC.
     */
    private fun warmUpVideo() {
        val app = this
        if (Prefs.current.cameras.none { it.enabled && it.engine == PlayerEngine.VLC }) return
        Thread({
            try {
                VlcEngine.get(app)
            } catch (e: Throwable) {
                EventLog.log("App", "Video engine warm-up failed: ${e.javaClass.simpleName}")
            }
        }, "vlc-warmup").apply { isDaemon = true }.start()
    }

    /**
     * Logs the crash, then reopens the display after a delay chosen by [CrashGuard]: 3 s normally,
     * longer (and in safe mode) when crashes keep repeating. Installed before settings are loaded,
     * so a crash caused by a bad stored setting is caught and counted too.
     *
     * The process must always end after a crash. Android's own handler does that; if there is no earlier handler
     * (some ROMs, or one replaced by a library), the process is ended here. Otherwise a crash on a background thread
     * would leave a half-broken app running that the relaunch alarm can't replace.
     */
    private fun installCrashHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val delay = CrashGuard.onCrash(error)
                EventLog.log(
                    "CRASH",
                    "${error.javaClass.simpleName}: ${error.message}\n" +
                        Log.getStackTraceString(error).take(1500)
                )
                EventLog.log("CRASH", "Reopening the display in ${delay / 1000}s" + if (delay > 3_000L) " (repeated crashes: safe mode)" else "")
                Watchdog.scheduleRelaunch(this, delay)
            } catch (_: Throwable) {
            }
            if (previous != null) {
                previous.uncaughtException(thread, error)
            } else {
                Process.killProcess(Process.myPid())
                exitProcess(10)
            }
        }
    }
}
