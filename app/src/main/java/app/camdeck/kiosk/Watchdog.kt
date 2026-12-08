package app.camdeck.kiosk

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.core.content.ContextCompat
import app.camdeck.AppState
import app.camdeck.ui.MainActivity
import app.camdeck.util.EventLog

object Watchdog {
    /** Every ~15 minutes, make sure the keep-alive service is running. */
    fun schedulePeriodic(context: Context) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getBroadcast(
            context, 1, Intent(context, WatchdogReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        am.setInexactRepeating(
            AlarmManager.ELAPSED_REALTIME_WAKEUP,
            SystemClock.elapsedRealtime() + AlarmManager.INTERVAL_FIFTEEN_MINUTES,
            AlarmManager.INTERVAL_FIFTEEN_MINUTES,
            pi
        )
    }

    /** Used by the crash handler to reopen the display after the process dies. */
    fun scheduleRelaunch(context: Context, delayMs: Long) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getActivity(
            context, 2,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + delayMs, pi)
    }

    fun ensureService(context: Context, reason: String) {
        try {
            ContextCompat.startForegroundService(context, Intent(context, KeepAliveService::class.java))
        } catch (e: Exception) {
            EventLog.log("Watchdog", "Could not start keep-alive service ($reason): ${e.javaClass.simpleName} ${e.message}")
        }
    }

    fun launchMain(context: Context, reason: String) {
        if (reason != "boot" && CrashGuard.holdingRelaunch()) return
        // Do not open a second activity when the display is already started. A system dialog
        // may pause onResume without removing the activity from the visible screen.
        if (reason == "auto-return" && (AppState.resumed || AppState.activityStarted.value || AppState.isSuppressed())) return
        try {
            context.startActivity(
                Intent(context, MainActivity::class.java).addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                )
            )
            // startActivity returning does not prove Android actually foregrounded the window.
            EventLog.log("Watchdog", "Requested display foreground ($reason)")
        } catch (e: Exception) {
            EventLog.log("Watchdog", "Could not open display ($reason): ${e.message}")
        }
    }
}
