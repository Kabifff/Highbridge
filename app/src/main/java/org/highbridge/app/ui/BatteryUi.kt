// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.highbridge.app.pro.BatteryEstimator
import org.highbridge.app.pro.BatteryEstimator.Source

private val GREEN = Color(0xFF2E9E5B); private val AMBER = Color(0xFFE0A100); private val RED = Color(0xFFD83B3B)

/** A little battery: filled to the charge, with a lightning bolt while charging, a plug with no battery, a sun on solar. */
@Composable
fun BatteryGlyph(state: BatteryEstimator.State, modifier: Modifier = Modifier, width: Dp = 30.dp) {
    val outline = MaterialTheme.colorScheme.onSurface
    val pct = state.percent
    val fillColor = when { pct == null -> outline.copy(alpha = 0.3f); pct <= 15 -> RED; pct <= 40 -> AMBER; else -> GREEN }
    val bolt = MaterialTheme.colorScheme.surface
    Canvas(modifier.size(width, width * 0.5f)) {
        val sw = size.height * 0.1f
        val nub = size.width * 0.08f
        val body = Size(size.width - nub - sw, size.height - sw)
        drawRoundRect(outline, Offset(sw / 2, sw / 2), body, CornerRadius(size.height * 0.18f), style = Stroke(sw))
        drawRoundRect(outline, Offset(size.width - nub - sw / 2, size.height * 0.3f), Size(nub, size.height * 0.4f), CornerRadius(nub / 2))
        val inner = sw * 1.6f
        val frac = when { state.noBattery -> 1f; pct == null -> 0f; else -> (pct / 100f).coerceIn(0.04f, 1f) }
        drawRoundRect(if (state.noBattery) outline.copy(alpha = 0.35f) else fillColor, Offset(inner, inner),
            Size((body.width - 2 * inner + sw) * frac, body.height - 2 * inner + sw), CornerRadius(size.height * 0.08f))
        if (state.charging || state.source == Source.PLUGGED_IN || state.noBattery) {
            // A lightning bolt in the middle.
            val cx = body.width / 2 + sw / 2; val cy = size.height / 2; val h = size.height * 0.78f; val w = h * 0.55f
            val p = Path().apply {
                moveTo(cx + w * 0.15f, cy - h / 2); lineTo(cx - w * 0.45f, cy + h * 0.08f); lineTo(cx - w * 0.02f, cy + h * 0.08f)
                lineTo(cx - w * 0.15f, cy + h / 2); lineTo(cx + w * 0.45f, cy - h * 0.08f); lineTo(cx + w * 0.02f, cy - h * 0.08f); close()
            }
            drawPath(p, bolt); drawPath(p, outline, style = Stroke(sw * 0.6f))
        }
    }
}

/** "Charging · full in about 2 h 10 min", "On battery · about 3 days left", "Plugged in · no battery". */
fun batteryLine(s: BatteryEstimator.State): String {
    val src = when (s.source) {
        Source.PLUGGED_IN -> tr("Plugged in")
        Source.SOLAR -> tr("Solar")
        Source.CHARGING -> tr("Charging")
        Source.BATTERY -> tr("On battery")
        Source.UNKNOWN -> tr("Battery")
    }
    return when {
        s.noBattery -> tr("Plugged in") + " · " + tr("no battery")
        s.full -> "$src · " + tr("full")
        s.charging -> listOfNotNull(src, if (s.source == Source.PLUGGED_IN || s.source == Source.SOLAR) tr("charging") else null,
            s.minutesToFull?.let { tr("full in about") + " " + BatteryEstimator.duration(it) }).joinToString(" · ")
        s.settling -> "$src · " + tr("settling after charging")
        s.hoursLeft != null -> "$src · " + tr("about") + " " + BatteryEstimator.duration((s.hoursLeft * 60).toInt()) + " " + tr("left")
        else -> src
    }
}

/** The battery, its percentage and a one-line status; tap for details and settings. */
@Composable
fun BatteryBadge(state: BatteryEstimator.State?, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    if (state == null) return
    Row(modifier.let { m -> onClick?.let { m.clickable(onClick = it) } ?: m }, verticalAlignment = Alignment.CenterVertically) {
        BatteryGlyph(state)
        Spacer(Modifier.width(6.dp))
        state.percent?.let { Text("$it%", fontWeight = FontWeight.SemiBold, fontSize = 13.sp) }
        if (state.source == Source.SOLAR) Text(" ☀", fontSize = 13.sp)
        Spacer(Modifier.width(6.dp))
        Text(batteryLine(state), Modifier.weight(1f, fill = false), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
    }
}

/** Details of the estimate and the settings that make it more accurate. */
@Composable
fun BatterySettingsDialog(radioName: String, state: BatteryEstimator.State?, settings: BatteryEstimator.Settings,
                          onSave: (BatteryEstimator.Settings) -> Unit, onDismiss: () -> Unit) {
    var hint by remember { mutableStateOf(settings.hint) }
    var cap by remember { mutableStateOf(if (settings.capacityMah > 0) settings.capacityMah.toString() else "") }
    var ma by remember { mutableStateOf(if (settings.chargeMa > 0) settings.chargeMa.toString() else "") }
    var measured by remember { mutableStateOf("") }
    var calibration by remember { mutableStateOf(settings.calibration) }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(tr("Battery") + " · " + radioName, fontSize = 17.sp) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).widthIn(max = 460.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                state?.let { s ->
                    Row(verticalAlignment = Alignment.CenterVertically) { BatteryGlyph(s, width = 40.dp); Spacer(Modifier.width(8.dp)); Text(batteryLine(s)) }
                    Text(listOfNotNull(
                        s.percent?.let { tr("Highbridge's estimate") + ": $it%" },
                        s.radioPercent?.let { tr("The radio's own figure") + ": " + if (it > 100) tr("plugged in") else "$it%" },
                        s.voltage?.let { tr("Battery voltage") + ": " + "%.2f V".format(it) },
                        s.chargeRatePerHour?.let { tr("Charging at about") + " " + "%.0f".format(it) + " % " + tr("per hour") + " (" + tr("from") + " " + tr(s.rateSource ?: "") + ")" },
                    ).joinToString("\n"), fontSize = 13.sp)
                }
                Text(tr("Radios turn voltage into a percentage, but a charger lifts the voltage, so they show full hours early and drop when unplugged. Highbridge follows how much charge really went in instead, and learns your radio's charge speed after each charge."),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(tr("What powers this radio?"), fontWeight = FontWeight.SemiBold)
                WrapRow {
                    listOf(BatteryEstimator.Hint.AUTO to "Work it out", BatteryEstimator.Hint.BATTERY to "Battery, charged by USB",
                        BatteryEstimator.Hint.SOLAR to "Battery and solar panel", BatteryEstimator.Hint.NO_BATTERY to "No battery").forEach { (h, l) ->
                        FilterChip(hint == h, { hint = h }, label = { Text(tr(l)) })
                    }
                }
                Text(tr("For a better estimate from the first charge (optional)"), fontWeight = FontWeight.SemiBold)
                WrapRow {
                    OutlinedTextField(cap, { cap = it.filter { c -> c.isDigit() }.take(6) }, Modifier.width(170.dp), singleLine = true, label = { Text(tr("Battery mAh")) })
                    OutlinedTextField(ma, { ma = it.filter { c -> c.isDigit() }.take(5) }, Modifier.width(170.dp), singleLine = true, label = { Text(tr("Charger mA")) })
                }
                Text(tr("The battery's size is printed on it. The charge current is in the board's specs (often 100 to 500 mA)."), fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(tr("Voltage reads wrong? Measure the battery with a multimeter and type what it says"), fontWeight = FontWeight.SemiBold)
                WrapRow {
                    OutlinedTextField(measured, { measured = it.take(5) }, Modifier.width(170.dp), singleLine = true, label = { Text(tr("Measured volts")) })
                    val raw = state?.voltage?.div(settings.calibration)
                    TextButton(enabled = raw != null && measured.replace(',', '.').toFloatOrNull()?.let { it in 2.5f..4.5f } == true, onClick = {
                        calibration = (measured.replace(',', '.').toFloat() / raw!!).coerceIn(0.5f, 2f); measured = ""
                    }) { Text(tr("Calibrate")) }
                    if (calibration != 1f) TextButton(onClick = { calibration = 1f }) { Text(tr("Reset")) }
                }
                if (calibration != 1f) Text(tr("Correction") + ": ×" + "%.3f".format(calibration), fontSize = 12.sp)
            }
        },
        confirmButton = { TextButton(onClick = {
            onSave(BatteryEstimator.Settings(hint, cap.toIntOrNull() ?: 0, ma.toIntOrNull() ?: 0, calibration)); onDismiss()
        }) { Text(tr("Save")) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel")) } })
}

/** Children left to right, wrapping onto new lines. */
@Composable
fun WrapRow(content: @Composable () -> Unit) {
    androidx.compose.ui.layout.Layout(content) { ms, c ->
        val gap = 8.dp.roundToPx(); val maxW = if (c.hasBoundedWidth) c.maxWidth else Int.MAX_VALUE
        val ps = ms.map { it.measure(c.copy(minWidth = 0, minHeight = 0)) }
        val rows = mutableListOf<MutableList<androidx.compose.ui.layout.Placeable>>(); var cur = mutableListOf<androidx.compose.ui.layout.Placeable>(); var w = 0
        ps.forEach { p -> if (cur.isNotEmpty() && w + gap + p.width > maxW) { rows += cur; cur = mutableListOf(); w = 0 }; w += (if (cur.isEmpty()) 0 else gap) + p.width; cur += p }
        if (cur.isNotEmpty()) rows += cur
        val hs = rows.map { r -> r.maxOf { it.height } }
        val width = rows.maxOfOrNull { r -> r.sumOf { it.width } + gap * (r.size - 1) }?.coerceAtMost(maxW) ?: 0
        layout(width, hs.sum() + gap * (rows.size - 1).coerceAtLeast(0)) {
            var y = 0
            rows.forEachIndexed { i, r -> var x = 0; r.forEach { p -> p.place(x, y + (hs[i] - p.height) / 2); x += p.width + gap }; y += hs[i] + gap }
        }
    }
}
