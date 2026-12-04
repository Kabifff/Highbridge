// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FirmwareFilesTest {
    private fun zipWith(vararg names: String): File {
        val f = Files.createTempFile("fw", ".zip").toFile().apply { deleteOnExit() }
        ZipOutputStream(f.outputStream()).use { z -> names.forEach { n -> z.putNextEntry(ZipEntry(n)); z.write(n.toByteArray()); z.closeEntry() } }
        return f
    }

    @Test fun extractsNestedPackageIntoTheFolder() {
        val dir = Files.createTempDirectory("pkgs").toFile()
        val out = FirmwareFiles.extractEntry(zipWith("firmware/t-echo-ota.zip"), "firmware/t-echo-ota.zip", dir)
        assertEquals(File(dir, "t-echo-ota.zip").canonicalFile, out.canonicalFile)
        assertEquals("firmware/t-echo-ota.zip", out.readText())
    }

    @Test fun neverWritesOutsideTheFolder() {
        val root = Files.createTempDirectory("fwroot").toFile()
        val dir = File(root, "packages")
        val bad = "..\\..\\evil-ota.zip"
        val out = FirmwareFiles.extractEntry(zipWith(bad), bad, dir)
        assertEquals(dir.canonicalFile, out.canonicalFile.parentFile)
        assertFalse(File(root.parentFile, "evil-ota.zip").exists())
        assertEquals("evil-ota.zip", FirmwareFiles.safeEntryName("C:evil-ota.zip"))
        assertFailsWith<IOException> { FirmwareFiles.safeEntryName("firmware/..") }
        assertFailsWith<IOException> { FirmwareFiles.safeEntryName("firmware\\") }
        assertTrue(FirmwareFiles.safeEntryName("a/b\\c-ota.zip") == "c-ota.zip")
    }
}
