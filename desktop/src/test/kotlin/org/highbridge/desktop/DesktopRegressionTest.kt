// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertNull
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.app.pro.GpxTrackRecorder
import java.io.ByteArrayInputStream
import javax.xml.parsers.DocumentBuilderFactory

class DesktopRegressionTest {
    @Test fun recognizesMeshBluetoothAdvertisements() {
        assertEquals(ProtocolType.MESHTASTIC, BleDevice("id", "", -50, setOf(MeshtasticUuids.SERVICE.uppercase()), false).protocol)
        assertEquals(ProtocolType.MESHCORE, BleDevice("id", "", -50, setOf(NusUuids.SERVICE), false).protocol)
        assertEquals(ProtocolType.MESHCORE, BleDevice("id", "MeshCore test", null, emptySet(), false).protocol)
        assertNull(BleDevice("id", "Headphones", null, emptySet(), false).protocol)
        assertEquals(ProtocolType.MESHCORE, BleDevice("id", "Whisper-ab12", null, emptySet(), false).protocol)
    }

    @Test fun trayStatusLine() {
        assertEquals("No radios connected", trayStatus(0, 0))
        assertEquals("1 radio connected · 3 unread", trayStatus(1, 3))
        assertEquals("2 radios connected", trayStatus(2, 0))
    }

    @Test fun whisperOsRadiosAndFirmware() {
        val mc = org.highbridge.protocol.meshcore.MC
        val stock = org.highbridge.protocol.meshcore.MC.DeviceInfo(8, "13 Apr 2026", "Heltec V4", "v1.11.0")
        val whisper = org.highbridge.protocol.meshcore.MC.DeviceInfo(8, "08-Nov-2026", "Heltec V4 OLED", "1.5.1")
        assertEquals("MeshCore v1.11.0", stock.firmwareName)
        assertEquals("WhisperOS 1.5.1", whisper.firmwareName)
        assertTrue(org.highbridge.protocol.meshcore.MC.DeviceInfo(8, "", "", "WhisperOS v1.6").isWhisperOS)
        assertTrue(mc.isWhisperOSName("Whisper-ab12"))
        val uc = org.highbridge.app.flasher.UpdateChecker
        val installed = "WhisperOS 1.5.1 · Heltec V4 OLED"
        assertTrue(!uc.isUpdateFor("MeshCore", "v1.11.0", installed))
        assertTrue(uc.isUpdateFor("MeshCore", "v1.12.0", "MeshCore v1.11.0 · Heltec V4"))
        assertTrue(uc.replaceWarning("MeshCore", installed) != null)
    }

    @Test fun recognizesNordicUpdateAdvertisements() {
        assertTrue(WirelessUpdate.looksLikeDfu(BleDevice("id", "", null, setOf(WirelessUpdate.DFU_SERVICE), false)))
        assertTrue(WirelessUpdate.looksLikeDfu(BleDevice("id", "AdaDFU", null, emptySet(), false)))
    }

    @Test fun gpxExportContainsValidCoordinatesAndEscapedName() {
        val recorder = GpxTrackRecorder { 1_700_000_000_000L }
        recorder.record(44.9, -93.1, 250.0)
        recorder.record(45.0, -93.2)
        val xml = recorder.exportGpx("Radio & <test>")
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)))
        val ns = "http://www.topografix.com/GPX/1/1"
        assertEquals("Radio & <test>", doc.getElementsByTagNameNS(ns, "name").item(0).textContent)
        assertEquals(2, doc.getElementsByTagNameNS(ns, "trkpt").length)
        assertEquals("250.0", doc.getElementsByTagNameNS(ns, "ele").item(0).textContent)
        assertEquals("2023-11-14T22:13:20Z", doc.getElementsByTagNameNS(ns, "time").item(0).textContent)
        recorder.clear()
        assertEquals(0, recorder.count())
    }

    @Test fun macStorageUsesApplicationSupportAndCaches() {
        if (!Install.isMacOS || Install.portable) return
        assertEquals(java.io.File(System.getProperty("user.home"), "Library/Application Support/Highbridge"), Install.dataDir())
        assertEquals(java.io.File(System.getProperty("user.home"), "Library/Caches/Highbridge"), Install.cacheDir(Install.dataDir()))
    }
}
