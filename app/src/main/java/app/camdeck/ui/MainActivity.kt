package app.camdeck.ui

import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import app.camdeck.AppState
import app.camdeck.data.AppSettings
import app.camdeck.data.OrientationMode
import app.camdeck.data.Prefs
import app.camdeck.kiosk.CrashGuard
import app.camdeck.kiosk.KioskHelper
import app.camdeck.kiosk.Watchdog
import app.camdeck.music.MusicPlayer
import app.camdeck.rip.RipRunner
import app.camdeck.spotify.SpotifyAuth
import app.camdeck.util.EventLog
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Calendar

class MainActivity : ComponentActivity() {
    lateinit var widgetHost: WidgetHostManager
        private set

    companion object {
        /**
         * How many MainActivity instances are between onStart and onStop (main thread only).
         * AppState.activityStarted used to be a plain true/false set by whichever instance ran last.
         * If Android ever stops an older instance after a newer one has started (a relaunch from the
         * watchdog, Home, a crash restart), the old onStop set it to false while the display was on
         * screen, and every camera stopped and sat idle ("PAUSED") until the app went to the
         * background and back. Counting instances means only the last one leaving turns it off.
         */
        private var startedInstances = 0
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        widgetHost = WidgetHostManager(this)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        hideSystemBars()

        // Kiosk: the back button never leaves the display (Compose screens handle their own back).
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {}
        })

        Watchdog.ensureService(this, "activity")
        // Ripped CDs that were still waiting to be saved to the network when CamDeck last stopped carry on now.
        RipRunner.resume(applicationContext)
        // The music player's watcher (the Shabbos / Yom Tov lock, and the connection to the Zemer app that the lock and the approved-artist
        // gate rely on) starts with the app, not only when the music tile or the player is first drawn: without it, music started in the Zemer
        // app would not be stopped for Shabbos on a screen that has no music tile.
        try {
            MusicPlayer.init(applicationContext)
        } catch (e: Exception) {
            EventLog.log("Music", "Couldn't start the music watcher: " + e.javaClass.simpleName)
        }
        applySettings(Prefs.current)
        lifecycleScope.launch { Prefs.settings.collect { applySettings(it) } }
        lifecycleScope.launch {
            while (true) {
                delay(60_000)
                applyBrightness(Prefs.current)
            }
        }

        setContent {
            CamDeckTheme {
                AppRoot(this)
            }
        }
        EventLog.log("UI", "Display opened")
        // Android restarted CamDeck while the browser was open for the Spotify sign-in: the answer is in the launch intent.
        SpotifyAuth.handleRedirect(applicationContext, intent?.data)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        SpotifyAuth.handleRedirect(applicationContext, intent.data)
        hideSystemBars()
    }

    override fun onStart() {
        super.onStart()
        startedInstances++
        if (!AppState.activityStarted.value) EventLog.log("UI", "Display visible; cameras starting")
        AppState.activityStarted.value = true
        // Safe mode after repeated crashes: Android widgets are not loaded at all.
        if (!CrashGuard.safeMode) widgetHost.startListening()
    }

    override fun onResume() {
        super.onResume()
        AppState.resumed = true
        AppState.resumeTick.value = AppState.resumeTick.value + 1
        hideSystemBars()
        maybeLockTask()
    }

    override fun onPause() {
        super.onPause()
        AppState.resumed = false
        AppState.lastLeftAt = SystemClock.elapsedRealtime()
    }

    override fun onStop() {
        super.onStop()
        startedInstances = (startedInstances - 1).coerceAtLeast(0)
        if (startedInstances == 0) {
            if (AppState.activityStarted.value) EventLog.log("UI", "Display hidden; cameras paused")
            AppState.activityStarted.value = false
        } else {
            EventLog.log("UI", "An older display window stopped while another is still showing; cameras keep running")
        }
        widgetHost.stopListening()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    @Deprecated("Needed for AppWidgetHost configure results")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        widgetHost.onActivityResult(requestCode, resultCode, data)
    }

    fun hideSystemBars() {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun maybeLockTask() {
        val s = Prefs.current
        if (!s.autoLockTask || AppState.isSuppressed()) return
        if (!KioskHelper.isDeviceOwner(this)) return
        KioskHelper.applyOwnerPolicies(this)
        if (!KioskHelper.isInLockTask(this)) {
            try {
                startLockTask()
                EventLog.log("Kiosk", "Lock task mode on")
            } catch (e: Exception) {
                EventLog.log("Kiosk", "startLockTask failed: ${e.message}")
            }
        }
    }

    private fun applySettings(s: AppSettings) {
        val wanted = when (s.orientation) {
            OrientationMode.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            OrientationMode.LANDSCAPE_LOCKED -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            OrientationMode.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            OrientationMode.AUTO -> ActivityInfo.SCREEN_ORIENTATION_FULL_USER
        }
        if (requestedOrientation != wanted) requestedOrientation = wanted
        applyBrightness(s)
    }

    private fun applyBrightness(s: AppSettings) {
        val value = when {
            s.nightDim && isNight(s) -> s.nightBrightnessPct.coerceIn(1, 100) / 100f
            s.dayBrightnessPct in 1..100 -> s.dayBrightnessPct / 100f
            else -> WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
        val lp = window.attributes
        if (lp.screenBrightness != value) {
            lp.screenBrightness = value
            window.attributes = lp
        }
    }

    private fun isNight(s: AppSettings): Boolean {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val start = s.nightStartHour
        val end = s.nightEndHour
        return when {
            start == end -> false
            start < end -> h in start until end
            else -> h >= start || h < end
        }
    }
}
