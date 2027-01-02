// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.highbridge.app.pro.Geo
import org.highbridge.app.ui.theme.protocolColor
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.core.protocol.RadioEvent
import org.highbridge.protocol.meshcore.MeshCoreRadio
import org.highbridge.protocol.meshtastic.MeshtasticRadio

/** Everything known about one node, with the actions that apply to it. */
@Composable
fun NodeDetails(hub: Hub, nav: Nav, key: String, onClose: () -> Unit) {
    val nodes by hub.nodes.collectAsState()
    val positions by hub.positions.collectAsState()
    val telemetry by hub.telemetry.collectAsState()
    val routes by hub.routes.collectAsState()
    val radios by hub.radios.collectAsState()
    val settings by hub.store.settings.collectAsState()
    val scope = rememberCoroutineScope()
    val n = nodes[key]
    val p = runCatching { ProtocolType.valueOf(key.substringBefore(':')) }.getOrNull() ?: return
    val id = key.substringAfter(':')
    val radio = radios[p]
    var results by remember(key) { mutableStateOf<List<Pair<Boolean, String>>>(emptyList()) }
    fun run(what: String, block: suspend () -> Result<*>) {
        scope.launch { results = listOf(block().fold({ true to what }, { false to (it.message ?: "Didn't work") })) }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Surface(shape = MaterialTheme.shapes.small, color = protocolColor(p).copy(alpha = 0.18f)) {
                Text((n?.shortName?.ifBlank { null } ?: id.takeLast(4)).take(4), Modifier.padding(horizontal = 8.dp, vertical = 6.dp), fontWeight = FontWeight.Bold, color = protocolColor(p))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                RawText(n?.longName?.ifBlank { null } ?: id, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Row(verticalAlignment = Alignment.CenterVertically) { ProtocolTag(p); Spacer(Modifier.width(6.dp)); SelectionContainer { Text(id, fontSize = 12.sp, fontFamily = FontFamily.Monospace) } }
            }
            val fav = key in settings.favorites
            IconButton(onClick = {
                hub.store.updateSettings { it.copy(favorites = if (fav) it.favorites - key else it.favorites + key) }
                (radio as? MeshtasticRadio)?.let { mt -> scope.launch { mt.setFavoriteOnRadio(id, !fav) } }
            }) { Icon(if (fav) Icons.Default.Star else Icons.Default.StarBorder, if (fav) "Remove from favorites" else "Add to favorites", tint = if (fav) Color(0xFFF0A030) else MaterialTheme.colorScheme.onSurfaceVariant) }
            IconButton(onClick = onClose) { Icon(Icons.Default.Close, "Close") }
        }
        if (results.isNotEmpty()) ResultLines(results)

        if (radio?.myNodeId?.value != id) SectionCard("Your name for this node", "Only on this computer. The node keeps its own name on the mesh.", foldKey = "node:name",
            summary = settings.nicknames[key] ?: tr("Only on this computer. The node keeps its own name on the mesh.")) {
            val current = settings.nicknames[key]
            var nick by remember(key, current) { mutableStateOf(current.orEmpty()) }
            if (current != null) hub.ownName(key)?.takeIf { it.isNotBlank() }?.let { RawText(tr("Its own name: %s").format(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(nick, { nick = it.take(org.highbridge.app.ui.Nicknames.MAX) }, Modifier.weight(1f), singleLine = true)
                OutlinedButton(onClick = { hub.setNickname(key, nick) }, enabled = nick.trim() != current.orEmpty()) { Text("Save") }
                if (current != null) OutlinedButton(onClick = { nick = ""; hub.setNickname(key, "") }) { Text("Clear") }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { nav.openChat(hub.dmKey(p, id)) }) { Icon(Icons.AutoMirrored.Filled.Chat, null); Spacer(Modifier.width(6.dp)); Text("Message") }
            if (positions[key] != null) OutlinedButton(onClick = { nav.showOnMap(key) }) { Icon(Icons.Default.Place, null); Spacer(Modifier.width(6.dp)); Text("Map") }
            if (radio != null && (p == ProtocolType.MESHTASTIC || p == ProtocolType.MESHCORE))
                OutlinedButton(onClick = { run("Traceroute sent. The answer shows below when it arrives.") { radio.requestTraceroute(id) } }) { Text("Traceroute") }
        }

        NodeGroupsAndPing(hub, key, p, id, radio?.myNodeId?.value == id)

        // Facts
        SectionCard("Details") {
            val facts = buildList {
                n?.let {
                    add("Last heard" to ago(it.lastHeardMs))
                    add("Hops away" to if (it.hopsAway <= 0) "direct" else "${it.hopsAway}")
                    it.snr?.let { s -> add("Signal (SNR)" to "%.1f dB".format(s)) }
                    it.rssi?.let { r -> add("Signal strength (RSSI)" to "$r dBm") }
                    it.batteryPct?.let { b -> add("Battery" to if (b > 100) "plugged in" else "$b%") }
                    it.voltage?.let { v -> add("Voltage" to "%.2f V".format(v)) }
                }
                positions[key]?.let { pos ->
                    add("Position" to "%.5f, %.5f".format(pos.lat, pos.lon))
                    add("Grid square" to Geo.maidenhead(pos.lat, pos.lon))
                    Geo.mgrs(pos.lat, pos.lon)?.let { add("MGRS" to it) }
                    Geo.utm(pos.lat, pos.lon)?.let { add("UTM" to it.toString()) }
                    add("Position from" to ago(pos.timeMs))
                    if (settings.homeLat != null && settings.homeLon != null) {
                        val d = Geo.distanceM(settings.homeLat!!, settings.homeLon!!, pos.lat, pos.lon)
                        val b = Geo.bearingDeg(settings.homeLat!!, settings.homeLon!!, pos.lat, pos.lon)
                        add("From you" to "%.1f km (%.1f mi), %.0f° %s".format(d / 1000, d / 1609.34, b, Geo.compassPoint(b)))
                    }
                }
            }
            if (facts.isEmpty()) Text("Nothing heard from this node yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            facts.forEach { (k, v) ->
                Row { Text(k, Modifier.width(170.dp), color = MaterialTheme.colorScheme.onSurfaceVariant); SelectionContainer { Text(v) } }
            }
        }

        // Telemetry
        val readings = telemetry[key].orEmpty()
        val aqi = remember(readings) { org.highbridge.app.ui.Aqi.of(hub.latestReadings(key)) }
        SectionCard("Telemetry", if (readings.isEmpty()) "Readings appear here as the node sends them." else "${readings.size} readings this session", foldKey = "node:telemetry",
            summary = aqi?.let { org.highbridge.app.ui.Aqi.line(it) } ?: if (readings.isEmpty()) tr("Readings appear here as the node sends them.") else tr("%d readings this session").format(readings.size)) {
            aqi?.let { q ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.size(14.dp).background(org.highbridge.app.ui.Aqi.color(q.value), androidx.compose.foundation.shape.CircleShape))
                    RawText(org.highbridge.app.ui.Aqi.line(q), fontWeight = FontWeight.SemiBold)
                }
            }
            readings.lastOrNull()?.let { t ->
                val bits = listOfNotNull(t.batteryPct?.let { "battery ${if (it > 100) "plugged in" else "$it%"}" }, t.voltage?.let { "%.2f V".format(it) },
                    t.channelUtil?.let { "channel use %.1f%%".format(it) }, t.airUtilTx?.let { "airtime %.1f%%".format(it) },
                    t.temperatureC?.let { "%.1f °C (%.0f °F)".format(it, it * 9 / 5 + 32) }, t.humidityPct?.let { "humidity %.0f%%".format(it) },
                    t.pressureHpa?.let { "pressure %.1f hPa".format(it) })
                Text(bits.joinToString(" · "))
                Text("Latest: ${ago(t.timeMs)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val sensors = remember(readings) { hub.latestReadings(key) }
            if (sensors.isNotEmpty()) {
                Text("Sensor readings", fontWeight = FontWeight.SemiBold)
                sensors.forEach { r ->
                    SelectionContainer { RawText(org.highbridge.app.ui.Readings.line(r)) }
                    org.highbridge.app.ui.GasScale(r, { settings.checkup[it] }) { k, v -> hub.saveCheckup(k, v) }
                }
            }
            Spark("Battery %", readings.mapNotNull { r -> r.batteryPct?.takeIf { it in 0..100 }?.toFloat() }, Color(0xFF2E7D32))
            Spark("Temperature °C", readings.mapNotNull { it.temperatureC }, Color(0xFFD84315))
            Spark("Channel use %", readings.mapNotNull { it.channelUtil }, Color(0xFF1565C0))
            Spark("Voltage", readings.mapNotNull { it.voltage }, Color(0xFF6A1B9A), floor = 3f)
            if (radio is MeshCoreRadio) OutlinedButton(onClick = { run("Telemetry requested") { radio.requestTelemetry(id) } }) { Text("Ask for telemetry") }
        }

        // Route
        routes[key]?.let { r -> SectionCard("Route", "The latest traceroute", foldKey = "node:route") { RouteText(r, nodes) } }

        if (radio is MeshtasticRadio) NeighborsCard(radio, id, nodes)

        if (radio is MeshtasticRadio) SectionCard("Meshtastic", foldKey = "node:mt", summary = tr("Ignore, stop ignoring, remote admin")) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { run("Ignored on the radio") { radio.setIgnoredOnRadio(id, true) } }) { Text("Ignore") }
                OutlinedButton(onClick = { run("No longer ignored") { radio.setIgnoredOnRadio(id, false) } }) { Text("Stop ignoring") }
                OutlinedButton(onClick = { nav.radioSettings = ProtocolType.MESHTASTIC to id; nav.screen = Screen.RADIOS }) { Text("Remote admin") }
            }
            Text("Remote admin changes this node's settings over the mesh. It only works if the node lists your radio's key as an admin key.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (radio is MeshCoreRadio) MeshCoreContactTools(hub, radio, id) { results = it }
    }
}

@Composable
private fun RouteText(r: RadioEvent.Route, nodes: Map<String, org.highbridge.core.protocol.MeshNode>) {
    fun name(id: String) = nodes["${r.protocol.name}:$id"]?.let { it.shortName.ifBlank { it.longName } }?.ifBlank { null } ?: id
    val there = (listOf("You") + r.hops.map(::name) + name(r.destId))
    Text("Out: " + there.mapIndexed { i, s -> if (i == 0) s else s + (r.snrTowards.getOrNull(i - 1)?.let { " (%.1f dB)".format(it) } ?: "") }.joinToString(" → "))
    if (r.hopsBack.isNotEmpty() || r.snrBack.isNotEmpty()) {
        val back = listOf(name(r.destId)) + r.hopsBack.map(::name) + "You"
        Text("Back: " + back.mapIndexed { i, s -> if (i == 0) s else s + (r.snrBack.getOrNull(i - 1)?.let { " (%.1f dB)".format(it) } ?: "") }.joinToString(" → "))
    }
}

/** A tiny line chart of recent values. */
/** The nodes a Meshtastic node hears directly (its neighbor info), with a button to ask for the list. */
@Composable
private fun NeighborsCard(mt: MeshtasticRadio, id: String, nodes: Map<String, org.highbridge.core.protocol.MeshNode>) {
    val scope = rememberCoroutineScope()
    val all by mt.neighbors.collectAsState()
    val report = all[id]
    var note by remember(id) { mutableStateOf<String?>(null) }
    SectionCard("Neighbors", "From the node's neighbor info module, which has to be on. Nodes answer a request at most every few minutes.", foldKey = "node:neighbors",
        summary = report?.let { tr("%d heard directly").format(it.neighbors.size) + " · " + ago(it.timeMs) } ?: tr("Who this node hears directly")) {
        OutlinedButton(onClick = { scope.launch { note = mt.requestNeighborInfo(id).exceptionOrNull()?.message ?: tr("Asked. The list shows here when it answers.") } }) { Text("Ask for its neighbors") }
        note?.let { RawText(it, style = MaterialTheme.typography.bodySmall) }
        report?.neighbors?.sortedByDescending { it.snr ?: -99f }?.forEach { l ->
            Row(Modifier.fillMaxWidth()) {
                RawText(nodes["MESHTASTIC:${l.nodeId}"]?.longName?.ifBlank { null } ?: l.nodeId, Modifier.weight(1f))
                RawText(l.snr?.let { "SNR %.1f dB".format(it) } ?: "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun Spark(label: String, values: List<Float>, color: Color, floor: Float? = null) {
    if (values.size < 2) return
    Column {
        Text("$label: " + "%.1f to %.1f".format(values.min(), values.max()), style = MaterialTheme.typography.bodySmall)
        Canvas(Modifier.fillMaxWidth().height(48.dp)) {
            // A floor (3 V for a battery) keeps a small dip from filling the whole chart.
            val lo = values.min().let { m -> floor?.let { minOf(it, m) } ?: m }; val hi = values.max().let { if (it - lo < 0.01f) lo + 1f else it }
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

/** MeshCore contact path and permissions, and the shared repeater, room server and sensor admin. */
@Composable
private fun MeshCoreContactTools(hub: Hub, mc: MeshCoreRadio, id: String, show: (List<Pair<Boolean, String>>) -> Unit) {
    val contacts by mc.contacts.collectAsState()
    val c = contacts[id] ?: return
    val scope = rememberCoroutineScope()
    fun run(what: String, block: suspend () -> Result<*>) { scope.launch { show(listOf(block().fold({ true to what }, { false to (it.message ?: "Didn't work") }))) } }
    val kind = when { c.isRepeater -> "Repeater"; c.isRoom -> "Room server"; else -> "Companion" }
    SectionCard("MeshCore contact") {
        Text("$kind · " + (c.pathHops()?.let { p -> if (p.isEmpty()) "direct path (no repeaters)" else "path through ${p.size} repeater(s): " + p.joinToString(" › ") { org.highbridge.protocol.meshcore.MC.hex(it) } } ?: "no known path (messages flood)"))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { run("Path reset. The next message finds a new one.") { mc.resetPath(id) } }) { Text("Reset path") }
            OutlinedButton(onClick = { run("Removed from the radio's contacts") { mc.removeContact(id) } }) { Text("Remove contact") }
        }
        org.highbridge.app.ui.McContactPermissions(mc, id) { text, ok -> show(listOf(ok to text)) }
    }
    if (c.isRepeater || c.isRoom || c.type == org.highbridge.protocol.meshcore.MC.ADV_TYPE_SENSOR) org.highbridge.app.ui.McRemoteAdminPanel(
        mc, id,
        section = { title, subtitle, content -> SectionCard(title, subtitle) { content() } },
        notify = { text, ok -> show(listOf(ok to text)) },
        savedPassword = hub.store.settings.value.repeaterPasswords[id],
        onRememberPassword = { pw -> hub.store.updateSettings { it.copy(repeaterPasswords = if (pw == null) it.repeaterPasswords - id else it.repeaterPasswords + (id to pw)) } },
        myLocation = { hub.store.settings.value.let { s -> if (s.homeLat != null && s.homeLon != null) s.homeLat to s.homeLon else null } },
    )
}

/** Adverts the MeshCore radio heard, with one-click Add, and adding a contact from a link. */
@Composable
fun MeshCoreDiscoverDialog(mc: MeshCoreRadio, onClose: () -> Unit) {
    val discovered by mc.discovered.collectAsState()
    val scope = rememberCoroutineScope()
    var results by remember { mutableStateOf<List<Pair<Boolean, String>>>(emptyList()) }
    var link by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = onClose, title = { Text("MeshCore: find contacts") }, modifier = Modifier.widthIn(max = 640.dp),
        text = {
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (results.isNotEmpty()) ResultLines(results)
                Text("Add from a contact link or code", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(link, { link = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text("meshcore://contact/add?…") })
                    OutlinedButton(enabled = link.isNotBlank(), onClick = { scope.launch { results = listOf(mc.importContact(link.trim()).fold({ true to "Added $it"; }, { false to (it.message ?: "Couldn't add it") })); link = "" } }) { Text("Add") }
                }
                Text("Adverts heard since connecting", fontWeight = FontWeight.SemiBold)
                val list = discovered.values.sortedByDescending { it.heardMs }
                if (list.isEmpty()) Text("None yet. Adverts arrive as other radios announce themselves; a flood advert from you often prompts replies.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                list.take(100).forEach { d ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(d.contact?.name ?: d.prefixHex, fontWeight = FontWeight.Medium)
                            Text(listOfNotNull(d.contact?.let { when { it.isRepeater -> "repeater"; it.isRoom -> "room server"; else -> "companion" } }, d.prefixHex, "heard ${ago(d.heardMs)}").joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (mc.isSaved(d.prefixHex)) Text("Saved", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        else TextButton(onClick = { scope.launch { results = listOf(mc.addDiscovered(d.prefixHex).fold({ true to "Added $it" }, { false to (it.message ?: "Couldn't add it") })) } }) { Text("Add") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } })
}

