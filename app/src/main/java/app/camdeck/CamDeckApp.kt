package app.camdeck

import android.app.Application
import android.util.Log
import app.camdeck.data.AutoBackup
import app.camdeck.data.PlayerEngine
import app.camdeck.data.Prefs
import app.camdeck.kiosk.CrashGuard
import app.camdeck.kiosk.Notifications
import app.camdeck.kiosk.Watchdog
import app.camdeck.lights.LightSync
import app.camdeck.player.VlcEngine
import app.camdeck.util.EventLog
import app.camdeck.util.NetworkMonitor

class CamDeckApp : Application() {
    override fun onCreate() {
        super.onCreate()
        EventLog.init(this)
        CrashGuard.init(this)
        installCrashHandler()
        Prefs.init(this)
        NetworkMonitor.init(this)
        Notifications.ensureChannel(this)
        Watchdog.schedulePeriodic(this)
        // Backup file in Download/CamDeck and daily calendar re-sync (each has a switch in Settings).
        AutoBackup.start(this)
        // Shabbos lighting: keeps the Kasa switches' own schedules matching the plan (when turned on).
        try {
            LightSync.start(this)
        } catch (e: Throwable) {
            EventLog.log("Lights", "Couldn't start: ${e.javaClass.simpleName} ${e.message}")
        }
        warmUpVideo()
        EventLog.log("App", "Process started (v${BuildConfig.VERSION_NAME})")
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
            previous?.uncaughtException(thread, error)
        }
    }
}
