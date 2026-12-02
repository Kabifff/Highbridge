// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.app.ui.theme.protocolColor

@Composable
fun SimulationScreen() {
    val scope = rememberCoroutineScope()
    val sim = remember { MeshSimulation(scope) }
    val s by sim.state.collectAsState()
    var selected by remember { mutableStateOf(s.nodes.first().id) }
    var body by remember { mutableStateOf("Hello from the virtual mesh!") }
    var privateMessage by remember { mutableStateOf(false) }
    var animate by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(animate) {
        while (animate) { delay(1500); if (!busy) sim.tick() }
    }
    fun send(id: String, message: String, direct: Boolean) {
        if (busy) return
        busy = true
        scope.launch { try { sim.send(id, message, direct) } finally { busy = false } }
    }
    Column(Modifier.fillMaxSize()) {
        ScreenTitle("Simulation", "Offline learning lab · no physical radios or real transmissions")
        ScrollPage {
            SectionCard("Virtual mesh laboratory", "All nodes and messages are fictional. This isolated sandbox uses the real Highbridge bridge engine but never touches real radios, chats, settings or the internet. Leaving this screen discards the session.") {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MeshSimulation.protocols.forEach { p ->
                        FilterChip(selected = p in s.connected, onClick = { sim.setConnected(p, p !in s.connected) },
                            enabled = !busy, label = { Text(p.shortTag + if (p in s.connected) " connected" else " disconnected") })
                    }
                    Spacer(Modifier.weight(1f))
                    OutlinedButton(enabled = !busy, onClick = { animate = false; sim.reset() }) { Text("Reset") }
                }
                val mt = protocolColor(ProtocolType.MESHTASTIC)
                val mc = protocolColor(ProtocolType.MESHCORE)
                val muted = MaterialTheme.colorScheme.outline
                val centerColor = MaterialTheme.colorScheme.primary
                Canvas(Modifier.fillMaxWidth().height(150.dp)) {
                    val mid = Offset(size.width / 2, size.height / 2)
                    for (i in 0..2) {
                        val y = size.height * (i+1)/4
                        val left = Offset(size.width * .13f, y)
                        val right = Offset(size.width * .87f, y)
                        val lc = if (ProtocolType.MESHTASTIC in s.connected) mt else muted
                        val rc = if (ProtocolType.MESHCORE in s.connected) mc else muted
                        drawLine(lc.copy(alpha = .5f), left, mid, strokeWidth = 2.dp.toPx())
                        drawLine(rc.copy(alpha = .5f), right, mid, strokeWidth = 2.dp.toPx())
                        drawCircle(lc, 10.dp.toPx(), left)
                        drawCircle(rc, 10.dp.toPx(), right)
                    }
                    drawCircle(if (s.bridgeEnabled) centerColor else muted, 19.dp.toPx(), mid)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Meshtastic · 3 nodes", color = mt)
                    Text(if (s.bridgeEnabled) "Bridge on" else "Bridge off")
                    Text("MeshCore · 3 nodes", color = mc)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Bridge public channel", Modifier.weight(1f))
                    Switch(s.bridgeEnabled, { sim.setBridge(it) }, enabled = !busy)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Both directions (off: MT → MC only)", Modifier.weight(1f))
                    Switch(s.bidirectional, { sim.setBridge(s.bridgeEnabled, it) }, enabled = !busy)
                }
                Text("Simulated packet loss: ${s.lossPercent}% per hop")
                Slider(s.lossPercent.toFloat(), { sim.setLoss(it.toInt()) }, valueRange = 0f..100f, enabled = !busy)
                Text("Attempts: ${s.attempts}   Dropped: ${s.dropped}   Bridged: ${s.stats.forwardedCount}   Loops blocked: ${s.stats.loopsBlocked}   Bridge errors: ${s.stats.failedCount}")
            }
            SectionCard("Send a virtual message", "Try a public message, repeat it to see deduplication, or send a direct message that must never cross the bridge.") {
                Picker("From", s.nodes.map { it.id to it.longName }, selected) { selected = it }
                OutlinedTextField(body, { body = it.take(500) }, Modifier.fillMaxWidth(), label = { Text("Message") })
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(privateMessage, { privateMessage = it }); Text("Private message (to virtual local node)")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = !busy && body.isNotBlank(), onClick = { send(selected, body, privateMessage) }) { Text("Send") }
                    OutlinedButton(enabled = !busy, onClick = {
                        val node = s.nodes.first { it.protocol == ProtocolType.MESHCORE }
                        send(node.id, "MeshCore checking in!", false)
                    }) { Text("MeshCore check-in") }
                }
            }
            SectionCard("Virtual nodes", "Simulate movement, battery drain and changing signal levels. These coordinates are synthetic and no online maps are loaded.") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(enabled = !busy, onClick = { sim.tick() }) { Text("Advance time") }
                    Spacer(Modifier.width(12.dp)); Text("Animate"); Switch(animate, { animate = it })
                }
                s.nodes.forEach { n ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        ProtocolTag(n.protocol); Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(n.longName)
                            Text("%.5f, %.5f · %d hops".format(n.latitude, n.longitude, n.hopsAway), style = MaterialTheme.typography.bodySmall)
                        }
                        Text("${n.rssi} dBm · ${n.batteryPct}%")
                    }
                }
            }
            SectionCard("Simulated message log", "Newest first. Forwarded messages show the production bridge's sender tag.") {
                if (s.messages.isEmpty()) Text("Send a virtual message to begin.")
                s.messages.takeLast(60).asReversed().forEach { m ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                        ProtocolTag(m.protocol); Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(m.sender + if (m.privateMessage) " · private" else "")
                            Text(m.body, style = MaterialTheme.typography.bodySmall)
                        }
                        Text(m.status, color = if (m.status == "Dropped") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}
