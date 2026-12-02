// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import org.highbridge.core.protocol.ProtocolType
import java.time.Instant

@Composable
fun PacketMonitorTool(hub: Hub) {
    val monitor = hub.packetMonitor
    val active by monitor.active.collectAsState()
    val rows by monitor.rows.collectAsState()
    var protocol by remember { mutableStateOf<ProtocolType?>(null) }
    var status by remember { mutableStateOf("") }
    DisposableEffect(monitor) { onDispose { monitor.reset() } }
    val selected = rows.filter { protocol == null || it.protocol == protocol }
    val rf = selected.filter { it.rssi != null }.takeLast(80)
    val color = MaterialTheme.colorScheme.primary
    val line = MaterialTheme.colorScheme.outline
    SectionCard("Live receive monitor", "Opt-in metadata only. Public decoded packets and radio-reported RF receive events are separate observations and can describe the same transmission. Direct messages, message bodies, node IDs and encryption keys are not collected. Leaving this tab clears the capture.") {
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
            Button(onClick={ if(active) monitor.stop() else monitor.start() }) { Text(if(active) "Stop capture" else "Start capture") }
            OutlinedButton(onClick={monitor.clear()}) { Text("Clear") }
            OutlinedButton(enabled=selected.isNotEmpty() && !active,onClick={
                val file=saveFile("Export packet metadata","highbridge-packets.jsonl") ?: return@OutlinedButton
                status=runCatching { file.writeText(selected.joinToString("\n",postfix="\n"){it.json().toString()}); "Capture exported" }.getOrElse{"Export failed: "+it.message}
            }) { Text("Export JSONL") }
        }
        Picker("Protocol",listOf(null to "All") + ProtocolType.entries.map { it to it.name },protocol){protocol=it}
        Text("${selected.size} observations · newest 500 retained")
        if(status.isNotEmpty()) Text(status)
        if(rf.isNotEmpty()) {
            Text("Recent RF signal strength (−130 to −30 dBm)")
            Canvas(Modifier.fillMaxWidth().height(105.dp)) {
                for(level in listOf(-130,-105,-80,-55,-30)) {
                    val y=size.height*(1-(level+130)/100f)
                    drawLine(line.copy(alpha=.25f),Offset(0f,y),Offset(size.width,y))
                }
                var previous: Offset?=null
                rf.forEachIndexed { i,r ->
                    val x=size.width*i/maxOf(1,rf.lastIndex)
                    val y=size.height*(1-(r.rssi!!.coerceIn(-130,-30)+130)/100f)
                    val pt=Offset(x,y)
                    previous?.let { drawLine(color,it,pt,strokeWidth=2.dp.toPx()) }
                    drawCircle(color,2.dp.toPx(),pt)
                    previous=pt
                }
            }
            Text("Latest: ${rf.last().rssi} dBm · ${rf.last().snr ?: "—"} dB SNR")
        } else Text("Signal chart appears when a radio reports RF receive events.")
        selected.takeLast(80).asReversed().forEach { r ->
            HorizontalDivider()
            Row(verticalAlignment=Alignment.CenterVertically) {
                ProtocolTag(r.protocol); Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(r.type)
                    Text(Instant.ofEpochMilli(r.timestamp).toString(),style=MaterialTheme.typography.bodySmall)
                }
                Text(listOfNotNull(r.bytes?.let{"$it B"},r.hops?.let{"$it hops/path"},r.rssi?.let{"$it dBm"},r.snr?.let{"$it dB"}).joinToString(" · "))
            }
        }
    }
}
