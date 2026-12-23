// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.sdr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sin

/** Writes down every USB message, and plays [air] as what the antenna hears: tone frequencies (Hz) to strength. */
private class FakeRadio(private val rates: List<Int>?, private val air: List<Pair<Long, Double>> = emptyList(), private val answers: Boolean = true) : UsbLink {
    override val manufacturer = ""; override val product = ""
    val log = mutableListOf<String>()
    var lo = 0L; var rate = 0; var lna = 0; var vga = 0
    override fun control(requestType: Int, value: Int, index: Int, data: ByteArray, request: Int): Int {
        if (!answers) return -1
        fun le(at: Int) = (0..3).sumOf { (data[at + it].toLong() and 0xFF) shl (8 * it) }
        if (requestType == 0xC0) {
            log += "R %d %04x %04x %d".format(request, value, index, data.size)
            if (rates == null && request == 25) return -9
            data.fill(1)
            when {
                rates != null && request == 25 -> for (i in data.indices) data[i] = ((if (index == 0) rates.size else rates[i / 4]) shr (8 * (i % 4))).toByte()
                rates != null && request == 12 -> rate = rates[index]
                request == 14 && index == 0 -> data[0] = 4
                request == 19 -> lna = index
                request == 20 -> vga = index
            }
            return data.size
        }
        assertEquals("only ever writes to the device", 0x40, requestType)
        log += "W %d %04x %04x %s".format(request, value, index, data.joinToString("") { "%02x".format(it) })
        when (request) { 6 -> rate = le(0).toInt(); 16 -> lo = le(0) * 1_000_000 + le(4); 13 -> lo = le(0) }
        return data.size
    }
    @Volatile private var running = false
    var airspy = false; var blocks = 40; var strength: () -> Double = { 1.0 }
    override fun stream(onData: (ByteArray, Int) -> Unit) {
        running = true
        val b = ByteArray(32_768); var t = 0L
        repeat(blocks) {
            if (!running) return
            for (k in 0 until b.size / 2) {
                if (airspy) {
                    // High-side mixing: what's above the tuned frequency comes out below the middle of the band.
                    var v = 0.0
                    for ((hz, a) in air) v += a * cos(2 * PI * ((rate / 2.0 - (hz - lo)) * t / (2.0 * rate)))
                    val s = (2048 + 2047 * v).roundToInt().coerceIn(0, 4095); b[2 * k] = s.toByte(); b[2 * k + 1] = (s shr 8).toByte()
                } else {
                    var i = 0.05; var q = 0.05         // the spike at the tuned frequency
                    for ((hz, a) in air) { val w = 2 * PI * ((hz - lo).toDouble() * t / rate); i += a * strength() * cos(w); q += a * strength() * sin(w) }
                    b[2 * k] = (127 * i).roundToInt().coerceIn(-128, 127).toByte(); b[2 * k + 1] = (127 * q).roundToInt().coerceIn(-128, 127).toByte()
                }
                t++
            }
            onData(b, b.size)
        }
    }
    override fun stopStream() { running = false }
    override fun close() {}
}

class OtherDriversTest {
    /** The steps in a recording made by building the maker's own C library against a stand-in for libusb. */
    private fun steps(file: String) = mutableListOf<Pair<String, MutableList<String>>>().also { l ->
        javaClass.getResource(file)!!.readText().lines().filter { it.isNotBlank() }.forEach { if (it.startsWith("# ")) l += it.drop(2) to mutableListOf() else l.last().second += it }
    }

    @Test fun hackrfSendsWhatLibhackrfSends() {
        val usb = FakeRadio(null); lateinit var d: HackRf; var n = 0
        for ((step, expected) in steps("/hackrf/hackrf.txt")) {
            usb.log.clear(); val v = step.substringAfter(' ', "").toLongOrNull() ?: 0
            when (step.substringBefore(' ')) {
                "hackrf_board_id_read(d,&b)" -> { d = HackRf(usb); usb.log.remove("W 17 0000 0000 ") }
                "set_sample_rate" -> d.hardwareRate(v.toInt())
                "set_freq" -> d.tuneTo(v)
                "amp_off" -> { HackRf(usb); usb.log.removeAll { it.startsWith("R 14") } }
                "set_lna" -> d.setStage(HackRf.LNA, v.toInt())
                "set_vga" -> d.setStage(HackRf.VGA, v.toInt())
                "bias" -> d.setBiasTee(v == 1L)
                "start" -> d.mode(true)
                "stop" -> d.mode(false)
                else -> error("Unknown step $step")
            }
            assertEquals(step, expected.joinToString("\n"), usb.log.joinToString("\n")); n++
        }
        assertTrue(n > 50)
    }

    @Test fun airspySendsWhatLibairspySends() {
        for ((file, rates) in listOf("r2" to listOf(10_000_000, 2_500_000), "mini" to listOf(6_000_000, 3_000_000), "old" to null)) {
            val usb = FakeRadio(rates); lateinit var d: Airspy; var n = 0
            for ((step, expected) in steps("/airspy/$file.txt")) {
                usb.log.clear(); val v = step.substringAfter(' ', "").toLongOrNull() ?: 0
                when (step.substringBefore(' ')) {
                    "airspy_open(&d)" -> d = Airspy(usb)
                    "set_samplerate" -> d.hardwareRate(d.offered.indexOf(v.toInt()))
                    "set_freq" -> d.tuneTo(v)
                    "set_linearity_gain" -> d.setGain(v.toInt() * 10)
                    "auto" -> d.setGain(null)
                    "bias" -> d.setBiasTee(v == 1L)
                    "start" -> d.run { _, _ -> }
                    "stop" -> d.mode(false)
                    else -> error("Unknown step $step")
                }
                assertEquals("$file: $step", expected.joinToString("\n"), usb.log.joinToString("\n")); n++
            }
            assertTrue(n > 30)
        }
    }

    /** Strength in dB of what [d] delivers at [offset] Hz from the middle. */
    private fun levels(d: SdrSource, rate: Int, offsets: List<Int>): List<Double> {
        val all = ArrayList<Float>()
        d.run { iq, n -> for (i in 0 until n) all += iq[i] }
        val x = all.toFloatArray(); val from = 2 * (x.size / 8); val n = minOf((x.size - from) / 2, 20_000)
        assertTrue("got ${x.size}", n > 1_000)
        return offsets.map { f ->
            var a = 0.0; var b = 0.0; var ws = 0.0
            for (k in 0 until n) { val w = 0.5 - 0.5 * cos(2 * PI * k / n); val p = -2 * PI * f * k / rate; val i = x[from + 2 * k]; val q = x[from + 2 * k + 1]
                a += w * (i * cos(p) - q * sin(p)); b += w * (i * sin(p) + q * cos(p)); ws += w }
            20 * log10(hypot(a, b) / ws + 1e-9)
        }
    }

    @Test fun signalsComeOutWhereTheyBelong() {
        // A signal above the middle, a weaker one below it, and one outside the band that must not fold into it.
        for (rate in listOf(240_000, 960_000, 1_920_000, 2_000_000, 2_400_000)) for ((name, make) in listOf<Pair<String, (FakeRadio) -> SdrSource>>("hackrf" to { HackRf(it) }, "r2" to { Airspy(it) }, "mini" to { Airspy(it) })) {
            if (name == "r2" && rate == 2_400_000) continue
            val c = 162_400_000L; val up = rate / 5; val down = -rate / 10; val outside = (rate * 0.75).toInt()
            val usb = FakeRadio(when (name) { "r2" -> listOf(10_000_000, 2_500_000); "mini" -> listOf(6_000_000, 3_000_000); else -> null }, listOf(c + up to 0.3, c + down to 0.1, c + outside to 0.3))
            usb.airspy = name != "hackrf"; usb.blocks = if (rate == 240_000) 24 else 12
            val d = make(usb); assertEquals(rate, d.setSampleRate(rate)); d.setFrequency(c)
            val (a, b, mirror, fold, mid) = levels(d, rate, listOf(up, down, -up, outside - rate, 0))
            val what = "$name at $rate: $a $b mirror $mirror fold $fold middle $mid"
            assertEquals(what, -10.5, a, 1.0); assertEquals(what, -20.0, b, 1.0)
            assertTrue(what, mirror < -55); assertTrue(what, fold < -50); assertTrue("$what (no spike in the middle)", mid < -55)
        }
    }

    @Test fun hackrfTunesAboveTheBandWhenThereIsNoRoomBelow() {
        val c = 1_010_000L; val usb = FakeRadio(null, listOf(c + 50_000 to 0.3))
        val d = HackRf(usb); d.setSampleRate(960_000); d.setFrequency(c)
        assertEquals(1_970_000L, usb.lo)
        val (a, mirror) = levels(d, 960_000, listOf(50_000, -50_000))
        assertEquals(-10.5, a, 1.0); assertTrue(mirror < -55)
    }

    @Test fun hackrfTurnsItselfDownWhenOverloadedAndUpWhenQuiet() {
        for ((loud, name) in listOf(3.0 to "loud", 0.02 to "quiet")) {
            val usb = FakeRadio(null, listOf(100_100_000L to 1.0)); usb.strength = { loud }; usb.blocks = 400
            val d = HackRf(usb); d.setSampleRate(240_000); d.setFrequency(100_000_000); d.setGain(null)
            val before = usb.lna + usb.vga
            d.run { _, _ -> }
            if (name == "loud") assertTrue(usb.lna + usb.vga < before) else assertTrue(usb.lna + usb.vga > before)
            d.setGain(400); val set = usb.lna + usb.vga; assertEquals(40, set)
            d.run { _, _ -> }; assertEquals("gain set by hand stays", set, usb.lna + usb.vga)
        }
    }

    @Test fun gainAndCorrection() {
        val usb = FakeRadio(null); val d = HackRf(usb); d.setSampleRate(960_000)
        d.info.gains.forEach { d.setGain(it); assertEquals(it / 10, usb.lna + usb.vga); assertTrue(usb.lna % 8 == 0 && usb.lna <= 40 && usb.vga % 2 == 0 && usb.vga <= 62) }
        d.setGain(297); assertEquals("nearest step", 32, usb.lna + usb.vga)
        d.setPpm(10); d.setFrequency(1_000_960_000); assertEquals(999_990_000L, usb.lo)
        assertTrue("the amplifier stays off", usb.log.none { it.startsWith("W 17 0001") }); assertTrue("never transmits", usb.log.none { it.startsWith("W 1 0002") })
    }

    @Test fun findsTheRightDriver() {
        assertEquals(SdrKind.RTL, SdrKind.of(0x0bda, 0x2838, null)); assertEquals(SdrKind.HACKRF, SdrKind.of(0x1d50, 0x6089, "HackRF One")); assertEquals(SdrKind.AIRSPY, SdrKind.of(0x1d50, 0x60a1, "AIRSPY"))
        assertEquals(SdrKind.PORTAPACK, SdrKind.of(0x1d50, 0x6018, "PortaPack Mayhem")); assertEquals("a debugging probe", null, SdrKind.of(0x1d50, 0x6018, "Black Magic Probe")); assertEquals(null, SdrKind.of(0x1d50, 0x6018, null))
        assertThrows(IOException::class.java) { SdrKind.HACKRF.open(FakeRadio(null, answers = false)) }
        assertThrows(IOException::class.java) { SdrKind.AIRSPY.open(FakeRadio(null, answers = false)) }
        assertEquals("Airspy R2", Airspy(FakeRadio(listOf(10_000_000, 2_500_000))).info.name); assertEquals("Airspy Mini", Airspy(FakeRadio(listOf(6_000_000, 3_000_000))).info.name)
    }

    @Test fun resamplingKeepsUp() {
        val r = Resampler(5_000_000, 960_000); val x = FloatArray(32_768) { sin(it * 0.1f) }
        repeat(100) { r.process(x, x.size) }
        val t = System.nanoTime(); var n = 0L; repeat(300) { n += r.process(x, x.size) }
        val s = (System.nanoTime() - t) / 1e9; val signal = 300 * x.size / 2 / 5e6
        println("resampler: %.1f times faster than needed".format(signal / s))
        assertTrue(abs(n / 2 / (300.0 * x.size / 2) - 0.192) < 1e-4)
    }
}
