// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.highbridge.app.HighbridgeApp
import org.highbridge.app.ui.HbHeader
import org.highbridge.app.LocalNav
import org.highbridge.app.ui.tr
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.protocol.meshcore.MC
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Every packet the MeshCore radio hears on air, live: what kind it is, how it was routed, which repeaters it
 * came through, and how strong it was. Kept on this phone only, and only while the log is on.
 */
@Composable
fun PacketLogScreen() {
    val app = HighbridgeApp.instance
    val nav = LocalNav.current
    var on by remember { mutableStateOf(app.radios.packetLogOn) }
    val rows by app.radios.packetLog.collectAsState()
    val radios by app.radios.radios.collectAsState()
    val mc = radios[ProtocolType.MESHCORE]
    val nodes by app.db.dao().nodes().collectAsState(emptyList())
    val names = remember(nodes) { nodes.filter { it.protocol == ProtocolType.MESHCORE.name && !it.id.startsWith("name:") }.associate { it.id.lowercase() to it.longName.ifBlank { it.shortName } } }
    fun nameOf(h: String) = names.entries.firstOrNull { it.key.startsWith(h) }?.value ?: h.uppercase()
    val channels = mc?.channels?.collectAsState()?.value.orEmpty().associate { it.index to it.name }
    var filter by remember { mutableStateOf<Int?>(null) }
    var open by remember { mutableStateOf<Int?>(null) }
    val time = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
    val shown = rows.filter { filter == null || it.payloadType == filter }

    LazyColumn(Modifier.fillMaxSize()) {
        item { HbHeader(tr("Packet log"), tr("What your MeshCore radio hears on air"), onBack = { nav.popBackStack() }) }
        item {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(tr("Record packets"), fontWeight = FontWeight.Bold)
                        Text(tr("Keeps the last 500 on this phone while on. Messages stay encrypted; only the radio details show."), fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(on, { on = it; app.radios.packetLogOn = it })
                }
                if (mc == null) Text(tr("Connect a MeshCore radio to see its packets."), fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
                @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(filter == null, { filter = null }, { Text(tr("All")) })
                    listOf(0x05, 0x04, 0x02, 0x03).forEach { t -> FilterChip(filter == t, { filter = if (filter == t) null else t }, { Text(tr(MC.payloadTypeName(t))) }) }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("%d packets").format(shown.size), fontSize = 12.sp)
                    TextButton(onClick = { app.radios.clearPacketLog() }) { Text(tr("Clear")) }
                }
            }
        }
        items(shown.indices.toList()) { i ->
            val r = shown[i]
            Column(Modifier.fillMaxWidth().clickable { open = if (open == i) null else i }.padding(horizontal = 20.dp, vertical = 8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(tr(MC.payloadTypeName(r.payloadType)) + (r.channelIdx?.let { c -> " · " + (channels[c] ?: tr("channel") + " $c") } ?: ""),
                        fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text(time.format(Date(r.timeMs)), fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                }
                Text(listOf(tr(MC.routeTypeName(r.routeType)), if (r.pathLen == 1) tr("1 hop") else tr("%d hops").format(r.pathLen),
                    "SNR %.1f dB".format(r.snr), "RSSI ${r.rssi} dBm", "${r.bytes} B").joinToString(" · "), fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (r.path.isNotEmpty()) Text((if (open == i) r.path.map(::nameOf) else listOf(nameOf(r.path.last()))).joinToString(" → ").let {
                    (if (open == i) tr("Path") else tr("From")) + ": " + it }, fontSize = 12.sp)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        }
    }
}
