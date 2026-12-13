// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.web.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.web.WebHub
import org.highbridge.web.connectBluetooth
import org.highbridge.web.connectWifi
import org.highbridge.web.link.IosBluetooth

/** Bluetooth: Highbridge's own scan (iOS has no system picker for this). Wi-Fi: the radio's address. */
@Composable
actual fun ConnectSection(hub: WebHub, enabled: Boolean) {
    val scope = rememberCoroutineScope()
    val power by IosBluetooth.power.collectAsState()
    val scanning by IosBluetooth.scanning.collectAsState()
    val found by IosBluetooth.found.collectAsState()
    DisposableEffect(Unit) { onDispose { IosBluetooth.stopScan() } }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        val problem = when (power) {
            IosBluetooth.Power.UNAUTHORIZED -> "Highbridge isn't allowed to use Bluetooth. Turn it on in Settings › Privacy & Security › Bluetooth › Highbridge."
            IosBluetooth.Power.OFF -> "Bluetooth is off. Turn it on in Control Center or Settings."
            IosBluetooth.Power.UNSUPPORTED -> "This device has no Bluetooth."
            else -> null
        }
        ConnectCard(Icons.Filled.Bluetooth, "Bluetooth",
            "Find radios near this iPhone. The first time, iOS asks whether Highbridge may use Bluetooth: choose Allow.",
            problem, if (scanning) "Looking for radios…" else "Look for radios", enabled = enabled && !scanning) { IosBluetooth.startScan() }

        if (scanning || found.isNotEmpty()) RadioList(found, scanning, enabled,
            onStop = { IosBluetooth.stopScan() },
            onConnect = { f -> scope.launch { hub.connectBluetooth(f).onFailure { hub.toast(it.message ?: "Couldn't connect") } } })

        WifiCard(enabled) { address, protocol ->
            scope.launch { hub.connectWifi(address, protocol).onFailure { hub.toast(it.message ?: "Couldn't connect") } }
        }
    }
}

@Composable
private fun RadioList(found: List<IosBluetooth.Found>, scanning: Boolean, enabled: Boolean, onStop: () -> Unit, onConnect: (IosBluetooth.Found) -> Unit) {
    Card(Modifier.widthIn(min = 280.dp, max = 430.dp).fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(vertical = 8.dp)) {
            if (found.isEmpty()) Text("No radios found yet. Make sure the radio is on and not connected to another phone.",
                Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            found.forEachIndexed { i, f ->
                if (i > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                Row(Modifier.fillMaxWidth().clickable(enabled = enabled) { onConnect(f) }.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(f.name, style = MaterialTheme.typography.titleSmall)
                        Text(listOfNotNull(
                            when (f.protocol) { ProtocolType.MESHTASTIC -> "Meshtastic"; ProtocolType.MESHCORE -> "MeshCore"; else -> null },
                            signal(f.rssi)).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text("Connect", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                }
            }
            if (scanning) TextButton(onClick = onStop, Modifier.padding(horizontal = 8.dp)) { Text("Stop looking") }
        }
    }
}

private fun signal(rssi: Int): String = when {
    rssi >= -60 -> "strong signal"
    rssi >= -75 -> "good signal"
    rssi >= -90 -> "weak signal"
    else -> "very weak signal"
}

@Composable
private fun WifiCard(enabled: Boolean, connect: (String, ProtocolType) -> Unit) {
    var address by remember { mutableStateOf("") }
    var protocol by remember { mutableStateOf(ProtocolType.MESHTASTIC) }
    Card(Modifier.widthIn(min = 280.dp, max = 430.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(20.dp).heightIn(min = 170.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Wifi, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(10.dp))
                Text("Wi-Fi", style = MaterialTheme.typography.titleMedium)
            }
            Spacer(Modifier.height(8.dp))
            Text("A radio with Wi-Fi on, on the same network as this iPhone. The first time, iOS asks whether Highbridge may find devices on your network: choose Allow.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(protocol == ProtocolType.MESHTASTIC, { protocol = ProtocolType.MESHTASTIC }, { Text("Meshtastic") })
                FilterChip(protocol == ProtocolType.MESHCORE, { protocol = ProtocolType.MESHCORE }, { Text("MeshCore") })
            }
            OutlinedTextField(address, { address = it.trim() }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Radio's IP address or name") },
                placeholder = { Text(if (protocol == ProtocolType.MESHCORE) "192.168.1.50:5000" else "192.168.1.50 or meshtastic.local") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
            Spacer(Modifier.height(10.dp))
            Button(onClick = { connect(address, protocol) }, enabled = enabled && address.isNotBlank()) { Text("Connect over Wi-Fi") }
        }
    }
}
