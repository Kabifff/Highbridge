// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui.screens

import org.highbridge.app.ui.tr

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.highbridge.app.HighbridgeApp
import org.highbridge.app.LocalNav
import org.highbridge.app.ui.HbCard
import org.highbridge.app.ui.HbHeader
import org.highbridge.app.ui.MeshtasticSettingsPanel
import org.highbridge.app.ui.MtPanelExtra
import org.highbridge.app.ui.SectionLabel
import org.highbridge.app.ui.toast

/**
 * Meshtastic radio and module settings for this radio, or for another node over the mesh ([target]).
 * The settings themselves come from the shared panel; this screen adds the Android-only parts around it.
 */
@Composable
fun MeshtasticSettingsScreen(target: String? = null) {
    val app = HighbridgeApp.instance
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    // Follow the radio list: a settings change can restart the radio, and Highbridge then reconnects
    // with a new connection. Holding on to the old one would make every later change fail.
    val radios by app.radios.radios.collectAsState()
    val mt = radios[org.highbridge.core.protocol.ProtocolType.MESHTASTIC] as? org.highbridge.protocol.meshtastic.MeshtasticRadio
    Column(Modifier.verticalScroll(rememberScrollState())) {
        HbHeader(if (target == null) tr("Meshtastic settings") else tr("Remote admin"),
            if (mt == null) tr("Not connected") else if (target == null) tr("Stored on your radio") else tr("Node %s, over the mesh").format(target), onBack = { nav.popBackStack() })
        if (mt == null) {
            Text(tr("The radio isn't connected. If you just changed a setting, it's restarting, and Highbridge reconnects by itself in a few seconds."), Modifier.padding(20.dp))
            return@Column
        }
        val guardOn by app.prefs.radioGuard.collectAsState(); val guardPct by app.prefs.radioGuardPct.collectAsState()
        var confirm by remember { mutableStateOf<Pair<String, suspend () -> Result<Unit>>?>(null) }
        val lockdown by mt.lockdown.collectAsState()
        val extras = if (target != null) emptyList() else listOfNotNull(
            lockdown?.let {
                MtPanelExtra("lockdown", "Lockdown", "Lockdown mode", "This radio's firmware can encrypt its stored data behind a passphrase.", "upkeep") {
                    org.highbridge.app.ui.LockdownPanel(mt) { t, ok -> ctx.toast(t, long = !ok) }
                }
            },
            MtPanelExtra("powerplans", "Power plans", "Power saving", "Plans that make the battery last longer. Each shows what it changes before it's applied.", "you") {
                org.highbridge.app.ui.RadioPowerPanel(mt, { t, ok -> ctx.toast(t, long = !ok) }, guardOn, guardPct) { on, pct -> app.prefs.setRadioGuard(on, pct) }
            },
            MtPanelExtra("profile", "Profile file", "Back up or copy this radio", "Saves every setting as a .cfg profile, the format the official Meshtastic apps use, to restore later or set up another radio the same way.", "upkeep") { ProfileContent() },
            MtPanelExtra("ota", "Firmware", "Update firmware over the air (ESP32)", null, "upkeep") { OtaContent() },
            MtPanelExtra("ham", "Licensed mode", "Licensed (ham) mode", "For licensed amateur operators. Uses your call sign as the node name and turns off encryption, as amateur rules don't allow encrypted traffic. Anyone can then read your messages.", "upkeep") {
                var call by remember { mutableStateOf("") }
                var power by remember { mutableStateOf("30") }
                OutlinedTextField(call, { call = it.uppercase().take(8) }, Modifier.fillMaxWidth(), label = { Text(tr("Call sign")) }, singleLine = true)
                OutlinedTextField(power, { v -> power = v.filter { it.isDigit() }.take(2) }, Modifier.fillMaxWidth(), label = { Text(tr("Transmit power (dBm, your radio's limit applies)")) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                Button(enabled = call.length >= 3, onClick = { confirm = tr("Switch to licensed mode as %s? Encryption is turned off.").format(call) to { mt.setHamMode(call, power.toIntOrNull() ?: 30) } }) { Text(tr("Turn on licensed mode")) }
            },
        )
        Column(Modifier.padding(bottom = 24.dp)) {
            MeshtasticSettingsPanel(
                mt, target,
                section = { title, subtitle, content ->
                    SectionLabel(title)
                    HbCard(Modifier.padding(16.dp, 4.dp)) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            content()
                        }
                    }
                },
                notify = { text, ok -> ctx.toast(text, long = !ok) },
                myLocation = { app.radios.myLocation.value },
                extras = extras,
            )
        }
        confirm?.let { (q, action) ->
            org.highbridge.app.ui.HbAlertDialog(onDismissRequest = { confirm = null }, title = { Text(tr("Are you sure?")) }, text = { Text(q) },
                confirmButton = { TextButton(onClick = { confirm = null; scope.launch { ctx.toast(action().exceptionOrNull()?.message ?: tr("Sent to the radio")) } }) { Text(tr("Yes")) } },
                dismissButton = { TextButton(onClick = { confirm = null }) { Text(tr("Cancel")) } })
        }
    }
}

/** Export or import the whole radio setup as a Meshtastic .cfg DeviceProfile (the official apps' format). */
@Composable
private fun ProfileContent() {
    val app = HighbridgeApp.instance
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var withSecurity by remember { mutableStateOf(false) }
    val save = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        runCatching {
            val mt = app.radios.meshtastic!!
            val me = mt.discoveredNodes.value.firstOrNull { it.id == mt.myNodeId.value }
            ctx.contentResolver.openOutputStream(uri)!!.use { it.write(mt.exportProfile(me?.longName, me?.shortName)) }
        }.fold({ ctx.toast(tr("Profile saved. It can include keys: keep it private."), long = true) }, { ctx.toast(it.message, long = true) })
    }
    val open = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val bytes = runCatching { ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() } }.getOrNull() ?: return@launch ctx.toast(tr("Couldn't read that file"))
            app.radios.meshtastic?.importProfile(bytes, keepSecurity = !withSecurity)?.fold({ ctx.toast("Wrote $it sections. The radio restarts to apply them.", long = true) },
                { ctx.toast("That isn't a Meshtastic profile: ${it.message}", long = true) })
        }
    }
    org.highbridge.app.ui.Toggle(tr("Also import security keys from the file"), withSecurity, null) { withSecurity = it }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { save.launch("meshtastic-profile.cfg") }) { Text(tr("Export profile")) }
        OutlinedButton(onClick = { open.launch(arrayOf("*/*")) }) { Text(tr("Import profile")) }
    }
}

/**
 * ESP32 over-the-air update through Meshtastic's OTA loader, over Wi-Fi or Bluetooth. [preset] is a file that's
 * already chosen, such as one just downloaded in Firmware updates; without one the user picks a file here.
 */
@Composable
internal fun OtaContent(preset: Pair<String, ByteArray>? = null) {
    val app = HighbridgeApp.instance
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var image by remember(preset) { mutableStateOf(preset) }
    var wifi by remember { mutableStateOf(app.radios.tcpHosts.containsKey(org.highbridge.core.protocol.ProtocolType.MESHTASTIC)) }
    var host by remember { mutableStateOf(app.radios.tcpHosts[org.highbridge.core.protocol.ProtocolType.MESHTASTIC] ?: "") }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0f) }
    val log = remember { androidx.compose.runtime.mutableStateListOf<String>() }
    val pick = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        val name = uri.lastPathSegment?.substringAfterLast('/') ?: "firmware.bin"
        val bytes = runCatching { ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
        if (bytes == null) ctx.toast(tr("Couldn't read that file")) else runCatching { org.highbridge.app.flasher.Esp32Ota.checkImage(name, bytes) }
            .onSuccess { image = name to bytes }.onFailure { ctx.toast(it.message, long = true) }
    }
    run {
        if (preset != null) Text(tr("For Meshtastic 2.7.18 or newer installed with the web flasher (it includes the OTA loader)."), fontSize = 12.sp)
        else {
            Text("For ESP32 radios (Heltec V3/V4, T-Beam, Station G2…) on firmware 2.7.18 or newer that were installed with the web flasher. " +
                "nRF52 radios update over Bluetooth from USB-C & flashing › Bluetooth DFU.", fontSize = 12.sp)
            Text(tr("Or download firmware-<your board>-<version>.bin in Firmware updates and install it right there."), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton(onClick = { pick.launch(arrayOf("application/octet-stream", "*/*")) }) { Text(image?.first ?: "Choose firmware file") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            androidx.compose.material3.FilterChip(wifi, { wifi = true }, { Text("Wi-Fi") })
            androidx.compose.material3.FilterChip(!wifi, { wifi = false }, { Text("Bluetooth") })
        }
        if (wifi) OutlinedTextField(host, { host = it.trim() }, Modifier.fillMaxWidth(), label = { Text(tr("Radio's IP address")) }, singleLine = true)
        if (busy) androidx.compose.material3.LinearProgressIndicator(progress = { progress }, Modifier.fillMaxWidth())
        log.takeLast(6).forEach { Text(it, fontSize = 11.sp) }
        Button(enabled = image != null && !busy && (!wifi || host.isNotBlank()), onClick = {
            val (_, bytes) = image ?: return@Button
            val mt = app.radios.meshtastic ?: run { ctx.toast(tr("Connect the radio first")); return@Button }
            val bleAddr = app.prefs.lastDevices.value.firstOrNull { it.startsWith("BLE|MESHTASTIC|") }?.substringAfterLast('|')
            if (!wifi && bleAddr == null) { ctx.toast(tr("Connect this radio over Bluetooth once first"), long = true); return@Button }
            busy = true; log.clear(); progress = 0f
            scope.launch {
                val hash = org.highbridge.app.flasher.Esp32Ota.sha256(bytes)
                log.add("Asking the radio to restart into its updater…")
                val r = mt.rebootToOta(wifi, hash).mapCatching {
                    app.radios.disconnect(org.highbridge.core.protocol.ProtocolType.MESHTASTIC)
                    if (wifi) org.highbridge.app.flasher.Esp32Ota.updateWifi(host, bytes, { log.add(it) }, { progress = it }).getOrThrow()
                    else {
                        val dev = ctx.getSystemService(android.bluetooth.BluetoothManager::class.java).adapter.getRemoteDevice(bleAddr)
                        org.highbridge.app.flasher.Esp32Ota.updateBle(ctx, dev, bytes, { log.add(it) }, { progress = it }).getOrThrow()
                    }
                }
                busy = false
                ctx.toast(r.exceptionOrNull()?.let { "Update failed: ${it.message}. If the radio doesn't start, update it over USB-C." } ?: "Firmware updated. Reconnect in a minute.", long = true)
            }
        }) { Text(if (busy) "Updating… keep the app open" else "Update now") }
    }
}
