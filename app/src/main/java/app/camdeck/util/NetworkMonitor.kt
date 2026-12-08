package app.camdeck.util

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Tracks whether the tablet has a network, so streams wait instead of churning while Wi-Fi is down.
 *
 * When Android switches networks (Wi-Fi reconnecting, router restart, band change) the "lost" event
 * for the old network can arrive after the new one is already up. Before, that late event marked
 * the tablet offline while it was actually online, and the cameras waited for a "network is back"
 * that never came. A "lost" event now only counts when it is for the network currently in use and
 * Android has no other one.
 */
object NetworkMonitor {
    private val _online = MutableStateFlow(true)
    val online: StateFlow<Boolean> = _online
    @Volatile private var current: Network? = null

    fun init(context: Context) {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
        current = try { cm.activeNetwork } catch (_: Exception) { null }
        _online.value = current != null
        try {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    current = network
                    if (!_online.value) EventLog.log("Net", "Network is back")
                    _online.value = true
                }

                override fun onLost(network: Network) {
                    val cur = current
                    if (cur != null && cur != network) return          // an older network went away after a switch
                    val still = try { cm.activeNetwork } catch (_: Exception) { null }
                    if (still != null && still != network) {
                        current = still
                        return
                    }
                    current = null
                    EventLog.log("Net", "Network lost")
                    _online.value = false
                }
            })
        } catch (e: Exception) {
            EventLog.log("Net", "Could not register network callback: ${e.message}")
        }
    }
}
