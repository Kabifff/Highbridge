// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okio.ByteString.Companion.toByteString
import org.highbridge.protocol.meshtastic.BeaconInvite
import org.highbridge.protocol.meshtastic.MeshtasticWebSocketLink
import org.highbridge.protocol.meshtastic.MirrorScreen
import org.highbridge.protocol.meshtastic.RoutingReasons
import org.highbridge.protocol.meshtastic.ScreenMirrorDecoder
import org.meshtastic.proto.ChannelSettings
import org.meshtastic.proto.Config
import org.meshtastic.proto.DisplayFrame
import org.meshtastic.proto.DisplayInfo
import org.meshtastic.proto.DisplayPalette
import org.meshtastic.proto.MeshBeacon
import java.io.DataInputStream
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Features from Meshtastic firmware 2.8.x: screen mirroring, the WebSocket API, mesh beacons, refusal reasons, mDNS. */
class AlphaFirmwareTest {
    private fun frame(id: Int, offset: Int, total: Int, data: ByteArray, w: Int = 8, h: Int = 8, fmt: DisplayFrame.Format = DisplayFrame.Format.MONO_VLSB, sig: Int = 0) =
        DisplayFrame(width = w, height = h, format = fmt, frame_id = id, offset = offset, total_size = total, data_ = data.toByteString(), palette_signature = sig)

    @Test fun monochromeFrameIsReassembledFromChunks() {
        val d = ScreenMirrorDecoder()
        // 8 × 8 screen = one 8-row page of 8 bytes. Column 0 lights row 0 only; column 7 lights every row.
        val bytes = byteArrayOf(0x01, 0, 0, 0, 0, 0, 0, 0xFF.toByte())
        assertNull(d.onFrame(frame(5, 0, 8, bytes.copyOfRange(0, 3))))
        val f = assertNotNull(d.onFrame(frame(5, 3, 8, bytes.copyOfRange(3, 8))))
        assertEquals(ScreenMirrorDecoder.MONO_ON, f.argb[0])                // x 0, y 0
        assertEquals(ScreenMirrorDecoder.MONO_OFF, f.argb[8])               // x 0, y 1
        assertTrue((0 until 8).all { y -> f.argb[y * 8 + 7] == ScreenMirrorDecoder.MONO_ON })
    }

    @Test fun aMissingChunkDropsThePicture() {
        val d = ScreenMirrorDecoder()
        assertNull(d.onFrame(frame(1, 0, 8, ByteArray(3))))
        assertNull(d.onFrame(frame(1, 5, 8, ByteArray(3))))                  // gap: 3..5 never came
        assertNull(d.onFrame(frame(2, 4, 8, ByteArray(4))))                  // joined mid-picture: ignored
        assertNotNull(d.onFrame(frame(3, 0, 8, ByteArray(8))))
    }

    @Test fun paletteColoursAMonochromeScreen() {
        val d = ScreenMirrorDecoder()
        val red = 0xF800; val blue = 0x001F
        d.onPalette(DisplayPalette(signature = 9, default_on_color = 0xFFFF, default_off_color = 0, region_offset = 0, region_total = 1,
            regions = listOf(DisplayPalette.ColorRegion(x = 0, y = 0, width = 4, height = 8, on_color = red, off_color = blue))))
        val f = assertNotNull(d.onFrame(frame(1, 0, 8, ByteArray(8) { 0xFF.toByte() }, sig = 9)))
        assertEquals(ScreenMirrorDecoder.rgb565(red), f.argb[0])            // inside the region
        assertEquals(ScreenMirrorDecoder.rgb565(0xFFFF), f.argb[7])         // outside it
    }

    @Test fun colourRectanglesLandOnTheLastPicture() {
        val d = ScreenMirrorDecoder()
        val full = ByteArray(4 * 2 * 2)                                       // 4 × 2 black
        assertNotNull(d.onFrame(frame(1, 0, full.size, full, w = 4, h = 2, fmt = DisplayFrame.Format.RGB565)))
        // One white pixel at (2, 1), little-endian RGB565.
        val px = DisplayFrame(width = 4, height = 2, format = DisplayFrame.Format.RGB565, frame_id = 2, offset = 0, total_size = 2,
            data_ = byteArrayOf(0xFF.toByte(), 0xFF.toByte()).toByteString(), rect_x = 2, rect_y = 1, rect_width = 1, rect_height = 1)
        val f = assertNotNull(d.onFrame(px))
        assertEquals(0xFFFFFFFF.toInt(), f.argb[1 * 4 + 2])
        assertEquals(0xFF000000.toInt(), f.argb[0])
    }

    @Test fun screenDescription() {
        val s = assertNotNull(MirrorScreen.of(DisplayInfo(width = 320, height = 240, format = DisplayFrame.Format.RGB565, panel_class = DisplayInfo.PanelClass.TFT, has_touch = true)))
        assertTrue(s.color && s.touch)
        assertNull(MirrorScreen.of(DisplayInfo()))
    }

    @Test fun beaconInvitationIsRead() {
        val b = MeshBeacon(message = "Saint Paul mesh meets Tuesdays", offer_channel = ChannelSettings(name = "StPaul", psk = ByteArray(16) { 7 }.toByteString()),
            offer_region = Config.LoRaConfig.RegionCode.US, offer_preset = Config.LoRaConfig.ModemPreset.MEDIUM_FAST, offer_frequency_slot = 20)
        val inv = assertNotNull(BeaconInvite.of(b, "!a1b2c3d4", "Highbridge", 0))
        assertEquals("StPaul", inv.channel()?.name)
        assertEquals(16, inv.channel()?.rawKeyBytes()?.size)
        assertEquals("channel StPaul · US · Medium Fast · slot 20", inv.summary())
        assertNull(BeaconInvite.of(MeshBeacon(), "!1", "x", 0))
    }

    @Test fun refusalsAreExplained() {
        assertNotNull(RoutingReasons.explain("RATE_LIMIT_EXCEEDED"))
        assertNotNull(RoutingReasons.explain("NOT_AUTHORIZED"))
        assertNull(RoutingReasons.explain("MAX_RETRANSMIT"))
    }

    @Test fun webSocketLinkTalksToARadio() = runBlocking {
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        var got: ByteArray? = null
        val t = thread {
            server.accept().use { s ->
                val input = DataInputStream(s.getInputStream()); val out = s.getOutputStream()
                val req = generateSequence { readHttpLine(input).takeIf { it.isNotEmpty() } }.toList()
                require(req[0].startsWith("GET /api/v1/ws "))
                val key = req.first { it.startsWith("Sec-WebSocket-Key:") }.substringAfter(':').trim()
                out.write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: " +
                    acceptOf(key) + "\r\n\r\n").toByteArray()); out.flush()
                // Read one masked binary frame from the app (as want_config would be)…
                val b0 = input.readUnsignedByte(); val b1 = input.readUnsignedByte()
                require(b0 == 0x82 && b1 and 0x80 != 0)
                val mask = ByteArray(4).also { input.readFully(it) }
                got = ByteArray(b1 and 0x7F).also { input.readFully(it) }.mapIndexed { i, v -> (v.toInt() xor mask[i % 4].toInt()).toByte() }.toByteArray()
                // …then answer with one binary message (servers don't mask), and close politely.
                out.write(byteArrayOf(0x82.toByte(), 3, 1, 2, 3)); out.flush()
                Thread.sleep(300)
            }
        }
        val link = MeshtasticWebSocketLink("ws://127.0.0.1:${server.localPort}")
        link.open()
        val first = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(5000) { link.frames.first() } }
        link.send(byteArrayOf(9, 8, 7))
        assertEquals(listOf<Byte>(1, 2, 3), first.await().toList())
        t.join(5000)
        assertEquals(listOf<Byte>(9, 8, 7), got?.toList())
        link.close(); server.close()
    }

    @Test fun webSocketAddresses() {
        assertTrue(MeshtasticWebSocketLink.isWebSocketAddress("ws://192.168.1.50"))
        assertTrue(MeshtasticWebSocketLink.isWebSocketAddress(" WSS://mesh.example.org/api/v1/ws"))
        assertTrue(!MeshtasticWebSocketLink.isWebSocketAddress("192.168.1.50"))
        // RFC 6455's own example.
        assertEquals("s3pPLMBiTxaQ9kYGzzhZRbK+xOo=", acceptOf("dGhlIHNhbXBsZSBub25jZQ=="))
    }

    @Test fun mdnsAnswerIsRead() {
        // A hand-made answer: PTR → instance, SRV → host:4403, TXT shortname/id, A → 192.168.1.77.
        val o = java.io.ByteArrayOutputStream()
        fun name(n: String) { n.split('.').forEach { o.write(it.length); o.write(it.toByteArray()) }; o.write(0) }
        fun u16(v: Int) { o.write(v shr 8); o.write(v and 0xFF) }
        fun rr(n: String, type: Int, data: ByteArray) { name(n); u16(type); u16(1); u16(0); u16(120); u16(data.size); o.write(data) }
        fun nameBytes(n: String) = java.io.ByteArrayOutputStream().apply { n.split('.').forEach { write(it.length); write(it.toByteArray()) }; write(0) }.toByteArray()
        u16(0); u16(0x8400); u16(0); u16(4); u16(0); u16(0)
        rr("_meshtastic._tcp.local", 12, nameBytes("Meshtastic._meshtastic._tcp.local"))
        rr("Meshtastic._meshtastic._tcp.local", 33, byteArrayOf(0, 0, 0, 0, 0x11, 0x33) + nameBytes("Meshtastic.local"))
        val txt = listOf("shortname=KF0W", "id=!a1b2c3d4").flatMap { listOf(it.length.toByte()) + it.toByteArray().toList() }.toByteArray()
        rr("Meshtastic._meshtastic._tcp.local", 16, txt)
        rr("Meshtastic.local", 1, byteArrayOf(192.toByte(), 168.toByte(), 1, 77))
        val found = MdnsBrowser.assemble(MdnsBrowser.parse(o.toByteArray(), null), MdnsBrowser.SERVICE)
        assertEquals(listOf(MdnsBrowser.Found("Meshtastic", "192.168.1.77", 4403, "KF0W", "!a1b2c3d4")), found)
    }

    @Test fun gridReferences() {
        // The Washington Monument: UTM 18S 323486.7 4306483.0. MGRS truncates to the metre, UTM rounds.
        assertEquals("18S UJ 23486 06483", org.highbridge.app.pro.Geo.mgrs(38.8895, -77.0352))
        assertEquals("18S UJ 234 064", org.highbridge.app.pro.Geo.mgrs(38.8895, -77.0352, 3))
        assertEquals("18S 323487 4306483", org.highbridge.app.pro.Geo.utm(38.8895, -77.0352).toString())
        // Saint Paul is in zone 15T.
        assertTrue(org.highbridge.app.pro.Geo.mgrs(44.9465, -93.1086)!!.startsWith("15T "))
        assertNull(org.highbridge.app.pro.Geo.mgrs(85.0, 0.0))
    }

    @Test fun dewPoint() {
        assertEquals(10.5, org.highbridge.protocol.meshtastic.TelemetryReadings.dewPointC(20f, 54f)!!, 0.2)
        assertEquals(20.0, org.highbridge.protocol.meshtastic.TelemetryReadings.dewPointC(20f, 100f)!!, 0.05)
        assertNull(org.highbridge.protocol.meshtastic.TelemetryReadings.dewPointC(20f, null))
    }

    @Test fun newTextIsTranslatedEverywhere() {
        val v = org.highbridge.app.ui.I18nV20
        for (m in listOf(v.nb, v.fr, v.de)) assertEquals(v.es.keys, m.keys)
        // Everything the new panels and messages say has a translation.
        val said = listOf("Pure black (OLED)", "Show it live", "Mesh beacons heard", "Keyboard light", "Dew point", "Unread", "All chats") +
            listOf("RATE_LIMIT_EXCEEDED", "NOT_AUTHORIZED", "ADMIN_PUBLIC_KEY_UNAUTHORIZED", "ADMIN_BAD_SESSION_KEY", "PKI_UNKNOWN_PUBKEY",
                "PKI_FAILED", "DUTY_CYCLE_LIMIT", "TOO_LARGE", "NO_CHANNEL", "BAD_REQUEST").mapNotNull { RoutingReasons.explain(it) }
        said.forEach { s -> assertTrue(s in v.es && s in v.nb && s in v.fr && s in v.de, "untranslated: $s") }
    }

    private fun acceptOf(key: String) = java.util.Base64.getEncoder().encodeToString(
        java.security.MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray()))

    private fun readHttpLine(input: DataInputStream): String {
        val sb = StringBuilder()
        while (true) { val c = input.read(); if (c < 0 || c == '\n'.code) return sb.toString().trimEnd('\r'); sb.append(c.toChar()) }
    }
}
