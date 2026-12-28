// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.highbridge.app.pro.FoxHunt
import org.highbridge.app.pro.KnownRepeater
import org.highbridge.app.pro.MeshTestVerdict
import org.highbridge.app.pro.RadioCheck
import org.highbridge.app.pro.RepeaterHealth
import org.highbridge.app.pro.StationScore
import org.highbridge.app.pro.TrafficStats
import org.highbridge.app.ui.CheckTool
import org.highbridge.app.ui.I18nCheck
import org.highbridge.core.protocol.LoRaAirtime
import org.highbridge.core.protocol.MeshCorePresets
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.core.protocol.RadioEvent
import org.highbridge.protocol.meshcore.MC
import org.highbridge.protocol.meshcore.MeshCoreLink
import org.highbridge.protocol.meshcore.MeshCoreRadio
import org.highbridge.protocol.meshcore.MeshProbe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** A companion with repeaters around it: they answer discovery and traces, and pass channel messages on. */
private class MeshAround : FakeCompanion() {
    class R(val key: ByteArray, val hears: Int, val heard: Int, val longIds: Boolean = true)
    val repeaters = mutableListOf<R>()
    val traces = mutableListOf<ByteArray>()
    var sentHash = ""
    private fun buf(n: Int) = ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN)

    override fun handle(f: ByteArray): List<ByteArray> = when (f[0].toInt() and 0xFF) {
        MC.CMD_SEND_CONTROL_DATA -> listOf(byteArrayOf(0)) + repeaters.map { r ->
            buf(4 + 6 + 32).put(0x8E.toByte()).put(r.heard.toByte()).put(-90).put(0).put(0x92.toByte()).put(r.hears.toByte()).put(f, 3, 4).put(r.key).array()
        } + listOf(buf(4 + 6 + 8).put(0x8E.toByte()).put(1).put(-90).put(0).put(0x92.toByte()).put(1).putInt(42).put(ByteArray(8)).array()) // someone else's request
        MC.CMD_SEND_TRACE_PATH -> {
            traces += f
            val flags = f[9].toInt() and 3; val size = 1 shl flags; val path = f.copyOfRange(10, f.size)
            val hops = path.toList().chunked(size).map { h -> repeaters.firstOrNull { r -> (size == 1 || r.longIds) && r.key.take(size) == h } }
            val sent = buf(10).put(6).put(0).putInt(0).putInt(1000).array()
            if (hops.any { it == null }) listOf(sent)
            else listOf(sent, buf(12 + path.size + hops.size + 1).put(0x89.toByte()).put(0).put(path.size.toByte()).put(flags.toByte()).put(f, 1, 4).putInt(0)
                .put(path).also { b -> hops.forEach { b.put(it!!.hears.toByte()) } }.put(hops.last()!!.heard.toByte()).array())
        }
        // Two repeaters pass the message on, and a third copy is someone else's message.
        MC.CMD_SEND_CHANNEL_TXT_MSG -> {
            val ts = ByteBuffer.wrap(f, 3, 4).order(ByteOrder.LITTLE_ENDIAN).int; val text = String(f, 7, f.size - 7)
            fun air(path: ByteArray, payload: ByteArray) = byteArrayOf(0x88.toByte(), 20, -80, (0x05 shl 2 or 1).toByte(), path.size.toByte()) + path + payload
            val mine = MC.sealGroupText(ByteArray(16), ts, "$nodeName: $text")
            sentHash = MC.contentHash(5, mine)
            scope.launch { delay(80); listOf(air(byteArrayOf(0x11), mine), air(byteArrayOf(0x11, 0x22), mine), air(byteArrayOf(0x33), MC.sealGroupText(ByteArray(16), ts, "Bob: hi"))).forEach { incoming.emit(it) } }
            listOf(byteArrayOf(0))
        }
        else -> super.handle(f)
    }
}

class MeshCheckTest {
    private fun key(first: Int, second: Int = 1) = ByteArray(32) { if (it == 0) first.toByte() else (second + it).toByte() }
    private fun withMesh(block: suspend (MeshAround, MeshCoreRadio, MeshProbe) -> Unit) = runBlocking {
        val fake = MeshAround(); val r = MeshCoreRadio(MeshCoreLink(fake, isSerial = false))
        r.connect("").getOrThrow()
        block(fake, r, MeshProbe(r).apply { nearbyMs = 300; pingMs = 400; perHopMs = 50; testMs = 300 })
        r.disconnect()
    }

    @Test fun nearbyListsWhoAnsweredBestFirst() = withMesh { fake, _, probe ->
        fake.repeaters += MeshAround.R(key(0x11), hears = -20, heard = 8); fake.repeaters += MeshAround.R(key(0x22), hears = 30, heard = 40)
        val near = probe.nearby().getOrThrow()
        assertEquals("another radio's answers don't count", 2, near.size)
        assertEquals(MC.hex(key(0x22)), near[0].keyHex)
        assertEquals(7.5f, near[0].remoteSnr); assertEquals(10f, near[0].snr); assertEquals(-5f, near[1].remoteSnr)
    }

    @Test fun pingAsksByLongIdThenShort() = withMesh { fake, _, probe ->
        fake.repeaters += MeshAround.R(key(0x11), hears = 12, heard = -8)
        val p = probe.ping(MC.hex(key(0x11))).getOrThrow()!!
        assertEquals(3f, p.there); assertEquals(-2f, p.back)
        assertEquals("four bytes of its key", 14, fake.traces.single().size)
        fake.repeaters.clear(); fake.repeaters += MeshAround.R(key(0x33), 4, 4, longIds = false)
        assertNotNull(probe.ping(MC.hex(key(0x33))).getOrThrow())
        assertNull("nobody there", probe.ping(MC.hex(key(0x44))).getOrThrow())
    }

    @Test fun shortIdOnlyWhenNobodySharesIt() {
        val a = MC.hex(key(0x11)); val b = MC.hex(key(0x11, 9))
        assertEquals(listOf(a.take(8), "11"), MeshProbe.pingIds(a, listOf(a)))
        assertEquals("another repeater could answer to 11", listOf(a.take(8)), MeshProbe.pingIds(a, listOf(a, b)))
        assertEquals(listOf("7f"), MeshProbe.pingIds("7f", emptyList()))
    }

    @Test fun pathGoesOutAndBack() = withMesh { fake, _, probe ->
        fake.repeaters += MeshAround.R(key(0xA1), 20, 16); fake.repeaters += MeshAround.R(key(0xB2), -12, 0)
        val r = probe.tracePath(listOf("a1", "b2")).getOrThrow()!!
        assertEquals(listOf("a1", "b2"), r.out.map { it.id }); assertEquals(listOf("a1"), r.back.map { it.id })
        assertEquals(listOf(5f, -3f), r.out.map { it.snr }); assertEquals(4f, r.home)
        assertNull(probe.tracePath(listOf("a1", "cc")).getOrThrow())
    }

    @Test fun messageTestFollowsOnlyItsOwnCopies() = withMesh { fake, _, probe ->
        val r = probe.meshTest(0, "Mesh test AB12").getOrThrow()
        assertEquals(listOf(listOf("11"), listOf("11", "22")), r.copies.map { it.path })
        assertEquals("the id analyzers file it under", fake.sentHash, r.contentHash)
    }

    @Test fun sweepAsksEachOne() = withMesh { fake, _, probe ->
        fake.repeaters += MeshAround.R(key(0x11), 4, 4); val got = LinkedHashMap<String, Boolean>()
        probe.sweep(listOf(MC.hex(key(0x44)), MC.hex(key(0x11))), gapMs = 10) { k, p -> got[k.take(2)] = p != null }
        assertEquals(mapOf("44" to false, "11" to true), got)
    }

    @Test fun typedPaths() {
        assertEquals(listOf("a1", "b2", "c3"), MeshProbe.parsePath("A1, b2 → c3"))
        assertEquals(listOf("a1b2c3d4"), MeshProbe.parsePath(" a1b2c3d4 "))
        assertNull("mixed sizes", MeshProbe.parsePath("a1, b2c3")); assertNull(MeshProbe.parsePath("a1 zz")); assertNull(MeshProbe.parsePath(""))
        assertNull("too long out and back", MeshProbe.parsePath(List(33) { "a1" }.joinToString(",")))
    }

    /** The same id from the message we sent and from a copy heard on air, whatever route it took. */
    @Test fun analyzerIdOfAMessage() {
        val secret = ByteArray(16) { it.toByte() }
        val payload = MC.sealGroupText(secret, 1_800_000_000, "Kab: Mesh test 7Q")
        val onAir = byteArrayOf(0x88.toByte(), 20, -80, (0x05 shl 2 or 1).toByte(), 2, 0x11, 0x22) + payload
        val rx = MC.parseRxLog(onAir)!!
        assertEquals(MC.contentHash(5, payload), MC.contentHash(rx.payloadType, rx.payload))
        // SHA-256 of 05 616263, first 8 bytes, worked out with coreutils.
        assertEquals("b9966140c2824693", MC.contentHash(5, "abc".toByteArray()))
    }

    private fun self(freq: Int = 910_525, bw: Int = 62_500, sf: Int = 7, cr: Int = 5) = MC.SelfInfo(22, 22, ByteArray(32), 0.0, 0.0, freq, bw, sf, cr, "me")

    @Test fun radioCheck() {
        val usa = RadioCheck.preset(self(), "US"); assertEquals("USA", usa.name)
        assertTrue(RadioCheck.sameMesh(self(), usa))
        assertFalse(RadioCheck.sameMesh(self(sf = 10), usa))
        val cr = RadioCheck.rows(self(cr = 7), usa).single { !it.same }
        assertEquals("Coding rate", cr.setting); assertTrue("still on the same mesh", RadioCheck.sameMesh(self(cr = 7), usa))
        assertEquals("wrong band entirely: compare with home", "USA", RadioCheck.preset(self(freq = 869_618), "US").name)
        assertEquals("an area with its own settings", "USA - Southern California", RadioCheck.preset(self(freq = 927_875), "US").name)
        assertEquals("EU/UK (Narrow)", RadioCheck.preset(self(freq = 869_618, sf = 8, cr = 8), null).name)
    }

    private fun near(there: Float, back: Float, k: Int = 1) = MeshProbe.Near(MC.hex(key(k)), 2, back, -90, there)

    @Test fun stationScore() {
        val none = StationScore.of(emptyList(), 7, true); assertEquals("Not connected", none.grade)
        val great = StationScore.of(List(4) { near(12f, 12f, it) }, 7, true)
        assertTrue("${great.score}", great.score >= 90); assertEquals("Excellent", great.grade)
        val one = StationScore.of(listOf(near(2f, 3f)), 7, true)
        assertTrue(one.score in 40..75); assertTrue(one.advice.contains("one repeater"))
        assertTrue(StationScore.of(listOf(near(-6f, 8f), near(-5f, 8f, 2)), 7, true).advice.contains("transmit power"))
        assertTrue(StationScore.of(listOf(near(10f, -4f), near(9f, -4f, 2)), 7, true).advice.contains("noisy"))
        assertEquals(100, great.parts.sumOf { it.of })
    }

    @Test fun repeaterNumbers() {
        val s = MC.RepeaterStatus(4050, 0, -115, -90, 5000, 900, 4_000, 200_000, 5f)
        assertEquals("Healthy", RepeaterHealth.verdict(RepeaterHealth.facts(s)))
        assertEquals("Needs attention", RepeaterHealth.verdict(RepeaterHealth.facts(s.copy(battMv = 3300))))
        assertEquals("Working, with something to watch", RepeaterHealth.verdict(RepeaterHealth.facts(s.copy(noiseFloor = -95))))
        val tips = RepeaterHealth.suggestions(mapOf("repeat" to "off", "radio" to "910.525,62.5,10,5", "flood.advert.interval" to "3", "flood.max" to "64"), self())
        assertEquals(3, tips.size)
        assertTrue(RepeaterHealth.suggestions(mapOf("repeat" to "on", "radio" to "910.525,62.5,7,5", "flood.advert.interval" to "24", "loop.detect" to "minimal"), self()).isEmpty())
    }

    @Test fun traffic() {
        val t = TrafficStats(LoRaAirtime.Params(7, 62_500.0, 5, 8))
        fun rx(at: Long, hop: String?, route: Int = 1) = RadioEvent.RxLog(ProtocolType.MESHCORE, 4f, -90, 5, if (hop == null) 0 else 1, hop, null, at, route, listOfNotNull(hop), 50)
        t.add(rx(1_000, "a1")); t.add(rx(2_000, "a1")); t.add(rx(3_000, null)); t.add(rx(4_000, "b2", route = 2))
        t.addMine(RadioEvent.Repeat(ProtocolType.MESHCORE, "x", true, listOf("a1"), 1f, -90)); t.addMine(RadioEvent.Repeat(ProtocolType.MESHCORE, "y", false, listOf("c3"), 1f, -90))
        val s = t.snapshot(61_000)
        assertEquals(4, s.packets); assertEquals(2, s.direct)
        assertEquals("a direct packet's path isn't who sent it", listOf("a1"), s.repeaters.map { it.id })
        assertEquals(2, s.repeaters[0].packets); assertEquals(1, s.repeaters[0].mine)
        assertTrue(s.busyPct!! in 0.1..5.0); assertNull("too soon to say", t.snapshot(5_000).busyPct)
    }

    @Test fun foxHunt() {
        val f = FoxHunt()
        listOf(-100, -99, -101, -90, -89, -88).forEachIndexed { i, r -> f.add(FoxHunt.Reading(i.toLong(), 0f, r, null, null, null)) }
        assertEquals(1, f.trend()); assertEquals(-88, f.best()!!.rssi)
        f.clear(); assertNull(f.bearing())
        for (i in 0 until 12) f.add(FoxHunt.Reading(i.toLong(), 0f, if (i == 3) -80 else -95, null, null, i * 30f + 5))
        assertEquals(90, f.bearing())
        f.add(FoxHunt.Reading(20, 0f, -95, null, null, 359f)); assertEquals("359° is north", -95f, f.rose()[0])
    }

    @Test fun namesAndIds() {
        val c = MC.Contact(key(0x11), 2, 0, 0xFF, ByteArray(64), "Hill", 100, 0.0, 0.0)
        val net = KnownRepeater(MC.hex(key(0x11)), "Hill top", 44.9, -93.1, 5_000_000); val other = KnownRepeater(MC.hex(key(0x11, 9)), "Tower", 45.0, -93.0)
        val all = KnownRepeater.merge(listOf(c), listOf(net, other))
        assertEquals(listOf("Hill", "Tower"), all.map { it.name }); assertEquals("position from the analyzer", 44.9, all[0].lat!!, 1e-9)
        assertNull("two match", KnownRepeater.byId(all, "11")); assertEquals("Hill", KnownRepeater.label(all, MC.hex(key(0x11)).take(8)))
        assertEquals("7F", KnownRepeater.label(all, "7f"))
    }

    @Test fun messageVerdicts() {
        assertTrue(MeshTestVerdict.of(2, true, null).contains("passed on"))
        assertTrue(MeshTestVerdict.of(0, false, null).contains("settings"))
        assertTrue(MeshTestVerdict.of(0, true, 3).contains("getting out"))
        assertTrue(MeshCorePresets.CURRENT.isNotEmpty())
    }

    @Test fun textInEveryLanguage() {
        for (m in listOf(I18nCheck.nb, I18nCheck.fr, I18nCheck.de)) assertEquals(I18nCheck.es.keys, m.keys)
        val ph = Regex("%[-0-9.]*[sdf]")
        for (m in listOf(I18nCheck.es, I18nCheck.nb, I18nCheck.fr, I18nCheck.de)) m.forEach { (k, v) -> assertEquals(k, ph.findAll(k).map { it.value }.toList(), ph.findAll(v).map { it.value }.toList()) }
        assertTrue(CheckTool.entries.all { it.title in I18nCheck.es && it.subtitle in I18nCheck.es || it == CheckTool.GUIDE })
    }
}
