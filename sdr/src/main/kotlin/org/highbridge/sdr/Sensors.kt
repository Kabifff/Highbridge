// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.sdr

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2

/** One reading from a wireless sensor nearby. Values the sensor doesn't have are null. */
data class SensorReading(
    val model: String, val id: Int, val channel: String? = null, val tempC: Double? = null, val humidity: Int? = null, val batteryOk: Boolean? = null,
    val windMs: Double? = null, val gustMs: Double? = null, val windDirDeg: Int? = null, val rainMm: Double? = null, val at: Long = 0,
) { val key get() = "$model/$id/${channel ?: ""}" }

/**
 * Weather sensors on 433.92, 868 and 915 MHz. Message formats are from the rtl_433 project's descriptions (GPL-2.0-or-later);
 * formats with a checksum are reported at once, the one without (Nexus) only when the sensor repeats itself word for word.
 */
class SensorDecoder(private val rate: Int, private val onReading: (SensorReading) -> Unit) {
    private val us = 1e6 / rate
    private val smooth = maxOf(1, rate * 16 / 1_000_000)
    private val powers = FloatArray(smooth); private var pw = 0; private var sum = 0.0
    private var noise = 0.0; private var warm = 0
    private var high = 0.0
    private var on = false; private var run = 0L
    private val pulses = ArrayList<IntArray>()                          // each: length on, length off, in microseconds
    private val maxBurst = rate / 8
    private val burst = FloatArray(2 * maxBurst); private var burstLen = 0

    fun feed(iq: FloatArray, len: Int) {
        for (k in 0 until len step 2) {
            val i = iq[k]; val q = iq[k + 1]
            val p = i * i + q * q
            sum += p - powers[pw]; powers[pw] = p; if (++pw == smooth) pw = 0
            val a = sum.coerceAtLeast(0.0) / smooth
            if (warm < rate / 50) { warm++; noise += (a - noise) / warm.coerceAtLeast(1); continue }
            run++
            if (!on) {
                if (a > noise * 10 + 1e-9 && a > high * 0.25) {
                    if (pulses.isNotEmpty()) pulses.last()[1] = (run * us).toInt()
                    on = true; run = 0; high = maxOf(high * 0.5, a); burstLen = 0
                } else {
                    noise += (a - noise) * 0.0005
                    if (pulses.isNotEmpty() && run * us > 6_000) finish()
                }
            } else {
                if (a > high) high += (a - high) * 0.1
                if (burstLen < maxBurst) { burst[2 * burstLen] = i; burst[2 * burstLen + 1] = q; burstLen++ }
                if (a < high * 0.25) {
                    val length = (run * us).toInt()
                    pulses += intArrayOf(length, 0)
                    if (length > 5_000) fsk(burst, burstLen)
                    on = false; run = 0
                    if (pulses.size > 2_000) finish()
                } else if (run > maxBurst) {                            // a steady carrier isn't a message: call it the new background
                    on = false; run = 0; noise = a; high = 0.0; pulses.clear()
                }
            }
        }
    }

    private fun finish() {
        pulses.last()[1] = 1_000_000
        if (pulses.size >= 20) { nexus(); pwm(620, 220, 408, 56, ::acuriteTower); pwm(833, 208, 417, 40, ::lacrosse) }
        pulses.clear(); high = 0.0
        lastKey = null
    }
    private var lastKey: String? = null
    /** Sensors repeat each message several times in one go; report it once. */
    private fun emit(r: SensorReading) { if (r.toString() != lastKey) { lastKey = r.toString(); onReading(r) } }

    private fun near(v: Int, target: Int) = abs(v - target) < target * 0.3
    private fun bytes(bits: List<Boolean>): IntArray = IntArray(bits.size / 8) { b -> (0 until 8).fold(0) { a, i -> (a shl 1) or (if (bits[8 * b + i]) 1 else 0) } }

    /** Bits told apart by the length of the pulse, after longer pulses that mark the start. */
    private fun pwm(sync: Int, short: Int, long: Int, bits: Int, take: (IntArray) -> Unit) {
        var row: MutableList<Boolean>? = null
        for ((on, _) in pulses.map { it[0] to it[1] }) {
            when {
                abs(on - sync) < sync * 0.17 -> row = mutableListOf()
                row != null && (near(on, short) || near(on, long)) -> { row.add(abs(on - long) < abs(on - short)); if (row.size == bits) { take(bytes(row)); row = null } }
                else -> row = null
            }
        }
    }

    private fun acuriteTower(b: IntArray) {
        if (b.take(6).sum() and 0xFF != b[6] || (2..5).any { Integer.bitCount(b[it]) % 2 != 0 } || b[2] and 0x3F != 4) return
        val ch = when (b[0] shr 6) { 0 -> "C"; 2 -> "B"; 3 -> "A"; else -> return }
        val t = ((((b[4] and 0x7F) shl 7) or (b[5] and 0x7F)) - 1000) / 10.0
        if (t !in -40.0..70.0) return
        emit(SensorReading("Acurite Tower", ((b[0] and 0x3F) shl 8) or b[1], ch, t, (b[3] and 0x7F).takeIf { it <= 100 }, b[2] and 0x40 != 0))
    }

    private fun lacrosse(b: IntArray) {
        var sum = 0; var key = 0xF4                                     // a reflected digest: last byte and lowest bit first
        for (k in 3 downTo 0) for (i in 0 until 8) { if ((b[k] shr i) and 1 != 0) sum = sum xor key; key = if (key and 0x80 != 0) ((key shl 1) xor 0x31) and 0xFF else (key shl 1) and 0xFF }
        if (sum != b[4]) return
        val t = (((b[1] and 0x0F) shl 8) or b[2]) / 10.0 - 50
        if (t !in -40.0..70.0 || b[3] > 100) return
        emit(SensorReading("LaCrosse TX141TH", b[0], "${(b[1] shr 4) and 3}", t, b[3], b[1] and 0x80 == 0))
    }

    /** Nexus and its many rebrands: bits told apart by the gap after each pulse. No checksum, so three equal copies are needed. */
    private fun nexus() {
        val rows = mutableListOf<List<Boolean>>(); var row = mutableListOf<Boolean>()
        for ((on, off) in pulses.map { it[0] to it[1] }) {
            if (!near(on, 500)) { row = mutableListOf(); continue }
            when { near(off, 1_000) -> row.add(false); near(off, 2_000) -> row.add(true); else -> { rows += row; row = mutableListOf() } }
        }
        val best = rows.filter { it.size == 36 }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.takeIf { it.value >= 3 }?.key ?: return
        fun u(at: Int, n: Int) = (at until at + n).fold(0) { a, i -> (a shl 1) or (if (best[i]) 1 else 0) }
        val hum = u(28, 8); val t = ((u(12, 12) shl 20) shr 20) / 10.0; val ch = u(10, 2)
        if (u(24, 4) != 15 || ch == 3 || t !in -40.0..70.0 || hum > 100 || (u(0, 8) == 0 && u(12, 12) == 0)) return
        emit(SensorReading("Nexus-TH", u(0, 8), "${ch + 1}", t, hum.takeIf { it > 0 }, best[8]))
    }

    /** Ambient Weather, Ecowitt, Fine Offset and Misol: two tones, about 57 microseconds a bit, sync word 2D D4. */
    private fun fsk(x: FloatArray, n: Int) {
        if (n < rate / 250) return
        val turn = FloatArray(n - 1) { k -> val a = 2 * k; atan2(x[a + 3] * x[a] - x[a + 2] * x[a + 1], x[a + 2] * x[a] + x[a + 3] * x[a + 1]) }
        val w = maxOf(1, (rate * 24e-6).toInt())
        if (turn.size <= w * 4) return
        val f = FloatArray(turn.size - w); var s = 0.0
        for (k in 0 until w) s += turn[k]
        for (k in f.indices) { f[k] = (s / w).toFloat(); s += turn[k + w] - turn[k] }
        val sorted = f.copyOfRange(f.size / 20, f.size * 19 / 20).also { it.sort() }
        val lo = sorted[sorted.size / 8]; val hi = sorted[sorted.size * 7 / 8]
        if ((hi - lo) * rate / (2 * PI) < 15_000) return                // one tone only: not this kind of signal
        val mid = (lo + hi) / 2
        // Two families, 56 and 58 microseconds a bit: close, but long runs of zeros need the right one.
        for (bitUs in doubleArrayOf(56.0, 58.0)) for (inverted in booleanArrayOf(false, true)) {
            val bits = ArrayList<Boolean>(); val clock = BitClock(rate * bitUs / 1e6, 0.3)
            for (v in f) clock.sample((v > mid) != inverted, bits::add)
            var reg = 0
            for (i in bits.indices) {
                reg = (reg shl 1) or (if (bits[i]) 1 else 0)
                if (reg and 0xFFFFFF == 0xAA2DD4) { if (fineOffset(bytes(bits.subList(i + 1, bits.size)))) return; break }
            }
        }
    }

    private fun crc8(b: IntArray, n: Int): Int { var c = 0; for (i in 0 until n) { c = c xor b[i]; repeat(8) { c = if (c and 0x80 != 0) ((c shl 1) xor 0x31) and 0xFF else (c shl 1) and 0xFF } }; return c }

    private fun fineOffset(b: IntArray): Boolean {
        if (b.size < 7) return false
        when (b[0]) {
            0x30, 0x37 -> {
                if (crc8(b, 6) != 0 || b.take(6).sum() and 0xFF != b[6]) return false
                emit(SensorReading("Ambient Weather WH31", b[1], "${((b[2] shr 4) and 7) + 1}", ((((b[2] and 3) shl 8) or b[3]) - 400) / 10.0, b[4].takeIf { it <= 100 }, b[2] and 4 == 0))
            }
            0x24 -> {
                if (b.size < 17 || crc8(b, 16) != 0 || b.take(16).sum() and 0xFF != b[16]) return false
                val temp = ((b[3] and 7) shl 8) or b[4]; val dir = b[2] or ((b[3] and 0x80) shl 1); val wind = b[6] or ((b[3] and 0x10) shl 4)
                emit(SensorReading("Weather station WH65", b[1], null, if (temp == 0x7FF) null else (temp - 400) / 10.0, b[5].takeIf { it <= 100 }, b[3] and 8 == 0,
                    if (wind == 0x1FF) null else wind / 8.0 * 0.51, if (b[7] == 0xFF) null else b[7] * 0.51, dir.takeIf { it < 360 }, ((b[8] shl 8) or b[9]) * 0.254))
            }
            else -> return false
        }
        return true
    }

    companion object { val FREQUENCIES = listOf(433_920_000L, 915_000_000L, 868_300_000L) }
}
