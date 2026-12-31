// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.flasher

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/**
 * The few things the flasher needs from a USB serial port. Android wraps usb-serial-for-android's
 * port (UsbEspPort); the Windows app wraps a jSerialComm port. Plain Kotlin, so both apps share it.
 */
interface EspPort {
    /** Reads what's waiting, up to [timeoutMs]; returns the byte count (0 when nothing came). */
    fun read(buf: ByteArray, timeoutMs: Int): Int
    fun write(data: ByteArray, timeoutMs: Int)
    fun setDtr(on: Boolean)
    fun setRts(on: Boolean)
    fun setBaud(baud: Int)
    /** Throws away anything buffered in either direction. */
    fun purge()
}

/**
 * Writes firmware to ESP32 boards through the chip's ROM bootloader, the same SLIP protocol
 * esptool uses. Works with USB-UART bridges (CP210x, CH340) and native USB (ESP32-S3).
 * Reading the flash back, erasing it all and restoring a backup need more than the ROM offers, so [startStub] first
 * loads Espressif's flasher stub into the chip's memory. Nothing of it stays on the radio.
 */
class EspRomFlasher(private val port: EspPort, private val nativeUsb: Boolean, private val log: (String) -> Unit) {
    private var chip = "ESP32"
    private var statusLen = 4
    private var stub = false
    private var baud = 115_200

    private fun slip(data: ByteArray): ByteArray {
        val o = ByteArrayOutputStream(); o.write(0xC0)
        for (b in data) when (b.toInt() and 0xFF) { 0xC0 -> { o.write(0xDB); o.write(0xDC) }; 0xDB -> { o.write(0xDB); o.write(0xDD) }; else -> o.write(b.toInt()) }
        o.write(0xC0); return o.toByteArray()
    }

    /** Bytes read past the end of the last packet; the next reply often arrives in the same read. */
    private var pending = ByteArray(0)

    private fun readPacket(timeoutMs: Long): ByteArray? {
        val end = System.currentTimeMillis() + timeoutMs
        val buf = ByteArray(1024)
        val pkt = ByteArrayOutputStream(); var inPkt = false; var esc = false
        while (true) {
            val chunk = if (pending.isNotEmpty()) pending.also { pending = ByteArray(0) } else {
                if (System.currentTimeMillis() >= end) return null
                val n = runCatching { port.read(buf, 100) }.getOrDefault(0)
                if (n <= 0) continue
                buf.copyOf(n)
            }
            for (i in chunk.indices) {
                val v = chunk[i].toInt() and 0xFF
                if (v == 0xC0) {
                    if (inPkt && pkt.size() > 0) { pending = chunk.copyOfRange(i, chunk.size); return pkt.toByteArray() }
                    inPkt = true; pkt.reset(); continue
                }
                if (!inPkt) continue
                if (esc) { pkt.write(if (v == 0xDC) 0xC0 else if (v == 0xDD) 0xDB else v); esc = false }
                else if (v == 0xDB) esc = true else pkt.write(v)
            }
        }
    }

    private fun command(op: Int, data: ByteArray, checksum: Int = 0, timeoutMs: Long = 3_000): Pair<Int, ByteArray> {
        val b = ByteBuffer.allocate(8 + data.size).order(ByteOrder.LITTLE_ENDIAN)
        b.put(0).put(op.toByte()).putShort(data.size.toShort()).putInt(checksum).put(data)
        port.write(slip(b.array()), 2_000)
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            val p = readPacket(end - System.currentTimeMillis()) ?: break
            if (p.size < 8 || p[0].toInt() != 1 || (p[1].toInt() and 0xFF) != op) continue
            val bb = ByteBuffer.wrap(p).order(ByteOrder.LITTLE_ENDIAN)
            val value = bb.getInt(4)
            val body = p.copyOfRange(8, p.size)
            if (body.size >= statusLen && body[body.size - statusLen].toInt() != 0)
                error("Bootloader error 0x%02x on command 0x%02x".format(body[body.size - statusLen + 1], op))
            return value to body
        }
        error("No reply from bootloader (command 0x%02x)".format(op))
    }

    private fun le(vararg v: Int): ByteArray = ByteBuffer.allocate(4 * v.size).order(ByteOrder.LITTLE_ENDIAN).apply { v.forEach { putInt(it) } }.array()

    /** Pulses EN / IO0 through RTS / DTR to restart into the bootloader. */
    private suspend fun enterBootloader() {
        if (nativeUsb) {
            port.setRts(false); port.setDtr(false); delay(100)
            port.setDtr(true); port.setRts(false); delay(100)
            port.setRts(true); port.setDtr(false); port.setRts(true); delay(100)
            port.setDtr(false); port.setRts(false)
        } else {
            port.setDtr(false); port.setRts(true); delay(100)
            port.setDtr(true); port.setRts(false); delay(50)
            port.setDtr(false)
        }
        delay(300)
        runCatching { port.purge() }
        pending = ByteArray(0)
    }

    suspend fun connect(): String = withContext(Dispatchers.IO) {
        port.setBaud(115_200); baud = 115_200; stub = false; statusLen = 4
        repeat(4) { attempt ->
            enterBootloader()
            val sync = byteArrayOf(0x07, 0x07, 0x12, 0x20) + ByteArray(32) { 0x55 }
            repeat(6) {
                if (runCatching { command(0x08, sync, timeoutMs = 300) }.isSuccess) {
                    repeat(7) { readPacket(50) } // drain the extra sync replies
                    val magic = runCatching { command(0x0A, le(0x40001000)).first }.getOrDefault(0)
                    chip = when (magic) {
                        0x00f01d83 -> "ESP32"; 0x000007c6 -> "ESP32-S2"; 0x9 -> "ESP32-S3"
                        0x6921506f, 0x1b31506f, 0x4881606F, 0x4361606f -> "ESP32-C3"; 0x2CE0806F -> "ESP32-C6"
                        else -> "ESP32 family (0x%08x)".format(magic)
                    }
                    if (chip.startsWith("ESP32 family")) chipFromSecurityInfo()?.let { chip = it }
                    log("Connected to $chip ROM bootloader")
                    command(0x0D, ByteArray(8))                                                  // SPI_ATTACH
                    command(0x0B, le(0, 16 * 1024 * 1024, 0x10000, 0x1000, 0x100, 0xFFFF))       // SPI_SET_PARAMS
                    return@withContext chip
                }
            }
            log("Sync attempt ${attempt + 1} failed, retrying…")
        }
        error("Couldn't reach the ESP32 bootloader. Hold BOOT while plugging in, then try again.")
    }

    /** Faster transfers after connecting (ROM CHANGE_BAUDRATE). Skipped for native USB, where baud doesn't matter. */
    suspend fun speedUp(baud: Int = 460_800) = withContext(Dispatchers.IO) {
        if (nativeUsb) return@withContext
        command(0x0F, le(baud, if (stub) this@EspRomFlasher.baud else 0)); delay(50)
        port.setBaud(baud); this@EspRomFlasher.baud = baud; delay(50)
        log("Switched to $baud baud")
    }

    /** Newer chip revisions have other magic numbers, but every ROM since the S3 can name its chip. */
    private fun chipFromSecurityInfo(): String? = runCatching {
        val body = command(0x14, ByteArray(0), timeoutMs = 500).second
        if (body.size < 20 + statusLen) null else CHIP_IDS[ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN).getInt(12)]
    }.getOrNull()

    private fun readReg(address: Int): Int = command(0x0A, le(address)).first
    private fun writeReg(address: Int, value: Int) { command(0x09, le(address, value, -1, 0)) }

    /** Over a chip's own USB port its watchdogs keep running and would restart it partway through a long read (esptool does the same). */
    private fun quietWatchdogs() {
        if (!nativeUsb) return
        val w = when (chip) {   // watchdog settings, its lock, the second watchdog's settings, its lock and key, and its feed-itself bit
            "ESP32-S3" -> intArrayOf(0x60008098, 0x600080B0, 0x600080B4, 0x600080B8, 0x8F1D312A.toInt(), 1 shl 31)
            "ESP32-C3" -> intArrayOf(0x60008090, 0x600080A8, 0x600080AC, 0x600080B0, 0x8F1D312A.toInt(), 1 shl 31)
            "ESP32-C6" -> intArrayOf(0x600B1C00, 0x600B1C18, 0x600B1C1C, 0x600B1C20, 0x50D83AA1, 1 shl 18)
            else -> return
        }
        writeReg(w[1], 0x50D83AA1); writeReg(w[0], 0); writeReg(w[1], 0)
        writeReg(w[3], w[4]); writeReg(w[2], readReg(w[2]) or w[5]); writeReg(w[3], 0)
    }

    /** Loads the flasher stub into the chip's memory and starts it. Call it after [connect] and before [speedUp]. */
    suspend fun startStub() = withContext(Dispatchers.IO) {
        val name = chip.lowercase().replace("-", "")
        val json = EspRomFlasher::class.java.getResourceAsStream("/esp-stubs/$name.json")?.use { JSONObject(it.readBytes().decodeToString()) }
            ?: error("Highbridge can't read or erase this chip ($chip).")
        quietWatchdogs()
        log("Loading the flasher into the radio's memory…")
        for (part in listOf("text", "data")) {
            val bytes = java.util.Base64.getDecoder().decode(json.optString(part).ifEmpty { continue })
            val blocks = (bytes.size + RAM_BLOCK - 1) / RAM_BLOCK
            command(0x05, le(bytes.size, blocks, RAM_BLOCK, json.getLong("${part}_start").toInt()))
            for (seq in 0 until blocks) {
                val b = bytes.copyOfRange(seq * RAM_BLOCK, minOf(bytes.size, (seq + 1) * RAM_BLOCK))
                command(0x07, le(b.size, seq, 0, 0) + b, checksum(b))
            }
        }
        // The stub can start before the ROM answers, so the greeting may be the first thing back.
        val b = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).put(0).put(0x06).putShort(8).putInt(0).putInt(0).putInt(json.getLong("entry").toInt())
        port.write(slip(b.array()), 2_000)
        for (i in 0 until 6) {
            val p = readPacket(3_000) ?: break
            if (p.contentEquals("OHAI".toByteArray())) { stub = true; statusLen = 2; return@withContext }
        }
        error("The flasher didn't start. Unplug the radio, plug it back in and try again.")
    }

    /** The flash chip's size in bytes, from its own ID, or null when it isn't one we know. */
    suspend fun flashSize(): Int? = withContext(Dispatchers.IO) { runCatching { flashSizeOf(flashId()) }.getOrNull() }

    /** Asks the flash chip for its ID (RDID) through the SPI controller's registers. */
    private fun flashId(): Int {
        val old = chip == "ESP32"
        val base = when (chip) { "ESP32" -> 0x3FF42000; "ESP32-S2" -> 0x3F402000; "ESP32-C6" -> 0x60003000; "ESP32-S3", "ESP32-C3" -> 0x60002000; else -> error("unknown chip") }
        val usr = base + (if (old) 0x1C else 0x18); val usr2 = base + (if (old) 0x24 else 0x20)
        val length = base + (if (old) 0x2C else 0x28); val w0 = base + (if (old) 0x80 else 0x58)
        val hadUsr = readReg(usr); val hadUsr2 = readReg(usr2); val run = 1 shl 18
        writeReg(length, 23); writeReg(usr, (1 shl 31) or (1 shl 28)); writeReg(usr2, (7 shl 28) or 0x9F); writeReg(w0, 0); writeReg(base, run)
        check((0 until 10).any { readReg(base) and run == 0 }) { "The flash chip didn't answer" }
        val id = readReg(w0) and 0xFFFFFF
        writeReg(usr, hadUsr); writeReg(usr2, hadUsr2)
        return id
    }

    private fun setFlashSize(bytes: Int) { command(0x0B, le(0, bytes, 0x10000, 0x1000, 0x100, 0xFFFF)) }

    /** Reads the whole flash, checked against the radio's own checksum. Needs [startStub]. */
    suspend fun readAll(size: Int, onProgress: (Float) -> Unit): ByteArray = withContext(Dispatchers.IO) {
        check(stub); setFlashSize(size)
        val out = ByteArray(size); var have = 0
        command(0xD2, le(0, size, 0x1000, 64))
        while (have < size) {
            ensureActive()
            val p = readPacket(5_000) ?: error("The radio stopped sending. Check the cable and try again.")
            if (p.size > size - have || p.size < 0x1000 && have + p.size < size) error("Part of the data went missing. Check the cable and try again.")
            p.copyInto(out, have); have += p.size
            port.write(slip(le(have)), 2_000)
            onProgress(have / size.toFloat())
        }
        val sum = readPacket(5_000)
        if (sum == null || !sum.contentEquals(MessageDigest.getInstance("MD5").digest(out))) error("The copy doesn't match the radio. Check the cable and try again.")
        out
    }

    /** Erases everything on the flash. Needs [startStub]. */
    suspend fun eraseAll() = withContext(Dispatchers.IO) { check(stub); log("Erasing everything…"); command(0xD0, ByteArray(0), timeoutMs = 180_000); Unit }

    /** Writes a full copy of the flash back, compressed on the way over. Needs [startStub]. */
    suspend fun writeAll(image: ByteArray, onProgress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        check(stub); setFlashSize(image.size)
        val packed = ByteArrayOutputStream().also { o -> java.util.zip.DeflaterOutputStream(o, java.util.zip.Deflater(9)).use { it.write(image) } }.toByteArray()
        val blocks = (packed.size + STUB_BLOCK - 1) / STUB_BLOCK
        command(0x10, le(image.size, blocks, STUB_BLOCK, 0))
        for (seq in 0 until blocks) {
            ensureActive()
            val b = packed.copyOfRange(seq * STUB_BLOCK, minOf(packed.size, (seq + 1) * STUB_BLOCK))
            // Not sent again after a failure: the stub unpacks as it goes, so a repeat would corrupt what follows.
            // Empty flash packs very small, so one block can stand for megabytes of erasing.
            command(0x11, le(b.size, seq, 0, 0) + b, checksum(b), timeoutMs = 180_000)
            onProgress((seq + 1) / blocks.toFloat())
        }
        command(0x12, le(1), timeoutMs = 60_000)
        log("Verifying…")
        val sum = command(0x13, le(0, image.size, 0, 0), timeoutMs = 15_000L + image.size / 20).second.copyOf(16)
        if (!sum.contentEquals(MessageDigest.getInstance("MD5").digest(image))) error("Verify failed: flash doesn't match the file")
        log("Verified.")
    }

    /** Restarts the radio into its firmware. */
    suspend fun restart() { log("Restarting the radio…"); port.setDtr(false); port.setRts(true); delay(100); port.setRts(false) }

    private fun checksum(b: ByteArray): Int = b.fold(0xEF) { c, x -> c xor (x.toInt() and 0xFF) }

    suspend fun flash(image: ByteArray, offset: Int, onProgress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        imageProblem(image, offset, chip)?.let { error(it) }
        flashSize()?.let { size -> if (offset.toLong() + image.size > size) error("This file is too big for the radio's ${size / 1024 / 1024} MB of storage. Nothing was written.") }
        val block = 0x400
        val blocks = (image.size + block - 1) / block
        val begin = if (chip == "ESP32") le(image.size, blocks, block, offset) else le(image.size, blocks, block, offset, 0)
        log("Erasing ${image.size / 1024} KB at 0x%x…".format(offset))
        command(0x02, begin, timeoutMs = 10_000L + image.size / 40)
        for (seq in 0 until blocks) {
            val chunk = image.copyOfRange(seq * block, minOf(image.size, (seq + 1) * block)).let { if (it.size < block) it + ByteArray(block - it.size) { 0xFF.toByte() } else it }
            var cs = 0xEF; chunk.forEach { cs = cs xor (it.toInt() and 0xFF) }
            var tries = 0
            while (true) {
                val ok = runCatching { command(0x03, le(chunk.size, seq, 0, 0) + chunk, cs, timeoutMs = 5_000) }.isSuccess
                if (ok) break
                if (++tries >= 3) error("Write failed at block $seq")
            }
            onProgress((seq + 1) / blocks.toFloat())
        }
        log("Verifying…")
        val (_, md5Body) = command(0x13, le(offset, image.size, 0, 0), timeoutMs = 15_000L + image.size / 20)
        val got = String(md5Body.copyOfRange(0, minOf(32, md5Body.size))).lowercase()
        val want = MessageDigest.getInstance("MD5").digest(image).joinToString("") { "%02x".format(it) }
        if (got.length == 32 && got != want) error("Verify failed: flash doesn't match the file")
        log("Verified. Restarting the radio…")
        runCatching { command(0x04, le(0), timeoutMs = 1_000) }
        port.setRts(true); delay(100); port.setRts(false)
    }

    companion object {
        private const val RAM_BLOCK = 0x800
        private const val STUB_BLOCK = 0x4000
        private val CHIP_IDS = mapOf(0 to "ESP32", 2 to "ESP32-S2", 5 to "ESP32-C3", 9 to "ESP32-S3", 13 to "ESP32-C6", 12 to "ESP32-C2", 16 to "ESP32-H2")

        /** Size from a flash chip's JEDEC ID, whose third byte is the capacity as a power of two. */
        fun flashSizeOf(id: Int): Int? = when (val c = (id shr 16) and 0xFF) { in 0x12..0x1A -> 1 shl c; in 0x32..0x3A -> 1 shl (c - 0x20); else -> null }

        /**
         * Why [image] can't go on [chip], from the chip number in its header, or null when nothing is wrong.
         * A full image for the ESP32 and S2 has its header at 0x1000, not at the start.
         */
        fun imageProblem(image: ByteArray, offset: Int, chip: String): String? {
            if (chip !in CHIP_IDS.values) return null
            for (at in if (offset == 0) listOf(0, 0x1000) else listOf(0)) {
                if (image.size < at + 24 || image[at].toInt() and 0xFF != 0xE9) continue
                val id = (image[at + 12].toInt() and 0xFF) or ((image[at + 13].toInt() and 0xFF) shl 8)
                val made = CHIP_IDS[id] ?: return null
                return if (made == chip) null else "This file is for $made but the radio is an $chip. Nothing was written."
            }
            return null
        }

        /** Meshtastic and MeshCore "factory"/"merged" images start at 0; app-only updates at 0x10000. */
        fun offsetFor(fileName: String): Int =
            if (fileName.contains("factory", true) || fileName.contains("merged", true)) 0 else 0x10000
    }
}
