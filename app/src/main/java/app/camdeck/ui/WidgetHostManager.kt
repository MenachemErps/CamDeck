package app.camdeck.ui

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import app.camdeck.AppState
import app.camdeck.data.Prefs
import app.camdeck.data.WidgetSlot
import app.camdeck.util.EventLog
import kotlin.math.roundToInt

/** Hosts regular Android home-screen widgets in the grid and the classic dashboard. */
class WidgetHostManager(private val activity: ComponentActivity) {
    val manager: AppWidgetManager = AppWidgetManager.getInstance(activity)
    private val host = AppWidgetHost(activity.applicationContext, HOST_ID)

    private val bindLauncher = activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK && pendingId != -1) configureOrFinish(pendingId) else cancelPending()
    }

    data class Provider(val info: AppWidgetProviderInfo, val label: String, val appName: String)

    fun providers(): List<Provider> {
        val pm = activity.packageManager
        return try {
            manager.installedProviders.map { info ->
                val app = try {
                    pm.getApplicationLabel(pm.getApplicationInfo(info.provider.packageName, 0)).toString()
                } catch (_: Exception) { info.provider.packageName }
                Provider(info, info.loadLabel(pm) ?: "Widget", app)
            }.sortedWith(compareBy({ it.appName.lowercase() }, { it.label.lowercase() }))
        } catch (e: Exception) {
            EventLog.log("Widgets", "Could not list widgets: ${e.message}")
            emptyList()
        }
    }

    fun add(info: AppWidgetProviderInfo) {
        AppState.suppressAutoReturn(3 * 60_000L)
        // A widget left half-added by an earlier attempt is released first.
        cancelPending()
        val id = try {
            host.allocateAppWidgetId()
        } catch (e: Exception) {
            EventLog.log("Widgets", "Could not reserve a widget slot: ${e.message}")
            return
        }
        pendingId = id
        val allowed = try { manager.bindAppWidgetIdIfAllowed(id, info.provider) } catch (_: Exception) { false }
        if (allowed) {
            configureOrFinish(id)
        } else {
            val intent = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
            try { bindLauncher.launch(intent) } catch (e: Exception) {
                EventLog.log("Widgets", "Bind request failed: ${e.message}")
                cancelPending()
            }
        }
    }

    private fun configureOrFinish(id: Int) {
        val info = manager.getAppWidgetInfo(id)
        if (info?.configure != null) {
            try {
                host.startAppWidgetConfigureActivityForResult(activity, id, 0, REQ_CONFIGURE, null)
                return
            } catch (e: Exception) {
                EventLog.log("Widgets", "Configure screen failed, adding anyway: ${e.message}")
            }
        }
        finish(id)
    }

    fun onActivityResult(requestCode: Int, resultCode: Int) {
        if (requestCode != REQ_CONFIGURE) return
        if (resultCode == Activity.RESULT_OK && pendingId != -1) finish(pendingId) else cancelPending()
    }

    private fun finish(id: Int) {
        val info = manager.getAppWidgetInfo(id)
        val density = activity.resources.displayMetrics.density
        val minH = ((info?.minHeight ?: 0) / density).toInt()
        val height = (minH + 24).coerceIn(110, 420)
        Prefs.update { s -> if (s.widgets.any { it.id == id }) s else s.copy(widgets = s.widgets + WidgetSlot(id, height)) }
        EventLog.log("Widgets", "Added widget ${info?.provider?.flattenToShortString()}")
        pendingId = -1
    }

    private fun cancelPending() {
        val id = pendingId
        if (id != -1) {
            try { host.deleteAppWidgetId(id) } catch (_: Exception) {}
        }
        pendingId = -1
    }

    fun remove(id: Int) {
        try { host.deleteAppWidgetId(id) } catch (_: Exception) {}
        Prefs.update { s -> s.copy(widgets = s.widgets.filterNot { it.id == id }) }
    }

    fun createView(context: Context, id: Int): AppWidgetHostView? {
        val info = manager.getAppWidgetInfo(id) ?: return null
        return try {
            host.createView(context, id, info).apply {
                setPadding(0, 0, 0, 0)
                reportSizeChanges(this, id)
            }
        } catch (e: Exception) {
            EventLog.log("Widgets", "Could not create widget $id: ${e.message}")
            null
        }
    }

    /** Send the actual content area, not the legacy height setting or the grid cell count. */
    private fun reportSizeChanges(view: AppWidgetHostView, id: Int) {
        var lastSize: Pair<Int, Int>? = null
        val publish = Runnable {
            if (!view.isAttachedToWindow || view.width <= 0 || view.height <= 0) return@Runnable
            val density = view.resources.displayMetrics.density
            val width = ((view.width - view.paddingLeft - view.paddingRight) / density).roundToInt()
            val height = ((view.height - view.paddingTop - view.paddingBottom) / density).roundToInt()
            if (width <= 0 || height <= 0 || lastSize == (width to height)) return@Runnable
            val options = Bundle().apply {
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, width)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, width)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, height)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, height)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    putParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, arrayListOf(SizeF(width.toFloat(), height.toFloat())))
                }
            }
            try {
                manager.updateAppWidgetOptions(id, options)
                lastSize = width to height
            } catch (e: Exception) {
                EventLog.log("Widgets", "Could not report widget $id size: ${e.message}")
            }
        }
        fun schedule() {
            view.removeCallbacks(publish)
            view.postDelayed(publish, 250L)
        }
        // A layout pass can change padding or display density without changing pixel bounds.
        // Compare the actual dp size in publish, and ignore pure position changes here.
        view.addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
            if (r - l != oldR - oldL || b - t != oldB - oldT || (l == oldL && t == oldT)) schedule()
        }
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                // The provider may have changed options while this view was off screen.
                lastSize = null
                schedule()
            }
            override fun onViewDetachedFromWindow(v: View) { v.removeCallbacks(publish) }
        })
        if (view.isAttachedToWindow) schedule()
    }

    fun startListening() { try { host.startListening() } catch (_: Exception) {} }
    fun stopListening() { try { host.stopListening() } catch (_: Exception) {} }

    companion object {
        const val HOST_ID = 0x0CAD
        const val REQ_CONFIGURE = 4401

        /**
         * The widget being added, while Android's permission or setup screen is open. Kept here, not in the
         * WidgetHostManager: the screen can rotate (or the display restart) while that screen is open, which makes a
         * new MainActivity and a new manager. Before, the new manager had no pending widget, so the result was
         * ignored: the widget silently wasn't added and its reserved ID was never released.
         */
        @Volatile private var pendingId = -1
    }
}
