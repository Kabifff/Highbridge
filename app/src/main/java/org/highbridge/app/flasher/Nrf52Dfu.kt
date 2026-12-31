// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.flasher

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile

/** An application for an nRF52 radio, with the init packet its bootloader checks first. */
class Nrf52Package(val initPacket: ByteArray, val firmware: ByteArray) {
    companion object {
        /** Reads a Nordic update .zip: manifest.json names the init packet and the application. */
        fun read(f: File): Nrf52Package = ZipFile(f).use { z ->
            fun entry(name: String): ByteArray = z.getEntry(name)?.let { e -> require(e.size <= 4_000_000) { "That package is too big." }; z.getInputStream(e).use { it.readBytes() } } ?: error("The package has no $name.")
            val app = JSONObject(entry("manifest.json").decodeToString()).getJSONObject("manifest").optJSONObject("application") ?: error("This package has no application in it.")
            Nrf52Package(entry(app.getString("dat_file")), entry(app.getString("bin_file")))
        }

        /**
         * The application from a bootloader's CURRENT.UF2. It starts where the Bluetooth stack (SoftDevice) ends, which the
         * stack's own information block says. The stack stays on the radio; its ID tells the bootloader what the app needs.
         */
        fun fromBackup(uf2: ByteArray): Nrf52Package {
            Uf2.validate(uf2)
            val bb = ByteBuffer.wrap(uf2).order(ByteOrder.LITTLE_ENDIAN)
            val pages = java.util.TreeMap<Int, ByteArray>()
            for (i in 0 until uf2.size / 512) { val o = i * 512; val n = bb.getInt(o + 16); require(n in 1..476) { "That UF2 file is damaged." }; pages[bb.getInt(o + 12)] = uf2.copyOfRange(o + 32, o + 32 + n) }
            fun word(a: Int): Int? = pages.floorEntry(a)?.let { (at, d) -> if (a - at + 4 <= d.size) ByteBuffer.wrap(d).order(ByteOrder.LITTLE_ENDIAN).getInt(a - at) else null }
            require(word(0x3004) == 0x51B1E5DB) { "This backup has no Bluetooth stack in it, so Highbridge can't tell where the firmware starts." }
            val start = word(0x3008)!!; val id = word(0x300C)!! and 0xFFFF
            val app = pages.tailMap(start, true)
            require(start > 0 && app.isNotEmpty()) { "This backup has no firmware in it." }
            val end = app.lastEntry()!!.let { it.key + it.value.size }
            require(end - start in 1..1_000_000) { "That UF2 file is damaged." }
            val image = ByteArray(end - start) { -1 }
            app.forEach { (a, d) -> d.copyInto(image, a - start) }
            val crc = Nrf52Dfu.crc16(image)
            return Nrf52Package(byteArrayOf(0x52, 0, -1, -1, -1, -1, -1, -1, 1, 0, id.toByte(), (id shr 8).toByte(), crc.toByte(), (crc shr 8).toByte()), image)
        }
    }
}

/**
 * Installs over USB through the nRF52 bootloader's serial port, the way adafruit-nrfutil does (Nordic's legacy
 * "HCI over SLIP" protocol): each packet has a header, a payload and a CRC-16, and the radio acknowledges it.
 */
class Nrf52Dfu(private val port: EspPort, private val log: (String) -> Unit, private val waitScale: Double = 1.0) {
    /** The bootloader stopped answering; starting again from the top can still work. */
    class NoAnswer : IOException("The bootloader stopped answering. Unplug the radio, double-press its reset button to get its drive, and install from there.")

    private var seq = 0
    private suspend fun rest(seconds: Double) = delay((seconds * 1000 * waitScale).toLong())

    private fun ack(timeoutMs: Long): Int? {
        val end = System.currentTimeMillis() + timeoutMs; val buf = ByteArray(256); val frame = ByteArrayOutputStream()
        while (System.currentTimeMillis() < end) {
            val n = port.read(buf, 50)
            for (i in 0 until n) if (buf[i] == 0xC0.toByte()) {
                val f = frame.toByteArray(); frame.reset()
                if (f.isNotEmpty()) { val first = if (f[0] == 0xDB.toByte() && f.size > 1) (if (f[1] == 0xDC.toByte()) 0xC0 else 0xDB) else f[0].toInt() and 0xFF; return (first shr 3) and 7 }
            } else frame.write(buf[i].toInt())
        }
        return null
    }

    private fun send(payload: ByteArray) {
        seq = (seq + 1) % 8
        val bytes = packet(seq, payload)
        repeat(4) {
            port.purge(); port.write(bytes, 2_000)
            if (ack((1_000 * waitScale).toLong().coerceAtLeast(20)) == (seq + 1) % 8) return
        }
        throw NoAnswer()
    }

    suspend fun install(p: Nrf52Package, onProgress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        val size = p.firmware.size; val pages = size / 4096 + 1; val erase = maxOf(0.5, pages * 0.0897)
        seq = 0
        send(le(3, 4, 0, 0, size))
        log("Making room for the firmware…"); rest(erase)
        send(le(1) + p.initPacket + byteArrayOf(0, 0))
        log("Sending the firmware…")
        var n = 0
        for (at in 0 until size step 512) {
            send(le(4) + p.firmware.copyOfRange(at, minOf(size, at + 512)))
            if (n++ % 8 == 0) rest(0.1024)
            onProgress(minOf(size, at + 512) / size.toFloat())
        }
        rest(0.1024)
        send(le(5))
        // The bootloader now copies the firmware into place. Closing the port too early restarts it halfway.
        log("The radio is putting the firmware in place. Keep it plugged in…"); rest(erase + pages * 0.1024)
    }

    companion object {
        private fun le(vararg v: Int): ByteArray = ByteBuffer.allocate(4 * v.size).order(ByteOrder.LITTLE_ENDIAN).apply { v.forEach { putInt(it) } }.array()

        fun crc16(b: ByteArray): Int {
            var c = 0xFFFF
            for (x in b) {
                c = ((c shr 8) and 0xFF) or ((c shl 8) and 0xFF00); c = c xor (x.toInt() and 0xFF)
                c = c xor ((c and 0xFF) shr 4); c = (c xor (c shl 12)) and 0xFFFF; c = (c xor ((c and 0xFF) shl 5)) and 0xFFFF
            }
            return c
        }

        internal fun packet(seq: Int, payload: ByteArray): ByteArray {
            val h = intArrayOf(seq or (((seq + 1) % 8) shl 3) or 0xC0, 14 or ((payload.size and 0xF) shl 4), (payload.size and 0xFF0) shr 4)
            val body = byteArrayOf(h[0].toByte(), h[1].toByte(), h[2].toByte(), (-(h.sum())).toByte()) + payload
            val crc = crc16(body); val out = ByteArrayOutputStream(); out.write(0xC0)
            for (b in body + byteArrayOf(crc.toByte(), (crc shr 8).toByte())) when (b) { 0xC0.toByte() -> { out.write(0xDB); out.write(0xDC) }; 0xDB.toByte() -> { out.write(0xDB); out.write(0xDD) }; else -> out.write(b.toInt()) }
            out.write(0xC0); return out.toByteArray()
        }

        /** Up to three sessions: the radio can drop off USB once just after it enters its bootloader. [open] gives a freshly opened port and how to close it. */
        suspend fun run(p: Nrf52Package, log: (String) -> Unit, open: suspend (attempt: Int) -> Pair<EspPort, () -> Unit>, onProgress: (Float) -> Unit) {
            var last: Exception = NoAnswer()
            for (attempt in 1..3) {
                val (port, close) = open(attempt)
                try { Nrf52Dfu(port, log).install(p, onProgress); return } catch (e: IOException) { last = e } finally { runCatching { close() } }
                if (attempt < 3) { log("The connection was interrupted. Starting again…"); delay(2_000) }
            }
            throw last
        }
    }
}

/** Copies of radios' firmware, kept in one folder. The file name says which board and when. */
class RadioBackups(private val dir: File) {
    data class Backup(val file: File, val board: String, val timeMs: Long, val firmware: String?) { val isUf2 get() = file.extension == "uf2" }

    fun list(): List<Backup> = dir.listFiles().orEmpty().filter { it.extension == "uf2" || it.extension == "bin" }.mapNotNull { f ->
        val m = Regex("""(.+)_(\d{8}-\d{6})""").matchEntire(f.nameWithoutExtension) ?: return@mapNotNull null
        val at = runCatching { stamp().parse(m.groupValues[2])!!.time }.getOrNull() ?: return@mapNotNull null
        Backup(f, m.groupValues[1].replace('_', ' '), at, runCatching { File(f.path + ".txt").readText().ifBlank { null } }.getOrNull())
    }.sortedByDescending { it.timeMs }

    fun save(bytes: ByteArray, board: String, uf2: Boolean, now: Long = System.currentTimeMillis()): Backup {
        if (uf2) Uf2.validate(bytes)
        dir.mkdirs()
        val name = safeName(board)
        val f = File(dir, "${name}_${stamp().format(java.util.Date(now))}.${if (uf2) "uf2" else "bin"}")
        // Under another name until it's whole, so a full disk never leaves a backup that looks good.
        val part = File(dir, f.name + ".part")
        try { part.writeBytes(bytes); check(part.length() == bytes.size.toLong() && part.renameTo(f)) { "Couldn't save the backup." } } finally { part.delete() }
        val label = describe(if (uf2) uf2Text(bytes) else bytes)
        runCatching { File(f.path + ".txt").writeText(label.orEmpty()) }
        return Backup(f, name.replace('_', ' '), now, label)
    }
    fun delete(b: Backup) { b.file.delete(); File(b.file.path + ".txt").delete() }

    companion object {
        fun safeName(board: String) = board.replace(Regex("[^A-Za-z0-9.-]+"), "_").trim('_', '.').take(40).ifEmpty { "radio" }
        private fun stamp() = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US)
        private fun uf2Text(u: ByteArray): ByteArray { val o = ByteArrayOutputStream(); for (i in 0 until u.size / 512) o.write(u, i * 512 + 32, 256); return o.toByteArray() }
        private val MESHCORE = Regex("""\bv(\d+\.\d+\.\d+)-([0-9a-f]{7})\b""")
        private val MESHTASTIC = Regex("""\b(2\.\d+\.\d+)\.([0-9a-f]{7})\b""")
        /** What firmware an image holds, from the version text inside it. The first one found counts; later ones can be leftovers. */
        fun describe(image: ByteArray): String? {
            // In pieces, with a little overlap, so a 16 MB image doesn't become one enormous string.
            var at = 0
            while (at < image.size) {
                val s = String(image, at, minOf(1 shl 20, image.size - at), Charsets.ISO_8859_1)
                val a = MESHCORE.find(s); val b = MESHTASTIC.find(s)
                if (a != null || b != null) return if (b == null || a != null && a.range.first < b.range.first) "MeshCore v${a!!.groupValues[1]}" else "Meshtastic ${b.groupValues[1]}"
                at += (1 shl 20) - 64
            }
            return null
        }
    }
}
