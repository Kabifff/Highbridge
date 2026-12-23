// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.sdr

import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Finds the middle of each bit from the moments the signal changes, following a sender whose clock runs a little off. */
internal class BitClock(private val samplesPerBit: Double, private val pull: Double = 0.25) {
    private var phase = 0.0
    private var last = false
    fun sample(level: Boolean, onBit: (Boolean) -> Unit) {
        // Changes belong at the edge between bits: lean the clock toward the nearest edge.
        if (level != last) { last = level; if (phase < 0.5) phase -= phase * pull else phase += (1 - phase) * pull }
        val before = phase
        phase += 1 / samplesPerBit
        if (before < 0.5 && phase >= 0.5) onBit(level)
        if (phase >= 1) phase -= 1.0
    }
}

/** Unwraps HDLC frames (used by both APRS and AIS): flags, stuffed zeros and the checksum. Bits go in after NRZI. */
internal class Hdlc(private val minBytes: Int, private val maxBytes: Int = 330, private val onFrame: (ByteArray) -> Unit) {
    private var ones = 0; private var cur = 0; private var count = 0; private var inFrame = false; private var lastLevel = false
    private val buf = ByteArrayOutputStream()
    /** Takes the raw line level and applies NRZI: no change means 1. */
    fun level(l: Boolean) { bit(l == lastLevel); lastLevel = l }
    fun bit(b: Boolean) {
        if (b) {
            ones++
            if (ones > 6) { inFrame = false; return }
            put(1); return
        }
        val n = ones; ones = 0
        when {
            n == 6 -> {                                 // 01111110: end of one frame, start of the next
                if (inFrame && count == 7 && buf.size() in minBytes..maxBytes) buf.toByteArray().let { if (crcOk(it)) onFrame(it.copyOf(it.size - 2)) }
                inFrame = true; buf.reset(); cur = 0; count = 0
            }
            n == 5 -> {}                                // a zero added by the sender
            else -> put(0)
        }
    }
    private fun put(b: Int) {
        if (!inFrame) return
        cur = cur or (b shl count)
        if (++count == 8) { buf.write(cur); cur = 0; count = 0; if (buf.size() > maxBytes) inFrame = false }
    }
    companion object {
        fun crc(data: ByteArray, len: Int = data.size): Int {
            var c = 0xFFFF
            for (i in 0 until len) { c = c xor (data[i].toInt() and 0xFF); repeat(8) { c = if (c and 1 != 0) (c ushr 1) xor 0x8408 else c ushr 1 } }
            return c xor 0xFFFF
        }
        private fun crcOk(f: ByteArray): Boolean = crc(f, f.size - 2) == ((f[f.size - 2].toInt() and 0xFF) or ((f[f.size - 1].toInt() and 0xFF) shl 8))
    }
}

/** How much of one tone is in the last [window] samples. */
private class Tone(hz: Double, rate: Int, private val window: Int, tableSize: Int) {
    private val c = FloatArray(tableSize) { cos(2 * PI * hz * it / rate).toFloat() }
    private val s = FloatArray(tableSize) { sin(2 * PI * hz * it / rate).toFloat() }
    private val hi = FloatArray(window); private val hq = FloatArray(window)
    private var i = 0.0; private var q = 0.0; private var p = 0; private var t = 0
    fun push(v: Float): Float {
        val a = v * c[t]; val b = v * s[t]
        i += a - hi[p]; q += b - hq[p]
        hi[p] = a; hq[p] = b
        if (++p == window) p = 0
        if (++t == c.size) t = 0
        return (i * i + q * q).toFloat()
    }
}

/** APRS packets (1200 baud AFSK, AX.25) out of 48 kHz FM sound. Gives each frame without its checksum. */
class AfskDecoder(private val onFrame: (ByteArray) -> Unit) {
    private val mark = Tone(1200.0, Receiver.AUDIO, 40, 240); private val space = Tone(2200.0, Receiver.AUDIO, 40, 240)
    // Radios differ in how much they weaken the higher tone, so several balances are tried side by side.
    private val slicers = floatArrayOf(0.25f, 0.6f, 1.4f, 3.5f, 9f).map { g -> Triple(g, BitClock(40.0), Hdlc(17) { emit(it) }) }
    private var now = 0L; private var lastAt = Long.MIN_VALUE / 2; private var last: ByteArray? = null
    fun feed(x: FloatArray, len: Int) {
        for (k in 0 until len) {
            now++
            val m = mark.push(x[k]); val s = space.push(x[k])
            for ((g, clock, hdlc) in slicers) clock.sample(m > s * g, hdlc::level)
        }
    }
    private fun emit(f: ByteArray) {
        if (now - lastAt < Receiver.AUDIO / 10 && f.contentEquals(last)) return     // the same packet from another slicer
        last = f; lastAt = now; onFrame(f)
    }
}

/** The digital header in front of US and Canadian weather radio alerts (SAME), out of 48 kHz FM sound. */
class SameDecoder(private val onAlert: (SameAlert) -> Unit) {
    private val mark = Tone(2083.3333, Receiver.AUDIO, 92, 2304); private val space = Tone(1562.5, Receiver.AUDIO, 92, 2304)
    private val clock = BitClock(Receiver.AUDIO / 520.8333, 0.15)
    private var shift = 0; private var synced = false; private var nbits = 0; private var quiet = 0
    private val text = StringBuilder()
    private val copies = mutableListOf<String>()
    private var sinceCopy = 0; private var reported = false

    fun feed(x: FloatArray, len: Int) {
        for (k in 0 until len) clock.sample(mark.push(x[k]) > space.push(x[k]), ::bit)
        if (copies.isNotEmpty()) {
            sinceCopy += len
            // Copies come about a second apart. When no more are coming, use what there is, then forget it.
            if (sinceCopy > 4 * Receiver.AUDIO) { if (!reported) settle(true); copies.clear(); reported = false }
        }
    }
    private fun bit(b: Boolean) {
        shift = (shift ushr 1) or (if (b) 1 shl 31 else 0)
        if (!synced) { if (shift == PREAMBLE) { synced = true; nbits = 0; text.clear() }; return }
        if (++nbits < 8) return
        nbits = 0
        val c = shift ushr 24
        if (c == 0xAB && text.isEmpty()) return
        if (c in 32..126 && text.length < 300) { text.append(c.toChar()); if (!complete(text)) return }
        synced = false
        if (text.startsWith("ZCZC") || text.length > 20) { copies += text.toString(); sinceCopy = 0; if (copies.size >= 2 && !reported) settle(false) }
    }
    private fun complete(t: CharSequence) = Regex("\\+\\d{4}-\\d{7}-.{8}-$").containsMatchIn(t) || t.toString() == "NNNN"
    private fun settle(last: Boolean) {
        val whole = copies.mapNotNull { SameAlert.parse(it) }
        val same = whole.groupBy { it.header }.maxByOrNull { it.value.size }
        val pick = when {
            same != null && same.value.size >= 2 -> same.value.first()
            copies.size >= 3 -> SameAlert.parse(vote(copies.takeLast(3))) ?: whole.firstOrNull()
            last -> whole.firstOrNull()
            else -> null
        } ?: return
        reported = true
        onAlert(pick)
    }
    private fun vote(c: List<String>): String = buildString {
        for (i in 0 until c.maxOf { it.length }) append(c.mapNotNull { it.getOrNull(i) }.groupingBy { it }.eachCount().maxByOrNull { it.value }!!.key)
    }
    private companion object { val PREAMBLE = 0xABABABAB.toInt() }
}
