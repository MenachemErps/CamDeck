package app.camdeck.util

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Tracks whether the tablet has a network, so streams wait instead of churning while Wi-Fi is down. */
object NetworkMonitor {
    private val _online = MutableStateFlow(true)
    val online: StateFlow<Boolean> = _online

    fun init(context: Context) {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
        _online.value = cm.activeNetwork != null
        try {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    if (!_online.value) EventLog.log("Net", "Network is back")
                    _online.value = true
                }

                override fun onLost(network: Network) {
                    EventLog.log("Net", "Network lost")
                    _online.value = false
                }
            })
        } catch (e: Exception) {
            EventLog.log("Net", "Could not register network callback: ${e.message}")
        }
    }
}
