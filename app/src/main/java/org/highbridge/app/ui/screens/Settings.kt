// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui.screens

import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import org.highbridge.app.ui.tr
import org.highbridge.app.ui.durationLabel

import org.highbridge.app.ui.toast
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.highbridge.app.BuildConfig
import org.highbridge.app.HighbridgeApp
import org.highbridge.app.LocalNav
import org.highbridge.app.data.ChannelEntity
import org.highbridge.app.data.GeofenceEntity
import org.highbridge.app.data.MessageEntity
import org.highbridge.app.data.NodeEntity
import org.highbridge.app.pro.AppSecurityManager
import org.highbridge.app.pro.EncryptedBackupManager
import org.highbridge.app.pro.PinResult
import org.highbridge.app.ui.HbHeader
import org.highbridge.app.ui.HeroLock
import org.highbridge.app.ui.SectionLabel
import org.highbridge.app.ui.theme.StPaulMeshPalette
import org.highbridge.core.protocol.LocationUpdateMode
import org.highbridge.core.protocol.PowerProfile
import org.json.JSONArray
import org.json.JSONObject

@Composable
fun SettingsScreen() {
    val app = HighbridgeApp.instance
    val p = app.prefs
    val ctx = LocalContext.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val name by p.displayName.collectAsState()
    val mode by p.locationMode.collectAsState()
    val share by p.shareLocation.collectAsState()
    val power by p.powerProfile.collectAsState()
    val auto by p.autoLowBattery.collectAsState()
    val metric by p.metric.collectAsState()
    val dark by p.darkMode.collectAsState()
    val stale by p.staleMinutes.collectAsState()
    val rnsAuto by p.rnsAuto.collectAsState()
    val tcp by p.rnsTcpHosts.collectAsState()
    val pin by p.pinRecord.collectAsState()
    val battery by app.power.batteryPct.collectAsState()
    var newPin by remember { mutableStateOf("") }
    var duressPin by remember { mutableStateOf("") }
    var backupPw by remember { mutableStateOf("") }
    var nameDraft by remember { mutableStateOf(name) }

    val exportDoc = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        val pw = backupPw.toCharArray()
        scope.launch {
            runCatching {
                val blob = withContext(Dispatchers.IO) { EncryptedBackupManager.encrypt(Backup.export(app).toByteArray(), pw) }
                withContext(Dispatchers.IO) { ctx.contentResolver.openOutputStream(uri)?.use { it.write(blob) } ?: error("Couldn't open that file") }
            }.let { ctx.toast(it.exceptionOrNull()?.message ?: "Backup saved (encrypted with your password)", long = true) }
        }
    }
    val importDoc = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        val pw = backupPw.toCharArray()
        scope.launch {
            runCatching {
                val blob = withContext(Dispatchers.IO) { ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } } ?: error("Couldn't open that file")
                val json = withContext(Dispatchers.IO) { String(EncryptedBackupManager.decrypt(blob, pw)) }
                Backup.import(app, json)
            }.let { ctx.toast(it.exceptionOrNull()?.let { "Couldn't restore: wrong password or damaged file" } ?: "Restored", long = true) }
        }
    }

    var query by remember { mutableStateOf("") }
    val searching = query.isNotBlank()
    fun hit(title: String, keys: String) = org.highbridge.app.ui.SettingsSearch.matches(query, title, keys)
    // Every card folds away to its title and a line saying what's set; a search opens the ones that match.
    @Composable
    fun card(title: String, keys: String, summary: String? = null, content: @Composable () -> Unit) {
        if (hit(title, keys + " " + summary.orEmpty())) org.highbridge.app.ui.HbFoldCard(title, summary, key = "settings:$title", forceOpen = searching, content = content)
    }
    @Composable
    fun link(title: String, keys: String, summary: String, onClick: () -> Unit) {
        if (hit(title, "$keys $summary")) org.highbridge.app.ui.HbNavCard(title, summary, onClick = onClick)
    }
    @Composable
    fun group(label: String, vararg cards: Pair<String, String>) {
        if (cards.any { (t, k) -> hit(t, k) }) SectionLabel(label, Modifier.padding(top = 4.dp), inset = false)
    }
    val showMore = org.highbridge.app.ui.SettingsSearch.matches(query, tr("Updates"), tr("About"), "updates version install about licenses source help bug")
    val sectionKeys = listOf("Chats", "Blocked senders", "Your name on the mesh", "Location", "Nodes", "General", "Power", "Appearance", "Reticulum",
        "PIN lock", "Encrypted backup", "Crash and problem reports", "Updates", "About").map { "settings:" + tr(it) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        HbHeader(tr("Settings"), "Highbridge ${BuildConfig.VERSION_NAME}", onBack = { nav.popBackStack() })
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                placeholder = { Text(tr("Search settings")) },
                leadingIcon = { androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Filled.Search, contentDescription = null) },
                trailingIcon = { if (query.isNotEmpty()) TextButton(onClick = { query = "" }) { Text(tr("Clear")) } })
            if (!searching) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Tap a heading to open it."), Modifier.weight(1f), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                org.highbridge.app.ui.ExpandAllButton(sectionKeys)
            }

            // ---- Messages
            group(tr("Messages"), tr("Notifications") to "sounds quiet hours mentions sos alerts", tr("Chats") to "word suggestions link previews pictures gif messages",
                tr("Blocked senders") to "block mute ignore")
            link(tr("Notifications"), "sounds quiet hours mentions sos alerts", tr("Direct messages, channels, mentions, SOS, quiet hours, sounds and each chat")) { nav.navigate("notifications") }
            val suggest by p.suggestWords.collectAsState()
            val previews by p.linkPreviews.collectAsState()
            card(tr("Chats"), "word suggestions link previews pictures gif messages timestamps",
                listOfNotNull(tr("Message options"), if (suggest) tr("Word suggestions") else null, if (previews) tr("Link previews and pictures") else null).joinToString(" · ")) {
                val co by p.chatOptions.collectAsState()
                org.highbridge.app.ui.ChatOptionsPanel(co, { p.setChatOptions(it) }, phone = true)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text(tr("Word suggestions")); Text(tr("Suggests the next word above the message box, learned from your chats on this phone"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    Switch(suggest, { p.setSuggestWords(it) })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(tr("Link previews and pictures"))
                        Text(tr("Shows the title and picture for web links in messages, and pictures and GIFs from picture links. Needs the internet; the site sees this phone's internet address. Secure (https) links only."),
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(previews, { p.setLinkPreviews(it) })
                }
            }
            val blocked by p.blocked.collectAsState()
            card(tr("Blocked senders"), "block mute ignore", if (blocked.isEmpty()) tr("No one is blocked") else tr("%d blocked").format(blocked.size)) {
                Text(tr("Messages from these people are dropped and hidden, on every network."), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                org.highbridge.app.ui.BlockedSendersList(blocked) { app.radios.unblock(it) }
            }

            // ---- You and this phone
            group(tr("You and this phone"), tr("Your name on the mesh") to "display name owner long short", tr("Location") to "gps position share precision privacy",
                tr("Phone buttons") to "volume morse key sos", tr("Power") to "battery saver ultra low", tr("Nodes") to "stale hide old")
            card(tr("Your name on the mesh"), "display name owner long short", name.ifBlank { tr("Not set") }) {
                OutlinedTextField(nameDraft, { nameDraft = it.take(39) }, Modifier.fillMaxWidth(), singleLine = true)
                Button(onClick = {
                    p.setDisplayName(nameDraft)
                    scope.launch {
                        app.radios.radios.value.values.forEach { it.setOwnerName(nameDraft, nameDraft.filter { c -> c.isLetterOrDigit() }.take(4).ifBlank { "HB" }) }
                        ctx.toast(tr("Saved and sent to your radios"))
                    }
                }) { Text(tr("Save")) }
            }
            val precision by p.sharePrecisionM.collectAsState()
            card(tr("Location"), "gps position share precision privacy",
                tr(mode.title) + " · " + (if (share) tr("Sharing with the mesh") else tr("Not shared"))) {
                val useLoc by p.useLocation.collectAsState()
                val askLoc = org.highbridge.app.ui.rememberPermissionAsk("location", org.highbridge.app.ui.Perms.location(precise = false),
                    tr("Highbridge uses your approximate location for your grid square, the map and distances. Precise location is asked for separately, only by features that need it, like wardriving and track recording.")) { ok ->
                    p.setUseLocation(ok); if (ok) app.location.start()
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(tr("Use this phone's location"))
                        Text(tr("Grid square, map, distances and sharing. Off = Highbridge doesn't start the GPS."), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(useLoc == true, { on -> if (on) askLoc() else { p.setUseLocation(false); app.location.stop() } })
                }
                Text(tr("How often the GPS checks. Slower modes save battery."), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                LocationUpdateMode.entries.forEach { m ->
                    Row(verticalAlignment = Alignment.CenterVertically) { RadioButton(mode == m, { p.setLocationMode(m) }); Column { Text(tr(m.title) + if (m.isRecommended) " (" + tr("recommended") + ")" else ""); Text(tr(m.subtitle), fontSize = 12.sp) } }
                }
                val gps by app.location.status.collectAsState()
                val nowMs by produceState(System.currentTimeMillis()) { while (true) { kotlinx.coroutines.delay(5_000); value = System.currentTimeMillis() } }
                Text(
                    tr("GPS") + ": " + (if (gps.lastFixMs == 0L) tr("no fix yet") else tr("last fix") + " " + ((nowMs - gps.lastFixMs) / 1000).coerceAtLeast(0) + " s " + tr("ago")) +
                        (gps.accuracyM?.let { " · ±" + (if (metric) "%.0f m".format(it) else "%.0f ft".format(it * 3.28084)) } ?: "") +
                        (if (gps.satsInView > 0) " · " + tr("satellites") + " ${gps.satsUsed}/${gps.satsInView}" else "") +
                        (gps.hdop?.let { " · HDOP " + "%.1f".format(it) } ?: "") +
                        (if (app.location.resting.collectAsState().value) " · " + tr("resting while still") else ""),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val rest by p.gpsRestWhenStill.collectAsState()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(tr("Rest the GPS while you're still"))
                        Text(tr("When the phone hasn't moved for a few minutes, the GPS checks every 5 minutes until it moves again."), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(rest, { p.setGpsRestWhenStill(it) })
                }
                Row(verticalAlignment = Alignment.CenterVertically) { Text(tr("Share my position with the mesh"), Modifier.weight(1f)); Switch(share, { p.setShareLocation(it) }) }
                Text(tr("How precisely to share it"))
                @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0, 10, 50, 100, 500, 1000, 5000).forEach { m ->
                        val label = when {
                            m == 0 -> tr("Exact")
                            metric -> if (m < 1000) "~$m m" else "~${m / 1000} km"
                            else -> when (m) { 10 -> "~30 ft"; 50 -> "~160 ft"; 100 -> "~330 ft"; 500 -> "~0.3 mi"; 1000 -> "~0.6 mi"; else -> "~3 mi" }
                        }
                        FilterChip(precision == m, { p.setSharePrecisionM(m) }, { Text(label) })
                    }
                }
                Text(tr("Rounds your position before it leaves this phone: mesh positions, APRS beacons, check-ins and SOS. Highbridge still uses your exact location for maps and tools on this phone."),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            link(tr("Phone buttons"), "volume morse key sos", tr("Use the volume buttons as a Morse key, a back button, a check-in or SOS, and more.")) { nav.navigate("buttons") }
            card(tr("Power"), "battery saver ultra low", power.title + (battery?.let { " · " + tr("Phone battery") + " $it%" } ?: "")) {
                PowerProfile.entries.forEach { pr ->
                    Row(verticalAlignment = Alignment.CenterVertically) { RadioButton(power == pr, { p.setPowerProfile(pr) }); Column { Text(pr.title); Text(pr.summary, fontSize = 12.sp) } }
                }
                Row(verticalAlignment = Alignment.CenterVertically) { Text(tr("Switch to Ultra-Low Power below 20% battery"), Modifier.weight(1f)); Switch(auto, { p.setAutoLowBattery(it) }) }
                val follow by p.followBatterySaver.collectAsState()
                Row(verticalAlignment = Alignment.CenterVertically) { Text(tr("Use Ultra-Low Power while Android's battery saver is on"), Modifier.weight(1f)); Switch(follow, { p.setFollowBatterySaver(it) }) }
                Text(tr("Ultra-Low Power also checks MeshCore radios' batteries every 5 minutes instead of every minute. Power plans for the radios themselves are in each radio's settings."),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            card(tr("Nodes"), "stale hide old", tr("Hide nodes not heard from in") + " " + durationLabel(stale)) {
                @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(60, 120, 720, 1440, 10080).forEach { m -> FilterChip(stale == m, { p.setStaleMinutes(m) }, { Text(if (m < 1440) "${m / 60} h" else "${m / 1440} d") }) }
                }
                Text(tr("Applies to the node list, map and network graph. Search still finds them, and they show up again as soon as they're heard."),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            // ---- Look and language
            group(tr("Look and language"), tr("General") to "language metric units vibrate haptics", tr("Appearance") to "theme dark light night accent color colour oled black amoled picture skyline hide")
            var lang by remember { mutableStateOf(org.highbridge.app.ui.AppLanguage.current(ctx, p)) }
            card(tr("General"), "language metric units vibrate haptics",
                (org.highbridge.app.ui.AppLanguage.CHOICES.firstOrNull { it.first == lang }?.let { (c, l) -> if (c.isEmpty()) tr(l) else l } ?: "") + " · " + tr(if (metric) "Metric units" else "US units")) {
                Text(tr("Language"))
                @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    org.highbridge.app.ui.AppLanguage.CHOICES.forEach { (code, label) ->
                        FilterChip(lang == code, { lang = code; org.highbridge.app.ui.AppLanguage.set(ctx, p, code) }, { Text(if (code.isEmpty()) tr(label) else label) })
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) { Text(tr("Metric units"), Modifier.weight(1f)); Switch(metric, { p.setMetric(it) }) }
                val haptic by p.haptics.collectAsState()
                Text(tr("Vibrate on taps"))
                @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    org.highbridge.app.ui.Haptics.LEVELS.forEach { (k, label) ->
                        androidx.compose.material3.FilterChip(haptic == k, { p.setHaptics(k); org.highbridge.app.ui.Haptics.confirm(ctx, k) }, { Text(tr(label)) })
                    }
                }
            }
            val accent by p.accent.collectAsState()
            val oled by p.oledBlack.collectAsState()
            val accentLabel = tr(runCatching { org.highbridge.app.ui.theme.Accent.valueOf(accent) }.getOrDefault(org.highbridge.app.ui.theme.Accent.COMO).label)
            // "Light" stays in English: its translation is the vibration strength of the same name.
            val themeLabel = when (dark) { "LIGHT" -> "Atomic Saint Paul"; "DARK" -> tr("West Seventh After Dark"); else -> tr("Match phone") }
            card(tr("Appearance"), "theme dark light night accent color colour oled black amoled picture skyline hide",
                listOfNotNull(themeLabel, if (oled) tr("Pure black (OLED)") else null, accentLabel).joinToString(" · ")) {
                @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("SYSTEM" to "Match phone", "LIGHT" to "Atomic Saint Paul", "DARK" to "West Seventh After Dark").forEach { (k, l) -> FilterChip(dark == k, { p.setDarkMode(k) }, { Text(if (k == "LIGHT") l else tr(l)) }) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(tr("Pure black (OLED)"))
                        Text(tr("True black backgrounds whenever the dark theme shows. Saves battery on OLED screens and is easier on night vision."),
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(oled, { p.setOledBlack(it) })
                }
                val picture by p.skyline.collectAsState()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(tr("Show the West Seventh picture"))
                        Text(tr("The drawing of Saint Paul at the top of Chats. Turn it off for more room."), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(picture, { p.setSkyline(it) })
                }
                // Accent colour: twelve swatches, the selected one ringed.
                Text(tr("Accent color") + ": " + accentLabel, fontSize = 13.sp)
                @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    org.highbridge.app.ui.theme.Accent.entries.forEach { a ->
                        val sel = accent == a.name
                        androidx.compose.foundation.layout.Box(Modifier.size(40.dp)
                            .then(if (sel) Modifier.border(3.dp, MaterialTheme.colorScheme.onBackground, androidx.compose.foundation.shape.CircleShape) else Modifier)
                            .padding(4.dp).background(a.light, androidx.compose.foundation.shape.CircleShape)
                            .clickable { p.setAccent(a.name) }
                            .semantics { contentDescription = tr(a.label); selected = sel })
                    }
                }
            }

            // ---- Networks
            if (org.highbridge.app.rns.ReticulumSupport.AVAILABLE) {
                group(tr("Networks"), "Reticulum" to "rns tcp autointerface wifi")
                card("Reticulum", "rns tcp autointerface wifi", if (rnsAuto) tr("Finds peers on Wi-Fi") else tr("TCP hosts only")) {
                    Text(tr("Changes here take effect the next time the app starts."), fontSize = 12.sp)
                    Row(verticalAlignment = Alignment.CenterVertically) { Text(tr("Find peers on Wi-Fi (AutoInterface)"), Modifier.weight(1f)); Switch(rnsAuto, { p.setRnsAuto(it) }) }
                    var hosts by remember { mutableStateOf(tcp) }
                    OutlinedTextField(hosts, { hosts = it }, Modifier.fillMaxWidth(), label = { Text(tr("TCP hosts, comma-separated (host:port)")) }, singleLine = true)
                    TextButton(onClick = { p.setRnsTcpHosts(hosts) }) { Text(tr("Save hosts")) }
                }
            }

            // ---- Privacy and safety
            group(tr("Privacy and safety"), tr("Privacy and data") to "privacy policy data consent terms delete coverage", tr("PIN lock") to "duress password security lock",
                tr("Encrypted backup") to "restore export import password", tr("Crash and problem reports") to "crash logs bug")
            link(tr("Privacy and data"), "privacy policy data consent terms delete coverage location webhooks",
                tr("Where your information goes, sharing switches, terms, reports and erasing your data")) { nav.navigate("privacy") }
            card(tr("PIN lock"), "duress password security lock", tr(if (pin == null) "Off" else "On")) {
                Text(if (pin == null) tr("Off") else tr("On. A duress PIN, if set, erases everything when entered."), fontSize = 12.sp)
                OutlinedTextField(newPin, { newPin = it.filter(Char::isDigit).take(12) }, Modifier.fillMaxWidth(), label = { Text(tr("New PIN (4–12 digits)")) }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
                OutlinedTextField(duressPin, { duressPin = it.filter(Char::isDigit).take(12) }, Modifier.fillMaxWidth(), label = { Text(tr("Duress PIN (optional, wipes the app)")) }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = newPin.length >= 4 && duressPin != newPin, onClick = {
                        scope.launch {
                            val rec = withContext(Dispatchers.Default) { AppSecurityManager.create(newPin) }
                            p.setPin("${rec.saltB64}|${rec.hashB64}|${rec.iterations}")
                            if (duressPin.length >= 4) withContext(Dispatchers.Default) { AppSecurityManager.create(duressPin) }.let { d -> p.setDuress("${d.saltB64}|${d.hashB64}|${d.iterations}") } else p.setDuress(null)
                            newPin = ""; duressPin = ""
                            ctx.toast(tr("PIN lock on"))
                        }
                    }) { Text(tr("Turn on")) }
                    if (pin != null) OutlinedButton(onClick = { p.setPin(null); p.setDuress(null) }) { Text(tr("Turn off")) }
                }
            }
            card(tr("Encrypted backup"), "restore export import password", tr("Messages, nodes, channel keys, geofences and settings")) {
                Text(tr("Messages, nodes, channel keys, geofences and settings, sealed with AES-256-GCM and your password."), fontSize = 12.sp)
                OutlinedTextField(backupPw, { backupPw = it }, Modifier.fillMaxWidth(), label = { Text(tr("Backup password (8+ characters)")) }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = backupPw.length >= 8, onClick = { exportDoc.launch("highbridge-backup.hbk") }) { Text(tr("Back up")) }
                    OutlinedButton(enabled = backupPw.length >= 8, onClick = { importDoc.launch(arrayOf("*/*")) }) { Text(tr("Restore")) }
                }
            }
            val rp by org.highbridge.app.AndroidReports.policy.collectAsState()
            card(tr("Crash and problem reports"), "crash logs bug", tr(when (rp) {
                org.highbridge.app.ui.CrashReports.Policy.ASK -> "Ask me first"; org.highbridge.app.ui.CrashReports.Policy.AUTO -> "Send automatically"; else -> "Don't make reports" })) {
                org.highbridge.app.ui.CrashReportSetting(rp) { org.highbridge.app.AndroidReports.setPolicy(app, it) }
            }
            if (searching) Text(tr("Radio settings are on each radio's own page."), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

            // ---- Updates and about
            if (showMore) {
                SectionLabel(tr("Updates and about"), Modifier.padding(top = 4.dp), inset = false)
                val up = app.updater
                val ust by up.state.collectAsState()
                org.highbridge.app.ui.HbFoldCard(tr("Updates"), "Highbridge ${BuildConfig.VERSION_NAME}" + when (ust) {
                    is org.highbridge.app.update.UpdateState.Available, is org.highbridge.app.update.UpdateState.Ready -> " · " + tr("Update available"); else -> "" },
                    key = "settings:" + tr("Updates"), forceOpen = searching) {
                    val us by app.prefs.updateSettings.collectAsState()
                    org.highbridge.app.ui.UpdatePanel(up.current, ust, us, onSettings = { up.setSettings(it) }, onCheck = { up.check() },
                        onInstall = { remember -> ((ust as? org.highbridge.app.update.UpdateState.Available)?.release ?: (ust as? org.highbridge.app.update.UpdateState.Ready)?.release)?.let { up.install(it, remember) } },
                        onSkip = { up.skip(it) },
                        anyNetworkLabel = tr("Also use mobile data (otherwise Wi-Fi only)"),
                        installNote = tr("The first time, Android asks you to allow Highbridge to install apps. On Android 12 and later, updates then install without another question; older versions show Android's install screen."))
                }
                org.highbridge.app.ui.HbFoldCard(tr("About"), tr("About us, how to help, licenses and source code"), key = "settings:" + tr("About"), forceOpen = searching) {
                    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { nav.navigate("about") }) { Text(tr("About us")) }
                        OutlinedButton(onClick = { nav.navigate("help") }) { Text(tr("How to help")) }
                        OutlinedButton(onClick = { nav.navigate("bugreport") }) { Text(tr("Report a bug")) }
                    }
                    Text(tr("Highbridge is named for Saint Paul's High Bridge, which joins West 7th to the West Side bluffs."), style = MaterialTheme.typography.bodyMedium)
                    Text(LEGAL_NOTICE, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { nav.navigate("licenses") }) { Text(tr("Open-source licenses")) }
                        TextButton(onClick = { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SOURCE_URL))) }) { Text(tr("Source code")) }
                    }
                    TextButton(onClick = { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://stpaulmesh.com"))) }) { Text("stpaulmesh.com") }
                    Text(tr("Map data © OpenStreetMap contributors."), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

object Backup {
    suspend fun export(app: HighbridgeApp): String = withContext(Dispatchers.IO) {
        val dao = app.db.dao()
        JSONObject().apply {
            put("version", 1)
            put("messages", JSONArray(dao.recentMessages(20_000).map { m -> JSONObject(mapOf("packetId" to m.packetId, "protocol" to m.protocol, "conversation" to m.conversation,
                "fromId" to m.fromId, "fromName" to m.fromName, "text" to m.text, "timeMs" to m.timeMs, "outgoing" to m.outgoing, "status" to m.status)) }))
            put("nodes", JSONArray(dao.nodesNow().map { n -> JSONObject(mapOf("key" to n.key, "protocol" to n.protocol, "id" to n.id, "shortName" to n.shortName, "longName" to n.longName,
                "lat" to n.lat, "lon" to n.lon, "lastHeardMs" to n.lastHeardMs, "favorite" to n.favorite)) }))
            put("channels", JSONArray(dao.channelsNow().map { c -> JSONObject(mapOf("id" to c.id, "protocol" to c.protocol, "slot" to c.slot, "name" to c.name, "key" to c.keyB64, "created" to c.createdMs)) }))
            put("geofences", JSONArray(dao.activeGeofences().map { g -> JSONObject(mapOf("name" to g.name, "kind" to g.kind, "points" to g.points, "radiusM" to g.radiusM, "nodeKey" to g.nodeKey)) }))
            put("displayName", app.prefs.displayName.value)
            put("region", app.prefs.region.value.code)
            put("notify", app.prefs.notifySettings.value.toJson())
            put("notifyLevels", app.prefs.notifyLevels.value)
            put("notifyTunes", app.prefs.notifyTunes.value)
        }.toString()
    }

    suspend fun import(app: HighbridgeApp, json: String) = withContext(Dispatchers.IO) {
        val o = JSONObject(json); val dao = app.db.dao()
        o.optJSONArray("channels")?.let { a -> for (i in 0 until a.length()) a.getJSONObject(i).let { c -> dao.upsertChannel(ChannelEntity(c.getString("id"), c.getString("protocol"), c.getInt("slot"), c.getString("name"), c.getString("key"), c.optLong("created"))) } }
        o.optJSONArray("nodes")?.let { a -> for (i in 0 until a.length()) a.getJSONObject(i).let { n -> dao.upsertNode(NodeEntity(n.getString("key"), n.getString("protocol"), n.getString("id"), n.getString("shortName"), n.getString("longName"),
            n.optDouble("lat").takeIf { !it.isNaN() }, n.optDouble("lon").takeIf { !it.isNaN() }, lastHeardMs = n.optLong("lastHeardMs"), favorite = n.optBoolean("favorite"))) } }
        o.optJSONArray("messages")?.let { a -> for (i in 0 until a.length()) a.getJSONObject(i).let { m ->
            if (dao.countPacket(m.getString("packetId"), m.getString("protocol")) == 0) dao.insertMessage(MessageEntity(packetId = m.getString("packetId"), protocol = m.getString("protocol"),
                conversation = m.getString("conversation"), fromId = m.getString("fromId"), fromName = m.getString("fromName"), text = m.getString("text"), timeMs = m.getLong("timeMs"),
                outgoing = m.getBoolean("outgoing"), status = m.optInt("status", 4), read = true))
        } }
        o.optJSONArray("geofences")?.let { a -> for (i in 0 until a.length()) a.getJSONObject(i).let { g -> dao.upsertGeofence(GeofenceEntity(name = g.getString("name"), kind = g.getString("kind"),
            points = g.getString("points"), radiusM = g.getDouble("radiusM"), nodeKey = g.optString("nodeKey").ifBlank { null }.takeIf { it != "null" })) } }
        o.optString("displayName").takeIf { it.isNotBlank() }?.let { app.prefs.setDisplayName(it) }
        org.highbridge.core.protocol.MeshtasticRegion.fromCode(o.optInt("region", 0))?.let { app.prefs.setRegion(it) }
        o.optString("notify").takeIf { it.isNotBlank() }?.let { app.prefs.setNotifySettings(org.highbridge.app.data.NotifySettings.fromJson(it)) }
        if (o.has("notifyLevels")) app.prefs.restoreNotifyLines(o.optString("notifyLevels"), o.optString("notifyTunes"))
    }
}

@Composable
fun LockScreen(onUnlocked: () -> Unit) {
    val app = HighbridgeApp.instance
    val scope = rememberCoroutineScope()
    var pin by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    val manager = remember {
        AppSecurityManager.parse(app.prefs.pinRecord.value)?.let {
            AppSecurityManager(it, AppSecurityManager.parse(app.prefs.duressRecord.value), failures = app.prefs.pinFailures.value,
                lockedUntilMs = app.prefs.pinLockedUntil.value, onState = { f, until -> app.prefs.setPinTries(f, until) })
        }
    }
    // A damaged PIN record must not lock the owner out of their own app.
    if (manager == null) { LaunchedEffect(Unit) { onUnlocked() }; return }
    Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)) {
        HeroLock()
        Text("Highbridge", style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.primary)
        OutlinedTextField(pin, { pin = it.filter(Char::isDigit).take(12) }, label = { Text("PIN") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
        Button(enabled = pin.length >= 4, onClick = {
            val entered = pin; pin = ""
            scope.launch {
                when (withContext(Dispatchers.Default) { manager.verify(entered) }) {
                    PinResult.UNLOCKED -> onUnlocked()
                    PinResult.DURESS_WIPE -> app.wipeEverything()
                    PinResult.LOCKED_OUT -> msg = "Too many tries. Wait a bit and try again."
                    PinResult.INVALID -> msg = "Wrong PIN"
                }
            }
        }) { Text(tr("Unlock")) }
        msg?.let { Text(it, color = StPaulMeshPalette.Danger, textAlign = TextAlign.Center) }
    }
}
