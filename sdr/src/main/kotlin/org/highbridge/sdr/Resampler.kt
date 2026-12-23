// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.sdr

import kotlin.math.max

/**
 * Brings a receiver's own sample rate down to one the decoders use, for any two whole-number rates (2.5 MHz to
 * 960 kHz is 48 out for every 125 in). It also filters off what would otherwise fold into the band.
 */
class Resampler(val from: Int, val to: Int, gain: Float = 1f) {
    private val up: Int; private val down: Int
    private val taps: Int
    /** One set of filter taps for each position an output sample can have between two input samples. */
    private val bank: Array<FloatArray>
    private var buf = FloatArray(0)
    private var have: Int
    private var phase = 0
    var out = FloatArray(0); private set

    init {
        require(to in 1..from)
        val g = gcd(from, to); up = to / g; down = from / g
        // Flat over the middle 84% of the band kept, like the RTL-SDR's own filter.
        val fine = from.toDouble() * up
        val h = Filters.lowPass(0.5 * to / fine, 0.16 * to / fine, Int.MAX_VALUE - 1)
        taps = (h.size + up - 1) / up
        bank = Array(up) { p -> FloatArray(taps) { j -> (h.getOrElse(p + (taps - 1 - j) * up) { 0f }) * up * gain } }
        have = 2 * (taps - 1)
    }
    private fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)

    /** Takes [len] floats of I and Q and returns how many floats are now in [out]. */
    fun process(x: FloatArray, len: Int): Int {
        if (buf.size < have + len) buf = buf.copyOf(max(have + len, 2 * taps + len + 2 * down))
        System.arraycopy(x, 0, buf, have, len)
        val total = have + len
        val most = ((total / 2).toLong() * up / down).toInt() * 2 + 4
        if (out.size < most) out = FloatArray(most)
        val n = taps; val b = buf
        var p = 0; var o = 0; var ph = phase
        while (p + 2 * n <= total) {
            val h = bank[ph]
            var i = 0f; var q = 0f; var j = p
            for (k in 0 until n) { val t = h[k]; i += b[j] * t; q += b[j + 1] * t; j += 2 }
            out[o++] = i; out[o++] = q
            ph += down; p += 2 * (ph / up); ph %= up
        }
        phase = ph
        // The filter is much longer than one step, so p never passes what has arrived.
        have = total - p
        System.arraycopy(buf, p, buf, 0, have)
        return o
    }
}
