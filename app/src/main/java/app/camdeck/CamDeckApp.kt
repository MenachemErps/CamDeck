package app.camdeck

import android.app.Application
import android.util.Log
import app.camdeck.data.AutoBackup
import app.camdeck.data.Prefs
import app.camdeck.kiosk.CrashGuard
import app.camdeck.kiosk.Notifications
import app.camdeck.kiosk.Watchdog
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
        EventLog.log("App", "Process started (v${BuildConfig.VERSION_NAME})")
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
