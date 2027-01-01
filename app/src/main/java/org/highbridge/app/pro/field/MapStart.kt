// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.pro.field

import java.util.Locale

/** Where a map opens: on you, else where you last left it, else around the nodes you can see, else the whole world. */
object MapStart {
    /** [rank] orders how good a start is: 0 the world, 1 your nodes, 2 your last view, 3 you. */
    data class View(val lat: Double, val lon: Double, val zoom: Double, val rank: Int)

    val WORLD = View(20.0, 0.0, 2.0, 0)
    const val CLOSE = 13.0
    /** Keyed "map-view" in the app's own notes. */
    const val KEY = "map-view"

    fun pick(me: Pair<Double, Double>?, saved: View?, nodes: List<Pair<Double, Double>>): View =
        me?.let { View(it.first, it.second, CLOSE, 3) } ?: saved ?: middle(nodes)?.let { View(it.first, it.second, 10.0, 1) } ?: WORLD

    /** The middle of [nodes] by median, so one far-off node doesn't pull the map into the sea. 0, 0 means "no position". */
    fun middle(nodes: List<Pair<Double, Double>>): Pair<Double, Double>? {
        val ok = nodes.filter { (la, lo) -> la in -90.0..90.0 && lo in -180.0..180.0 && !(la == 0.0 && lo == 0.0) }
        if (ok.isEmpty()) return null
        return ok.map { it.first }.sorted()[ok.size / 2] to ok.map { it.second }.sorted()[ok.size / 2]
    }

    fun encode(lat: Double, lon: Double, zoom: Double) = "%.5f|%.5f|%.1f".format(Locale.US, lat, lon, zoom)
    fun decode(s: String?): View? {
        val p = s?.split('|')?.map { it.toDoubleOrNull() ?: return null } ?: return null
        return if (p.size == 3 && p[0] in -90.0..90.0 && p[1] in -180.0..180.0 && p[2] in 1.0..22.0) View(p[0], p[1], p[2], 2) else null
    }
}
