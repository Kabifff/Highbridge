// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import com.fazecast.jSerialComm.SerialPort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.highbridge.app.flasher.EspPort
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.ZipFile

/** A COM port for the ESP32 ROM flasher, through jSerialComm. */
class JscEspPort(private val p: SerialPort) : EspPort {
    private var lastTimeout = -1

    override fun read(buf: ByteArray, timeoutMs: Int): Int {
        val t = timeoutMs.coerceAtLeast(1)
        if (t != lastTimeout) { p.setComPortTimeouts(SerialPort.TIMEOUT_READ_SEMI_BLOCKING or SerialPort.TIMEOUT_WRITE_BLOCKING, t, 2_000); lastTimeout = t }
        return p.readBytes(buf, buf.size).coerceAtLeast(0)
    }

    override fun write(data: ByteArray, timeoutMs: Int) {
        var off = 0
        while (off < data.size) {
            val n = p.writeBytes(data, data.size - off, off)
            if (n <= 0) throw IOException("The radio stopped answering. Check the cable.")
            off += n
        }
    }

    override fun setDtr(on: Boolean) { if (on) p.setDTR() else p.clearDTR() }
    override fun setRts(on: Boolean) { if (on) p.setRTS() else p.clearRTS() }
    override fun setBaud(baud: Int) { p.setBaudRate(baud) }
    override fun purge() { p.flushIOBuffers() }

    companion object {
        fun open(name: String): SerialPort {
            val p = SerialPort.getCommPort(name)
            p.setComPortParameters(115_200, 8, SerialPort.ONE_STOP_BIT, SerialPort.NO_PARITY)
            p.setFlowControl(SerialPort.FLOW_CONTROL_DISABLED)
            if (!p.openPort()) throw IOException("Couldn't open $name. Close any other program that is using it (a serial monitor, another radio app) and try again.")
            return p
        }
    }
}

/** A firmware image ready to install. */
class FirmwareImage(val name: String, val bytes: ByteArray) {
    val isUf2 get() = name.endsWith(".uf2", ignoreCase = true)
}

object FirmwareFiles {
    /** Where downloads go: %LOCALAPPDATA%\Highbridge\firmware on Windows. */
    fun dir(store: Store) = File(store.cacheDir, "firmware").apply { mkdirs() }

    /** Images inside a downloaded zip (Meshtastic packs every board for one chip into a zip). */
    fun zipEntries(f: File): List<String> = ZipFile(f).use { z ->
        val names = z.entries().asSequence().filter { !it.isDirectory }.map { it.name }.toList()
        names.filter { n ->
            val l = n.lowercase().substringAfterLast('/')
            ((l.endsWith(".bin") || l.endsWith(".uf2")) && !l.contains("littlefs") && !l.contains("bleota") && !l.contains("debug") && !l.contains("-ota")) ||
                l.endsWith("-ota.zip") // Bluetooth update packages for nRF52 boards, inside Meshtastic's nrf52840 zip
        }.sortedWith(compareBy({ !it.contains("factory", true) && !it.contains("merged", true) }, { it }))
    }

    /** Copies a zip inside the zip (a Bluetooth update package) out to a file of its own. */
    fun extractEntry(f: File, entry: String, dir: File): File = ZipFile(f).use { z ->
        val e = z.getEntry(entry) ?: throw IOException("$entry isn't in the zip")
        dir.mkdirs()
        val out = File(dir, safeEntryName(entry))
        // Never write outside the packages folder, whatever the zip calls the file.
        if (out.canonicalFile.parentFile != dir.canonicalFile) throw IOException("$entry has a name that can't be used")
        out.also { z.getInputStream(e).use { i -> it.outputStream().use { o -> i.copyTo(o) } } }
    }

    /** The file name part of a zip entry: both slash kinds count as folder separators, and ".." or a drive name can't be one. */
    internal fun safeEntryName(entry: String): String {
        val name = entry.substringAfterLast('/').substringAfterLast('\\').substringAfterLast(':').trim()
        if (name.isEmpty() || name == "." || name == "..") throw IOException("$entry has a name that can't be used")
        return name
    }

    fun readEntry(f: File, entry: String): FirmwareImage = ZipFile(f).use { z ->
        val e = z.getEntry(entry) ?: throw IOException("$entry isn't in the zip")
        FirmwareImage(entry.substringAfterLast('/'), z.getInputStream(e).use { it.readBytes() })
    }

    fun matches(name: String, filter: String): Boolean {
        val terms = filter.lowercase().split(Regex("[\\s,]+")).filter { it.isNotBlank() }
        val n = name.lowercase()
        // Board names are spelled with dashes, underscores or nothing between words depending on the project.
        val squashed = n.replace(Regex("[-_ ]"), "")
        return terms.all { n.contains(it) || squashed.contains(it.replace(Regex("[-_ ]"), "")) }
    }
}

/** Copies UF2 files to an nRF52 / RP2040 bootloader drive. */
object Uf2Drive {
    fun drives(): List<File> {
        val roots = if (Install.isMacOS) File("/Volumes").listFiles()?.filter { it.isDirectory } ?: emptyList()
            else File.listRoots().toList()
        return roots.filter { root -> runCatching { File(root, "INFO_UF2.TXT").isFile }.getOrDefault(false) }
    }

    /** The board name the bootloader reports, e.g. "RAK4631" or "Heltec T114". */
    fun describe(drive: File): String {
        val info = runCatching { File(drive, "INFO_UF2.TXT").readLines() }.getOrDefault(emptyList())
        val model = info.firstOrNull { it.startsWith("Model:") }?.substringAfter(':')?.trim()
        val board = info.firstOrNull { it.startsWith("Board-ID:") }?.substringAfter(':')?.trim()
        return listOfNotNull(drive.path.trimEnd('\\', '/'), model ?: board).joinToString(" · ")
    }

    /** Opening a port at 1200 baud and dropping DTR asks Arduino-style boards to restart into the bootloader. */
    suspend fun touch1200(port: String) = withContext(Dispatchers.IO) {
        val p = SerialPort.getCommPort(port)
        p.setComPortParameters(1200, 8, SerialPort.ONE_STOP_BIT, SerialPort.NO_PARITY)
        if (!p.openPort()) throw IOException("Couldn't open $port to restart the radio. Close any other program using it, or double-press the radio's reset button.")
        try { p.setDTR(); delay(50); p.clearDTR(); delay(250) } finally { runCatching { p.closePort() } }
    }

    /** Waits for a bootloader drive that wasn't there in [before]. Falls back to the only one showing. */
    suspend fun waitForDrive(before: Set<String>, timeoutMs: Long = 30_000): File? {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            val now = withContext(Dispatchers.IO) { drives() }
            now.firstOrNull { it.path !in before }?.let { delay(1_000); return it } // give Windows a moment to finish mounting it
            delay(500)
        }
        return withContext(Dispatchers.IO) { drives() }.singleOrNull()
    }

    /**
     * Copies the file. The bootloader restarts the radio as soon as the last block lands, so Windows sometimes
     * reports an error closing the file even though everything arrived; we check whether the drive went away.
     */
    suspend fun copy(drive: File, img: FirmwareImage, onProgress: (Float) -> Unit): Boolean = withContext(Dispatchers.IO) {
        val out = File(drive, "FIRMWARE.UF2")
        var written = 0
        val data = img.bytes
        try {
            FileOutputStream(out).use { o ->
                while (written < data.size) {
                    val n = minOf(16 * 1024, data.size - written)
                    o.write(data, written, n); written += n
                    onProgress(written / data.size.toFloat())
                }
                o.flush(); runCatching { o.fd.sync() }
            }
        } catch (e: IOException) {
            if (written < data.size) throw IOException("The drive went away partway through the copy. Restart the radio into its bootloader and try again.", e)
        }
        // A radio that took the update restarts, and its drive disappears.
        val end = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < end) {
            if (!runCatching { File(drive, "INFO_UF2.TXT").isFile }.getOrDefault(false)) return@withContext true
            delay(500)
        }
        false
    }
}
