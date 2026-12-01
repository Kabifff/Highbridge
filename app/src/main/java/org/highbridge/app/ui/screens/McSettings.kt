// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.highbridge.app.HighbridgeApp
import org.highbridge.app.LocalNav
import org.highbridge.app.ui.HbCard
import org.highbridge.app.ui.HbHeader
import org.highbridge.app.ui.MeshCoreSettingsPanel
import org.highbridge.app.ui.SectionLabel
import org.highbridge.app.ui.toast
import org.highbridge.app.ui.tr
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.protocol.meshcore.MeshCoreRadio

/** Every MeshCore companion setting: name, radio, position, contacts, telemetry, PIN, clock, Wi-Fi, identity and more. */
@Composable
fun MeshCoreSettingsScreen() {
    val app = HighbridgeApp.instance
    val nav = LocalNav.current
    val ctx = LocalContext.current
    // Follow the radio list, so a reconnect after a restart picks up the new connection.
    val radios by app.radios.radios.collectAsState()
    val mc = radios[ProtocolType.MESHCORE] as? MeshCoreRadio
    val region by app.prefs.mcRegion.collectAsState()
    Column(Modifier.verticalScroll(rememberScrollState())) {
        HbHeader(tr("MeshCore settings"), if (mc == null) tr("Not connected") else tr("Stored on your radio"), onBack = { nav.popBackStack() })
        if (mc == null) {
            Text(tr("The MeshCore radio isn't connected. If it's restarting, Highbridge reconnects by itself in a few seconds."), Modifier.padding(20.dp))
            return@Column
        }
        Column(Modifier.padding(bottom = 24.dp)) {
            MeshCoreSettingsPanel(
                mc,
                section = { title, subtitle, content ->
                    SectionLabel(title)
                    HbCard(Modifier.padding(16.dp, 4.dp)) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            subtitle?.let { Text(it, style = androidx.compose.material3.MaterialTheme.typography.bodySmall, color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant) }
                            content()
                        }
                    }
                },
                notify = { text, ok -> ctx.toast(text, long = !ok) },
                myLocation = { app.radios.myLocation.value },
                savedRegion = region,
                onRegion = { app.prefs.setMcRegion(it) },
            )
            val guardOn by app.prefs.radioGuard.collectAsState(); val guardPct by app.prefs.radioGuardPct.collectAsState()
            SectionLabel(tr("Power saving"))
            HbCard(Modifier.padding(16.dp, 4.dp)) {
                org.highbridge.app.ui.RadioPowerPanel(mc, { t, ok -> ctx.toast(t, long = !ok) }, guardOn, guardPct) { on, pct -> app.prefs.setRadioGuard(on, pct) }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
