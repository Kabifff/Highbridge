// SPDX-License-Identifier: GPL-3.0-or-later
package org.highbridge.app.ui.screens

import android.content.Context
import android.content.res.Configuration
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp
import org.highbridge.app.HighbridgeApp
import org.highbridge.app.ui.tr
import org.highbridge.core.protocol.MeshtasticRegion

internal fun isTelevision(context: Context) =
    (context.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_TELEVISION

@Composable
internal fun TvHome(open: (String) -> Unit) {
    val app = HighbridgeApp.instance
    val radios by app.radios.radios.collectAsState()
    val region by app.prefs.region.collectAsState()
    val items = listOf(
        "chats" to "Chats", "nodes" to "Nodes", "map" to "Map",
        "connect" to "Connect a radio", "radio" to if (region == MeshtasticRegion.UNSET) "Set region" else "Radio",
        "channels" to "Channels & QR codes", "bridge" to "Bridge", "netcontrol" to "Net control", "tools" to "Field tools",
        "updates" to "Firmware updates", "settings" to "Settings", "about" to "About us"
    )
    var last by rememberSaveable { mutableStateOf(if (radios.isEmpty()) "connect" else "chats") }
    val requests = remember { items.associate { it.first to FocusRequester() } }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 40.dp, vertical = 22.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Highbridge", style = MaterialTheme.typography.headlineLarge)
        Text(radios.keys.joinToString(" · ") { it.shortTag }.ifBlank { tr("No radio connected") })
        items.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { (route, label) ->
                    var focused by remember { mutableStateOf(false) }
                    val palette = MaterialTheme.colorScheme
                    Button(onClick = { last = route; open(route) },
                        modifier = Modifier.weight(1f).heightIn(min = 54.dp)
                            .focusRequester(requests.getValue(route)).onFocusChanged { focused = it.hasFocus },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (focused) palette.primary else palette.surfaceVariant,
                            contentColor = if (focused) palette.onPrimary else palette.onSurfaceVariant
                        )) { Text(tr(label), style = MaterialTheme.typography.titleMedium) }
                }
            }
        }
    }
    LaunchedEffect(Unit) { requests.getValue(last).requestFocus() }
}
