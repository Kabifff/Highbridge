// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui.screens

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNotNull
import org.highbridge.app.ui.tr
import org.highbridge.sdr.Slot
import org.highbridge.sdr.SpectrumRow
import org.highbridge.sdr.SurveyResult

/** What part of the band is on screen. Positions are 0 to 1 from the left edge. */
internal class BandView(val center: Long, val rate: Int, zoom: Int, focus: Long) {
    val span = rate.toDouble() / zoom
    val from: Double = ((focus - span / 2).coerceIn(center - rate / 2.0, center + rate / 2.0 - span))
    fun hz(x: Float): Long = (from + x * span).toLong()
    fun x(hz: Long): Float = ((hz - from) / span).toFloat()
}

/** The last few hundred rows of the band's picture, newest first, kept in one bitmap that wraps around. */
private class Waterfall {
    val rows = 240
    var bmp: Bitmap? = null
    var next = 0; var center = 0L; var rate = 0
    var last: FloatArray? = null; var floor = -90f
    private var line = IntArray(0)
    fun add(r: SpectrumRow) {
        val n = r.db.size
        val b = bmp?.takeIf { it.width == n && center == r.center && rate == r.rate } ?: Bitmap.createBitmap(n, rows, Bitmap.Config.ARGB_8888).also {
            it.eraseColor(COLORS[0]); bmp = it; next = 0; center = r.center; rate = r.rate; line = IntArray(n); floor = quiet(r.db) }
        floor += (quiet(r.db) - floor) * 0.05f
        for (i in 0 until n) line[i] = COLORS[(((r.db[i] - floor + 4) / RANGE) * 255).toInt().coerceIn(0, 255)]
        next = (next - 1 + rows) % rows
        b.setPixels(line, 0, n, 0, next, n, 1); last = r.db
    }
    private fun quiet(db: FloatArray) = db.sortedArray()[db.size * 3 / 10]
    companion object {
        const val RANGE = 55f
        /** Weak to strong gets steadily lighter, so it also reads without color: night, river blue, gold, cream. */
        val COLORS = IntArray(256) { i ->
            val stops = arrayOf(0f to 0x0B120C, 0.25f to 0x16394A, 0.5f to 0x2B6F8C, 0.75f to 0xF0A030, 1f to 0xFDF6EC)
            val t = i / 255f; val k = stops.indexOfLast { it.first <= t }.coerceAtMost(stops.size - 2); val (a, ca) = stops[k]; val (z, cz) = stops[k + 1]; val f = (t - a) / (z - a)
            fun ch(s: Int) = (((ca shr s) and 255) + (((cz shr s) and 255) - ((ca shr s) and 255)) * f).toInt()
            android.graphics.Color.rgb(ch(16), ch(8), ch(0))
        }
    }
}

/** The live signal strengths across the band, and under them the waterfall. Tap to tune, drag to move along the band. */
@Composable
internal fun BandScope(rows: Flow<SpectrumRow?>, hz: Long, width: Int, zoom: Int, squelchDb: Float?, modifier: Modifier = Modifier, side: Int = 0, onTune: ((Long) -> Unit)? = null, onDrag: ((Long) -> Unit)? = null) {
    val fall = remember { Waterfall() }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(rows) { rows.filterNotNull().collect { fall.add(it); tick++ } }
    val view = { BandView(fall.center, maxOf(1, fall.rate), zoom, hz) }
    val now by rememberUpdatedState(view)
    val tune by rememberUpdatedState(onTune); val drag by rememberUpdatedState(onDrag)
    val text = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFC9D2C2.toInt(); textAlign = Paint.Align.CENTER } }
    val label = tr("Signals across the band, with the latest at the top. Tap to tune.")
    Canvas(modifier.fillMaxWidth().height(260.dp).clip(RoundedCornerShape(12.dp)).semantics { contentDescription = label }
        .pointerInput(Unit) { detectTapGestures { p -> tune?.invoke(now().hz(p.x / size.width)) } }
        .pointerInput(Unit) {
            var moved = 0f
            detectHorizontalDragGestures(onDragStart = { moved = 0f }, onDragEnd = { drag?.invoke((-moved / size.width * now().span).toLong()) }) { c, d -> c.consume(); moved += d }
        }) {
        tick                                                        // redraws when a row arrives
        drawRect(Color(0xFF0B120C))
        val b = fall.bmp ?: return@Canvas
        val v = view()
        val axis = 16.dp.toPx(); val top = size.height * 0.36f
        // Strengths.
        fall.last?.let { db ->
            val lo = ((v.from - (fall.center - fall.rate / 2.0)) / fall.rate * db.size).toInt().coerceIn(0, db.size - 1)
            val n = (v.span / fall.rate * db.size).toInt().coerceIn(2, db.size - lo)
            fun y(d: Float) = top * (1 - ((d - fall.floor + 8) / (Waterfall.RANGE + 12)).coerceIn(0f, 1f))
            val cols = minOf(n, (size.width / 1.5f).toInt().coerceAtLeast(2))
            val line = Path()
            for (c in 0 until cols) {
                var best = -200f
                for (i in lo + c * n / cols until maxOf(lo + c * n / cols + 1, lo + (c + 1) * n / cols)) if (db[i] > best) best = db[i]
                val x = size.width * c / (cols - 1)
                if (c == 0) line.moveTo(x, y(best)) else line.lineTo(x, y(best))
            }
            drawPath(line, Color(0xFF86C986), style = Stroke(1.5.dp.toPx()))
            squelchDb?.let { q ->
                // The slider works on the whole channel's power; a line across the picture is per bin.
                val perBin = q - 10 * kotlin.math.log10(maxOf(1f, width / (fall.rate / db.size.toFloat())))
                drawLine(Color(0xFFF0B048), Offset(0f, y(perBin)), Offset(size.width, y(perBin)), 1.dp.toPx(), pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(8f, 8f)))
            }
        }
        // Waterfall, in two pieces because the bitmap wraps around.
        val y0 = top + axis; val rowH = (size.height - y0) / fall.rows
        val l = ((v.from - (fall.center - fall.rate / 2.0)) / fall.rate * b.width).toInt(); val r = (l + v.span / fall.rate * b.width).toInt()
        drawIntoCanvas { c ->
            val first = fall.rows - fall.next
            c.nativeCanvas.drawBitmap(b, Rect(l, fall.next, r, fall.rows), RectF(0f, y0, size.width, y0 + first * rowH), null)
            if (fall.next > 0) c.nativeCanvas.drawBitmap(b, Rect(l, 0, r, fall.next), RectF(0f, y0 + first * rowH, size.width, size.height), null)
            text.textSize = 10.dp.toPx()
            for (k in 1..3) { val f = k / 4f; c.nativeCanvas.drawText("%.3f".format(v.hz(f) / 1e6), size.width * f, y0 - 4.dp.toPx(), text) }
        }
        // The channel being heard: both sides of the frequency, or one side for USB (1) and LSB (-1).
        if (hz > 0) {
            val a = v.x(hz - if (side > 0) 0 else if (side < 0) width.toLong() else width / 2L) * size.width
            val z = v.x(hz + if (side < 0) 0 else if (side > 0) width.toLong() else width / 2L) * size.width
            drawRect(Color.White.copy(alpha = .16f), Offset(a, 0f), Size(maxOf(2.dp.toPx(), z - a), size.height))
            val m = v.x(hz) * size.width
            drawLine(Color(0xFFF0A030), Offset(m, 0f), Offset(m, size.height), 1.5.dp.toPx())
        }
    }
}

/** How busy each part of the mesh band is: one bar per slot, taller is busier. Tap a bar for its numbers. */
@Composable
internal fun SurveyBars(r: SurveyResult, picked: Slot?, bar: Color, quiet: Color, ink: Color, grid: Color, onPick: (Slot) -> Unit) {
    val best = r.quietest().map { it.index }.toSet()
    val say = tr("How busy each part of the band is")
    Canvas(Modifier.fillMaxWidth().height(170.dp).semantics { contentDescription = say }
        .pointerInput(r) { detectTapGestures { p -> val left = 34.dp.toPx(); r.slots.getOrNull(((p.x - left) / (size.width - left) * r.slots.size).toInt().coerceAtLeast(0))?.let(onPick) } }) {
        val base = size.height - 18.dp.toPx(); val top = 14.dp.toPx(); val h = base - top; val left = 34.dp.toPx()
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.argb((ink.alpha * 255).toInt(), (ink.red * 255).toInt(), (ink.green * 255).toInt(), (ink.blue * 255).toInt()); textSize = 10.dp.toPx() }
        // Square root, so a channel in use 1% of the time can still be seen beside one in use all the time.
        fun up(b: Float) = kotlin.math.sqrt(b.coerceIn(0f, 1f)) * h
        listOf(0.01f to "1%", 0.1f to "10%", 0.5f to "50%", 1f to "100%").forEach { (v, l) ->
            drawLine(grid, Offset(left, base - up(v)), Offset(size.width, base - up(v)), 1f)
            drawIntoCanvas { it.nativeCanvas.drawText(l, 0f, base - up(v) + 4.dp.toPx(), text) }
        }
        val w = (size.width - left) / r.slots.size; val gap = if (w > 6.dp.toPx()) 2.dp.toPx() else w * 0.2f
        r.slots.forEachIndexed { i, s ->
            val x = left + i * w
            if (s.index == picked?.index) drawRect(ink.copy(alpha = .14f), Offset(x, top), Size(w, h))
            if (s.index in best) drawCircle(quiet, 3.dp.toPx(), Offset(x + w / 2, base + 6.dp.toPx()))
            val t = maxOf(up(s.busy), 1.dp.toPx())
            drawRoundRect(bar, Offset(x + gap / 2, base - t), Size(w - gap, t), androidx.compose.ui.geometry.CornerRadius(minOf(3.dp.toPx(), (w - gap) / 2, t)))
        }
        drawIntoCanvas { c ->
            c.nativeCanvas.drawText("%.0f".format(r.band.from / 1e6), left, size.height, text)
            text.textAlign = Paint.Align.RIGHT; c.nativeCanvas.drawText("%.0f MHz".format(r.band.to / 1e6), size.width, size.height, text)
        }
    }
}
