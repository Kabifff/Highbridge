// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.web.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.highbridge.app.ui.CheckHost
import org.highbridge.app.ui.CheckTool
import org.highbridge.app.ui.MeshCheckTool
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.protocol.meshcore.MeshCoreRadio
import org.highbridge.web.WebHub

/** The Mesh check-up tools. Distances use the radio's own position, if it has one. Planning over terrain stays in the apps. */
@Composable
fun ToolsScreen(hub: WebHub) {
    val radios by hub.radios.collectAsState()
    var tool by remember { mutableStateOf<CheckTool?>(null) }
    val mc = radios[ProtocolType.MESHCORE] as? MeshCoreRadio
    val self = mc?.selfInfo?.collectAsState()?.value
    val t = tool
    PageColumn {
        if (t == null) {
            PageTitle("Mesh check-up", "Tests of your MeshCore radio, the repeaters around it and your messages.")
            CheckTool.entries.forEach { c ->
                Column(Modifier.fillMaxWidth().clickable { tool = c }.padding(vertical = 12.dp)) {
                    Text(c.title, style = MaterialTheme.typography.titleSmall)
                    Text(c.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Divider()
            }
        } else {
            TextButton(onClick = { tool = null }) { Text("‹ All tools") }
            PageTitle(t.title, t.subtitle)
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                MeshCheckTool(t, CheckHost(mc = mc, metric = true, country = null, here = self?.takeIf { it.lat != 0.0 || it.lon != 0.0 }?.let { it.lat to it.lon },
                    load = { hub.store.settings.value.checkup[it] }, save = { k, v -> hub.store.updateSettings { it.copy(checkup = if (v == null) it.checkup - k else it.checkup + (k to v)) } },
                    notify = { text, _ -> hub.toast(text) }, password = { hub.store.settings.value.repeaterPasswords[it] },
                    open = { r -> CheckTool.entries.firstOrNull { it.route == r }?.let { tool = it } },
                    section = { title, subtitle, content -> CheckCard(title, subtitle, content) }))
            }
        }
    }
}

@Composable
private fun CheckCard(title: String, subtitle: String?, content: @Composable () -> Unit) {
    androidx.compose.material3.Card(Modifier.fillMaxWidth(), colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            content()
        }
    }
}
