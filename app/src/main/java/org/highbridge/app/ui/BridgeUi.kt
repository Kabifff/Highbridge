// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.highbridge.core.protocol.MeshChannel
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.feature.bridge.BridgePrivacy
import org.highbridge.feature.bridge.BridgeRule
import org.highbridge.feature.bridge.BridgeRules

/**
 * The bridge's channel pairs, shared by the Android and desktop apps: each pair with a switch, why a pair can't be
 * used, adding a pair from two menus, and suggestions from matching channel names. Only pairs between the
 * [active] networks are shown; others are kept for when those networks are bridged again.
 */
@Composable
fun BridgePairsEditor(
    rules: List<BridgeRule>,
    channels: Map<ProtocolType, List<MeshChannel>>,
    active: Set<ProtocolType>,
    licensed: Set<ProtocolType>,
    onChange: (List<BridgeRule>) -> Unit,
) {
    fun chan(p: ProtocolType, i: Int) = channels[p]?.firstOrNull { it.index == i }
    val shown = rules.filter { it.protocolA in active && it.protocolB in active }
    var note by remember { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(tr("A message on one channel is passed to its partner on the other network, and replies come back the same way. Private channels only pair with private ones."),
            fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (shown.isEmpty()) Text(tr("No channels are paired yet. Add a pair, or let Highbridge suggest some."), fontSize = 13.sp)
        shown.forEach { r ->
            val a = chan(r.protocolA, r.channelA); val b = chan(r.protocolB, r.channelB)
            val missing = listOfNotNull(if (a == null && channels[r.protocolA] != null) r.protocolA to r.channelA else null,
                if (b == null && channels[r.protocolB] != null) r.protocolB to r.channelB else null)
            val problem = BridgePrivacy.check(a, b, licensed)?.let { tr(it.template).format(*it.args.toTypedArray()) }
            Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surface.copy(alpha = 0.6f), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(r.enabled, { on -> onChange(rules.map { if (it === r) it.copy(enabled = on) else it }) })
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            ChannelTag(r.protocolA, a, r.channelA)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.SwapVert, tr("both ways"), Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                                ChannelTag(r.protocolB, b, r.channelB, Modifier.padding(start = 2.dp))
                            }
                        }
                        IconButton(onClick = { onChange(rules - r) }) { Icon(Icons.Default.Close, tr("Remove this pair")) }
                    }
                    val why = when {
                        missing.isNotEmpty() -> missing.joinToString("; ") { (p, i) -> tr("%s channel %d isn't set up on this radio").format(p.shortTag, i) }
                        problem != null -> problem
                        else -> null
                    }
                    if (why != null && r.enabled) Text(tr("Not bridged:") + " " + why, fontSize = 12.sp, color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(start = 4.dp, bottom = 2.dp))
                }
            }
        }
        var adding by remember { mutableStateOf(false) }
        if (adding) PairAdder(channels, active, licensed, rules, onAdd = { onChange(rules + it); adding = false }, onCancel = { adding = false })
        else Line(gapDp = 8) {
            OutlinedButton(onClick = { adding = true; note = null }) { Icon(Icons.Default.Add, null, Modifier.size(18.dp)); Text(" " + tr("Add a pair")) }
            OutlinedButton(onClick = {
                val have = rules.map { setOf(it.protocolA to it.channelA, it.protocolB to it.channelB) }.toSet()
                val fresh = BridgeRules.suggest(channels, active, licensed).filter { setOf(it.protocolA to it.channelA, it.protocolB to it.channelB) !in have }
                if (fresh.isNotEmpty()) onChange(rules + fresh)
                note = if (fresh.isEmpty()) tr("No new matches. Channels pair up when their names match, like \"St Paul\" and \"StPaul\".")
                    else if (fresh.size == 1) tr("Added 1 pair") else tr("Added %d pairs").format(fresh.size)
            }) { Icon(Icons.Default.AutoAwesome, null, Modifier.size(18.dp)); Text(" " + tr("Suggest pairs")) }
        }
        note?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

/** "MC · West Seventh" with a lock for a private channel or a globe for an open one. */
@Composable
private fun ChannelTag(p: ProtocolType, c: MeshChannel?, index: Int, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (c != null) Icon(if (BridgePrivacy.isOpen(c)) Icons.Default.Public else Icons.Default.Lock,
            tr(if (BridgePrivacy.isOpen(c)) "open" else "private"), Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(" ${p.shortTag} · ", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(c?.name ?: tr("channel %d").format(index), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun PairAdder(channels: Map<ProtocolType, List<MeshChannel>>, active: Set<ProtocolType>, licensed: Set<ProtocolType>,
                      rules: List<BridgeRule>, onAdd: (BridgeRule) -> Unit, onCancel: () -> Unit) {
    val all = active.sortedBy { it.ordinal }.flatMap { p -> channels[p].orEmpty().map { p to it } }
    var left by remember { mutableStateOf(all.firstOrNull()) }
    var right by remember { mutableStateOf(all.firstOrNull { it.first != all.firstOrNull()?.first }) }
    Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surface.copy(alpha = 0.6f), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(tr("New pair"), fontWeight = FontWeight.SemiBold)
            if (all.isEmpty()) { Text(tr("Connect the radios first, so Highbridge can list their channels."), fontSize = 13.sp); TextButton(onClick = onCancel) { Text(tr("Cancel")) }; return@Column }
            ChannelPicker(all, left) { left = it }
            Icon(Icons.Default.SwapHoriz, null, Modifier.padding(start = 12.dp), tint = MaterialTheme.colorScheme.primary)
            ChannelPicker(all, right) { right = it }
            val l = left; val r = right
            val dup = l != null && r != null && rules.any { setOf(it.protocolA to it.channelA, it.protocolB to it.channelB) == setOf(l.first to l.second.index, r.first to r.second.index) }
            val problem = if (l == null || r == null) tr("Pick a channel on each side") else if (dup) tr("These two are already paired") else BridgePrivacy.check(l.second, r.second, licensed)?.let { tr(it.template).format(*it.args.toTypedArray()) }
            problem?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error) }
            Line(gapDp = 8) {
                Button(onClick = { if (l != null && r != null) onAdd(BridgeRule(BridgeRules.id(l.first, l.second.index, r.first, r.second.index), l.first, l.second.index, r.first, r.second.index)) },
                    enabled = problem == null) { Text(tr("Add")) }
                TextButton(onClick = onCancel) { Text(tr("Cancel")) }
            }
        }
    }
}

@Composable
private fun ChannelPicker(all: List<Pair<ProtocolType, MeshChannel>>, chosen: Pair<ProtocolType, MeshChannel>?, onPick: (Pair<ProtocolType, MeshChannel>) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
            Text(chosen?.let { (p, c) -> "${p.shortTag} · ${c.name}  (" + tr(if (BridgePrivacy.isOpen(c)) "open" else "private") + ")" } ?: tr("Choose a channel"),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        DropdownMenu(open, { open = false }) {
            all.forEach { (p, c) ->
                DropdownMenuItem(text = { Text("${p.shortTag} · ${c.index}: ${c.name}  (" + tr(if (BridgePrivacy.isOpen(c)) "open" else "private") + ")") },
                    onClick = { onPick(p to c); open = false },
                    leadingIcon = { Icon(if (BridgePrivacy.isOpen(c)) Icons.Default.Public else Icons.Default.Lock, null, Modifier.size(16.dp)) })
            }
        }
    }
}

/** The switch for passing on private messages, with how it works in plain words. */
@Composable
fun BridgeRelayPanel(on: Boolean, onChange: (Boolean) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(tr("Pass on private messages"), fontWeight = FontWeight.SemiBold)
                Text(tr("Off unless you turn it on"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(on, onChange)
        }
        Text(tr("Anyone can send your radio a private message that starts with @ and a name, like \"@Bob see you at 7\". Highbridge sends it privately to Bob on the other network, tagged with who wrote it, and tells Bob how to answer. Use brackets for names with spaces: @[Bob Smith]."),
            fontSize = 13.sp)
        Text(tr("Your other private messages stay with you. Each person can send 10 relayed messages every 10 minutes."),
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** What the bridge always does, in plain words. */
@Composable
fun BridgeSafetyNotes() {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf(
            "Every message is tagged with where it came from, like [MT:Alice].",
            "Private channels only pair with private channels, so nothing private is published by accident.",
            "Messages stay encrypted on the air on both networks. The device running the bridge reads each one as it passes it on, like a translator, so only run a bridge for people who trust you.",
            "Private messages are passed on only when they start with @Name and the relay is on.",
            "Long messages are trimmed to fit the other network (160 bytes on MeshCore).",
            "Echoes are stopped, so nothing loops forever.",
        ).forEach { line ->
            Row { Text("•", Modifier.width(14.dp)); Text(tr(line), fontSize = 13.sp) }
        }
    }
}
