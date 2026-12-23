// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.sdr

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin

/** In-place radix-2 FFT. */
class Fft(val size: Int) {
    private val bits = Integer.numberOfTrailingZeros(size)
    private val c = FloatArray(size / 2) { cos(2 * PI * it / size).toFloat() }
    private val s = FloatArray(size / 2) { sin(2 * PI * it / size).toFloat() }
    init { require(size >= 2 && Integer.bitCount(size) == 1) }
    fun transform(re: FloatArray, im: FloatArray) {
        for (i in 0 until size) {
            val j = Integer.reverse(i) ushr (32 - bits)
            if (j > i) { val a = re[i]; re[i] = re[j]; re[j] = a; val b = im[i]; im[i] = im[j]; im[j] = b }
        }
        var half = 1
        while (half < size) {
            val step = size / (2 * half)
            var base = 0
            while (base < size) {
                var k = 0
                for (i in base until base + half) {
                    val j = i + half
                    val tr = re[j] * c[k] + im[j] * s[k]
                    val ti = im[j] * c[k] - re[j] * s[k]
                    re[j] = re[i] - tr; im[j] = im[i] - ti
                    re[i] += tr; im[i] += ti
                    k += step
                }
                base += 2 * half
            }
            half *= 2
        }
    }
}

/** Averages the power in each slice of the band. Rows come out lowest frequency first, in dB below full scale. */
class SpectrumMeter(val size: Int, private val ffts: Int) {
    private val fft = Fft(size)
    private val window = FloatArray(size) { i -> val x = 2 * PI * i / (size - 1); (0.35875 - 0.48829 * cos(x) + 0.14128 * cos(2 * x) - 0.01168 * cos(3 * x)).toFloat() }
    private val norm = window.sum().let { it * it }
    private val re = FloatArray(size); private val im = FloatArray(size); private val acc = FloatArray(size)
    private var fill = 0; private var done = 0
    /** Set to skip samples between rows, so a wide band doesn't cost a transform for every sample. */
    var skipBetweenRows = 0
    private var skip = 0

    fun reset() { fill = 0; done = 0; skip = 0; acc.fill(0f) }

    fun feed(iq: FloatArray, len: Int, onRow: (FloatArray) -> Unit) {
        var i = 0
        while (i < len) {
            if (skip > 0) { val n = minOf(skip, (len - i) / 2); skip -= n; i += 2 * n; if (i >= len) return }
            re[fill] = iq[i] * window[fill]; im[fill] = iq[i + 1] * window[fill]
            i += 2
            if (++fill < size) continue
            fill = 0
            fft.transform(re, im)
            for (k in 0 until size) acc[k] += re[k] * re[k] + im[k] * im[k]
            if (++done < ffts) continue
            done = 0
            onRow(FloatArray(size) { k -> val b = (k + size / 2) and (size - 1); 10f * log10(max(acc[b] / (ffts * norm), 1e-14f)) })
            acc.fill(0f)
            skip = skipBetweenRows
        }
    }
}

object Filters {
    /** Low-pass filter taps with unity gain, with [cutoff] and [transition] as fractions of the sample rate. */
    fun lowPass(cutoff: Double, transition: Double, maxTaps: Int = 511): FloatArray {
        val n = ((3.3 / transition).toInt() or 1).coerceIn(5, maxTaps or 1)
        val mid = n / 2
        val t = DoubleArray(n) { i ->
            val x = (i - mid).toDouble()
            val sinc = if (i == mid) 2 * cutoff else sin(2 * PI * cutoff * x) / (PI * x)
            sinc * (0.54 - 0.46 * cos(2 * PI * i / (n - 1)))
        }
        val sum = t.sum()
        return FloatArray(n) { (t[it] / sum).toFloat() }
    }
}

/** Filters complex samples, optionally keeping only every [factor]th one. */
class ComplexFir(private val taps: FloatArray, private val factor: Int = 1, shift: Double = 0.0) {
    // With a shift (fraction of the rate) the filter passes a band to one side of the center, as SSB needs.
    private val tr = FloatArray(taps.size) { (taps[it] * cos(2 * PI * shift * (it - taps.size / 2))).toFloat() }
    private val ti = if (shift == 0.0) null else FloatArray(taps.size) { (taps[it] * sin(2 * PI * shift * (it - taps.size / 2))).toFloat() }
    private var buf = FloatArray(0)
    private var have = 2 * (taps.size - 1)          // starts with silence as history
    var out = FloatArray(0); private set

    /** Filters [len] floats and returns how many floats are now in [out]. */
    fun process(x: FloatArray, len: Int): Int {
        if (buf.size < have + len) buf = buf.copyOf(max(have + len, 2 * (taps.size - 1) + len + 2 * factor))
        System.arraycopy(x, 0, buf, have, len)
        val total = have + len
        val n = taps.size
        if (out.size < len / factor + 4) out = FloatArray(len / factor + 4)
        var p = 0; var o = 0
        while (p + 2 * n <= total) {
            var a = 0f; var b = 0f; var j = p
            if (ti == null) for (k in 0 until n) { val h = tr[k]; a += buf[j] * h; b += buf[j + 1] * h; j += 2 }
            // The convolution reads the newest sample first, so conjugating the shift keeps its direction right.
            else for (k in 0 until n) { val i = buf[j]; val q = buf[j + 1]; val c = tr[k]; val s = -ti[k]; a += i * c - q * s; b += i * s + q * c; j += 2 }
            out[o++] = a; out[o++] = b
            p += 2 * factor
        }
        have = total - p
        System.arraycopy(buf, p, buf, 0, have)
        return o
    }
}

/** Filters real samples, optionally keeping only every [factor]th one. */
class RealFir(private val taps: FloatArray, private val factor: Int = 1) {
    private var buf = FloatArray(0)
    private var have = taps.size - 1
    var out = FloatArray(0); private set
    fun process(x: FloatArray, len: Int): Int {
        if (buf.size < have + len) buf = buf.copyOf(max(have + len, taps.size + len + factor))
        System.arraycopy(x, 0, buf, have, len)
        val total = have + len
        if (out.size < len / factor + 2) out = FloatArray(len / factor + 2)
        var p = 0; var o = 0
        while (p + taps.size <= total) {
            var a = 0f
            for (k in taps.indices) a += buf[p + k] * taps[k]
            out[o++] = a; p += factor
        }
        have = total - p
        System.arraycopy(buf, p, buf, 0, have)
        return o
    }
}

/** Moves a signal [hz] above the center down to the center. */
class Mixer(private val rate: Int) {
    private var c = 1.0; private var s = 0.0; private var stepC = 1.0; private var stepS = 0.0
    var out = FloatArray(0); private set
    var hz = 0.0
        set(v) { field = v; val w = -2 * PI * v / rate; stepC = cos(w); stepS = sin(w) }
    fun process(x: FloatArray, len: Int): FloatArray {
        if (hz == 0.0) return x
        if (out.size < len) out = FloatArray(len)
        for (i in 0 until len step 2) {
            val a = x[i]; val b = x[i + 1]
            out[i] = (a * c - b * s).toFloat(); out[i + 1] = (a * s + b * c).toFloat()
            val n = c * stepC - s * stepS; s = c * stepS + s * stepC; c = n
        }
        val m = 1.5 - 0.5 * (c * c + s * s); c *= m; s *= m       // keep the rotation from drifting in size
        return out
    }
}

/** FM: how fast the phase turns, scaled so [deviation] Hz gives 1. */
class Discriminator(rate: Int, deviation: Double) {
    private val gain = (rate / (2 * PI * deviation)).toFloat()
    private var pi = 0f; private var pq = 0f
    var out = FloatArray(0); private set
    fun process(x: FloatArray, len: Int): Int {
        val n = len / 2
        if (out.size < n) out = FloatArray(n)
        for (k in 0 until n) {
            val i = x[2 * k]; val q = x[2 * k + 1]
            out[k] = fastAtan2(q * pi - i * pq, i * pi + q * pq) * gain
            pi = i; pq = q
        }
        return n
    }
}

/** atan2 good to 0.0002 rad and several times faster: FM needs hundreds of thousands a second. */
internal fun fastAtan2(y: Float, x: Float): Float {
    val ax = abs(x); val ay = abs(y)
    val big = max(ax, ay)
    if (big == 0f) return 0f
    val a = minOf(ax, ay) / big
    val s = a * a
    var r = ((-0.0464964749f * s + 0.15931422f) * s - 0.327622764f) * s * a + a
    if (ay > ax) r = (PI / 2).toFloat() - r
    if (x < 0) r = PI.toFloat() - r
    return if (y < 0) -r else r
}

internal fun db(power: Float) = 10f * log10(max(power, 1e-14f))
