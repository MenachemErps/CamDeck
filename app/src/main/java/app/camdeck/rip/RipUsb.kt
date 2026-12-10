package app.camdeck.rip

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat

/** Finds USB drives and asks Android for permission to talk to one. */
object RipUsb {
    private const val ACTION = "app.camdeck.rip.USB_PERMISSION"

    /** How long to wait for Android's answer before saying that no box showed up. */
    private const val WAIT_MS = 8_000L

    private val main = Handler(Looper.getMainLooper())
    private var receiver: BroadcastReceiver? = null
    private var timeout: Runnable? = null

    /** A USB storage-class device that could be a CD drive. [uasOnly]: the adapter only talks UAS, which the driver can't use. */
    data class DriveInfo(val device: UsbDevice, val label: String, val uasOnly: Boolean, val permitted: Boolean) {
        val id: String get() = device.deviceName
    }

    fun list(context: Context): List<DriveInfo> {
        val usb = context.getSystemService(UsbManager::class.java) ?: return emptyList()
        return usb.deviceList.values
            .filter { ScsiDrive.findInterface(it) != null || ScsiDrive.isUasOnly(it) }
            .map { d -> DriveInfo(d, ScsiDrive.label(d), ScsiDrive.findInterface(d) == null, usb.hasPermission(d)) }
            .sortedBy { it.label }
    }

    /** Forgets an earlier request that was never answered, so there is only ever one receiver and one timer. */
    private fun cancelPending(app: Context) {
        timeout?.let { main.removeCallbacks(it) }
        timeout = null
        receiver?.let { try { app.unregisterReceiver(it) } catch (_: Exception) {} }
        receiver = null
    }

    /**
     * Shows Android's "Allow CamDeck to access the USB device?" box. [onResult] runs on the main thread when Android answers.
     * When Android says nothing within a few seconds (it sometimes shows no box after the app was left and re-entered), [onNoAnswer]
     * runs instead and the request is dropped, so the button can simply be pressed again. A box answered later still takes
     * effect: the drive list is read again every two seconds.
     */
    fun requestPermission(context: Context, device: UsbDevice, onResult: (Boolean) -> Unit, onNoAnswer: () -> Unit = {}) {
        val app = context.applicationContext
        val usb = app.getSystemService(UsbManager::class.java)
        if (usb == null) {
            onResult(false)
            return
        }
        if (usb.hasPermission(device)) {
            onResult(true)
            return
        }
        cancelPending(app)
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                cancelPending(app)
                onResult(i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false))
            }
        }
        receiver = r
        ContextCompat.registerReceiver(app, r, IntentFilter(ACTION), ContextCompat.RECEIVER_NOT_EXPORTED)
        val t = Runnable {
            cancelPending(app)
            onNoAnswer()
        }
        timeout = t
        main.postDelayed(t, WAIT_MS)
        try {
            // The answer is added to this intent by Android, so it has to be mutable (and explicit, which the package makes it).
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            val pi = PendingIntent.getBroadcast(app, 0, Intent(ACTION).setPackage(app.packageName), flags)
            usb.requestPermission(device, pi)
        } catch (e: Exception) {
            cancelPending(app)
            onNoAnswer()
        }
    }
}
