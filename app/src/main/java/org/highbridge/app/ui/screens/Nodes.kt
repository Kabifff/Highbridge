// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui.screens

import org.highbridge.app.ui.tr

import org.highbridge.app.ui.toast
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.highbridge.app.HighbridgeApp
import org.highbridge.app.LocalNav
import org.highbridge.app.data.TelemetryEntity
import org.highbridge.app.pro.Geo
import org.highbridge.app.ui.EmptyState
import org.highbridge.app.ui.HbCard
import org.highbridge.app.ui.HbHeader
import org.highbridge.app.ui.ProtocolBadge
import org.highbridge.app.ui.SectionLabel
import org.highbridge.app.ui.theme.StPaulMeshPalette
import org.highbridge.app.ui.timeAgo
import org.highbridge.core.protocol.ProtocolType

@Composable
fun NodesScreen() {
    val app = HighbridgeApp.instance
    val nav = LocalNav.current
    val nodes by app.db.dao().nodes().collectAsState(emptyList())
    val stale by app.prefs.staleMinutes.collectAsState()
    val me by app.radios.myLocation.collectAsState()
    val metric by app.prefs.metric.collectAsState()
    val chatOpts by app.prefs.chatOptions.collectAsState()
    val mcContacts = app.radios.meshcore?.contacts?.collectAsState()?.value.orEmpty()
    var filter by remember { mutableStateOf<ProtocolType?>(null) }
    var favOnly by remember { mutableStateOf(false) }
    var showIgnored by remember { mutableStateOf(false) }
    var showStale by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val now = System.currentTimeMillis()
    val searching = query.isNotBlank()
    val shown = nodes.filter { filter == null || it.protocol == filter!!.name }.filter { (!favOnly || it.favorite) && (showIgnored || !it.ignored) }
        // A search looks through every node ever heard, not just recent ones, so you can find one you know is out there.
        .filter { searching || showStale || it.lastHeardMs == 0L || now - it.lastHeardMs < stale * 60_000L }
        .filter { !searching || nodeMatches(it, query) }
        .sortedWith(compareByDescending<org.highbridge.app.data.NodeEntity> { it.favorite }.thenByDescending { it.lastHeardMs })

    Column(Modifier.fillMaxSize()) {
        HbHeader(tr("Nodes"), if (searching) "${shown.size} ${if (shown.size == 1) tr("match") else tr("matches")}" else "${shown.size} " + tr("heard in the last") + " " + org.highbridge.app.ui.durationLabel(stale))
        OutlinedTextField(
            query, { query = it }, Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp),
            singleLine = true, placeholder = { Text(tr("Search by name or ID")) },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = { if (searching) IconButton(onClick = { query = ""; focus.clearFocus() }) { Icon(Icons.Filled.Clear, tr("Clear search")) } },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        )
        LazyRow(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item { FilterChip(filter == null, { filter = null }, { Text(tr("All")) }) }
            items(shownProtocols) { p -> FilterChip(filter == p, { filter = p }, { Text("${p.shortTag} ${nodes.count { it.protocol == p.name }}") }) }
            item { FilterChip(showStale, { showStale = !showStale }, { Text(tr("Include stale")) }) }
            item { FilterChip(favOnly, { favOnly = !favOnly }, { Text(tr("Favorites")) }) }
            if (nodes.any { it.ignored }) item { FilterChip(showIgnored, { showIgnored = !showIgnored }, { Text(tr("Ignored")) }) }
        }
        if (shown.isEmpty() && searching) EmptyState(tr("No matches"), tr("No node's name or ID matches that. Try part of the name, or check the filters above."))
        else if (shown.isEmpty()) EmptyState("No nodes yet", "Nodes appear as your radios hear them. Try sending an advert or a message.")
        LazyColumn {
            items(shown, key = { it.key }) { n ->
                Row(Modifier.fillMaxWidth().clickable { nav.navigate("node/${Uri.encode(n.key)}") }.padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ProtocolBadge(ProtocolType.valueOf(n.protocol))
                    Column(Modifier.weight(1f)) {
                        Text(n.longName, fontWeight = FontWeight.Bold)
                        val dist = if (me != null && n.lat != null && n.lon != null) " · " + Geo.formatDistance(Geo.distanceM(me!!.first, me!!.second, n.lat, n.lon), metric) else ""
                        val hops = when (n.hops) { null, -1 -> "flood"; 0 -> "direct"; else -> "${n.hops} hop${if (n.hops == 1) "" else "s"}" }
                        Text("$hops${n.snr?.let { " · SNR %.1f dB".format(it) } ?: ""}$dist · ${timeAgo(n.lastHeardMs)}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (chatOpts.showKeys) Text(mcContacts[n.id]?.let { org.highbridge.protocol.meshcore.MC.hex(it.publicKey) } ?: n.id, fontSize = 11.sp,
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    }
                    Text(n.battery?.let { if (it > 100) "plugged in" else "$it%" } ?: n.voltage?.let { "%.2f V".format(it) } ?: "", fontSize = 12.sp)
                    if (n.favorite) Icon(Icons.Filled.Star, "Favorite", tint = StPaulMeshPalette.Gold)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            }
        }
    }
}

@Composable
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
fun NodeDetailScreen(key: String) {
    val app = HighbridgeApp.instance
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val nodes by app.db.dao().nodes().collectAsState(emptyList())
    val n = nodes.firstOrNull { it.key == key }
    val telemetry by app.db.dao().telemetry(key).collectAsState(emptyList())
    val routes by app.db.dao().routes().collectAsState(emptyList())
    val me by app.radios.myLocation.collectAsState()
    val metric by app.prefs.metric.collectAsState()
    if (n == null) { HbHeader(tr("Node"), onBack = { nav.popBackStack() }); return }
    val proto = ProtocolType.valueOf(n.protocol)

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        HbHeader(n.longName, "${proto.shortTag} · ${n.id}", onBack = { nav.popBackStack() }, actions = {
            IconButton(onClick = { scope.launch { app.db.dao().setFavorite(key, !n.favorite); if (proto == ProtocolType.MESHTASTIC) app.radios.meshtastic?.setFavoriteOnRadio(n.id, !n.favorite) } }) {
                Icon(if (n.favorite) Icons.Filled.Star else Icons.Filled.StarBorder, "Favorite", tint = StPaulMeshPalette.Gold)
            }
        })
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            HbCard {
                Text("Last heard ${timeAgo(n.lastHeardMs)}")
                n.snr?.let { Text("SNR %.1f dB · RSSI ${n.rssi ?: "?"} dBm".format(it)) }
                n.hops?.let { Text(if (it <= 0) "Heard directly" else "$it hops away") }
                if (n.lat != null && n.lon != null) {
                    Text(tr("Position %.5f, %.5f").format(n.lat, n.lon) + " · " + Geo.maidenhead(n.lat, n.lon))
                    me?.let { Text("${Geo.formatDistance(Geo.distanceM(it.first, it.second, n.lat, n.lon), metric)} · ${Geo.compassPoint(Geo.bearingDeg(it.first, it.second, n.lat, n.lon))}") }
                }
                n.altM?.let { Text("Altitude ${if (metric) "$it m" else "${(it * 3.281).toInt()} ft"}") }
                val myAlt by app.radios.myAltitudeM.collectAsState()
                elevationLine(n.altM?.toDouble(), myAlt, metric)?.let { Text(it) }
                (n.battery ?: n.voltage)?.let { Text("Battery ${n.battery?.let { "$it%" } ?: ""} ${n.voltage?.let { "%.2f V".format(it) } ?: ""}") }
            }
            if (proto == ProtocolType.APRS) AprsStationDetails(n.id)
            val readingsByNode by app.radios.readings.collectAsState()
            readingsByNode[key]?.takeIf { it.isNotEmpty() }?.let { rs ->
                SectionLabel(tr("Sensor readings"), Modifier.padding(0.dp))
                HbCard { rs.forEach { r -> Text(org.highbridge.app.ui.Readings.line(r)) } }
            }
            val nicks by app.prefs.nicknames.collectAsState()
            val own by app.prefs.nodeOwnNames.collectAsState()
            var nick by remember(key, nicks[key]) { mutableStateOf(nicks[key].orEmpty()) }
            if (app.radios.radio(proto)?.myNodeId?.value != n.id) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(tr("Your name for this node"))
                Text(tr("Only on this device. The node keeps its own name on the mesh."), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                own[key]?.takeIf { nicks[key] != null }?.let { Text(tr("Its own name: %s").format(it), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(nick, { nick = it.take(org.highbridge.app.ui.Nicknames.MAX) }, Modifier.weight(1f), singleLine = true)
                    OutlinedButton(onClick = { app.radios.setNickname(key, nick) }, enabled = nick.trim() != nicks[key].orEmpty()) { Text(tr("Save")) }
                    if (nicks[key] != null) OutlinedButton(onClick = { nick = ""; app.radios.setNickname(key, "") }) { Text(tr("Clear")) }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(tr("Ignore this node"))
                    Text(tr("Hides it from lists and the map and drops its messages."), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                androidx.compose.material3.Switch(n.ignored, { v -> scope.launch { app.db.dao().setIgnored(key, v); if (proto == ProtocolType.MESHTASTIC) app.radios.meshtastic?.setIgnoredOnRadio(n.id, v) } })
            }
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { nav.navigate("chat/${Uri.encode("${n.protocol}:dm:${n.id}")}") }) { Text(tr("Message")) }
                if (proto != ProtocolType.APRS) OutlinedButton(onClick = { scope.launch { val r = app.radios.radio(proto)?.requestTraceroute(n.id); ctx.toast(r?.exceptionOrNull()?.message ?: "Traceroute sent") } }) { Text("Traceroute") }
                if (n.lat != null && n.lon != null) OutlinedButton(onClick = { nav.navigate("los/${Uri.encode(n.key)}") }) { Text(tr("Line of sight")) }
                if (proto == ProtocolType.MESHTASTIC) OutlinedButton(onClick = { nav.navigate("mtremote/${Uri.encode(n.id)}") }) { Text(tr("Admin")) }
                if (proto == ProtocolType.MESHCORE) OutlinedButton(onClick = {
                    scope.launch { ctx.toast(app.radios.meshcore?.requestTelemetry(n.id)?.exceptionOrNull()?.message ?: "Asked for telemetry; the answer shows below when it arrives") }
                }) { Text(tr("Telemetry")) }
                if (n.lat != null) OutlinedButton(onClick = { nav.navigate("compass/${Uri.encode(key)}") }) { Text(tr("Compass")) }
            }
            if (proto == ProtocolType.MESHCORE) OutlinedButton(onClick = { nav.navigate("repeater/${Uri.encode(n.id)}") }) { Text(tr("Repeater admin & path")) }
            if (proto == ProtocolType.MESHCORE) app.radios.meshcore?.let { mc -> org.highbridge.app.ui.McContactPermissions(mc, n.id) { t, ok -> ctx.toast(t, long = !ok) } }
            if (telemetry.isNotEmpty()) {
                SectionLabel(tr("Telemetry"), Modifier.padding(0.dp))
                TelemetryChart("Battery %", telemetry.mapNotNull { t -> t.battery?.takeIf { it <= 100 }?.let { t.timeMs to it.toFloat() } })
                TelemetryChart("Voltage", telemetry.mapNotNull { t -> t.voltage?.let { t.timeMs to it } })
                TelemetryChart("Channel use %", telemetry.mapNotNull { t -> t.channelUtil?.let { t.timeMs to it } })
                TelemetryChart("Temperature °C", telemetry.mapNotNull { t -> t.temperatureC?.let { t.timeMs to it } })
            }
            val myRoutes = routes.filter { it.destId == n.id && it.protocol == n.protocol }.take(5)
            if (myRoutes.isNotEmpty()) {
                SectionLabel(tr("Traceroutes"), Modifier.padding(0.dp))
                myRoutes.forEach { r ->
                    Text("${timeAgo(r.timeMs)}: You → ${r.hops.split(',').filter { it.isNotBlank() }.joinToString(" → ").ifBlank { "direct" }} → ${n.shortName}" +
                        (if (r.snrs.isNotBlank()) "  (SNR ${r.snrs})" else ""), fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
fun TelemetryChart(label: String, points: List<Pair<Long, Float>>) {
    if (points.size < 2) return
    val line = MaterialTheme.colorScheme.primary
    val sorted = points.sortedBy { it.first }
    Column {
        Text("$label · latest %.1f".format(sorted.last().second), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Canvas(Modifier.fillMaxWidth().height(80.dp)) {
            val t0 = sorted.first().first; val t1 = sorted.last().first.coerceAtLeast(t0 + 1)
            val lo = sorted.minOf { it.second }; val hi = sorted.maxOf { it.second }.let { if (it == lo) lo + 1 else it }
            val path = Path()
            sorted.forEachIndexed { i, (t, v) ->
                val x = (t - t0).toFloat() / (t1 - t0) * size.width
                val y = size.height - (v - lo) / (hi - lo) * size.height
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, line, style = Stroke(3f))
            drawLine(StPaulMeshPalette.Line, Offset(0f, size.height), Offset(size.width, size.height), 1f)
        }
    }
}


/** "48 m above you" / "12 ft below you", or null without both altitudes. */
fun elevationLine(nodeAltM: Double?, myAltM: Double?, metric: Boolean): String? {
    if (nodeAltM == null || myAltM == null) return null
    val d = nodeAltM - myAltM
    val amount = if (metric) "${kotlin.math.abs(d).toInt()} m" else "${(kotlin.math.abs(d) * 3.281).toInt()} ft"
    return when { kotlin.math.abs(d) < 2 -> "About level with you"; d > 0 -> "$amount above you"; else -> "$amount below you" }
}

/**
 * True when every word of [query] appears in the node's long name, short name or ID, ignoring case and
 * accents. "!a1b2" and "a1b2" both find a Meshtastic node, and "como base" finds "Como Park Base".
 */
fun nodeMatches(n: org.highbridge.app.data.NodeEntity, query: String): Boolean {
    fun norm(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase()
    val hay = norm("${n.longName} ${n.shortName} ${n.id} ${n.id.removePrefix("!")}")
    return norm(query).split(Regex("\\s+")).filter { it.isNotEmpty() }.all { w -> hay.contains(w.removePrefix("!")) }
}
