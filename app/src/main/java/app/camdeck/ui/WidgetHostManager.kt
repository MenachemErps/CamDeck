package app.camdeck.ui

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import app.camdeck.AppState
import app.camdeck.data.Prefs
import app.camdeck.data.WidgetSlot
import app.camdeck.util.EventLog

/**
 * Hosts regular Android home-screen widgets (Google weather, Samsung Calendar, clocks...)
 * inside CamDeck's side panel, using the platform AppWidgetHost API.
 */
class WidgetHostManager(private val activity: ComponentActivity) {
    val manager: AppWidgetManager = AppWidgetManager.getInstance(activity)
    private val host = AppWidgetHost(activity.applicationContext, HOST_ID)
    private var pendingId = -1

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
        val id = host.allocateAppWidgetId()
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

    /** Called from MainActivity.onActivityResult for the widget configure screen. */
    fun onActivityResult(requestCode: Int, resultCode: Int) {
        if (requestCode != REQ_CONFIGURE) return
        if (resultCode == Activity.RESULT_OK && pendingId != -1) finish(pendingId) else cancelPending()
    }

    private fun finish(id: Int) {
        val info = manager.getAppWidgetInfo(id)
        val density = activity.resources.displayMetrics.density
        val minH = ((info?.minHeight ?: 0) / density).toInt()
        val height = (minH + 24).coerceIn(110, 420)
        Prefs.update { s -> s.copy(widgets = s.widgets + WidgetSlot(id, height)) }
        EventLog.log("Widgets", "Added widget ${info?.provider?.flattenToShortString()}")
        pendingId = -1
    }

    private fun cancelPending() {
        if (pendingId != -1) {
            try { host.deleteAppWidgetId(pendingId) } catch (_: Exception) {}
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
            host.createView(context, id, info).apply { setPadding(0, 0, 0, 0) }
        } catch (e: Exception) {
            EventLog.log("Widgets", "Could not create widget $id: ${e.message}")
            null
        }
    }

    fun startListening() { try { host.startListening() } catch (_: Exception) {} }
    fun stopListening() { try { host.stopListening() } catch (_: Exception) {} }

    companion object {
        const val HOST_ID = 0x0CAD
        const val REQ_CONFIGURE = 4401
    }
}
