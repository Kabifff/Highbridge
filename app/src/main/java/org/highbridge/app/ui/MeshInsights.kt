// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * US Air Quality Index from particle readings, with the EPA's 2024 breakpoints. The EPA's index uses 24-hour averages;
 * from one reading this is an estimate, and it says so.
 */
object Aqi {
    data class Result(val value: Int, val category: String, val pollutant: String)
    private data class Bp(val cLo: Double, val cHi: Double, val iLo: Int, val iHi: Int)
    private val PM25 = listOf(Bp(0.0, 9.0, 0, 50), Bp(9.1, 35.4, 51, 100), Bp(35.5, 55.4, 101, 150), Bp(55.5, 125.4, 151, 200),
        Bp(125.5, 225.4, 201, 300), Bp(225.5, 325.4, 301, 500))
    private val PM10 = listOf(Bp(0.0, 54.0, 0, 50), Bp(55.0, 154.0, 51, 100), Bp(155.0, 254.0, 101, 150), Bp(255.0, 354.0, 151, 200),
        Bp(355.0, 424.0, 201, 300), Bp(425.0, 604.0, 301, 500))
    val CATEGORIES = listOf(50 to "Good", 100 to "Moderate", 150 to "Unhealthy for sensitive groups", 200 to "Unhealthy", 300 to "Very unhealthy", 500 to "Hazardous")

    private fun index(c: Double, table: List<Bp>): Int? {
        if (c < 0 || c.isNaN()) return null
        val bp = table.firstOrNull { c <= it.cHi } ?: return 500
        val lo = maxOf(c, bp.cLo)
        return Math.round((bp.iHi - bp.iLo) / (bp.cHi - bp.cLo) * (lo - bp.cLo) + bp.iLo).toInt()
    }

    /** PM2.5 is truncated to 0.1 µg/m³ and PM10 to whole µg/m³ before the lookup, as the EPA does. */
    // The tiny nudge keeps 9.1 from becoming 9.0999… and truncating to 9.0.
    fun fromPm25(ugm3: Double): Int? = index(kotlin.math.floor(ugm3 * 10 + 1e-9) / 10, PM25)
    fun fromPm10(ugm3: Double): Int? = index(kotlin.math.floor(ugm3 + 1e-9), PM10)
    fun category(aqi: Int): String = CATEGORIES.firstOrNull { aqi <= it.first }?.second ?: "Hazardous"

    /** The worse of the PM2.5 and PM10 indexes, from a node's readings (named "PM2.5" and "PM10"), or null without either. */
    fun of(readings: List<org.highbridge.core.protocol.SensorReading>): Result? {
        val a = readings.firstOrNull { it.name == "PM2.5" }?.value?.let { fromPm25(it) }?.let { it to "PM2.5" }
        val b = readings.firstOrNull { it.name == "PM10" }?.value?.let { fromPm10(it) }?.let { it to "PM10" }
        val worst = listOfNotNull(a, b).maxByOrNull { it.first } ?: return null
        return Result(worst.first, category(worst.first), worst.second)
    }

    /** "US AQI 42 · Good (PM2.5, estimate)" in the app's language. */
    fun line(r: Result): String = tr("US AQI %d · %s (%s, estimate from the latest reading)").format(r.value, tr(r.category), r.pollutant)

    /** The EPA's colour for a category, for a small swatch. */
    fun color(aqi: Int): Color = when {
        aqi <= 50 -> Color(0xFF00E400); aqi <= 100 -> Color(0xFFFFFF00); aqi <= 150 -> Color(0xFFFF7E00)
        aqi <= 200 -> Color(0xFFFF0000); aqi <= 300 -> Color(0xFF8F3F97); else -> Color(0xFF7E0023)
    }
}

/** Which nodes a map shows, by how they were heard and what kind of node they are. */
object MapNodeFilter {
    /** "ALL", "DIRECT" (heard without repeaters) or "RELAYED" (through at least one). */
    val HEARD = listOf("ALL" to "All", "DIRECT" to "Heard directly", "RELAYED" to "Through repeaters")
    /** "ALL", "INFRA" (MeshCore repeaters and room servers) or "PEOPLE" (everyone else). */
    val KINDS = listOf("ALL" to "Every kind", "INFRA" to "Repeaters and rooms", "PEOPLE" to "People and sensors")

    /** MeshCore repeaters and rooms carry " (repeater)" or " (room)" in their name in Highbridge's node list. */
    fun isInfrastructure(longName: String): Boolean = longName.endsWith(" (repeater)") || longName.endsWith(" (room)")

    fun keep(hops: Int?, longName: String, heard: String, kind: String): Boolean {
        val okHeard = when (heard) { "DIRECT" -> hops == 0; "RELAYED" -> hops != null && hops > 0; else -> true }
        val okKind = when (kind) { "INFRA" -> isInfrastructure(longName); "PEOPLE" -> !isInfrastructure(longName); else -> true }
        return okHeard && okKind
    }

    /** How many filters are narrowing the map, for the Filters button. */
    fun count(heard: String, kind: String, vararg switches: Boolean): Int = (if (heard != "ALL") 1 else 0) + (if (kind != "ALL") 1 else 0) + switches.count { it }
}

/** How far away the nodes you know are, in hops: Meshtastic shows the same as a histogram. */
object HopHistogram {
    /** Counts for "direct", 1 … 6, "7+" and "unknown", in that order (labels from [labels]). */
    fun counts(hops: List<Int?>): List<Int> {
        val c = IntArray(9)
        hops.forEach { h -> c[when { h == null || h < 0 -> 8; h >= 7 -> 7; else -> h }]++ }
        return c.toList()
    }
    fun labels(): List<String> = listOf(tr("direct"), "1", "2", "3", "4", "5", "6", "7+", tr("unknown"))

    /** "38 nodes · 12 direct · 2.1 hops on average". */
    fun summary(hops: List<Int?>): String {
        val known = hops.filterNotNull().filter { it >= 0 }
        val avg = if (known.isEmpty()) null else known.average()
        return listOfNotNull(tr("%d nodes").format(hops.size), tr("%d direct").format(known.count { it == 0 }),
            avg?.let { tr("%.1f hops on average").format(it) }).joinToString(" · ")
    }
}

/** Bars for [HopHistogram], one row per hop count, so it reads on a phone and on a desktop. */
@Composable
fun HopHistogramBars(hops: List<Int?>, barColor: Color = MaterialTheme.colorScheme.primary) {
    val counts = HopHistogram.counts(hops)
    val labels = HopHistogram.labels()
    val max = (counts.maxOrNull() ?: 0).coerceAtLeast(1)
    // Rows up to the farthest hop count anyone is at; "unknown" only when there are some.
    val last = (0..7).lastOrNull { counts[it] > 0 } ?: 0
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        counts.forEachIndexed { i, n ->
            if ((i in (last + 1)..7) || (i == 8 && n == 0)) return@forEachIndexed
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(labels[i], Modifier.width(64.dp), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Box(Modifier.weight(1f).height(14.dp)) {
                    Box(Modifier.fillMaxWidth(n.toFloat() / max).fillMaxHeight().background(barColor, RoundedCornerShape(3.dp)))
                }
                Text("$n", Modifier.width(32.dp), fontSize = 12.sp)
            }
        }
    }
}
