// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.highbridge.app.kit.*
import org.highbridge.app.ui.I18nKit
import org.highbridge.app.ui.KitTool
import org.highbridge.app.ui.tr
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.core.protocol.RadioEvent
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

/** The field kit: trips and SOS, reports, code words, map files, scans, names and batteries. */
class KitTest {
    // --- code words ---
    @Test fun codeWords() {
        val w = "QWERTYUIOP"
        assertEquals("grid WERTY at QPQQ", Sarneg.encode(w, "Grid 12345 at 0900"))
        assertEquals("grid 12345 at 0900", Sarneg.decode(w, Sarneg.encode(w, "Grid 12345 at 0900")))
        val m = Sarneg.message(w, "Meet at 7"); assertTrue(Sarneg.isCoded(m)); assertEquals("meet at I", Sarneg.body(m))
        assertFalse(Sarneg.isCoded("Meet at 7")); assertNull(Sarneg.body("plain"))
        assertNull(Sarneg.problem("qwerty uiop")); assertNotNull(Sarneg.problem("QWERTY")); assertNotNull(Sarneg.problem("QQERTYUIOP")); assertNotNull(Sarneg.problem("QWERTYUIO1"))
        assertTrue(Sarneg.isWellKnown("blackhorse")); repeat(50) { assertNull(Sarneg.problem(Sarneg.random())) }
    }

    @Test fun codeWordSets() {
        val k = Sarneg.Keys("QWERTYUIOP", mapOf("2027-01-02" to "ASDFGHJKLZ"))
        assertEquals(k, Sarneg.parseShare(k.share())); assertEquals(k, Sarneg.fromJson(k.toJson()))
        assertEquals("ASDFGHJKLZ", k.wordFor(LocalDate.of(2027, 1, 2))); assertEquals("QWERTYUIOP", k.wordFor(LocalDate.of(2027, 1, 3)))
        assertEquals("QWERTYUIOP", Sarneg.parseShare(" qwertyuiop ").word)
        for (bad in listOf("hello", k.share() + ";2027-13-40=ASDFGHJKLZ", k.share() + ";2027-01-04=ASD")) assertTrue(bad, runCatching { Sarneg.parseShare(bad) }.isFailure)
        assertNull(Sarneg.fromJson("{}")); assertNull(Sarneg.fromJson(null))
    }

    // --- reports ---
    @Test fun reportsFitTheRadio() {
        val one = FieldReport.encode(FieldReport.Kind.HAZARD, mapOf("H" to "Fire", "L" to "44.9,-93.1", "N" to "  "), 140)
        assertEquals(listOf("HAZARD H:Fire L:44.9,-93.1"), one)
        assertTrue(FieldReport.encode(FieldReport.Kind.SALUTE, emptyMap(), 140).isEmpty())
        val long = "Åse går på ski 🎿 ".repeat(30).trim()
        val parts = FieldReport.encode(FieldReport.Kind.SALUTE, mapOf("S" to "3", "A" to long, "E" to "skis"), 100)
        assertTrue(parts.size > 2)
        parts.forEachIndexed { i, p -> assertTrue(p.toByteArray().size <= 100); assertTrue(p.startsWith("SALUTE ")); assertTrue(p.endsWith("(${i + 1}/${parts.size})")); assertFalse(p.contains('\uFFFD')) }
        val joined = parts.joinToString("") { it.removePrefix("SALUTE ").replace(Regex(" \\(\\d+/\\d+\\)$"), "") }
        assertEquals("S:3 A:$long E:skis".replace(" ", ""), joined.replace(" ", ""))
        assertEquals("a", FieldReport.take("a🎿", 4)); assertEquals("a🎿", FieldReport.take("a🎿", 5))
    }

    // --- reading safety messages ---
    @Test fun safetyMessages() {
        val sos = SafetyText.read(SafetyText.sos(44.94321 to -93.10123, 55))!!
        assertEquals(SafetyText.Kind.SOS, sos.kind); assertEquals(44.94321, sos.lat!!, 1e-6); assertEquals(-93.10123, sos.lon!!, 1e-6)
        assertNull(SafetyText.read(SafetyText.sos(null, null))!!.lat)
        assertEquals(SafetyText.Kind.ALL_CLEAR, SafetyText.read(SafetyText.allClear(0))!!.kind)
        for (s in SafetyText.STATUSES) SafetyText.read(SafetyText.checkIn(s, 0, 1.5 to 2.5, 40))!!.let { assertEquals(SafetyText.Kind.CHECK_IN, it.kind); assertEquals(s, it.status); assertEquals(1.5, it.lat!!, 1e-6) }
        assertEquals(SafetyText.Kind.ARE_YOU_OK, SafetyText.read(SafetyText.checkIn(SafetyText.ARE_YOU_OK, 0, null, null))!!.kind)
        assertEquals(SafetyText.Kind.SOS, SafetyText.read("[NOTORYX SOS] help 1.25,2.5")!!.kind); assertEquals(SafetyText.Kind.ALL_CLEAR, SafetyText.read("[NOTORYX SOS] All clear")!!.kind)
        assertEquals(SafetyText.Kind.SOS, SafetyText.read("MECP/0/B01 help")!!.kind); assertEquals(SafetyText.Kind.DRILL, SafetyText.read("MECP/0/B01 D01 test")!!.kind)
        for (plain in listOf("sosta på fjellet", "SOSA is here", "What does SOS mean?", "Hello", "", "${SafetyText.ACK}, Kai. I'm getting help.")) assertNull(plain, SafetyText.read(plain))
        assertFalse(SafetyText.isSos("MECP/0/B01 D01 test")); assertTrue(SafetyText.isUrgent("${SafetyText.ACK}, Kai")); assertFalse(SafetyText.isUrgent("Hello"))
    }

    // --- trips ---
    private class World {
        var now = 1_800_000_000_000L; var up = true; val sent = mutableListOf<Pair<String, String>>(); val told = mutableListOf<String>(); val kv = HashMap<String, String>()
        fun keeper() = TripKeeper({ kv[it] }, { k, v -> if (v == null) kv.remove(k) else kv[k] = v }, { c, t -> sent += c to t; true }, { listOf("MESHCORE:ch:0") }, { up }, { 44.9 to -93.1 }, { 80 }, { t, _ -> told += t }, { listOf("Robin") }) { now }
        val kai = TripKeeper.Member("MESHCORE:aa", "Kai"); val sam = TripKeeper.Member("MESHTASTIC:!b1", "Sam")
        fun min(n: Int) { now += n * 60_000L }
    }

    @Test fun overdueAndReminders() = runBlocking {
        val w = World(); val t = w.keeper()
        t.setPlan(TripKeeper.Plan("Bluff", listOf(w.kai, w.sam), overdueMin = 30, reminderMin = 20)); t.start()
        w.min(10); t.onMessage(w.kai.conv, w.kai.key, "Kai", "hi"); w.min(11); t.tick(); assertEquals(listOf("Time to check in"), w.told)
        w.min(10); t.tick(); assertEquals(setOf(w.sam.key), t.state.value.overdue); assertTrue(w.told.any { it.contains("Sam") }); assertFalse(w.told.any { it.contains("Kai") })
        val n = w.told.size; t.tick(); assertEquals(n, w.told.size)
        assertTrue("nothing goes out by itself", w.sent.isEmpty())
        t.onMessage(w.sam.conv, w.sam.key, "Sam", SafetyText.checkIn("Delayed", 0, null, null)); assertTrue(t.state.value.overdue.isEmpty()); assertEquals("Delayed", t.state.value.heard[w.sam.key]!!.text)
        assertEquals(2 to 2, t.checkIn("I'm OK")); assertEquals(2, w.sent.size)
        assertEquals(t.state.value, w.keeper().state.value)
        t.stop(); w.min(600); val m = w.told.size; t.tick(); assertEquals(m, w.told.size)
    }

    @Test fun sosRepeatsUntilAnswered() = runBlocking {
        val w = World(); val t = w.keeper(); t.setPlan(TripKeeper.Plan(members = listOf(w.kai)))
        assertEquals(2, t.startSos()); assertTrue(w.sent.all { SafetyText.isSos(it.second) })
        w.min(4); t.tick(); assertEquals(2, w.sent.size); w.min(1); t.tick(); assertEquals(4, w.sent.size)
        // A stranger's chatter, a bot, a check of somebody else's SOS and Kai's own SOS don't stop it.
        t.onMessage("MESHCORE:dm:zz", "MESHCORE:zz", "Bot", "Auto reply: away"); t.onMessage("MESHCORE:ch:0", "MESHCORE:Lee", "Lee", "${SafetyText.ACK}, Alex. I'm getting help.")
        t.onMessage(w.kai.conv, w.kai.key, "Kai", "SOS! Need help"); assertNull(t.state.value.sos!!.answeredBy)
        t.onMessage("MESHCORE:ch:0", "MESHCORE:Lee", "Lee", "${SafetyText.ACK}, Robin. I'm getting help."); assertEquals("Lee", t.state.value.sos!!.answeredBy)
        w.min(60); t.tick(); assertEquals(4, w.sent.size)
        t.keepSosGoing(); t.tick(); assertEquals(6, w.sent.size)
        t.onMessage(w.kai.conv, w.kai.key, "Kai", "on my way"); assertEquals("Kai", t.state.value.sos!!.answeredBy)
        assertEquals(2, t.endSos(true)); assertEquals(SafetyText.Kind.ALL_CLEAR, SafetyText.read(w.sent.last().second)!!.kind); assertNull(t.state.value.sos)
    }

    @Test fun sosWaitsForTheRadioAndSurvivesARestart() = runBlocking {
        val w = World(); w.up = false; val t = w.keeper(); assertEquals(0, t.startSos()); t.tick(); assertTrue(w.sent.isEmpty()); assertEquals(0, t.state.value.sos!!.sends)
        val again = w.keeper(); assertNotNull(again.state.value.sos); w.up = true; again.tick(); assertEquals(1, w.sent.size)
        w.min(25 * 60); again.tick(); assertNull("stops after a day", again.state.value.sos); assertEquals(1, w.sent.size)
        val b = w.keeper(); b.startSos(); b.reset(); assertNull(b.state.value.sos); assertTrue(w.kv.isEmpty())
        assertEquals(5 * 60_000L, TripKeeper.Sos(0, 0, 0).gapMs); assertEquals(30 * 60_000L, TripKeeper.Sos(0, 0, 40).gapMs)
    }

    @Test fun answeringOthers() = runBlocking {
        val w = World(); val t = w.keeper()
        t.onMessage("MESHTASTIC:ch:0", "MESHTASTIC:!c3", "Lee", "SOS! Need help at 1.5,2.5"); t.onMessage("MESHTASTIC:ch:0", "MESHTASTIC:!c3", "Lee", "SOS! Need help at 1.6,2.5")
        val a = t.state.value.asks.single(); assertTrue(t.answer(a)); assertEquals("MESHTASTIC:dm:!c3", w.sent.single().first); assertTrue(w.sent.single().second.startsWith(SafetyText.ACK)); assertTrue(t.state.value.asks.isEmpty())
        t.onMessage(w.kai.conv, w.kai.key, "Kai", SafetyText.checkIn(SafetyText.ARE_YOU_OK, 0, null, null)); assertTrue(t.reply(t.state.value.asks.single(), "I'm OK")); assertTrue(t.state.value.asks.isEmpty())
        t.onMessage("MESHCORE:ch:0", "MESHCORE:Jo", "Jo", "SOS! x"); t.onMessage("MESHCORE:ch:0", "MESHCORE:Jo", "Jo", SafetyText.allClear(0)); assertTrue(t.state.value.asks.isEmpty())
    }

    // --- names and IDs ---
    @Test fun copiedNames() {
        for ((a, b) in listOf("K4i Hill" to "Kai Hill", "Lowert0wn" to "Lowertown", "Bаse Camp" to "Base Camp", "Lowertwn" to "Lowertown")) assertTrue("$a / $b", copies(a, b))
        for ((a, b) in listOf("Relay 1" to "Relay 2", "Como" to "Afton", "Sam" to "Pam", "" to "Kai")) assertFalse("$a / $b", copies(a, b))
        val fav = named("1", "Lowertown", true); val hits = NameLookalike.find(listOf(fav, named("2", "L0wertown", false), named("3", "Highland", false), NameLookalike.Named("4", "L0wertown", false, "OTHER")))
        assertEquals(listOf("2"), hits.map { it.first.key })
    }
    private fun copies(a: String, b: String) = NameLookalike.looksLike(a, b)
    private fun named(k: String, n: String, f: Boolean) = NameLookalike.Named(k, n, f, "MESHCORE")

    @Test fun repeaterIds() {
        val c = PrefixCensus(mapOf("ab12cd34" to "One", "AB99cd34" to "Two", "cd000000" to "Three"), 1)
        assertEquals(listOf("AB"), c.clashes.map { it.key }); assertEquals(2, c.lookup("ab").size); assertEquals("Three", c.lookup("cd").single().second); assertTrue(c.lookup("zz").isEmpty())
        for (n in 1..3) { val p = PrefixCensus(mapOf("ab12cd34" to "One"), n); val f = p.free(8); assertEquals(8, f.size); f.forEach { assertEquals(n * 2, it.length); assertTrue(it !in p.byId && !it.startsWith("00") && !it.startsWith("FF")) } }
        assertTrue(PrefixCensus(mapOf("ab12cd34" to "One", "ab99cd34" to "Two"), 2).clashes.isEmpty())
    }

    // --- lists, notes, batteries, carrying over ---
    @Test fun checklistsAndNotes() {
        val run = ChecklistRun("Trip", 0, listOf("Radio" to null, "Map" to null)).toggle(0, 5000); assertEquals(1, run.done); assertEquals(0, run.toggle(0, 9).done)
        val s = Checklists.Saved(Checklists.starters { it }, run, listOf(run.copy(finishedMs = 9000))); assertEquals(s, Checklists.decode(Checklists.encode(s))); assertNull(Checklists.decode("junk"))
        assertEquals(listOf("a", "b"), Checklists.items(" a \n\n b")); assertTrue(run.export().contains("1/2"))
        val n = mapOf("MESHCORE:aa" to NodeNote("Kai", "Solar, on the \"roof\"", NodeNotes.tags("Solar #roof, solar"), 5)); assertEquals(listOf("solar", "roof"), n.values.first().tags)
        assertEquals(n, NodeNotes.decode(NodeNotes.encode(n))); assertTrue(NodeNotes.decode("junk").isEmpty()); assertTrue(NodeNotes.matches(n.values.first(), "ROOF")); assertFalse(NodeNotes.matches(n.values.first(), "cellar"))
    }

    @Test fun batteries() {
        val h = 3_600_000L; val now = 1_800_000_000_000L
        fun line(n: Int, stepH: Int, start: Double, perDay: Double) = (0 until n).map { now - (n - 1 - it) * stepH * h to start + perDay * it * stepH / 24 }
        assertNull(BatteryTrend.of(emptyList(), now))
        val falling = BatteryTrend.of(line(9, 6, 4.0, -0.1), now)!!; assertEquals(BatteryTrend.Status.FALLING, falling.status); assertEquals(5.0, falling.daysLeft!!, 0.05); assertTrue(falling.sure)
        assertEquals(BatteryTrend.Status.LOW, BatteryTrend.of(line(9, 6, 3.7, -0.1), now)!!.status); assertEquals(BatteryTrend.Status.OK, BatteryTrend.of(line(9, 6, 4.0, 0.0), now)!!.status)
        assertEquals(BatteryTrend.Status.QUIET, BatteryTrend.of(line(5, 6, 4.0, 0.0), now + 73 * h)!!.status)
        assertFalse("a solar radio's daily swing isn't a trend", BatteryTrend.of((0..28).map { now - (28 - it) * 6 * h to 3.9 + 0.15 * kotlin.math.sin(it * Math.PI / 2) }, now)!!.sure)
        assertNull("two cells have other limits", BatteryTrend.of(line(9, 6, 8.0, -0.1), now)!!.daysLeft)
    }

    @Test fun carryingOver() {
        val i = RadioIdentity.of("Base", 44.9, -93.1, "MeshCore", "Heltec V3", 7); assertEquals(i, RadioIdentity.fromJson(i.toJson()))
        val none = RadioIdentity.of("Base", 0.0, 0.0, "MeshCore", "", 7); assertNull(none.lat); assertEquals(none, RadioIdentity.fromJson(none.toJson()))
        assertEquals("CPB", RadioIdentity.shortName("Como Park Base")); assertEquals("Base", RadioIdentity.shortName("Basecamp")); assertTrue(RadioIdentity.shortName("🎿🎿").toByteArray().size <= 4)
        assertEquals("a b c", RadioIdentity.fit("a[b]:c", true)); assertTrue(RadioIdentity.fit("ø".repeat(40), true).toByteArray().size <= 31); assertTrue(RadioIdentity.fit("ø".repeat(40), false).toByteArray().size <= 39)
        assertEquals("rak4631", RadioIdentity.board("RAK 4631")!!.second); assertNull(RadioIdentity.board("")); assertNull(RadioIdentity.board("Unknown"))
    }

    @Test fun readAloud() {
        val sos = "SOS! Need help at 1.5,2.5"; val c = "MESHCORE:ch:0"; val d = "MESHCORE:dm:aa"
        assertNull(ReadAloud.text(null, d, "Kai", sos)); assertNull(ReadAloud.text("OFF", d, "Kai", sos)); assertTrue(ReadAloud.text("SAFETY", c, "Kai", sos)!!.startsWith("Kai: S O S"))
        assertNull(ReadAloud.text("SAFETY", d, "Kai", "hi")); assertEquals("Kai: hi", ReadAloud.text("DIRECT", d, "Kai", "hi")); assertNull(ReadAloud.text("DIRECT", c, "Kai", "hi"))
        assertEquals("Kai: see a link", ReadAloud.text("ALL", c, "Kai", "see https://x.org/abc")); assertNull(ReadAloud.text("ALL", d, "Kai", Sarneg.message("QWERTYUIOP", "at 7")))
    }

    // --- map files ---
    @Test fun mapFilesRoundTrip() {
        val p = listOf(MapFiles.Place("Tom & \"Jo\" <1>", "Å\nb", 44.9, -93.1), MapFiles.Place("South", "", -33.5, 151.2))
        for (text in listOf(MapFiles.kml("Mine", p), MapFiles.geoJson(p))) { val r = MapFiles.read(text); assertEquals(p.map { Triple(it.name, it.lat, it.lon) }, r.places.map { Triple(it.name, it.lat, it.lon) }); assertEquals(0, r.shapes) }
        val gpx = MapFiles.read("""<gpx xmlns="http://www.topografix.com/GPX/1/1"><wpt lat="1.5" lon="2.5"><name>A</name></wpt></gpx>"""); assertEquals("A", gpx.places.single().name); assertEquals(1.5, gpx.places.single().lat, 0.0)
        val line = MapFiles.read("""{"type":"Feature","properties":{},"geometry":{"type":"LineString","coordinates":[[1,2],[3,4]]}}"""); assertEquals(0, line.places.size); assertEquals(1, line.shapes)
        assertTrue(MapFiles.read("""{"type":"Point","coordinates":[500,95]}""").places.isEmpty())
        for (bad in listOf("", "hello", "<html/>", "{}", """<!DOCTYPE k [<!ENTITY a SYSTEM "file:///etc/passwd">]><kml><Placemark><name>&a;</name></Placemark></kml>""")) assertTrue(bad, runCatching { MapFiles.read(bad) }.isFailure)
    }

    @Test fun rings() {
        assertEquals(listOf(500.0, 1000.0, 1500.0, 2000.0), RangeRings.metres(0.5)); assertTrue(RangeRings.metres(0.0).isEmpty())
        assertEquals(2.0, RangeRings.step("2.0"), 0.0); assertEquals(0.0, RangeRings.step("7"), 0.0); assertEquals(1.0, RangeRings.step(null, 1.0), 0.0); assertEquals("500 m", RangeRings.label(500.0)); assertEquals("2 km", RangeRings.label(2000.0))
    }

    // --- network scan ---
    private val own = NetworkScan.Setting("", 910_525, 62_500, 7, 5); private val a = NetworkScan.Setting("A", 869_618, 62_500, 8, 8); private val b = NetworkScan.Setting("B", 915_800, 250_000, 10, 5)
    private fun heard(snr: Float, from: String?) = RadioEvent.RxLog(ProtocolType.MESHCORE, snr, -90, 4, 1, from, null)

    @Test fun scanFindsAndPutsBack() = runBlocking {
        val ev = MutableSharedFlow<RadioEvent>(extraBufferCapacity = 64); val set = mutableListOf<NetworkScan.Setting>(); val kept = mutableListOf<String?>()
        val scan = NetworkScan({ s -> set += s; if (s == b) launch { kotlinx.coroutines.delay(400); ev.emit(heard(3f, "aa")); ev.emit(heard(7f, "bb")) }; Result.success(Unit) }, ev) { kept += it }
        val r = scan.run(own, listOf(a, b), 400) { _, _ -> }
        assertEquals(listOf("B"), r.map { it.setting.name }); assertEquals(2, r[0].packets); assertEquals(7f, r[0].bestSnr); assertEquals(2, r[0].senders)
        assertEquals(listOf(a, b, own), set); assertEquals(listOf(own.encode(), null), kept)
    }

    @Test fun scanRestoresAfterTrouble() = runBlocking {
        val ev = MutableSharedFlow<RadioEvent>(); val set = mutableListOf<NetworkScan.Setting>(); var kept: String? = null; var fail = 1
        val scan = NetworkScan({ s -> set += s; if (s == a || s == own && fail-- > 0) Result.failure(Exception("busy")) else Result.success(Unit) }, ev) { kept = it }
        assertTrue(runCatching { scan.run(own, listOf(a, b), 50) { _, _ -> } }.isFailure); assertEquals(listOf(a, own, own), set); assertNull(kept)
        val job = launch { NetworkScan({ s -> set += s; Result.success(Unit) }, ev) { kept = it }.run(own, listOf(b), 60_000) { _, _ -> } }
        while (set.last() != b) { yield(); kotlinx.coroutines.delay(5) }
        assertEquals(own.encode(), kept); job.cancel(); job.join(); assertEquals(own, set.last()); assertNull(kept)
        assertTrue(own.same(NetworkScan.Setting.decode(own.encode())!!)); assertNull(NetworkScan.Setting.decode("1,2")); assertEquals("A, C", NetworkScan.distinct(listOf(a, b, a.copy(name = "C"))).first().name)
    }

    // --- text ---
    @Test fun textInEveryLanguage() {
        val ph = Regex("%(?:\\d\\$)?[ds%]")
        for (m in listOf(I18nKit.es, I18nKit.nb, I18nKit.fr, I18nKit.de)) {
            assertEquals(I18nKit.es.keys, m.keys)
            m.forEach { (k, v) -> assertTrue(k, v.isNotBlank()); assertEquals(k, ph.findAll(k).map { it.value }.sorted().toList(), ph.findAll(v).map { it.value }.sorted().toList()) }
        }
        val known = org.highbridge.app.ui.I18n.es.keys
        val labels = KitTool.entries.flatMap { listOf(it.title, it.subtitle) } + SafetyText.STATUSES + ReadAloud.MODES.map { it.second } +
            FieldReport.Kind.entries.filter { it != FieldReport.Kind.SALUTE && it != FieldReport.Kind.NINE_LINE }.map { it.title } + FieldReport.Kind.entries.flatMap { k -> k.fields.flatMap { listOf(it.label, it.hint) } } +
            Checklists.starters { it }.flatMap { l -> listOf(l.name) + l.items }
        assertEquals(emptyList<String>(), labels.filter { it.isNotBlank() && it !in known })
    }
}
