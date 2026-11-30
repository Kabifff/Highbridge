// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import androidx.compose.foundation.layout.*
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
import org.highbridge.app.ui.theme.protocolColor
import org.highbridge.core.protocol.MeshNode
import org.highbridge.core.protocol.ProtocolType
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
    val shown = remember(nodes, query, only) {
        nodes.entries.filter { (_, n) ->
            (only == null || n.protocol == only) &&
                (query.isBlank() || nodeMatches(n, query))
        }.sortedByDescending { it.value.lastHeardMs }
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
        }
        Spacer(Modifier.height(8.dp))
        if (nodes.isEmpty()) {
            EmptyState(Icons.Default.Hub, "No nodes yet", "Connect a radio. Nodes appear as your radio hears them.")
            return
        }
        if (shown.isEmpty()) {
            EmptyState(Icons.Default.SearchOff, "No matches", "No node's name or ID matches that. Try part of the name, or pick All above.")
            return
        }
        Box(Modifier.fillMaxSize()) {
            val state = rememberLazyListState()
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), state = state, contentPadding = PaddingValues(bottom = 20.dp)) {
                items(shown, key = { it.key }) { (key, n) ->
                    NodeRow(n, positions[key], settings.homeLat, settings.homeLon,
                        onMessage = { nav.openChat(hub.dmKey(n.protocol, n.id)) },
                        onMap = if (positions[key] != null) ({ nav.showOnMap(key) }) else null)
                    HorizontalDivider()
                }
            }
            androidx.compose.foundation.VerticalScrollbar(rememberScrollbarAdapter(state), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        }
    }
}

@Composable
private fun NodeRow(n: MeshNode, pos: NodePosition?, homeLat: Double?, homeLon: Double?, onMessage: () -> Unit, onMap: (() -> Unit)?) {
    ListItem(
        leadingContent = {
            Surface(shape = MaterialTheme.shapes.small, color = protocolColor(n.protocol).copy(alpha = 0.18f)) {
                Text(n.shortName.ifBlank { n.id.takeLast(4) }.take(4), Modifier.padding(horizontal = 8.dp, vertical = 6.dp), fontWeight = FontWeight.Bold,
                    color = protocolColor(n.protocol))
            }
        },
        headlineContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(n.longName.ifBlank { n.id }, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, false))
                Spacer(Modifier.width(8.dp)); ProtocolTag(n.protocol)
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
            Text(bits.joinToString(" · "), maxLines = 1, overflow = TextOverflow.Ellipsis)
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
    val mt = protocolColor(ProtocolType.MESHTASTIC); val mc = protocolColor(ProtocolType.MESHCORE)
    val aprs = protocolColor(ProtocolType.APRS); val rns = protocolColor(ProtocolType.RETICULUM)
    val homeColor = androidx.compose.ui.graphics.Color(0xFFF0A030)
    val markers = remember(positions, nodes, selected, settings.homeLat, settings.homeLon) {
        buildList {
            positions.forEach { (key, pos) ->
                val p = runCatching { ProtocolType.valueOf(key.substringBefore(':')) }.getOrNull() ?: return@forEach
                val n = nodes[key]
                val color = when (p) { ProtocolType.MESHTASTIC -> mt; ProtocolType.MESHCORE -> mc; ProtocolType.APRS -> aprs; ProtocolType.RETICULUM -> rns }
                add(MapMarker(key, pos.lat, pos.lon, n?.longName?.ifBlank { null } ?: n?.shortName ?: key.substringAfter(':'), color, key == selected))
            }
            if (settings.homeLat != null && settings.homeLon != null) add(MapMarker("home", settings.homeLat!!, settings.homeLon!!, "You", homeColor, selected == "home"))
        }
    }
    val focus = nav.mapFocus?.let { positions[it] }
    Box(Modifier.fillMaxSize()) {
        key(nav.mapFocus) {
            TileMap(markers, focus?.lat ?: settings.mapLat, focus?.lon ?: settings.mapLon, if (focus != null) maxOf(settings.mapZoom, 13) else settings.mapZoom,
                Modifier.fillMaxSize(),
                onMove = { lat, lon, z -> hub.store.updateSettings { it.copy(mapLat = lat, mapLon = lon, mapZoom = z) } },
                onSelect = { selected = it })
        }
        val sel = selected
        if (sel != null) {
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
