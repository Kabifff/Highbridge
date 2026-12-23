// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
// The USB requests follow libhackrf's hackrf.c (BSD-3-Clause):
// Copyright (c) 2012-2026 Great Scott Gadgets, Copyright (c) 2012 Jared Boone, Copyright (c) 2013 Benjamin Vernoux.
package org.highbridge.sdr

import java.io.IOException
import kotlin.math.abs

/**
 * HackRF One, HackRF Pro and the PortaPack versions in HackRF mode. Receive only: nothing here can transmit.
 *
 * A HackRF hears itself as a spike at the exact frequency it's tuned to, and is happiest sampling fast. So it's tuned a
 * quarter of its sample rate to one side, with the wanted band moved back to the middle and slowed down in software.
 */
class HackRf(private val usb: UsbLink) : SdrSource {
    override val info: SdrInfo
    private var ppm = 0
    private var hz = 0L
    private var fast = 0
    /** How the samples coming in now have to be treated. Replaced as a whole, so the USB thread never sees half a change. */
    private class Shape(val resampler: Resampler, val above: Boolean)
    @Volatile private var shape = Shape(Resampler(2_400_000, 240_000), true)
    // The HackRF has no automatic gain of its own, so it's done here.
    @Volatile private var auto = true
    private var step = AUTO_START

    init {
        val b = ByteArray(1)
        if (usb.control(IN, 0, 0, b, BOARD_ID) < 1) throw IOException("The dongle isn't answering. Unplug it, plug it back in and try again.")
        val name = when (b[0].toInt()) { 1 -> "HackRF Jawbreaker"; 3 -> "rad1o"; 5 -> "HackRF Pro"; else -> "HackRF One" }
        info = SdrInfo(name, 1_000_000L..6_000_000_000L, listOf(240_000, 960_000, 1_920_000, 2_400_000), GAINS.map { it * 10 }, biasTee = true, biasVolts = 3.3f)
        // The front amplifier is easily damaged by strong signals, so it's always off.
        order(AMP, 0, 0)
    }

    private fun order(request: Int, value: Int, index: Int, data: ByteArray = ByteArray(0)) {
        if (usb.control(OUT, value, index, data, request) < data.size) throw IOException("The dongle stopped answering.")
    }
    private fun le(vararg v: Int) = ByteArray(v.size * 4) { (v[it / 4] ushr (8 * (it % 4))).toByte() }

    @Synchronized override fun setSampleRate(hz: Int): Int {
        // Four times faster is enough to keep the spike out of the band; below 2 MHz its converter isn't specified.
        val f = if (hz * 4 >= 2_000_000) hz * 4 else hz * 10
        hardwareRate(f)
        fast = f
        shape = Shape(Resampler(f, hz), shape.above)
        if (this.hz != 0L) setFrequency(this.hz)
        return hz
    }
    internal fun hardwareRate(f: Int) {
        order(SAMPLE_RATE, 0, 0, le(f, 1))
        val width = filterFor((f * 0.75).toInt())
        order(FILTER, width and 0xFFFF, width ushr 16)
    }

    @Synchronized override fun setFrequency(hz: Long) {
        this.hz = hz
        // Tuned below the wanted band, except at the bottom of its range where that isn't possible.
        val above = hz - fast / 4 >= 1_000_000
        shape = Shape(shape.resampler, above)
        tuneTo(((if (above) hz - fast / 4 else hz + fast / 4) * (1 - ppm / 1e6)).toLong())
    }
    internal fun tuneTo(hz: Long) = order(FREQUENCY, 0, 0, le((hz / 1_000_000).toInt(), (hz % 1_000_000).toInt()))

    @Synchronized override fun setPpm(ppm: Int) { if (this.ppm != ppm) { this.ppm = ppm; if (hz != 0L) setFrequency(hz) } }

    @Synchronized override fun setGain(tenthsDb: Int?) {
        auto = tenthsDb == null
        step = if (tenthsDb == null) AUTO_START else GAINS.indices.minBy { abs(GAINS[it] * 10 - tenthsDb) }
        gains(step)
    }
    private fun gains(step: Int) {
        // Shared between the first amplifier (steps of 8 dB, up to 40) and the last (steps of 2 dB, up to 62).
        val total = GAINS[step]; val first = minOf(40, (total + 8) / 16 * 8)
        setStage(LNA, first); setStage(VGA, minOf(62, total - first))
    }
    internal fun setStage(request: Int, db: Int) {
        val ok = ByteArray(1)
        if (usb.control(IN, 0, db, ok, request) != 1 || ok[0].toInt() == 0) throw IOException("The dongle stopped answering.")
    }
    @Synchronized private fun nudge(by: Int) {
        val to = (step + by).coerceIn(GAINS.indices)
        if (auto && to != step) { step = to; gains(to) }
    }

    @Synchronized override fun setBiasTee(on: Boolean) = order(ANTENNA, if (on) 1 else 0, 0)
    internal fun mode(receive: Boolean) = order(MODE, if (receive) 1 else 0, 0)

    override fun run(onSamples: (FloatArray, Int) -> Unit) {
        mode(true)
        var f = FloatArray(0); var turn = 0
        var seen = 0; var clipped = 0; var peak = 0
        usb.stream { b, len ->
            val s = shape; val n = len and 1.inv()
            if (f.size < n) f = FloatArray(n)
            // Moves the band by a quarter of the rate, which takes no multiplying: each sample is a quarter turn on from the last.
            val dir = if (s.above) 3 else 1
            var t = turn; var j = 0
            while (j < n) {
                val i = b[j].toInt(); val q = b[j + 1].toInt()
                val a = maxOf(abs(i), abs(q)); if (a > peak) peak = a; if (a >= 126) clipped++
                val x = i * SCALE; val y = q * SCALE
                when (t) {
                    0 -> { f[j] = x; f[j + 1] = y }
                    1 -> { f[j] = -y; f[j + 1] = x }
                    2 -> { f[j] = -x; f[j + 1] = -y }
                    else -> { f[j] = y; f[j + 1] = -x }
                }
                t = (t + dir) and 3; j += 2
            }
            turn = t; seen += n / 2
            if (seen > fast / 5) {
                // Down quickly when it overloads, up slowly when most of its range goes unused.
                if (auto) { if (clipped > seen / 1_000) nudge(-1) else if (peak < 40) nudge(1) }
                seen = 0; clipped = 0; peak = 0
            }
            val out = s.resampler.process(f, n)
            if (out > 0) onSamples(s.resampler.out, out)
        }
    }
    override fun stop() = usb.stopStream()
    override fun close() { runCatching { mode(false) }; runCatching { setBiasTee(false) }; usb.close() }

    internal companion object {
        private const val OUT = 0x40; private const val IN = 0xC0
        private const val MODE = 1; private const val SAMPLE_RATE = 6; private const val FILTER = 7; private const val BOARD_ID = 14
        private const val FREQUENCY = 16; private const val AMP = 17; private const val ANTENNA = 23
        const val LNA = 19; const val VGA = 20
        private const val SCALE = 1f / 128
        val GAINS = (0..96 step 8) + 102
        private const val AUTO_START = 5
        private val WIDTHS = intArrayOf(1_750_000, 2_500_000, 3_500_000, 5_000_000, 5_500_000, 6_000_000, 7_000_000, 8_000_000, 9_000_000,
            10_000_000, 12_000_000, 14_000_000, 15_000_000, 20_000_000, 24_000_000, 28_000_000)
        /** The widest filter that isn't wider than [hz]. */
        fun filterFor(hz: Int) = WIDTHS.lastOrNull { it <= hz } ?: WIDTHS[0]
    }
}
