// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.highbridge.app.flasher.Esp32OtaCore
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile

/** Firmware updates without a cable, through the platform Bluetooth helper. */
object WirelessUpdate {
    /** Nordic's legacy DFU service, used by the Adafruit nRF52 bootloader ("AdaDFU"). */
    const val DFU_SERVICE = "00001530-1212-efde-1523-785feabcd123"
    const val DFU_CONTROL = "00001531-1212-efde-1523-785feabcd123"
    const val DFU_PACKET = "00001532-1212-efde-1523-785feabcd123"
    /** Nordic's newer Secure DFU, which these bootloaders don't use. */
    const val SECURE_DFU_SERVICE = "0000fe59-0000-1000-8000-00805f9b34fb"

    /** A Bluetooth update package: the app image and its init packet (adafruit-nrfutil's .zip). */
    class DfuPackage(val name: String, val image: ByteArray, val init: ByteArray)

    fun isDfuPackage(f: File): Boolean = runCatching { ZipFile(f).use { z -> z.getEntry("manifest.json") != null && z.entries().asSequence().any { it.name.endsWith(".dat") } } }.getOrDefault(false)

    fun readDfuPackage(f: File): DfuPackage = ZipFile(f).use { z ->
        val manifest = JSONObject(z.getInputStream(z.getEntry("manifest.json") ?: throw IOException("No manifest.json in ${f.name}")).use { it.readBytes().decodeToString() })
            .getJSONObject("manifest")
        val part = manifest.optJSONObject("application")
            ?: throw IOException("This package updates the bootloader or SoftDevice, which Highbridge doesn't send over Bluetooth. Use USB (the .uf2 file) instead.")
        fun read(name: String) = z.getInputStream(z.getEntry(name) ?: throw IOException("$name is missing from the package")).use { it.readBytes() }
        DfuPackage(f.name, read(part.getString("bin_file")), read(part.getString("dat_file")))
    }

    /** Scans for [seconds] and returns what was seen, best guesses first. */
    suspend fun scan(seconds: Int, prefer: (BleDevice) -> Boolean): List<BleDevice> {
        val h = BleHelper()
        try {
            h.scan(seconds)
            delay(seconds * 1000L + 500)
            return h.devices.value.values.sortedWith(compareByDescending<BleDevice> { prefer(it) }.thenByDescending { it.rssi ?: -200 })
        } finally { h.close() }
    }

    fun looksLikeDfu(d: BleDevice) = DFU_SERVICE in d.services || d.name.startsWith("AdaDFU", true) || d.name.startsWith("DfuTarg", true)
    fun looksLikeEspOta(d: BleDevice) = Esp32OtaCore.SERVICE in d.services

    /** Bluetooth address one higher: some bootloaders advertise there so phones don't mix them up with the app. */
    fun nextAddress(id: String): String? = runCatching {
        if (Install.isMacOS) return null // CoreBluetooth exposes opaque UUIDs, not MAC addresses.
        val n = id.replace(":", "").toLong(16) + 1
        "%012X".format(n).chunked(2).joinToString(":")
    }.getOrNull()

    private class Session(val h: BleHelper) {
        val notes = Channel<Pair<String, ByteArray>>(Channel.UNLIMITED)
        private val job = CoroutineScope(Dispatchers.IO).launch { h.notifications.collect { notes.send(it) } }
        suspend fun next(char: String, timeoutMs: Long): ByteArray = withTimeout(timeoutMs) {
            var found: ByteArray? = null
            while (found == null) { val (c, v) = notes.receive(); if (c.equals(char, true)) found = v }
            found
        }
        fun close() { job.cancel(); h.close() }
    }

    /**
     * Legacy Nordic DFU (SDK 11 and the Adafruit bootloader): start, sizes, init packet, image in 20-byte
     * packets with a receipt every 10, validate, activate.
     */
    suspend fun nrfDfu(deviceId: String, pkg: DfuPackage, log: (String) -> Unit, progress: (Float) -> Unit) {
        val s = Session(BleHelper())
        try {
            log("Connecting to $deviceId…")
            val info = s.h.connect(deviceId, "", pair = false)
            val services = info.optJSONArray("services")?.let { a -> (0 until a.length()).map { a.getString(it).lowercase() } } ?: emptyList()
            if (SECURE_DFU_SERVICE in services && DFU_SERVICE !in services) error("This radio uses Nordic Secure DFU, which needs Nordic's nRF Connect app. Use USB (the .uf2 file) instead.")
            if (DFU_SERVICE !in services) error("That device isn't in Bluetooth update mode (no DFU service). Restart the radio into its bootloader first.")
            s.h.subscribe(DFU_SERVICE, DFU_CONTROL)
            suspend fun response(op: Int, timeoutMs: Long = 30_000) {
                while (true) {
                    val v = s.next(DFU_CONTROL, timeoutMs)
                    if (v.size >= 3 && v[0].toInt() == 0x10 && v[1].toInt() == op) {
                        val st = v[2].toInt()
                        if (st != 1) error("The bootloader refused step $op: " + when (st) { 2 -> "wrong state"; 3 -> "not supported"; 4 -> "image too big"; 5 -> "checksum error"; else -> "operation failed" })
                        return
                    }
                }
            }
            fun le32(vararg v: Int) = ByteBuffer.allocate(4 * v.size).order(ByteOrder.LITTLE_ENDIAN).apply { v.forEach { putInt(it) } }.array()

            log("Starting the update (the radio erases its old firmware)…")
            s.h.write(DFU_SERVICE, DFU_CONTROL, byteArrayOf(0x01, 0x04))               // START_DFU, application
            s.h.write(DFU_SERVICE, DFU_PACKET, le32(0, 0, pkg.image.size))             // SoftDevice, bootloader, app sizes
            response(0x01, 60_000)
            s.h.write(DFU_SERVICE, DFU_CONTROL, byteArrayOf(0x02, 0x00))               // init packet follows
            pkg.init.toList().chunked(20).forEach { s.h.write(DFU_SERVICE, DFU_PACKET, it.toByteArray()) }
            s.h.write(DFU_SERVICE, DFU_CONTROL, byteArrayOf(0x02, 0x01))               // init packet complete
            response(0x02)
            val prn = 10
            s.h.write(DFU_SERVICE, DFU_CONTROL, byteArrayOf(0x08, prn.toByte(), 0))     // a receipt every 10 packets
            s.h.write(DFU_SERVICE, DFU_CONTROL, byteArrayOf(0x03))                     // receive firmware image
            log("Sending ${pkg.image.size / 1024} KB…")
            var sent = 0; var packets = 0
            while (sent < pkg.image.size) {
                val n = minOf(20, pkg.image.size - sent)
                s.h.write(DFU_SERVICE, DFU_PACKET, pkg.image.copyOfRange(sent, sent + n))
                sent += n; packets++
                if (packets % prn == 0 && sent < pkg.image.size) {
                    while (true) { val v = s.next(DFU_CONTROL, 15_000); if (v.isNotEmpty() && v[0].toInt() == 0x11) break; if (v.size >= 3 && v[0].toInt() == 0x10 && v[2].toInt() != 1) error("The bootloader stopped the transfer (code ${v[2]})") }
                }
                progress(sent / pkg.image.size.toFloat())
            }
            response(0x03, 60_000)
            log("Checking the image…")
            s.h.write(DFU_SERVICE, DFU_CONTROL, byteArrayOf(0x04))                     // validate
            response(0x04)
            log("Restarting the radio on the new firmware…")
            runCatching { s.h.write(DFU_SERVICE, DFU_CONTROL, byteArrayOf(0x05)) }    // activate and reset (it disconnects)
            log("Done.")
        } finally { s.close() }
    }

    /** Meshtastic's ESP32 OTA loader over Bluetooth (after the radio restarted into it). */
    suspend fun esp32Ble(deviceId: String, image: ByteArray, log: (String) -> Unit, progress: (Float) -> Unit) {
        val s = Session(BleHelper())
        try {
            log("Connecting to the OTA loader on $deviceId…")
            val info = s.h.connect(deviceId, "", pair = false)
            val services = info.optJSONArray("services")?.let { a -> (0 until a.length()).map { a.getString(it).lowercase() } } ?: emptyList()
            if (Esp32OtaCore.SERVICE !in services) error("That device isn't running the OTA loader. It needs Meshtastic 2.7.18 or newer, installed with the web flasher.")
            s.h.subscribe(Esp32OtaCore.SERVICE, Esp32OtaCore.NOTIFY)
            suspend fun line(timeoutMs: Long): String = s.next(Esp32OtaCore.NOTIFY, timeoutMs).decodeToString().trim().also { if (it.isNotBlank()) log(it) }
            suspend fun cmd(text: String, timeoutMs: Long) {
                s.h.write(Esp32OtaCore.SERVICE, Esp32OtaCore.WRITE, (text + "\n").toByteArray())
                while (true) { val l = line(timeoutMs); if (l.startsWith("ERR")) error(l); if (l.startsWith("OK")) return }
            }
            cmd("VERSION", 15_000)
            cmd("OTA ${image.size} ${Esp32OtaCore.hex(Esp32OtaCore.sha256(image))}", 120_000)
            val chunk = s.h.mtu.coerceIn(20, 512)
            var sent = 0
            while (sent < image.size) {
                val part = image.copyOfRange(sent, minOf(image.size, sent + chunk))
                s.h.write(Esp32OtaCore.SERVICE, Esp32OtaCore.WRITE, part)
                while (true) { val l = s.next(Esp32OtaCore.NOTIFY, 15_000).decodeToString().trim(); if (l.startsWith("ERR")) error(l); if (l.startsWith("ACK") || l.startsWith("OK")) break }
                sent += part.size
                progress(sent / image.size.toFloat())
            }
            while (true) { val l = line(180_000); if (l.startsWith("ERR")) error(l); if (l.startsWith("OK")) break }
            log("Done. The radio restarts on the new firmware.")
        } finally { s.close() }
    }
}
