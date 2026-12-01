// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.highbridge.app.pro.PowerSaving
import org.highbridge.core.protocol.MeshRadio
import org.highbridge.core.protocol.ProtocolType

/**
 * Power plans for a radio (Meshtastic or MeshCore), with a preview of exactly what changes, plus the
 * low-battery automatic switch. Shared by the Android and Windows apps.
 */
@Composable
fun RadioPowerPanel(
    radio: MeshRadio,
    notify: (String, Boolean) -> Unit,
    guardOn: Boolean,
    guardPct: Int,
    onGuard: (Boolean, Int) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var plan by remember { mutableStateOf(PowerSaving.Plan.LONGEST) }
    var deepSleep by remember { mutableStateOf(false) }
    var gpsOff by remember { mutableStateOf(false) }
    var lowerTx by remember { mutableStateOf(false) }
    var stopRelay by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<PowerSaving.Prepared?>(null) }
    val mt = radio.protocol == ProtocolType.MESHTASTIC
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        PowerSaving.Plan.entries.forEach { p ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                RadioButton(plan == p, { plan = p })
                Column(Modifier.weight(1f)) {
                    Text(tr(p.title), fontWeight = FontWeight.SemiBold)
                    Text(tr(if (mt) p.summary else when (p) {
                        PowerSaving.Plan.LONGEST -> "No extra delivery receipts, GPS once an hour."
                        PowerSaving.Plan.BALANCED -> "GPS every 15 minutes."
                        PowerSaving.Plan.STANDARD -> "Leaves the radio as it is."
                    }), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Text(tr("Also, if you want"), fontWeight = FontWeight.SemiBold, modifier = Modifier.fillMaxWidth())
        Check(tr("Turn the GPS off"), gpsOff) { gpsOff = it }
        Check(tr("Lower transmit power to 17 dBm (shorter range)"), lowerTx) { lowerTx = it }
        Check(tr(if (mt) "Stop relaying other people's messages (Client Mute)" else "Stop repeating other radios' packets"), stopRelay) { stopRelay = it }
        if (mt) Check(tr("Deep power saving: Bluetooth stops answering while the radio sleeps (for solar or unattended radios, not ones you use with a phone or computer)"),
            deepSleep, enabled = plan == PowerSaving.Plan.LONGEST) { deepSleep = it }
        Button(onClick = {
            preview = PowerSaving.prepare(radio, plan, PowerSaving.Options(deepSleep = deepSleep && mt, gpsOff = gpsOff, txPowerDbm = if (lowerTx) 17 else null, stopRelaying = stopRelay))
        }) { Text(tr("Review and apply")) }

        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text(tr("Save the radio's battery automatically"), fontWeight = FontWeight.SemiBold)
                Text(tr("When a connected radio's battery drops to this level, switch it to the longest battery life plan. It can switch again after a charge."),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(guardOn, { onGuard(it, guardPct) })
        }
        if (guardOn) Row(verticalAlignment = Alignment.CenterVertically) {
            var pct by remember(guardPct) { mutableStateOf(guardPct.toString()) }
            OutlinedTextField(pct, { v -> pct = v.filter { it.isDigit() }.take(2); pct.toIntOrNull()?.takeIf { it in 5..80 }?.let { onGuard(true, it) } },
                Modifier.width(150.dp), singleLine = true, label = { Text(tr("At (%)")) })
        }
    }
    preview?.let { p ->
        AlertDialog(onDismissRequest = { preview = null },
            title = { Text(tr("Apply this power plan?")) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (p.changes.isEmpty()) Text(tr("The radio already uses these settings.")) else p.changes.forEach { Text("• $it", fontSize = 13.sp) }
                    if (mt && p.changes.isNotEmpty()) Text(tr("The radio may restart to use them; Highbridge reconnects by itself."), fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = { TextButton(onClick = {
                preview = null
                scope.launch { p.apply().fold({ notify(tr("Power plan applied"), true) }, { notify(it.message ?: tr("Didn't work"), false) }) }
            }, enabled = p.changes.isNotEmpty()) { Text(tr("Apply")) } },
            dismissButton = { TextButton(onClick = { preview = null }) { Text(tr("Cancel")) } })
    }
}

@Composable
private fun Check(label: String, value: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Checkbox(value, onChange, enabled = enabled)
        Text(label, fontSize = 13.sp, modifier = Modifier.weight(1f),
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f))
    }
}
