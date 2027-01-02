// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.web.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.highbridge.app.ui.theme.protocolColor
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.desktop.ChannelLinks
import org.highbridge.web.Browser
import org.highbridge.web.WebHub

@Composable
fun ChannelsScreen(hub: WebHub, openChat: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val radios by hub.radios.collectAsState()
    val channels by hub.channels.collectAsState()
    var link by remember { mutableStateOf("") }
    var newName by remember { mutableStateOf("") }
    var nameKey by remember { mutableStateOf("") }
    var joinName by remember { mutableStateOf("") }
    var target by remember(radios.keys) { mutableStateOf(radios.keys.firstOrNull() ?: ProtocolType.MESHCORE) }
    var created by remember { mutableStateOf<String?>(null) }
    var export by remember { mutableStateOf<String?>(null) }
    export?.let { data ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { export = null },
            title = { Text("Export channel QR?") },
            text = { Text("This image includes the channel key. Anyone who scans it can join. Share it only with people you trust.") },
            confirmButton = {
                TextButton(onClick = {
                    export = null
                    hub.toast(runCatching { Browser.exportQr(data) }.getOrDefault("QR export failed. Try copying the link."))
                }) { Text(if (Browser.edition == "web") "Download PNG" else "Copy QR image") }
            },
            dismissButton = { TextButton(onClick = { export = null }) { Text("Cancel") } })
    }

    PageColumn {
        PageTitle("Channels", "The channels on your radios. Join one from a link, by name, or make your own private channel.")
        if (radios.isEmpty()) {
            Text("Connect a radio to see and change its channels.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@PageColumn
        }
        radios.keys.forEach { p ->
            Text("${WebHub.label(p)} radio", style = MaterialTheme.typography.titleMedium, color = protocolColor(p))
            Spacer(Modifier.height(6.dp))
            val list = channels[p].orEmpty().filter { it.name.isNotBlank() || it.index == 0 }
            if (list.isEmpty()) Text("Reading channels…", color = MaterialTheme.colorScheme.onSurfaceVariant)
            list.forEach { c ->
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (c.isEncrypted) Icons.Filled.Lock else Icons.Filled.Public, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(c.name.ifBlank { if (p == ProtocolType.MESHCORE) "Public" else "Primary" }, style = MaterialTheme.typography.bodyLarge)
                        Text("Slot ${c.index}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { openChat("${p.name}:ch:${c.index}") }) { Text("Open") }
                    IconButton(onClick = {
                        export = hub.shareLink(p, c.index)
                        if (export == null) hub.toast("This radio didn't share that channel's key")
                    }) { Text("QR") }
                    IconButton(onClick = {
                        val l = hub.shareLink(p, c.index)
                        if (l == null) hub.toast("This radio didn't share that channel's key") else { Browser.copy(l); hub.toast("Link copied: paste it to share ${c.name}") }
                    }) { Icon(Icons.Filled.ContentCopy, "Copy a link to this channel") }
                    if (p == ProtocolType.MESHCORE && c.index != 0) IconButton(onClick = {
                        scope.launch { hub.removeChannel(p, c.index).fold({ hub.toast("${c.name} removed") }, { hub.toast(it.message ?: "Couldn't remove it") }) }
                    }) { Icon(Icons.Filled.Delete, "Remove this channel from the radio") }
                }
            }
            Spacer(Modifier.height(4.dp))
            OutlinedButton(onClick = { scope.launch { hub.joinStPaul(p).filter { !it.first }.forEach { hub.toast(it.second) }; hub.toast("Saint Paul Mesh channels added") } }) {
                Text("Add the Saint Paul Mesh channels")
            }
            Spacer(Modifier.height(20.dp))
        }

        SectionCard("Join from a link") {
            Text("Paste a meshtastic.org/e/ link, a meshcore://channel link or a Highbridge channel link.", style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(link, { link = it }, Modifier.fillMaxWidth(), placeholder = { Text("Channel link") }, singleLine = true)
            Spacer(Modifier.height(8.dp))
            Button(onClick = {
                scope.launch {
                    runCatching { hub.joinLink(link) }.fold({ r -> r.forEach { hub.toast(it.second) }; if (r.all { it.first }) link = "" }, { hub.toast(it.message ?: "That link didn't work") })
                }
            }, enabled = link.isNotBlank()) { Text("Join") }
        }

        SectionCard("Join by name and key") {
            RadioPicker(radios.keys, target) { target = it }
            Text(if (target == ProtocolType.MESHCORE) "Start the name with # for a public hashtag channel anyone can join (leave the secret empty). Otherwise enter its 32-character secret."
                else "Enter the channel's name and key (Base64). Leave the key empty for Meshtastic's default key.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(joinName, { joinName = it }, Modifier.weight(1f), placeholder = { Text(if (target == ProtocolType.MESHCORE) "#stpaul" else "Name") }, singleLine = true)
                OutlinedTextField(nameKey, { nameKey = it }, Modifier.weight(1f), placeholder = { Text(if (target == ProtocolType.MESHCORE) "Secret (optional for #)" else "Key (optional)") }, singleLine = true)
            }
            Spacer(Modifier.height(8.dp))
            Button(onClick = { scope.launch { hub.joinByName(target, joinName, nameKey).fold({ hub.toast(it); joinName = ""; nameKey = "" }, { hub.toast(it.message ?: "Couldn't add it") }) } },
                enabled = joinName.isNotBlank()) { Text("Join") }
        }

        SectionCard("Make a private channel") {
            RadioPicker(radios.keys, target) { target = it }
            Text("Highbridge makes a new random key. Share the link face to face with the people you want in it.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(newName, { newName = it }, Modifier.fillMaxWidth(), placeholder = { Text("Channel name") }, singleLine = true)
            Spacer(Modifier.height(8.dp))
            Button(onClick = {
                scope.launch {
                    hub.createPrivate(target, newName).fold({ c ->
                        val l = if (c.protocol == ProtocolType.MESHCORE) ChannelLinks.meshCoreUri(c.name, c.rawKeyBytes()) else ChannelLinks.meshtasticUrl(c.name, c.rawKeyBytes(), null)
                        created = l; newName = ""; hub.toast("${c.name} created")
                    }, { hub.toast(it.message ?: "Couldn't create it") })
                }
            }, enabled = newName.isNotBlank()) { Text("Create") }
            created?.let { l ->
                Spacer(Modifier.height(8.dp))
                Text("Share link:", style = MaterialTheme.typography.labelLarge)
                Text(l, style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { Browser.copy(l); hub.toast("Link copied") }) { Text("Copy link") }
                TextButton(onClick = { export = l }) { Text("Export QR image") }
            }
        }
    }
}

@Composable
private fun RadioPicker(options: Set<ProtocolType>, value: ProtocolType, onPick: (ProtocolType) -> Unit) {
    if (options.size < 2) return
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { p -> FilterChip(selected = value == p, onClick = { onPick(p) }, label = { Text(WebHub.label(p)) }) }
    }
    Spacer(Modifier.height(6.dp))
}

/**
 * A card that folds to its title and a line saying what's inside, so a page opens as a short list. What you open stays
 * open while the app runs. [foldKey] names its open state (the radio settings use the same keys as the other apps, so
 * their jump bar can open the section it jumps to). The [summary] shows in full once the card is open.
 */
@Composable
fun SectionCard(title: String, summary: String? = null, foldKey: String = title, content: @Composable () -> Unit) {
    val open = org.highbridge.app.ui.OpenSections.isOpen(foldKey)
    Card(Modifier.fillMaxWidth().padding(bottom = 12.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(Modifier.fillMaxWidth().clickable(role = androidx.compose.ui.semantics.Role.Button) { org.highbridge.app.ui.OpenSections.toggle(foldKey) }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    if (summary != null) Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = if (open) Int.MAX_VALUE else 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
                Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, if (open) "Close" else "Open", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (open) {
                Spacer(Modifier.height(8.dp))
                Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) { content() }
            }
        }
    }
}
