package app.camdeck.kiosk

import android.app.admin.DeviceAdminReceiver
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.os.SystemClock
import app.camdeck.AppState
import app.camdeck.data.Prefs
import app.camdeck.util.EventLog

/** Starts the display after a reboot or an app update. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // The receiver is exported (Android needs that for boot broadcasts), so any app could send
        // it an intent. Only the system broadcasts listed in the manifest may open the display.
        if (intent.action !in BOOT_ACTIONS) return
        EventLog.log("Boot", "Received ${intent.action}")
        if (!Prefs.current.startOnBoot) return
        Watchdog.ensureService(context, "boot")
        // Opening an activity from the background works when "Display over other apps" is allowed,
        // or automatically when CamDeck is the Home app.
        Watchdog.launchMain(context, "boot")
    }

    companion object {
        val BOOT_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.intent.action.QUICKBOOT_POWERON",
        )
    }
}

/**
 * Periodic safety net scheduled with AlarmManager (about every 15 minutes).
 *
 * It always brings CamDeck back from other apps (Tapo, a browser, ...): people won't find their own
 * way back. It uses the same rules as the keep-alive service's 10-second check, so it:
 *  - waits the "Come back after" time from when CamDeck was left, instead of pulling someone out
 *    of another app seconds after they opened it;
 *  - does nothing while CamDeck is still started underneath one of its own pop-ups (permission
 *    prompts, USB permission). Reopening with CLEAR_TOP there would close the prompt;
 *  - does nothing while the screen is off: opening an activity turns the screen on, and the 10-second
 *    check brings CamDeck back as soon as the screen is on again.
 */
class WatchdogReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Watchdog.ensureService(context, "alarm")
        CrashGuard.maybeAutoExit()
        val s = Prefs.current
        if (!s.autoReturn || AppState.isSuppressed()) return
        if (AppState.resumed || AppState.activityStarted.value) return
        val now = SystemClock.elapsedRealtime()
        if (AppState.lastLeftAt != 0L && now - AppState.lastLeftAt < s.autoReturnSeconds * 1000L) return
        val pm = context.getSystemService(PowerManager::class.java)
        if (pm != null && !pm.isInteractive) return
        AppState.lastLeftAt = now
        Watchdog.launchMain(context, "alarm")
    }
}

/** Device-owner admin component (only active if you set it up with adb). */
class AdminReceiver : DeviceAdminReceiver()

/**
 * Escape hatch over adb. The receiver requires android.permission.DUMP, which only the shell has,
 * so other apps on the tablet can't trigger these.
 */
class AdminCommandReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            "app.camdeck.RESET_PIN" -> {
                Prefs.update { it.copy(pin = "") }
                EventLog.log("Admin", "PIN cleared over adb")
            }
            "app.camdeck.EXIT_KIOSK" -> {
                AppState.suppressAutoReturn(30 * 60_000L)
                KioskHelper.releaseLockTask(context)
                EventLog.log("Admin", "Kiosk paused for 30 minutes over adb")
            }
            "app.camdeck.CLEAR_DEVICE_OWNER" -> {
                KioskHelper.removeDeviceOwner(context)
                EventLog.log("Admin", "Device owner removed over adb")
            }
        }
    }
}
