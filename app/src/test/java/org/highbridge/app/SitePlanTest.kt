// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app

import kotlinx.coroutines.runBlocking
import org.highbridge.app.pro.Geo
import org.highbridge.app.pro.Ground
import org.highbridge.app.pro.Horizon
import org.highbridge.app.pro.KnownRepeater
import org.highbridge.app.pro.LinkModel
import org.highbridge.app.pro.MeshObservers
import org.highbridge.app.pro.RepeaterWatch
import org.highbridge.app.pro.SimplePdf
import org.highbridge.app.pro.SitePlanner
import org.highbridge.app.pro.Terrain
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.Deflater

class SitePlanTest {
    @Test fun mapEndpoints() {
        fun points(text: String) = org.highbridge.app.ui.screens.siteCoordinates(text)
        assertEquals(listOf(45.0 to -93.0), points("45,-93"))
        assertEquals(listOf(45.0 to -93.0, 46.0 to -94.0), points("45,-93,46,-94"))
        for (invalid in listOf("45,NaN", "45,-93,abc,2", "1,2,3", "1,2,3,181")) assertTrue(points(invalid).isEmpty())
    }

    private val flat = Ground { _, _ -> 250.0 }
    private val lat = 44.95; private val lon = -93.10
    private val radio = LinkModel.Radio(clutter = LinkModel.Clutter.OPEN)
    private fun at(bearing: Double, m: Double, name: String = "R$bearing") = Geo.destination(lat, lon, bearing, m).let { KnownRepeater("%08x".format(name.hashCode()), name, it.first, it.second) }
    /** A 100 m ridge running north to south, 3 to 3.6 km east of the start. */
    private val ridge = Ground { la, lo -> if (Geo.distanceM(la, lon, la, lo) in 3000.0..3600.0 && lo > lon) 350.0 else 250.0 }

    @Test fun chanceCurve() {
        assertEquals(0.5, LinkModel.normalCdf(0.0), 1e-6); assertEquals(0.8413, LinkModel.normalCdf(1.0), 1e-4); assertEquals(0.0228, LinkModel.normalCdf(-2.0), 1e-4)
    }

    /** One sharp edge level with the line of sight costs 6 dB by theory; Bullington's correction makes it about 12 at short range. */
    @Test fun hillLoss() {
        fun ends(mid: Double) = List(101) { if (it == 0 || it == 100) 0.0 else if (it == 50) mid else -500.0 }
        val level = LinkModel.diffractionDb(ends(0.0), 1000.0, 0.0, 0.0, 910.0)
        assertTrue("$level", level in 11.0..13.5)
        assertEquals("nothing in the way", 0.0, LinkModel.diffractionDb(ends(-500.0), 1000.0, 0.0, 0.0, 910.0), 0.01)
        assertTrue(LinkModel.diffractionDb(ends(50.0), 1000.0, 0.0, 0.0, 910.0) > level + 10)
    }

    @Test fun linksOverGround() {
        val east = at(90.0, 8000.0)
        val open = LinkModel.link(flat, lat, lon, 10.0, east.lat!!, east.lon!!, 10.0, radio)
        val blocked = LinkModel.link(ridge, lat, lon, 10.0, east.lat!!, east.lon!!, 10.0, radio)
        assertEquals(LinkModel.Sight.BLOCKED, blocked.sight)
        assertTrue(open.marginDb > blocked.marginDb + 15); assertTrue(open.works)
        assertTrue(LinkModel.link(ridge, lat, lon, 150.0, east.lat!!, east.lon!!, 150.0, radio).sight == LinkModel.Sight.CLEAR)
    }

    @Test fun scores() {
        val alone = SitePlanner.plan(flat, SitePlanner.Site(lat, lon, 10.0), emptyList(), radio)
        assertEquals(0, alone.score); assertEquals("Cut off here", alone.grade); assertEquals(8, alone.gaps.size)
        val around = (0 until 6).map { at(it * 60.0, 3000.0) }
        val plan = SitePlanner.plan(flat, SitePlanner.Site(lat, lon, 10.0), around, radio)
        assertEquals("$plan", 100, plan.score); assertEquals(6, plan.separate)
        val twins = listOf(at(90.0, 3000.0, "a"), at(91.0, 3000.0, "b"))
        assertEquals("same tower", 1, SitePlanner.plan(flat, SitePlanner.Site(lat, lon, 10.0), twins, radio).separate)
    }

    @Test fun betterSpotIsHigher() {
        val (hla, hlo) = Geo.destination(lat, lon, 0.0, 1000.0)
        val hill = Ground { la, lo -> if (Geo.distanceM(la, lo, hla, hlo) < 200) 400.0 else if (la > lat && Geo.distanceM(la, lo, hla, hlo) in 2000.0..2500.0) 300.0 else 250.0 }
        val far = (0 until 5).map { at(320.0 + it * 20, 9000.0) }
        val low = SitePlanner.plan(hill, SitePlanner.Site(lat, lon, 3.0), far, LinkModel.Radio())
        val best = SitePlanner.better(hill, low, 1500.0, far, LinkModel.Radio())
        assertNotNull(best); assertTrue(best!!.score > low.score); assertTrue(best.groundM > 390)
    }

    @Test fun relayGoesOnTheRidge() {
        val b = at(90.0, 6600.0)
        val r = SitePlanner.relay(ridge, SitePlanner.Site(lat, lon, 5.0), SitePlanner.Site(b.lat!!, b.lon!!, 5.0), 5.0, radio)!!
        assertTrue("${r.site}", ridge.at(r.site.lat, r.site.lon) > 300)
        assertTrue(r.chance > LinkModel.link(ridge, lat, lon, 5.0, b.lat!!, b.lon!!, 5.0, radio).chance)
    }

    @Test fun horizonSeesTheRidge() {
        val v = Horizon.view(ridge, lat, lon, 10.0, listOf(at(90.0, 8000.0), at(270.0, 8000.0, "west")), radio)
        assertEquals(180, v.skyline.size)
        assertTrue("east ${v.skyline[45]}", v.skyline[45] in 1.2..2.0); assertTrue("west ${v.skyline[135]}", v.skyline[135] < 0.0)
        val east = v.marks.single { it.to.name == "R90.0" }
        assertTrue("behind the ridge", east.elevationDeg < v.skyline[45]); assertEquals(LinkModel.Sight.BLOCKED, east.link.sight)
        assertTrue(v.marks.single { it.to.name == "west" }.link.sight != LinkModel.Sight.BLOCKED)
    }

    @Test fun savedPlansSurvive() {
        val l = listOf(SitePlanner.Saved("Mom's \"roof\"", 44.9, -93.1, 8.0, 71, 5L))
        val linked = l + l.first().copy(sourceKey = "1234abcd")
        assertEquals(linked, SitePlanner.decode(SitePlanner.encode(linked)))
        assertEquals(l, SitePlanner.decode(SitePlanner.encode(l))); assertTrue(SitePlanner.decode("nonsense").isEmpty())
    }

    // ------------------------------------------------------------------ height tiles

    private fun tile(filter: Int, height: (Int, Int) -> Double): ByteArray {
        val raw = ByteArrayOutputStream(); val prev = IntArray(768)
        for (y in 0 until 256) {
            val cur = IntArray(768)
            for (x in 0 until 256) { val v = height(x, y) + 32768; cur[x * 3] = (v / 256).toInt(); cur[x * 3 + 1] = (v % 256).toInt(); cur[x * 3 + 2] = ((v - v.toInt()) * 256).toInt() }
            raw.write(filter)
            for (i in 0 until 768) {
                val a = if (i >= 3) cur[i - 3] else 0; val b = prev[i]; val c = if (i >= 3) prev[i - 3] else 0
                val p = when (filter) { 0 -> 0; 1 -> a; 2 -> b; 3 -> (a + b) / 2; else -> { val q = a + b - c; val pa = kotlin.math.abs(q - a); val pb = kotlin.math.abs(q - b); val pc = kotlin.math.abs(q - c); if (pa <= pb && pa <= pc) a else if (pb <= pc) b else c } }
                raw.write((cur[i] - p) and 0xFF)
            }
            cur.copyInto(prev)
        }
        val d = Deflater(); d.setInput(raw.toByteArray()); d.finish(); val z = ByteArrayOutputStream(); val b = ByteArray(8192); while (!d.finished()) z.write(b, 0, d.deflate(b))
        val out = ByteArrayOutputStream(); out.write(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10))
        fun chunk(t: String, x: ByteArray) { val body = t.toByteArray() + x; out.write(ByteBuffer.allocate(4).putInt(x.size).array()); out.write(body); out.write(ByteBuffer.allocate(4).putInt(CRC32().apply { update(body) }.value.toInt()).array()) }
        chunk("IHDR", ByteBuffer.allocate(13).putInt(256).putInt(256).put(8).put(2).put(0).put(0).put(0).array())
        z.toByteArray().toList().chunked(5000).forEach { chunk("IDAT", it.toByteArray()) }; chunk("IEND", ByteArray(0))
        return out.toByteArray()
    }

    @Test fun readsEveryPngFilter() {
        for (f in 0..4) { val h = Terrain.decode(tile(f) { x, y -> x * 2.0 + y * 0.5 - 100 }); assertEquals("filter $f", 200.0 * 2 + 50 * 0.5 - 100, h[50 * 256 + 200].toDouble(), 0.01) }
        assertTrue(runCatching { Terrain.decode(ByteArray(100)) }.isFailure)
        assertTrue("cut short", runCatching { Terrain.decode(tile(1) { _, _ -> 5.0 }.copyOf(600)) }.isFailure)
    }

    @Test fun tilesAreKept() = runBlocking {
        val dir = Files.createTempDirectory("terrain").toFile(); var asked = 0
        val t = Terrain(dir, "test") { asked++; tile(4) { _, _ -> 271.0 } }
        assertEquals(271.0, t.around(lat, lon, 5000.0).getOrThrow().at(lat, lon), 0.01)
        val first = asked; assertTrue("$first", first in 1..9)
        val offline = Terrain(dir, "test") { error("no internet") }
        assertEquals(271.0, offline.around(lat, lon, 5000.0).getOrThrow().at(lat + 0.01, lon - 0.01), 0.01)
        assertTrue(offline.around(10.0, 10.0, 5000.0).exceptionOrNull()!!.message!!.contains("internet"))
        assertTrue("a big area uses coarser tiles", Terrain.tiles(Terrain.ZOOM, lat - .36, lon - .51, lat + .36, lon + .51).size <= Terrain.MAX_TILES)
        dir.deleteRecursively(); Unit
    }

    // ------------------------------------------------------------------ PDF

    @Test fun pdfIsWellFormed() {
        val p = SimplePdf(); p.page(); p.text(50.0, 50.0, "Tårn (north) – \\ 日"); p.circle(100.0, 100.0, 20.0); p.page(); p.line(0.0, 0.0, 9.0, 9.0)
        val b = p.bytes(); val s = String(b, Charsets.ISO_8859_1)
        assertTrue(s.startsWith("%PDF-1.4")); assertTrue(s.contains("(Tårn \\(north\\) - \\\\ ?) Tj")); assertTrue(s.contains("/Count 2"))
        val xref = s.substringAfter("startxref\n").substringBefore('\n').toInt(); assertTrue(s.startsWith("xref", xref))
        s.substring(xref).lines().drop(3).takeWhile { it.endsWith("n ") }.forEachIndexed { i, l -> assertTrue(s.startsWith("${i + 1} 0 obj", l.take(10).toInt())) }
    }

    // ------------------------------------------------------------------ the analyzer

    private val k1 = "a1".repeat(32); private val k2 = "b2".repeat(32)
    private fun api(vararg answers: Pair<String, String>) = MeshObservers("mesh.example.org/#/map", "test") { u -> answers.firstOrNull { u.contains(it.first) }?.second ?: throw MeshObservers.NotFound() }

    @Test fun addresses() {
        assertEquals("https://mesh.example.org", MeshObservers.normalize(" mesh.example.org/#/nodes ")); assertEquals("http://192.168.1.5:3000", MeshObservers.normalize("http://192.168.1.5:3000/"))
        assertNull("not secure", MeshObservers.normalize("http://mesh.example.org")); assertNull(MeshObservers.normalize("two words")); assertNull(MeshObservers.normalize(""))
    }

    @Test fun readsTheMesh() = runBlocking {
        val m = api("role=repeater" to """{"nodes":[{"public_key":"$k1","name":"Hill","role":"repeater","lat":44.9,"lon":-93.1,"last_seen":"2026-12-20T00:00:00Z","last_heard":"2026-12-28T06:00:00.123Z","relay_count_24h":812},
            {"public_key":"$k2","name":null,"role":"repeater","lat":0,"lon":0,"last_seen":null}],"has_more":false}""", "role=room" to """{"nodes":[]}""",
            "neighbor-graph" to """{"nodes":[],"edges":[{"source":"$k1","target":"$k2","weight":9,"avg_snr":4.5,"ambiguous":false},{"source":"$k1","target":"","weight":1,"ambiguous":true}]}""").mesh().getOrThrow()
        assertEquals(2, m.nodes.size); assertEquals(812, m.nodes[0].relayed24h); assertEquals("B2B2B2B2", m.nodes[1].name); assertNull(m.nodes[1].lat)
        val now = java.time.Instant.parse("2026-12-28T12:00:00Z").toEpochMilli()
        assertEquals("newest of its times", MeshObservers.State.UP, MeshObservers.state(m.nodes[0].lastHeardMs, now)); assertEquals(MeshObservers.State.UNKNOWN, MeshObservers.state(m.nodes[1].lastHeardMs, now))
        assertEquals(1, m.edges.size)
    }

    @Test fun whoHeardAMessage() = runBlocking {
        val a = api("/api/packets/00ff" to """{"packet":{},"observations":[{"observer_id":"AA","observer_name":"North","snr":3.5,"path_json":"[\"a1\",\"b2\"]"},{"observer_id":"AA","observer_name":"North","snr":1,"path_json":"[\"a1\"]"},{"observer_id":"BB","observer_name":"South","snr":null,"path_json":"[]"}]}""",
            "/api/observers" to """{"observers":[{"id":"aa","lat":45.0,"lon":-93.0}]}""")
        val h = a.whoHeard("00ff").getOrThrow()
        assertEquals(listOf("South" to 0, "North" to 1), h.map { it.station to it.hops }); assertEquals(45.0, h[1].lat!!, 0.0)
        assertTrue("nobody yet", a.whoHeard("1234").getOrThrow().isEmpty()); assertTrue(a.whoHeard("../x").isFailure)
    }

    @Test fun historyByDay() {
        val d = MeshObservers.parseDetail(JSONObject("""{"activityTimeline":[{"bucket":"2026-12-27T01:00:00Z","count":3},{"bucket":"2026-12-27T02:00:00Z","count":4},{"bucket":"2026-12-28T01:00:00Z","count":5}],"heardBy":[{"observer_id":"x","observer_name":"N","count":9,"medianSnr":2.0}],"computedStats":{"availabilityPct":97.5,"longestSilenceMs":0}}"""))
        assertEquals(listOf(7, 5), d.days.map { it.packets }); assertEquals(97.5, d.availablePct!!, 0.0); assertNull(d.longestSilenceMs)
    }

    @Test fun oneAlertDownOneAlertBack() {
        val h = MeshObservers.HOUR
        var (i, a) = RepeaterWatch.step(RepeaterWatch.Item(k1, "Hill", 12), 100 * h, 105 * h); assertNull(a)
        RepeaterWatch.step(i, 100 * h, 112 * h).let { i = it.first; a = it.second }; assertFalse(a!!.back)
        RepeaterWatch.step(i, 100 * h, 113 * h).let { i = it.first; a = it.second }; assertNull("only once", a)
        RepeaterWatch.step(i, 0, 114 * h).let { i = it.first; a = it.second }; assertNull("no answer changes nothing", a)
        assertEquals(i, RepeaterWatch.decode(RepeaterWatch.encode(listOf(i))).single())
        RepeaterWatch.step(i, 115 * h, 116 * h).let { i = it.first; a = it.second }; assertTrue(a!!.back); assertEquals(15 * h, a!!.silentMs); assertEquals(listOf(100 * h to 115 * h), i.outages)
    }

    @Test fun unreachableServerRaisesNoAlarm() = runBlocking {
        val items = listOf(RepeaterWatch.Item(k1, "Hill", 6, lastHeardMs = 1))
        val (same, alerts) = RepeaterWatch.check(items, MeshObservers("mesh.example.org", "t") { error("down") }, 1_000 * MeshObservers.HOUR)
        assertEquals(items, same); assertTrue(alerts.isEmpty())
    }
}
