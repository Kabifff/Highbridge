// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app

import org.highbridge.app.pro.WardriveRules
import org.highbridge.app.pro.WardriveRules.CarFilter
import org.highbridge.app.pro.WardriveRules.Heard
import org.highbridge.app.pro.WardriveRules.Mode
import org.highbridge.app.pro.WardriveRules.Row
import org.highbridge.app.pro.WardriveRules.Station
import org.highbridge.app.pro.WardriveRules.Step
import org.highbridge.app.ui.I18n
import org.highbridge.app.ui.I18nDe
import org.highbridge.app.ui.I18nFr
import org.highbridge.protocol.meshcore.MC
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WardriveRulesTest {
    // ------------------------------------------------------------ MeshCore discovery and traces

    @Test fun discoveryRequestFrame() {
        val f = MC.discoverRequest(0x01020304)
        assertEquals(11, f.size)
        assertEquals(55, f[0].toInt())
        assertEquals(0x80, f[1].toInt() and 0xFF)              // a discovery request asking for full keys
        assertEquals(0x0C, f[2].toInt())                       // repeaters (1 << 2) and room servers (1 << 3)
        assertEquals(0x01020304, ByteBuffer.wrap(f, 3, 4).order(ByteOrder.LITTLE_ENDIAN).int)
        assertEquals(0, ByteBuffer.wrap(f, 7, 4).order(ByteOrder.LITTLE_ENDIAN).int)
        assertTrue(MC.answers(MC.CMD_SEND_CONTROL_DATA, MC.RESP_OK))
    }

    private fun reply(code: Int = 0x8E, type: Int = 0x92, tag: Int = 77, key: ByteArray = ByteArray(32) { (0x4e + it).toByte() }): ByteArray {
        val b = ByteBuffer.allocate(4 + 6 + key.size).order(ByteOrder.LITTLE_ENDIAN)
        b.put(code.toByte()).put(26).put((-90).toByte()).put(0)            // heard at SNR 6.5, −90 dBm, no hops
        b.put(type.toByte()).put(30).putInt(tag).put(key)                  // a repeater that heard us at SNR 7.5
        return b.array()
    }

    @Test fun discoveryAnswerParsed() {
        val r = MC.parseDiscoverReply(reply())!!
        assertEquals(6.5f, r.snr, 0.001f); assertEquals(-90, r.rssi); assertEquals(0, r.pathLen)
        assertEquals(2, r.nodeType); assertEquals(7.5f, r.remoteSnr, 0.001f); assertEquals(77, r.tag)
        assertEquals(32, r.publicKey.size); assertEquals("4e", r.id()); assertEquals("4e4f", r.id(2))
        assertEquals("REPEATER", WardriveRules.nodeTypeName(r.nodeType))
        assertNull(MC.parseDiscoverReply(reply(type = 0x82)))   // a request, not an answer
        assertNull(MC.parseDiscoverReply(reply(code = 0x88)))
        assertNull(MC.parseDiscoverReply(ByteArray(5)))
    }

    @Test fun traceToOneRepeater() {
        assertEquals(0, MC.traceFlags(1)); assertEquals(1, MC.traceFlags(2)); assertEquals(2, MC.traceFlags(4)); assertNull(MC.traceFlags(3))
        val f = MC.tracePath(9, MC.unhex("4e2a"), MC.traceFlags(2)!!)
        assertEquals(36, f[0].toInt()); assertEquals(1, f[9].toInt())
        assertArrayEquals(byteArrayOf(0x4e, 0x2a), f.copyOfRange(10, 12))
        assertEquals(0, MC.tracePath(9, byteArrayOf(1))[9].toInt())   // the old call still sends 1-byte hops
    }

    // ------------------------------------------------------------ modes

    @Test fun modesPerNetwork() {
        assertEquals(Mode.HYBRID, Mode.of("", meshCore = true))
        assertEquals(Mode.ACTIVE, Mode.of("", meshCore = false))
        assertEquals(Mode.ACTIVE, Mode.of("HYBRID", meshCore = false))   // Meshtastic can't ask repeaters to answer
        assertEquals(Mode.ACTIVE, Mode.of("TRACE", meshCore = false))
        assertEquals(Mode.PASSIVE, Mode.of("PASSIVE", meshCore = false))
        assertEquals(Mode.TRACE, Mode.of("TRACE", meshCore = true))
        assertEquals(Mode.HYBRID, Mode.of("nonsense", meshCore = true))
    }

    @Test fun stepsAndIntervals() {
        assertEquals(listOf(Step.DISCOVER, Step.PING, Step.DISCOVER, Step.PING), (0L..3L).map { WardriveRules.step(Mode.HYBRID, it) })
        assertEquals(Step.PING, WardriveRules.step(Mode.ACTIVE, 5)); assertEquals(Step.DISCOVER, WardriveRules.step(Mode.PASSIVE, 5))
        assertEquals(Step.TRACE, WardriveRules.step(Mode.TRACE, 0)); assertNull(WardriveRules.step(Mode.MANUAL, 0))
        assertEquals(30, WardriveRules.intervalSec(Mode.PASSIVE, 15, true))
        assertEquals(60, WardriveRules.intervalSec(Mode.ACTIVE, 15, false))
        assertEquals(15, WardriveRules.intervalSec(Mode.HYBRID, 15, true))
    }

    // ------------------------------------------------------------ smart pinging

    @Test fun gridSquares() {
        val (lat, lon) = 44.9537 to -93.0900
        val key = WardriveRules.cellKey(lat, lon, 300)
        val c = WardriveRules.cellCorners(lat, lon, 300)
        assertTrue(lat >= c[0].first && lat < c[2].first && lon >= c[0].second && lon < c[2].second)
        // The square is about 300 m on each side, along the ground.
        assertEquals(300.0, (c[2].first - c[0].first) * 111_320.0, 1.0)
        assertEquals(300.0, (c[2].second - c[0].second) * 111_320.0 * Math.cos(Math.toRadians(lat)), 1.0)
        assertEquals(key, WardriveRules.cellKey((c[0].first + c[2].first) / 2, (c[0].second + c[2].second) / 2, 300))
        assertNotEquals(key, WardriveRules.cellKey(c[2].first + 1e-5, lon, 300))
        assertNotEquals(key, WardriveRules.cellKey(lat, c[2].second + 1e-5, 300))
        assertNotEquals(key, WardriveRules.cellKey(lat, lon, 100))   // detailed squares are different squares
        // Only pings are held back, and only in squares already covered.
        assertTrue(WardriveRules.shouldDefer(Step.PING, setOf(key), lat, lon, 300))
        assertFalse(WardriveRules.shouldDefer(Step.DISCOVER, setOf(key), lat, lon, 300))
        assertFalse(WardriveRules.shouldDefer(Step.PING, emptySet(), lat, lon, 300))
    }

    // ------------------------------------------------------------ the car repeater

    @Test fun carRepeaterIsIgnored() {
        val car = CarFilter("4E2A19", dropStrong = true)
        assertEquals(Heard("77", 5f, -90), car.credit(listOf("77"), 5f, -90))
        assertNull(car.credit(listOf("4e"), 5f, -90))                                  // straight from the car
        assertEquals(Heard("77", null, null), car.credit(listOf("77", "4e"), 5f, -90))  // through the car: the hop before
        assertNull(car.credit(listOf("4e2a"), 5f, -90))                                // 2-byte ids too
        assertNull(car.credit(listOf("77"), 9f, -25))                                  // a radio right next to you
        assertNull(car.credit(emptyList(), 5f, -90))
        assertTrue(car.isCar("4e2a19ff00112233"))
        assertEquals(Heard("4e", 5f, -25), CarFilter("", dropStrong = false).credit(listOf("4e"), 5f, -25))
    }

    @Test fun bestHeardAndRepeatsText() {
        val heard = listOf(Heard("4e", 3f, -100), Heard("77", 8.5f, -95), Heard("4E", 12.25f, -88), Heard("a1", null, null), Heard("b2", -4f, -110))
        val top = WardriveRules.topHeard(heard)
        assertEquals(3, top.size); assertEquals(12.25f, top[0].snr); assertEquals("77", top[1].id); assertEquals("b2", top[2].id)
        assertEquals("4e(12.25),77(8.50)", WardriveRules.heardRepeatsText(listOf(Heard("4e", 12.25f, null), Heard("77", 8.5f, null))))
        assertEquals("None", WardriveRules.heardRepeatsText(emptyList()))
    }

    // ------------------------------------------------------------ pings, names, colours

    @Test fun pingTextIsAnonymousByDefault() {
        assertEquals("HB:abc123", WardriveRules.pingText("abc123", 44.95, -93.1, withPosition = false))
        assertEquals("44.95000, -93.10000", WardriveRules.pingText("abc123", 44.95, -93.1, withPosition = true))
        val tags = (1..50).map { WardriveRules.newTag() }
        assertTrue(tags.all { t -> t.length == 6 && t.all { it in '0'..'9' || it in 'a'..'z' } })
        assertTrue(tags.toSet().size > 45)
    }

    @Test fun nicknames() {
        val n = WardriveRules.nicknames("4e=Capitol\n77 = Highland Park\nzz=bad\n=empty\nnothing")
        assertEquals(mapOf("4e" to "Capitol", "77" to "Highland"), n)   // 8 characters at most
        assertEquals("Capitol (4E)", WardriveRules.repeaterName("rpt:4e", n))
        assertEquals("Capitol (4E2A)", WardriveRules.repeaterName("4e2a19ff", n, idBytes = 2))
        assertEquals("A1", WardriveRules.repeaterName("a1", n))
        assertEquals("!abcd1234", WardriveRules.repeaterName("!abcd1234", n))
    }

    @Test fun palettes() {
        val std = WardriveRules.Palette.STANDARD
        assertEquals((190 shl 24) or std.strong, WardriveRules.color(WardriveRules.HEARD, 1, 6f, std))
        assertEquals((190 shl 24) or std.none, WardriveRules.color(WardriveRules.PING, 0, null, std))
        assertEquals((255 shl 24) or std.none, WardriveRules.color(WardriveRules.DROP, 0, null, std, 255))
        val achro = WardriveRules.Palette.ACHROMATOPSIA
        assertEquals(achro.veryWeak, WardriveRules.color(WardriveRules.DISC, 1, -10f, achro) and 0xFFFFFF)
        assertEquals(WardriveRules.Palette.DEUTERANOPIA, WardriveRules.Palette.of("DEUTERANOPIA"))
        assertEquals(std, WardriveRules.Palette.of(null))
        // Every palette keeps its five steps apart.
        WardriveRules.Palette.entries.forEach { p -> assertEquals(5, setOf(p.strong, p.fair, p.weak, p.veryWeak, p.none).size) }
    }

    // ------------------------------------------------------------ sharing

    @Test fun stpaulmeshMapKinds() {
        assertEquals(0, WardriveRules.mapKind(WardriveRules.DISC, "REPEATER"))
        assertEquals(0, WardriveRules.mapKind(WardriveRules.TRACE, null))
        assertEquals(1, WardriveRules.mapKind(WardriveRules.PING, null))
        assertEquals(2, WardriveRules.mapKind(WardriveRules.DROP, "disc"))
        assertNull(WardriveRules.mapKind(WardriveRules.DROP, "trace"))   // a missed trace stays on the phone
        assertNull(WardriveRules.mapKind(WardriveRules.DEFER, null))
        assertNull(WardriveRules.mapKind(WardriveRules.NOISE, null))
    }

    private fun row(kind: Int, source: String? = null, detail: String? = null, snr: Float? = null) =
        Row(1_768_762_843_000L, kind, 45.269741, -75.777461, snr, -97, 7.25f, if (kind == WardriveRules.PING) 2 else 1, source, -103, detail, "HYBRID")

    @Test fun forwardedJson() {
        val st = Station(contact = "d873b1f2aa", radioFreq = WardriveRules.radioFreq(910_525, 62_500, 7, 5), power = WardriveRules.powerText(25), externalAntenna = false)
        assertEquals("910.525,62.5,7,5", st.radioFreq); assertEquals("0.32w", st.power)
        val tx = WardriveRules.forwardItem(row(WardriveRules.PING, detail = "4e(12.25),77(8.50)"), st)
        assertEquals("TX", tx["type"]); assertEquals(45.269741, tx["lat"]); assertEquals(1_768_762_843L, tx["timestamp"])
        assertEquals("4e(12.25),77(8.50)", tx["heard_repeats"]); assertEquals(-103, tx["noisefloor"]); assertEquals("D873B1F2", tx["contact"])
        assertEquals(false, tx["external_antenna"]); assertEquals("0.32w", tx["power"])
        assertEquals("None", WardriveRules.forwardItem(row(WardriveRules.PING), st)["heard_repeats"])
        assertEquals("4e(6.50)", WardriveRules.forwardItem(row(WardriveRules.HEARD, "rpt:4e", snr = 6.5f), st)["heard_repeats"])

        val key = "4e2a19ff" + "00".repeat(28)
        val disc = WardriveRules.forwardItem(row(WardriveRules.DISC, key, "REPEATER", 6.5f), st, idBytes = 2)
        assertEquals("DISC", disc["type"]); assertEquals("4E2A", disc["repeater_id"]); assertEquals("REPEATER", disc["node_type"])
        assertEquals(6.5, disc["local_snr"]); assertEquals(-97, disc["local_rssi"]); assertEquals(7.25, disc["remote_snr"]); assertEquals(key.uppercase(), disc["public_key"])
        val failed = WardriveRules.forwardItem(row(WardriveRules.DROP, detail = "disc"), st)
        assertEquals("DISC", failed["type"]); assertEquals("None", failed["repeater_id"]); assertFalse("public_key" in failed)

        val defer = WardriveRules.forwardItem(row(WardriveRules.DEFER), st)
        assertEquals(setOf("type", "lat", "lon", "timestamp", "contact", "radio_freq", "held"), defer.keys)
        assertEquals("DEFER", defer["type"]); assertEquals("tx", defer["held"])

        val trace = WardriveRules.forwardItem(row(WardriveRules.TRACE, "4e", snr = 3.5f), st)
        assertEquals("TRACE", trace["type"]); assertEquals("4E", trace["repeater_id"]); assertEquals(3.5, trace["local_snr"])

        assertFalse(WardriveRules.forwardable(WardriveRules.DROP, "trace"))
        assertFalse(WardriveRules.forwardable(WardriveRules.NOISE, null))
        assertFalse(WardriveRules.forwardable(WardriveRules.DEAD, null))
        assertTrue(WardriveRules.forwardable(WardriveRules.DROP, "disc"))
        assertFalse("contact" in WardriveRules.forwardItem(row(WardriveRules.PING), Station()))
    }

    @Test fun endpointAddresses() {
        assertEquals("https://data.example.org/ingest" to null, WardriveRules.parseEndpoint(" data.example.org/ingest "))
        assertEquals("https://data.example.org/x" to null, WardriveRules.parseEndpoint("https://data.example.org/x"))
        assertNull(WardriveRules.parseEndpoint("http://data.example.org/x"))
        assertNull(WardriveRules.parseEndpoint("not an address"))
        assertNull(WardriveRules.parseEndpoint(""))
        assertEquals("https://data.myproject.org/ingest/wardrive" to "sk_live_abc%1",
            WardriveRules.parseEndpoint("maps://custom-api?url=data.myproject.org/ingest/wardrive&key=sk_live_abc%251"))
    }

    @Test fun csvExport() {
        val csv = WardriveRules.csv(listOf(row(WardriveRules.DISC, "4e", "REPEATER, \"main\"", 6.5f), row(WardriveRules.NOISE)))
        val lines = csv.trim().lines()
        assertEquals("time,type,lat,lon,snr,rssi,remote_snr,heard,repeater,noise_floor,detail,mode", lines[0])
        assertTrue(lines[1].startsWith("2026-01-18T"))
        assertTrue(lines[1].contains(",DISC,45.269741,-75.777461,6.50,-97,7.25,1,4e,-103,\"REPEATER, \"\"main\"\"\",HYBRID"))
        assertTrue(lines[2].contains(",NOISE,"))
    }

    // ------------------------------------------------------------ translations

    /** Every string the wardriving screens translate has Spanish, Norwegian, French and German. */
    @Test fun everyWardriveStringIsTranslated() {
        val src = listOf("src/main/java/org/highbridge/app/ui/screens/Wardrive.kt", "src/main/java/org/highbridge/app/radio/Wardriver.kt")
            .map { File(it).takeIf { f -> f.exists() } ?: File("app/$it") }.joinToString("\n") { it.readText() }
        val keys = Regex("""tr\(\s*("(?:[^"\\]|\\.)*"(?:\s*\+\s*"(?:[^"\\]|\\.)*")*)""").findAll(src)
            .map { m -> Regex(""""((?:[^"\\]|\\.)*)"""").findAll(m.groupValues[1]).joinToString("") { it.groupValues[1] } }
            .filter { Regex("[A-Za-z]{2}").containsMatchIn(it) }.toSet() +
            Mode.entries.flatMap { listOf(it.label, it.help) } + WardriveRules.Palette.entries.map { it.label } +
            listOf("Drive", "Log", "Sessions", "Settings", "Strong", "Fair", "Weak", "Very weak", "Nothing heard", "Held", "Errors", "All")
        assertTrue(keys.size > 120)
        val missing = keys.flatMap { k ->
            listOf("es" to I18n.es, "nb" to I18n.nb, "fr" to I18nFr.fr, "de" to I18nDe.de).filter { (_, m) -> k !in m }.map { (l, _) -> "$l: $k" }
        }
        assertEquals(emptyList<String>(), missing)
    }
}
