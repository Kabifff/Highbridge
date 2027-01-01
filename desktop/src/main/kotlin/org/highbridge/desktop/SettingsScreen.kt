// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.highbridge.app.data.NotifyKind
import org.highbridge.app.ui.theme.Accent
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.feature.bridge.BridgeStats

@Composable
private fun SwitchRow(title: String, text: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title)
            text?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Switch(checked, onChange)
    }
}

private fun minutesLabel(m: Int): String {
    val h = m / 60; val min = m % 60
    val h12 = if (h % 12 == 0) 12 else h % 12
    return "%d:%02d %s".format(h12, min, if (h < 12) "AM" else "PM")
}

@Composable
fun SettingsScreen(hub: Hub, onQuit: () -> Unit) {
    val s by hub.store.settings.collectAsState()
    val scope = rememberCoroutineScope()
    fun set(change: (Settings) -> Settings) = hub.store.updateSettings(change)

    var query by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize()) {
        ScreenTitle("Settings") {
            OutlinedTextField(query, { query = it }, Modifier.width(280.dp), singleLine = true,
                placeholder = { Text("Search settings") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Close, contentDescription = tr("Clear")) } })
        }
        CompositionLocalProvider(LocalSettingsQuery provides query, LocalFoldPage provides "settings") {
        ScrollPage {
            // Every card folds to its title and what's set; a search opens the cards it finds.
            val cardKeys = listOf("Your name", "Your location", "Power saving", "Join Saint Paul Mesh", "Chats", "Quick replies", "Notifications", "Blocked senders",
                "Look", "APRS", "PIN lock", "Backup", "Crash and problem reports", "Your data", "Updates", "Mac downloads").map { "settings:$it" }
            if (query.isBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Click a heading to open it.", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                org.highbridge.app.ui.ExpandAllButton(cardKeys)
            }
            if (query.isNotBlank()) Text("Radio settings are on each radio's own page.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            GroupHeading("You and this computer")
            var nameResult by remember { mutableStateOf<List<Pair<Boolean, String>>>(emptyList()) }
            SectionCard("Your name", "What other people see on the mesh. Highbridge sets it on each radio you connect.", summary = s.longName.ifBlank { tr("Not set") }) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(s.longName, { v -> set { it.copy(longName = v.take(36)) } }, Modifier.width(300.dp), singleLine = true, label = { Text("Name") })
                    OutlinedTextField(s.shortName, { v -> set { it.copy(shortName = v.take(4)) } }, Modifier.width(140.dp), singleLine = true, label = { Text("Short (4)") })
                    Button(onClick = { scope.launch { nameResult = hub.applyName() } }) { Text("Set on radios") }
                }
                ResultLines(nameResult)
            }

            var posResult by remember { mutableStateOf<List<Pair<Boolean, String>>>(emptyList()) }
            SectionCard("Your location", "A desktop has no GPS, so type where you are. Leave it empty to never share a position.", summary = if (s.homeLat != null && s.homeLon != null) "%.4f, %.4f".format(s.homeLat, s.homeLon) else tr("Not set")) {
                var lat by remember { mutableStateOf(s.homeLat?.toString() ?: "") }
                var lon by remember { mutableStateOf(s.homeLon?.toString() ?: "") }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(lat, { v -> lat = v.trim(); set { it.copy(homeLat = v.trim().toDoubleOrNull()?.takeIf { d -> d in -90.0..90.0 }) } },
                        Modifier.width(180.dp), singleLine = true, label = { Text("Latitude") }, isError = lat.isNotEmpty() && lat.toDoubleOrNull() == null)
                    OutlinedTextField(lon, { v -> lon = v.trim(); set { it.copy(homeLon = v.trim().toDoubleOrNull()?.takeIf { d -> d in -180.0..180.0 }) } },
                        Modifier.width(180.dp), singleLine = true, label = { Text("Longitude") }, isError = lon.isNotEmpty() && lon.toDoubleOrNull() == null)
                    Picker("Share", listOf(0 to "Exact", 100 to "Within 100 m", 1000 to "Within 1 km", 5000 to "Within 5 km"), s.sharePrecisionM) { v -> set { it.copy(sharePrecisionM = v) } }
                }
                Button(onClick = { scope.launch { posResult = hub.sendPosition() } }, enabled = s.homeLat != null && s.homeLon != null) { Text("Send my position now") }
                ResultLines(posResult)
            }

            SectionCard("Power saving", summary = tr(when (s.powerSaving) { "off" -> "Never"; "always" -> "Always"; else -> "On battery or battery saver" }), subtitle = "For laptops. While saving power, Highbridge checks MeshCore radios' batteries every 5 minutes instead of every minute, reuses saved map tiles instead of refreshing them, and waits for wall power before downloading updates. Power plans for the radios themselves are in each radio's settings.") {
                val pc by hub.pcPower.collectAsState()
                val saving by hub.saving.collectAsState()
                Picker("Save power", listOf("off" to "Never", "battery" to "On battery or battery saver", "always" to "Always"), s.powerSaving) { v -> set { it.copy(powerSaving = v) } }
                RawText(listOfNotNull(
                    pc?.let { p -> if (!p.hasBattery) tr("This PC has no battery.") else tr(if (p.onBattery) "On battery" else "Plugged in") + (p.batteryPct?.let { " · $it%" } ?: "") + if (p.saverOn) " · " + tr("battery saver on") else "" },
                    if (saving) tr("Saving power now.") else null,
                ).joinToString(" "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            var joinResult by remember { mutableStateOf<List<Pair<Boolean, String>>>(emptyList()) }
            var joining by remember { mutableStateOf(false) }
            SectionCard("Join Saint Paul Mesh", summary = tr("Local channels and radio settings used around Saint Paul"), subtitle = "Adds the local channels (Meshtastic \"West7th\" and \"StPaul\", MeshCore \"West Seventh\" and \"St Paul\") and the radio settings used around Saint Paul: US, Medium Fast for Meshtastic and USA for MeshCore.") {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { joining = true; scope.launch { joinResult = hub.joinSaintPaul(); joining = false } }, enabled = !joining) { Text("Join") }
                    if (joining) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                }
                ResultLines(joinResult)
            }

            GroupHeading("Messages")
            SectionCard("Chats", "How conversations open, what each message shows, and how MeshCore messages are delivered.") {
                org.highbridge.app.ui.ChatOptionsPanel(s.chat, { o ->
                    set { it.copy(chat = o) }
                    (hub.radio(org.highbridge.core.protocol.ProtocolType.MESHCORE) as? org.highbridge.protocol.meshcore.MeshCoreRadio)?.let { o.applyTo(it) }
                }, phone = false)
                SwitchRow("Link previews and pictures", "Shows the title and picture for web links in messages, and pictures and GIFs from picture links. Needs the internet; the site sees this computer's internet address. Secure (https) links only.",
                    s.linkPreviews) { v -> set { it.copy(linkPreviews = v) } }
            }

            SectionCard("Quick replies", "One-click messages in chats (the lightning button next to Send). One per line.", summary = tr("%d quick replies").format(s.quickReplies.size)) {
                var text by remember { mutableStateOf(s.quickReplies.joinToString("\n")) }
                OutlinedTextField(text, { text = it }, Modifier.width(420.dp), minLines = 3, maxLines = 8)
                OutlinedButton(onClick = { set { it.copy(quickReplies = text.lines().map { l -> l.trim() }.filter { l -> l.isNotEmpty() }.take(12)) } }) { Text("Save quick replies") }
            }

            SectionCard("Notifications", if (Install.isMacOS) "Shown while Highbridge is running, when system notifications are supported." else "Shown in the Windows notification area while Highbridge is running.") {
                SwitchRow("Keep running in the tray when I close the window", "So messages still arrive and notify. Quit from the tray icon.", s.keepInTray) { v -> set { it.copy(keepInTray = v) } }
                if (WinShell.canStartWithWindows) {
                    // Windows keeps this setting (its list of startup apps), so it's read from there, not from Highbridge's settings.
                    var startup by remember { mutableStateOf(WinShell.startsWithWindows()) }
                    SwitchRow("Start Highbridge when I sign in to Windows", "It waits in the tray, so messages arrive without opening the window. Windows lists it under Settings › Apps › Startup.", startup) { v ->
                        if (WinShell.setStartWithWindows(v)) startup = v
                    }
                }
                listOf(NotifyKind.DM, NotifyKind.CHANNEL, NotifyKind.MENTION, NotifyKind.ROOM, NotifyKind.SOS, NotifyKind.NEW_CONTACT, NotifyKind.RADIO).forEach { k ->
                    SwitchRow(k.label, k.about, s.notify.on(k)) { v -> set { it.copy(notify = it.notify.with(k, v)) } }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val levels = listOf("ALL" to "Every message", "MENTIONS" to "Mentions only", "NONE" to "Off")
                    Picker("Channels by default", levels, s.notify.defaultChannel) { v -> set { it.copy(notify = it.notify.copy(defaultChannel = v)) } }
                    Picker("Private chats by default", levels, s.notify.defaultDm) { v -> set { it.copy(notify = it.notify.copy(defaultDm = v)) } }
                }
                SwitchRow("Quiet hours", "No notifications during these hours.", s.notify.quietOn) { v -> set { it.copy(notify = it.notify.copy(quietOn = v)) } }
                if (s.notify.quietOn) {
                    val times = (0 until 48).map { it * 30 to minutesLabel(it * 30) }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Picker("From", times, s.notify.quietFrom) { v -> set { it.copy(notify = it.notify.copy(quietFrom = v)) } }
                        Picker("To", times, s.notify.quietTo) { v -> set { it.copy(notify = it.notify.copy(quietTo = v)) } }
                    }
                    SwitchRow("Let SOS messages through", null, s.notify.quietLetSos) { v -> set { it.copy(notify = it.notify.copy(quietLetSos = v)) } }
                }
                SwitchRow("Word suggestions while typing", "Learns from what you send. Stays on this computer.", s.suggestions) { v -> set { it.copy(suggestions = v) } }
            }

            SectionCard("Blocked senders", "Messages from these people are dropped and hidden, on every network.", summary = if (s.blocked.isEmpty()) tr("No one is blocked") else tr("%d blocked").format(s.blocked.size)) {
                org.highbridge.app.ui.BlockedSendersList(s.blocked) { hub.unblock(it) }
            }

            GroupHeading("Look and language")
            SectionCard("Look", summary = listOf(tr(when (s.theme) { "light" -> "Atomic Saint Paul"; "dark" -> "West Seventh After Dark"; else -> if (Install.isMacOS) "Match macOS" else "Match Windows" }),
                tr(runCatching { Accent.valueOf(s.accent).label }.getOrDefault("Como green")),
                *(if (s.oled) arrayOf(tr("Pure black (OLED)")) else emptyArray()),
                when (s.language) { "en" -> "English"; "es" -> "Español"; "fr" -> "Français"; "de" -> "Deutsch"; "nb" -> "Norsk (bokmål)"; else -> tr(if (Install.isMacOS) "Same as macOS" else "Same as Windows") }).joinToString(" · ")) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Picker("Theme", listOf("system" to (if (Install.isMacOS) "Match macOS" else "Match Windows"), "light" to "Atomic Saint Paul", "dark" to "West Seventh After Dark"), s.theme) { v -> set { it.copy(theme = v) } }
                    Picker("Color", Accent.entries.map { it.name to it.label }, s.accent) { v -> set { it.copy(accent = v) } }
                    Picker("Language", listOf("" to (if (Install.isMacOS) "Same as macOS" else "Same as Windows"), "en" to "English", "es" to "Español", "fr" to "Français", "de" to "Deutsch", "nb" to "Norsk (bokmål)"), s.language) { v ->
                        applyLanguage(v); set { it.copy(language = v) }
                    }
                }
                SwitchRow("Pure black (OLED)", "True black backgrounds whenever the dark theme shows. Saves battery on OLED screens and is easier on night vision.", s.oled) { v -> set { it.copy(oled = v) } }
                SwitchRow("Show the West Seventh picture", "The drawing of Saint Paul at the top of Chats. Turn it off for more room.", s.skyline) { v -> set { it.copy(skyline = v) } }
            }

            GroupHeading("Ham radio")
            SectionCard("APRS", "For licensed amateur radio operators. Used by the APRS connections on the Radios screen.", summary = s.aprsCall.ifBlank { tr("For licensed amateur radio operators") }) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(s.aprsCall, { v -> set { it.copy(aprsCall = v.uppercase().trim().take(9)) } }, Modifier.width(170.dp), singleLine = true, label = { Text("Call sign-SSID") })
                    OutlinedTextField(s.aprsSymbol, { v -> set { it.copy(aprsSymbol = v.take(2)) } }, Modifier.width(110.dp), singleLine = true, label = { Text("Symbol") })
                    OutlinedTextField(s.aprsComment, { v -> set { it.copy(aprsComment = v.take(40)) } }, Modifier.width(260.dp), singleLine = true, label = { Text("Comment") })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(s.aprsPath, { v -> set { it.copy(aprsPath = v.uppercase()) } }, Modifier.width(220.dp), singleLine = true, label = { Text("Path") })
                    OutlinedTextField(s.aprsIsHost, { v -> set { it.copy(aprsIsHost = v.trim()) } }, Modifier.width(260.dp), singleLine = true, label = { Text("APRS-IS server") })
                    OutlinedTextField(s.aprsRadiusKm.toString(), { v -> set { it.copy(aprsRadiusKm = v.filter { c -> c.isDigit() }.take(4).toIntOrNull() ?: 0) } },
                        Modifier.width(140.dp), singleLine = true, label = { Text("Range (km)") })
                }
                Toggle("Mesh ⇄ APRS gateway", s.aprsGateway,
                    "Licensed hams on Meshtastic or MeshCore can send APRS messages through this computer: they direct-message your radio \"!register THEIRCALL-SSID\", then \"CALL: message\". Replies to their call sign come back to them. Needs an APRS connection that can transmit (a verified APRS-IS login or a TNC).") { v -> set { it.copy(aprsGateway = v) } }
                if (s.aprsGateway) {
                    val regs = remember(s.aprsGatewayRegs) { hub.gateway.registrations() }
                    if (regs.isEmpty()) Text("No one has registered yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    regs.forEach { (key, call) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("$call · ${hub.nodes.value[key]?.longName?.ifBlank { null } ?: key.substringAfter(':')}", Modifier.weight(1f))
                            TextButton(onClick = { set { st -> st.copy(aprsGatewayRegs = st.aprsGatewayRegs.lines().filter { !it.startsWith("$key=") }.joinToString("\n")) } }) { Text("Remove") }
                        }
                    }
                }
            }

            GroupHeading("Privacy and safety")
            PinLockCard(hub)

            SectionCard("Backup", "Saves your settings and messages in one file, locked with a password (AES-256). Use it to move to a new computer.") {
                var pw by remember { mutableStateOf("") }
                var result by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
                OutlinedTextField(pw, { pw = it }, Modifier.width(300.dp), singleLine = true, label = { Text("Backup password") },
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(enabled = pw.length >= 8, onClick = {
                        val f = saveFile("Save backup", "highbridge-backup.hbk") ?: return@OutlinedButton
                        result = runCatching { f.writeBytes(org.highbridge.app.pro.EncryptedBackupManager.encrypt(hub.store.backupJson().toByteArray(), pw.toCharArray())) }
                            .fold({ true to "Backup saved to ${f.name}. Keep the password: without it, the file can't be opened." }, { false to (it.message ?: "Couldn't save it") })
                    }) { Text("Make a backup") }
                    OutlinedButton(enabled = pw.isNotEmpty(), onClick = {
                        val f = openFile("Choose a Highbridge backup", "*.hbk") ?: return@OutlinedButton
                        result = runCatching { hub.store.restore(String(org.highbridge.app.pro.EncryptedBackupManager.decrypt(f.readBytes(), pw.toCharArray()))) }
                            .fold({ true to "Restored settings and messages from ${f.name}." }, { false to "Couldn't restore: wrong password, or not a Highbridge for Windows backup." })
                    }) { Text("Restore a backup") }
                }
                if (pw.isNotEmpty() && pw.length < 8) Text("Use at least 8 characters.", style = MaterialTheme.typography.bodySmall)
                result?.let { ResultLines(listOf(it)) }
            }

            SectionCard("Crash and problem reports", summary = tr(when (org.highbridge.app.ui.CrashReports.Policy.of(s.reportPolicy)) {
                org.highbridge.app.ui.CrashReports.Policy.ASK -> "Ask me first"; org.highbridge.app.ui.CrashReports.Policy.AUTO -> "Send automatically"; else -> "Don't make reports" })) {
                org.highbridge.app.ui.CrashReportSetting(org.highbridge.app.ui.CrashReports.Policy.of(s.reportPolicy)) { DesktopReports.setPolicy(hub.store, it) }
            }

            SectionCard("Your data", "Settings and messages are saved on this computer only.") {
                Text(hub.store.dir.absolutePath, style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = { runCatching { java.awt.Desktop.getDesktop().open(hub.store.dir) } }) { Icon(Icons.Default.FolderOpen, null); Spacer(Modifier.width(6.dp)); Text("Open folder") }
                    OutlinedButton(onClick = onQuit) { Icon(Icons.Default.PowerSettingsNew, null); Spacer(Modifier.width(6.dp)); Text("Quit Highbridge") }
                }
            }

            GroupHeading("Updates")
            SectionCard("Updates", summary = "Highbridge ${AppInfo.version}", subtitle = if (Install.portable) "This is the portable edition: updates replace its App folder and keep your Data folder." else null) {
                val ust by hub.updater.state.collectAsState()
                org.highbridge.app.ui.UpdatePanel(hub.updater.current, ust, hub.updater.settings(), onSettings = { hub.updater.setSettings(it) },
                    onCheck = { hub.updater.check() },
                    onInstall = { remember -> ((ust as? org.highbridge.app.update.UpdateState.Available)?.release ?: (ust as? org.highbridge.app.update.UpdateState.Ready)?.release)?.let { hub.updater.install(it, remember) } },
                    onSkip = { hub.updater.skip(it) },
                    anyNetworkLabel = tr("Also download on metered connections (phone hotspots, capped plans)"),
                    manualInstall = Install.isMacOS,
                    onOpenDownloaded = { hub.updater.openDownloaded() },
                    installNote = tr(if (Install.isMacOS) "Highbridge downloads the disk image for your Mac, checks its SHA-256 and opens it. Quit Highbridge, then drag the new Highbridge into Applications. macOS asks you to allow the new version once, as it did the first time. Your messages and settings are kept separately." else if (Install.portable) "Highbridge closes, replaces its program files and starts again. No administrator permission is needed."
                        else "Highbridge closes, Windows asks for administrator permission to install, and Highbridge starts again. While saving power on battery, automatic updates wait for wall power."))
            }

            if (Install.isMacOS) SectionCard("Mac downloads", "You can also download Highbridge for Mac from stpaulmesh.com or GitHub.") {
                LinkText("Download the newest Mac version", "https://stpaulmesh.com/highbridge#mac")
                LinkText("Highbridge releases", AppInfo.REPO + "/releases")
            }
        }
        }
    }
}

@Composable
fun BridgeScreen(hub: Hub) {
    val radios by hub.radios.collectAsState()
    val s by hub.store.settings.collectAsState()
    val stats: BridgeStats by hub.bridgeStats.collectAsState()
    var error by remember { mutableStateOf<String?>(null) }
    val modes = listOf(org.highbridge.feature.bridge.BridgeMode.MESHTASTIC_MESHCORE,
        org.highbridge.feature.bridge.BridgeMode.MESHTASTIC_RETICULUM, org.highbridge.feature.bridge.BridgeMode.MESHCORE_RETICULUM)
    var mode by remember { mutableStateOf(stats.activeMode.takeIf { it in modes } ?: modes.first()) }
    var consent by remember { mutableStateOf(false) }
    val activeMode = if (stats.isRunning) stats.activeMode else mode
    val channelLists = radios.filterKeys { it != ProtocolType.APRS }.mapValues { (_, r) -> r.channels.collectAsState().value }
    val rules = remember(s.bridgeRules, s.bridgeChannelMt, s.bridgeChannelMc) { hub.bridgeRules() }
    val useRns = ProtocolType.RETICULUM in activeMode.activeProtocols
    val ready = activeMode.activeProtocols.all { radios[it] != null } && (!useRns || consent)
    Column(Modifier.fillMaxSize()) {
        ScreenTitle("Bridge", "Pass messages between two mesh networks: any channels you pair up, and private messages people ask to have passed on.")
        ScrollPage {
            SectionCard("Networks") {
                if (stats.isRunning) Text(tr("Running:") + " " + tr(activeMode.label))
                else Picker("Networks", modes.map { it to tr(it.label) }, mode) { mode = it; consent = false }
                activeMode.activeProtocols.forEach { p -> RawText((if (radios[p] != null) "✓ " else "✗ ") + tr(Hub.label(p)) + " · " + tr(if (radios[p] != null) "connected" else "offline")) }
            }
            SectionCard("Channels to bridge") {
                org.highbridge.app.ui.BridgePairsEditor(rules, channelLists, activeMode.activeProtocols, hub.licensedNetworks()) { hub.setBridgeRules(it) }
            }
            SectionCard("Private messages") {
                org.highbridge.app.ui.BridgeRelayPanel(s.bridgeRelay) { hub.setBridgeRelay(it) }
            }
            SectionCard("Safety rules") {
                org.highbridge.app.ui.BridgeSafetyNotes()
                if (useRns && !stats.isRunning) {
                    Text("Reticulum bridging is experimental and text only. Group messages are copied to the other network and become readable by its members.")
                    Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(consent, { consent = it }); Text("I have permission to forward messages between these channels.") }
                }
            }
            SectionCard("Status") {
                Text(if (stats.isRunning) "Running" else "Stopped", fontWeight = FontWeight.SemiBold)
                Text(tr("Passed on: %d · Echoes stopped: %d · Not sent: %d").format(stats.forwardedCount, stats.loopsBlocked, stats.failedCount))
                RawText(stats.lastEvent, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (stats.isRunning) Button(onClick = { hub.stopBridge(); consent = false }) { Text("Stop the bridge") }
                else Button(onClick = { error = hub.startBridge(mode) }, enabled = ready) { Text("Start the bridge") }
                error?.let { RawText(tr(it), color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

@Composable
fun AboutScreen(hub: Hub) {
    var license by remember { mutableStateOf<String?>(null) }
    var results by remember { mutableStateOf<List<Pair<Boolean, String>>>(emptyList()) }
    Column(Modifier.fillMaxSize()) {
        ScreenTitle("About Highbridge")
        if (results.isNotEmpty()) Row(Modifier.padding(horizontal = 24.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { ResultLines(results) }
            TextButton(onClick = { results = emptyList() }) { Text("Dismiss") }
        }
        ScrollPage {
            SectionCard("Report a bug") {
                org.highbridge.app.ui.BugReportPanel(
                    version = AppInfo.version,
                    platform = "${System.getProperty("os.name")} ${System.getProperty("os.version")} (${System.getProperty("os.arch")})" + (if (Install.portable) " · portable" else ""),
                    diagnostics = { desktopDiagnostics(hub) },
                    radioLog = { hub.log.value },
                    openMail = { subject, body ->
                        fun enc(t: String) = java.net.URLEncoder.encode(t, Charsets.UTF_8).replace("+", "%20")
                        runCatching {
                            java.awt.Desktop.getDesktop().mail(java.net.URI("mailto:${org.highbridge.app.ui.BugReport.TO}?subject=${enc(subject)}&body=${enc(body)}"))
                        }.isSuccess
                    },
                    notify = { t, ok -> results = listOf(ok to t) },
                )
            }
            SectionCard("Highbridge ${AppInfo.version} for ${if (Install.isMacOS) "macOS" else "Windows"}") {
                Text("One app for Meshtastic, MeshCore and APRS: chat, see who's around, put them on a map, and bridge networks together. Free and open source, with no ads, accounts or tracking.")
                LinkText("Source code and downloads on GitHub", AppInfo.REPO)
                LinkText("Saint Paul Mesh", "https://stpaulmesh.com")
                LinkText("Meshtastic", "https://meshtastic.org")
                LinkText("MeshCore", "https://meshcore.io")
            }
            SectionCard("License") {
                Text("Copyright © 2026 Kabifff and the Highbridge contributors.")
                Text("Highbridge is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.")
                Text("It is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.")
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = { license = resourceText("/LICENSE.txt") }) { Text("Read the GPL") }
                    OutlinedButton(onClick = { license = resourceText("/THIRD_PARTY_NOTICES.md") }) { Text("Third-party notices") }
                    OutlinedButton(onClick = { license = resourceText("/Apache-2.0.txt") + "\n\n" + resourceText("/NOTICE-zxing.txt") }) { Text("Apache License and NOTICE") }
                }
            }
            SectionCard("Map data") {
                Text("Map tiles © OpenStreetMap contributors, available under the Open Database License. The topographic style uses OpenTopoMap (CC-BY-SA).")
                Text("Local MBTiles are read with SQLite JDBC (Apache License 2.0; SQLite itself is public domain). Use maps you have permission to use and retain their attribution.")
                Text("USGS topo, satellite, hybrid and terrain tiles come from The National Map (U.S. Geological Survey), public domain.")
                Text("Line-of-sight ground heights come from the Open-Meteo elevation API (CC BY 4.0), based on the Copernicus DEM. Call sign lookups use callook.info and HamDB.")
            }
        }
    }
    license?.let { text ->
        AlertDialog(onDismissRequest = { license = null }, confirmButton = { TextButton(onClick = { license = null }) { Text("Close") } },
            text = {
                val scroll = androidx.compose.foundation.rememberScrollState()
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(text, Modifier.heightIn(max = 520.dp).verticalScroll(scroll), style = MaterialTheme.typography.bodySmall)
                }
            }, modifier = Modifier.widthIn(max = 760.dp))
    }
}


private fun resourceText(path: String): String =
    AppInfo::class.java.getResourceAsStream(path)?.bufferedReader()?.readText() ?: "Not found in this build."

/** App, computer and radio facts for a bug report. Nothing personal: no names, keys, messages or positions. */
internal fun desktopDiagnostics(hub: Hub): String = buildString {
    appendLine("Highbridge ${AppInfo.version} for ${if (Install.isMacOS) "macOS" else "Windows"}" + if (Install.portable) " (portable)" else "")
    appendLine("${System.getProperty("os.name")} ${System.getProperty("os.version")}, ${System.getProperty("os.arch")}, Java ${System.getProperty("java.version")}")
    appendLine("Language: ${org.highbridge.app.ui.I18n.lang()}")
    val radios = hub.radios.value
    if (radios.isEmpty()) appendLine("No radio connected")
    radios.forEach { (p, r) ->
        val state = when (val s = r.connectionState.value) {
            is org.highbridge.core.protocol.ConnectionState.Connected -> "connected"
            is org.highbridge.core.protocol.ConnectionState.Error -> "error: ${s.message.take(80)}"
            else -> s.javaClass.simpleName
        }
        append("$p: ${r.deviceInfo.value ?: "unknown device"}, $state")
        when (r) {
            is org.highbridge.protocol.meshtastic.MeshtasticRadio -> r.settings.value.let { s ->
                append(", role ${s.device?.role?.name ?: "?"}, region ${s.lora?.region?.name ?: "?"}, " + if (s.lora?.use_preset == false) "custom radio settings" else "preset ${s.lora?.modem_preset?.name ?: "?"}")
            }
            is org.highbridge.protocol.meshcore.MeshCoreRadio -> { r.settings.value.device?.let { d -> append(", firmware code ${d.firmwareCode}") }; append(", by ${r.connectedBy}") }
        }
        appendLine()
    }
}
