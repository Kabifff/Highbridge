// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.web.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import org.highbridge.app.ui.theme.protocolColor
import org.highbridge.core.protocol.ConnectionState
import org.highbridge.core.protocol.MeshRadio
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.protocol.meshcore.MeshCoreRadio
import org.highbridge.web.Browser
import org.highbridge.web.RadioInfo
import org.highbridge.web.Texts
import org.highbridge.web.WebHub

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RadiosScreen(hub: WebHub, go: (Screen) -> Unit) {
    val scope = rememberCoroutineScope()
    val busy by hub.busy.collectAsState()
    val radios by hub.radios.collectAsState()
    val infos by hub.infos.collectAsState()
    val states by hub.states.collectAsState()
    val nodes by hub.nodes.collectAsState()

    PageColumn {
        PageTitle("Connect a radio",
            "Highbridge talks to Meshtastic and MeshCore radios, including WhisperOS, right from this page. Nothing to install, and your messages stay on this computer.")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            ConnectCard(Icons.Filled.Usb, "USB cable",
                "Plug the radio into this computer. Works in Firefox, Chrome, Edge and Opera." +
                    if (Browser.isFirefox && Browser.usb) " The first time, Firefox asks whether this site may use serial devices: choose Allow." else "",
                if (Browser.usb) null else Texts.noUsb(), "Connect by USB", enabled = busy == null) {
                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    hub.connectUsb().onFailure { hub.toast(it.message ?: "Couldn't connect") }
                }
            }
            ConnectCard(Icons.Filled.Bluetooth, "Bluetooth",
                "Pair with a radio nearby. Works in Chrome, Edge and Opera on Windows, macOS, ChromeOS and Android.",
                if (Browser.bluetooth) null else Texts.noBluetooth(), "Connect by Bluetooth", enabled = busy == null) {
                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    hub.connectBluetooth().onFailure { hub.toast(it.message ?: "Couldn't connect") }
                }
            }
            WifiCard(enabled = busy == null) { address ->
                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    hub.connectWebSocket(address).onFailure { hub.toast(it.message ?: "Couldn't connect") }
                }
            }
        }
        busy?.let {
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text("Connecting to $it…", style = MaterialTheme.typography.bodyMedium)
            }
        }

        Spacer(Modifier.height(28.dp))
        Text("Your radios", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(10.dp))
        if (radios.isEmpty()) {
            Text("No radio connected yet. You can connect one Meshtastic and one MeshCore radio at the same time.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        radios.forEach { (p, r) ->
            val info = infos[p] ?: return@forEach
            RadioCard(r, info, states[p], nodes.keys.count { it.startsWith("${p.name}:") },
                onStPaul = { scope.launch { hub.joinStPaul(p).forEach { (ok, msg) -> if (!ok) hub.toast(msg) }; hub.toast("Saint Paul Mesh channels are on your ${WebHub.label(p)} radio") } },
                onChats = { go(Screen.CHATS) },
                onDisconnect = { scope.launch { hub.disconnect(p) } })
            Spacer(Modifier.height(12.dp))
        }

        Spacer(Modifier.height(24.dp))
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
            Row(Modifier.padding(16.dp)) {
                Icon(Icons.Filled.Info, null, tint = MaterialTheme.colorScheme.secondary)
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("Good to know", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(4.dp))
                    Text("• The radio needs companion firmware (MeshCore) or any Meshtastic firmware.\n" +
                        "• Keep this tab open while you chat; the radio stores messages that arrive while it's closed.\n" +
                        "• Firefox connects by USB only. Phones work best with the Highbridge app.\n" +
                        "• For maps, the bridge, firmware updates and more, get Highbridge for Android, Windows or Mac.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    TextButton(onClick = { Browser.open(Texts.DOWNLOAD_URL) }) { Text("Get the Highbridge apps") }
                }
            }
        }
    }
}

@Composable
private fun ConnectCard(icon: ImageVector, title: String, text: String, problem: String?, action: String, enabled: Boolean, onClick: () -> Unit) {
    Card(Modifier.widthIn(min = 280.dp, max = 430.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(20.dp).heightIn(min = 170.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(10.dp))
                Text(title, style = MaterialTheme.typography.titleMedium)
            }
            Spacer(Modifier.height(8.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(14.dp))
            if (problem == null) Button(onClick = onClick, enabled = enabled) { Text(action) }
            else Text(problem, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.secondary)
        }
    }
}

/** A Meshtastic radio on Wi-Fi, reached through its WebSocket API (firmware 2.8.3 and later). */
@Composable
private fun WifiCard(enabled: Boolean, connect: (String) -> Unit) {
    var address by remember { mutableStateOf("") }
    Card(Modifier.widthIn(min = 280.dp, max = 430.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(20.dp).heightIn(min = 170.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Wifi, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(10.dp))
                Text("Wi-Fi (Meshtastic)", style = MaterialTheme.typography.titleMedium)
            }
            Spacer(Modifier.height(8.dp))
            Text("A Meshtastic radio with Wi-Fi on, firmware 2.8.3 or later. The first time, open https://its-address in a new tab and accept its certificate, then come back.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(address, { address = it.trim() }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Radio's IP address or name") },
                placeholder = { Text("192.168.1.50") })
            Spacer(Modifier.height(10.dp))
            Button(onClick = { connect(address) }, enabled = enabled && address.isNotBlank()) { Text("Connect over Wi-Fi") }
        }
    }
}

@Composable
private fun RadioCard(radio: MeshRadio, info: RadioInfo, state: ConnectionState?, nodeCount: Int,
                      onStPaul: () -> Unit, onChats: () -> Unit, onDisconnect: () -> Unit) {
    val myId by radio.myNodeId.collectAsState()
    val device by radio.deviceInfo.collectAsState()
    val color = protocolColor(info.protocol)
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Row(Modifier.height(IntrinsicSize.Min)) {
            Box(Modifier.width(6.dp).fillMaxHeight().background(color))
            Column(Modifier.padding(16.dp).weight(1f)) {
                val kind = when {
                    info.whisperOS -> "WhisperOS radio"
                    info.protocol == ProtocolType.MESHCORE -> "MeshCore companion"
                    else -> "Meshtastic radio"
                }
                Text(kind, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(2.dp))
                val selfName = (radio as? MeshCoreRadio)?.selfInfo?.collectAsState()?.value?.name
                Text(listOfNotNull(selfName, info.label, info.transport, myId).distinct().joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                device?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Spacer(Modifier.height(4.dp))
                Text(when (state) {
                    is ConnectionState.Connected -> "Connected · $nodeCount ${if (nodeCount == 1) "node" else "nodes"} heard"
                    is ConnectionState.Connecting -> "Connecting…"
                    is ConnectionState.Error -> "Problem: ${state.message}"
                    else -> "Disconnected"
                }, style = MaterialTheme.typography.bodySmall, color = if (state is ConnectionState.Error) MaterialTheme.colorScheme.error else color)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onChats) { Text("Open chats") }
                    OutlinedButton(onClick = onStPaul) { Text("Join Saint Paul Mesh") }
                    TextButton(onClick = onDisconnect) { Text("Disconnect") }
                }
            }
        }
    }
}

