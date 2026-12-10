package app.camdeck.rip

// Adapted from UsbScsiDrive.kt and UsbCompat.kt of the Uyatame CD Ripping Tool (UCRT), licensed under the GNU GPL v3.
// Only the part that reads discs is kept (the CD-burning commands were removed); messages are in English.
// CamDeck is distributed under the same license (see LICENSE and NOTICE.md).

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ScsiException(val senseKey: Int, val asc: Int, val ascq: Int, message: String) : Exception(message)

/** One track of the table of contents. [endLba] is the first sector after the track. */
data class TocTrack(val number: Int, val startLba: Int, val endLba: Int, val isAudio: Boolean)

private fun cdb(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

private fun be32(d: ByteArray, o: Int): Long =
    ((d[o].toLong() and 0xFF) shl 24) or ((d[o + 1].toLong() and 0xFF) shl 16) or
        ((d[o + 2].toLong() and 0xFF) shl 8) or (d[o + 3].toLong() and 0xFF)

/** An optical drive on USB, driven with SCSI/MMC commands over USB Bulk-Only Transport. */
class ScsiDrive private constructor(
    private val connection: UsbDeviceConnection,
    private val itf: UsbInterface,
    private val epIn: UsbEndpoint,
    private val epOut: UsbEndpoint,
    val name: String,
) {
    private var tag = 0x100
    private var sectorType = 0x04
    var logger: ((String) -> Unit)? = null

    companion object {
        /** The Bulk-Only (protocol 0x50) mass-storage interface, or null. */
        fun findInterface(device: UsbDevice): UsbInterface? {
            for (i in 0 until device.interfaceCount) {
                val f = device.getInterface(i)
                if (f.interfaceClass == UsbConstants.USB_CLASS_MASS_STORAGE && f.interfaceProtocol == 0x50) {
                    var hasIn = false
                    var hasOut = false
                    for (j in 0 until f.endpointCount) {
                        val ep = f.getEndpoint(j)
                        if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                            if (ep.direction == UsbConstants.USB_DIR_IN) hasIn = true else hasOut = true
                        }
                    }
                    if (hasIn && hasOut) return f
                }
            }
            return null
        }

        /** True when the device only offers UAS (protocol 0x62), which this driver can't use. */
        fun isUasOnly(device: UsbDevice): Boolean {
            var uas = false
            for (i in 0 until device.interfaceCount) {
                val f = device.getInterface(i)
                if (f.interfaceClass == UsbConstants.USB_CLASS_MASS_STORAGE && f.interfaceProtocol == 0x62) uas = true
            }
            return uas && findInterface(device) == null
        }

        fun label(dev: UsbDevice): String =
            listOfNotNull(dev.manufacturerName, dev.productName).joinToString(" ").ifBlank { "USB device %04X:%04X".format(dev.vendorId, dev.productId) }

        fun open(manager: UsbManager, device: UsbDevice): ScsiDrive {
            val itf = findInterface(device) ?: throw IllegalStateException(
                if (isUasOnly(device)) "This USB adapter only talks UAS, which CamDeck can't use. Try another adapter or cable."
                else "This USB device isn't a drive CamDeck can read."
            )
            var epIn: UsbEndpoint? = null
            var epOut: UsbEndpoint? = null
            for (i in 0 until itf.endpointCount) {
                val ep = itf.getEndpoint(i)
                if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                    if (ep.direction == UsbConstants.USB_DIR_IN) epIn = ep else epOut = ep
                }
            }
            if (epIn == null || epOut == null) throw IllegalStateException("The drive has no usable USB data channel.")
            val conn = manager.openDevice(device) ?: throw IllegalStateException("Android wouldn't open the drive. Unplug it, plug it in again and allow access.")
            if (!conn.claimInterface(itf, true)) {
                conn.close()
                throw IllegalStateException("Another app is using the drive.")
            }
            runCatching { conn.setInterface(itf) }
            return ScsiDrive(conn, itf, epIn, epOut, label(device))
        }
    }

    /** Closes the drive. Waits for a command in progress, because closing in the middle of a transfer can crash Android. */
    @Synchronized
    fun close() {
        runCatching { connection.releaseInterface(itf) }
        runCatching { connection.close() }
    }

    private fun clearHalt(ep: UsbEndpoint) {
        connection.controlTransfer(0x02, 0x01, 0, ep.address, null, 0, 2000)
    }

    /** Bulk-Only Reset Recovery: gets a stuck connection going again. */
    private fun resetRecovery() {
        runCatching { connection.controlTransfer(0x21, 0xFF, 0, itf.id, null, 0, 2000) }
        runCatching { clearHalt(epIn) }
        runCatching { clearHalt(epOut) }
    }

    /** Sends one SCSI command and reads up to [inLen] bytes back. */
    @Synchronized
    fun execute(cdb: ByteArray, inLen: Int, timeout: Int = 30000, withSense: Boolean = true): ByteArray {
        val data = ByteArray(inLen)
        val cbw = ByteArray(31)
        val bb = ByteBuffer.wrap(cbw).order(ByteOrder.LITTLE_ENDIAN)
        val t = tag++
        bb.putInt(0x43425355)
        bb.putInt(t)
        bb.putInt(inLen)
        bb.put(if (inLen > 0) 0x80.toByte() else 0.toByte())
        bb.put(0.toByte())
        bb.put(cdb.size.toByte())
        bb.put(cdb)
        val op = "cmd=0x%02X".format(cdb[0].toInt() and 0xFF)
        if (connection.bulkTransfer(epOut, cbw, 31, timeout) != 31) {
            resetRecovery()
            throw ScsiException(-1, 0, 0, "Couldn't send the command to the drive.")
        }
        var got = 0
        var dataFail = false
        while (got < inLen) {
            val n = minOf(16384, inLen - got)
            val r = connection.bulkTransfer(epIn, data, got, n, timeout)
            if (r < 0) {
                dataFail = true
                runCatching { clearHalt(epIn) }
                break
            }
            got += r
            if (r < n) break
        }
        val csw = ByteArray(13)
        var r = connection.bulkTransfer(epIn, csw, 13, timeout)
        if (r != 13) {
            runCatching { clearHalt(epIn) }
            r = connection.bulkTransfer(epIn, csw, 13, timeout)
            if (r != 13) {
                resetRecovery()
                logger?.invoke("$op: no status from the drive")
                throw ScsiException(-1, 0, 0, "The drive didn't answer. It may be unplugged or without power.")
            }
        }
        if (ByteBuffer.wrap(csw).order(ByteOrder.LITTLE_ENDIAN).int != 0x53425355) {
            resetRecovery()
            throw ScsiException(-1, 0, 0, "The drive sent an answer CamDeck doesn't understand.")
        }
        val status = csw[12].toInt()
        if (status == 2) {
            resetRecovery()
            throw ScsiException(-1, 0, 0, "USB communication error with the drive.")
        }
        if (status != 0 || dataFail) {
            if (!withSense) throw ScsiException(-1, 0, 0, "The drive rejected the command.")
            val s = try {
                execute(cdb(0x03, 0, 0, 0, 18, 0), 18, withSense = false).copyOf(18)
            } catch (e: Exception) {
                throw ScsiException(-1, 0, 0, "The drive rejected the command.")
            }
            val key = s[2].toInt() and 0x0F
            val asc = s[12].toInt() and 0xFF
            val ascq = s[13].toInt() and 0xFF
            throw ScsiException(key, asc, ascq, "Drive error (key %d, code %02X/%02X).".format(key, asc, ascq))
        }
        return if (got == inLen) data else data.copyOf(got)
    }

    /** Maker, model and the SCSI device type (5 = CD/DVD drive). */
    fun inquiry(): Pair<String, Int> {
        val d = execute(cdb(0x12, 0, 0, 0, 36, 0), 36)
        if (d.size < 32) return name to -1
        val type = d[0].toInt() and 0x1F
        return (String(d, 8, 8).trim() + " " + String(d, 16, 16).trim()).trim() to type
    }

    fun testUnitReady() { execute(cdb(0, 0, 0, 0, 0, 0), 0) }

    /** The tracks and where the last one ends (the lead-out). Tries sector addresses first, then minutes:seconds:frames. */
    fun readToc(): Pair<List<TocTrack>, Int> {
        var msf = false
        val d = try {
            execute(cdb(0x43, 0, 0, 0, 0, 0, 1, 0x03, 0x24, 0), 804)
        } catch (e: ScsiException) {
            if (e.senseKey == -1) throw e
            msf = true
            execute(cdb(0x43, 0x02, 0, 0, 0, 0, 1, 0x03, 0x24, 0), 804)
        }
        if (d.size < 4) throw ScsiException(-1, 0, 0, "The drive sent no table of contents.")
        val len = ((d[0].toInt() and 0xFF) shl 8) or (d[1].toInt() and 0xFF)
        val cnt = (len - 2) / 8
        val e = ArrayList<Triple<Int, Int, Int>>()
        for (i in 0 until cnt) {
            val o = 4 + i * 8
            if (o + 8 > d.size) break
            val lba = if (msf) {
                ((d[o + 5].toInt() and 0xFF) * 60 + (d[o + 6].toInt() and 0xFF)) * 75 + (d[o + 7].toInt() and 0xFF) - 150
            } else be32(d, o + 4).toInt()
            e.add(Triple(d[o + 2].toInt() and 0xFF, d[o + 1].toInt() and 0x0F, lba))
        }
        val leadOut = e.firstOrNull { it.first == 0xAA }?.third ?: 0
        val real = e.filter { it.first in 1..99 }
        if (real.isEmpty()) throw ScsiException(-1, 0, 0, "The disc has no tracks. It may not be an audio CD.")
        val tracks = real.mapIndexed { i, t ->
            val audio = (t.second and 0x4) == 0
            val next = real.getOrNull(i + 1)
            var end = next?.third ?: leadOut
            // An audio track followed by a data track ends 11400 sectors before it (the gap of an enhanced CD).
            if (audio && next != null && (next.second and 0x4) != 0) {
                end = (next.third - 11400).coerceAtLeast(t.third + 1)
            }
            TocTrack(t.first, t.third, end, audio)
        }
        return tracks to leadOut
    }

    /** [speedKbps] = 0 for the fastest speed (1x = 176 kB/s). */
    fun setSpeed(speedKbps: Int) {
        val s = if (speedKbps <= 0) 0xFFFF else speedKbps.coerceAtMost(0xFFFF)
        execute(cdb(0xBB, 0, (s shr 8) and 0xFF, s and 0xFF, 0xFF, 0xFF, 0, 0, 0, 0, 0, 0), 0)
    }

    private fun readCdRaw(lba: Int, count: Int, c2: Boolean): ByteArray {
        val size = count * (if (c2) 2646 else 2352)
        return execute(
            cdb(
                0xBE, sectorType,
                (lba shr 24) and 0xFF, (lba shr 16) and 0xFF, (lba shr 8) and 0xFF, lba and 0xFF,
                (count shr 16) and 0xFF, (count shr 8) and 0xFF, count and 0xFF,
                if (c2) 0x12 else 0x10, 0, 0,
            ),
            size,
        )
    }

    /** READ CD: [count] raw audio sectors (2352 bytes each, 2646 with the C2 error flags). */
    fun readCd(lba: Int, count: Int, c2: Boolean): ByteArray {
        try {
            return readCdRaw(lba, count, c2)
        } catch (e: ScsiException) {
            // Some drives refuse the CD-DA sector type: try again without it.
            if (e.senseKey == 5 && e.asc == 0x24 && sectorType != 0) {
                sectorType = 0
                logger?.invoke("The drive doesn't take the CD-DA sector type; reading without it")
                return readCdRaw(lba, count, c2)
            }
            throw e
        }
    }

    /** Opens the tray (or ejects the disc). */
    fun eject() {
        runCatching { execute(cdb(0x1E, 0, 0, 0, 0, 0), 0) }
        execute(cdb(0x1B, 0, 0, 0, 0x02, 0), 0)
    }
}
