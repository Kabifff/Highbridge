// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import org.highbridge.protocol.meshcore.MeshCoreRadio
import kotlin.math.max

// Line charts of readings over time, and the MeshCore noise floor monitor that draws one. Shared with the desktop,
// web and iPhone apps.

/**
 * A small line chart of [points] (time, value) with the range and the first and last times written around it.
 * [unit] goes after the numbers; [decimals] is how many places to show.
 */
@Composable
fun HistoryChart(title: String, points: List<Pair<Long, Double>>, unit: String, decimals: Int = 0, modifier: Modifier = Modifier) {
    if (points.isEmpty()) return
    val line = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outlineVariant
    val fmt = "%.${decimals}f"
    val lo = points.minOf { it.second }; val hi = points.maxOf { it.second }
    Column(modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Text(tr("now") + " " + fmt.format(points.last().second) + " " + unit, fontSize = 12.sp)
        }
        Box(Modifier.fillMaxWidth().height(110.dp)) {
            Canvas(Modifier.fillMaxWidth().height(110.dp)) {
                val t0 = points.first().first; val t1 = max(points.last().first, t0 + 1)
                val span = if (hi - lo < 1e-9) 1.0 else hi - lo
                fun x(t: Long) = ((t - t0).toFloat() / (t1 - t0)) * size.width
                fun y(v: Double) = size.height - 6f - ((v - lo) / span).toFloat() * (size.height - 12f)
                for (g in 0..2) { val gy = 6f + g * (size.height - 12f) / 2; drawLine(grid, Offset(0f, gy), Offset(size.width, gy), 1f) }
                if (points.size == 1) drawCircle(line, 4f, Offset(size.width / 2, y(points[0].second)))
                else {
                    val path = Path()
                    points.forEachIndexed { i, (t, v) -> if (i == 0) path.moveTo(x(t), y(v)) else path.lineTo(x(t), y(v)) }
                    drawPath(path, line, style = Stroke(width = 2.5f))
                    if (points.size <= 60) points.forEach { (t, v) -> drawCircle(line, 2.5f, Offset(x(t), y(v))) }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(whenLabel(points.first().first), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(tr("low") + " " + fmt.format(lo) + " · " + tr("high") + " " + fmt.format(hi) + " " + unit, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(whenLabel(points.last().first), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun whenLabel(ms: Long): String {
    val z = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault())
    val today = java.time.LocalDate.now()
    return if (z.toLocalDate() == today) "%02d:%02d".format(z.hour, z.minute) else "%d/%d %02d:%02d".format(z.monthValue, z.dayOfMonth, z.hour, z.minute)
}

/**
 * Watches the connected radio's noise floor: reads it every few seconds while switched on and draws it, so a
 * noisy spot or a nearby transmitter shows up. Readings stay in memory only.
 */
@Composable
fun NoiseFloorMonitor(mc: MeshCoreRadio) {
    var on by remember(mc) { mutableStateOf(false) }
    val samples = remember(mc) { mutableStateListOf<Triple<Long, Double, Double?>>() }
    var failed by remember(mc) { mutableStateOf(false) }
    LaunchedEffect(on, mc) {
        while (on && isActive) {
            val s = mc.radioStats()
            if (s?.noiseFloor == null) failed = true
            else { failed = false; samples.add(Triple(System.currentTimeMillis(), s.noiseFloor!!.toDouble(), s.lastRssi?.toDouble())); while (samples.size > 400) samples.removeAt(0) }
            delay(3_000)
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Switch(on, { on = it })
        Column {
            Text(tr("Watch the noise floor"), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Text(tr("Reads the radio's background noise every 3 seconds and draws it. Lower is quieter; a jump means something nearby is transmitting."),
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (failed) Text(tr("This radio's firmware doesn't report its noise floor."), fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
    if (samples.isNotEmpty()) {
        HistoryChart(tr("Noise floor"), samples.map { it.first to it.second }, "dBm")
        val rssi = samples.mapNotNull { s -> s.third?.let { s.first to it } }
        if (rssi.isNotEmpty()) HistoryChart(tr("Last packet's signal"), rssi, "dBm")
        TextButton(onClick = { samples.clear() }) { Text(tr("Clear")) }
    }
}
