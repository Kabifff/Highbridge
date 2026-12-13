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

import org.highbridge.web.BrowserTexts
import org.highbridge.web.connectBluetooth
import org.highbridge.web.connectUsb
import org.highbridge.web.connectWebSocket

@OptIn(ExperimentalLayoutApi::class)
@Composable
actual fun ConnectSection(hub: WebHub, enabled: Boolean) {
    val scope = rememberCoroutineScope()
    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        ConnectCard(Icons.Filled.Usb, "USB cable",
            "Plug the radio into this computer. Works in Firefox, Chrome, Edge and Opera." +
                if (Browser.isFirefox && Browser.usb) " The first time, Firefox asks whether this site may use serial devices: choose Allow." else "",
            if (Browser.usb) null else BrowserTexts.noUsb(), "Connect by USB", enabled = enabled) {
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                hub.connectUsb().onFailure { hub.toast(it.message ?: "Couldn't connect") }
            }
        }
        ConnectCard(Icons.Filled.Bluetooth, "Bluetooth",
            "Pair with a radio nearby. Works in Chrome, Edge and Opera on Windows, macOS, ChromeOS and Android.",
            if (Browser.bluetooth) null else BrowserTexts.noBluetooth(), "Connect by Bluetooth", enabled = enabled) {
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                hub.connectBluetooth().onFailure { hub.toast(it.message ?: "Couldn't connect") }
            }
        }
        WifiCard(enabled = enabled) { address ->
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                hub.connectWebSocket(address).onFailure { hub.toast(it.message ?: "Couldn't connect") }
            }
        }
    }
}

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
