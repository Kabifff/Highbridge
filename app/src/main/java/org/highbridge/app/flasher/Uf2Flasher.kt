// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.flasher

import android.content.Context
import android.hardware.usb.UsbManager
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.hoho.android.usbserial.driver.UsbSerialDriver
import com.hoho.android.usbserial.driver.UsbSerialPort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * nRF52 (RAK4631, T-Echo, Heltec T114, XIAO) firmware updates through the UF2 bootloader:
 * a "1200 baud touch" reboots the board into a USB drive, then the .uf2 file is copied onto it.
 */
object Uf2Flasher {
    fun validate(data: ByteArray): Uf2.Info = Uf2.validate(data)
    fun familyName(id: Long?): String = Uf2.familyName(id)

    /** Opens and closes the port at 1200 baud, which tells Adafruit-style bootloaders to show their drive. */
    suspend fun touch1200(usb: UsbManager, driver: UsbSerialDriver) = withContext(Dispatchers.IO) {
        val conn = usb.openDevice(driver.device) ?: error("No USB permission")
        val port = driver.ports.first()
        port.open(conn)
        runCatching { port.setParameters(1200, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE); port.dtr = false }
        delay(200)
        runCatching { port.close() }
    }

    /** Copies the firmware into the bootloader drive the user picked (Android's folder picker). */
    suspend fun copyToDrive(ctx: Context, treeUri: Uri, fileName: String, data: ByteArray, onProgress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        validate(data)
        val tree = DocumentFile.fromTreeUri(ctx, treeUri) ?: error("Can't open that drive")
        if (tree.findFile("INFO_UF2.TXT") == null) error("That doesn't look like a UF2 bootloader drive (no INFO_UF2.TXT)")
        val target = tree.createFile("application/octet-stream", fileName.removeSuffix(".uf2")) ?: error("Couldn't write to the drive")
        ctx.contentResolver.openOutputStream(target.uri)!!.use { out ->
            var i = 0
            while (i < data.size) {
                val n = minOf(16 * 1024, data.size - i)
                out.write(data, i, n); i += n
                onProgress(i / data.size.toFloat())
            }
            out.flush()
        }
    }
}
