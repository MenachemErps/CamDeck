package app.camdeck.rip

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import androidx.core.content.ContextCompat

/** Finds USB drives and asks Android for permission to talk to one. */
object RipUsb {
    private const val ACTION = "app.camdeck.rip.USB_PERMISSION"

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

    /** Shows Android's "Allow CamDeck to access the USB device?" box. [onResult] runs on the main thread. */
    fun requestPermission(context: Context, device: UsbDevice, onResult: (Boolean) -> Unit) {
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
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                try { app.unregisterReceiver(this) } catch (_: Exception) {}
                onResult(i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false))
            }
        }
        ContextCompat.registerReceiver(app, receiver, IntentFilter(ACTION), ContextCompat.RECEIVER_NOT_EXPORTED)
        // The answer is added to this intent by Android, so it has to be mutable (and explicit, which the package makes it).
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        val pi = PendingIntent.getBroadcast(app, 0, Intent(ACTION).setPackage(app.packageName), flags)
        usb.requestPermission(device, pi)
    }
}
