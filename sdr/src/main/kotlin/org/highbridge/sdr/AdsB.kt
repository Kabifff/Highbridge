// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.sdr

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sqrt

/** An aircraft heard on 1090 MHz. Fields stay null until a message carries them. */
data class Aircraft(
    val icao: Int, val callsign: String? = null, val lat: Double? = null, val lon: Double? = null, val altitudeFt: Int? = null, val onGround: Boolean = false,
    val speedKn: Int? = null, val trackDeg: Double? = null, val climbFpm: Int? = null, val squawk: String? = null, val category: Int? = null,
    val heardAt: Long = 0, val positionAt: Long = 0, val messages: Int = 0,
) {
    val hex get() = "%06X".format(icao)
    /** The squawk codes that mean trouble. */
    val emergency: String? get() = when (squawk) { "7500" -> "Hijack"; "7600" -> "Radio failure"; "7700" -> "Emergency"; else -> null }
}

/** Finds Mode S messages in samples at 2 million a second. */
class ModeSDecoder(private val onMessage: (ByteArray) -> Unit) {
    private var mag = FloatArray(0); private var have = 0
    private val work = FloatArray(2 * 112 + 2)

    fun feed(iq: FloatArray, len: Int) {
        val n = len / 2
        if (mag.size < have + n) mag = mag.copyOf(have + n)
        for (k in 0 until n) mag[have + k] = sqrt(iq[2 * k] * iq[2 * k] + iq[2 * k + 1] * iq[2 * k + 1])
        have += n
        val m = mag
        var j = 0
        val end = have - FULL
        while (j < end) {
            // Pulses at 0, 1, 3.5 and 4.5 microseconds with quiet between them.
            if (!(m[j] > m[j + 1] && m[j + 1] < m[j + 2] && m[j + 2] > m[j + 3] && m[j + 3] < m[j] && m[j + 4] < m[j] && m[j + 5] < m[j] &&
                    m[j + 6] < m[j] && m[j + 7] > m[j + 8] && m[j + 8] < m[j + 9] && m[j + 9] > m[j + 6])) { j++; continue }
            val high = (m[j] + m[j + 2] + m[j + 7] + m[j + 9]) / 6
            if (m[j + 4] >= high || m[j + 5] >= high || (11..14).any { m[j + it] >= high }) { j++; continue }
            val msg = read(m, j + 16) ?: run {
                // Samples that straddle a bit edge leak into the next one; lean against the previous bit and try again.
                m.copyInto(work, 0, j + 16, j + 16 + 224)
                for (k in 0 until 222 step 2) work[k + 2] *= if (work[k] > work[k + 1]) 1.25f else 0.8f
                read(work, 0)
            }
            if (msg != null) { onMessage(msg); j += 16 + msg.size * 16 } else j++
        }
        System.arraycopy(m, j, m, 0, have - j); have -= j
    }

    private fun read(m: FloatArray, at: Int): ByteArray? {
        val df = (0 until 5).fold(0) { a, i -> (a shl 1) or (if (m[at + 2 * i] > m[at + 2 * i + 1]) 1 else 0) }
        val bytes = when (df) { 17, 18, 20, 21, 16 -> 14; 0, 4, 5, 11 -> 7; else -> return null }
        val b = ByteArray(bytes)
        for (i in 0 until bytes * 8) if (m[at + 2 * i] > m[at + 2 * i + 1]) b[i / 8] = (b[i / 8].toInt() or (0x80 shr (i % 8))).toByte()
        if (df == 17 || df == 18) return if (ModeS.crc(b) == 0) b else ModeS.fixOneBit(b)
        // DF11's checksum may carry a small interrogator number; the rest carry the aircraft's address, checked by the tracker.
        return if (df == 11 && ModeS.crc(b) >= 80) null else b
    }
    private companion object { const val FULL = 16 + 224 + 2 }
}

object ModeS {
    private val TABLE = IntArray(256) { var c = it shl 16; repeat(8) { c = if (c and 0x800000 != 0) (c shl 1) xor 0xFFF409 else c shl 1 }; c and 0xFFFFFF }
    /** What's left after the checksum: 0 for an intact broadcast, the sender's address for a reply. */
    fun crc(b: ByteArray): Int {
        var c = 0
        for (i in 0 until b.size - 3) c = ((c shl 8) xor TABLE[((c shr 16) xor (b[i].toInt() and 0xFF)) and 0xFF]) and 0xFFFFFF
        return c xor ((b[b.size - 3].toInt() and 0xFF) shl 16) xor ((b[b.size - 2].toInt() and 0xFF) shl 8) xor (b[b.size - 1].toInt() and 0xFF)
    }
    private val SYNDROMES: Map<Int, Int> by lazy { (5 until 112).associateBy { i -> crc(ByteArray(14).also { it[i / 8] = (0x80 shr (i % 8)).toByte() }) } }
    fun fixOneBit(b: ByteArray): ByteArray? {
        val i = SYNDROMES[crc(b)] ?: return null
        return b.copyOf().also { it[i / 8] = (it[i / 8].toInt() xor (0x80 shr (i % 8))).toByte() }
    }
}

/** Puts the messages of each aircraft together. */
class AircraftTracker {
    private class Fix(val lat: Int, val lon: Int, val at: Long)
    private class State(var a: Aircraft) { var even: Fix? = null; var odd: Fix? = null; var surfEven: Fix? = null; var surfOdd: Fix? = null }
    private val map = LinkedHashMap<Int, State>()
    var messages = 0L; private set
    /** Where the phone is, if known: needed for aircraft on the ground, and to throw out impossible positions. */
    @Volatile var here: Pair<Double, Double>? = null

    fun aircraft(now: Long, maxAgeMs: Long = 60_000): List<Aircraft> { map.values.removeAll { now - it.a.heardAt > maxAgeMs }; return map.values.map { it.a } }

    fun accept(b: ByteArray, now: Long) {
        fun byte(i: Int) = b[i].toInt() and 0xFF
        val df = byte(0) shr 3
        val rest = ModeS.crc(b)
        val broadcast = df == 11 || df == 17 || df == 18
        val icao = if (broadcast) (byte(1) shl 16) or (byte(2) shl 8) or byte(3) else rest
        if (df == 18 && byte(0) and 7 !in setOf(0, 1, 6)) return            // TIS-B and other rebroadcasts use other address kinds
        var s = map[icao]
        // Replies don't prove they're intact, so they only count for an aircraft that has already announced itself.
        if (s == null) { if (!broadcast || rest != 0) return; s = State(Aircraft(icao)); map[icao] = s }
        messages++
        s.a = s.a.copy(heardAt = now, messages = s.a.messages + 1)
        when (df) {
            0, 4, 16, 20 -> altitude13(((byte(2) and 0x1F) shl 8) or byte(3))?.let { s.a = s.a.copy(altitudeFt = it) }
            5, 21 -> s.a = s.a.copy(squawk = squawk(((byte(2) and 0x1F) shl 8) or byte(3)))
            17, 18 -> extended(s, b, now)
        }
    }

    private fun extended(s: State, b: ByteArray, now: Long) {
        fun u(at: Int, n: Int): Int { var v = 0; for (i in at until at + n) v = (v shl 1) or ((b[4 + i / 8].toInt() shr (7 - i % 8)) and 1); return v }
        when (val tc = u(0, 5)) {
            in 1..4 -> {
                val name = (0 until 8).map { CHARS[u(8 + 6 * it, 6)] }.joinToString("").trimEnd(' ', '_', '#').filter { it != '#' }
                s.a = s.a.copy(callsign = name.ifBlank { s.a.callsign }, category = ((5 - tc) shl 4) or u(5, 3))
            }
            in 5..8 -> {
                val mv = u(5, 7)
                s.a = s.a.copy(onGround = true, altitudeFt = null, speedKn = groundSpeed(mv) ?: s.a.speedKn, trackDeg = if (u(12, 1) == 1) u(13, 7) * 360 / 128.0 else s.a.trackDeg)
                position(s, u(21, 1) == 1, Fix(u(22, 17), u(39, 17), now), true, now)
            }
            in 9..18, in 20..22 -> {
                if (tc < 20) altitude12(u(8, 12))?.let { s.a = s.a.copy(altitudeFt = it) }
                s.a = s.a.copy(onGround = false)
                position(s, u(21, 1) == 1, Fix(u(22, 17), u(39, 17), now), false, now)
            }
            19 -> {
                val sub = u(5, 3)
                val climb = u(37, 9).let { if (it == 0) null else (it - 1) * 64 * (if (u(36, 1) == 1) -1 else 1) }
                if (sub in 1..2) {
                    val ew = u(14, 10); val ns = u(25, 10); val k = if (sub == 2) 4 else 1
                    if (ew != 0 && ns != 0) {
                        val x = (ew - 1.0) * k * (if (u(13, 1) == 1) -1 else 1); val y = (ns - 1.0) * k * (if (u(24, 1) == 1) -1 else 1)
                        s.a = s.a.copy(speedKn = hypot(x, y).toInt(), trackDeg = (Math.toDegrees(atan2(x, y)) + 360) % 360)
                    }
                } else if (sub in 3..4) {
                    if (u(13, 1) == 1) s.a = s.a.copy(trackDeg = u(14, 10) * 360 / 1024.0)
                    u(25, 10).let { if (it != 0) s.a = s.a.copy(speedKn = (it - 1) * (if (sub == 4) 4 else 1)) }
                }
                if (climb != null) s.a = s.a.copy(climbFpm = climb)
            }
        }
    }

    private fun position(s: State, odd: Boolean, f: Fix, surface: Boolean, now: Long) {
        if (surface) { if (odd) s.surfOdd = f else s.surfEven = f } else { if (odd) s.odd = f else s.even = f }
        val known = if (s.a.lat != null && now - s.a.positionAt < 60_000) s.a.lat!! to s.a.lon!! else null
        val at = if (known != null) Cpr.near(f.lat, f.lon, odd, known.first, known.second, surface)
            else if (surface) here?.let { Cpr.near(f.lat, f.lon, odd, it.first, it.second, true) }
            else {
                val e = s.even; val o = s.odd
                if (e == null || o == null || abs(e.at - o.at) > 10_000) null else Cpr.pair(e.lat, e.lon, o.lat, o.lon, odd)
            }
        if (at == null) return
        // 1090 MHz is line of sight: nothing past 450 nautical miles is real.
        here?.let { if (Cpr.distanceNm(it.first, it.second, at.first, at.second) > 450) return }
        if (known != null && Cpr.distanceNm(known.first, known.second, at.first, at.second) > 1 + (now - s.a.positionAt) / 1000.0 * 0.4) {
            // Jumped further than it could have flown: start over from a fresh pair.
            s.a = s.a.copy(positionAt = 0); s.even = null; s.odd = null
            return
        }
        s.a = s.a.copy(lat = at.first, lon = at.second, positionAt = now)
    }

    private fun altitude12(v: Int): Int? = when {
        v == 0 -> null
        v and 0x10 != 0 -> (((v and 0xFE0) shr 1) or (v and 0xF)) * 25 - 1000
        else -> gillham(((v and 0xFC0) shl 1) or (v and 0x3F))
    }
    private fun altitude13(v: Int): Int? = when {
        v == 0 || v and 0x40 != 0 -> null       // unknown, or metric (not used in practice)
        v and 0x10 != 0 -> (((v and 0x1F80) shr 2) or ((v and 0x20) shr 1) or (v and 0xF)) * 25 - 1000
        else -> gillham(v)
    }
    /** The old 100 ft code, still sent by some small aircraft. Bits are C1 A1 C2 A2 C4 A4 M B1 Q B2 D2 B4 D4. */
    private fun gillham(v: Int): Int? {
        fun bit(i: Int) = (v shr (12 - i)) and 1
        fun gray(vararg b: Int): Int { var acc = 0; var r = 0; for (x in b) { acc = acc xor x; r = (r shl 1) or acc }; return r }
        val five = gray(bit(10), bit(12), bit(1), bit(3), bit(5), bit(7), bit(9), bit(11))
        var one = gray(bit(0), bit(2), bit(4))
        if (one == 0 || one == 5 || one == 6) return null
        if (one == 7) one = 5
        if (five % 2 == 1) one = 6 - one
        return five * 500 + one * 100 - 1300
    }
    private fun squawk(v: Int): String {
        fun bit(i: Int) = (v shr (12 - i)) and 1
        return "" + (bit(5) * 4 + bit(3) * 2 + bit(1)) + (bit(11) * 4 + bit(9) * 2 + bit(7)) + (bit(4) * 4 + bit(2) * 2 + bit(0)) + (bit(12) * 4 + bit(10) * 2 + bit(8))
    }
    private fun groundSpeed(v: Int): Int? = when (v) {
        0, in 125..127 -> null
        1 -> 0; in 2..8 -> 1; in 9..12 -> 1; in 13..38 -> 2 + (v - 13) / 2; in 39..93 -> 15 + (v - 39); in 94..108 -> 70 + (v - 94) * 2
        in 109..123 -> 100 + (v - 109) * 5; else -> 175
    }
    private companion object { const val CHARS = "#ABCDEFGHIJKLMNOPQRSTUVWXYZ##### ###############0123456789######" }
}

/** Compact position reporting: how aircraft squeeze latitude and longitude into 34 bits. */
internal object Cpr {
    private const val SCALE = 131072.0
    private fun mod(a: Double, b: Double) = a - b * floor(a / b)
    fun zones(lat: Double): Int {
        val a = abs(lat)
        if (a < 1e-9) return 59
        if (a >= 87) return if (a > 87) 1 else 2
        return floor(2 * PI / acos(1 - (1 - cos(PI / 30)) / cos(PI / 180 * a).let { it * it })).toInt()
    }
    /** From one even and one odd message. [odd] says which came last. */
    fun pair(eLat: Int, eLon: Int, oLat: Int, oLon: Int, odd: Boolean): Pair<Double, Double>? {
        val j = floor((59 * eLat - 60 * oLat) / SCALE + 0.5)
        var le = 360.0 / 60 * (mod(j, 60.0) + eLat / SCALE); var lo = 360.0 / 59 * (mod(j, 59.0) + oLat / SCALE)
        if (le >= 270) le -= 360; if (lo >= 270) lo -= 360
        if (le !in -90.0..90.0 || lo !in -90.0..90.0 || zones(le) != zones(lo)) return null
        val lat = if (odd) lo else le
        val nl = zones(lat); val ni = maxOf(nl - (if (odd) 1 else 0), 1)
        val m = floor((eLon * (nl - 1) - oLon * nl) / SCALE + 0.5)
        var lon = 360.0 / ni * (mod(m, ni.toDouble()) + (if (odd) oLon else eLon) / SCALE)
        if (lon >= 180) lon -= 360
        return lat to lon
    }
    /** From one message and a place known to be near it. */
    fun near(cLat: Int, cLon: Int, odd: Boolean, rLat: Double, rLon: Double, surface: Boolean): Pair<Double, Double>? {
        val span = if (surface) 90.0 else 360.0
        val dLat = span / (if (odd) 59 else 60)
        val yz = cLat / SCALE
        val lat = dLat * (floor(rLat / dLat) + floor(0.5 + mod(rLat, dLat) / dLat - yz) + yz)
        if (lat !in -90.0..90.0) return null
        val dLon = span / maxOf(zones(lat) - (if (odd) 1 else 0), 1)
        val xz = cLon / SCALE
        val lon = dLon * (floor(rLon / dLon) + floor(0.5 + mod(rLon, dLon) / dLon - xz) + xz)
        return lat to (if (lon >= 180) lon - 360 else if (lon < -180) lon + 360 else lon)
    }
    fun distanceNm(aLat: Double, aLon: Double, bLat: Double, bLon: Double): Double {
        val r = PI / 180
        val c = kotlin.math.sin(aLat * r) * kotlin.math.sin(bLat * r) + cos(aLat * r) * cos(bLat * r) * cos((aLon - bLon) * r)
        return acos(c.coerceIn(-1.0, 1.0)) / r * 60
    }
}
