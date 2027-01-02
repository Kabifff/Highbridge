// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.pro

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Will two antennas hear each other over the ground between them? Free-space loss, plus the loss over hills by the
 * Bullington method (ITU-R P.526), plus an allowance for trees and buildings near the ground. It's an estimate: heights are
 * the ground's, so a single tall building or a thick wood in the way isn't in it.
 */
object LinkModel {
    enum class Clutter(val label: String, val lossDb: Double) {
        OPEN("Open country or water", 4.0), MIXED("Suburbs and some trees", 12.0), DENSE("City or thick woods", 20.0)
    }
    /** The radio side of a link. Repeaters elsewhere are assumed to be at [theirHeightM] with a small antenna and the same power. */
    data class Radio(val freqMhz: Double = 910.525, val bwHz: Double = 62_500.0, val sf: Int = 7, val txDbm: Double = 22.0,
                     val myGainDbi: Double = 3.0, val theirGainDbi: Double = 3.0, val theirHeightM: Double = 8.0, val clutter: Clutter = Clutter.MIXED)

    enum class Rating(val label: String) { STRONG("Strong"), LIKELY("Likely"), MAYBE("Worth testing"), UNLIKELY("Unlikely") }
    enum class Sight(val label: String) { CLEAR("Clear view"), PARTLY("Partly clear view"), BLOCKED("No direct view") }

    data class Link(val distanceM: Double, val bearing: Double, val snr: Double, val marginDb: Double, val chance: Double, val sight: Sight, val hillLossDb: Double, val profile: LineOfSight.Profile) {
        val rating get() = when { chance >= 0.85 -> Rating.STRONG; chance >= 0.5 -> Rating.LIKELY; chance >= 0.15 -> Rating.MAYBE; else -> Rating.UNLIKELY }
        val works get() = chance >= 0.5
    }

    /** How far real links spread around an estimate like this one, in dB (one standard deviation). */
    const val SPREAD_DB = 8.0
    private const val EARTH_M = 6_371_000.0 * 4 / 3

    fun link(ground: Ground, lat1: Double, lon1: Double, h1: Double, lat2: Double, lon2: Double, h2: Double, r: Radio): Link {
        val d = Geo.distanceM(lat1, lon1, lat2, lon2).coerceAtLeast(1.0); val b = Geo.bearingDeg(lat1, lon1, lat2, lon2)
        val n = (d / 60).toInt().coerceIn(12, 500)
        val heights = (0..n).map { i -> if (i == n) ground.at(lat2, lon2) else Geo.destination(lat1, lon1, b, d * i / n).let { ground.at(it.first, it.second) } }
        val p = LineOfSight.compute(heights, d, h1, h2, r.freqMhz)
        val hill = diffractionDb(heights, d, h1, h2, r.freqMhz)
        // Trees and houses matter less the higher the antennas stand above them, and hardly at all right next door.
        val lift = ((h1 + h2) / 2 / 25).coerceIn(0.0, 0.8)
        val near = (d / 1500).coerceAtMost(1.0)
        val loss = LinkBudget.fsplDb(d / 1000, r.freqMhz) + hill + r.clutter.lossDb * (1 - lift) * near
        val rx = r.txDbm + r.myGainDbi + r.theirGainDbi - loss
        val noise = -174 + 10 * log10(r.bwHz) + 6
        val snr = rx - noise
        val margin = snr - LinkBudget.snrLimitDb(r.sf)
        val sight = when { !p.clear -> Sight.BLOCKED; p.fresnelClearance < 0.6 -> Sight.PARTLY; else -> Sight.CLEAR }
        // A LoRa receiver doesn't report more than about 12 dB however strong the signal is.
        return Link(d, b, snr.coerceAtMost(12.0), margin, normalCdf(margin / SPREAD_DB), sight, hill, p)
    }

    /** ITU-R P.526-15 §4.5.1 (Bullington): the hills in between stand in for one sharp edge. */
    fun diffractionDb(heights: List<Double>, dM: Double, h1: Double, h2: Double, freqMhz: Double): Double {
        val n = heights.size - 1
        if (n < 2) return 0.0
        val lambda = 299.792458 / freqMhz
        val a = heights.first() + h1; val b = heights.last() + h2
        fun x(i: Int) = dM * i / n
        fun bulge(i: Int) = x(i) * (dM - x(i)) / (2 * EARTH_M)
        val direct = (b - a) / dM
        val up = (1 until n).maxOf { (heights[it] + bulge(it) - a) / x(it) }
        val nu = if (up < direct) {
            (1 until n).maxOf { i -> (heights[i] + bulge(i) - (a * (dM - x(i)) + b * x(i)) / dM) * sqrt(2 * dM / (lambda * x(i) * (dM - x(i)))) }
        } else {
            val down = (1 until n).maxOf { (heights[it] + bulge(it) - b) / (dM - x(it)) }
            val peak = (b - a + down * dM) / (up + down)
            (a + up * peak - (a * (dM - peak) + b * peak) / dM) * sqrt(2 * dM / (lambda * peak * (dM - peak)))
        }
        val edge = if (nu <= -0.78) 0.0 else 6.9 + 20 * log10(sqrt((nu - 0.1) * (nu - 0.1) + 1) + nu - 0.1)
        return edge + (1 - exp(-edge / 6)) * (10 + 0.02 * dM / 1000)
    }

    fun normalCdf(z: Double): Double {
        // Zelen and Severo's approximation, good to 7 decimals.
        val t = 1 / (1 + 0.2316419 * abs(z))
        val p = exp(-z * z / 2) / sqrt(2 * PI) * t * (0.319381530 + t * (-0.356563782 + t * (1.781477937 + t * (-1.821255978 + t * 1.330274429))))
        return if (z >= 0) 1 - p else p
    }
}

/** Scores places for a repeater or a home station, and looks for better ones. */
object SitePlanner {
    data class Site(val lat: Double, val lon: Double, val heightM: Double)
    data class Reach(val to: KnownRepeater, val link: LinkModel.Link)
    /**
     * [score] of 100: up to 40 for how many repeaters it should reach, 30 for how many of them stand on separate sites (so one
     * failure doesn't cut it off), 30 for the directions they cover. [gaps] are the uncovered directions.
     */
    data class Plan(val site: Site, val groundM: Double, val score: Int, val reachPts: Int, val routePts: Int, val directionPts: Int, val links: List<Reach>, val separate: Int, val gaps: List<String>) {
        val good get() = links.filter { it.link.works }
        val grade get() = when { score >= 75 -> "Strong site"; score >= 50 -> "Good site"; score >= 25 -> "Weak site"; else -> "Cut off here" }
    }

    const val RANGE_M = 40_000.0
    /** Repeaters closer together than this count as one site. */
    private const val SAME_SITE_M = 1_000.0

    fun near(known: List<KnownRepeater>, lat: Double, lon: Double, rangeM: Double = RANGE_M, max: Int = 60): List<KnownRepeater> =
        known.filter { it.lat != null && it.lon != null }.map { it to Geo.distanceM(lat, lon, it.lat!!, it.lon!!) }
            .filter { it.second in 30.0..rangeM }.sortedBy { it.second }.take(max).map { it.first }

    fun plan(ground: Ground, site: Site, known: List<KnownRepeater>, radio: LinkModel.Radio): Plan {
        val links = near(known, site.lat, site.lon).map { Reach(it, LinkModel.link(ground, site.lat, site.lon, site.heightM, it.lat!!, it.lon!!, radio.theirHeightM, radio)) }
            .sortedByDescending { it.link.chance }
        val good = links.filter { it.link.works }
        val apart = ArrayList<KnownRepeater>()
        good.forEach { g -> if (apart.none { Geo.distanceM(it.lat!!, it.lon!!, g.to.lat!!, g.to.lon!!) < SAME_SITE_M }) apart += g.to }
        val covered = good.map { (((it.link.bearing + 22.5) % 360) / 45).toInt() }.toSet()
        val reach = (links.sumOf { it.link.chance }.coerceAtMost(5.0) * 8).toInt()
        val routes = apart.size.coerceAtMost(3) * 10
        val dirs = (covered.size.coerceAtMost(5) * 6)
        return Plan(site, ground.at(site.lat, site.lon), reach + routes + dirs, reach, routes, dirs, links, apart.size, (0..7).filter { it !in covered }.map { Geo.compassPoint(it * 45.0) })
    }

    /** What another [extraM] of mast would add: the repeaters that become workable. */
    fun taller(ground: Ground, plan: Plan, extraM: Double, known: List<KnownRepeater>, radio: LinkModel.Radio): Plan =
        plan(ground, plan.site.copy(heightM = plan.site.heightM + extraM), known, radio)

    /** The best-scoring place within [radiusM]: tries the highest points nearby, at least a tenth of the radius apart. Null when none beats [plan]. */
    fun better(ground: Ground, plan: Plan, radiusM: Double, known: List<KnownRepeater>, radio: LinkModel.Radio, tries: Int = 14): Plan? {
        val s = plan.site
        val spots = ArrayList<Triple<Double, Double, Double>>()
        for (ring in 1..8) for (k in 0 until ring * 6) {
            val (la, lo) = Geo.destination(s.lat, s.lon, 360.0 * k / (ring * 6), radiusM * ring / 8)
            spots += Triple(la, lo, ground.at(la, lo))
        }
        val picked = ArrayList<Triple<Double, Double, Double>>()
        for (c in spots.sortedByDescending { it.third }) {
            if (picked.size >= tries) break
            if (picked.none { Geo.distanceM(it.first, it.second, c.first, c.second) < radiusM / 10 }) picked += c
        }
        return picked.map { plan(ground, Site(it.first, it.second, s.heightM), known, radio) }.maxWithOrNull(compareBy({ it.score }, { it.links.sumOf { l -> l.link.chance } }))?.takeIf { it.score > plan.score }
    }

    data class Relay(val site: Site, val first: LinkModel.Link, val second: LinkModel.Link) { val chance get() = minOf(first.chance, second.chance) }

    /** The best place for a repeater between two others: where its weaker link is strongest. */
    fun relay(ground: Ground, a: Site, b: Site, heightM: Double, radio: LinkModel.Radio): Relay? {
        val d = Geo.distanceM(a.lat, a.lon, b.lat, b.lon); val dir = Geo.bearingDeg(a.lat, a.lon, b.lat, b.lon)
        if (d < 200) return null
        fun at(along: Double, side: Double): Site { val p = Geo.destination(a.lat, a.lon, dir, d * along); val q = if (side == 0.0) p else Geo.destination(p.first, p.second, (dir + if (side > 0) 90 else 270) % 360, abs(side) * d); return Site(q.first, q.second, heightM) }
        fun rate(s: Site) = Relay(s, LinkModel.link(ground, s.lat, s.lon, heightM, a.lat, a.lon, a.heightM, radio), LinkModel.link(ground, s.lat, s.lon, heightM, b.lat, b.lon, b.heightM, radio))
        val sites = (1..9).flatMap { i -> (-3..3).map { j -> at(i / 10.0, j / 10.0) } }.sortedByDescending { ground.at(it.lat, it.lon) }.take(24)
        return sites.map(::rate).maxByOrNull { it.chance * 1000 + minOf(it.first.marginDb, it.second.marginDb) }
    }

    /** One line about what would help [link] most, or null when it's fine. */
    fun fix(ground: Ground, from: Site, to: KnownRepeater, link: LinkModel.Link, radio: LinkModel.Radio): String? {
        if (link.works) return null
        for (h in listOf(3.0, 6.0, 10.0, 20.0)) {
            val l = LinkModel.link(ground, from.lat, from.lon, from.heightM + h, to.lat!!, to.lon!!, radio.theirHeightM, radio)
            if (l.works) return "mast:${h.toInt()}"
        }
        val need = -link.marginDb
        return if (need <= 9) "gain:${kotlin.math.ceil(need).toInt().coerceAtLeast(1)}" else "relay"
    }

    // ------------------------------------------------------------------ saved plans

    data class Saved(val name: String, val lat: Double, val lon: Double, val heightM: Double, val score: Int, val timeMs: Long, val sourceKey: String? = null)
    fun decode(s: String?): List<Saved> = runCatching {
        val a = JSONArray(s ?: "[]")
        (0 until a.length()).map { a.getJSONObject(it) }.map { Saved(it.getString("n"), it.getDouble("la"), it.getDouble("lo"), it.getDouble("h"), it.getInt("s"), it.getLong("t"), it.optString("node").takeIf { key -> key.isNotBlank() }) }
    }.getOrDefault(emptyList())
    fun encode(l: List<Saved>): String = JSONArray().also { a -> l.take(50).forEach { a.put(JSONObject().put("n", it.name).put("la", it.lat).put("lo", it.lon).put("h", it.heightM).put("s", it.score).put("t", it.timeMs).put("node", it.sourceKey)) } }.toString()
}

/** The skyline around a place, and which repeaters stand above it. */
object Horizon {
    data class Mark(val to: KnownRepeater, val link: LinkModel.Link, val elevationDeg: Double)
    /** [skyline] is the height of the horizon in degrees above level, one per [STEP] degrees starting north. */
    data class View(val skyline: List<Double>, val marks: List<Mark>)
    const val STEP = 2
    private const val EARTH_M = 6_371_000.0 * 4 / 3

    fun view(ground: Ground, lat: Double, lon: Double, heightM: Double, known: List<KnownRepeater>, radio: LinkModel.Radio): View {
        val eye = ground.at(lat, lon) + heightM
        fun angle(h: Double, d: Double) = Math.toDegrees(atan((h - eye - d * d / (2 * EARTH_M)) / d))
        val sky = (0 until 360 step STEP).map { az ->
            var best = -90.0; var d = 100.0
            while (d <= SitePlanner.RANGE_M) { val (la, lo) = Geo.destination(lat, lon, az.toDouble(), d); best = maxOf(best, angle(ground.at(la, lo), d)); d *= 1.03; }
            best
        }
        val marks = SitePlanner.near(known, lat, lon).map { k ->
            val l = LinkModel.link(ground, lat, lon, heightM, k.lat!!, k.lon!!, radio.theirHeightM, radio)
            Mark(k, l, angle(ground.at(k.lat, k.lon) + radio.theirHeightM, l.distanceM))
        }
        return View(sky, marks.sortedByDescending { it.link.chance })
    }
}
