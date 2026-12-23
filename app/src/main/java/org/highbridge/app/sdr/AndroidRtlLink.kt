// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.sdr

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.hardware.usb.UsbRequest
import android.os.Build
import org.highbridge.app.ui.tr
import org.highbridge.sdr.Rtl2832
import org.highbridge.sdr.UsbLink
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.TimeoutException

/** An RTL-SDR dongle on the phone's USB port. The person must have allowed the device already. */
class AndroidRtlLink(usb: UsbManager, private val device: UsbDevice) : UsbLink {
    private val conn: UsbDeviceConnection = usb.openDevice(device) ?: throw IOException(tr("Android didn't let Highbridge open the dongle. Unplug it, plug it back in and allow it when asked."))
    private val iface = device.getInterface(0)
    private val input = (0 until iface.endpointCount).map { iface.getEndpoint(it) }
        .firstOrNull { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK && it.direction == UsbConstants.USB_DIR_IN }
        ?: run { conn.close(); throw IOException(tr("This doesn't look like an RTL-SDR dongle.")) }
    @Volatile private var running = false

    init {
        if (!conn.claimInterface(iface, true)) { conn.close(); throw IOException(tr("Another app is using the dongle. Close it and try again.")) }
    }

    // Read straight from the dongle when possible: a V4 is only told from other dongles by these two names.
    override val manufacturer: String = descriptor(14) ?: device.manufacturerName.orEmpty().trim()
    override val product: String = descriptor(15) ?: device.productName.orEmpty().trim()

    private fun descriptor(at: Int): String? = runCatching {
        val index = conn.rawDescriptors[at].toInt() and 0xFF
        val b = ByteArray(255)
        val n = conn.controlTransfer(0x80, 6, 0x0300 or index, 0x0409, b, b.size, 300)
        if (index == 0 || n < 4) null else String(b, 2, n - 2, Charsets.UTF_16LE).trim().trimEnd('\u0000')
    }.getOrNull()

    override fun control(requestType: Int, value: Int, index: Int, data: ByteArray): Int = conn.controlTransfer(requestType, 0, value, index, data, data.size, 300)

    override fun stream(onData: (ByteArray, Int) -> Unit) {
        running = true
        // Several requests wait at once, so the dongle always has somewhere to put samples. Older Android caps each at 16 KB.
        val size = if (Build.VERSION.SDK_INT >= 28) 32_768 else 16_384
        val copy = ByteArray(size)
        val requests = List(16) { UsbRequest().apply { if (!initialize(conn, input)) throw IOException(tr("The dongle stopped answering.")); clientData = ByteBuffer.allocateDirect(size) } }
        try {
            requests.forEach { if (!it.queue(it.clientData as ByteBuffer)) throw IOException(tr("The dongle stopped answering.")) }
            var quiet = 0
            while (running) {
                val r = try { conn.requestWait(500) } catch (_: TimeoutException) {
                    if (++quiet >= 6) throw IOException(tr("The dongle stopped sending. Its cable or adapter may not give it enough power."))
                    continue
                } ?: if (running) throw IOException(tr("The dongle was unplugged.")) else return
                quiet = 0
                val b = r.clientData as ByteBuffer
                val n = b.position()
                b.flip(); b.get(copy, 0, n); b.clear()
                if (running && !r.queue(b)) throw IOException(tr("The dongle was unplugged."))
                if (n > 0) onData(copy, n)
            }
        } finally { requests.forEach { runCatching { it.cancel(); it.close() } } }
    }
    override fun stopStream() { running = false }
    override fun close() { running = false; runCatching { conn.releaseInterface(iface) }; conn.close() }

    companion object {
        fun isDongle(d: UsbDevice) = (d.vendorId to d.productId) in Rtl2832.USB_IDS
        fun find(usb: UsbManager): UsbDevice? = usb.deviceList.values.firstOrNull(::isDongle)
    }
}
