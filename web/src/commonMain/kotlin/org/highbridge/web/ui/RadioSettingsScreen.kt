// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.web.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.highbridge.app.ui.LockdownPanel
import org.highbridge.app.ui.MeshCoreSettingsPanel
import org.highbridge.app.ui.MeshtasticSettingsPanel
import org.highbridge.app.ui.MtPanelExtra
import org.highbridge.app.ui.RadioPowerPanel
import org.highbridge.app.ui.panelKey
import org.highbridge.core.protocol.ConnectionState
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.protocol.meshcore.MeshCoreRadio
import org.highbridge.protocol.meshtastic.MeshtasticRadio
import org.highbridge.web.Browser
import org.highbridge.web.WebHub

/**
 * Settings stored on a connected radio, the same panels as the Android and desktop apps. [target] is another
 * Meshtastic node to change over the mesh (remote admin), or null for your own radio.
 */
@Composable
fun RadioSettingsScreen(hub: WebHub, protocol: ProtocolType, target: String?, onBack: () -> Unit) {
    val radios by hub.radios.collectAsState()
    val states by hub.states.collectAsState()
    val nodes by hub.nodes.collectAsState()
    val radio = radios[protocol]
    var results by remember { mutableStateOf<List<Pair<Boolean, String>>>(emptyList()) }
    fun show(text: String, ok: Boolean) { results = listOf(ok to text) }

    PageColumn {
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text(if (target != null) "Remote admin" else "${WebHub.label(protocol)} radio settings", style = MaterialTheme.typography.headlineSmall)
        }
        Text(if (target != null) "Settings of ${nodes["${protocol.name}:$target"]?.longName?.ifBlank { null } ?: target}, changed over the mesh"
            else "Stored on the radio itself. Open a section to see and change its settings.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(12.dp))
        if (radio == null) {
            Text(if (states[protocol] is ConnectionState.Connecting) "Reconnecting…" else "Connect your ${WebHub.label(protocol)} radio on the Radios page to change its settings.",
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@PageColumn
        }
        results.forEach { (ok, text) ->
            Text(text, color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }
        if (results.isNotEmpty()) TextButton(onClick = { results = emptyList() }) { Text("Dismiss") }
        when (radio) {
            is MeshtasticRadio -> MeshtasticSettings(hub, radio, target, ::show)
            is MeshCoreRadio -> MeshCoreSettings(hub, radio, ::show)
            else -> Text("This radio has no settings to change here.")
        }
    }
}

private val section: @Composable (String, String?, @Composable () -> Unit) -> Unit = { title, subtitle, content ->
    SectionCard(title, subtitle, foldKey = panelKey(title)) { content() }
}

@Composable
private fun MeshtasticSettings(hub: WebHub, mt: MeshtasticRadio, target: String?, show: (String, Boolean) -> Unit) {
    val app by hub.store.settings.collectAsState()
    val lockdown by mt.lockdown.collectAsState()
    val extras = if (target != null) emptyList() else listOfNotNull(
        lockdown?.let {
            MtPanelExtra("lockdown", "Lockdown", "Lockdown mode", "This radio's firmware can encrypt its stored data behind a passphrase.", "upkeep") {
                LockdownPanel(mt, show)
            }
        },
        MtPanelExtra("powerplans", "Power plans", "Power saving", "Plans that make this radio's battery last longer. Each shows exactly what it changes before it's applied.", "you") {
            RadioPowerPanel(mt, show, app.radioGuard, app.radioGuardPct) { on, pct -> hub.store.updateSettings { it.copy(radioGuard = on, radioGuardPct = pct) } }
        },
    )
    MeshtasticSettingsPanel(mt, target, section = section, notify = show, extras = extras)
}

@Composable
private fun MeshCoreSettings(hub: WebHub, mc: MeshCoreRadio, show: (String, Boolean) -> Unit) {
    val settings by hub.store.settings.collectAsState()
    MeshCoreSettingsPanel(mc, section = section, notify = show, savedRegion = settings.mcRegion,
        onRegion = { r -> hub.store.updateSettings { it.copy(mcRegion = r) } })
    SectionCard("Power saving", "Plans that make this radio's battery last longer.", foldKey = "radio:power") {
        RadioPowerPanel(mc, show, settings.radioGuard, settings.radioGuardPct) { on, pct -> hub.store.updateSettings { it.copy(radioGuard = on, radioGuardPct = pct) } }
    }
    SectionCard("Share your contact", "A link others add in the MeshCore app or Highbridge.", foldKey = "radio:share") {
        val me by mc.selfInfo.collectAsState()
        val link = remember(me) { mc.myContactUri() }
        if (link == null) Text("The radio hasn't said who it is yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        else {
            SelectionContainer { Text(link, fontFamily = FontFamily.Monospace, fontSize = 11.sp) }
            Row {
                OutlinedButton(onClick = { Browser.copy(link); show("Contact link copied", true) }) { Text("Copy link") }
                Spacer(Modifier.width(8.dp))
            }
        }
    }
}
