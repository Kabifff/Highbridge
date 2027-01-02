// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.web.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.highbridge.app.pro.Geo
import org.highbridge.app.ui.Aqi
import org.highbridge.app.ui.McContactPermissions
import org.highbridge.app.ui.McRemoteAdminPanel
import org.highbridge.app.ui.Nicknames
import org.highbridge.app.ui.Readings
import org.highbridge.app.ui.theme.protocolColor
import org.highbridge.core.protocol.MeshNode
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.core.protocol.RadioEvent
import org.highbridge.protocol.meshcore.MC
import org.highbridge.protocol.meshcore.MeshCoreRadio
import org.highbridge.protocol.meshtastic.MeshtasticRadio
import org.highbridge.web.Browser
import org.highbridge.web.WebHub
import org.highbridge.web.compat.JFormat

private fun f(fmt: String, vararg args: Any?) = JFormat.format(fmt, *args)

/**
 * Everything known about one node ([key] is "PROTOCOL:id"), with what you can do with it: the web and iPhone twin of
 * the Android and desktop apps' node page. [remoteAdmin] opens a Meshtastic node's settings over the mesh.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NodeDetailsScreen(hub: WebHub, key: String, onBack: () -> Unit, openChat: (String) -> Unit, remoteAdmin: (ProtocolType, String) -> Unit) {
    val nodes by hub.nodes.collectAsState()
    val positions by hub.positions.collectAsState()
    val telemetry by hub.telemetry.collectAsState()
    val routes by hub.routes.collectAsState()
    val radios by hub.radios.collectAsState()
    val settings by hub.store.settings.collectAsState()
    val scope = rememberCoroutineScope()
    val p = WebHub.protocolOf(key) ?: return
    val id = key.substringAfter(':')
    val n = nodes[key]
    val radio = radios[p]
    var results by remember(key) { mutableStateOf<List<Pair<Boolean, String>>>(emptyList()) }
    fun show(ok: Boolean, text: String) { results = listOf(ok to text) }
    fun run(what: String, block: suspend () -> Result<*>) {
        scope.launch { block().fold({ show(true, what) }, { show(false, it.message ?: "Didn't work") }) }
    }

    PageColumn {
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to nodes") }
            Surface(shape = MaterialTheme.shapes.small, color = protocolColor(p).copy(alpha = 0.18f)) {
                Text((n?.shortName?.ifBlank { null } ?: id.takeLast(4)).take(4), Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                    fontWeight = FontWeight.Bold, color = protocolColor(p))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(n?.longName?.ifBlank { null } ?: id, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                SelectionContainer {
                    Text("${WebHub.label(p)} · $id", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            val fav = key in settings.favorites
            IconButton(onClick = { hub.toggleFavorite(key) }) {
                Icon(if (fav) Icons.Filled.Star else Icons.Filled.StarBorder, if (fav) "Remove from favorites" else "Add to favorites",
                    tint = if (fav) Color(0xFFF0A030) else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(10.dp))
        results.forEach { (ok, text) ->
            Text(text, color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }
        if (results.isNotEmpty()) TextButton(onClick = { results = emptyList() }) { Text("Dismiss") }

        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { openChat(hub.dmKey(p, id)) }) {
                Icon(Icons.AutoMirrored.Filled.Chat, null); Spacer(Modifier.width(6.dp)); Text("Message")
            }
            if (radio != null) OutlinedButton(onClick = { run("Traceroute sent. The answer shows below when it arrives.") { hub.traceroute(p, id) } }) {
                Text("Traceroute")
            }
        }
        Spacer(Modifier.height(16.dp))

        val nick = settings.nicknames[key]
        SectionCard("Your name for this node", nick ?: "Only on this device. The node keeps its own name on the mesh.", foldKey = "node:name") {
            var text by remember(key, nick) { mutableStateOf(nick.orEmpty()) }
            if (nick != null) hub.ownName(key)?.takeIf { it.isNotBlank() }?.let {
                Text("Its own name: $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            OutlinedTextField(text, { text = it.take(Nicknames.MAX) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Name") })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { hub.setNickname(key, text) }, enabled = text.trim() != nick.orEmpty()) { Text("Save") }
                if (nick != null) TextButton(onClick = { text = ""; hub.setNickname(key, "") }) { Text("Clear") }
            }
        }

        SectionCard("Details", n?.let { "Heard ${Browser.ago(it.lastHeardMs)}" } ?: "Not heard yet", foldKey = "node:details") {
            val facts = buildList {
                n?.let {
                    add("Last heard" to Browser.ago(it.lastHeardMs))
                    add("Hops away" to if (it.hopsAway <= 0) "direct" else "${it.hopsAway}")
                    it.snr?.let { s -> add("Signal (SNR)" to f("%.1f dB", s)) }
                    it.rssi?.let { r -> add("Signal strength (RSSI)" to "$r dBm") }
                    it.batteryPct?.let { b -> add("Battery" to if (b > 100) "plugged in" else "$b%") }
                    it.voltage?.let { v -> add("Voltage" to f("%.2f V", v)) }
                }
                positions[key]?.let { pos ->
                    add("Position" to f("%.5f, %.5f", pos.lat, pos.lon))
                    add("Grid square" to Geo.maidenhead(pos.lat, pos.lon))
                    Geo.mgrs(pos.lat, pos.lon)?.let { add("MGRS" to it) }
                    add("Position from" to Browser.ago(pos.timeMs))
                }
            }
            if (facts.isEmpty()) Text("Nothing heard from this node yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            facts.forEach { (k, v) ->
                Row {
                    Text(k, Modifier.weight(0.45f).padding(end = 10.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    SelectionContainer(Modifier.weight(0.55f)) { Text(v, style = MaterialTheme.typography.bodyMedium) }
                }
            }
        }

        val readings = telemetry[key].orEmpty()
        val sensors = remember(readings) { hub.latestReadings(key) }
        val aqi = remember(sensors) { Aqi.of(sensors) }
        SectionCard("Telemetry", aqi?.let { Aqi.line(it) } ?: if (readings.isEmpty()) "Readings appear here as the node sends them." else "${readings.size} readings since the app opened",
            foldKey = "node:telemetry") {
            aqi?.let { q ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.size(14.dp).background(Aqi.color(q.value), CircleShape))
                    Text(Aqi.line(q), fontWeight = FontWeight.SemiBold)
                }
            }
            readings.lastOrNull()?.let { t ->
                val bits = listOfNotNull(t.batteryPct?.let { "battery ${if (it > 100) "plugged in" else "$it%"}" }, t.voltage?.let { f("%.2f V", it) },
                    t.channelUtil?.let { f("channel use %.1f%%", it) }, t.airUtilTx?.let { f("airtime %.1f%%", it) },
                    t.temperatureC?.let { f("%.1f °C (%.0f °F)", it, it * 9 / 5 + 32) }, t.humidityPct?.let { f("humidity %.0f%%", it) },
                    t.pressureHpa?.let { f("pressure %.1f hPa", it) })
                if (bits.isNotEmpty()) Text(bits.joinToString(" · "))
                Text("Latest: ${Browser.ago(t.timeMs)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (sensors.isNotEmpty()) {
                Text("Sensor readings", fontWeight = FontWeight.SemiBold)
                sensors.forEach { r ->
                    SelectionContainer { Text(Readings.line(r)) }
                    org.highbridge.app.ui.GasScale(r, org.highbridge.web.Browser.Storage::get) { k, v ->
                        org.highbridge.web.Browser.Storage.set(k, v)
                    }
                }
            }
            Spark("Battery %", readings.mapNotNull { r -> r.batteryPct?.takeIf { it in 0..100 }?.toFloat() }, Color(0xFF2E7D32))
            Spark("Temperature °C", readings.mapNotNull { it.temperatureC }, Color(0xFFD84315))
            Spark("Channel use %", readings.mapNotNull { it.channelUtil }, Color(0xFF1565C0))
            Spark("Voltage", readings.mapNotNull { it.voltage }, Color(0xFF6A1B9A), floor = 3f)
            if (radio is MeshCoreRadio) OutlinedButton(onClick = { run("Telemetry requested") { radio.requestTelemetry(id) } }) { Text("Ask for telemetry") }
        }

        routes[key]?.let { r -> SectionCard("Route", "The latest traceroute", foldKey = "node:route") {
            RouteText(r, nodes)
            val me = radio?.myNodeId?.value.orEmpty()
            var reverse by remember(r) { mutableStateOf(false) }
            if (r.hopsBack.isNotEmpty() || r.snrBack.isNotEmpty()) {
                TextButton(onClick = { reverse = !reverse }) { Text(if (reverse) "Show outbound route" else "Show return route") }
            }
            val ids = if (reverse) listOf(r.destId) + r.hopsBack + me else listOf(me) + r.hops + r.destId
            val path = ids.map { "${r.protocol.name}:$it" }
            NodeGrid(positions.filterKeys { it in path }, path.associateWith { nodes[it]?.longName ?: it }, path)
        } }

        if (radio is MeshtasticRadio) {
            NeighborsCard(radio, id, nodes)
            SectionCard("Meshtastic", "Ignore, stop ignoring, remote admin", foldKey = "node:mt") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { run("Ignored on the radio") { radio.setIgnoredOnRadio(id, true) } }) { Text("Ignore") }
                    OutlinedButton(onClick = { run("No longer ignored") { radio.setIgnoredOnRadio(id, false) } }) { Text("Stop ignoring") }
                    OutlinedButton(onClick = { remoteAdmin(p, id) }) { Text("Remote admin") }
                }
                Text("Remote admin changes this node's settings over the mesh. It only works if the node lists your radio's key as an admin key.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (radio is MeshCoreRadio) MeshCoreContactTools(hub, radio, id, ::show)
    }
}

@Composable
private fun RouteText(r: RadioEvent.Route, nodes: Map<String, MeshNode>) {
    fun name(id: String) = nodes["${r.protocol.name}:$id"]?.let { it.shortName.ifBlank { it.longName } }?.ifBlank { null } ?: id
    val there = listOf("You") + r.hops.map(::name) + name(r.destId)
    Text("Out: " + there.mapIndexed { i, s -> if (i == 0) s else s + (r.snrTowards.getOrNull(i - 1)?.let { f(" (%.1f dB)", it) } ?: "") }.joinToString(" → "))
    if (r.hopsBack.isNotEmpty() || r.snrBack.isNotEmpty()) {
        val back = listOf(name(r.destId)) + r.hopsBack.map(::name) + "You"
        Text("Back: " + back.mapIndexed { i, s -> if (i == 0) s else s + (r.snrBack.getOrNull(i - 1)?.let { f(" (%.1f dB)", it) } ?: "") }.joinToString(" → "))
    }
}

/** The nodes a Meshtastic node hears directly (its neighbor info), with a button to ask for the list. */
@Composable
private fun NeighborsCard(mt: MeshtasticRadio, id: String, nodes: Map<String, MeshNode>) {
    val scope = rememberCoroutineScope()
    val all by mt.neighbors.collectAsState()
    val report = all[id]
    var note by remember(id) { mutableStateOf<String?>(null) }
    SectionCard("Neighbors", report?.let { "${it.neighbors.size} heard directly · ${Browser.ago(it.timeMs)}" } ?: "Who this node hears directly", foldKey = "node:neighbors") {
        Text("From the node's neighbor info module, which has to be on. Nodes answer a request at most every few minutes.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(onClick = { scope.launch { note = mt.requestNeighborInfo(id).exceptionOrNull()?.message ?: "Asked. The list shows here when it answers." } }) {
            Text("Ask for its neighbors")
        }
        note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        report?.neighbors?.sortedByDescending { it.snr ?: -99f }?.forEach { l ->
            Row(Modifier.fillMaxWidth()) {
                Text(nodes["MESHTASTIC:${l.nodeId}"]?.longName?.ifBlank { null } ?: l.nodeId, Modifier.weight(1f))
                Text(l.snr?.let { f("SNR %.1f dB", it) } ?: "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** A tiny line chart of this session's values. */
@Composable
private fun Spark(label: String, values: List<Float>, color: Color, floor: Float? = null) {
    if (values.size < 2) return
    Column {
        Text("$label: " + f("%.1f to %.1f", values.min(), values.max()), style = MaterialTheme.typography.bodySmall)
        Canvas(Modifier.fillMaxWidth().height(48.dp)) {
            // A floor (3 V for a battery) keeps a small dip from filling the whole chart.
            val lo = values.min().let { m -> floor?.let { minOf(it, m) } ?: m }
            val hi = values.max().let { if (it - lo < 0.01f) lo + 1f else it }
            val path = Path()
            values.forEachIndexed { i, v ->
                val x = size.width * i / (values.size - 1)
                val y = size.height * (1 - (v - lo) / (hi - lo))
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, color, style = Stroke(width = 2f))
            drawCircle(color, 3f, Offset(size.width, size.height * (1 - (values.last() - lo) / (hi - lo))))
        }
    }
}

/** MeshCore contact path and permissions, and the repeater, room server and sensor admin shared with the other apps. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MeshCoreContactTools(hub: WebHub, mc: MeshCoreRadio, id: String, show: (Boolean, String) -> Unit) {
    val contacts by mc.contacts.collectAsState()
    val c = contacts[id] ?: return
    val scope = rememberCoroutineScope()
    fun run(what: String, block: suspend () -> Result<*>) { scope.launch { block().fold({ show(true, what) }, { show(false, it.message ?: "Didn't work") }) } }
    val kind = when { c.isRepeater -> "Repeater"; c.isRoom -> "Room server"; c.type == MC.ADV_TYPE_SENSOR -> "Sensor"; else -> "Companion" }
    val path = c.pathHops()?.let { p -> if (p.isEmpty()) "direct path (no repeaters)" else "path through ${p.size} repeater(s): " + p.joinToString(" › ") { MC.hex(it) } }
        ?: "no known path (messages flood)"
    SectionCard("MeshCore contact", "$kind · $path", foldKey = "node:mc") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { run("Path reset. The next message finds a new one.") { mc.resetPath(id) } }) { Text("Reset path") }
            OutlinedButton(onClick = { run("Removed from the radio's contacts") { mc.removeContact(id) } }) { Text("Remove contact") }
        }
        McContactPermissions(mc, id) { text, ok -> show(ok, text) }
    }
    if (c.isRepeater || c.isRoom || c.type == MC.ADV_TYPE_SENSOR) McRemoteAdminPanel(
        mc, id,
        section = { title, subtitle, content -> SectionCard(title, subtitle, foldKey = "node:admin:$title") { content() } },
        notify = { text, ok -> show(ok, text) },
        savedPassword = hub.store.settings.value.repeaterPasswords[id],
        onRememberPassword = { pw -> hub.store.updateSettings { it.copy(repeaterPasswords = if (pw == null) it.repeaterPasswords - id else it.repeaterPasswords + (id to pw)) } },
    )
}
