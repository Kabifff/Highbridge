// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Router
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.highbridge.core.protocol.MeshCorePresets
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.protocol.meshcore.MeshCoreRadio
import org.highbridge.protocol.meshtastic.MeshtasticRadio
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

/** A confirmation to show before something that can't be undone. */
private data class Confirm(val question: String, val action: suspend () -> Result<*>)

/**
 * Settings stored on a connected radio. [target] is another Meshtastic node to administer over the mesh
 * (remote admin), or null for your own radio.
 */
@Composable
fun RadioSettingsScreen(hub: Hub, protocol: ProtocolType, target: String? = null, onBack: () -> Unit) {
    val radios by hub.radios.collectAsState()
    val reconnecting by hub.reconnecting.collectAsState()
    val radio = radios[protocol]
    val scope = rememberCoroutineScope()
    var results by remember { mutableStateOf<List<Pair<Boolean, String>>>(emptyList()) }
    var confirm by remember { mutableStateOf<Confirm?>(null) }
    fun done(r: Result<*>, what: String, restarts: Boolean = true) {
        results = listOf(r.fold({ true to (what + if (restarts) " saved. The radio may restart to apply it; Highbridge reconnects by itself." else "") },
            { false to "$what: ${it.message ?: "didn't work"}" }))
    }
    fun launch(block: suspend () -> Unit) { scope.launch { runCatching { block() }.onFailure { results = listOf(false to (it.message ?: "Something went wrong")) } } }

    Column(Modifier.fillMaxSize()) {
        ScreenTitle(if (target != null) "Remote admin · $target" else "${Hub.label(protocol)} radio settings",
            if (target != null) "Settings of another node, changed over the mesh" else "Stored on the radio itself") {
            OutlinedButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null); Spacer(Modifier.width(6.dp)); Text("Back") }
        }
        if (radio == null) {
            EmptyState(androidx.compose.material.icons.Icons.Filled.Router, if (protocol in reconnecting) "Reconnecting…" else "Not connected",
                if (protocol in reconnecting) "The radio is restarting to apply a change. Highbridge reconnects by itself in a few seconds."
                else "Connect your ${Hub.label(protocol)} radio on the Radios screen to change its settings.")
            return
        }
        // Outside the scrolling page, so a result shows even when the button was far down the page.
        if (results.isNotEmpty()) Row(Modifier.padding(horizontal = 24.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { ResultLines(results) }
            TextButton(onClick = { results = emptyList() }) { Text("Dismiss") }
        }
        ScrollPage {
            when (radio) {
                is MeshtasticRadio -> MeshtasticSettings(hub, radio, target, ::launch, ::done, { results = it }) { confirm = it }
                is MeshCoreRadio -> MeshCoreSettings(hub, radio, ::launch, ::done, { results = it }) { confirm = it }
                else -> Text("This radio has no settings to change here.")
            }
        }
    }
    confirm?.let { c ->
        AlertDialog(onDismissRequest = { confirm = null }, title = { Text("Are you sure?") }, text = { Text(c.question) },
            confirmButton = { TextButton(onClick = { confirm = null; launch { done(c.action(), "Done", restarts = false) } }) { Text("Yes") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } })
    }
}

// ---------- Small form pieces ----------

@Composable
fun Toggle(label: String, value: Boolean, help: String? = null, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label)
            help?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Switch(value, onChange)
    }
}

@Composable
fun NumField(label: String, value: String, modifier: Modifier = Modifier.width(280.dp), onChange: (String) -> Unit) {
    OutlinedTextField(value, { v -> onChange(v.filter { it.isDigit() }.take(9)) }, modifier, label = { Text(label) }, singleLine = true)
}


fun saveFile(title: String, name: String): File? {
    val d = FileDialog(null as Frame?, title, FileDialog.SAVE).apply { file = name; isVisible = true }
    return d.file?.let { File(d.directory, it) }
}

fun openFile(title: String, pattern: String = "*.*"): File? {
    val d = FileDialog(null as Frame?, title, FileDialog.LOAD).apply { file = pattern; isVisible = true }
    return d.file?.let { File(d.directory, it) }
}

// ---------- Meshtastic ----------

@Composable
private fun MeshtasticSettings(
    hub: Hub, mt: MeshtasticRadio, target: String?,
    launch: (suspend () -> Unit) -> Unit, done: (Result<*>, String, Boolean) -> Unit, show: (List<Pair<Boolean, String>>) -> Unit, ask: (Confirm) -> Unit,
) {
    val app by hub.store.settings.collectAsState()
    val lockdown by mt.lockdown.collectAsState()
    val extras = if (target != null) emptyList() else listOfNotNull(
        lockdown?.let {
            org.highbridge.app.ui.MtPanelExtra("lockdown", "Lockdown", "Lockdown mode", "This radio's firmware can encrypt its stored data behind a passphrase.", "upkeep") {
                org.highbridge.app.ui.LockdownPanel(mt) { t, ok -> show(listOf(ok to t)) }
            }
        },
        org.highbridge.app.ui.MtPanelExtra("powerplans", "Power plans", "Power saving", "Plans that make this radio's battery last longer. Each shows exactly what it changes before it's applied.", "you") {
            org.highbridge.app.ui.RadioPowerPanel(mt, { t, ok -> show(listOf(ok to t)) }, app.radioGuard, app.radioGuardPct) { on, pct ->
                hub.store.updateSettings { it.copy(radioGuard = on, radioGuardPct = pct) }
            }
        },
        org.highbridge.app.ui.MtPanelExtra("profile", "Profile file", "Back up or copy this radio", "Saves every setting as a .cfg profile, the same format the official Meshtastic apps use. It can include keys, so keep it private.", "upkeep") {
            var withSecurity by remember { mutableStateOf(false) }
            Toggle("Also import security keys from the file", withSecurity) { withSecurity = it }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = {
                    val f = saveFile("Save radio profile", "meshtastic-profile.cfg") ?: return@OutlinedButton
                    val me = mt.discoveredNodes.value.firstOrNull { it.id == mt.myNodeId.value }
                    done(runCatching { f.writeBytes(mt.exportProfile(me?.longName, me?.shortName)) }, "Profile saved to ${f.name}", false)
                }) { Text("Export profile") }
                OutlinedButton(onClick = {
                    val f = openFile("Choose a Meshtastic profile", "*.cfg") ?: return@OutlinedButton
                    launch { done(mt.importProfile(f.readBytes(), keepSecurity = !withSecurity).map { "Wrote $it sections" }, "Profile", true) }
                }) { Text("Import profile") }
            }
        },
        org.highbridge.app.ui.MtPanelExtra("ham", "Licensed mode", "Licensed (ham) mode", "For licensed amateur operators. Uses your call sign as the node name and turns off encryption, as amateur rules don't allow encrypted traffic. Anyone can then read your messages.", "upkeep") {
            var call by remember { mutableStateOf(hub.store.settings.value.aprsCall) }
            var power by remember { mutableStateOf("30") }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(call, { call = it.uppercase().take(8) }, Modifier.width(200.dp), label = { Text("Call sign") }, singleLine = true)
                NumField("Transmit power (dBm)", power, Modifier.width(200.dp)) { power = it }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(enabled = call.length >= 3, onClick = { ask(Confirm("Switch to licensed mode as $call? Encryption is turned off.") { mt.setHamMode(call, power.toIntOrNull() ?: 30) }) }) { Text("Turn on licensed mode") }
                if (mt.isLicensed) OutlinedButton(onClick = { launch { done(mt.sendStationId(), "Station ID sent", false) } }) { Text("Send station ID") }
            }
            Toggle("Identify automatically", app.autoStationId, "In licensed mode, re-sends your call sign every 10 minutes while you're transmitting (FCC 97.119).") { v -> hub.store.updateSettings { it.copy(autoStationId = v) } }
        },
    )
    org.highbridge.app.ui.MeshtasticSettingsPanel(
        mt, target,
        section = { title, subtitle, content -> SectionCard(title, subtitle, foldKey = org.highbridge.app.ui.panelKey(title)) { content() } },
        notify = { text, ok -> show(listOf(ok to text)) },
        myLocation = { app.let { s -> if (s.homeLat != null && s.homeLon != null) s.homeLat to s.homeLon else null } },
        extras = extras,
    )
}

// ---------- MeshCore ----------

@Composable
private fun MeshCoreSettings(
    hub: Hub, mc: MeshCoreRadio,
    launch: (suspend () -> Unit) -> Unit, done: (Result<*>, String, Boolean) -> Unit, show: (List<Pair<Boolean, String>>) -> Unit, ask: (Confirm) -> Unit,
) {
    val settings by hub.store.settings.collectAsState()
    org.highbridge.app.ui.MeshCoreSettingsPanel(
        mc,
        section = { title, subtitle, content -> SectionCard(title, subtitle, foldKey = org.highbridge.app.ui.panelKey(title)) { content() } },
        notify = { text, ok -> show(listOf(ok to text)) },
        savedRegion = settings.mcRegion,
        onRegion = { r -> hub.store.updateSettings { it.copy(mcRegion = r) } },
    )
    SectionCard("Power saving", "Plans that make this radio's battery last longer.", foldKey = "radio:power") {
        org.highbridge.app.ui.RadioPowerPanel(mc, { t, ok -> show(listOf(ok to t)) }, settings.radioGuard, settings.radioGuardPct) { on, pct ->
            hub.store.updateSettings { it.copy(radioGuard = on, radioGuardPct = pct) }
        }
    }
    SectionCard("Share your contact", "Others scan this in the MeshCore app or Highbridge to add you.", foldKey = "radio:share") {
        var showQr by remember { mutableStateOf(false) }
        val link = mc.myContactUri()
        OutlinedButton(enabled = link != null, onClick = { showQr = true }) { Text("My contact QR") }
        if (showQr && link != null) AlertDialog(onDismissRequest = { showQr = false },
            title = { Text("Your MeshCore contact") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Others scan this in the MeshCore app or Highbridge to add you.")
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { QrCode(link, Modifier.size(240.dp)) }
                SelectionContainer { Text(link, fontFamily = FontFamily.Monospace, fontSize = 11.sp) }
            } },
            confirmButton = { TextButton(onClick = { showQr = false }) { Text("Close") } })
    }
    SectionCard("Back up or copy this radio", "Choose what goes in the file, then load it onto this or another MeshCore radio. Loading uses the same choices.", foldKey = "radio:backup") {
        var parts by remember { mutableStateOf(MeshCoreRadio.BackupPart.DEFAULT) }
        org.highbridge.app.ui.McBackupParts(parts) { parts = it }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(enabled = parts.isNotEmpty(), onClick = {
                val f = saveFile("Save MeshCore settings", "meshcore-config.json") ?: return@OutlinedButton
                val chosen = parts
                launch {
                    done(runCatching {
                        val key = if (MeshCoreRadio.BackupPart.PRIVATE_KEY in chosen) mc.exportPrivateKey().getOrThrow() else null
                        f.writeText(mc.exportConfig(settings.mcRegion.ifBlank { null }, chosen, key))
                    }, "Saved to ${f.name}", false)
                }
            }) { Text("Export") }
            OutlinedButton(enabled = parts.isNotEmpty(), onClick = {
                val f = openFile("Choose MeshCore settings", "*.json") ?: return@OutlinedButton
                val chosen = parts
                launch {
                    val text = f.readText()
                    val r = mc.importConfig(text, parts = chosen intersect mc.backupParts(text))
                    r.getOrNull()?.let { region -> hub.store.updateSettings { it.copy(mcRegion = region) } }
                    done(r, "Settings loaded", false)
                }
            }) { Text("Import") }
        }
    }
}
