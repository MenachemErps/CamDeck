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
import app.camdeck.util.EventLog

/** Keeps the process active, holds a Wi-Fi lock and returns the display after it leaves the screen. */
class KeepAliveService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var wifiLock: WifiManager.WifiLock? = null

    /** What the notification says is wrong right now (null = nothing), so it is only redrawn when that changes. */
    private var shownProblem: String? = null

    private val tick = object : Runnable {
        override fun run() {
            try { ensureWifiLock() } catch (_: Exception) {}
            try { updateProblem() } catch (_: Exception) {}
            try { check() } catch (e: Exception) { EventLog.log("KeepAlive", "Check failed: ${e.message}") }
            handler.postDelayed(this, 10_000)
        }
    }

    override fun onCreate() {
        super.onCreate()
        goForeground()
        acquireWifiLock()
        EventLog.log("KeepAlive", "Service started")
        handler.postDelayed(tick, 5_000)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        goForeground()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun goForeground() {
        try {
            val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
            ServiceCompat.startForeground(this, Notifications.KEEPALIVE_ID, Notifications.keepAlive(this, shownProblem), type)
        } catch (e: Exception) {
            EventLog.log("KeepAlive", "startForeground failed: ${e.message}")
        }
    }

    /**
     * Says in the notification (and the log) when CamDeck can't open itself again after another app, e.g. Tapo, was in front: without
     * "Display over other apps" Android quietly refuses, and the tablet would stay in Tapo.
     */
    private fun updateProblem() {
        val p = KioskHelper.returnProblem(this)
        if (p == shownProblem) return
        shownProblem = p
        if (p != null) EventLog.log("KeepAlive", "Can't return to CamDeck by itself: " + p)
        else EventLog.log("KeepAlive", "CamDeck can return by itself again")
        goForeground()
    }

    @Suppress("DEPRECATION")
    private fun acquireWifiLock() {
        try {
            val wm = applicationContext.getSystemService(WifiManager::class.java) ?: return
            val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
            wifiLock = wm.createWifiLock(mode, "CamDeck:stream").apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (e: Exception) {
            EventLog.log("KeepAlive", "Wi-Fi lock failed: ${e.message}")
        }
    }

    private fun ensureWifiLock() {
        val l = wifiLock ?: return
        if (!l.isHeld) {
            l.acquire()
            EventLog.log("KeepAlive", "Wi-Fi lock was dropped; took it again")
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
        try { wifiLock?.release() } catch (_: Exception) {}
        EventLog.log("KeepAlive", "Service stopped")
        super.onDestroy()
    }
}
