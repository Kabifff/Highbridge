// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.web.ui

import org.highbridge.app.ui.theme.printGrain
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SettingsInputAntenna
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.highbridge.app.ui.theme.DisplayFont
import org.highbridge.app.ui.theme.StPaulMeshTheme
import org.highbridge.app.ui.theme.protocolColor
import org.highbridge.core.protocol.ConnectionState
import org.highbridge.web.Browser
import org.highbridge.web.WebHub

enum class Screen(val label: String, val icon: ImageVector) {
    RADIOS("Radios", Icons.Filled.SettingsInputAntenna),
    CHATS("Chats", Icons.Filled.Forum),
    NODES("Nodes", Icons.Filled.Hub),
    CHANNELS("Channels", Icons.Filled.Tag),
    TOOLS("Tools", Icons.Filled.NetworkCheck),
    SETTINGS("Settings", Icons.Filled.Settings),
}

@Composable
fun App(hub: WebHub) {
    val settings by hub.store.settings.collectAsState()
    val dark = when (settings.theme) { "dark" -> true; "light" -> false; else -> Browser.prefersDark }
    // The page behind the app (seen while it loads and at the edges) follows the theme too.
    LaunchedEffect(dark, settings.oled) { Browser.setPageColors(dark, settings.oled) }
    StPaulMeshTheme(darkTheme = dark, oled = settings.oled) {
        var screen by remember { mutableStateOf(Screen.RADIOS) }
        var openChat by remember { mutableStateOf<String?>(null) }
        // A node's page, over the node list, and a radio's settings, over the Radios page (null: not open).
        var openNode by remember { mutableStateOf<String?>(null) }
        var radioSettings by remember { mutableStateOf<Pair<org.highbridge.core.protocol.ProtocolType, String?>?>(null) }
        val snackbar = remember { SnackbarHostState() }
        LaunchedEffect(Unit) { hub.toasts.collect { snackbar.showSnackbar(it) } }
        val messages by hub.store.messages.collectAsState()
        val channels by hub.channels.collectAsState()
        val unread = remember(messages, settings, channels) { hub.chatList(messages, settings, channels).sumOf { it.unread } }
        val go: (Screen) -> Unit = { s ->
            if (s == screen) { if (s == Screen.NODES) openNode = null; if (s == Screen.RADIOS) radioSettings = null }
            screen = s
        }
        val openConversation: (String) -> Unit = { openChat = it; screen = Screen.CHATS }

        BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            val wide = maxWidth >= 840.dp
            Scaffold(
                modifier = Modifier.printGrain(),
                containerColor = MaterialTheme.colorScheme.background,
                topBar = { TopBar(hub) },
                bottomBar = {
                    if (!wide) NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                        Screen.entries.forEach { s ->
                            NavigationBarItem(colors = androidx.compose.material3.NavigationBarItemDefaults.colors(
                                indicatorColor = MaterialTheme.colorScheme.secondary, selectedIconColor = MaterialTheme.colorScheme.onSecondary), selected = screen == s, onClick = { go(s) },
                                icon = { NavIcon(s, if (s == Screen.CHATS) unread else 0) }, label = { Text(s.label, fontFamily = DisplayFont, fontStyle = FontStyle.Italic) })
                        }
                    }
                },
                snackbarHost = { SnackbarHost(snackbar) },
            ) { pad ->
                Row(Modifier.padding(pad).fillMaxSize()) {
                    if (wide) {
                        NavigationRail(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                            Spacer(Modifier.height(8.dp))
                            Screen.entries.forEach { s ->
                                NavigationRailItem(colors = androidx.compose.material3.NavigationRailItemDefaults.colors(
                                indicatorColor = MaterialTheme.colorScheme.secondary, selectedIconColor = MaterialTheme.colorScheme.onSecondary), selected = screen == s, onClick = { go(s) },
                                    icon = { NavIcon(s, if (s == Screen.CHATS) unread else 0) }, label = { Text(s.label) })
                            }
                        }
                    }
                    Box(Modifier.weight(1f).fillMaxHeight()) {
                        when (screen) {
                            Screen.RADIOS -> radioSettings?.let { (p, target) ->
                                RadioSettingsScreen(hub, p, target) { radioSettings = null; if (target != null) screen = Screen.NODES }
                            } ?: RadiosScreen(hub, go) { radioSettings = it to null }
                            Screen.CHATS -> ChatsScreen(hub, openChat, { openChat = it }, wide)
                            Screen.NODES -> openNode?.let { key ->
                                NodeDetailsScreen(hub, key, onBack = { openNode = null }, openChat = openConversation,
                                    remoteAdmin = { p, id -> radioSettings = p to id; screen = Screen.RADIOS })
                            } ?: NodesScreen(hub, openConversation) { openNode = it }
                            Screen.CHANNELS -> ChannelsScreen(hub, openConversation)
                            Screen.TOOLS -> ToolsScreen(hub)
                            Screen.SETTINGS -> SettingsScreen(hub)
                        }
                    }
                }
            }
            ReportPrompt(hub)
        }
    }
}

@Composable
private fun NavIcon(s: Screen, badge: Int) {
    if (badge > 0) BadgedBox(badge = { Badge { Text(if (badge > 99) "99+" else "$badge") } }) { Icon(s.icon, contentDescription = s.label) }
    else Icon(s.icon, contentDescription = s.label)
}

@Composable
private fun TopBar(hub: WebHub) {
    val radios by hub.radios.collectAsState()
    val infos by hub.infos.collectAsState()
    val states by hub.states.collectAsState()
    Surface(color = MaterialTheme.colorScheme.surface) {
        // Clear of the iPhone's status bar and notch (nothing to clear in a browser).
        Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Highbridge", fontFamily = DisplayFont, fontStyle = FontStyle.Italic, fontWeight = FontWeight.Bold,
                    fontSize = 26.sp, color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(10.dp))
                Text(Browser.tagline, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.weight(1f))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (radios.isEmpty()) StatusPill(null, "No radio connected")
                    radios.forEach { (p, _) ->
                        val connected = states[p] is ConnectionState.Connected
                        val name = if (infos[p]?.whisperOS == true) "WhisperOS" else WebHub.label(p)
                        StatusPill(if (connected) protocolColor(p) else MaterialTheme.colorScheme.outline, "$name · ${infos[p]?.transport ?: ""}")
                    }
                }
            }
            Box(Modifier.fillMaxWidth().height(3.dp).background(MaterialTheme.colorScheme.tertiary))
        }
    }
}

@Composable
private fun StatusPill(color: androidx.compose.ui.graphics.Color?, text: String) {
    Row(Modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(9.dp).clip(CircleShape).background(color ?: MaterialTheme.colorScheme.outline))
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

/** A scrolling page column with a comfortable reading width. */
@Composable
fun PageColumn(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 920.dp).fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 32.dp)) { content() }
    }
}

@Composable
fun PageTitle(text: String, sub: String? = null) {
    Spacer(Modifier.height(20.dp))
    Text(text, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onBackground)
    if (sub != null) {
        Spacer(Modifier.height(4.dp))
        Text(sub, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Spacer(Modifier.height(16.dp))
}

@Composable
fun Divider() = HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
