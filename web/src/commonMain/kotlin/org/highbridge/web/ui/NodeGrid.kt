// SPDX-License-Identifier: GPL-3.0-or-later
package org.highbridge.web.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.highbridge.app.pro.Geo
import org.highbridge.web.*
import kotlin.math.roundToInt

/** Offline local projection. Never requests map tiles or transmits a coordinate. */
@Composable
internal fun NodeGrid(
    positions: Map<String, NodePosition>,
    names: Map<String, String>,
    path: List<String> = emptyList(),
    open: ((String) -> Unit)? = null
) {
    val grid = remember(positions) { localGrid(positions.mapValues { it.value.lat to it.value.lon }) }
    if (grid.isEmpty()) {
        Text("No shared positions for this view.")
        return
    }
    val legs = visibleLegs(path, grid)
    val minX = grid.values.minOf { it.east }
    val maxX = grid.values.maxOf { it.east }
    val minY = grid.values.minOf { it.north }
    val maxY = grid.values.maxOf { it.north }
    val colors = MaterialTheme.colorScheme
    var selection by remember(path) { mutableStateOf<String?>(null) }
    val key = selection?.takeIf { it in grid } ?: grid.keys.first()
    fun scale(w: Float, h: Float) = minOf(w / (maxX - minX).coerceAtLeast(1.0),
        h / (maxY - minY).coerceAtLeast(1.0)) * .85
    fun xy(id: String, w: Float, h: Float): Offset {
        val point = grid.getValue(id)
        val factor = scale(w, h)
        return Offset(w/2 + ((point.east - (maxX+minX)/2) * factor).toFloat(),
            h/2 - ((point.north - (maxY+minY)/2) * factor).toFloat())
    }
    fun name(id: String) = names[id]?.ifBlank { id } ?: id
    Text("North ↑ · ${grid.size} located · local grid", style = MaterialTheme.typography.labelLarge)
    Canvas(Modifier.fillMaxWidth().height(225.dp)
        .semantics { contentDescription = "Node map, north up. Select stations with the buttons below." }
        .pointerInput(grid, key) {
            detectTapGestures { tap ->
                val ids = grid.keys.filter { (xy(it, size.width.toFloat(), size.height.toFloat()) - tap).getDistance() < 22.dp.toPx() }
                if (ids.isNotEmpty()) selection = ids[(ids.indexOf(key) + 1) % ids.size]
            }
        }) {
        drawRect(colors.surfaceVariant)
        for (i in 1..7) {
            val x = size.width*i/8
            val y = size.height*i/8
            drawLine(colors.outlineVariant, Offset(x,0f), Offset(x,size.height))
            drawLine(colors.outlineVariant, Offset(0f,y), Offset(size.width,y))
        }
        fun point(id: String) = xy(id, size.width, size.height)
        for ((a,b) in legs) drawLine(colors.primary, point(a), point(b), 3.dp.toPx())
        for (id in grid.keys) drawCircle(colors.primary, 5.dp.toPx(), point(id))
        drawCircle(colors.surface, 10.dp.toPx(), point(key))
        drawCircle(colors.tertiary, 7.dp.toPx(), point(key))
    }
    val ids = grid.keys.toList()
    val pos = positions.getValue(key)
    Text("${name(key)} · ${Geo.maidenhead(pos.lat,pos.lon)}")
    val origin = path.firstOrNull()?.let { positions[it] }
    if (origin != null && path.first() in grid && path.first() != key) {
        val metres = Geo.distanceM(origin.lat, origin.lon, pos.lat, pos.lon)
        val bearing = Geo.bearingDeg(origin.lat, origin.lon, pos.lat, pos.lon)
        if (metres.isFinite() && metres > 0) Text("From ${name(path.first())} · ${Geo.formatDistance(metres,true)} · ${bearing.roundToInt() % 360}°")
    }
    if (path.any { it !in grid }) Text("Missing positions break the route line.", style = MaterialTheme.typography.bodySmall)
    Row {
        TextButton(onClick = { selection = ids[(ids.indexOf(key)+ids.size-1)%ids.size] }, enabled = ids.size > 1) { Text("Previous") }
        TextButton(onClick = { selection = ids[(ids.indexOf(key)+1)%ids.size] }, enabled = ids.size > 1) { Text("Next") }
        if (open != null) TextButton(onClick = { open(key) }) { Text("Details") }
    }
}
