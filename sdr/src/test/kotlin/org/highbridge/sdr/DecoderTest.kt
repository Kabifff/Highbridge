// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.sdr

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DecoderTest {
    private val dump: File? = System.getenv("SDR_DUMP")?.let(::File)
    /** Feeds in uneven pieces, as USB does. */
    private inline fun pieces(x: FloatArray, feed: (FloatArray, Int) -> Unit) { var i = 0; var n = 1000; while (i < x.size) { val l = minOf(n, x.size - i); feed(x.copyOfRange(i, i + l), l); i += l; n = if (n > 30_000) 1000 else n * 2 + 6 } }

    // ---- aircraft ----
    // Published example messages from "The 1090 Megahertz Riddle" (Junzi Sun).
    private val planes = listOf("8D4840D6202CC371C32CE0576098", "8D40621D58C386435CC412692AD6", "8D40621D58C382D690C8AC2863A7", "8D485020994409940838175B284F", "8DA05F219B06B6AF189400CBC33F")

    @Test fun aircraftMessagesDecode() {
        val t = AircraftTracker(); var now = 1000L
        planes.forEach { t.accept(Signals.hex(it), now); now += 100 }
        val by = t.aircraft(now).associateBy { it.hex }
        assertEquals("KLM1023", by["4840D6"]!!.callsign)
        by["40621D"]!!.let { assertEquals(52.25720, it.lat!!, 0.001); assertEquals(3.91937, it.lon!!, 0.002); assertEquals(38_000, it.altitudeFt) }
        by["485020"]!!.let { assertEquals(159, it.speedKn); assertEquals(182.88, it.trackDeg!!, 0.01); assertEquals(-832, it.climbFpm) }
        by["A05F21"]!!.let { assertEquals(375, it.speedKn); assertEquals(243.98, it.trackDeg!!, 0.01); assertEquals(-2304, it.climbFpm) }
    }

    @Test fun repliesOnlyCountForAircraftAlreadyHeard() {
        // A squawk reply (DF5) for 40621D saying 7700, with the address folded into its checksum.
        val m = Signals.hex("28000000000000").also { b ->
            val id = 0x0AAA                                                     // C1 A1 C2 A2 C4 A4 _ B1 D1 B2 D2 B4 D4: A=7, B=7, C=0, D=0
            val v = (1 shl 11) or (1 shl 9) or (1 shl 7) or (1 shl 5) or (1 shl 3) or (1 shl 1); assertEquals(id, v)
            b[2] = (v shr 8).toByte(); b[3] = v.toByte()
            val c = ModeS.crc(b) xor 0x40621D; b[4] = (c shr 16).toByte(); b[5] = (c shr 8).toByte(); b[6] = c.toByte()
        }
        val t = AircraftTracker()
        t.accept(m, 0); assertTrue("unknown address is ignored", t.aircraft(0).isEmpty())
        t.accept(Signals.hex(planes[1]), 0); t.accept(m, 10)
        t.aircraft(10).single().let { assertEquals("7700", it.squawk); assertEquals("Emergency", it.emergency) }
    }

    @Test fun aircraftFoundInNoisySamples() {
        val parts = mutableListOf<FloatArray>()
        repeat(20) { planes.forEach { m -> parts += Signals.silence(0.0003, 2_000_000); parts += Signals.modeS(Signals.hex(m)) } }
        parts += Signals.silence(0.001, 2_000_000)
        val iq = Signals.air(Signals.join(*parts.toTypedArray()), 2_000_000, 30_000.0, 0.4, 0.03)
        dump?.let { Signals.saveU8(File(it, "adsb.u8"), iq) }
        val got = mutableListOf<String>()
        val d = ModeSDecoder { m -> got += m.joinToString("") { "%02X".format(it) } }
        pieces(iq, d::feed)
        planes.forEach { m -> assertTrue("$m heard ${got.count { it == m }} of 20", got.count { it == m } >= 19) }
        assertEquals("nothing invented", emptyList<String>(), got.filter { it.take(2).toInt(16) shr 3 in 17..18 && it !in planes })
    }

    @Test fun oneWrongBitIsRepaired() {
        val b = Signals.hex(planes[0]); val bad = b.copyOf(); bad[6] = (bad[6].toInt() xor 0x10).toByte()
        assertArrayEquals(b, ModeS.fixOneBit(bad))
        bad[9] = (bad[9].toInt() xor 0x04).toByte(); assertNull(ModeS.fixOneBit(bad))
    }

    // ---- APRS ----
    private val aprs = Signals.hex("82a0a4a64040e09c60868298986eae92888a624062ae92888a64406503f0") + "!4457.00N/09306.00W>Highbridge test".toByteArray()

    @Test fun aprsPacketsDecodeThroughTheReceiver() {
        for (gain in listOf(1.0, 0.4, 2.0)) {                                    // flat, weakened and boosted high tones
            val audio = Signals.join(FloatArray(4800), Signals.afsk(aprs, gain).map { (it / maxOf(1.0, gain)).toFloat() }.toFloatArray(), FloatArray(9600))
            dump?.let { Signals.saveS16(File(it, "aprs-$gain.raw"), audio) }
            val got = mutableListOf<ByteArray>()
            val rx = Receiver(960_000, Demod.NFM); rx.offset = 100_000.0
            val d = AfskDecoder { got += it }; rx.onRaw = d::feed
            pieces(Signals.air(Signals.fm(audio, 960_000, 4_000.0), 960_000, 100_500.0, 0.2, 0.05)) { x, n -> rx.process(x, n) { _, _ -> } }
            assertEquals("once at gain $gain", 1, got.size)
            assertArrayEquals(aprs, got[0])
        }
    }

    // ---- weather radio alerts ----
    private val header = "ZCZC-WXR-TOR-027123-027053+0045-3571830-KMPX/NWS-"

    @Test fun weatherAlertsDecodeThroughTheReceiver() {
        val audio = Signals.same(header)
        dump?.let { Signals.saveS16(File(it, "same.raw"), audio) }
        val got = mutableListOf<SameAlert>()
        val rx = Receiver(960_000, Demod.NFM); val d = SameDecoder { got += it }; rx.onRaw = d::feed
        pieces(Signals.air(Signals.fm(audio, 960_000, 4_000.0), 960_000, 0.0, 0.2, 0.05)) { x, n -> rx.process(x, n) { _, _ -> } }
        assertEquals(1, got.size)
        got[0].let {
            assertEquals("Tornado Warning", it.eventName); assertEquals(45, it.minutes); assertEquals(listOf("027123", "027053"), it.areas)
            assertEquals(listOf("MN"), it.states()); assertEquals(SameAlert.Severity.WARNING, it.severity)
            assertTrue(it.covers("27123")); assertTrue(!it.covers("27003")); assertEquals("KMPX/NWS", it.station)
        }
    }

    @Test fun damagedAlertCopiesAreRepairedByVote() {
        fun run(vararg copies: String): List<SameAlert> {
            val got = mutableListOf<SameAlert>(); val d = SameDecoder { got += it }
            val a = Signals.join(*copies.flatMap { listOf(Signals.same(it, 1).copyOf((48_000 * (16 + it.length) * 8 / 520.8333).toInt()), FloatArray(48_000)) }.toTypedArray(), FloatArray(48_000 * 5))
            pieces(a, d::feed); return got
        }
        assertEquals(header.trimEnd('-'), run(header.replace("TOR", "T#R"), header.replace("0045", "0#45"), header.replace("KMPX", "K#PX")).single().header)
        assertEquals("one good copy is enough", "TOR", run(header).single().event)
        assertTrue(run("ZCZC-WXR-#").isEmpty())
    }

    @Test fun alertDatesPickTheRightYear() {
        val jan1 = 1_798_761_600_000L                                            // 2027-01-01 00:00 UTC
        val a = SameAlert.parse("ZCZC-WXR-WSW-027123+0600-3652330-KMPX/NWS-", jan1)!!
        assertEquals(jan1 - 30 * 60_000, a.issuedAt)
    }

    // ---- ships ----
    @Test fun shipsDecodeOnBothChannels() {
        val a = Signals.aisPayload("15M67FC000G?ufbE`FepT@3n00Sa"); val rate = 240_000
        for (off in listOf(-25_000.0, 25_000.0)) {
            val got = mutableListOf<ByteArray>()
            val d = AisDecoder(rate) { got += it }
            val iq = Signals.air(Signals.join(Signals.silence(0.02, rate), Signals.ais(a, rate), Signals.silence(0.02, rate)), rate, off + 400, 0.2, 0.02)
            pieces(iq, d::feed)
            assertEquals("channel at $off", 1, got.size)
            val s = ShipTracker().accept(got[0], 0)!!
            assertEquals(366053209, s.mmsi); assertEquals(37.80212, s.lat!!, 0.0001); assertEquals(-122.34162, s.lon!!, 0.0001); assertEquals(0.0, s.speedKn!!, 0.0)
        }
    }

    /** How weak a signal each decoder still copes with, so a change that makes one deafer is noticed. */
    @Test fun weakSignalsStillDecode() {
        val r = 240_000
        /** Noise that leaves [db] of signal over noise in a 12.5 kHz channel. */
        fun noise(db: Int) = 0.2 * Math.sqrt(r / 12_500.0) / Math.pow(10.0, db / 20.0) / Math.sqrt(2.0)
        val ship = Signals.aisPayload("15M67FC000G?ufbE`FepT@3n00Sa")
        val ships = (0 until 20).count { i -> var n = 0; val x = Signals.air(Signals.join(Signals.silence(0.01, r), Signals.ais(ship, r), Signals.silence(0.01, r)), r, 25_000.0 + (i - 10) * 50, 0.2, noise(17), i.toLong()); AisDecoder(r) { n++ }.feed(x, x.size); n == 1 }
        assertTrue("ships $ships of 20 at 17 dB", ships >= 18)
        val packets = (0 until 10).count { i -> var n = 0; val rx = Receiver(r, Demod.NFM); rx.onRaw = AfskDecoder { n++ }::feed
            val x = Signals.air(Signals.fm(Signals.join(Signals.afsk(aprs), FloatArray(4800)), r, 3_500.0), r, 0.0, 0.2, noise(12), i.toLong()); rx.process(x, x.size) { _, _ -> }; n == 1 }
        assertTrue("APRS $packets of 10 at 12 dB", packets >= 9)
        var alerts = 0; val rx = Receiver(r, Demod.NFM); rx.onRaw = SameDecoder { alerts++ }::feed
        val x = Signals.air(Signals.fm(Signals.same(header), r, 4_000.0), r, 0.0, 0.2, noise(8)); rx.process(x, x.size) { _, _ -> }
        assertEquals("alert at 8 dB", 1, alerts)
    }

    @Test fun shipNamesAndDestinationsRead() {
        val t = ShipTracker()
        val s = t.accept(Signals.aisPayload("55?MbV02;H;s<HtKR20EHE:0@T4@Dn2222222216L961O5Gf0NSQEp6ClRp888888888880"), 0)!!
        assertEquals(351759000, s.mmsi); assertEquals("EVER DIADEM", s.name); assertEquals("3FOF8", s.callsign); assertEquals("NEW YORK", s.destination); assertEquals("Cargo", s.typeName)
    }

    // ---- sensors ----
    private fun sensors(rate: Int, iq: FloatArray, name: String, noise: Double = 0.02): List<SensorReading> {
        val x = Signals.air(Signals.join(Signals.silence(0.1, rate), iq, Signals.silence(0.1, rate)), rate, 8_000.0, 0.4, noise)
        dump?.let { Signals.saveU8(File(it, "$name.cu8"), x) }
        val got = mutableListOf<SensorReading>(); val d = SensorDecoder(rate) { got += it }
        pieces(x, d::feed); return got
    }

    @Test fun nexusSensor() = sensors(240_000, Signals.nexus(240_000), "g001_433.92M_240k").single().let { assertEquals("Nexus-TH", it.model); assertEquals(90, it.id); assertEquals("2", it.channel); assertEquals(21.5, it.tempC!!, 0.01); assertEquals(55, it.humidity); assertEquals(true, it.batteryOk) }
    @Test fun acuriteSensor() = sensors(240_000, Signals.acurite(240_000), "g002_433.92M_240k").single().let { assertEquals("Acurite Tower", it.model); assertEquals(0x1234, it.id); assertEquals("A", it.channel); assertEquals(12.3, it.tempC!!, 0.01); assertEquals(61, it.humidity); assertEquals(true, it.batteryOk) }
    @Test fun lacrosseSensor() = sensors(240_000, Signals.lacrosse(240_000), "g003_433.92M_240k").single().let { assertEquals("LaCrosse TX141TH", it.model); assertEquals(0x3C, it.id); assertEquals("1", it.channel); assertEquals(4.0, it.tempC!!, 0.01); assertEquals(47, it.humidity) }

    /** Payloads recorded from real sensors, from rtl_433's notes. */
    @Test fun ambientWeatherSensor() {
        for (rate in listOf(960_000, 240_000)) sensors(rate, Signals.fineOffset("30c382 0a5edfbc0756a7ae00".replace(" ", ""), rate, 56.0), "g004_915M_${rate / 1000}k").single().let {
            assertEquals("Ambient Weather WH31", it.model); assertEquals(0xC3, it.id); assertEquals(12.2, it.tempC!!, 0.01); assertEquals(94, it.humidity) }
    }
    @Test fun weatherStation() = sensors(960_000, Signals.fineOffset("245067e287410000000100020000008c14201000".take(40), 960_000, 58.0), "g005_915M_960k").single().let {
        assertEquals("Weather station WH65", it.model); assertEquals(0x50, it.id); assertEquals(24.7, it.tempC!!, 0.01); assertEquals(65, it.humidity); assertEquals(359, it.windDirDeg); assertEquals(0.254, it.rainMm!!, 0.001) }

    @Test fun noiseAloneGivesNothing() {
        assertTrue(sensors(240_000, Signals.silence(3.0, 240_000), "noise", 0.1).isEmpty())
        var n = 0
        pieces(Signals.air(Signals.silence(2.0, 2_000_000), 2_000_000, noise = 0.2), ModeSDecoder { if (it.size == 14 && (it[0].toInt() and 0xF8) == 0x88) n++ }::feed)
        assertTrue("$n false aircraft", n <= 1)
        val rx = Receiver(960_000, Demod.NFM); val a = AfskDecoder { n += 10 }; val s = SameDecoder { n += 10 }
        rx.onRaw = { x, l -> a.feed(x, l); s.feed(x, l) }
        pieces(Signals.air(Signals.silence(2.0, 960_000), 960_000, noise = 0.2)) { x, l -> rx.process(x, l) { _, _ -> } }
        assertTrue(n <= 1); assertNotNull(rx)
    }
}
