// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.flasher

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipFile
import org.highbridge.app.update.publishFile

/**
 * Reading downloaded firmware zips: Meshtastic packs every board for one chip into a zip, and nRF52
 * Bluetooth update packages are zips too. Plain Kotlin, shared by the Android and desktop apps.
 */
object FirmwareZip {
    /** True if [f] is a Nordic Bluetooth update package (a manifest and an init packet) rather than a zip of images. */
    fun isDfuPackage(f: File): Boolean = runCatching {
        ZipFile(f).use { z -> z.getEntry("manifest.json") != null && z.entries().asSequence().any { it.name.endsWith(".dat") } }
    }.getOrDefault(false)

    /** Images inside a zip that can be installed, full installs first. */
    fun entries(f: File): List<String> = ZipFile(f).use { z ->
        val names = z.entries().asSequence().filter { !it.isDirectory }.map { it.name }.toList()
        names.filter { n ->
            val l = n.lowercase().substringAfterLast('/')
            ((l.endsWith(".bin") || l.endsWith(".uf2")) && !l.contains("littlefs") && !l.contains("bleota") && !l.contains("debug") && !l.contains("-ota")) ||
                l.endsWith("-ota.zip") // Bluetooth update packages for nRF52 boards, inside Meshtastic's nrf52840 zip
        }.sortedWith(compareBy({ !it.contains("factory", true) && !it.contains("merged", true) }, { it }))
    }

    // Limit one board image (including UF2 framing), independently of the multi-board archive size.
    private const val MAX_IMAGE_BYTES = 64L * 1024 * 1024

    private fun copyImage(input: InputStream, output: OutputStream, size: Long) {
        if (size > MAX_IMAGE_BYTES) throw IOException("Firmware image exceeds 64 MiB")
        val buf = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > MAX_IMAGE_BYTES) throw IOException("Firmware image exceeds 64 MiB")
            output.write(buf, 0, n)
        }
        if (size >= 0 && size != total) throw IOException("Incomplete firmware image")
    }

    private fun imageBytes(input: InputStream, size: Long): ByteArray =
        ByteArrayOutputStream().also { copyImage(input, it, size) }.toByteArray()

    fun readImage(f: File): ByteArray = f.inputStream().use { imageBytes(it, f.length()) }

    /** The bytes of one file inside the zip. */
    fun read(f: File, entry: String): ByteArray = ZipFile(f).use { z ->
        val e = z.getEntry(entry) ?: throw IOException("$entry isn't in the zip")
        z.getInputStream(e).use { imageBytes(it, e.size) }
    }

    /** Copies a file inside the zip (a Bluetooth update package) out to a file of its own in [dir]. */
    fun extract(f: File, entry: String, dir: File): File = ZipFile(f).use { z ->
        val e = z.getEntry(entry) ?: throw IOException("$entry isn't in the zip")
        dir.mkdirs()
        val out = File(dir, safeEntryName(entry))
        // Never write outside the folder, whatever the zip calls the file.
        if (out.canonicalFile.parentFile != dir.canonicalFile) throw IOException("$entry has a name that can't be used")
        val temp = File.createTempFile("firmware-", ".part", dir)
        try {
            z.getInputStream(e).use { input -> temp.outputStream().use { copyImage(input, it, e.size) } }
            publishFile(temp, out)
            out
        } finally {
            temp.delete()
        }
    }

    /** The file name part of a zip entry: both slash kinds count as folder separators, and ".." or a drive name can't be one. */
    fun safeEntryName(entry: String): String {
        val name = entry.substringAfterLast('/').substringAfterLast('\\').substringAfterLast(':').trim()
        if (name.isEmpty() || name == "." || name == "..") throw IOException("$entry has a name that can't be used")
        return name
    }

    /** True if [name] contains every word of [filter]. Board names use dashes, underscores or nothing between words, so those don't count. */
    fun matches(name: String, filter: String): Boolean {
        val terms = filter.lowercase().split(Regex("[\\s,]+")).filter { it.isNotBlank() }
        val n = name.lowercase()
        val squashed = n.replace(Regex("[-_ ]"), "")
        return terms.all { n.contains(it) || squashed.contains(it.replace(Regex("[-_ ]"), "")) }
    }
}
