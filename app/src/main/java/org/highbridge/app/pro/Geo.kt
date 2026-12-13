// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.pro

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Distances, bearings and geofence tests. Pure Kotlin so it can be unit-tested. */
object Geo {
    private const val R = 6_371_000.0
    private fun rad(d: Double) = Math.toRadians(d)

    /**
     * Location privacy: snaps a position to the middle of a grid square about [meters] across.
     * The same spot always gives the same answer, so sending it again and again can't be averaged back to the exact point.
     * 0 or less leaves it exact.
     */
    fun fuzz(lat: Double, lon: Double, meters: Int): Pair<Double, Double> {
        if (meters <= 0) return lat to lon
        val dLat = meters / 111_320.0
        val snappedLat = (Math.floor(lat / dLat) + 0.5) * dLat
        val dLon = meters / (111_320.0 * Math.cos(Math.toRadians(snappedLat)).coerceAtLeast(0.01))
        val snappedLon = (Math.floor(lon / dLon) + 0.5) * dLon
        return snappedLat.coerceIn(-90.0, 90.0) to snappedLon
    }

    fun distanceM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = rad(lat2 - lat1); val dLon = rad(lon2 - lon1)
        val a = sin(dLat / 2).let { it * it } + cos(rad(lat1)) * cos(rad(lat2)) * sin(dLon / 2).let { it * it }
        return 2 * R * atan2(sqrt(a), sqrt(1 - a))
    }

    /** Initial bearing from point 1 to point 2, degrees clockwise from true north. */
    fun bearingDeg(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val y = sin(rad(lon2 - lon1)) * cos(rad(lat2))
        val x = cos(rad(lat1)) * sin(rad(lat2)) - sin(rad(lat1)) * cos(rad(lat2)) * cos(rad(lon2 - lon1))
        return (Math.toDegrees(atan2(y, x)) + 360) % 360
    }

    /** The point [distM] metres from (lat, lon) along [bearingDeg]. */
    fun destination(lat: Double, lon: Double, bearingDeg: Double, distM: Double): Pair<Double, Double> {
        val d = distM / 6_371_000.0; val b = rad(bearingDeg); val p1 = rad(lat); val l1 = rad(lon)
        val p2 = kotlin.math.asin(sin(p1) * cos(d) + cos(p1) * sin(d) * cos(b))
        val l2 = l1 + atan2(sin(b) * sin(d) * cos(p1), cos(d) - sin(p1) * sin(p2))
        return Math.toDegrees(p2) to ((Math.toDegrees(l2) + 540) % 360 - 180)
    }

    /** A UTM position: zone 1–60, latitude band letter, metres east and north within the zone. */
    data class Utm(val zone: Int, val band: Char, val easting: Double, val northing: Double) {
        /** Rounded to the metre, as UTM is usually written. (MGRS truncates instead; see [mgrs].) */
        override fun toString() = "%d%c %d %d".format(java.util.Locale.US, zone, band, Math.round(easting), Math.round(northing))
    }

    /**
     * UTM on the WGS84 ellipsoid (Krüger series to the fourth order, millimetre-accurate inside a zone), with the
     * Norway and Svalbard zone exceptions. Null outside 80°S to 84°N, where UTM isn't used.
     */
    fun utm(lat: Double, lon: Double): Utm? {
        if (lat < -80.0 || lat > 84.0 || lon < -180.0 || lon > 180.0) return null
        var zone = ((lon + 180) / 6).toInt().coerceIn(0, 59) + 1
        if (lat >= 56 && lat < 64 && lon >= 3 && lon < 12) zone = 32
        if (lat >= 72) zone = when { lon >= 0 && lon < 9 -> 31; lon >= 9 && lon < 21 -> 33; lon >= 21 && lon < 33 -> 35; lon >= 33 && lon < 42 -> 37; else -> zone }
        val bands = "CDEFGHJKLMNPQRSTUVWXX"
        val band = bands[((lat + 80) / 8).toInt().coerceIn(0, 20)]
        val a = 6378137.0; val f = 1 / 298.257223563; val k0 = 0.9996
        val n = f / (2 - f); val n2 = n * n; val n3 = n2 * n; val n4 = n3 * n
        val aa = a / (1 + n) * (1 + n2 / 4 + n4 / 64)
        val alpha = doubleArrayOf(n / 2 - 2 * n2 / 3 + 5 * n3 / 16 + 41 * n4 / 180, 13 * n2 / 48 - 3 * n3 / 5 + 557 * n4 / 1440,
            61 * n3 / 240 - 103 * n4 / 140, 49561 * n4 / 161280)
        val phi = Math.toRadians(lat); val lam = Math.toRadians(lon - ((zone - 1) * 6 - 180 + 3))
        val e = kotlin.math.sqrt(f * (2 - f))
        val t = kotlin.math.sinh(atanh(sin(phi)) - e * atanh(e * sin(phi)))
        val xi = atan2(t, cos(lam)); val eta = atanh(sin(lam) / kotlin.math.sqrt(1 + t * t))
        var x = eta; var y = xi
        for (j in 1..4) { x += alpha[j - 1] * cos(2 * j * xi) * kotlin.math.sinh(2 * j * eta); y += alpha[j - 1] * sin(2 * j * xi) * kotlin.math.cosh(2 * j * eta) }
        val easting = 500000 + k0 * aa * x
        val northing = k0 * aa * y + if (lat < 0) 10000000.0 else 0.0
        return Utm(zone, band, easting, northing)
    }

    private fun atanh(v: Double) = 0.5 * kotlin.math.ln((1 + v) / (1 - v))

    /**
     * MGRS (the military grid search-and-rescue teams use), e.g. "15T VK 01234 67890" with [digits] = 5 (1 m).
     * Null where [utm] is.
     */
    fun mgrs(lat: Double, lon: Double, digits: Int = 5): String? {
        val u = utm(lat, lon) ?: return null
        val set = (u.zone - 1) % 6
        val colLetters = arrayOf("ABCDEFGH", "JKLMNPQR", "STUVWXYZ")[set % 3]
        val col = colLetters[((u.easting / 100000).toInt() - 1).coerceIn(0, 7)]
        val rowLetters = "ABCDEFGHJKLMNPQRSTUV"
        val rowIndex = (((u.northing / 100000).toInt() % 20) + if (set % 2 == 1) 5 else 0) % 20
        val row = rowLetters[rowIndex]
        val d = digits.coerceIn(1, 5)
        val div = Math.pow(10.0, (5 - d).toDouble())
        val e = ((u.easting % 100000) / div).toInt(); val nn = ((u.northing % 100000) / div).toInt()
        return "%d%c %c%c %0${d}d %0${d}d".format(java.util.Locale.US, u.zone, u.band, col, row, e, nn)
    }

    /** Maidenhead grid locator (the ham "grid square"), e.g. "EN34kw" for [chars] = 6. */
    fun maidenhead(lat: Double, lon: Double, chars: Int = 6): String {
        var x = (lon + 180).coerceIn(0.0, 359.999999); var y = (lat + 90).coerceIn(0.0, 179.999999)
        val sb = StringBuilder()
        sb.append('A' + (x / 20).toInt()).append('A' + (y / 10).toInt())
        x %= 20; y %= 10
        sb.append('0' + (x / 2).toInt()).append('0' + y.toInt())
        x %= 2; y %= 1
        if (chars >= 6) sb.append('a' + (x * 12).toInt()).append('a' + (y * 24).toInt())
        if (chars >= 8) { x = (x * 12) % 1; y = (y * 24) % 1; sb.append('0' + (x * 10).toInt()).append('0' + (y * 10).toInt()) }
        return sb.toString()
    }

    fun compassPoint(deg: Double): String = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")[(((deg + 22.5) % 360) / 45).toInt()]

    fun formatDistance(m: Double, metric: Boolean): String = if (metric) {
        if (m < 1000) "%.0f m".format(m) else "%.1f km".format(m / 1000)
    } else {
        val ft = m * 3.28084
        if (ft < 1000) "%.0f ft".format(ft) else "%.1f mi".format(m / 1609.344)
    }

    /** Ray casting point-in-polygon; polygon as (lat, lon) pairs. */
    fun inPolygon(lat: Double, lon: Double, poly: List<Pair<Double, Double>>): Boolean {
        var inside = false
        var j = poly.lastIndex
        for (i in poly.indices) {
            val (yi, xi) = poly[i]; val (yj, xj) = poly[j]
            if ((yi > lat) != (yj > lat) && lon < (xj - xi) * (lat - yi) / (yj - yi) + xi) inside = !inside
            j = i
        }
        return inside
    }

    /** Shortest distance from a point to a polyline (a "trail"), in metres. Flat-earth approximation per segment. */
    fun distanceToTrailM(lat: Double, lon: Double, trail: List<Pair<Double, Double>>): Double {
        if (trail.isEmpty()) return Double.MAX_VALUE
        if (trail.size == 1) return distanceM(lat, lon, trail[0].first, trail[0].second)
        val kLat = 111_320.0; val kLon = 111_320.0 * cos(rad(lat))
        var best = Double.MAX_VALUE
        for (i in 0 until trail.lastIndex) {
            val ax = (trail[i].second - lon) * kLon; val ay = (trail[i].first - lat) * kLat
            val bx = (trail[i + 1].second - lon) * kLon; val by = (trail[i + 1].first - lat) * kLat
            val dx = bx - ax; val dy = by - ay
            val len2 = dx * dx + dy * dy
            val t = if (len2 == 0.0) 0.0 else (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0)
            val px = ax + t * dx; val py = ay + t * dy
            best = minOf(best, sqrt(px * px + py * py))
        }
        return best
    }

    fun parsePoints(s: String): List<Pair<Double, Double>> = s.split(';').mapNotNull { p ->
        val parts = p.split(',')
        if (parts.size == 2) parts[0].trim().toDoubleOrNull()?.let { a -> parts[1].trim().toDoubleOrNull()?.let { b -> a to b } } else null
    }
}

/** Decides whether a node is inside a geofence. */
object GeofenceRules {
    enum class Kind { CIRCLE, POLYGON, TRAIL }
    fun isInside(kind: Kind, points: List<Pair<Double, Double>>, radiusM: Double, lat: Double, lon: Double): Boolean = when (kind) {
        Kind.CIRCLE -> points.firstOrNull()?.let { Geo.distanceM(it.first, it.second, lat, lon) <= radiusM } ?: false
        Kind.POLYGON -> points.size >= 3 && Geo.inPolygon(lat, lon, points)
        Kind.TRAIL -> Geo.distanceToTrailM(lat, lon, points) <= radiusM
    }
}
