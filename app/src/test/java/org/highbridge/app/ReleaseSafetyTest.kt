// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.highbridge.app.flasher.FirmwareZip
import org.highbridge.app.update.downloadReleaseFile
import org.highbridge.protocol.meshtastic.ProtoFields
import org.junit.Assert.*
import org.junit.Test

class ReleaseSafetyTest {
    @Test fun radioSettingsPreserveValidBoundaries() {
        val fields = ProtoFields.EMPTY.withNum(1, -1L).withString(536_870_911, "unknown field")
        assertEquals(fields, ProtoFields.parse(fields.encode()))
        val truncated = ProtoFields.EMPTY.withString(2, "test").encode().dropLast(1).toByteArray()
        assertThrows(IllegalArgumentException::class.java) { ProtoFields.parse(truncated) }
    }

    @Test fun firmwareImagesRespectSizeLimitAndExistingPackageIsReplacedIntact() {
        val dir = Files.createTempDirectory("firmware-test").toFile()
        try {
            val raw = File(dir, "image.bin")
            RandomAccessFile(raw, "rw").use { it.setLength(64L * 1024 * 1024 + 1) }
            assertThrows(IOException::class.java) { FirmwareZip.readImage(raw) }

            val zip = File(dir, "download.zip")
            val name = "board-ota.zip"
            val bytes = byteArrayOf(1, 2, 3)
            ZipOutputStream(zip.outputStream()).use {
                it.putNextEntry(ZipEntry(name))
                it.write(bytes)
                it.closeEntry()
            }
            File(dir, name).writeText("old package")
            assertArrayEquals(bytes, FirmwareZip.read(zip, name))
            assertArrayEquals(bytes, FirmwareZip.extract(zip, name, dir).readBytes())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun failedDownloadPreservesPreviousFileAndCleansTemporaryFiles() {
        val dir = Files.createTempDirectory("download-test").toFile()
        try {
            val out = File(dir, "radio.bin").apply { writeText("previous") }
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { downloadReleaseFile("http://localhost", "test", out, 8, null) {} }
            }
            assertEquals("previous", out.readText())
            assertEquals(listOf(out), dir.listFiles()!!.toList())
        } finally {
            dir.deleteRecursively()
        }
    }
}
