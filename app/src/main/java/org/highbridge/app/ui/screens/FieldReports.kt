// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.highbridge.app.HighbridgeApp
import org.highbridge.app.data.NodeEntity
import org.highbridge.app.pro.field.*
import org.highbridge.core.protocol.MeshNode
import org.highbridge.core.protocol.ProtocolType

@Composable
fun QsoLogTool() = FieldPage("Contact logbook") {
    val log = remember { LocalQsoLog(File(HighbridgeApp.instance.filesDir, "qso-log.json")) }
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf<List<Qso>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var call by rememberSaveable { mutableStateOf("") }
    var frequency by rememberSaveable { mutableStateOf("146.52") }
    var mode by rememberSaveable { mutableStateOf("FM") }
    var sent by rememberSaveable { mutableStateOf("59") }
    var received by rememberSaveable { mutableStateOf("59") }
    LaunchedEffect(log) {
        runCatching { withContext(Dispatchers.IO) { log.load() } }
            .onSuccess { entries = it }
            .onFailure { error = "Cannot read the saved log. No contacts have been overwritten." }
    }
    FieldCard("New contact", "Saved on this device with the current UTC time. No radio transmission.") {
        OutlinedTextField(call, { call = it.uppercase(Locale.ROOT).take(20) }, Modifier.fillMaxWidth(),
            label = { Text("Call sign") }, singleLine = true, enabled = !busy)
        OutlinedTextField(frequency, { frequency = it.take(20) }, Modifier.fillMaxWidth(),
            label = { Text("Frequency (MHz)") }, singleLine = true, enabled = !busy)
        FieldPicker("Mode", QsoExport.modes.map { it to it }, mode) { mode = it }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(sent, { sent = it.take(8) }, Modifier.weight(1f), label = { Text("Sent RST") }, singleLine = true)
            OutlinedTextField(received, { received = it.take(8) }, Modifier.weight(1f), label = { Text("Received RST") }, singleLine = true)
        }
        Button(enabled = entries != null && !busy && call.isNotBlank(), onClick = {
            val item = Qso(call.trim(), frequency.trim().replace(',', '.').toDoubleOrNull() ?: Double.NaN, mode,
                sent.trim().uppercase(Locale.ROOT), received.trim().uppercase(Locale.ROOT))
            busy = true
            scope.launch {
                try {
                    QsoExport.validate(item)
                    entries = withContext(Dispatchers.IO) { log.append(item) }
                    call = ""
                    error = null
                } catch (e: IllegalArgumentException) {
                    error = e.message
                } catch (e: Exception) {
                    error = "Could not save contact."
                } finally {
                    busy = false
                }
            }
        }) { Text(if (busy) "Saving…" else "Log contact") }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
    val saved = entries ?: return@FieldPage
    FieldCard("Recent contacts", "${saved.size} contacts · ${saved.distinctBy { it.call }.size} unique call signs") {
        ExportButton("Export ADIF", "highbridge-log.adi", "application/octet-stream", saved.isNotEmpty() && !busy) {
            QsoExport.adif(saved)
        }
        saved.takeLast(100).asReversed().forEach { q ->
            HorizontalDivider()
            Text("${q.call} · ${q.mhz} MHz · ${q.mode} · ${q.sent}/${q.received}")
            Text(q.time.toString(), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
fun NodeDiagnostics() = FieldPage("Node diagnostics") {
    val stream = remember { HighbridgeApp.instance.db.dao().nodes() }
    val live by stream.collectAsState(emptyList())
    var frozen by remember { mutableStateOf<List<NodeEntity>?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var coords by remember { mutableStateOf(false) }
    var low by rememberSaveable { mutableStateOf(false) }
    var weak by rememberSaveable { mutableStateOf(false) }
    val nodes = remember(live, frozen, query, low, weak) {
        val hidden = live.filter { it.ignored }.map { it.key }.toSet()
        (frozen ?: live).filter { n ->
            !n.ignored && n.key !in hidden && (!low || (n.battery ?: 101) <= 20) && (!weak || (n.rssi ?: 0) <= -110) &&
                listOf(n.key, n.longName, n.shortName).any { it.contains(query.trim(), ignoreCase = true) }
        }.sortedByDescending { it.lastHeardMs }
    }
    FieldCard("Network health", "${nodes.size} matching nodes. Export includes names, IDs and timestamps.") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Freeze snapshot", Modifier.weight(1f))
            Switch(frozen != null, { frozen = if (it) live else null })
        }
        OutlinedTextField(query, { query = it.take(100) }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("Name, node ID or protocol") })
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(low, { low = it })
            Text("Low battery (≤20%) · ${nodes.count { (it.battery ?: 101) <= 20 }}")
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(weak, { weak = it })
            Text("Weak signal (≤−110 dBm) · ${nodes.count { (it.rssi ?: 0) <= -110 }}")
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(coords, { coords = it })
            Text("Include coordinates in CSV")
        }
        ExportButton("Export node CSV", "highbridge-nodes.csv", "text/csv", nodes.isNotEmpty()) {
            NodeReport.csv(nodes.map { n ->
                MeshNode(n.id, n.shortName, n.longName, ProtocolType.valueOf(n.protocol), rssi = n.rssi, snr = n.snr,
                    hopsAway = n.hops ?: 0, batteryPct = n.battery, latitude = n.lat, longitude = n.lon, lastHeardMs = n.lastHeardMs)
            }, coords)
        }
        if (nodes.size > 100) Text("Showing the latest 100. CSV includes all matches.")
        nodes.take(100).forEach { n ->
            HorizontalDivider()
            Text(n.longName.ifBlank { n.id }, style = MaterialTheme.typography.titleMedium)
            Text("${n.protocol} · ${n.rssi ?: "—"} dBm · ${n.snr ?: "—"} dB SNR · ${n.battery ?: "—"}% · ${n.hops ?: "—"} hops")
        }
    }
}
