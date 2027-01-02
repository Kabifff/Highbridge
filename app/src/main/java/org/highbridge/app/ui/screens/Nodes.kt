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
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import org.highbridge.app.pro.Geo
import org.highbridge.app.ui.EmptyState
import org.highbridge.app.ui.HbCard
import org.highbridge.app.ui.HbHeader
import org.highbridge.app.ui.ProtocolBadge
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
    val compact by app.prefs.compactNodes.collectAsState()
    val groups by app.prefs.contactGroups.collectAsState()
    var group by remember { mutableStateOf<String?>(null) }
    if (group != null && group !in groups) group = null
    var menu by remember { mutableStateOf(false) }
    var manageGroups by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val importContacts = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val mc = app.radios.meshcore ?: run { ctx.toast(tr("Connect a MeshCore radio first")); return@launch }
            val json = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() } }.getOrNull() }
                ?: run { ctx.toast(tr("Couldn't open that file")); return@launch }
            mc.importContacts(json).fold({ (added, known) -> ctx.toast(tr("Added %d contacts (%d already there)").format(added, known), long = true) },
                { ctx.toast(it.message, long = true) })
        }
    }
    val focus = LocalFocusManager.current
    val now = System.currentTimeMillis()
    val searching = query.isNotBlank()
    val shown = nodes.filter { filter == null || it.protocol == filter!!.name }.filter { (!favOnly || it.favorite) && (showIgnored || !it.ignored) }
        .filter { g -> group == null || g.key in groups[group].orEmpty() }
        // A search looks through every node ever heard, not just recent ones, so you can find one you know is out there.
        .filter { searching || showStale || it.lastHeardMs == 0L || now - it.lastHeardMs < stale * 60_000L }
        .filter { !searching || nodeMatches(it, query) }
        .sortedWith(compareByDescending<org.highbridge.app.data.NodeEntity> { it.favorite }.thenByDescending { it.lastHeardMs })

    Column(Modifier.fillMaxSize()) {
        HbHeader(tr("Nodes"), if (searching) "${shown.size} ${if (shown.size == 1) tr("match") else tr("matches")}" else "${shown.size} " + tr("heard in the last") + " " + org.highbridge.app.ui.durationLabel(stale), actions = {
            androidx.compose.foundation.layout.Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, tr("More")) }
                org.highbridge.app.ui.HbDropdownMenu(menu, { menu = false }) {
                    androidx.compose.material3.DropdownMenuItem({ Text(tr("Export node list (JSON)")) }, { menu = false; scope.launch { exportNodesJson(ctx) } })
                    androidx.compose.material3.DropdownMenuItem({ Text(tr("Groups…")) }, { menu = false; manageGroups = true })
                    app.radios.meshcore?.let { mc ->
                        androidx.compose.material3.HorizontalDivider()
                        androidx.compose.material3.DropdownMenuItem({ Text(tr("Export MeshCore contacts")) }, {
                            menu = false
                            val f = java.io.File(java.io.File(ctx.cacheDir, "exports").apply { mkdirs() }, "meshcore-contacts.json")
                            runCatching { f.writeText(mc.exportContacts()); shareFile(ctx, f, "application/json") }.onFailure { ctx.toast(it.message) }
                        })
                        androidx.compose.material3.DropdownMenuItem({ Text(tr("Import MeshCore contacts…")) }, { menu = false; importContacts.launch(arrayOf("application/json", "text/plain", "*/*")) })
                    }
                }
            }
        })
        if (manageGroups) ManageGroupsDialog(groups, { app.prefs.setContactGroups(it) }) { manageGroups = false }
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
            item { FilterChip(favOnly, { favOnly = !favOnly }, { Text(tr("Favorites")) }) }
            items(groups.keys.toList()) { g -> FilterChip(group == g, { group = if (group == g) null else g }, { Text("$g ${groups[g].orEmpty().size}") }) }
            // The less-used switches live in one menu, so the row stays short.
            item {
                var viewMenu by remember { mutableStateOf(false) }
                val on = listOf(showStale, compact, showIgnored).count { it }
                androidx.compose.foundation.layout.Box {
                    FilterChip(on > 0, { viewMenu = true }, { Text(tr("View") + if (on > 0) " · $on" else "") },
                        trailingIcon = { Icon(Icons.Filled.ArrowDropDown, null) })
                    org.highbridge.app.ui.HbDropdownMenu(viewMenu, { viewMenu = false }) {
                        @Composable fun check(label: String, value: Boolean, toggle: () -> Unit) = androidx.compose.material3.DropdownMenuItem({ Text(tr(label)) }, toggle,
                            leadingIcon = { if (value) Icon(Icons.Filled.Check, null) else androidx.compose.foundation.layout.Spacer(Modifier.size(24.dp)) })
                        check("Include stale", showStale) { showStale = !showStale }
                        check("Compact list", compact) { app.prefs.setCompactNodes(!compact) }
                        if (nodes.any { it.ignored }) check("Show ignored nodes", showIgnored) { showIgnored = !showIgnored }
                    }
                }
            }
        }
        if (shown.isEmpty() && searching) EmptyState(tr("No matches"), tr("No node's name or ID matches that. Try part of the name, or check the filters above."))
        else if (shown.isEmpty()) EmptyState("No nodes yet", "Nodes appear as your radios hear them. Try sending an advert or a message.")
        LazyColumn {
            // How far away the listed nodes are, folded away until wanted.
            if (!searching && shown.size >= 2) item(key = "hops") {
                androidx.compose.foundation.layout.Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                    org.highbridge.app.ui.HbFoldCard(tr("Hops from you"), org.highbridge.app.ui.HopHistogram.summary(shown.map { it.hops?.takeIf { h -> h >= 0 } }), key = "nodes:hops") {
                        org.highbridge.app.ui.HopHistogramBars(shown.map { it.hops?.takeIf { h -> h >= 0 } })
                    }
                }
            }
            items(shown, key = { it.key }) { n ->
                if (compact) {
                    Row(Modifier.fillMaxWidth().clickable { nav.navigate("node/${Uri.encode(n.key)}") }.padding(horizontal = 20.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(n.shortName.ifBlank { n.id.takeLast(4) }.take(5), Modifier.width(48.dp), fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1)
                        Text(n.longName, Modifier.weight(1f), fontSize = 14.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        Text(when (n.hops) { null, -1 -> ""; 0 -> "0"; else -> "${n.hops}" }, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(timeAgo(n.lastHeardMs), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        if (n.favorite) Icon(Icons.Filled.Star, "Favorite", Modifier.size(14.dp), tint = StPaulMeshPalette.Gold)
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    return@items
                }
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
                    Geo.mgrs(n.lat, n.lon)?.let { Text("MGRS $it", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    me?.let { Text("${Geo.formatDistance(Geo.distanceM(it.first, it.second, n.lat, n.lon), metric)} · ${Geo.compassPoint(Geo.bearingDeg(it.first, it.second, n.lat, n.lon))}") }
                }
                n.altM?.let { Text("Altitude ${if (metric) "$it m" else "${(it * 3.281).toInt()} ft"}") }
                val myAlt by app.radios.myAltitudeM.collectAsState()
                elevationLine(n.altM?.toDouble(), myAlt, metric)?.let { Text(it) }
                (n.battery ?: n.voltage)?.let { Text("Battery ${n.battery?.let { "$it%" } ?: ""} ${n.voltage?.let { "%.2f V".format(it) } ?: ""}") }
            }
            if (proto == ProtocolType.APRS) AprsStationDetails(n.id)
            // What you do most, always in view; everything else folds away below.
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { nav.navigate("chat/${Uri.encode("${n.protocol}:dm:${n.id}")}") }) { Text(tr("Message")) }
                if (proto != ProtocolType.APRS) OutlinedButton(onClick = { scope.launch { val r = app.radios.radio(proto)?.requestTraceroute(n.id); ctx.toast(r?.exceptionOrNull()?.message ?: "Traceroute sent") } }) { Text("Traceroute") }
                if (n.lat != null && n.lon != null) OutlinedButton(onClick = { nav.navigate("los/${Uri.encode(n.key)}") }) { Text(tr("Line of sight")) }
                if (proto == ProtocolType.MESHTASTIC) OutlinedButton(onClick = { nav.navigate("mtremote/${Uri.encode(n.id)}") }) { Text(tr("Admin")) }
                if (proto == ProtocolType.MESHCORE) OutlinedButton(onClick = {
                    scope.launch { ctx.toast(app.radios.meshcore?.requestTelemetry(n.id)?.exceptionOrNull()?.message ?: "Asked for telemetry; the answer shows below when it arrives") }
                }) { Text(tr("Telemetry")) }
                if (n.lat != null) OutlinedButton(onClick = { nav.navigate("compass/${Uri.encode(key)}") }) { Text(tr("Compass")) }
                if (proto == ProtocolType.MESHCORE) OutlinedButton(onClick = { nav.navigate("repeater/${Uri.encode(n.id)}") }) { Text(tr("Repeater admin & path")) }
            }
            val readingsByNode by app.radios.readings.collectAsState()
            readingsByNode[key]?.takeIf { it.isNotEmpty() }?.let { rs ->
                val aqi = org.highbridge.app.ui.Aqi.of(rs)
                org.highbridge.app.ui.HbFoldCard(tr("Sensor readings"), aqi?.let { org.highbridge.app.ui.Aqi.line(it) } ?: tr("%d readings").format(rs.size), key = "node:readings") {
                    aqi?.let { q ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            androidx.compose.foundation.layout.Box(Modifier.size(14.dp).background(org.highbridge.app.ui.Aqi.color(q.value), androidx.compose.foundation.shape.CircleShape))
                            Text(org.highbridge.app.ui.Aqi.line(q), fontWeight = FontWeight.SemiBold)
                        }
                    }
                    rs.forEach { r ->
                        Text(org.highbridge.app.ui.Readings.line(r))
                        org.highbridge.app.ui.GasScale(r, app.prefs::checkup, app.prefs::setCheckup)
                    }
                }
            }
            if (proto == ProtocolType.MESHTASTIC) NeighborsCard(n.id)
            val nicks by app.prefs.nicknames.collectAsState()
            val own by app.prefs.nodeOwnNames.collectAsState()
            var nick by remember(key, nicks[key]) { mutableStateOf(nicks[key].orEmpty()) }
            val isMe = app.radios.radio(proto)?.myNodeId?.value == n.id
            org.highbridge.app.ui.HbFoldCard(tr("Name, groups and ignoring"), listOfNotNull(nicks[key]?.let { tr("Your name: %s").format(it) },
                if (n.ignored) tr("Ignored") else null).joinToString(" · ").ifBlank { tr("Your own name for it, groups, ping and ignore") }, key = "node:more") {
                if (!isMe) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(tr("Your name for this node"))
                    Text(tr("Only on this device. The node keeps its own name on the mesh."), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    own[key]?.takeIf { nicks[key] != null }?.let { Text(tr("Its own name: %s").format(it), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(nick, { nick = it.take(org.highbridge.app.ui.Nicknames.MAX) }, Modifier.weight(1f), singleLine = true)
                        OutlinedButton(onClick = { app.radios.setNickname(key, nick) }, enabled = nick.trim() != nicks[key].orEmpty()) { Text(tr("Save")) }
                        if (nicks[key] != null) OutlinedButton(onClick = { nick = ""; app.radios.setNickname(key, "") }) { Text(tr("Clear")) }
                    }
                }
                NodeGroupsAndPing(key, proto, n.id, isMe)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(tr("Ignore this node"))
                        Text(tr("Hides it from lists and the map and drops its messages."), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    androidx.compose.material3.Switch(n.ignored, { v -> scope.launch { app.db.dao().setIgnored(key, v); if (proto == ProtocolType.MESHTASTIC) app.radios.meshtastic?.setIgnoredOnRadio(n.id, v) } })
                }
                if (!isMe) {
                    val blockedSet by app.prefs.blocked.collectAsState()
                    val isBlocked = org.highbridge.app.ui.BlockList.key(proto.name, n.id) in blockedSet
                    var reporting by remember { mutableStateOf(false) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            if (isBlocked) app.radios.unblock(org.highbridge.app.ui.BlockList.key(proto.name, n.id)) else app.radios.block(proto.name, n.id)
                        }) { Text(tr(if (isBlocked) "Unblock" else "Block")) }
                        OutlinedButton(onClick = { reporting = true }) { Text(tr("Report"), color = MaterialTheme.colorScheme.error) }
                    }
                    Text(tr("Blocking drops this sender's messages, notifications, watch updates and bridged copies on this phone. Radio IDs can be copied, so it can't stop someone determined."),
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (reporting) org.highbridge.app.ui.ReportDialog(proto.name, n.id, n.longName.ifBlank { n.shortName },
                        onBlock = if (isBlocked) null else ({ app.radios.block(proto.name, n.id) }), onDismiss = { reporting = false })
                }
            }
            if (proto == ProtocolType.MESHCORE) app.radios.meshcore?.let { mc ->
                org.highbridge.app.ui.HbFoldCard(tr("Permissions"), tr("What this contact may ask your radio for"), key = "node:perms") {
                    org.highbridge.app.ui.McContactPermissions(mc, n.id) { t, ok -> ctx.toast(t, long = !ok) }
                }
            }
            if (telemetry.isNotEmpty()) {
                val last = telemetry.maxByOrNull { it.timeMs }
                org.highbridge.app.ui.HbFoldCard(tr("Telemetry"), listOfNotNull(last?.battery?.takeIf { it <= 100 }?.let { "$it%" }, last?.voltage?.let { "%.2f V".format(it) },
                    last?.channelUtil?.let { tr("channel use") + " %.0f%%".format(it) }, last?.temperatureC?.let { "%.1f °C".format(it) }).joinToString(" · "), key = "node:telemetry") {
                    TelemetryChart("Battery %", telemetry.mapNotNull { t -> t.battery?.takeIf { it <= 100 }?.let { t.timeMs to it.toFloat() } })
                    // Voltage starts at 3 V, about empty for a lithium cell, so the curve shows how much is left.
                    TelemetryChart("Voltage", telemetry.mapNotNull { t -> t.voltage?.let { t.timeMs to it } }, floor = 3f)
                    TelemetryChart("Channel use %", telemetry.mapNotNull { t -> t.channelUtil?.let { t.timeMs to it } })
                    TelemetryChart("Temperature °C", telemetry.mapNotNull { t -> t.temperatureC?.let { t.timeMs to it } })
                }
            }
            val myRoutes = routes.filter { it.destId == n.id && it.protocol == n.protocol }.take(5)
            if (myRoutes.isNotEmpty()) org.highbridge.app.ui.HbFoldCard(tr("Traceroutes"), tr("Latest %s").format(timeAgo(myRoutes.first().timeMs)), key = "node:routes") {
                myRoutes.forEach { r ->
                    Text("${timeAgo(r.timeMs)}: You → ${r.hops.split(',').filter { it.isNotBlank() }.joinToString(" → ").ifBlank { "direct" }} → ${n.shortName}" +
                        (if (r.snrs.isNotBlank()) "  (SNR ${r.snrs})" else ""), fontSize = 13.sp)
                }
            }
        }
    }
}

/** The nodes a Meshtastic node hears directly, from its neighbor info, with a button to ask for it. */
@Composable
private fun NeighborsCard(nodeId: String) {
    val app = HighbridgeApp.instance
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val mt = app.radios.meshtastic ?: return
    val all by mt.neighbors.collectAsState()
    val report = all[nodeId]
    val nodes by app.db.dao().nodes().collectAsState(emptyList())
    val names = nodes.filter { it.protocol == ProtocolType.MESHTASTIC.name }.associate { it.id to it.longName }
    org.highbridge.app.ui.HbFoldCard(tr("Neighbors"), report?.let { tr("%d heard directly").format(it.neighbors.size) + " · " + timeAgo(it.timeMs) } ?: tr("Who this node hears directly"),
        key = "node:neighbors") {
        Text(tr("From the node's neighbor info module, which has to be on. Nodes answer a request at most every few minutes."),
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(onClick = { scope.launch { ctx.toast(mt.requestNeighborInfo(nodeId).exceptionOrNull()?.message ?: tr("Asked. The list shows here when it answers.")) } }) {
            Text(tr("Ask for its neighbors"))
        }
        report?.neighbors?.sortedByDescending { it.snr ?: -99f }?.forEach { l ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(names[l.nodeId]?.ifBlank { null } ?: l.nodeId, Modifier.weight(1f))
                Text(l.snr?.let { "SNR %.1f dB".format(it) } ?: "", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun TelemetryChart(label: String, points: List<Pair<Long, Float>>, floor: Float? = null) {
    if (points.size < 2) return
    val line = MaterialTheme.colorScheme.primary
    val sorted = points.sortedBy { it.first }
    Column {
        Text(telemetryChartTitle(label, sorted.last().second), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Canvas(Modifier.fillMaxWidth().height(80.dp)) {
            val t0 = sorted.first().first; val t1 = sorted.last().first.coerceAtLeast(t0 + 1)
            // A floor (3 V for a battery) keeps the scale honest instead of stretching a small dip across the whole chart.
            val lo = sorted.minOf { it.second }.let { m -> floor?.let { f -> minOf(f, m) } ?: m }
            val hi = sorted.maxOf { it.second }.let { if (it == lo) lo + 1 else it }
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

/** Chart heading for [TelemetryChart]; keeps `%` in labels like `"Battery %"` out of `String.format`. */
fun telemetryChartTitle(label: String, latest: Float): String = "$label · latest " + "%.1f".format(latest)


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

/** Every node as a JSON file, shared through Android's share sheet. */
suspend fun exportNodesJson(ctx: android.content.Context) {
    val app = HighbridgeApp.instance
    val nicks = app.prefs.nicknames.value
    val groups = app.prefs.contactGroups.value
    val rows = app.db.dao().nodesNow().filter { !it.ignored }.map { n ->
        org.highbridge.app.ui.NodeExport.Row(n.protocol, n.id, n.shortName, app.prefs.nodeOwnNames.value[n.key] ?: n.longName, n.lastHeardMs,
            n.hops?.takeIf { it >= 0 }, n.snr, n.rssi, n.battery, n.voltage, n.lat, n.lon, n.altM, n.favorite, nicks[n.key],
            org.highbridge.app.ui.ContactGroups.groupsOf(groups, n.key))
    }
    val f = java.io.File(ctx.cacheDir, "exports").apply { mkdirs() }.let { java.io.File(it, "highbridge-nodes.json") }
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { f.writeText(org.highbridge.app.ui.NodeExport.json(rows, org.highbridge.app.BuildConfig.VERSION_NAME)) }
    shareFile(ctx, f, "application/json")
}

/** Make, rename and delete your node groups. */
@Composable
fun ManageGroupsDialog(groups: Map<String, List<String>>, onChange: (Map<String, List<String>>) -> Unit, onClose: () -> Unit) {
    var newName by remember { mutableStateOf("") }
    var renaming by remember { mutableStateOf<String?>(null) }
    var renameTo by remember { mutableStateOf("") }
    androidx.compose.material3.AlertDialog(onDismissRequest = onClose, confirmButton = { androidx.compose.material3.TextButton(onClick = onClose) { Text(tr("Done")) } },
        title = { Text(tr("Groups")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("Sort nodes into groups on this device, then pick a group above the node list to see just those. Add a node to a group from its page."),
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                groups.forEach { (g, keys) ->
                    if (renaming == g) Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(renameTo, { renameTo = it.take(org.highbridge.app.ui.ContactGroups.MAX_NAME) }, Modifier.weight(1f), singleLine = true)
                        androidx.compose.material3.TextButton(onClick = { onChange(org.highbridge.app.ui.ContactGroups.rename(groups, g, renameTo)); renaming = null }) { Text(tr("Save")) }
                    } else Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("$g · ${keys.size}", Modifier.weight(1f))
                        androidx.compose.material3.TextButton(onClick = { renaming = g; renameTo = g }) { Text(tr("Rename")) }
                        androidx.compose.material3.TextButton(onClick = { onChange(org.highbridge.app.ui.ContactGroups.remove(groups, g)) }) { Text(tr("Delete")) }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(newName, { newName = it.take(org.highbridge.app.ui.ContactGroups.MAX_NAME) }, Modifier.weight(1f), singleLine = true,
                        placeholder = { Text(tr("New group")) })
                    androidx.compose.material3.TextButton(onClick = { onChange(org.highbridge.app.ui.ContactGroups.create(groups, newName)); newName = "" },
                        enabled = newName.isNotBlank()) { Text(tr("Add")) }
                }
            }
        })
}

/** On a node's page: which of your groups it's in, and a timed ping. */
@Composable
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
fun NodeGroupsAndPing(key: String, proto: ProtocolType, nodeId: String, isMe: Boolean) {
    val app = HighbridgeApp.instance
    val scope = rememberCoroutineScope()
    val groups by app.prefs.contactGroups.collectAsState()
    var manage by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(tr("Groups"))
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            groups.forEach { (g, keys) -> FilterChip(key in keys, { app.prefs.setContactGroups(org.highbridge.app.ui.ContactGroups.toggle(groups, g, key)) }, { Text(g) }) }
            androidx.compose.material3.AssistChip({ manage = true }, { Text(if (groups.isEmpty()) tr("Make a group") else tr("Edit groups")) })
        }
    }
    if (manage) ManageGroupsDialog(groups, { app.prefs.setContactGroups(it) }) { manage = false }
    if (isMe || (proto != ProtocolType.MESHTASTIC && proto != ProtocolType.MESHCORE)) return
    val size by app.prefs.pingSize.collectAsState()
    var result by remember(key) { mutableStateOf<String?>(null) }
    var busy by remember(key) { mutableStateOf(false) }
    var pick by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(tr("Ping"))
        Text(tr("Sends a short direct message and times the delivery receipt. A bigger ping shows whether longer messages get through."),
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            androidx.compose.foundation.layout.Box {
                OutlinedButton(onClick = { pick = true }) { Text(org.highbridge.app.ui.PingSizes.label(size)) }
                org.highbridge.app.ui.HbDropdownMenu(pick, { pick = false }) {
                    org.highbridge.app.ui.PingSizes.CHOICES.forEach { c ->
                        androidx.compose.material3.DropdownMenuItem({ Text(org.highbridge.app.ui.PingSizes.label(c)) }, { pick = false; app.prefs.setPingSize(c) })
                    }
                }
            }
            Button(onClick = {
                val r = app.radios.radio(proto) ?: run { result = tr("Not connected"); return@Button }
                busy = true; result = tr("Waiting for an answer…")
                scope.launch { result = org.highbridge.app.ui.NodePing.resultText(org.highbridge.app.ui.NodePing.ping(r, nodeId, size)); busy = false }
            }, enabled = !busy) { Text(tr("Ping")) }
        }
        result?.let { Text(it, fontSize = 13.sp) }
    }
}
