// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.flasher

import android.bluetooth.BluetoothDevice
import android.content.Context
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeout
import org.highbridge.core.protocol.link.GattClient
import java.util.UUID

/**
 * Meshtastic's ESP32 "unified OTA": the radio reboots into its OTA loader (after an admin ota_request
 * carrying the image's SHA-256), then takes the app image over Wi-Fi (TCP 3232) or Bluetooth.
 * Text commands end in a newline: "VERSION" → "OK …"; "OTA <size> <sha256>" → "ERASING" … "OK";
 * then the raw image in chunks, each answered with "ACK"; finally "OK" once the hash checks out.
 * Needs firmware 2.7.18 or later with the OTA loader installed (the web flasher's Update does that).
 * Use the board's app image (firmware-<board>-<version>.bin), not the -factory or -ota files.
 */
object Esp32Ota {
    const val TCP_PORT = Esp32OtaCore.TCP_PORT
    val SERVICE: UUID = UUID.fromString(Esp32OtaCore.SERVICE)
    val WRITE: UUID = UUID.fromString(Esp32OtaCore.WRITE)
    val NOTIFY: UUID = UUID.fromString(Esp32OtaCore.NOTIFY)

    fun sha256(b: ByteArray): ByteArray = Esp32OtaCore.sha256(b)
    fun hex(b: ByteArray) = Esp32OtaCore.hex(b)
    fun checkImage(name: String, image: ByteArray) = Esp32OtaCore.checkImage(name, image)

    /** Over Wi-Fi: [host] is the radio's address on your network. */
    suspend fun updateWifi(host: String, image: ByteArray, log: (String) -> Unit, progress: (Float) -> Unit): Result<Unit> =
        Esp32OtaCore.updateWifi(host, image, log, progress)

    /** Over Bluetooth: the loader advertises the OTA service on the same radio. */
    suspend fun updateBle(ctx: Context, device: BluetoothDevice, image: ByteArray, log: (String) -> Unit, progress: (Float) -> Unit): Result<Unit> = runCatching {
        log("Waiting for the OTA loader over Bluetooth…")
        delay(8_000) // reboot into the loader
        val g = GattClient(ctx, device)
        try {
            withTimeout(45_000) { var ok = false; while (!ok) { ok = runCatching { g.connect(517) }.isSuccess && g.hasService(SERVICE); if (!ok) { g.close(); delay(3_000) } } }
            g.enableNotifications(SERVICE, NOTIFY)
            val lines = g.notifications.filter { it.uuid == NOTIFY }.map { it.value.decodeToString().trim() }
            suspend fun cmd(line: String, until: (String) -> Boolean, timeout: Long): String =
                withTimeout(timeout) { g.write(SERVICE, WRITE, (line + "\n").toByteArray()); lines.first { log(it); it.startsWith("ERR") || until(it) } }
                    .also { if (it.startsWith("ERR")) error(it) }
            cmd("VERSION", { it.startsWith("OK") }, 15_000)
            cmd("OTA ${image.size} ${hex(sha256(image))}", { it.startsWith("OK") }, 120_000)
            val chunk = (g.mtu - 3).coerceIn(20, 512)
            var sent = 0
            while (sent < image.size) {
                val part = image.copyOfRange(sent, minOf(image.size, sent + chunk))
                withTimeout(15_000) { g.write(SERVICE, WRITE, part, withResponse = false); lines.first { it.startsWith("ACK") || it.startsWith("ERR") || it.startsWith("OK") } }
                    .also { if (it.startsWith("ERR")) error(it) }
                sent += part.size
                progress(sent / image.size.toFloat())
            }
            withTimeout(180_000) { lines.first { log(it); it.startsWith("OK") || it.startsWith("ERR") } }.also { if (it.startsWith("ERR")) error(it) }
            log("Done. The radio restarts on the new firmware.")
        } finally { g.close() }
    }
}
