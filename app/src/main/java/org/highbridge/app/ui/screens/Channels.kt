// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui.screens

import org.highbridge.app.ui.tr

import org.highbridge.app.ui.toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.launch
import org.highbridge.app.HighbridgeApp
import org.highbridge.app.LocalNav
import org.highbridge.app.ui.HbCard
import org.highbridge.app.ui.HbHeader
import org.highbridge.app.ui.ProtocolBadge
import org.highbridge.app.ui.SectionLabel
import org.highbridge.core.protocol.EncryptedChannel
import org.highbridge.core.protocol.ProtocolType

/** Make private channels with strong random keys, and share them face to face with a QR code (no internet). */
@Composable
fun ChannelsScreen(importUri: String?) {
    val app = HighbridgeApp.instance
    val ctx = LocalContext.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val saved by app.db.dao().channels().collectAsState(emptyList())
    var proto by remember { mutableStateOf(ProtocolType.MESHTASTIC) }
    var name by remember { mutableStateOf("") }
    var slot by remember { mutableStateOf("") } // empty = next free slot
    var showing by remember { mutableStateOf<EncryptedChannel?>(null) }
    var pendingImport by remember { mutableStateOf<EncryptedChannel?>(null) }
    // A Meshtastic channel link (meshtastic.org/e/#…) can carry several channels: add them, or replace yours with them.
    var pendingSet by remember { mutableStateOf<Pair<List<EncryptedChannel>, Boolean>?>(null) }
    var pasted by remember { mutableStateOf("") }
    var joinName by remember { mutableStateOf("") }
    var joinSecret by remember { mutableStateOf("") }
    var joinError by remember { mutableStateOf<String?>(null) }
    var joining by remember { mutableStateOf(false) }
    fun openLink(text: String): Boolean {
        val t = text.trim()
        if (org.highbridge.protocol.meshtastic.MeshtasticChannelLink.isLink(t)) {
            runCatching { org.highbridge.protocol.meshtastic.MeshtasticChannelLink.channels(t) }
                .onSuccess { pendingSet = it to org.highbridge.protocol.meshtastic.MeshtasticChannelLink.wantsAdd(t) }
                .onFailure { ctx.toast(it.message, long = true) }
            return true
        }
        EncryptedChannel.fromShareUri(t)?.let { pendingImport = it; return true }
        return false
    }
    val slotNum = slot.toIntOrNull() ?: EncryptedChannel.AUTO_SLOT
    val error = EncryptedChannel.validate(proto, slotNum, name.trim())

    LaunchedEffect(importUri) {
        val u = importUri ?: return@LaunchedEffect
        if (u.startsWith("meshcore://contact/", true)) {
            // A MeshCore contact from an NFC tag: add it to the radio's contacts, as a scanned code does.
            val mc = app.radios.meshcore ?: run { ctx.toast(tr("Connect your MeshCore radio to add contacts"), long = true); return@LaunchedEffect }
            mc.importContact(u).onSuccess { ctx.toast("Added $it to your MeshCore contacts") }.onFailure { ctx.toast(it.message, long = true) }
            return@LaunchedEffect
        }
        if (!openLink(u)) ctx.toast(tr("That channel link isn't valid"), long = true)
    }
    val scan = rememberLauncherForActivityResult(ScanContract()) { r ->
        val text = r.contents
        if (text != null && text.startsWith("meshcore://contact/", true)) {
            // A MeshCore contact code: add it to the radio's contacts.
            scope.launch {
                val mc = app.radios.meshcore ?: run { ctx.toast(tr("Connect your MeshCore radio to add contacts"), long = true); return@launch }
                mc.importContact(text).onSuccess { ctx.toast("Added $it to your MeshCore contacts") }.onFailure { ctx.toast(it.message, long = true) }
            }
            return@rememberLauncherForActivityResult
        }
        if (text != null && !openLink(text)) ctx.toast(tr("That QR code isn't a channel or contact code"), long = true)
    }

    LazyColumn(Modifier.fillMaxSize()) {
        item { HbHeader(tr("Channels"), tr("Private channels with random keys"), onBack = { nav.popBackStack() }) }
        item {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                HbCard {
                    Text(tr("New private channel"), fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { supportedProtocols.forEach { p -> FilterChip(proto == p, { proto = p }, { Text(p.shortTag) }) } }
                    Text(when (proto) {
                        ProtocolType.MESHTASTIC -> "256-bit AES key, slots 1–7 (slot 0 is your primary channel)"
                        ProtocolType.MESHCORE -> "128-bit key (the most MeshCore firmware accepts)"
                        ProtocolType.RETICULUM -> "512-bit key for a Reticulum group"
                        ProtocolType.APRS -> "APRS has no private channels"
                    }, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text(tr("Name")) }, singleLine = true)
                    OutlinedTextField(slot, { slot = it.filter(Char::isDigit) }, Modifier.fillMaxWidth(), label = { Text(tr("Slot (empty = next free slot)")) }, singleLine = true)
                    if (error != null && name.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                    Button(enabled = error == null, onClick = {
                        val c = EncryptedChannel.createRandom(proto, slotNum, name)
                        name = ""
                        scope.launch {
                            app.radios.applyChannel(c).onSuccess { showing = it; ctx.toast("Loaded in slot ${it.slotIndex}") }
                                .onFailure { showing = c.takeIf { it.slotIndex >= 0 }; ctx.toast(it.message, long = true) }
                        }
                    }) { Text(tr("Create and load")) }
                }
                OutlinedButton(onClick = { scan.launch(ScanOptions().setPrompt("Scan a channel QR code").setBeepEnabled(false).setOrientationLocked(false)) }, Modifier.fillMaxWidth()) {
                    Text(tr("Scan a channel QR code"))
                }
                org.highbridge.app.ui.HbFoldCard(tr("Join with a link"), tr("Paste a channel link from the Meshtastic app (meshtastic.org/e/…), the MeshCore app (meshcore://channel/…) or Highbridge."), key = "channels:link") {
                    OutlinedTextField(pasted, { pasted = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("https://meshtastic.org/e/#…") })
                    Button(enabled = pasted.isNotBlank(), onClick = { if (openLink(pasted)) pasted = "" else ctx.toast(tr("That channel link isn't valid"), long = true) }) { Text(tr("Join")) }
                }
                org.highbridge.app.ui.HbFoldCard(tr("Join by name and key"), tr("For a MeshCore channel that already exists: type its name and secret key."), key = "channels:key") {
                    MeshCoreKeyFields(joinName, { joinName = it; joinError = null }, joinSecret, { joinSecret = it; joinError = null }, tr("Name (or #hashtag)"), joinError)
                    Text(tr("A name starting with # is a hashtag channel: anyone who knows the name can join, so leave the secret empty."),
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(enabled = !joining && joinName.isNotBlank(), onClick = {
                        runCatching { EncryptedChannel.meshCoreByName(joinName, joinSecret) }.onFailure { joinError = it.message }.onSuccess { c ->
                            joining = true
                            scope.launch {
                                app.radios.applyChannel(c)
                                    .onSuccess { joinName = ""; joinSecret = ""; ctx.toast(tr("%s is on your radio, slot %d").format(it.name, it.slotIndex)) }
                                    .onFailure { ctx.toast(it.message, long = true) }
                                joining = false
                            }
                        }
                    }) { Text(tr("Join")) }
                }
            }
        }
        if (saved.isNotEmpty()) item { SectionLabel(tr("Saved channels")) }
        items(saved, key = { it.id }) { c ->
            val ch = EncryptedChannel(c.id, ProtocolType.valueOf(c.protocol), c.slot, c.name, c.keyB64)
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ProtocolBadge(ch.protocol)
                Column(Modifier.weight(1f)) { Text(c.name, fontWeight = FontWeight.Bold); Text("Slot ${c.slot}", fontSize = 12.sp) }
                TextButton(onClick = { showing = ch }) { Text(tr("Share")) }
                TextButton(onClick = { scope.launch { app.radios.applyChannel(ch).let { ctx.toast(it.exceptionOrNull()?.message ?: "Loaded") } } }) { Text(tr("Load")) }
                TextButton(onClick = { scope.launch { app.db.dao().deleteChannel(c.id) } }) { Text(tr("Delete")) }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        }
    }

    showing?.let { c -> ChannelQrDialog(c) { showing = null } }
    pendingSet?.let { (list, add) ->
        val mt = app.radios.meshtastic
        fun done(lines: List<Result<*>>) { val bad = lines.mapNotNull { it.exceptionOrNull()?.message }; ctx.toast(bad.firstOrNull() ?: tr("Channels loaded on your radio"), long = true) }
        org.highbridge.app.ui.HbAlertDialog(onDismissRequest = { pendingSet = null },
            title = { Text(tr("%d Meshtastic channels").format(list.size)) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                list.forEachIndexed { i, c -> Text("${i + 1}. " + c.name.ifBlank { tr("Default (primary)") }) }
                Text(tr(if (add) "The link asks to add these to your channels." else "The link asks to replace your channels with these."), fontSize = 12.sp)
                Text(tr("Replacing makes the first one your primary channel and empties the slots after the last one."), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (mt == null) Text(tr("Connect a Meshtastic radio first."), color = MaterialTheme.colorScheme.error)
            } },
            confirmButton = { Row {
                TextButton(enabled = mt != null, onClick = { pendingSet = null; scope.launch { done(list.map { app.radios.applyChannel(it) }) } }) { Text(tr("Add")) }
                TextButton(enabled = mt != null, onClick = {
                    pendingSet = null
                    scope.launch {
                        val results = list.mapIndexed { i, c -> app.radios.applyChannel(c.copy(slotIndex = i)) }
                        val extra = mt?.channels?.value?.map { it.index }?.filter { it in list.size..7 }.orEmpty().map { mt!!.removeChannel(it) }
                        done(results + extra)
                    }
                }) { Text(tr("Replace")) }
            } },
            dismissButton = { TextButton(onClick = { pendingSet = null }) { Text(tr("Cancel")) } })
    }
    pendingImport?.let { c ->
        org.highbridge.app.ui.HbAlertDialog(onDismissRequest = { pendingImport = null },
            confirmButton = { TextButton(onClick = { pendingImport = null; scope.launch { app.radios.applyChannel(c).let { ctx.toast(it.exceptionOrNull()?.message ?: "Joined ${c.name}", long = true) } } }) { Text(tr("Join")) } },
            dismissButton = { TextButton(onClick = { pendingImport = null }) { Text(tr("Cancel")) } },
            title = { Text("Join ${c.name}?") }, text = { Text("${c.protocol.name.lowercase().replaceFirstChar { it.uppercase() }} channel. " +
                if (c.slotIndex == EncryptedChannel.AUTO_SLOT) "It goes in the next free slot on your radio." else "Slot ${c.slotIndex}: this replaces whatever is in that slot on your radio.") })
    }
}
