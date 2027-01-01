// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.highbridge.app.ui.theme.protocolColor
import org.highbridge.core.protocol.ConnectionState
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.core.protocol.link.TcpStreamLink

@Composable
fun RadiosScreen(hub: Hub, nav: Nav) {
    val radios by hub.radios.collectAsState()
    val states by hub.states.collectAsState()
    val busy by hub.busy.collectAsState()
    val reconnecting by hub.reconnecting.collectAsState()
    var batteryFor by remember { mutableStateOf<Pair<String, String>?>(null) }
    val settings by hub.store.settings.collectAsState()
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    fun go(spec: LinkSpec) { error = null; scope.launch { hub.connect(spec).onFailure { error = it.message ?: it.toString() } } }

    Column(Modifier.fillMaxSize()) {
        ScreenTitle("Radios", "Connect Meshtastic and MeshCore radios with USB, Bluetooth or Wi-Fi. You can use several at once.")
        ScrollPage {
            batteryFor?.let { (key, name) ->
                org.highbridge.app.ui.BatterySettingsDialog(name, hub.battery.states.value[key], hub.battery.settings(key),
                    onSave = { hub.battery.setSettings(key, it) }, onDismiss = { batteryFor = null })
            }
            if (radios.isNotEmpty()) SectionCard("Connected") {
                radios.forEach { (p, r) ->
                    val st = states[p]
                    val info by r.deviceInfo.collectAsState()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(12.dp).background(protocolColor(p), RoundedCornerShape(6.dp)))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(Hub.label(p), fontWeight = FontWeight.SemiBold)
                            Text(when (st) {
                                is ConnectionState.Connected -> "Connected to ${st.deviceName}" + (if (st.nodeId.isNotBlank()) " · ${st.nodeId}" else "")
                                is ConnectionState.Connecting -> "Connecting to ${st.deviceAddress}…"
                                is ConnectionState.Error -> "Problem: ${st.message}" + if (p in reconnecting) ". Trying to reconnect…" else ""
                                else -> "Disconnected"
                            }, style = MaterialTheme.typography.bodySmall)
                            info?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            val me by r.myNodeId.collectAsState()
                            val bat by hub.battery.states.collectAsState()
                            bat["${p.name}:$me"]?.let { b -> org.highbridge.app.ui.BatteryBadge(b, Modifier.padding(top = 4.dp), onClick = { batteryFor = "${p.name}:$me" to Hub.label(p) }) }
                        }
                        if (p == ProtocolType.MESHTASTIC || p == ProtocolType.MESHCORE)
                            TextButton(onClick = { nav.radioSettings = p to null }) { Icon(Icons.Default.Tune, null); Spacer(Modifier.width(6.dp)); Text("Settings") }
                        Spacer(Modifier.width(6.dp))
                        OutlinedButton(onClick = { scope.launch { hub.disconnect(p) } }) { Text("Disconnect") }
                    }
                }
            }
            // Mesh beacons the Meshtastic radio heard, with their invitations.
            (radios[ProtocolType.MESHTASTIC] as? org.highbridge.protocol.meshtastic.MeshtasticRadio)?.let { mt ->
                org.highbridge.app.ui.BeaconInvitesCard(mt, addChannel = { c -> hub.addChannel(c) }, notify = { text, ok -> hub.log(text); if (ok) { note = text; error = null } else error = text })
            }
            note?.let { RawText(it, color = MaterialTheme.colorScheme.primary) }
            busy?.let { b ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp)); Text("Connecting to $b…")
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (settings.recent.isNotEmpty()) SectionCard("Recent") {
                settings.recent.forEach { link ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(when (link.kind) { "usb" -> Icons.Default.Usb; "ble" -> Icons.Default.Bluetooth; "aprs-is" -> Icons.Default.Public; else -> Icons.Default.Wifi }, null)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(link.label, fontWeight = FontWeight.Medium)
                            Text(runCatching { Hub.label(ProtocolType.valueOf(link.protocol)) }.getOrDefault(link.protocol), style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton(onClick = { hub.forget(link) }) { Text("Forget") }
                        Button(onClick = { hub.specFor(link)?.let { go(it) } }, enabled = busy == null) { Text("Connect") }
                    }
                }
            }
            var tab by remember { mutableStateOf(0) }
            SectionCard("Add a radio") {
                TabRow(tab, containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                    listOf("USB", "Bluetooth", "Wi-Fi / network", "APRS internet", "Reticulum").forEachIndexed { i, t -> Tab(tab == i, { tab = i }, text = { Text(t) }) }
                }
                when (tab) {
                    0 -> UsbTab(busy == null) { go(it) }
                    1 -> BluetoothTab(busy == null) { go(it) }
                    2 -> NetworkTab(busy == null) { go(it) }
                    3 -> AprsTab(hub, busy == null) { go(it) }
                    else -> ReticulumTab(hub, nav, busy == null) { go(it) }
                }
            }
            LogCard(hub)
        }
    }
}

private val TYPES = listOf<Pair<ProtocolType?, String>>(null to "Find out for me", ProtocolType.MESHTASTIC to "Meshtastic", ProtocolType.MESHCORE to "MeshCore", ProtocolType.APRS to "APRS KISS TNC")

@Composable
private fun UsbTab(enabled: Boolean, connect: (LinkSpec) -> Unit) {
    var ports by remember { mutableStateOf(SerialPorts.list()) }
    var pick by remember { mutableStateOf(ports.firstOrNull()?.name) }
    var type by remember { mutableStateOf<ProtocolType?>(null) }
    var baud by remember { mutableStateOf(115_200) }
    Text(if (Install.isMacOS) "Plug the radio in with a USB data cable. macOS lists it as a serial device." else "Plug the radio in with a USB data cable. Windows gives it a COM port.", style = MaterialTheme.typography.bodyMedium)
    if (ports.isEmpty()) Text(if (Install.isMacOS) "No USB serial devices found. Try another data cable and check whether your board needs a macOS USB serial driver." else "No COM ports found. Try another cable (some only charge), or install the USB driver for your board (CP210x or CH340).",
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    ports.forEach { p ->
        Row(Modifier.fillMaxWidth().clickable { pick = p.name }, verticalAlignment = Alignment.CenterVertically) {
            RadioButton(pick == p.name, { pick = p.name })
            Text(p.label)
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { ports = SerialPorts.list(); if (pick !in ports.map { it.name }) pick = ports.firstOrNull()?.name }) {
            Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(6.dp)); Text("Refresh")
        }
        Picker("Radio", TYPES, type) { type = it }
        if (type == ProtocolType.APRS) Picker("Speed", listOf(9600 to "9600", 19200 to "19200", 38400 to "38400", 57600 to "57600", 115200 to "115200"), baud) { baud = it }
        Spacer(Modifier.weight(1f))
        Button(onClick = {
            val p = ports.firstOrNull { it.name == pick } ?: return@Button
            connect(LinkSpec.Usb(p.name, type, p.label, if (type == ProtocolType.APRS) baud else 115_200))
        }, enabled = enabled && pick != null) { Text("Connect") }
    }
}

@Composable
private fun BluetoothTab(enabled: Boolean, connect: (LinkSpec) -> Unit) {
    if (!BleHelper.isSupported) { Text("Bluetooth requires Windows or macOS. On this computer, use USB or Wi-Fi."); return }
    if (BleHelper.helperExe() == null) { Text("The Bluetooth helper is missing from this install. Reinstall Highbridge, or use USB or Wi-Fi."); return }
    val scanner = remember { BleHelper() }
    DisposableEffect(Unit) { onDispose { scanner.close() } }
    val devices by scanner.devices.collectAsState()
    val scanning by scanner.scanning.collectAsState()
    val scope = rememberCoroutineScope()
    var showAll by remember { mutableStateOf(false) }
    var pick by remember { mutableStateOf<String?>(null) }
    var pin by remember { mutableStateOf("") }
    var override by remember { mutableStateOf<ProtocolType?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    val shown = devices.values.filter { showAll || it.protocol != null }.sortedByDescending { it.rssi ?: -200 }

    Text(if (Install.isMacOS) "Turn on Bluetooth on the radio and Mac. Allow Bluetooth access when macOS asks; enter the radio PIN in the macOS pairing dialog, not in Highbridge." else "Turn on Bluetooth on the radio and on this PC. Highbridge pairs with the radio itself; you don't need to pair in Windows settings first.",
        style = MaterialTheme.typography.bodyMedium)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(onClick = {
            problem = null
            scope.launch { runCatching { scanner.scan(12) }.onFailure { problem = it.message } }
        }, enabled = !scanning) { Icon(Icons.Default.BluetoothSearching, null); Spacer(Modifier.width(6.dp)); Text(if (scanning) "Looking…" else "Look for radios") }
        if (scanning) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        Spacer(Modifier.weight(1f))
        Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(showAll, { showAll = it }); Text("Show every Bluetooth device") }
    }
    (problem ?: scanner.adapterProblem)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    if (shown.isEmpty() && !scanning && devices.isNotEmpty()) Text("No mesh radios found yet. Make sure the radio isn't connected to your phone.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    shown.forEach { d ->
        Row(Modifier.fillMaxWidth().clickable { pick = d.id; override = null }, verticalAlignment = Alignment.CenterVertically) {
            RadioButton(pick == d.id, { pick = d.id; override = null })
            Column(Modifier.weight(1f)) {
                Text(d.name.ifBlank { "(no name)" }, fontWeight = FontWeight.Medium)
                Text(listOfNotNull((if (org.highbridge.protocol.meshcore.MC.isWhisperOSName(d.name)) "WhisperOS" else null) ?: d.protocol?.let { Hub.label(it) } ?: "Unknown device", d.id, d.rssi?.let { "$it dBm" }, if (d.paired) "paired" else null).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    if (shown.any { it.protocol == ProtocolType.MESHCORE })
        Text("WhisperOS radios: wake the radio, then enter the 6-digit PIN on its screen. If it won't pair, rename it with lowercase letters and numbers only.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    val chosen = devices[pick]
    if (chosen != null) Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (!Install.isMacOS) OutlinedTextField(pin, { v -> pin = v.filter { it.isDigit() }.take(6) }, Modifier.width(220.dp), singleLine = true,
            label = { Text("PIN (if the radio shows one)") })
        Picker("Radio", listOf(ProtocolType.MESHTASTIC to "Meshtastic", ProtocolType.MESHCORE to "MeshCore / WhisperOS"), override ?: chosen.protocol ?: ProtocolType.MESHTASTIC) { override = it }
        Spacer(Modifier.weight(1f))
        Button(onClick = {
            val proto = override ?: chosen.protocol ?: ProtocolType.MESHTASTIC
            connect(LinkSpec.Ble(chosen.id, proto, chosen.name.ifBlank { chosen.id }, if (Install.isMacOS) "" else pin))
        }, enabled = enabled) { Text("Connect") }
    }
}

@Composable
private fun NetworkTab(enabled: Boolean, connect: (LinkSpec) -> Unit) {
    var host by remember { mutableStateOf("") }
    var type by remember { mutableStateOf(ProtocolType.MESHTASTIC) }
    var port by remember { mutableStateOf(TcpStreamLink.MESHTASTIC_PORT.toString()) }
    Text("For radios on your Wi-Fi or Ethernet, and for a KISS TNC like Direwolf. Type the radio's IP address or name.", style = MaterialTheme.typography.bodyMedium)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Picker("Radio", listOf(ProtocolType.MESHTASTIC to "Meshtastic", ProtocolType.MESHCORE to "MeshCore", ProtocolType.APRS to "APRS KISS TNC"), type) {
            type = it
            port = when (it) { ProtocolType.MESHCORE -> TcpStreamLink.MESHCORE_PORT; ProtocolType.APRS -> 8001; else -> TcpStreamLink.MESHTASTIC_PORT }.toString()
        }
        OutlinedTextField(host, { host = it.trim() }, Modifier.width(260.dp), singleLine = true, label = { Text("Address, like 192.168.1.40") })
        OutlinedTextField(port, { v -> port = v.filter { it.isDigit() }.take(5) }, Modifier.width(110.dp), singleLine = true, label = { Text("Port") })
        Spacer(Modifier.weight(1f))
        val ws = org.highbridge.protocol.meshtastic.MeshtasticWebSocketLink.isWebSocketAddress(host)
        Button(onClick = { connect(if (ws) LinkSpec.WebSocket(host) else LinkSpec.Tcp(host, port.toIntOrNull() ?: 0, type)) },
            enabled = enabled && host.isNotBlank() && (ws && type == ProtocolType.MESHTASTIC || (port.toIntOrNull() ?: 0) in 1..65535)) { Text("Connect") }
    }
    Text("Meshtastic uses port 4403. MeshCore Wi-Fi companions use 5000. Direwolf's KISS port is 8001.", style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text("Meshtastic firmware 2.8.3 and later also takes a WebSocket address, like ws://192.168.1.40 (or wss:// behind a proxy with a proper certificate).",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

    // Meshtastic radios on Wi-Fi announce themselves on the local network.
    val scope = rememberCoroutineScope()
    var looking by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<List<MdnsBrowser.Found>?>(null) }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(enabled = !looking, onClick = {
            looking = true
            scope.launch { found = runCatching { MdnsBrowser.find() }.getOrDefault(emptyList()); looking = false }
        }) { Text(if (looking) "Looking…" else "Find Meshtastic radios on this network") }
        if (looking) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
    }
    found?.let { list ->
        if (list.isEmpty()) Text("None answered. Radios need Wi-Fi turned on and the same network as this computer; some networks block these announcements.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        list.forEach { f ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Wifi, null)
                RawText(listOfNotNull(f.shortName, f.nodeId, "${f.host}:${f.port}").joinToString(" · "), Modifier.weight(1f))
                Button(enabled = enabled, onClick = { connect(LinkSpec.Tcp(f.host, f.port, ProtocolType.MESHTASTIC, f.shortName?.let { "$it (${f.host})" } ?: "${f.host}:${f.port}")) }) { Text("Connect") }
            }
        }
    }
}

@Composable
private fun AprsTab(hub: Hub, enabled: Boolean, connect: (LinkSpec) -> Unit) {
    val settings by hub.store.settings.collectAsState()
    Text("See and message APRS stations over the internet (APRS-IS), with no radio. Sending needs an amateur radio license; set your call sign in Settings → APRS.",
        style = MaterialTheme.typography.bodyMedium)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(if (settings.aprsCall.isBlank()) "No call sign set yet" else "Call sign: ${settings.aprsCall.uppercase()} · server ${settings.aprsIsHost}", Modifier.weight(1f))
        Button(onClick = { connect(LinkSpec.AprsInternet) }, enabled = enabled && settings.aprsCall.isNotBlank()) { Text("Connect") }
    }
}

@Composable
private fun LogCard(hub: Hub) {
    val log by hub.log.collectAsState()
    var open by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf<String?>(null) }
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    // Copies and files get the same redaction as bug reports: no keys, passwords, message text, emails or positions.
    fun text() = log.joinToString("\n") { org.highbridge.app.ui.BugReport.redact(it) }
    SectionCard("Activity log", "What the app and your radios are doing. Useful when something won't connect.") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { open = !open }) { Text(if (open) "Hide" else "Show (${log.size} lines)") }
            TextButton(onClick = { clipboard.setText(androidx.compose.ui.text.AnnotatedString(text())); saved = tr("Activity log copied") },
                enabled = log.isNotEmpty()) { Text("Copy log") }
            TextButton(onClick = {
                val dialog = java.awt.FileDialog(null as java.awt.Frame?, tr("Save the activity log"), java.awt.FileDialog.SAVE)
                dialog.file = "highbridge-log.txt"
                dialog.isVisible = true
                val name = dialog.file
                if (name != null) saved = runCatching { java.io.File(dialog.directory, name).writeText(text() + "\n"); tr("Saved to %s").format(name) }
                    .getOrElse { tr("Couldn't save: %s").format(it.message.orEmpty()) }
            }, enabled = log.isNotEmpty()) { Text("Save to a file…") }
        }
        saved?.let { RawText(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Text("To send it to the developer, use Report a bug in About and turn on the recent radio log.",
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
        if (open) {
            val scroll = rememberScrollState()
            val joined = remember(log) { log.joinToString("\n") }
            LaunchedEffect(log.size) { if (log.isNotEmpty()) scroll.scrollTo(scroll.maxValue) }
            SelectionContainer {
                Column(Modifier.fillMaxWidth().heightIn(max = 280.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(8.dp)).verticalScroll(scroll).padding(8.dp)) {
                    RawText(joined, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                }
            }
        }
    }
}


@Composable
private fun ReticulumTab(hub: Hub, nav: Nav, enabled: Boolean, connect: (LinkSpec) -> Unit) {
    var port by remember { mutableStateOf("47471") }
    var token by remember { mutableStateOf("") }
    var dest by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var page by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val radio = hub.radio(ProtocolType.RETICULUM) as? org.highbridge.protocol.reticulum.ReticulumRadio
    Text("Optional external Reticulum/LXMF service. Highbridge does not bundle or install the separately licensed packages. Start the local service yourself, then enter its access token.")
    LinkText("Setup and license information", AppInfo.REPO + "/blob/macos-preview/desktop/RETICULUM.md")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(port, { port = it.filter(Char::isDigit).take(5) }, Modifier.width(130.dp), label = { Text("Local port") }, singleLine = true)
        OutlinedTextField(token, { token = it.take(256) }, Modifier.weight(1f), label = { Text("Access token") }, singleLine = true,
            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
        Button(enabled = enabled && (port.toIntOrNull() ?: 0) in 1024..65535 && token.length >= 16, onClick = { connect(LinkSpec.Reticulum(port.toInt(), token)); token = "" }) { Text("Connect") }
    }
    if (radio != null) {
        Button(onClick = { scope.launch(kotlinx.coroutines.Dispatchers.IO) { radio.announce().onFailure { hub.log("Reticulum announce failed: " + it.message) } } }) { Text("Announce identity") }
        ReticulumGroups(hub, nav, radio)
        val heard by radio.nomadNodes.collectAsState()
        OutlinedTextField(dest, { dest = it.trim().take(32) }, label = { Text("LXMF / NomadNet destination hash") }, singleLine = true)
        OutlinedTextField(message, { message = it.take(2000) }, label = { Text("LXMF direct message") })
        Button(enabled = dest.matches(Regex("[0-9a-fA-F]{32}")) && message.isNotBlank(), onClick = {
            val address = dest.lowercase(); val body = message
            scope.launch { hub.send(hub.dmKey(ProtocolType.RETICULUM, address), body)?.let { page = it } ?: run { message = ""; page = "Message queued" } }
        }) { Text("Send direct message") }
        heard.forEach { n -> TextButton(onClick = { dest = n.id }) { Text("NomadNet: " + n.longName) } }
        OutlinedButton(enabled = dest.matches(Regex("[0-9a-fA-F]{32}")), onClick = {
            val address = dest.lowercase()
            scope.launch { page = radio.fetchPage(address).fold({ it.take(50_000) }, { "Page error: " + it.message }) }
        }) { Text("Read NomadNet index (plain text)") }
        if (page.isNotBlank()) SelectionContainer { Text(page) }
    }
}


@Composable
private fun ReticulumGroups(hub: Hub, nav: Nav, radio: org.highbridge.protocol.reticulum.ReticulumRadio) {
    val channels by radio.channels.collectAsState()
    var name by remember { mutableStateOf("") }
    var link by remember { mutableStateOf("") }
    var share by remember { mutableStateOf("") }
    var result by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    fun join(c: org.highbridge.core.protocol.EncryptedChannel, created: Boolean) {
        if (channels.any { it.name == c.name }) { result = "A group with that name is already joined this session."; return }
        busy = true
        scope.launch {
            hub.addChannel(c.copy(slotIndex = org.highbridge.core.protocol.EncryptedChannel.AUTO_SLOT)).fold({
                result = it
                if (created) share = c.toShareUri()
                name = ""; link = ""
            }, { result = it.message ?: "Could not join group" })
            busy = false
        }
    }
    Text("Reticulum groups (experimental; joined groups last for this service session)")
    channels.forEach { c -> TextButton(onClick = { nav.openChat("RETICULUM:ch:${c.index}") }) { Text("Chat: " + c.name) } }
    OutlinedTextField(name, { name = it.take(64) }, label = { Text("New private group name") }, singleLine = true)
    OutlinedButton(enabled = !busy && name.isNotBlank(), onClick = {
        runCatching { org.highbridge.core.protocol.EncryptedChannel.createRandom(ProtocolType.RETICULUM,
            org.highbridge.core.protocol.EncryptedChannel.AUTO_SLOT, name) }.onSuccess { join(it, true) }.onFailure { result = it.message.orEmpty() }
    }) { Text("Create group") }
    if (share.isNotEmpty()) {
        Text("Share only with intended members. The link contains the group key.")
        Row {
            TextButton(onClick = { clipboard.setText(androidx.compose.ui.text.AnnotatedString(share)); share = "" }) { Text("Copy invitation") }
            TextButton(onClick = { share = "" }) { Text("Dismiss") }
        }
    }
    OutlinedTextField(link, { link = it.take(4096) }, label = { Text("Highbridge Reticulum group invitation") }, singleLine = true,
        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
    OutlinedButton(enabled = !busy && link.isNotBlank(), onClick = {
        val c = org.highbridge.core.protocol.EncryptedChannel.fromShareUri(link)
        if (c == null || c.protocol != ProtocolType.RETICULUM) result = "Not a valid Reticulum invitation."
        else join(c, false)
    }) { Text("Join group") }
    if (result.isNotBlank()) Text(result)
}
