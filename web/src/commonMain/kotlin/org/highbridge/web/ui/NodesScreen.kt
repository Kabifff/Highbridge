// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.web.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.highbridge.app.ui.theme.protocolColor
import org.highbridge.web.Browser
import org.highbridge.web.WebHub

@Composable
fun NodesScreen(hub: WebHub, openChat: (String) -> Unit) {
    val nodes by hub.nodes.collectAsState()
    var query by remember { mutableStateOf("") }
    val list = remember(nodes, query) {
        nodes.values.filter { query.isBlank() || it.longName.contains(query, true) || it.shortName.contains(query, true) || it.id.contains(query, true) }
            .sortedByDescending { it.lastHeardMs }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 920.dp).fillMaxWidth().padding(horizontal = 20.dp)) {
            PageTitle("Nodes", "Everyone your radios have heard, newest first. ${nodes.size} in all.")
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), placeholder = { Text("Search by name or ID") },
                leadingIcon = { Icon(Icons.Filled.Search, null) }, singleLine = true)
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 12.dp)) {
                if (list.isEmpty()) item {
                    Text(if (nodes.isEmpty()) "No nodes yet. Connect a radio; nodes appear as their adverts and messages are heard."
                        else "No node matches \"$query\".", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                items(list, key = { "${it.protocol.name}:${it.id}" }) { n ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(40.dp).clip(CircleShape).background(protocolColor(n.protocol)), contentAlignment = Alignment.Center) {
                            Text(n.shortName.ifBlank { n.longName.take(2) }.take(4), color = MaterialTheme.colorScheme.surface,
                                style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(n.longName.ifBlank { n.id }, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(listOfNotNull(WebHub.label(n.protocol), n.id,
                                if (n.hopsAway == 0) "direct" else "${n.hopsAway} ${if (n.hopsAway == 1) "hop" else "hops"}",
                                n.snr?.let { "SNR ${(it * 10).toInt() / 10.0} dB" }, n.rssi?.let { "$it dBm" },
                                n.batteryPct?.let { "battery $it%" }, Browser.ago(n.lastHeardMs)).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                        }
                        Spacer(Modifier.width(8.dp))
                        OutlinedButton(onClick = { openChat(hub.dmKey(n.protocol, n.id)) }) { Text("Message") }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }
    }
}
