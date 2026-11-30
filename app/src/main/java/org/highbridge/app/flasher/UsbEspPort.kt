// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.flasher

import com.hoho.android.usbserial.driver.UsbSerialPort

/** usb-serial-for-android's port, as the ESP32 flasher sees it. */
class UsbEspPort(private val port: UsbSerialPort) : EspPort {
    override fun read(buf: ByteArray, timeoutMs: Int): Int = port.read(buf, timeoutMs)
    override fun write(data: ByteArray, timeoutMs: Int) = port.write(data, timeoutMs)
    override fun setDtr(on: Boolean) { port.dtr = on }
    override fun setRts(on: Boolean) { port.rts = on }
    override fun setBaud(baud: Int) = port.setParameters(baud, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
    override fun purge() { port.purgeHwBuffers(true, true) }
}
