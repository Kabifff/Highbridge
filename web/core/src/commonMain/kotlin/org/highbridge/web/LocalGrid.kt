// SPDX-License-Identifier: GPL-3.0-or-later
package org.highbridge.web

import kotlin.math.*

/** North-up local grid in metres. Unwrap longitude across the largest empty arc. */
data class GridPoint(val east: Double, val north: Double)

fun localGrid(fixes: Map<String, Pair<Double, Double>>): Map<String, GridPoint> {
    val valid = fixes.filterValues { (lat, lon) ->
        lat in -90.0..90.0 && lon in -180.0..180.0 && (lat != 0.0 || lon != 0.0)
    }
    if (valid.isEmpty()) return emptyMap()
    val lons = valid.values.map { it.second }.sorted()
    val split = lons.indices.maxBy { i -> (lons.getOrNull(i + 1) ?: (lons.first() + 360)) - lons[i] }
    val west = lons[(split + 1) % lons.size]
    val mid = (valid.values.minOf { it.first } + valid.values.maxOf { it.first }) / 2
    val metres = 6371000.0 * PI / 180
    return valid.mapValues { (_, fix) ->
        val offset = (fix.second - west + 360) % 360
        GridPoint(offset * metres * cos(mid * PI / 180), (fix.first - mid) * metres)
    }
}

fun visibleLegs(path: List<String>, points: Map<String, GridPoint>) =
    path.zipWithNext().filter { (a, b) -> a in points && b in points && a != b }
