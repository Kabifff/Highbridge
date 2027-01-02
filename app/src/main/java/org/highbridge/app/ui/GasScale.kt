// SPDX-License-Identifier: GPL-3.0-or-later
package org.highbridge.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import org.highbridge.core.protocol.SensorReading

/** The scale supplements the spoken numeric reading and band. It is not a health rating. */
@Composable
fun GasScale(r: SensorReading, load: (String) -> String?, save: (String, String) -> Unit) {
    if (Readings.gasBand(r) == null) return
    val limits = Readings.gasLimits(r.name) ?: return
    val key = if (r.name == "VOC index") "voc-scale" else "nox-scale"
    var expanded by remember(key) { mutableStateOf(load(key) == "open") }
    val colors = listOf(Color(0xFF35866E), Color(0xFFD0A02E), Color(0xFFCA6627), Color(0xFFAF3544))
    val stops = listOf(0f) + limits.map { it / 500f } + 1f
    val gradient = colors.flatMapIndexed { i, c ->
        listOf((stops[i] + 0.005f) to c, (stops[i + 1] - 0.005f) to c)
    }.toTypedArray()
    Canvas(Modifier.fillMaxWidth().height(24.dp)) {
        drawRect(Brush.horizontalGradient(*gradient, startX = size.height/2, endX = size.width - size.height/2), topLeft = Offset(size.height/2,size.height/3),
            size = androidx.compose.ui.geometry.Size((size.width - size.height).coerceAtLeast(0f),size.height/3))
        val at = Offset((size.width - size.height) * (r.value.toFloat() / 500f) + size.height/2, center.y)
        drawCircle(Color.Black, size.height * .33f, at)
        drawCircle(Color.White, size.height * .23f, at)
    }
    TextButton(onClick = {
        expanded = !expanded
        save(key, if (expanded) "open" else "closed")
    }) { Text(if (expanded) "Hide index bands" else "Show index bands") }
    if (expanded) {
        Text("Relative gas index · 1–500", style = MaterialTheme.typography.labelMedium)
        listOf("Normal","Moderate","High","Very high").forEachIndexed { i, label ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(tr(label))
                Text("${if (i == 0) 1 else limits[i-1] + 1}–${limits.getOrElse(i) { 500 }}")
            }
        }
    }
}
