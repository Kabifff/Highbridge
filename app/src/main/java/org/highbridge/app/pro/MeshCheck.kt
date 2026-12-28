// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.pro

import org.highbridge.core.protocol.LoRaAirtime
import org.highbridge.core.protocol.MeshCorePresets
import org.highbridge.core.protocol.MeshCoreRadioPreset
import org.highbridge.core.protocol.RadioEvent
import org.highbridge.protocol.meshcore.MC
import org.highbridge.protocol.meshcore.MeshProbe
import kotlin.math.abs

/*
 * The reasoning behind the Mesh check-up tools, kept apart from the screens so it can be tested. Text here is English
 * and goes through tr() on screen. Shared by every Highbridge app.
 */

/** A repeater these tools can name and place, from the radio's contacts or from a mesh analyzer. */
data class KnownRepeater(val keyHex: String, val name: String, val lat: Double?, val lon: Double?, val lastHeardMs: Long = 0) {
    companion object {
        /** Your radio's repeaters and room servers, plus the ones only [others] knows. A contact without a position borrows the other's. */
        fun merge(contacts: Collection<MC.Contact>, others: Collection<KnownRepeater>): List<KnownRepeater> {
            val byKey = others.associateBy { it.keyHex.lowercase() }
            val mine = contacts.filter { it.isRepeater || it.isRoom }.map { c ->
                val key = MC.hex(c.publicKey); val o = byKey[key]
                val placed = c.lat != 0.0 || c.lon != 0.0
                KnownRepeater(key, c.name, if (placed) c.lat else o?.lat, if (placed) c.lon else o?.lon, maxOf(c.lastAdvert * 1000L, o?.lastHeardMs ?: 0))
            }
            val have = mine.map { it.keyHex }.toSet()
            return (mine + others.filter { it.keyHex.lowercase() !in have }).sortedBy { it.name.lowercase() }
        }

        /** The only repeater whose key starts with [id], or null when none does or several do. */
        fun byId(known: Collection<KnownRepeater>, id: String): KnownRepeater? = known.filter { it.keyHex.startsWith(id, ignoreCase = true) }.singleOrNull()
        /** Its name, "a1b2 (2 match)" when an id is shared, or the id. */
        fun label(known: Collection<KnownRepeater>, id: String): String {
            val m = known.filter { it.keyHex.startsWith(id, ignoreCase = true) }
            return when (m.size) { 1 -> m[0].name; 0 -> id.take(8).uppercase(); else -> "${id.uppercase()} (${m.joinToString(" / ") { it.name }.take(48)})" }
        }
    }
}

/** Compares a radio's settings with the ones its area uses. */
object RadioCheck {
    /** [matters] is false when radios still hear each other in spite of the difference. */
    data class Row(val setting: String, val yours: String, val theirs: String, val same: Boolean, val matters: Boolean)

    fun rows(me: MC.SelfInfo, p: MeshCoreRadioPreset): List<Row> = listOf(
        Row("Frequency", mhz(me.freqKhz), mhz(p.frequencyKhz), me.freqKhz == p.frequencyKhz, true),
        Row("Bandwidth", khz(me.bwHz / 1000.0), khz(p.bandwidthKhz), abs(me.bwHz - p.bandwidthKhz * 1000) < 100, true),
        Row("Spreading factor", "${me.sf}", "${p.spreadingFactor}", me.sf == p.spreadingFactor, true),
        // Every LoRa packet says which coding rate it uses, so this one costs airtime but not contact.
        Row("Coding rate", "4/${me.cr}", "4/${p.codingRate}", me.cr == p.codingRate, false),
    )

    /** True when the radio can hear, and be heard by, radios on [p]. */
    fun sameMesh(me: MC.SelfInfo, p: MeshCoreRadioPreset): Boolean = rows(me, p).none { it.matters && !it.same }

    /**
     * The preset to compare with: the one for [country], unless the radio is already on another one in the same band (some
     * areas have their own). Without a country, the one it's on, or the nearest in frequency.
     */
    fun preset(me: MC.SelfInfo, country: String?): MeshCoreRadioPreset {
        val local = MeshCorePresets.suggestFor(country)
        val on = MeshCorePresets.CURRENT.filter { sameMesh(me, it) }
        if (local != null) return if (sameMesh(me, local)) local else on.firstOrNull { it.band == local.band } ?: local
        return on.firstOrNull() ?: MeshCorePresets.CURRENT.minByOrNull { abs(it.frequencyKhz - me.freqKhz) }!!
    }

    private fun mhz(khz: Int) = "%.3f MHz".format(khz / 1000.0)
    private fun khz(v: Double) = "%.2f".format(v).trimEnd('0').trimEnd('.') + " kHz"
}

/** How good your spot and antenna are, from the repeaters that answered you. */
object StationScore {
    data class Part(val label: String, val points: Int, val of: Int)
    data class Result(val score: Int, val grade: String, val parts: List<Part>, val advice: String)

    fun grade(score: Int) = when { score >= 80 -> "Excellent"; score >= 60 -> "Good"; score >= 40 -> "Fair"; score >= 15 -> "Weak"; else -> "Not connected" }

    /** [sf] sets how weak a signal can still be read; [settingsOk] is whether the radio is on the local settings. */
    fun of(heard: List<MeshProbe.Near>, sf: Int, settingsOk: Boolean): Result {
        val limit = LinkBudget.snrLimitDb(sf)
        // Room above the weakest readable signal; 20 dB or more earns everything.
        fun room(snr: Float?, max: Int) = if (snr == null) 0 else (((snr - limit) / 20.0).coerceIn(0.0, 1.0) * max).toInt()
        val there = heard.maxOfOrNull { it.remoteSnr }; val back = heard.maxOfOrNull { it.snr }
        val reach = when (heard.size) { 0 -> 0; 1 -> 20; 2 -> 30; 3 -> 36; else -> 40 }
        // Typical difference between the two directions; a big one points at power, noise or the antenna.
        val gap = if (heard.isEmpty()) null else heard.map { it.remoteSnr - it.snr }.sorted()[heard.size / 2]
        val balance = when { gap == null -> 0; abs(gap) <= 4 -> 10; abs(gap) <= 8 -> 6; else -> 2 }
        val parts = listOf(Part("Right settings", if (settingsOk) 10 else 0, 10), Part("Repeaters that answer you", reach, 40),
            Part("How well they hear you", room(there, 25), 25), Part("How well you hear them", room(back, 15), 15), Part("Both directions alike", balance, 10))
        val score = if (heard.isEmpty()) parts[0].points else parts.sumOf { it.points }
        val advice = when {
            !settingsOk -> "Fix the radio settings first: on different settings, nobody can hear you."
            heard.isEmpty() -> "No repeater answered. Try from a window or outdoors, higher up, with the antenna upright and clear of metal."
            gap != null && gap < -8 -> "You hear repeaters much better than they hear you. Raise the transmit power if your region allows it, and check the antenna and its connector."
            gap != null && gap > 8 -> "Repeaters hear you much better than you hear them. Something near your radio is probably noisy: move it away from computers, chargers and LED lights."
            heard.size == 1 -> "You depend on one repeater. A higher antenna could reach a second one, so a single failure doesn't cut you off."
            room(there, 25) < 12 -> "The links work but have little to spare. A higher antenna, or one with more gain, would help most."
            score >= 80 -> "Nothing needs changing."
            else -> "A higher antenna would help most."
        }
        return Result(score, grade(score), parts, advice)
    }
}

/** What a repeater's own numbers mean. */
object RepeaterHealth {
    enum class Level { GOOD, WATCH, BAD }
    data class Fact(val label: String, val value: String, val meaning: String, val level: Level)

    fun facts(s: MC.RepeaterStatus): List<Fact> {
        val v = s.battMv / 1000.0
        val up = s.upTimeSec.coerceAtLeast(1)
        val air = s.airTimeSec * 100.0 / up
        val perHour = s.recv * 3600.0 / up
        return listOfNotNull(
            if (s.battMv <= 0) null else Fact("Battery", "%.2f V".format(v), when {
                v >= 4.3 -> "On outside power"; v >= 3.8 -> "Well charged"; v >= 3.55 -> "Getting low"; else -> "Nearly empty" },
                when { v >= 3.8 -> Level.GOOD; v >= 3.55 -> Level.WATCH; else -> Level.BAD }),
            // 0 means the firmware hasn't measured it yet.
            if (s.noiseFloor == 0) null else Fact("Background noise", "${s.noiseFloor} dBm", when {
                s.noiseFloor <= -110 -> "Quiet"; s.noiseFloor <= -100 -> "Normal"; s.noiseFloor <= -90 -> "Noisy: it misses weak signals"
                else -> "Very noisy: something close to it is transmitting" },
                when { s.noiseFloor <= -100 -> Level.GOOD; s.noiseFloor <= -90 -> Level.WATCH; else -> Level.BAD }),
            Fact("Time transmitting", "%.1f%%".format(air), when { air < 5 -> "Plenty of room"; air < 10 -> "Busy"; else -> "Very busy: packets wait or get lost" },
                when { air < 5 -> Level.GOOD; air < 10 -> Level.WATCH; else -> Level.BAD }),
            Fact("Waiting to send", "${s.queueLen}", if (s.queueLen < 4) "Keeping up" else "Falling behind", if (s.queueLen < 4) Level.GOOD else Level.WATCH),
            Fact("Packets heard per hour", "%.0f".format(perHour), if (s.recv == 0L) "It hears nothing: check its antenna and settings" else "Average since it started",
                if (s.recv == 0L && up > 3600) Level.BAD else Level.GOOD),
            Fact("Running for", days(s.upTimeSec), if (s.upTimeSec < 86_400) "Restarted within the last day" else "Steady", if (s.upTimeSec < 86_400) Level.WATCH else Level.GOOD),
        )
    }

    fun verdict(facts: List<Fact>): String = when {
        facts.any { it.level == Level.BAD } -> "Needs attention"
        facts.any { it.level == Level.WATCH } -> "Working, with something to watch"
        else -> "Healthy"
    }

    private fun days(sec: Long) = if (sec >= 86_400) "${sec / 86_400} d ${sec % 86_400 / 3600} h" else "${sec / 3600} h ${sec % 3600 / 60} min"

    /** Settings worth a second look, from the repeater's answers to "get …". Nothing is changed. */
    fun suggestions(got: Map<String, String>, me: MC.SelfInfo?): List<String> = buildList {
        fun n(k: String) = got[k]?.trim()?.toDoubleOrNull()
        if (got["repeat"]?.trim().equals("off", true)) add("Repeating is off, so it passes nothing on.")
        val r = got["radio"]?.split(',')?.map { it.trim().toDoubleOrNull() }
        if (me != null && r != null && r.size >= 3 && r.take(3).all { it != null } &&
            (abs(r[0]!! * 1000 - me.freqKhz) > 1 || abs(r[1]!! * 1000 - me.bwHz) > 100 || r[2]!!.toInt() != me.sf))
            add("Its saved radio settings differ from yours. After a restart it would leave this mesh.")
        n("flood.advert.interval")?.let { h ->
            if (h == 0.0) add("Mesh-wide adverts are off, so distant people can't find it.")
            else if (h < 12) add("It announces itself mesh-wide more than twice a day. Every 24 hours or longer saves airtime for everyone.")
        }
        n("flood.max")?.let { if (it < 8) add("It drops messages that have travelled only a few hops. Most repeaters allow 64.") }
        if (got["loop.detect"]?.trim().equals("off", true)) add("Loop detection is off. Minimal is a safe choice that stops packets going in circles.")
        n("af")?.let { if (it < 0.5) add("Its airtime factor is very low, so it can hog the channel.") }
    }
    val SETTINGS = listOf("repeat", "radio", "tx", "flood.max", "flood.advert.interval", "loop.detect", "af")

    /** Neighbours that appeared and disappeared between two checks, by the first 4 bytes of their keys. */
    fun neighbourChange(before: Set<String>, now: Set<String>): Pair<Set<String>, Set<String>> = (now - before) to (before - now)
}

/** Everything heard on the air while the Traffic tool is open, added up. */
class TrafficStats(private val params: LoRaAirtime.Params? = null) {
    data class Hop(val id: String, val packets: Int, val mine: Int, val bestSnr: Float, val lastMs: Long)
    data class Snapshot(val packets: Int, val types: List<Pair<Int, Int>>, val repeaters: List<Hop>, val direct: Int, val busyPct: Double?, val sinceMs: Long, val recent: List<RadioEvent.RxLog>)

    private var since = 0L
    private var packets = 0; private var direct = 0; private var airMs = 0.0
    private val types = HashMap<Int, Int>()
    private val hops = LinkedHashMap<String, Hop>()
    private val recent = ArrayList<RadioEvent.RxLog>()

    fun add(e: RadioEvent.RxLog) {
        if (since == 0L) since = e.timeMs
        packets++; types[e.payloadType] = (types[e.payloadType] ?: 0) + 1
        params?.let { airMs += LoRaAirtime.timeOnAirMs(e.bytes, it) }
        recent.add(0, e); while (recent.size > 60) recent.removeAt(recent.size - 1)
        val id = e.lastHop
        // On a direct route the path lists the hops still to come, so only floods tell who sent this copy.
        if (id == null || e.routeType > 1) { direct++; return }
        val h = hops[id]
        hops[id] = Hop(id, (h?.packets ?: 0) + 1, h?.mine ?: 0, maxOf(h?.bestSnr ?: e.snr, e.snr), e.timeMs)
    }

    /** A repeater passed on a message you sent. */
    fun addMine(r: RadioEvent.Repeat) {
        if (!r.outgoing) return
        r.path.forEach { id -> val h = hops[id]; hops[id] = h?.copy(mine = h.mine + 1) ?: Hop(id, 0, 1, r.snr, r.timeMs) }
    }

    fun snapshot(nowMs: Long): Snapshot {
        val span = nowMs - since
        return Snapshot(packets, types.entries.map { it.key to it.value }.sortedByDescending { it.second }, hops.values.sortedByDescending { it.packets + it.mine },
            direct, if (params == null || since == 0L || span < 30_000) null else (airMs * 100 / span).coerceAtMost(100.0), since, recent.toList())
    }
}

/** Finding a radio by its signal: smooths readings, says warmer or colder, and works out which way it's strongest. */
class FoxHunt {
    data class Reading(val timeMs: Long, val snr: Float, val rssi: Int?, val lat: Double?, val lon: Double?, val heading: Float?)
    private val all = ArrayList<Reading>()
    val readings: List<Reading> get() = all
    var missed = 0; private set

    fun add(r: Reading) { all += r; missed = 0 }
    fun miss() { missed++ }
    fun clear() { all.clear(); missed = 0 }

    private fun level(r: Reading) = r.rssi?.toFloat() ?: r.snr
    /** Average of the last three, which rides out single bad readings. */
    fun current(): Float? = all.takeLast(3).takeIf { it.isNotEmpty() }?.map(::level)?.average()?.toFloat()
    fun best(): Reading? = all.maxByOrNull(::level)

    /** 1 warmer, -1 colder, 0 about the same (within 2 dB): the last three readings against the three before. */
    fun trend(): Int {
        if (all.size < 4) return 0
        val now = all.takeLast(3).map(::level).average(); val before = all.dropLast(3).takeLast(3).map(::level).average()
        return when { now - before > 2 -> 1; now - before < -2 -> -1; else -> 0 }
    }

    /** Average level facing each 30° slice, from readings with a heading taken since [sinceMs]; NaN where there are none. */
    fun rose(sinceMs: Long = 0): List<Float> = (0 until 12).map { i ->
        val l = all.filter { it.timeMs >= sinceMs && it.heading != null && (((it.heading + 15) % 360 + 360) % 360 / 30).toInt() == i }.map(::level)
        if (l.isEmpty()) Float.NaN else l.average().toFloat()
    }
    /** The heading it's strongest at, once at least 6 of the 12 directions were tried and one stands out by 3 dB; else null. */
    fun bearing(sinceMs: Long = 0): Int? {
        val r = rose(sinceMs); val known = r.filter { !it.isNaN() }
        if (known.size < 6) return null
        val top = known.maxOrNull()!!
        return if (top - known.average() < 3) null else r.indexOf(top) * 30
    }
}

/** What the guided check says when a test message was followed. */
object MeshTestVerdict {
    /** [observers] is how many analyzer stations heard it, or null when no analyzer was asked. */
    fun of(repeats: Int, settingsOk: Boolean?, observers: Int?): String = when {
        repeats > 0 && observers != null && observers > 0 -> "Your message went out, was passed on and travelled across the mesh. If one person didn't get it, the problem is near them."
        repeats > 0 && observers == 0 -> "A repeater near you passed it on, but no listening station heard it. It may have stopped early, or none is near its path."
        repeats > 0 -> "Your message went out and was passed on. If one person didn't get it, the problem is probably near them."
        observers != null && observers > 0 -> "You heard no repeater pass it on, but listening stations did hear it. It's getting out; your radio just can't hear the repeaters well."
        settingsOk == false -> "Nobody passed it on, and your radio isn't on the settings this area uses. Fix that first."
        else -> "Nobody passed it on. Either no repeater is in range of you right now, or the nearest one is down. Try from higher up or outdoors."
    }
}
