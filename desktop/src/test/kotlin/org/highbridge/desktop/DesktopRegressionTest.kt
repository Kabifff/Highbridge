// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertNull
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.app.pro.GpxTrackRecorder
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.semantics.getAllSemanticsNodes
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

    @OptIn(androidx.compose.ui.InternalComposeUiApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
    @Test fun chatBubbleMenuAndRepeatsDialogClickWithoutHierarchyCrash() {
        val owners = mutableListOf<androidx.compose.ui.semantics.SemanticsOwner>()
        val platform = object : androidx.compose.ui.platform.PlatformContext by androidx.compose.ui.platform.PlatformContext.Empty {
            override val semanticsOwnerListener = object : androidx.compose.ui.platform.PlatformContext.SemanticsOwnerListener {
                override fun onSemanticsOwnerAppended(semanticsOwner: androidx.compose.ui.semantics.SemanticsOwner) { owners += semanticsOwner }
                override fun onSemanticsOwnerRemoved(semanticsOwner: androidx.compose.ui.semantics.SemanticsOwner) { owners -= semanticsOwner }
                override fun onSemanticsChange(semanticsOwner: androidx.compose.ui.semantics.SemanticsOwner) {}
                override fun onLayoutChange(semanticsOwner: androidx.compose.ui.semantics.SemanticsOwner, semanticsNodeId: Int) {}
            }
        }
        val surface = org.jetbrains.skia.Surface.makeRasterN32Premul(800, 600)
        val canvas = surface.canvas.asComposeCanvas()
        val scene = androidx.compose.ui.scene.CanvasLayersComposeScene(
            size = androidx.compose.ui.unit.IntSize(800, 600),
            composeSceneContext = object : androidx.compose.ui.scene.ComposeSceneContext {
                override val platformContext = platform
            },
        )
        var timeNs = 0L
        fun pump(frames: Int = 5) {
            repeat(frames) {
                timeNs += 50_000_000L
                scene.render(canvas, timeNs)
            }
        }
        fun findNodeCenter(label: String): androidx.compose.ui.geometry.Offset? {
            for (owner in owners.asReversed()) {
                for (node in owner.getAllSemanticsNodes(false)) {
                    val desc = node.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription) { emptyList() }
                    val texts = node.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }.map { it.text }
                    if (label in desc || texts.any { label in it }) return node.boundsInWindow.center
                }
            }
            return null
        }
        fun mouseClick(at: androidx.compose.ui.geometry.Offset) {
            scene.sendPointerEvent(
                androidx.compose.ui.input.pointer.PointerEventType.Move,
                position = at,
                type = androidx.compose.ui.input.pointer.PointerType.Mouse,
            )
            pump(1)
            scene.sendPointerEvent(
                androidx.compose.ui.input.pointer.PointerEventType.Press,
                position = at,
                type = androidx.compose.ui.input.pointer.PointerType.Mouse,
                button = androidx.compose.ui.input.pointer.PointerButton.Primary,
            )
            pump(1)
            scene.sendPointerEvent(
                androidx.compose.ui.input.pointer.PointerEventType.Release,
                position = at,
                type = androidx.compose.ui.input.pointer.PointerType.Mouse,
                button = androidx.compose.ui.input.pointer.PointerButton.Primary,
            )
            pump(5)
        }

        val prevLang = org.highbridge.app.ui.I18n.override
        org.highbridge.app.ui.I18n.override = "en"
        val repeats = org.highbridge.app.ui.HeardCopy.encode(listOf(
            org.highbridge.app.ui.HeardCopy(listOf("aa"), -5f, -90, 1_700_000_000_000L),
            org.highbridge.app.ui.HeardCopy(listOf("bb"), -2f, -80, 1_700_000_001_000L),
        ))
        val msg = ChatMsg("m1", "MESHTASTIC:ch:0", "!a1", "Alice", "Hello mesh", 1_700_000_000_000L, mine = false)
        var replied = false
        try {
            scene.setContent {
                androidx.compose.material3.MaterialTheme {
                    Bubble(
                        m = msg, showName = true, quoted = null, canSend = true, quickEmoji = listOf("👍"),
                        onReply = { replied = true }, onReact = {}, onMoreEmoji = {}, onMention = null,
                        onTraceroute = null, onResend = {}, onDelete = {},
                        below = { org.highbridge.app.ui.HeardRepeatsChip(repeats, outgoing = true, nameOf = { it }) },
                    )
                }
            }
            pump()

            // Message body text itself remains selectable without crashing on mouse press.
            val bodyCenter = findNodeCenter("Hello mesh")
            assertTrue(bodyCenter != null, "message text should render")
            mouseClick(bodyCenter)

            // Opening the DropdownMenu popup and clicking an item must not crash across layout hierarchies (HB-T4CC).
            val menuBtn = findNodeCenter("Message options")
            assertTrue(menuBtn != null, "message options button should render")
            mouseClick(menuBtn)
            val replyItem = findNodeCenter("Reply")
            assertTrue(replyItem != null, "DropdownMenu should show Reply item")
            mouseClick(replyItem)
            assertTrue(replied, "clicking Reply in Bubble DropdownMenu should invoke onReply")

            // Opening HeardRepeatsDialog (AlertDialog) and clicking text inside it must also not crash.
            val repeatsChip = findNodeCenter("Heard 2 repeats")
            assertTrue(repeatsChip != null, "repeats chip should render")
            mouseClick(repeatsChip)
            val dialogTitle = findNodeCenter("Repeats heard")
            assertTrue(dialogTitle != null, "HeardRepeatsDialog should open")
            mouseClick(dialogTitle)
            val closeBtn = findNodeCenter("Close")
            assertTrue(closeBtn != null, "HeardRepeatsDialog should have Close button")
            mouseClick(closeBtn)
        } finally {
            org.highbridge.app.ui.I18n.override = prevLang
            scene.close()
            surface.close()
        }
    }
}
