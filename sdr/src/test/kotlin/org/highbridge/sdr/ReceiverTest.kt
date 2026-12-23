// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.sdr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class ReceiverTest {
    private val rate = 960_000
    private fun listen(rx: Receiver, iq: FloatArray): FloatArray {
        val out = ArrayList<Float>(); var i = 0
        while (i < iq.size) { val n = minOf(16_384, iq.size - i); rx.process(iq.copyOfRange(i, i + n), n) { a, l -> for (k in 0 until l) out += a[k] }; i += n }
        return out.toFloatArray()
    }
    /** Strength of one tone, and of everything, after the receiver has settled. */
    private fun tone(a: FloatArray, hz: Double): Double { val x = a.copyOfRange(a.size / 2, a.size); var c = 0.0; var s = 0.0; for (k in x.indices) { c += x[k] * cos(2 * PI * hz * k / 48_000); s += x[k] * sin(2 * PI * hz * k / 48_000) }; return 2 * sqrt(c * c + s * s) / x.size }
    private fun rms(a: FloatArray): Double { val x = a.copyOfRange(a.size / 2, a.size); return sqrt(x.sumOf { (it * it).toDouble() } / x.size) }
    private fun assertClean(a: FloatArray, hz: Double, what: String) { val t = tone(a, hz) / sqrt(2.0); assertTrue("$what: tone $t of ${rms(a)}", t > 0.05 && t / rms(a) > 0.95) }

    @Test fun fmVoice() = assertClean(listen(Receiver(rate, Demod.NFM).apply { offset = -200_000.0 }, Signals.air(Signals.fm(Signals.tone(1000.0, 0.5), rate, 3_000.0), rate, -200_000.0)), 1000.0, "FM")
    @Test fun broadcastFm() { for (r in listOf(240_000, 960_000, 1_920_000, 2_400_000)) assertClean(listen(Receiver(r, Demod.WFM), Signals.air(Signals.fm(Signals.tone(1000.0, 0.4), r, 60_000.0), r)), 1000.0, "FM radio at $r") }
    @Test fun am() {
        val t = Signals.tone(1000.0, 0.8, 0.5); val iq = FloatArray(2 * t.size * 20) { if (it % 2 == 0) (1 + t[it / 40]) * 0.5f else 0f }
        assertClean(listen(Receiver(rate, Demod.AM).apply { offset = 50_000.0 }, Signals.air(iq, rate, 50_000.0)), 1000.0, "AM")
    }
    @Test fun sidebandsPassTheirOwnSideOnly() {
        val iq = FloatArray(rate) { val a = 2 * PI * 1000 * (it / 2) / rate; (if (it % 2 == 0) cos(a) else sin(a)).toFloat() }          // 1 kHz above the carrier
        fun heard(d: Demod): Double { val rx = Receiver(rate, d); listen(rx, Signals.air(iq, rate, 0.0, 0.4, 0.0001)); return rx.level.toDouble() }
        assertClean(listen(Receiver(rate, Demod.USB), Signals.air(iq, rate)), 1000.0, "USB")
        assertTrue("LSB rejects it: ${heard(Demod.USB)} against ${heard(Demod.LSB)}", heard(Demod.USB) - heard(Demod.LSB) > 45)
    }
    @Test fun morseBecomesA700HzTone() = assertClean(listen(Receiver(rate, Demod.CW), Signals.air(FloatArray(rate) { if (it % 2 == 0) 1f else 0f }, rate)), 700.0, "CW")

    @Test fun squelchSilencesAnEmptyChannelAndOpensForASignal() {
        val rx = Receiver(rate, Demod.NFM).apply { squelch = -40f }
        assertTrue(rms(listen(rx, Signals.air(Signals.silence(0.4, rate), rate, noise = 0.02))) < 1e-3)
        assertTrue(!rx.isOpen)
        assertTrue(rms(listen(rx, Signals.air(Signals.fm(Signals.tone(1000.0, 0.4), rate, 3_000.0), rate))) > 0.1)
        assertTrue(rx.isOpen)
    }
    @Test fun neighborsAreKeptOut() {
        val next = Signals.air(Signals.fm(Signals.tone(1000.0, 0.3), rate, 2_500.0), rate, 25_000.0, 0.5, 0.0001)
        val rx = Receiver(rate, Demod.NFM); listen(rx, next)
        assertTrue("next channel leaks ${rx.level} dB", rx.level < -55)
    }

    @Test fun spectrumPutsSignalsWhereTheyAre() {
        val rows = mutableListOf<FloatArray>(); val m = SpectrumMeter(1024, 4)
        m.feed(Signals.air(FloatArray(2 * 8192) { if (it % 2 == 0) 1f else 0f }, rate, 240_000.0, 0.5, 0.001), 2 * 8192) { rows += it }
        assertEquals(2, rows.size)
        assertEquals(768, rows[0].indices.maxByOrNull { rows[0][it] })
        assertEquals(-6.0, rows[0].max().toDouble(), 0.5)
    }
    @Test fun fastAtanIsCloseEnough() { for (k in 0 until 3600) { val a = k / 1800.0 * PI - PI; assertTrue(abs(fastAtan2(sin(a).toFloat(), cos(a).toFloat()) - a).let { minOf(it, 2 * PI - it) } < 0.0005) } }

    // ---- survey and scan ----
    @Test fun surveyFindsTheBusySlotAndSuggestsAnother() {
        val band = MeshBand("t", "test", 902_000_000, 905_000_000, emptyList()); val s = BandSurvey(band, 1_920_000, 250_000); val busyAt = 903_125_000L
        var seed = 0L
        while (s.result().sweeps < 3) { val iq = FloatArray(2 * 19_200) { if (it % 2 == 0) 1f else 0f }; val off = (busyAt - s.current).toDouble()
            s.feed(Signals.air(iq, 1_920_000, off, if (abs(off) < 900_000) 0.1 else 0.0, 0.02, seed++), iq.size) }
        val r = s.result()
        assertEquals(12, r.slots.size)
        assertEquals(5, r.at(busyAt)!!.index)
        assertEquals(r.at(busyAt)!!.peakDb, r.slots.maxOf { it.peakDb }, 0.01f)
        assertTrue(r.quietest().none { it.index == 5 })
        assertTrue(r.slots.filter { it.index != 5 }.all { it.busy < 0.05f })
    }
    @Test fun meshtasticSlotNumbersMatch() { val b = MeshBand.ALL.first(); val hz = b.from + (19.5 * 250_000).toLong(); assertEquals(906_875_000L, hz) }

    @Test fun scannerStopsOnTheChannelInUse() {
        val ch = (118_000_000L..122_000_000L step 25_000).toList(); val s = Scanner(ch, 1_920_000, 8_000); val on = 120_650_000L
        fun find(): Long? { repeat(600) { val off = (on - s.current).toDouble(); val iq = FloatArray(2 * 9_600) { if (it % 2 == 0) 1f else 0f }
            (s.feed(Signals.air(iq, 1_920_000, off, if (abs(off) < 900_000) 0.05 else 0.0, 0.02, it.toLong()), iq.size, 15f) as? Scanner.Step.Found)?.let { f -> return f.hz } }; return null }
        assertEquals(on, find())
        s.skipped += on
        assertEquals("a skipped channel stays skipped", null, find())
    }
}
