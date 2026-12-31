// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.kit

/** Distance circles around you on the map. */
object RangeRings {
    const val KEY = "map-rings"
    /** Kilometres between rings; 0 is off. */
    val STEPS = listOf(0.0, 0.5, 1.0, 2.0, 5.0, 10.0, 25.0)
    /** The saved spacing, or [default] when nothing was chosen. */
    fun step(saved: String?, default: Double = 0.0): Double = saved?.toDoubleOrNull()?.takeIf { it in STEPS } ?: default
    fun metres(step: Double): List<Double> = if (step <= 0) emptyList() else (1..4).map { it * step * 1000 }
    fun label(metres: Double): String = if (metres < 1000) "%.0f m".format(metres) else (metres / 1000).let { if (it % 1.0 == 0.0) "%.0f km".format(it) else "%.1f km".format(it) }
}
