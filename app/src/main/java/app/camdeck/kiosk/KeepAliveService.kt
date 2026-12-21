package app.camdeck.kiosk

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.ServiceCompat
import app.camdeck.AppState
import app.camdeck.data.Prefs
import app.camdeck.music.MusicPlayer
import app.camdeck.player.LiveSessions
import app.camdeck.util.EventLog

/**
 * Keeps the process active, holds a Wi-Fi lock and returns the display after it leaves the screen.
 *
 * A failed start (review KS-1): the service is started with startForegroundService, so Android requires startForeground within a few
 * seconds. When that call fails (Android refused it, for example while the app is in the background on newer versions), the failure
 * used to be logged and the service went on running as a background service; Android then ended the app with "did not start in time",
 * which counted as a crash. Now the service stops itself cleanly. Nothing is lost: the watchdog alarm ([Watchdog.ensureService]), the
 * app opening and a reboot all start it again, and auto-return comes back with it.
 */
class KeepAliveService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var wifiLock: WifiManager.WifiLock? = null

    /** What the notification says is wrong right now (null = nothing), so it is only redrawn when that changes. */
    private var shownProblem: String? = null

    /** True once startForeground has worked in this run of the service. */
    private var foreground = false

    private val tick = object : Runnable {
        override fun run() {
            try { updateWifiLock() } catch (_: Exception) {}
            try { updateProblem() } catch (_: Exception) {}
            try { check() } catch (e: Exception) { EventLog.log("KeepAlive", "Check failed: ${e.message}") }
            handler.postDelayed(this, 10_000)
        }
    }

    override fun onCreate() {
        super.onCreate()
        if (!goForeground()) {
            giveUp()
            return
        }
        updateWifiLock()
        EventLog.log("KeepAlive", "Service started")
        handler.postDelayed(tick, 5_000)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Every start must reach startForeground again (Android checks each startForegroundService call).
        if (!goForeground()) {
            giveUp()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /** Shows the notification and makes this a foreground service. Returns false when Android refused. Never throws. */
    private fun goForeground(): Boolean {
        return try {
            val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
            ServiceCompat.startForeground(this, Notifications.KEEPALIVE_ID, Notifications.keepAlive(this, shownProblem), type)
            foreground = true
            true
        } catch (e: Exception) {
            EventLog.log("KeepAlive", "startForeground failed: ${e.javaClass.simpleName} ${e.message}")
            false
        }
    }

    /** A start that couldn't become a foreground service: stop cleanly; the watchdog alarm starts it again later. */
    private fun giveUp() {
        EventLog.log("KeepAlive", "Couldn't run in the foreground; stopping and trying again at the next watchdog check")
        handler.removeCallbacks(tick)
        try { stopSelf() } catch (_: Exception) {}
    }

    /**
     * Says in the notification (and the log) when CamDeck can't open itself again after another app, e.g. Tapo, was in front: without
     * "Display over other apps" Android quietly refuses, and the tablet would stay in Tapo.
     * Redrawing the notification of a service that is already in the foreground can fail without harm, so a failure here doesn't stop it.
     */
    private fun updateProblem() {
        val p = KioskHelper.returnProblem(this)
        if (p == shownProblem) return
        shownProblem = p
        if (p != null) EventLog.log("KeepAlive", "Can't return to CamDeck by itself: " + p)
        else EventLog.log("KeepAlive", "CamDeck can return by itself again")
        goForeground()
    }

    private fun shouldHoldWifiLock(): Boolean {
        if (Prefs.current.alwaysHoldWifiLock) return true
        return LiveSessions.anyRunning() || MusicPlayer.state.value.playing
    }

    @Suppress("DEPRECATION")
    private fun ensureWifiLockInstance(): WifiManager.WifiLock? {
        wifiLock?.let { return it }
        return try {
            val wm = applicationContext.getSystemService(WifiManager::class.java) ?: return null
            val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
            wm.createWifiLock(mode, "CamDeck:stream").apply {
                setReferenceCounted(false)
            }.also { wifiLock = it }
        } catch (e: Exception) {
            EventLog.log("KeepAlive", "Wi-Fi lock failed: ${e.message}")
            null
        }
    }

    private fun updateWifiLock() {
        if (shouldHoldWifiLock()) {
            val l = ensureWifiLockInstance() ?: return
            if (!l.isHeld) {
                l.acquire()
            }
        } else {
            val l = wifiLock ?: return
            if (l.isHeld) {
                l.release()
            }
        }
    }

    private fun check() {
        val s = Prefs.current
        if (!s.autoReturn || AppState.isSuppressed()) return
        // A visible activity may be paused by a system dialog or another transient window.
        // Do not repeatedly launch another MainActivity while CamDeck is still on screen.
        if (AppState.resumed || AppState.activityStarted.value) return
        val now = SystemClock.elapsedRealtime()
        if (AppState.lastLeftAt != 0L && now - AppState.lastLeftAt < s.autoReturnSeconds * 1000L) return
        val pm = getSystemService(PowerManager::class.java)
        if (pm != null && !pm.isInteractive) return
        AppState.lastLeftAt = now
        Watchdog.launchMain(this, "auto-return")
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        try { wifiLock?.let { if (it.isHeld) it.release() } } catch (_: Exception) {}
        if (foreground) EventLog.log("KeepAlive", "Service stopped")
        super.onDestroy()
    }
}
