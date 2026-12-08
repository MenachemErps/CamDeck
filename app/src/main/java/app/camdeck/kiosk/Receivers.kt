package app.camdeck.kiosk

import android.app.admin.DeviceAdminReceiver
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.camdeck.AppState
import app.camdeck.data.Prefs
import app.camdeck.util.EventLog

/** Starts the display after a reboot or an app update. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        EventLog.log("Boot", "Received ${intent.action}")
        if (!Prefs.current.startOnBoot) return
        Watchdog.ensureService(context, "boot")
        // Opening an activity from the background works when "Display over other apps" is allowed,
        // or automatically when CamDeck is the Home app.
        Watchdog.launchMain(context, "boot")
    }
}

/** Periodic safety net scheduled with AlarmManager. */
class WatchdogReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Watchdog.ensureService(context, "alarm")
        val s = Prefs.current
        if (s.autoReturn && !AppState.resumed && !AppState.isSuppressed()) {
            Watchdog.launchMain(context, "alarm")
        }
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
