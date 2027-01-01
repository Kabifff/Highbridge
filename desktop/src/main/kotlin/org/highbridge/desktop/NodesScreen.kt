// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import org.highbridge.app.pro.field.MapStart
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.highbridge.app.kit.RangeRings
import org.highbridge.app.ui.theme.protocolColor
import org.highbridge.core.protocol.MeshNode
import org.highbridge.core.protocol.ProtocolType
import kotlinx.coroutines.launch
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

fun distanceKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val r = 6371.0
    val dLat = Math.toRadians(lat2 - lat1); val dLon = Math.toRadians(lon2 - lon1)
    val a = sin(dLat / 2).let { it * it } + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).let { it * it }
    return 2 * r * atan2(sqrt(a), sqrt(1 - a))
}

@Composable
fun NodesScreen(hub: Hub, nav: Nav) {
    val nodes by hub.nodes.collectAsState()
    val positions by hub.positions.collectAsState()
    val settings by hub.store.settings.collectAsState()
    var query by remember { mutableStateOf("") }
    var only by remember { mutableStateOf<ProtocolType?>(null) }
    var favsOnly by remember { mutableStateOf(false) }
    var discover by remember { mutableStateOf(false) }
    val radios by hub.radios.collectAsState()
    val groups = remember(settings.contactGroups) { settings.groups() }
    var group by remember { mutableStateOf<String?>(null) }
    if (group != null && group !in groups) group = null
    var menu by remember { mutableStateOf(false) }
    var manageGroups by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val shown = remember(nodes, query, only, favsOnly, settings.favorites, group, groups) {
        val inGroup = group?.let { groups[it]?.toSet() }
        nodes.entries.filter { (k, n) ->
            (only == null || n.protocol == only) && (!favsOnly || k in settings.favorites) && (inGroup == null || k in inGroup) &&
                (query.isBlank() || nodeMatches(n, query))
        }.sortedWith(compareByDescending<Map.Entry<String, MeshNode>> { it.key in settings.favorites }.thenByDescending { it.value.lastHeardMs })
    }
    val protocols = remember(nodes) { nodes.values.map { it.protocol }.distinct() }

    Column(Modifier.fillMaxSize()) {
        ScreenTitle("Nodes", if (query.isBlank()) "${nodes.size} heard by your connected radios" else "${shown.size} of ${nodes.size} match \"${query.trim()}\"")
        Row(Modifier.padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(query, { query = it }, Modifier.width(320.dp), singleLine = true, placeholder = { Text("Search by name or ID") },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Default.Clear, "Clear search") } })
            FilterChip(only == null, { only = null }, { Text("All") })
            protocols.forEach { p -> FilterChip(only == p, { only = if (only == p) null else p }, { Text(Hub.label(p)) }) }
            FilterChip(favsOnly, { favsOnly = !favsOnly }, { Text("Favorites") }, leadingIcon = { Icon(Icons.Default.Star, null, Modifier.size(16.dp)) })
            FilterChip(settings.compactNodes, { hub.store.updateSettings { it.copy(compactNodes = !it.compactNodes) } }, { Text("Compact") },
                leadingIcon = { Icon(Icons.Default.ViewHeadline, null, Modifier.size(16.dp)) })
            Spacer(Modifier.weight(1f))
            val mcRadio = radios[ProtocolType.MESHCORE] as? org.highbridge.protocol.meshcore.MeshCoreRadio
            mcRadio?.let { mc ->
                OutlinedButton(onClick = { discover = true }) { Icon(Icons.Default.PersonAdd, null); Spacer(Modifier.width(6.dp)); Text("Find MeshCore contacts") }
                if (discover) MeshCoreDiscoverDialog(mc) { discover = false }
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "More") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Export node list (JSON)") }, { menu = false; scope.launch { exportNodes(hub)?.let { note = it } } },
                        leadingIcon = { Icon(Icons.Default.Download, null) })
                    DropdownMenuItem({ Text("Groups…") }, { menu = false; manageGroups = true }, leadingIcon = { Icon(Icons.Default.Folder, null) })
                    if (mcRadio != null) {
                        HorizontalDivider()
                        DropdownMenuItem({ Text("Export MeshCore contacts") }, { menu = false; scope.launch { exportMeshCoreContacts(mcRadio)?.let { note = it } } })
                        DropdownMenuItem({ Text("Import MeshCore contacts…") }, { menu = false; scope.launch { importMeshCoreContacts(mcRadio)?.let { note = it } } })
                    }
                }
            }
        }
        if (groups.isNotEmpty()) Row(Modifier.padding(start = 24.dp, end = 24.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Default.Folder, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            groups.forEach { (g, keys) -> FilterChip(group == g, { group = if (group == g) null else g }, { RawText("$g · ${keys.size}") }) }
        }
        note?.let { msg ->
            Row(Modifier.padding(horizontal = 24.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                RawText(msg, Modifier.weight(1f, false), style = MaterialTheme.typography.bodySmall)
                IconButton(onClick = { note = null }) { Icon(Icons.Default.Close, "Close", Modifier.size(16.dp)) }
            }
        }
        if (manageGroups) GroupsDialog(groups, { hub.store.setGroups(it) }) { manageGroups = false }
        Spacer(Modifier.height(8.dp))
        if (nodes.isEmpty()) {
            EmptyState(Icons.Default.Hub, "No nodes yet", "Connect a radio. Nodes appear as your radio hears them.")
            return
        }
        if (shown.isEmpty()) {
            EmptyState(Icons.Default.SearchOff, "No matches", "No node's name or ID matches that. Try part of the name, or pick All above.")
            return
        }
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxHeight()) {
                val state = rememberLazyListState()
                LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), state = state, contentPadding = PaddingValues(bottom = 20.dp)) {
                    // How far away the listed nodes are, folded until wanted.
                    if (query.isBlank() && shown.size >= 2) item(key = "hops") {
                        Box(Modifier.padding(vertical = 6.dp)) {
                            val hops = shown.map { it.value.hopsAway.takeIf { h -> h >= 0 } }
                            SectionCard("Hops from you", foldKey = "nodes:hops", summary = org.highbridge.app.ui.HopHistogram.summary(hops)) {
                                org.highbridge.app.ui.HopHistogramBars(hops)
                            }
                        }
                    }
                    if (settings.compactNodes) items(shown, key = { it.key }) { (key, n) ->
                        CompactNodeRow(n, key in settings.favorites, nav.node == key) { nav.node = key }
                        HorizontalDivider()
                    } else items(shown, key = { it.key }) { (key, n) ->
                        NodeRow(n, positions[key], settings.homeLat, settings.homeLon, key in settings.favorites, nav.node == key,
                            fullKey = if (!settings.chat.showKeys) null else (hub.radio(n.protocol) as? org.highbridge.protocol.meshcore.MeshCoreRadio)
                                ?.contacts?.value?.get(n.id)?.publicKey?.let { org.highbridge.protocol.meshcore.MC.hex(it) } ?: n.id,
                            onOpen = { nav.node = key },
                            onMessage = { nav.openChat(hub.dmKey(n.protocol, n.id)) },
                            onMap = if (positions[key] != null) ({ nav.showOnMap(key) }) else null)
                        HorizontalDivider()
                    }
                }
                androidx.compose.foundation.VerticalScrollbar(rememberScrollbarAdapter(state), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
            }
            nav.node?.let { k ->
                VerticalDivider()
                Box(Modifier.width(460.dp).fillMaxHeight()) { NodeDetails(hub, nav, k) { nav.node = null } }
            }
        }
    }
}

@Composable
private fun NodeRow(n: MeshNode, pos: NodePosition?, homeLat: Double?, homeLon: Double?, favorite: Boolean, selected: Boolean,
                    fullKey: String? = null, onOpen: () -> Unit, onMessage: () -> Unit, onMap: (() -> Unit)?) {
    ListItem(
        modifier = Modifier.clickable(onClick = onOpen),
        colors = if (selected) ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.secondaryContainer) else ListItemDefaults.colors(),
        leadingContent = {
            Surface(shape = MaterialTheme.shapes.small, color = protocolColor(n.protocol).copy(alpha = 0.18f)) {
                Text(n.shortName.ifBlank { n.id.takeLast(4) }.take(4), Modifier.padding(horizontal = 8.dp, vertical = 6.dp), fontWeight = FontWeight.Bold,
                    color = protocolColor(n.protocol))
            }
        },
        headlineContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RawText(n.longName.ifBlank { n.id }, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, false))
                Spacer(Modifier.width(8.dp)); ProtocolTag(n.protocol)
                if (favorite) { Spacer(Modifier.width(6.dp)); Icon(Icons.Default.Star, "Favorite", Modifier.size(16.dp), tint = androidx.compose.ui.graphics.Color(0xFFF0A030)) }
            }
        },
        supportingContent = {
            val bits = buildList {
                add(n.id)
                add("heard ${ago(n.lastHeardMs)}")
                if (n.hopsAway > 0) add("${n.hopsAway} hop${if (n.hopsAway == 1) "" else "s"}")
                n.snr?.let { add("SNR %.1f".format(it)) }
                n.rssi?.let { add("RSSI $it") }
                n.batteryPct?.let { if (it in 0..100) add("battery $it%") else if (it > 100) add("plugged in") }
                if (pos != null && homeLat != null && homeLon != null) add("%.1f km away".format(distanceKm(homeLat, homeLon, pos.lat, pos.lon)))
            }
            Column {
                Text(bits.joinToString(" · "), maxLines = 1, overflow = TextOverflow.Ellipsis)
                fullKey?.let { SelectionContainer { RawText(it, fontSize = 11.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis) } }
            }
        },
        trailingContent = {
            Row {
                if (onMap != null) IconButton(onClick = onMap) { Icon(Icons.Default.Place, "Show on map") }
                IconButton(onClick = onMessage) { Icon(Icons.AutoMirrored.Filled.Chat, "Send a private message") }
            }
        },
    )
}

@Composable
fun MapScreen(hub: Hub, nav: Nav) {
    val nodes by hub.nodes.collectAsState()
    val positions by hub.positions.collectAsState()
    val settings by hub.store.settings.collectAsState()
    var selected by remember { mutableStateOf(nav.mapFocus) }
    val waypoints by hub.waypoints.collectAsState()
    val radios by hub.radios.collectAsState()
    var dropPin by remember { mutableStateOf(false) }
    LaunchedEffect(settings.mapStyle) { Tiles.style = TileStyles.of(settings.mapStyle) }
    val mapScope = rememberCoroutineScope()
    var localMap by remember { mutableStateOf(Tiles.offline) }
    var mapError by remember { mutableStateOf<String?>(null) }
    var opening by remember { mutableStateOf(false) }
    val pinColor = androidx.compose.ui.graphics.Color(0xFF7B1FA2)
    val mt = protocolColor(ProtocolType.MESHTASTIC); val mc = protocolColor(ProtocolType.MESHCORE)
    val aprs = protocolColor(ProtocolType.APRS); val rns = protocolColor(ProtocolType.RETICULUM)
    val homeColor = androidx.compose.ui.graphics.Color(0xFFF0A030)
    val pinned by org.highbridge.app.ui.MapFocus.point.collectAsState()
    var heard by remember { mutableStateOf("ALL") }
    var kind by remember { mutableStateOf("ALL") }
    val healthOn by hub.meshHealth.onMap.collectAsState()
    val healthMesh by hub.meshHealth.mesh.collectAsState()
    val health = if (healthOn) healthMesh else null
    val healthLines = remember(health) {
        val at = health?.nodes?.filter { it.lat != null && it.lon != null }?.associateBy { it.keyHex }.orEmpty()
        health?.edges.orEmpty().mapNotNull { e -> val a = at[e.a] ?: return@mapNotNull null; val b = at[e.b] ?: return@mapNotNull null
            MapLine(a.lat!!, a.lon!!, b.lat!!, b.lon!!, androidx.compose.ui.graphics.Color(0x990B5A7C), if (e.count > 100) 3f else 1.5f) }
    }
    val markers = remember(positions, nodes, selected, settings.homeLat, settings.homeLon, waypoints, pinned, heard, kind, health) {
        buildList {
            val now = System.currentTimeMillis()
            health?.nodes?.forEach { n -> if (n.lat != null && n.lon != null) add(MapMarker("health:${n.keyHex}", n.lat, n.lon, n.name,
                org.highbridge.app.ui.MeshHealth.color(org.highbridge.app.pro.MeshObservers.state(n.lastHeardMs, now)), selected == "health:${n.keyHex}")) }
            pinned?.let { p -> add(MapMarker("msg-pin", p.lat, p.lon, "📍 " + p.label.ifBlank { "Place" }, androidx.compose.ui.graphics.Color(0xFFB0413E), selected == "msg-pin")) }
            positions.forEach { (key, pos) ->
                val p = runCatching { ProtocolType.valueOf(key.substringBefore(':')) }.getOrNull() ?: return@forEach
                val n = nodes[key]
                if (n != null && !org.highbridge.app.ui.MapNodeFilter.keep(n.hopsAway.takeIf { it >= 0 }, n.longName, heard, kind) && key != selected) return@forEach
                val color = when (p) { ProtocolType.MESHTASTIC -> mt; ProtocolType.MESHCORE -> mc; ProtocolType.APRS -> aprs; ProtocolType.RETICULUM -> rns }
                add(MapMarker(key, pos.lat, pos.lon, n?.longName?.ifBlank { null } ?: n?.shortName ?: key.substringAfter(':'), color, key == selected))
            }
            waypoints.forEach { (k, w) -> add(MapMarker("wp:$k", w.lat, w.lon, "📍 " + w.name.ifBlank { "Pin" }, pinColor, selected == "wp:$k")) }
            if (settings.homeLat != null && settings.homeLon != null) add(MapMarker("home", settings.homeLat!!, settings.homeLon!!, "You", homeColor, selected == "home"))
        }
    }
    val ringStep = RangeRings.step(settings.checkup[RangeRings.KEY])
    // A map nobody has moved yet opens on you or your nodes, as soon as either is known.
    var jump by remember { mutableStateOf(0) }
    val home = settings.homeLat?.let { la -> settings.homeLon?.let { la to it } }
    fun goTo(v: MapStart.View) { hub.store.updateSettings { it.copy(mapLat = v.lat, mapLon = v.lon, mapZoom = v.zoom.toInt()) }; jump++ }
    LaunchedEffect(home, positions.isEmpty()) {
        if (settings.mapLat == MapStart.WORLD.lat && settings.mapLon == MapStart.WORLD.lon)
            MapStart.pick(home, null, positions.values.map { it.lat to it.lon }).takeIf { it.rank > 0 }?.let { goTo(it) }
    }
    val focus = nav.mapFocus?.let { positions[it] } ?: pinned?.takeIf { nav.mapFocus == null }?.let { NodePosition(it.lat, it.lon, 0) }
    Box(Modifier.fillMaxSize()) {
        key(nav.mapFocus, pinned, jump) {
            TileMap(markers, focus?.lat ?: settings.mapLat, focus?.lon ?: settings.mapLon, if (focus != null) maxOf(settings.mapZoom, 13) else settings.mapZoom,
                Modifier.fillMaxSize(),
                onMove = { lat, lon, z -> hub.store.updateSettings { it.copy(mapLat = lat, mapLon = lon, mapZoom = z) } },
                onSelect = { selected = it }, tileAlpha = settings.mapOpacity, lines = healthLines,
                ringsAt = settings.homeLat?.let { la -> settings.homeLon?.let { la to it } }, rings = RangeRings.metres(ringStep))
        }
        Row(Modifier.align(Alignment.TopStart).padding(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Surface(shape = MaterialTheme.shapes.medium, tonalElevation = 3.dp) {
                TextButton(onClick = {
                    if (home == null) nav.screen = Screen.SETTINGS
                    else { nav.mapFocus = null; org.highbridge.app.ui.MapFocus.point.value = null; goTo(MapStart.pick(home, null, emptyList())) }
                }) { Icon(Icons.Default.MyLocation, null); Spacer(Modifier.width(6.dp)); Text(if (home == null) "Set your location" else "Center on you") }
            }
            if (healthOn) InputChip(selected = true, onClick = { hub.meshHealth.onMap.value = false }, label = { Text("Mesh health ✕") })
            Surface(shape = MaterialTheme.shapes.medium, tonalElevation = 3.dp) {
                if (localMap == null) Picker("Map", TileStyles.ALL.map { it.key to it.label }, settings.mapStyle) { k -> hub.store.updateSettings { it.copy(mapStyle = k) } }
                else Text("Offline: " + localMap!!.label, Modifier.padding(12.dp))
            }
            Surface(shape = MaterialTheme.shapes.medium, tonalElevation = 3.dp) {
                Picker("Map opacity", listOf(1f, 0.8f, 0.6f, 0.4f, 0.25f).map { it to "%d%%".format((it * 100).toInt()) },
                    listOf(1f, 0.8f, 0.6f, 0.4f, 0.25f).minBy { kotlin.math.abs(it - settings.mapOpacity) }) { v -> hub.store.updateSettings { it.copy(mapOpacity = v) } }
            }
            if (settings.homeLat != null) Surface(shape = MaterialTheme.shapes.medium, tonalElevation = 3.dp) {
                Picker("Distance rings", RangeRings.STEPS.map { it to if (it == 0.0) "Off" else RangeRings.label(it * 1000) }, ringStep) { v -> hub.saveCheckup(RangeRings.KEY, v.toString()) }
            }
            Surface(shape = MaterialTheme.shapes.medium, tonalElevation = 3.dp) {
                TextButton(enabled = !opening, onClick = {
                    if (localMap != null) { Tiles.offline = null; localMap = null; return@TextButton }
                    val file = java.awt.FileDialog(null as java.awt.Frame?, "Open raster MBTiles", java.awt.FileDialog.LOAD).let { dialog ->
                        dialog.isVisible = true
                        val selectedFile = dialog.file?.let { java.io.File(dialog.directory, it) }
                        dialog.dispose(); selectedFile
                    } ?: return@TextButton
                    opening = true; mapError = null
                    mapScope.launch {
                        try {
                            val opened = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { OfflineTiles.open(file) }
                            Tiles.offline = opened; localMap = opened
                        } catch (e: Exception) { mapError = e.message ?: "Could not open map" }
                        finally { opening = false }
                    }
                }) { Text(if (opening) "Opening…" else if (localMap != null) "Return to online maps" else "Open MBTiles") }
            }
            Surface(shape = MaterialTheme.shapes.medium, tonalElevation = 3.dp) {
                Picker("Heard", org.highbridge.app.ui.MapNodeFilter.HEARD.map { (k, l) -> k to tr(l) }, heard) { heard = it }
            }
            Surface(shape = MaterialTheme.shapes.medium, tonalElevation = 3.dp) {
                Picker("Kind", org.highbridge.app.ui.MapNodeFilter.KINDS.map { (k, l) -> k to tr(l) }, kind) { kind = it }
            }
            if (radios[ProtocolType.MESHTASTIC] != null) Surface(shape = MaterialTheme.shapes.medium, tonalElevation = 3.dp) {
                TextButton(onClick = { dropPin = true }) { Icon(Icons.Default.AddLocationAlt, null); Spacer(Modifier.width(6.dp)); Text("Share a pin at the center") }
            }
        }
        mapError?.let { message -> AlertDialog(onDismissRequest = { mapError = null }, title = { Text("Offline map") }, text = { Text(message) }, confirmButton = { TextButton(onClick = { mapError = null }) { Text("Close") } }) }
        if (dropPin) {
            Icon(Icons.Default.Add, null, Modifier.align(Alignment.Center).size(32.dp), tint = pinColor)
            DropPinDialog(hub, settings.mapLat, settings.mapLon) { dropPin = false }
        }
        val sel = selected
        if (sel != null && sel.startsWith("wp:")) {
            val w = waypoints[sel.removePrefix("wp:")]
            if (w != null) Card(Modifier.align(Alignment.BottomStart).padding(16.dp).widthIn(max = 380.dp), elevation = CardDefaults.cardElevation(6.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("📍 " + w.name.ifBlank { "Pin" }, style = MaterialTheme.typography.titleMedium)
                    if (w.description.isNotBlank()) Text(w.description)
                    val mine = w.fromId == org.highbridge.app.kit.MapFiles.FROM_FILE
                    if (mine) Text("%.5f, %.5f · from your file".format(w.lat, w.lon), style = MaterialTheme.typography.bodySmall)
                    else Text("%.5f, %.5f · shared by %s".format(w.lat, w.lon, nodes["${w.protocol.name}:${w.fromId}"]?.longName?.ifBlank { null } ?: w.fromId),
                        style = MaterialTheme.typography.bodySmall)
                    if (w.expireMs > 0) Text("Expires ${ago(w.expireMs).replace(" ago", "")}", style = MaterialTheme.typography.bodySmall)
                    Row { TextButton(onClick = { selected = null }) { Text("Close") }; if (mine) TextButton(onClick = { selected = null; hub.removePlace(sel.removePrefix("wp:")) }) { Text("Remove") } }
                }
            }
        } else if (sel != null) {
            val n = nodes[sel]
            val pos = positions[sel]
            Card(Modifier.align(Alignment.BottomStart).padding(16.dp).widthIn(max = 380.dp), elevation = CardDefaults.cardElevation(6.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (sel == "home") {
                        Text("Your location", style = MaterialTheme.typography.titleMedium)
                        Text("Set in Settings. This is what Highbridge shares when you send your position.")
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(n?.longName?.ifBlank { null } ?: sel.substringAfter(':'), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f, false))
                            Spacer(Modifier.width(8.dp))
                            runCatching { ProtocolType.valueOf(sel.substringBefore(':')) }.getOrNull()?.let { ProtocolTag(it) }
                        }
                        pos?.let { Text("%.5f, %.5f · %s".format(it.lat, it.lon, ago(it.timeMs)), style = MaterialTheme.typography.bodySmall) }
                        if (pos != null && settings.homeLat != null && settings.homeLon != null)
                            Text("%.1f km from you".format(distanceKm(settings.homeLat!!, settings.homeLon!!, pos.lat, pos.lon)), style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            n?.let { node -> TextButton(onClick = { nav.openChat(hub.dmKey(node.protocol, node.id)) }) { Text("Message") } }
                            TextButton(onClick = { nav.node = sel; nav.screen = Screen.NODES }) { Text("Details") }
                            TextButton(onClick = { selected = null }) { Text("Close") }
                        }
                    }
                }
            }
        }
        if (positions.isEmpty()) {
            Surface(Modifier.align(Alignment.TopCenter).padding(12.dp), shape = MaterialTheme.shapes.medium, tonalElevation = 3.dp) {
                Text("Nodes that share their position appear here.", Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
            }
        }
    }
}

/**
 * True when every word of [query] appears in the node's long name, short name or ID, ignoring case and
 * accents. "!a1b2" and "a1b2" both find a Meshtastic node, and "como base" finds "Como Park Base".
 */
fun nodeMatches(n: MeshNode, query: String): Boolean {
    fun norm(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase()
    val hay = norm("${n.longName} ${n.shortName} ${n.id} ${n.id.removePrefix("!")}")
    return norm(query).split(Regex("\\s+")).filter { it.isNotEmpty() }.all { w -> hay.contains(w.removePrefix("!")) }
}


/** Shares a map pin (Meshtastic waypoint) on the primary channel. */
@Composable
private fun DropPinDialog(hub: Hub, lat: Double, lon: Double, onClose: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var desc by remember { mutableStateOf("") }
    var hours by remember { mutableStateOf("24") }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    AlertDialog(onDismissRequest = onClose, title = { Text("Share a pin") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("At the + in the middle of the map: %.5f, %.5f. Move the map to change it.".format(lat, lon), style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(name, { name = it.take(30) }, singleLine = true, label = { Text("Name") })
            OutlinedTextField(desc, { desc = it.take(100) }, singleLine = true, label = { Text("Description") })
            NumField("Expires after (hours, 0 = never)", hours) { hours = it }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        } },
        confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { scope.launch {
            val mt = hub.radio(ProtocolType.MESHTASTIC) ?: return@launch run { error = "Connect a Meshtastic radio first" }
            val h = hours.toLongOrNull() ?: 24
            val id = kotlin.random.Random.nextInt(1, Int.MAX_VALUE)
            val expire = if (h == 0L) 0 else System.currentTimeMillis() + h * 3_600_000
            mt.sendWaypoint(0, id, name.trim(), desc.trim(), lat, lon, 0, expire)
                .onSuccess { hub.rememberWaypoint(org.highbridge.core.protocol.RadioEvent.Waypoint(ProtocolType.MESHTASTIC, id, name.trim(), desc.trim(), lat, lon, 0, expire, mt.myNodeId.value ?: "me")); onClose() }
                .onFailure { error = it.message }
        } }) { Text("Share") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } })
}
