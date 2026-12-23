// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
// The USB requests and gain tables follow libairspy's airspy.c (BSD-3-Clause):
// Copyright (c) 2013 Michael Ossmann, Copyright (c) 2012 Jared Boone, Copyright (c) 2014 Youssef Touil,
// Copyright (c) 2014 Benjamin Vernoux, Copyright (c) 2015 Ian Gilmour.
package org.highbridge.sdr

import java.io.IOException

/**
 * Airspy R2 and Airspy Mini. They send 12-bit samples of the tuner's output as it is, twice as many as the rate they're
 * named by, with the wanted band in the middle and upside down. That's put right here, along with the rate.
 */
class Airspy(private val usb: UsbLink) : SdrSource {
    override val info: SdrInfo
    /** The rates its firmware offers, in the order it numbers them. */
    internal val offered: List<Int>
    private var ppm = 0
    private var hz = 0L
    private var chosen = -1
    @Volatile private var resampler = Resampler(5_000_000, 240_000, 2f)

    init {
        offered = readRates()
        // Whole 16-bit samples: more to carry over USB than packed ones, but less work for the phone.
        ask(PACKING, 0)
        val rates = listOf(240_000, 960_000, 1_920_000, 2_400_000).filter { r -> offered.any { it in need(r)..MOST } }
        if (rates.isEmpty()) throw IOException("This receiver only offers sample rates that are too fast for a phone.")
        info = SdrInfo(if (3_000_000 in offered) "Airspy Mini" else "Airspy R2", 24_000_000L..1_750_000_000L, rates, List(STEPS) { it * 10 }, biasTee = true, gainSteps = true)
    }

    private fun readRates(): List<Int> {
        val n = ByteArray(4)
        val count = if (usb.control(IN, 0, 0, n, RATES) < 1) 0 else le(n, 0)
        val b = ByteArray(4 * count.coerceIn(0, 32))
        if (b.isEmpty() || usb.control(IN, 0, b.size / 4, b, RATES) < b.size) return listOf(10_000_000, 2_500_000)       // firmware from before it could be asked
        return List(b.size / 4) { le(b, 4 * it) }
    }
    private fun le(b: ByteArray, at: Int) = (0..3).sumOf { (b[at + it].toInt() and 0xFF) shl (8 * it) }

    /** Most settings are sent as a question, which the Airspy answers when it has made the change. */
    private fun ask(request: Int, index: Int) { if (usb.control(IN, 0, index, ByteArray(1), request) < 1) throw IOException("The dongle isn't answering. Unplug it, plug it back in and try again.") }
    private fun order(request: Int, value: Int, index: Int, data: ByteArray = ByteArray(0)) {
        if (usb.control(OUT, value, index, data, request) < data.size) throw IOException("The dongle stopped answering.")
    }

    @Synchronized override fun setSampleRate(hz: Int): Int {
        // The slowest that covers it, as every extra sample costs battery.
        val r = offered.filter { it >= need(hz) }.minOrNull() ?: throw IOException("The dongle can't sample at $hz.")
        hardwareRate(offered.indexOf(r))
        resampler = Resampler(2 * r, hz, 2f)
        return hz
    }
    internal fun hardwareRate(index: Int) { if (index != chosen) { ask(SAMPLE_RATE, index); chosen = index } }

    @Synchronized override fun setFrequency(hz: Long) { this.hz = hz; tuneTo((hz * (1 - ppm / 1e6)).toLong()) }
    internal fun tuneTo(hz: Long) = order(FREQUENCY, 0, 0, ByteArray(4) { (hz shr (8 * it)).toByte() })
    @Synchronized override fun setPpm(ppm: Int) { if (this.ppm != ppm) { this.ppm = ppm; if (hz != 0L) setFrequency(hz) } }

    @Synchronized override fun setGain(tenthsDb: Int?) {
        if (tenthsDb == null) { ask(LNA_AGC, 1); ask(MIXER_AGC, 1); ask(VGA, 10); return }
        val i = STEPS - 1 - ((tenthsDb + 5) / 10).coerceIn(0, STEPS - 1)
        ask(MIXER_AGC, 0); ask(LNA_AGC, 0)
        ask(VGA, VGA_STEPS[i]); ask(MIXER, MIXER_STEPS[i]); ask(LNA, LNA_STEPS[i])
    }
    /** The antenna supply is switched by pin 13 of the chip's port 1. */
    @Synchronized override fun setBiasTee(on: Boolean) = order(GPIO, if (on) 1 else 0, (1 shl 5) or 13)
    internal fun mode(receive: Boolean) = order(MODE, if (receive) 1 else 0, 0)

    override fun run(onSamples: (FloatArray, Int) -> Unit) {
        mode(false); mode(true)
        var f = FloatArray(0); var turn = 0
        usb.stream { b, len ->
            val r = resampler; val n = len and 1.inv()
            if (f.size < n) f = FloatArray(n)
            // Turning each sample a quarter further moves the band to the middle and the right way up. As the samples are
            // plain numbers, half of every result is zero; the resampler's gain of two makes up for it.
            var t = turn; var j = 0
            while (j < n) {
                val v = (((b[j].toInt() and 0xFF) or (b[j + 1].toInt() shl 8)) - 2048) * SCALE
                when (t) {
                    0 -> { f[j] = v; f[j + 1] = 0f }
                    1 -> { f[j] = 0f; f[j + 1] = v }
                    2 -> { f[j] = -v; f[j + 1] = 0f }
                    else -> { f[j] = 0f; f[j + 1] = -v }
                }
                t = (t + 1) and 3; j += 2
            }
            turn = t
            val out = r.process(f, n)
            if (out > 0) onSamples(r.out, out)
        }
    }
    override fun stop() = usb.stopStream()
    override fun close() { runCatching { mode(false) }; runCatching { setBiasTee(false) }; usb.close() }

    private companion object {
        const val OUT = 0x40; const val IN = 0xC0
        const val MODE = 1; const val SAMPLE_RATE = 12; const val FREQUENCY = 13; const val LNA = 14; const val MIXER = 15; const val VGA = 16
        const val LNA_AGC = 17; const val MIXER_AGC = 18; const val GPIO = 21; const val RATES = 25; const val PACKING = 26
        const val SCALE = 1f / 2048
        /** Faster than this is more than a phone's USB port and processor can be counted on for. */
        const val MOST = 6_000_000
        /** The receiver's rate has to be a little more than what's kept. */
        fun need(hz: Int) = (hz * 1.04).toInt()
        const val STEPS = 22
        // Airspy's own "linearity" settings, strongest first: they keep strong signals from drowning weak ones.
        val VGA_STEPS = intArrayOf(13, 12, 11, 11, 11, 11, 11, 10, 10, 10, 10, 10, 10, 10, 10, 10, 9, 8, 7, 6, 5, 4)
        val MIXER_STEPS = intArrayOf(12, 12, 11, 9, 8, 7, 6, 6, 5, 0, 0, 1, 0, 0, 2, 2, 1, 1, 1, 1, 0, 0)
        val LNA_STEPS = intArrayOf(14, 14, 14, 13, 12, 10, 9, 9, 8, 9, 8, 6, 5, 3, 1, 0, 0, 0, 0, 0, 0, 0)
    }
}
