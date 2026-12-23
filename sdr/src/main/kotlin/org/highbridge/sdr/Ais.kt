// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.sdr

/** A ship or shore station heard on AIS. Fields stay null until a message carries them. */
data class Ship(
    val mmsi: Int, val lat: Double? = null, val lon: Double? = null, val speedKn: Double? = null, val courseDeg: Double? = null, val headingDeg: Int? = null,
    val name: String? = null, val callsign: String? = null, val type: Int? = null, val destination: String? = null, val status: Int? = null,
    val lengthM: Int? = null, val kind: Kind = Kind.SHIP, val heardAt: Long = 0, val messages: Int = 0,
) {
    enum class Kind { SHIP, BASE, AID }
    /** What sort of ship, in plain words. */
    val typeName: String? get() = when (type) {
        null, 0 -> null
        30 -> "Fishing"; 31, 32, 52 -> "Tug"; 35 -> "Military"; 36 -> "Sailing"; 37 -> "Pleasure craft"; 50 -> "Pilot"; 51 -> "Search and rescue"; 55 -> "Law enforcement"
        in 40..49 -> "High-speed craft"; in 60..69 -> "Passenger"; in 70..79 -> "Cargo"; in 80..89 -> "Tanker"
        else -> "Other"
    }
}

/** Reads AIS messages (after HDLC) and remembers what each ship said. */
class ShipTracker {
    private val map = LinkedHashMap<Int, Ship>()
    var messages = 0; private set
    fun ships(now: Long, maxAgeMs: Long = 20 * 60_000): List<Ship> { map.values.removeAll { now - it.heardAt > maxAgeMs }; return map.values.toList() }

    fun accept(f: ByteArray, now: Long): Ship? {
        val len = f.size * 8
        fun u(at: Int, n: Int): Int { var v = 0; for (i in at until at + n) v = (v shl 1) or (if (i < len) (f[i / 8].toInt() shr (7 - i % 8)) and 1 else 0); return v }
        fun s(at: Int, n: Int): Int = (u(at, n) shl (32 - n)) shr (32 - n)
        fun text(at: Int, n: Int): String? = (0 until n).map { u(at + 6 * it, 6) }.takeWhile { it != 0 }.joinToString("") { (if (it < 32) it + 64 else it).toChar().toString() }.trim().ifEmpty { null }
        if (len < 40) return null
        val type = u(0, 6); val mmsi = u(8, 30)
        if (type !in 1..27 || mmsi == 0) return null
        messages++
        val old = map[mmsi] ?: Ship(mmsi)
        var n = old.copy(heardAt = now, messages = old.messages + 1)
        fun position(at: Int) { val lon = s(at, 28) / 600_000.0; val lat = s(at + 28, 27) / 600_000.0; if (lon in -180.0..180.0 && lat in -90.0..90.0) n = n.copy(lat = lat, lon = lon) }
        fun motion(sog: Int, cog: Int) { u(sog, 10).let { if (it < 1023) n = n.copy(speedKn = it / 10.0) }; u(cog, 12).let { if (it < 3600) n = n.copy(courseDeg = it / 10.0) } }
        fun heading(at: Int) { u(at, 9).let { if (it < 360) n = n.copy(headingDeg = it) } }
        fun size(at: Int) { (u(at, 9) + u(at + 9, 9)).let { if (it > 0) n = n.copy(lengthM = it) } }
        when (type) {
            1, 2, 3 -> { if (len < 149) return null; position(61); motion(50, 116); heading(128); n = n.copy(status = u(38, 4)) }
            4, 11 -> { if (len < 134) return null; position(79); n = n.copy(kind = Ship.Kind.BASE) }
            5 -> { if (len < 420) return null; n = n.copy(callsign = text(70, 7) ?: n.callsign, name = text(112, 20) ?: n.name, type = u(232, 8), destination = text(302, 20) ?: n.destination); size(240) }
            18 -> { if (len < 141) return null; position(57); motion(46, 112); heading(124) }
            19 -> { if (len < 288) return null; position(57); motion(46, 112); heading(124); n = n.copy(name = text(143, 20) ?: n.name, type = u(263, 8)); size(271) }
            21 -> { if (len < 219) return null; position(164); n = n.copy(kind = Ship.Kind.AID, name = text(43, 20) ?: n.name) }
            24 -> if (u(38, 2) == 0) { if (len < 160) return null; n = n.copy(name = text(40, 20) ?: n.name) }
                else { if (len < 162) return null; n = n.copy(type = u(40, 8), callsign = text(90, 7) ?: n.callsign); if (mmsi / 10_000_000 != 98) size(132) }
        }
        map[mmsi] = n
        return n
    }
}

/**
 * Demodulates one AIS channel (9600 baud GMSK) from 48 kHz samples centered on it. Messages last a fortieth of a second,
 * too short for clocks to drift, so instead of finding the timing it tries all five sample positions in a bit at once.
 */
internal class AisChannel(private val onFrame: (ByteArray) -> Unit) {
    private val filter = ComplexFir(Filters.lowPass(7_000.0 / Receiver.AUDIO, 6_000.0 / Receiver.AUDIO))
    private val fm = Discriminator(Receiver.AUDIO, 2_400.0)
    private val smooth = RealFir(Filters.lowPass(7_000.0 / Receiver.AUDIO, 7_000.0 / Receiver.AUDIO))
    private val slicers = List(5 * LEAN.size) { Hdlc(8, 160, ::emit) }
    private val ring = FloatArray(5 * 32); private var p = 0; private var sum = 0.0; private var phase = 0
    private var now = 0L; private var lastAt = -100_000L; private var last: ByteArray? = null
    fun feed(x: FloatArray, len: Int) {
        var n = filter.process(x, len)
        n = fm.process(filter.out, n)
        n = smooth.process(fm.out, n)
        for (k in 0 until n) {
            now++
            // The average over 32 bits is the sender's tuning error; compare against it instead of zero.
            val v = smooth.out[k].coerceIn(-1.5f, 1.5f)
            sum += v - ring[p]; ring[p] = v; if (++p == ring.size) p = 0
            val bit = ring[(p + ring.size / 2) % ring.size] - (sum / ring.size).toFloat()
            for (j in LEAN.indices) slicers[phase * LEAN.size + j].level(bit > LEAN[j])
            if (++phase == 5) phase = 0
        }
    }
    private fun emit(f: ByteArray) {
        if (now - lastAt < Receiver.AUDIO / 50 && f.contentEquals(last)) return      // the same message from another position
        last = f; lastAt = now; onFrame(f)
    }
    private companion object { val LEAN = floatArrayOf(-0.2f, 0f, 0.2f) }
}

/** Both AIS channels from a band centered on 162.000 MHz. */
class AisDecoder(rate: Int, onFrame: (ByteArray) -> Unit) {
    private class Leg(rate: Int, offset: Double, onFrame: (ByteArray) -> Unit) {
        val mixer = Mixer(rate).apply { hz = offset }
        val first = if (rate == Receiver.MID) null else ComplexFir(Filters.lowPass(112_000.0 / rate, 176_000.0 / rate), rate / Receiver.MID)
        val second = ComplexFir(Filters.lowPass(18_000.0 / Receiver.MID, 18_000.0 / Receiver.MID), 5)
        val channel = AisChannel(onFrame)
        fun feed(iq: FloatArray, len: Int) {
            var x = mixer.process(iq, len); var n = len
            first?.let { n = it.process(x, n); x = it.out }
            channel.feed(second.also { n = it.process(x, n) }.out, n)
        }
    }
    private val legs = listOf(Leg(rate, -25_000.0, onFrame), Leg(rate, 25_000.0, onFrame))
    fun feed(iq: FloatArray, len: Int) = legs.forEach { it.feed(iq, len) }
    companion object { const val CENTER = 162_000_000L }
}
