// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app

import org.highbridge.app.flasher.FirmwareGuide
import org.highbridge.app.flasher.FirmwareZip
import org.highbridge.app.ui.I18n
import org.highbridge.app.ui.I18nFirmware
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class FirmwareGuideTest {
    @Test fun nightlyOnlyOffersBoardFilesFromOneBuild() {
        val checker = org.highbridge.app.flasher.UpdateChecker
        val html = """
            <a href="../firmware-heltec-v3-2.8.4.be967fb.bin">
            <a href="../firmware-t-echo-2.8.4.be967fb.uf2">
            <a href="../erase.uf2">
            <a href="https://example.org/firmware-test-2.8.4.be967fb.bin">
        """.trimIndent()
        val r = checker.nightlyIndex(html)
        assertEquals(2, r.assets.size)
        assertTrue(r.assets.all { it.url == "https://nightly.meshtastic.org/" + it.name })
        assertTrue(checker.buildStatus("Meshtastic 2.8.4.abc1234 · T_ECHO", r)!!.contains("Different build"))
        assertNull(checker.buildStatus("MeshCore 1.0", r))
        assertTrue(runCatching { checker.nightlyIndex(html + html.replace("be967fb", "abcdef0")) }.isFailure)
    }

    @After fun reset() { I18n.override = null; I18n.refreshSystem(Locale.ENGLISH) }

    private fun zipWith(vararg names: String): File {
        val f = Files.createTempFile("fw", ".zip").toFile().apply { deleteOnExit() }
        ZipOutputStream(f.outputStream()).use { z -> names.forEach { n -> z.putNextEntry(ZipEntry(n)); z.write(n.toByteArray()); z.closeEntry() } }
        return f
    }

    @Test fun everyProjectExplainsItselfAndGivesTips() {
        I18n.override = "en"
        for (p in listOf("Meshtastic", "MeshCore", "RNode", FirmwareGuide.BOOTLOADER)) {
            assertTrue(p, FirmwareGuide.about(p).isNotBlank())
            assertTrue(p, FirmwareGuide.tips(p).isNotEmpty())
        }
    }

    @Test fun describesMeshtasticFiles() {
        I18n.override = "en"
        assertEquals("Every ESP32-S3 board", FirmwareGuide.describe("Meshtastic", "firmware-esp32s3-2.7.15.abc1234.zip")?.kind)
        assertEquals("Every nRF52840 board", FirmwareGuide.describe("Meshtastic", "firmware-nrf52840-2.7.15.abc1234.zip")?.kind)
        assertEquals("Full install", FirmwareGuide.describe("Meshtastic", "firmware-heltec-v3-2.7.15.abc1234.factory.bin")?.kind)
        assertEquals("Update (keeps settings)", FirmwareGuide.describe("Meshtastic", "firmware/firmware-heltec-v3-2.7.15.abc1234.bin")?.kind)
        assertEquals("USB update", FirmwareGuide.describe("Meshtastic", "firmware-rak4631-2.7.15.abc1234.uf2")?.kind)
        assertEquals("Bluetooth update", FirmwareGuide.describe("Meshtastic", "firmware-rak4631-2.7.15.abc1234-ota.zip")?.kind)
    }

    @Test fun describesMeshCoreRoleAndFormat() {
        I18n.override = "en"
        assertEquals("Companion, Bluetooth · Full install", FirmwareGuide.describe("MeshCore", "Heltec_v3_companion_radio_ble-v1.10.0-abc-merged.bin")?.kind)
        assertEquals("Repeater · Update (keeps settings)", FirmwareGuide.describe("MeshCore", "Heltec_v4_repeater-v1.10.0-abc.bin")?.kind)
        assertEquals("Room server · USB update", FirmwareGuide.describe("MeshCore", "RAK_4631_room_server-v1.10.0-abc.uf2")?.kind)
        assertEquals("Companion, USB · Bluetooth update", FirmwareGuide.describe("MeshCore", "RAK_4631_companion_radio_usb-v1.10.0-abc.zip")?.kind)
    }

    @Test fun guessesTheProjectOfAPickedFile() {
        assertEquals("Meshtastic", FirmwareGuide.guessProject("firmware-heltec-v3-2.7.15.bin"))
        assertEquals("MeshCore", FirmwareGuide.guessProject("Heltec_v3_companion_radio_ble-v1.10.0.bin"))
        assertEquals("RNode", FirmwareGuide.guessProject("rnode_firmware_rak4631.zip"))
        assertEquals(FirmwareGuide.BOOTLOADER, FirmwareGuide.guessProject("update-rak4631_bootloader-0.9.2_nosd.uf2"))
        assertNull(FirmwareGuide.guessProject("something.bin"))
    }

    @Test fun onlyListsFilesHighbridgeCanInstall() {
        assertTrue(FirmwareGuide.installable("Meshtastic", "firmware-esp32s3-2.7.15.zip"))
        assertFalse(FirmwareGuide.installable("Meshtastic", "debug-elfs-esp32s3-2.7.15.zip"))
        assertFalse(FirmwareGuide.installable("MeshCore", "RAK_4631_companion_radio_ble-v1.10.0.hex"))
        assertTrue(FirmwareGuide.installable(FirmwareGuide.BOOTLOADER, "update-rak4631_bootloader-0.9.2_nosd.uf2"))
        assertFalse(FirmwareGuide.installable(FirmwareGuide.BOOTLOADER, "rak4631_bootloader-0.9.2_s140_6.1.1.zip"))
        assertTrue(FirmwareGuide.installable("RNode", "rnode_firmware_rak4631.zip"))
    }

    @Test fun marksTheBestMatchForTheConnectedRadio() {
        val mt = "Meshtastic 2.7.15 · HELTEC_V4"
        assertTrue(FirmwareGuide.isBestMatch("Meshtastic", "firmware-esp32s3-2.7.16.zip", mt))
        assertFalse(FirmwareGuide.isBestMatch("Meshtastic", "firmware-nrf52840-2.7.16.zip", mt))
        // Already on Meshtastic: the update that keeps settings, not the full install.
        assertTrue(FirmwareGuide.isBestMatch("Meshtastic", "firmware-heltec-v4-2.7.16.bin", mt))
        assertFalse(FirmwareGuide.isBestMatch("Meshtastic", "firmware-heltec-v4-2.7.16.factory.bin", mt))
        assertFalse(FirmwareGuide.isBestMatch("Meshtastic", "firmware-heltec-v3-2.7.16.bin", mt))
        // Coming from MeshCore: a full install of Meshtastic.
        val mc = "MeshCore 1.9 · Heltec V3"
        assertTrue(FirmwareGuide.isBestMatch("Meshtastic", "firmware-heltec-v3-2.7.16.factory.bin", mc))
        assertFalse(FirmwareGuide.isBestMatch("Meshtastic", "firmware-heltec-v3-2.7.16.bin", mc))
        assertTrue(FirmwareGuide.isBestMatch("MeshCore", "Heltec_v3_companion_radio_ble-v1.10.0-abc.bin", mc))
        assertFalse(FirmwareGuide.isBestMatch("MeshCore", "Heltec_v3_repeater-v1.10.0-abc.bin", mc))
        // WhisperOS speaks MeshCore but is its own firmware, so MeshCore is a full install there.
        val wos = "WhisperOS 1.5.1 · Heltec V3"
        assertTrue(FirmwareGuide.isBestMatch("MeshCore", "Heltec_v3_companion_radio_ble-v1.10.0-abc-merged.bin", wos))
        assertFalse(FirmwareGuide.isBestMatch("MeshCore", "Heltec_v3_companion_radio_ble-v1.10.0-abc.bin", wos))
        assertTrue(FirmwareGuide.isBestMatch("Meshtastic", "firmware-rak4631-2.7.16.uf2", "Meshtastic 2.7.15 · RAK4631"))
        assertFalse(FirmwareGuide.isBestMatch("Meshtastic", "firmware-heltec-v4-2.7.16.bin", null))
    }

    @Test fun knowsTheChipOfCommonBoards() {
        assertEquals("esp32s3", FirmwareGuide.boardChip("Meshtastic 2.7.15 · HELTEC_V3"))
        assertEquals("esp32s3", FirmwareGuide.boardChip("Meshtastic 2.7.15 · T_BEAM_S3_CORE"))
        assertEquals("esp32", FirmwareGuide.boardChip("Meshtastic 2.7.15 · TBEAM"))
        assertEquals("nrf52840", FirmwareGuide.boardChip("Meshtastic 2.7.15 · HELTEC_MESH_NODE_T114"))
        assertEquals("nrf52840", FirmwareGuide.boardChip("MeshCore 1.9 · LilyGo T-Echo"))
        assertNull(FirmwareGuide.boardChip("Meshtastic 2.7.15"))
        assertEquals("ESP32-S3", FirmwareGuide.espChipFor("firmware-esp32s3-2.7.15.zip"))
        assertEquals("ESP32", FirmwareGuide.espChipFor("firmware-esp32-2.7.15.zip"))
        assertNull(FirmwareGuide.espChipFor("firmware-nrf52840-2.7.15.zip"))
    }

    @Test fun opensZipsOfBoardsAndTellsPackagesApart() {
        val chipZip = zipWith("firmware-heltec-v3-2.7.15.bin", "firmware-heltec-v3-2.7.15.factory.bin", "littlefs-heltec-v3-2.7.15.bin", "bleota.bin")
        assertEquals(listOf("firmware-heltec-v3-2.7.15.factory.bin", "firmware-heltec-v3-2.7.15.bin"), FirmwareZip.entries(chipZip))
        assertFalse(FirmwareZip.isDfuPackage(chipZip))
        assertTrue(FirmwareZip.isDfuPackage(zipWith("manifest.json", "app.dat", "app.bin")))
        val dir = Files.createTempDirectory("pkgs").toFile()
        assertEquals(File(dir, "t-echo-ota.zip").canonicalFile,
            FirmwareZip.extract(zipWith("firmware/t-echo-ota.zip"), "firmware/t-echo-ota.zip", dir).canonicalFile)
        assertTrue(FirmwareZip.matches("Heltec_v3_companion_radio_ble.bin", "heltec-v3"))
    }

    @Test fun translatedIntoEveryLanguage() {
        for (m in listOf(I18nFirmware.nb, I18nFirmware.fr, I18nFirmware.de)) assertEquals(I18nFirmware.es.keys, m.keys)
        I18n.override = "nb"
        assertEquals("Hvilken fil trenger jeg?", org.highbridge.app.ui.tr("Which file do I need?"))
        assertEquals("Companion, Bluetooth · Full installasjon", FirmwareGuide.describe("MeshCore", "Heltec_v3_companion_radio_ble-v1.10.0-merged.bin")?.kind)
        I18n.override = "es"
        assertEquals("Todas las placas ESP32-S3", FirmwareGuide.describe("Meshtastic", "firmware-esp32s3-2.7.15.zip")?.kind)
    }
}
