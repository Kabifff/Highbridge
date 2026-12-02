// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.highbridge.app.pro.GeofenceRules.Kind

@Composable
fun GeofenceTool(hub: Hub) {
    val settings by hub.store.settings.collectAsState()
    val nodes by hub.nodes.collectAsState()
    val history by hub.fenceLog.collectAsState()
    val rules = remember(settings.geofences) { DesktopFence.load(settings.geofences) }
    var editing by remember { mutableStateOf(false) }
    SectionCard("Geofences", "Watch positions reported by a consenting mesh node while Highbridge runs. Alerts stay local unless you explicitly create an automation. This is not a safety-critical tracking service; mesh updates may be delayed or lost.") {
        rules.forEach { r ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(r.enabled, { enabled -> hub.saveFences(rules.map { if (it.id == r.id) it.copy(enabled = enabled) else it }) })
                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                    Text(r.name)
                    Text((nodes[r.nodeKey]?.longName ?: r.nodeKey) + " · " + r.kind.name.lowercase(), style = MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick = { hub.saveFences(rules.filter { it.id != r.id }) }) { Text("Delete") }
            }
        }
        Button(enabled = rules.size < 100, onClick = { editing = true }) { Text("New geofence") }
        if (history.isNotEmpty()) { Text("Recent crossings"); history.take(20).forEach { Text(it, style = MaterialTheme.typography.bodySmall) } }
    }
    if (editing) {
        var name by remember { mutableStateOf("") }
        var node by remember { mutableStateOf("") }
        var kind by remember { mutableStateOf(Kind.CIRCLE) }
        var coords by remember { mutableStateOf("") }
        var radius by remember { mutableStateOf("100") }
        var enter by remember { mutableStateOf(true) }
        var exit by remember { mutableStateOf(true) }
        var consent by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf<String?>(null) }
        AlertDialog(onDismissRequest = { editing = false }, title = { Text("New geofence") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it.take(60) }, label = { Text("Name") }, singleLine = true)
                Picker("Node", listOf("" to "Choose a node") + nodes.entries.map { it.key to it.value.longName.ifBlank { it.key } }, node) { node = it }
                Picker("Shape", Kind.entries.map { it to it.name.lowercase().replaceFirstChar { c -> c.uppercase() } }, kind) { kind = it }
                OutlinedTextField(coords, { coords = it.take(5000) }, label = { Text(if (kind == Kind.CIRCLE) "Center: latitude, longitude" else "Latitude, longitude (one point per line)") }, minLines = if (kind == Kind.CIRCLE) 1 else 3)
                if (kind != Kind.POLYGON) OutlinedTextField(radius, { radius = it.take(10) }, label = { Text("Radius / trail buffer (m)") }, singleLine = true)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(enter, { enter = it }); Text("Enter")
                    Checkbox(exit, { exit = it }); Text("Exit")
                }
                Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(consent, { consent = it }); Text("I have permission to monitor this node.") }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            } },
            confirmButton = { TextButton(enabled = consent && node.isNotBlank() && name.isNotBlank() && (enter || exit), onClick = {
                runCatching { DesktopFence(java.util.UUID.randomUUID().toString(), name.trim(), node, kind,
                    DesktopFence.parsePoints(coords), if (kind == Kind.POLYGON) 100.0 else radius.toDouble(), enter = enter, exit = exit) }
                    .onSuccess { hub.saveFences(rules + it); editing = false }
                    .onFailure { error = it.message ?: "Check the coordinates and radius." }
            }) { Text("Save") } }, dismissButton = { TextButton(onClick = { editing = false }) { Text("Cancel") } })
    }
}
