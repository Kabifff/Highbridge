// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import org.highbridge.app.ui.theme.printGrain
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.foundation.TooltipArea
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.highbridge.app.ui.theme.Accent
import org.highbridge.app.ui.theme.StPaulMeshTheme
import org.highbridge.app.ui.theme.protocolColor
import org.highbridge.core.protocol.ConnectionState
import org.highbridge.core.protocol.ProtocolType

enum class Screen(val title: String, val icon: ImageVector) {
    CHATS("Chats", Icons.AutoMirrored.Filled.Chat),
    NODES("Nodes", Icons.Default.Hub),
    MAP("Map", Icons.Default.Map),
    CHANNELS("Channels", Icons.Default.Tag),
    RADIOS("Radios", Icons.Default.SettingsInputAntenna),
    FIRMWARE("Firmware", Icons.Default.SystemUpdateAlt),
    TOOLS("Tools", Icons.Default.Build),
    BRIDGE("Bridge", Icons.Default.SwapHoriz),
    SIMULATION("Simulation", Icons.Default.Science),
    SETTINGS("Settings", Icons.Default.Settings),
    ABOUT("About", Icons.Default.Info),
}

/**
 * Which screen is showing, and which chat or map pin is open. Remembers where you've been, so Back
 * (the arrow at the top of the side bar, Alt+Left or the mouse's back button) works like a browser's.
 */
class Nav {
    private var current by mutableStateOf(Screen.CHATS)
    private val past = mutableStateListOf<Screen>()
    private val ahead = mutableStateListOf<Screen>()
    var screen: Screen
        get() = current
        set(v) {
            if (v == current) return
            past += current; if (past.size > 50) past.removeAt(0)
            ahead.clear()
            current = v
            org.highbridge.app.ui.ActivityLog.add("screen", v.name.lowercase())
        }
    var chat by mutableStateOf<String?>(null)
    var mapFocus by mutableStateOf<String?>(null)
    /** Radio settings page open on the Radios screen: which radio, and a node for remote admin (or null for your own). */
    var radioSettings by mutableStateOf<Pair<ProtocolType, String?>?>(null)
    /** Node details open on the Nodes screen, keyed "PROTOCOL:id". */
    var node by mutableStateOf<String?>(null)
    fun openChat(conv: String) { chat = conv; screen = Screen.CHATS }
    fun showOnMap(nodeKey: String) { mapFocus = nodeKey; screen = Screen.MAP }
    /** Shows a place written in a message on the map, with a pin. */
    fun showPoint(lat: Double, lon: Double, label: String) { org.highbridge.app.ui.MapFocus.show(lat, lon, label); mapFocus = null; screen = Screen.MAP }

    /** A page open inside the current screen (node details, a radio's settings), which Back closes first. */
    val hasSubPage: Boolean get() = (current == Screen.RADIOS && radioSettings != null) || (current == Screen.NODES && node != null)
    val canGoBack: Boolean get() = hasSubPage || past.isNotEmpty() || current != Screen.CHATS
    val canGoForward: Boolean get() = ahead.isNotEmpty()

    /** Closes the page open inside this screen. Returns false if there wasn't one (Esc uses this). */
    fun closeSubPage(): Boolean = when {
        current == Screen.RADIOS && radioSettings != null -> { radioSettings = null; true }
        current == Screen.NODES && node != null -> { node = null; true }
        else -> false
    }

    fun back(): Boolean {
        if (closeSubPage()) return true
        val to = past.removeLastOrNull() ?: Screen.CHATS.takeIf { current != it } ?: return false
        ahead += current
        current = to
        org.highbridge.app.ui.ActivityLog.add("screen", to.name.lowercase())
        return true
    }

    fun forward(): Boolean {
        val to = ahead.removeLastOrNull() ?: return false
        past += current
        current = to
        org.highbridge.app.ui.ActivityLog.add("screen", to.name.lowercase())
        return true
    }
}

@Composable
fun App(hub: Hub, nav: Nav, onQuit: () -> Unit) {
    val settings by hub.store.settings.collectAsState()
    val dark = when (settings.theme) { "dark" -> true; "light" -> false; else -> androidx.compose.foundation.isSystemInDarkTheme() }
    val accent = runCatching { Accent.valueOf(settings.accent) }.getOrDefault(Accent.COMO)
    // A new language redraws everything: every label goes through tr() as it's drawn.
    key(settings.language) { StPaulMeshTheme(darkTheme = dark, accent = accent, oled = settings.oled) {
        Surface(Modifier.fillMaxSize().printGrain(), color = MaterialTheme.colorScheme.background) {
            val locked by hub.locked.collectAsState()
            if (locked) { LockScreen(hub); return@Surface }
            org.highbridge.app.ui.CrashReportPrompt(asking = settings.reportPolicy == org.highbridge.app.ui.CrashReports.Policy.ASK.key)
            Row(Modifier.fillMaxSize()) {
                SideRail(hub, nav)
                VerticalDivider()
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    when (nav.screen) {
                        Screen.CHATS -> ChatsScreen(hub, nav)
                        Screen.NODES -> NodesScreen(hub, nav)
                        Screen.MAP -> MapScreen(hub, nav)
                        Screen.CHANNELS -> ChannelsScreen(hub)
                        Screen.RADIOS -> nav.radioSettings?.let { (p, target) -> RadioSettingsScreen(hub, p, target) { nav.radioSettings = null } } ?: RadiosScreen(hub, nav)
                        Screen.FIRMWARE -> FirmwareScreen(hub)
                        Screen.TOOLS -> ToolsScreen(hub) { nav.mapFocus = null; nav.screen = Screen.MAP }
                        Screen.BRIDGE -> BridgeScreen(hub)
                        Screen.SIMULATION -> SimulationScreen()
                        Screen.SETTINGS -> SettingsScreen(hub, onQuit)
                        Screen.ABOUT -> AboutScreen(hub)
                    }
                }
            }
        }
    }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun SideRail(hub: Hub, nav: Nav) {
    val states by hub.states.collectAsState()
    val messages by hub.store.messages.collectAsState()
    val settings by hub.store.settings.collectAsState()
    val unread = remember(messages, settings.lastRead) { messages.keys.sumOf { hub.unread(it) } }
    NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
        Spacer(Modifier.height(4.dp))
        TooltipArea(tooltip = {
            Surface(shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.inverseSurface) {
                RawText(tr("Back") + if (Install.isMacOS) " (⌘[)" else " (Alt+Left)", Modifier.padding(horizontal = 8.dp, vertical = 4.dp), color = MaterialTheme.colorScheme.inverseOnSurface, fontSize = 12.sp)
            }
        }) {
            IconButton(onClick = { nav.back() }, enabled = nav.canGoBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Back")) }
        }
        androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource("highbridge.png"), "Highbridge",
            Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)))
        Spacer(Modifier.height(12.dp))
        // The items scroll if the window is too short to show them all.
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
            Screen.entries.forEach { s ->
                NavigationRailItem(
                    colors = androidx.compose.material3.NavigationRailItemDefaults.colors(
                                indicatorColor = MaterialTheme.colorScheme.secondary, selectedIconColor = MaterialTheme.colorScheme.onSecondary),
                    selected = nav.screen == s, onClick = { nav.screen = s },
                    icon = {
                        if (s == Screen.CHATS && unread > 0) BadgedBox(badge = { Badge { Text(if (unread > 99) "99+" else "$unread") } }) { Icon(s.icon, s.title) }
                        else Icon(s.icon, s.title)
                    },
                    label = { Text(s.title) },
                )
            }
        }
        // A dot per connected radio, in its protocol's color.
        Row(Modifier.padding(bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            states.forEach { (p, st) ->
                val c = when (st) { is ConnectionState.Connected -> protocolColor(p); is ConnectionState.Error -> MaterialTheme.colorScheme.error; else -> MaterialTheme.colorScheme.outline }
                Box(Modifier.size(10.dp).clip(CircleShape).background(c))
            }
        }
        // Each connected radio's battery, under the dots.
        val radiosNow by hub.radios.collectAsState()
        val bat by hub.battery.states.collectAsState()
        Column(Modifier.padding(bottom = 12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            radiosNow.forEach { (p, r) ->
                val me by r.myNodeId.collectAsState()
                bat["${p.name}:$me"]?.let { b ->
                    androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(6.dp).clip(CircleShape).background(protocolColor(p))); Spacer(Modifier.width(3.dp))
                        org.highbridge.app.ui.BatteryGlyph(b, width = 22.dp)
                        b.percent?.let { RawText(" $it%", fontSize = 10.sp) }
                    }
                }
            }
        }
    }
}

// ---------- Small shared pieces ----------

@Composable
fun ProtocolTag(p: ProtocolType) {
    val c = protocolColor(p)
    Text(p.shortTag, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = c,
        modifier = Modifier.border(1.dp, c, RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp))
}

/** The Settings search box's text. SectionCards outside Settings never see a query, so they always show. */
val LocalSettingsQuery = androidx.compose.runtime.compositionLocalOf { "" }

/** Pages whose cards fold away (Settings, a radio's settings) name themselves here; the name prefixes each card's open-state key. */
val LocalFoldPage = androidx.compose.runtime.compositionLocalOf<String?> { null }

/**
 * A titled card. On a page that folds ([LocalFoldPage]), or with a [foldKey], it starts closed: just its title and the
 * first line of [subtitle] (or [summary], when given, which says what's set). A settings search opens the cards it finds.
 */
@Composable
fun SectionCard(title: String, subtitle: String? = null, foldKey: String? = null, summary: String? = null, content: @Composable ColumnScope.() -> Unit) {
    val q = LocalSettingsQuery.current
    if (q.isNotBlank() && !org.highbridge.app.ui.SettingsSearch.matches(q, title, tr(title), subtitle.orEmpty(), subtitle?.let { tr(it) }.orEmpty(), summary.orEmpty())) return
    val key = foldKey ?: LocalFoldPage.current?.let { "$it:$title" }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        if (key == null) Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            content()
        } else Column(Modifier.padding(horizontal = 18.dp, vertical = 12.dp)) {
            org.highbridge.app.ui.CollapsibleSection(tr(title), summary ?: subtitle?.let { tr(it) }, key = key, forceOpen = q.isNotBlank(),
                titleStyle = MaterialTheme.typography.titleMedium) {
                // With a summary in the heading, the full explanation moves inside.
                if (summary != null && subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
            }
        }
    }
}

/** A small heading above a group of cards on a long page. Hidden while a search is on, as the cards under it may be too. */
@Composable
fun GroupHeading(text: String) {
    if (LocalSettingsQuery.current.isNotBlank()) return
    RawText(tr(text).uppercase(), Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurfaceVariant, letterSpacing = 0.8.sp)
}

@Composable
fun ScreenTitle(title: String, subtitle: String? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 16.dp, top = 18.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        actions()
    }
}

@Composable
fun <T> Picker(label: String, options: List<Pair<T, String>>, selected: T, modifier: Modifier = Modifier, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(onClick = { open = true }, shape = RoundedCornerShape(8.dp)) {
            Text(tr(label) + ": ", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(options.firstOrNull { it.first == selected }?.second ?: "—", maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(Icons.Default.ArrowDropDown, null)
        }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            options.forEach { (v, text) -> DropdownMenuItem(text = { Text(text) }, onClick = { open = false; onPick(v) },
                leadingIcon = if (v == selected) ({ Icon(Icons.Default.Check, null) }) else null) }
        }
    }
}

@Composable
fun ResultLines(lines: List<Pair<Boolean, String>>) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        lines.forEach { (ok, text) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(if (ok) Icons.Default.CheckCircle else Icons.Default.Error, null, Modifier.size(16.dp),
                    tint = if (ok) Color(0xFF3C8D40) else MaterialTheme.colorScheme.error)
                Spacer(Modifier.width(6.dp))
                Text(text, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
fun EmptyState(icon: ImageVector, title: String, text: String, action: (@Composable () -> Unit)? = null) {
    Column(Modifier.fillMaxSize().padding(40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(icon, null, Modifier.size(52.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(12.dp))
        Text(title, style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(6.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        action?.let { Spacer(Modifier.height(16.dp)); it() }
    }
}

fun ago(ms: Long): String {
    val s = (System.currentTimeMillis() - ms) / 1000
    return when {
        s < 60 -> "just now"
        s < 3600 -> "${s / 60} min ago"
        s < 86_400 -> "${s / 3600} h ago"
        else -> "${s / 86_400} d ago"
    }
}

@Composable
fun ScrollPage(content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize()) {
        val scroll = rememberScrollState()
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = 24.dp, vertical = 8.dp).widthIn(max = 900.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            content()
            Spacer(Modifier.height(24.dp))
        }
        androidx.compose.foundation.VerticalScrollbar(androidx.compose.foundation.rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}

@Composable
fun LinkText(text: String, url: String) {
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    Text(text, color = MaterialTheme.colorScheme.primary, modifier = Modifier.clickable { runCatching { uri.openUri(url) } })
}
