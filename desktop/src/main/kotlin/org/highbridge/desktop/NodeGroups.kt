// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.highbridge.app.ui.ContactGroups
import org.highbridge.app.ui.NodeExport
import org.highbridge.app.ui.NodePing
import org.highbridge.app.ui.PingSizes
import org.highbridge.app.ui.theme.protocolColor
import org.highbridge.core.protocol.MeshNode
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.protocol.meshcore.MeshCoreRadio

/** Your node groups, decoded from settings. */
fun Settings.groups(): Map<String, List<String>> = ContactGroups.decode(contactGroups)

fun Store.setGroups(m: Map<String, List<String>>) = updateSettings { it.copy(contactGroups = ContactGroups.encode(m)) }

/** The node list as JSON (the same format as the Android app's export). */
fun nodesJson(hub: Hub): String {
    val s = hub.store.settings.value
    val groups = s.groups()
    val positions = hub.positions.value
    val rows = hub.nodes.value.map { (key, n) ->
        val pos = positions[key]
        NodeExport.Row(n.protocol.name, n.id, n.shortName, n.longName, n.lastHeardMs, n.hopsAway.takeIf { it >= 0 }, n.snr, n.rssi, n.batteryPct, n.voltage,
            pos?.lat, pos?.lon, null, key in s.favorites, s.nicknames[key], ContactGroups.groupsOf(groups, key))
    }.sortedByDescending { it.lastHeardMs }
    return NodeExport.json(rows, AppInfo.version)
}

/** Saves the node list to a file you pick; returns a line to show, or null when cancelled. */
suspend fun exportNodes(hub: Hub): String? {
    val f = saveFile(tr("Export node list (JSON)"), "highbridge-nodes.json") ?: return null
    return runCatching { withContext(Dispatchers.IO) { f.writeText(nodesJson(hub)) } }
        .fold({ tr("Saved %s").format(f.name) }, { it.message ?: tr("Couldn't save that file") })
}

suspend fun exportMeshCoreContacts(mc: MeshCoreRadio): String? {
    val f = saveFile(tr("Export MeshCore contacts"), "meshcore-contacts.json") ?: return null
    return runCatching { withContext(Dispatchers.IO) { f.writeText(mc.exportContacts()) } }
        .fold({ tr("Saved %s").format(f.name) }, { it.message ?: tr("Couldn't save that file") })
}

suspend fun importMeshCoreContacts(mc: MeshCoreRadio): String? {
    val f = openFile(tr("Import MeshCore contacts…"), "*.json") ?: return null
    val text = runCatching { withContext(Dispatchers.IO) { f.readText() } }.getOrNull() ?: return tr("Couldn't open that file")
    return mc.importContacts(text).fold({ (added, had) -> tr("Added %d contacts (%d already there)").format(added, had) }, { it.message ?: tr("Couldn't open that file") })
}

/** Make, rename and delete your node groups. */
@Composable
fun GroupsDialog(groups: Map<String, List<String>>, onChange: (Map<String, List<String>>) -> Unit, onClose: () -> Unit) {
    var newName by remember { mutableStateOf("") }
    var renaming by remember { mutableStateOf<String?>(null) }
    var renameTo by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = onClose, confirmButton = { TextButton(onClick = onClose) { Text("Done") } },
        title = { Text("Groups") },
        text = {
            Column(Modifier.widthIn(min = 360.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Sort nodes into groups on this device, then pick a group above the node list to see just those. Add a node to a group from its page.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                groups.forEach { (g, keys) ->
                    if (renaming == g) Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(renameTo, { renameTo = it.take(ContactGroups.MAX_NAME) }, Modifier.weight(1f), singleLine = true)
                        TextButton(onClick = { onChange(ContactGroups.rename(groups, g, renameTo)); renaming = null }) { Text("Save") }
                    } else Row(verticalAlignment = Alignment.CenterVertically) {
                        RawText("$g · ${keys.size}", Modifier.weight(1f))
                        TextButton(onClick = { renaming = g; renameTo = g }) { Text("Rename") }
                        TextButton(onClick = { onChange(ContactGroups.remove(groups, g)) }) { Text("Delete") }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(newName, { newName = it.take(ContactGroups.MAX_NAME) }, Modifier.weight(1f), singleLine = true,
                        placeholder = { Text("New group") })
                    TextButton(onClick = { onChange(ContactGroups.create(groups, newName)); newName = "" }, enabled = newName.isNotBlank()) { Text("Add") }
                }
            }
        })
}

/** One line per node: short name, name, when heard, hops and signal. */
@Composable
fun CompactNodeRow(n: MeshNode, favorite: Boolean, selected: Boolean, onOpen: () -> Unit) {
    Surface(color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen)) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            RawText(n.shortName.ifBlank { n.id.takeLast(4) }.take(4), Modifier.width(44.dp), fontWeight = FontWeight.Bold, color = protocolColor(n.protocol), fontSize = 13.sp)
            RawText(n.longName.ifBlank { n.id }, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
            if (favorite) RawText("★", color = androidx.compose.ui.graphics.Color(0xFFF0A030), fontSize = 13.sp)
            val bits = buildList {
                if (n.hopsAway > 0) add("${n.hopsAway}h")
                n.snr?.let { add("%.0f dB".format(it)) }
                n.batteryPct?.takeIf { it in 0..100 }?.let { add("$it%") }
                add(ago(n.lastHeardMs))
            }
            RawText(bits.joinToString(" · "), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

/** On a node's page: which of your groups it's in, and a timed ping. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NodeGroupsAndPing(hub: Hub, key: String, protocol: ProtocolType, nodeId: String, isMe: Boolean) {
    val settings by hub.store.settings.collectAsState()
    val groups = remember(settings.contactGroups) { settings.groups() }
    var manage by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    SectionCard("Groups", if (groups.isEmpty()) "Sort nodes into groups to filter the node list." else null) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            groups.forEach { (g, keys) -> FilterChip(key in keys, { hub.store.setGroups(ContactGroups.toggle(groups, g, key)) }, { RawText(g) }) }
            AssistChip({ manage = true }, { Text(if (groups.isEmpty()) "Make a group" else "Edit groups") })
        }
    }
    if (manage) GroupsDialog(groups, { hub.store.setGroups(it) }) { manage = false }
    if (isMe || (protocol != ProtocolType.MESHTASTIC && protocol != ProtocolType.MESHCORE)) return
    var result by remember(key) { mutableStateOf<String?>(null) }
    var busy by remember(key) { mutableStateOf(false) }
    SectionCard("Ping", "Sends a short direct message and times the delivery receipt. A bigger ping shows whether longer messages get through.") {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Picker("Size", PingSizes.CHOICES.map { it to PingSizes.label(it) }, settings.pingSize) { c -> hub.store.updateSettings { it.copy(pingSize = c) } }
            Button(onClick = {
                val r = hub.radio(protocol) ?: run { result = tr("Not connected"); return@Button }
                busy = true; result = tr("Waiting for an answer…")
                scope.launch { result = NodePing.resultText(NodePing.ping(r, nodeId, settings.pingSize)); busy = false }
            }, enabled = !busy) { Text("Ping") }
        }
        result?.let { RawText(it) }
    }
}

/** Who has posted on a channel lately, from the messages kept on this computer. A channel has no member list, so this is the next best thing. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChannelMembersDialog(hub: Hub, conv: String, title: String, onOpen: (String) -> Unit, onClose: () -> Unit) {
    val messages by hub.store.messages.collectAsState()
    var days by remember { mutableStateOf(7) }
    val people = remember(messages[conv], days) {
        val since = if (days == 0) 0L else System.currentTimeMillis() - days * 86_400_000L
        org.highbridge.app.ui.ChannelMembers.of(messages[conv].orEmpty().map { org.highbridge.app.ui.ChannelMembers.Msg(it.fromId, it.fromName, it.timeMs, it.mine) }, since)
    }
    val protocol = runCatching { ProtocolType.valueOf(conv.substringBefore(':')) }.getOrNull()
    AlertDialog(onDismissRequest = onClose, confirmButton = { TextButton(onClick = onClose) { Text("Done") } },
        title = { RawText(tr("Who's in %s").format(title)) },
        text = {
            Column(Modifier.widthIn(min = 380.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Channels have no member list. These are the people heard here, from the messages on this computer.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    org.highbridge.app.ui.ChannelMembers.WINDOWS.forEach { d -> FilterChip(days == d, { days = d }, { RawText(org.highbridge.app.ui.ChannelMembers.windowLabel(d)) }) }
                }
                if (people.isEmpty()) Text("Nobody heard here in that time.")
                val scroll = androidx.compose.foundation.rememberScrollState()
                Column(Modifier.heightIn(max = 380.dp).verticalScroll(scroll)) {
                    people.forEach { p ->
                        val dm = p.fromId.takeIf { protocol != null && it.isNotBlank() && !it.startsWith("name:") && hub.nodes.value.containsKey("${protocol.name}:$it") }
                            ?.let { hub.dmKey(protocol!!, it) }
                        Column(Modifier.fillMaxWidth().let { m -> if (dm != null) m.clickable { onOpen(dm) } else m }.padding(vertical = 5.dp)) {
                            RawText(p.name, fontWeight = FontWeight.Medium)
                            RawText((if (p.messages == 1) tr("1 message") else tr("%d messages").format(p.messages)) + " · " + ago(p.lastMs),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        })
}
