// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.sdr

import java.io.File
import java.util.Random
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/** Makes radio signals for the tests. The same signals were checked against dump1090, multimon-ng and rtl_433 (see [dump]). */
internal object Signals {
    fun hex(s: String) = ByteArray(s.length / 2) { s.substring(2 * it, 2 * it + 2).toInt(16).toByte() }

    /** Shifts a signal by [offset] Hz and adds background noise, like a real receiver would hear it. */
    fun air(iq: FloatArray, rate: Int, offset: Double = 0.0, level: Double = 0.4, noise: Double = 0.02, seed: Long = 1): FloatArray {
        val r = Random(seed); val out = FloatArray(iq.size)
        for (k in 0 until iq.size / 2) {
            val a = 2 * PI * (offset * k / rate % 1.0); val c = cos(a); val s = sin(a)
            out[2 * k] = ((iq[2 * k] * c - iq[2 * k + 1] * s) * level + r.nextGaussian() * noise).toFloat()
            out[2 * k + 1] = ((iq[2 * k] * s + iq[2 * k + 1] * c) * level + r.nextGaussian() * noise).toFloat()
        }
        return out
    }
    fun silence(seconds: Double, rate: Int) = FloatArray(2 * (seconds * rate).toInt())
    fun join(vararg p: FloatArray): FloatArray { val o = FloatArray(p.sumOf { it.size }); var i = 0; for (x in p) { x.copyInto(o, i); i += x.size }; return o }

    /** FM: [audio] at 48 kHz, -1 to 1, onto a carrier at [rate] with [deviation] Hz. */
    fun fm(audio: FloatArray, rate: Int, deviation: Double): FloatArray {
        val up = rate / 48_000; val o = FloatArray(2 * audio.size * up); var ph = 0.0
        for (k in 0 until audio.size * up) {
            val i = k / up; val f = (k % up).toFloat() / up
            val v = audio[i] * (1 - f) + (if (i + 1 < audio.size) audio[i + 1] else 0f) * f
            ph += 2 * PI * deviation * v / rate
            o[2 * k] = cos(ph).toFloat(); o[2 * k + 1] = sin(ph).toFloat()
        }
        return o
    }
    fun tone(hz: Double, seconds: Double, amp: Double = 0.6) = FloatArray((seconds * 48_000).toInt()) { (amp * sin(2 * PI * hz * it / 48_000)).toFloat() }

    private fun fsk(bits: List<Boolean>, baud: Double, one: Double, zero: Double, amp: Double, spaceGain: Double = 1.0): FloatArray {
        val n = (bits.size * 48_000 / baud).toInt(); var ph = 0.0
        return FloatArray(n) { val b = bits[(it * baud / 48_000).toInt().coerceAtMost(bits.size - 1)]; ph += 2 * PI * (if (b) one else zero) / 48_000; (amp * (if (b) 1.0 else spaceGain) * sin(ph)).toFloat() }
    }

    /** Flags, stuffing, checksum and NRZI. Returns line levels. */
    fun hdlc(frame: ByteArray, preamble: List<Boolean> = emptyList(), flags: Int = 1): List<Boolean> {
        val crc = Hdlc.crc(frame); val all = frame + byteArrayOf(crc.toByte(), (crc shr 8).toByte())
        val flag = listOf(false, true, true, true, true, true, true, false)
        val bits = preamble.toMutableList(); repeat(flags) { bits += flag }
        var ones = 0
        for (b in all) for (i in 0 until 8) { val v = (b.toInt() shr i) and 1 == 1; bits += v; if (v) { if (++ones == 5) { bits += false; ones = 0 } } else ones = 0 }
        bits += flag; bits += flag
        var l = false
        return bits.map { if (!it) l = !l; l }
    }
    fun afsk(frame: ByteArray, spaceGain: Double = 1.0) = fsk(hdlc(frame, flags = 40), 1200.0, 1200.0, 2200.0, 0.6, spaceGain)

    fun same(header: String, copies: Int = 3): FloatArray {
        fun burst(s: String) = fsk((List(16) { 0xAB } + s.map { it.code }).flatMap { b -> (0 until 8).map { (b shr it) and 1 == 1 } }, 520.8333, 2083.3333, 1562.5, 0.6)
        return join(*(List(copies) { listOf(burst(header), FloatArray(48_000)) }.flatten() + listOf(burst("NNNN"), FloatArray(48_000))).toTypedArray())
    }

    /** AIS: 9600 baud with a Gaussian filter, 2.4 kHz deviation. */
    fun ais(message: ByteArray, rate: Int): FloatArray {
        val levels = hdlc(message, List(24) { it % 2 == 0 })
        val spb = rate / 9600.0; val n = (levels.size * spb).toInt()
        val sigma = 0.1325 / 0.4 * spb; val h = (2 * spb).toInt()
        val g = DoubleArray(2 * h + 1) { exp(-0.5 * ((it - h) / sigma).let { x -> x * x }) }; val sum = g.sum()
        val raw = DoubleArray(n) { if (levels[(it / spb).toInt().coerceAtMost(levels.size - 1)]) 1.0 else -1.0 }
        var ph = 0.0; val o = FloatArray(2 * n)
        for (k in 0 until n) {
            var v = 0.0; for (j in g.indices) v += g[j] * raw[(k + j - h).coerceIn(0, n - 1)]
            ph += 2 * PI * 2_400 * v / sum / rate; o[2 * k] = cos(ph).toFloat(); o[2 * k + 1] = sin(ph).toFloat()
        }
        return o
    }
    /** Bits of an AIS sentence as printed by receivers ("!AIVDM,…"), as they go over the air. */
    fun aisPayload(s: String): ByteArray {
        val bits = s.flatMap { c -> var v = c.code - 48; if (v > 40) v -= 8; (5 downTo 0).map { (v shr it) and 1 } }
        return ByteArray(bits.size / 8) { b -> (0 until 8).fold(0) { a, i -> (a shl 1) or bits[8 * b + i] }.toByte() }
    }

    /** One Mode S message at 2 million samples a second. */
    fun modeS(m: ByteArray): FloatArray {
        val on = BooleanArray(16 + 16 * m.size + 40)
        for (i in intArrayOf(0, 2, 7, 9)) on[i] = true
        for (b in 0 until m.size * 8) on[16 + 2 * b + (if ((m[b / 8].toInt() shr (7 - b % 8)) and 1 == 1) 0 else 1)] = true
        return FloatArray(2 * on.size) { if (it % 2 == 0 && on[it / 2]) 1f else 0f }
    }

    /** On-off keying: pairs of microseconds on and off. */
    fun ook(pulses: List<Pair<Int, Int>>, rate: Int): FloatArray {
        val on = ArrayList<Boolean>(); var t = 0.0
        for ((a, b) in pulses) { t += a * rate / 1e6; while (on.size < t) on += true; t += b * rate / 1e6; while (on.size < t) on += false }
        return FloatArray(2 * on.size) { if (it % 2 == 0 && on[it / 2]) 1f else 0f }
    }
    private fun bits(vararg b: Int, n: Int = b.size * 8) = (0 until n).map { (b[it / 8] shr (7 - it % 8)) and 1 == 1 }
    fun nexus(rate: Int): FloatArray = ook(List(12) { bits(0x5A, 0x90, 0xD7, 0xF3, 0x70, n = 36).map { 500 to (if (it) 2000 else 1000) } + (500 to 4000) }.flatten(), rate)   // id 90, channel 2, 21.5 C, 55 %
    fun acurite(rate: Int): FloatArray {
        fun p(v: Int) = v or (if (Integer.bitCount(v) % 2 == 1) 0x80 else 0)
        val t = 1000 + 123                                                                             // 12.3 C
        val b = intArrayOf(0xC0 or 0x12, 0x34, p(0x44), p(61), p(t shr 7), p(t and 0x7F), 0); b[6] = b.sum() and 0xFF
        return ook(List(3) { List(4) { 620 to 596 } + bits(*b).map { if (it) 408 to 204 else 220 to 392 } + (220 to 2192) }.flatten(), rate)
    }
    fun lacrosse(rate: Int): FloatArray {
        val b = intArrayOf(0x3C, 0x12, 0x1C, 47, 0)                                                    // channel 1, 540 -> 4.0 C, 47 %
        var sum = 0; var key = 0xF4
        for (k in 3 downTo 0) for (i in 0 until 8) { if ((b[k] shr i) and 1 != 0) sum = sum xor key; key = if (key and 0x80 != 0) ((key shl 1) xor 0x31) and 0xFF else (key shl 1) and 0xFF }
        b[4] = sum
        return ook(List(12) { List(4) { 833 to 833 } + bits(*b).map { if (it) 417 to 208 else 208 to 417 } }.flatten(), rate)
    }
    /** Two-tone sensors: [body] after the preamble and sync word. */
    fun fineOffset(body: String, rate: Int, bitUs: Double): FloatArray {
        val b = bits(*(hex("aaaaaaaaaaaa2dd4" + body).map { it.toInt() and 0xFF }.toIntArray()))
        var ph = 0.0; val n = (b.size * bitUs * rate / 1e6).toInt(); val o = FloatArray(2 * n)
        for (k in 0 until n) { ph += 2 * PI * (if (b[(k * 1e6 / rate / bitUs).toInt().coerceAtMost(b.size - 1)]) 35_000 else -35_000) / rate; o[2 * k] = cos(ph).toFloat(); o[2 * k + 1] = sin(ph).toFloat() }
        return o
    }

    /** Writes samples the way an RTL-SDR records them, for other programs to decode. */
    fun saveU8(f: File, iq: FloatArray) = f.writeBytes(ByteArray(iq.size) { (iq[it] * 127 + 127.5f).toInt().coerceIn(0, 255).toByte() })
    fun saveS16(f: File, a: FloatArray) = f.writeBytes(ByteArray(a.size * 2) { val v = (a[it / 2] * 30000).toInt(); (if (it % 2 == 0) v else v shr 8).toByte() })
}
