package app.camdeck.music

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import app.camdeck.util.EventLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Bluetooth speakers and headphones from inside CamDeck: paired devices, which one is playing,
 * finding and pairing new ones.
 *
 * What Android allows a normal app (not a system app) to do:
 *  - list paired devices, scan for new ones and pair them: yes;
 *  - turn Bluetooth on: only by asking, with Android's own small "Allow?" box;
 *  - connect an already-paired speaker: not officially. CamDeck tries the hidden call, which works
 *    on some tablets; if Android refuses, the app says so.
 *
 * Stability: Bluetooth calls can throw at any time (a permission taken back in Settings while this page is open, a device that
 * vanished, a vendor Bluetooth stack that misbehaves). Inside the broadcast receiver such an error used to close the whole app;
 * now it is written to Settings \u2192 Diagnostics and the page carries on.
 */
@SuppressLint("MissingPermission")
object BluetoothAudio {
    data class Dev(val address: String, val name: String, val bonded: Boolean, val connected: Boolean, val audio: Boolean)

    private val _on = MutableStateFlow(false)
    val on: StateFlow<Boolean> = _on
    private val _devices = MutableStateFlow<List<Dev>>(emptyList())
    val devices: StateFlow<List<Dev>> = _devices
    private val _found = MutableStateFlow<List<Dev>>(emptyList())
    val found: StateFlow<List<Dev>> = _found
    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning
    private val _status = MutableStateFlow("")
    val status: StateFlow<String> = _status
    private val _busy = MutableStateFlow<String?>(null)
    val busy: StateFlow<String?> = _busy

    private var a2dp: BluetoothA2dp? = null
    private var proxyRequested = false
    private var registered = false
    private var appCtx: Context? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    fun adapter(ctx: Context): BluetoothAdapter? = ctx.getSystemService(BluetoothManager::class.java)?.adapter

    fun permissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    fun hasPermissions(ctx: Context): Boolean = permissions().all {
        ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED
    }

    private fun isAudio(d: BluetoothDevice): Boolean = try {
        d.bluetoothClass?.majorDeviceClass == BluetoothClass.Device.Major.AUDIO_VIDEO
    } catch (_: Exception) {
        false
    }

    private fun nameOf(d: BluetoothDevice): String? = try { d.name } catch (_: SecurityException) { null }

    private fun isBonded(d: BluetoothDevice): Boolean = try { d.bondState == BluetoothDevice.BOND_BONDED } catch (_: Exception) { false }

    /** Name of the Bluetooth speaker / headphones sound is going to right now, or null for the tablet's speaker. */
    fun outputName(ctx: Context): String? {
        val am = ctx.getSystemService(AudioManager::class.java) ?: return null
        val types = mutableSetOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
        if (Build.VERSION.SDK_INT >= 31) {
            types += AudioDeviceInfo.TYPE_BLE_HEADSET
            types += AudioDeviceInfo.TYPE_BLE_SPEAKER
        }
        return try {
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.type in types }
                ?.productName?.toString()?.ifBlank { "Bluetooth" }
        } catch (_: Exception) {
            null
        }
    }

    private val proxyListener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            proxyRequested = false
            val ctx = appCtx
            if (!registered) {
                // The page closed while Android was still connecting: give it back straight away.
                try { if (ctx != null) adapter(ctx)?.closeProfileProxy(BluetoothProfile.A2DP, proxy) } catch (_: Exception) {}
                return
            }
            a2dp = proxy as? BluetoothA2dp
            if (ctx != null) safeRefresh(ctx)
        }

        override fun onServiceDisconnected(profile: Int) {
            a2dp = null
            proxyRequested = false
        }
    }

    /**
     * Asks Android for the speaker-connection helper. Also called when Bluetooth is turned on:
     * before, opening the page with Bluetooth off meant "Connect" kept saying "still getting ready".
     */
    private fun ensureProxy(ctx: Context) {
        if (a2dp != null || proxyRequested || !registered || !hasPermissions(ctx)) return
        val ad = adapter(ctx) ?: return
        if (!ad.isEnabled) return
        proxyRequested = true
        try {
            if (!ad.getProfileProxy(ctx.applicationContext, proxyListener, BluetoothProfile.A2DP)) proxyRequested = false
        } catch (_: Exception) {
            proxyRequested = false
        }
    }

    /** Gives the speaker-connection helper back to Android (if there is one) and forgets it. */
    private fun closeProxy(ctx: Context) {
        val p = a2dp
        a2dp = null
        try { if (p != null) adapter(ctx)?.closeProfileProxy(BluetoothProfile.A2DP, p) } catch (_: Exception) {}
    }

    /** Called when the Bluetooth page opens. */
    fun start(ctx: Context) {
        val app = ctx.applicationContext
        appCtx = app
        if (!registered) {
            val f = IntentFilter().apply {
                addAction(BluetoothDevice.ACTION_FOUND)
                addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
                addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
                addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
                addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
            }
            try {
                ContextCompat.registerReceiver(app, receiver, f, ContextCompat.RECEIVER_EXPORTED)
                registered = true
            } catch (e: Exception) {
                EventLog.log("Music", "Bluetooth updates unavailable: ${e.javaClass.simpleName}")
            }
        }
        ensureProxy(app)
        safeRefresh(app)
    }

    /** Called when the Bluetooth page closes. */
    fun stop(ctx: Context) {
        val app = ctx.applicationContext
        try { if (registered) app.unregisterReceiver(receiver) } catch (_: Exception) {}
        registered = false
        try { adapter(app)?.cancelDiscovery() } catch (_: Exception) {}
        _scanning.value = false
        _busy.value = null
        closeProxy(app)
    }

    fun refresh(ctx: Context) {
        val ad = adapter(ctx)
        _on.value = ad?.isEnabled == true
        if (ad == null || !ad.isEnabled || !hasPermissions(ctx)) {
            _devices.value = emptyList()
            _found.value = emptyList()
            return
        }
        ensureProxy(ctx)
        val connected = try { a2dp?.connectedDevices?.map { it.address }?.toSet() } catch (_: Exception) { null } ?: emptySet()
        val bonded = try { ad.bondedDevices.orEmpty() } catch (_: Exception) { emptySet() }
        _devices.value = bonded.map { d ->
            Dev(d.address, nameOf(d) ?: d.address, true, d.address in connected, isAudio(d))
        }.sortedWith(compareByDescending<Dev> { it.connected }.thenByDescending { it.audio }.thenBy { it.name.lowercase() })
    }

    /** [refresh] for background callers (callbacks, timers): an error is logged instead of closing the app. */
    private fun safeRefresh(ctx: Context) {
        try {
            refresh(ctx)
        } catch (e: Exception) {
            EventLog.log("Music", "Bluetooth refresh failed: ${e.javaClass.simpleName}")
        }
    }

    fun scan(ctx: Context) {
        val ad = adapter(ctx) ?: return
        try {
            if (ad.isDiscovering) ad.cancelDiscovery()
            _found.value = emptyList()
            val ok = ad.startDiscovery()
            _scanning.value = ok
            _status.value = if (ok) "Looking for speakers and headphones. Put yours in pairing mode."
            else "Couldn't start looking. On older Android, Location must also be on."
        } catch (e: Exception) {
            _scanning.value = false
            _status.value = "Couldn't start looking: ${e.message}"
        }
    }

    fun pair(ctx: Context, address: String) {
        val ad = adapter(ctx) ?: return
        try {
            ad.cancelDiscovery()
            val d = ad.getRemoteDevice(address)
            _busy.value = address
            if (!d.createBond()) {
                _busy.value = null
                _status.value = "Pairing didn't start. Make sure the device is in pairing mode and try again."
            } else {
                _status.value = "Pairing with ${nameOf(d) ?: address}\u2026"
            }
        } catch (e: Exception) {
            _busy.value = null
            _status.value = "Pairing failed: ${e.message}"
        }
    }

    fun connect(ctx: Context, address: String) = callHidden(ctx, address, "connect", quiet = false)

    fun disconnect(ctx: Context, address: String) = callHidden(ctx, address, "disconnect", quiet = false)

    /** [quiet]: used right after pairing, when Android normally connects by itself; no error message. */
    private fun callHidden(ctx: Context, address: String, method: String, quiet: Boolean) {
        val ad = adapter(ctx) ?: return
        val proxy = a2dp
        if (proxy == null) {
            ensureProxy(ctx)
            if (!quiet) _status.value = "Bluetooth is still getting ready. Try again in a second."
            return
        }
        val dev = try { ad.getRemoteDevice(address) } catch (_: Exception) { return }
        val ok = try {
            BluetoothA2dp::class.java.getMethod(method, BluetoothDevice::class.java).invoke(proxy, dev) as? Boolean ?: false
        } catch (t: Throwable) {
            EventLog.log("Music", "Bluetooth $method not allowed: ${t.javaClass.simpleName}")
            false
        }
        if (ok) {
            _busy.value = address
            if (!quiet) _status.value = if (method == "connect") "Connecting to ${nameOf(dev) ?: address}\u2026" else "Disconnecting\u2026"
            scope.launch {
                delay(8_000)
                if (_busy.value == address) _busy.value = null
                appCtx?.let { safeRefresh(it) }
            }
        } else if (!quiet) {
            _status.value = if (method == "connect") {
                "This tablet doesn't let apps connect a paired speaker directly. Turn the speaker off and on " +
                    "(paired speakers reconnect by themselves), or use Bluetooth settings below."
            } else {
                "This tablet doesn't let apps disconnect it. Turn the speaker off, or use Bluetooth settings below."
            }
        }
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            try {
                handle(c, i)
            } catch (e: Exception) {
                EventLog.log("Music", "Bluetooth update failed (${i.action}): ${e.javaClass.simpleName}")
            }
        }
    }

    private fun handle(c: Context, i: Intent) {
        when (i.action) {
            BluetoothDevice.ACTION_FOUND -> {
                val d = IntentCompat.getParcelableExtra(i, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) ?: return
                if (isBonded(d)) return
                val name = nameOf(d) ?: return   // nameless devices are almost never speakers
                val dev = Dev(d.address, name, false, false, isAudio(d))
                _found.value = (_found.value.filter { it.address != dev.address } + dev)
                    .sortedWith(compareByDescending<Dev> { it.audio }.thenBy { it.name.lowercase() })
            }
            BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> {
                _scanning.value = false
                if (_found.value.isEmpty()) _status.value = "Nothing new found. Put the speaker in pairing mode and look again."
            }
            BluetoothAdapter.ACTION_STATE_CHANGED -> {
                if (i.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1) == BluetoothAdapter.STATE_OFF) {
                    // Give the helper back rather than just dropping it (it used to stay open until the page closed), and clear a
                    // pair or connect that was waiting: it can't finish with Bluetooth off, and the spinner stayed on.
                    closeProxy(c.applicationContext)
                    proxyRequested = false
                    _scanning.value = false
                    _busy.value = null
                }
                refresh(c)
            }
            BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                val d = IntentCompat.getParcelableExtra(i, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                when (i.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, -1)) {
                    BluetoothDevice.BOND_BONDED -> {
                        _busy.value = null
                        _status.value = "Paired with ${d?.let { nameOf(it) } ?: "the device"}. It usually connects by itself in a moment."
                        if (d != null) _found.value = _found.value.filter { it.address != d.address }
                        refresh(c)
                        if (d != null) callHidden(c, d.address, "connect", quiet = true)
                    }
                    BluetoothDevice.BOND_NONE -> {
                        if (_busy.value != null && _busy.value == d?.address) {
                            _busy.value = null
                            _status.value = "Pairing was cancelled or failed."
                        }
                        refresh(c)
                    }
                }
            }
            BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED -> {
                val st = i.getIntExtra(BluetoothProfile.EXTRA_STATE, -1)
                if (st == BluetoothProfile.STATE_CONNECTED || st == BluetoothProfile.STATE_DISCONNECTED) _busy.value = null
                if (st == BluetoothProfile.STATE_CONNECTED) _status.value = "Connected."
                refresh(c)
            }
        }
    }
}
