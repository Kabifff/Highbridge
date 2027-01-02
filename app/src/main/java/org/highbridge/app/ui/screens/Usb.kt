// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui.screens

import org.highbridge.app.ui.tr

import org.highbridge.app.ui.toast
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.highbridge.app.HighbridgeApp
import org.highbridge.app.LocalNav
import org.highbridge.app.flasher.BleDfu
import org.highbridge.app.flasher.FirmwareGuide
import org.highbridge.app.flasher.FirmwareZip
import org.highbridge.app.flasher.UpdateChecker
import org.highbridge.app.ui.HbCard
import org.highbridge.app.ui.HbHeader
import org.highbridge.app.ui.theme.StPaulMeshPalette
import org.highbridge.core.protocol.ProtocolType
import java.io.File

@Composable
fun UsbScreen() {
    val nav = LocalNav.current
    var tab by remember { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize().imePadding()) {
        HbHeader(tr("USB-C & flashing"), tr("Terminal, firmware flashers and Bluetooth DFU"), onBack = { nav.popBackStack() })
        TabRow(tab, containerColor = MaterialTheme.colorScheme.background) {
            listOf("Terminal", "Flash firmware", "Bluetooth DFU", "Back up").forEachIndexed { i, t -> Tab(tab == i, { tab = i }, text = { Text(t) }) }
        }
        when (tab) { 0 -> TerminalTab(); 1 -> FlashTab(); 2 -> DfuTab(); else -> BackupTab() }
    }
}

/** A monospace command line for every connected radio, with their debug logs mixed in. */
@Composable
private fun TerminalTab() {
    val app = HighbridgeApp.instance
    val scope = rememberCoroutineScope()
    val lines = remember { mutableStateListOf<String>() }
    var input by remember { mutableStateOf("") }
    val list = rememberLazyListState()
    LaunchedEffect(Unit) { app.radios.log.collect { (p, l) -> lines.add("[${p.shortTag}] $l"); if (lines.size > 1000) lines.removeRange(0, 200) } }
    LaunchedEffect(lines.size) { if (lines.isNotEmpty()) list.scrollToItem(lines.lastIndex) }

    suspend fun run(cmd: String) {
        lines.add("> $cmd")
        val parts = cmd.trim().split(Regex("\\s+"), limit = 3)
        val r = app.radios
        val out: String = when (parts.getOrNull(0)?.lowercase()) {
            "help" -> """commands:
  status                     radios and firmware
  mt|mc|rns send <text>      send on channel 0
  mt|mc|rns nodes            list heard nodes
  mt traceroute <!id>        Meshtastic traceroute
  mt reboot | mt dfu         reboot / enter bootloader
  mc cli <command>           run a command on the MeshCore radio itself
  mc advert                  send a MeshCore advert
  rns announce | rns status  Reticulum
  clear"""
            "status" -> r.radios.value.values.joinToString("\n") { "${it.protocol.shortTag}: ${it.deviceInfo.value ?: "?"} · me=${it.myNodeId.value}" }.ifBlank { "No radios connected" }
            "clear" -> { lines.clear(); "" }
            "mt", "mc", "rns" -> {
                val proto = when (parts[0].lowercase()) { "mt" -> ProtocolType.MESHTASTIC; "mc" -> ProtocolType.MESHCORE; else -> ProtocolType.RETICULUM }
                val radio = r.radio(proto) ?: return run { lines.add("${proto.shortTag} isn't connected") }
                when (parts.getOrNull(1)?.lowercase()) {
                    "send" -> radio.sendText(0, parts.getOrElse(2) { "" }, null).fold({ "sent $it" }, { "error: ${it.message}" })
                    "nodes" -> radio.discoveredNodes.value.joinToString("\n") { "${it.id}  ${it.longName}  hops=${it.hopsAway} snr=${it.snr}" }.ifBlank { "none yet" }
                    "traceroute" -> radio.requestTraceroute(parts.getOrElse(2) { "" }).fold({ "traceroute sent" }, { "error: ${it.message}" })
                    "reboot" -> r.meshtastic?.reboot()?.fold({ "rebooting" }, { "error: ${it.message}" }) ?: r.meshcore?.reboot()?.fold({ "rebooting" }, { "error: ${it.message}" }) ?: "?"
                    "dfu" -> r.meshtastic?.enterDfuMode()?.fold({ "entering bootloader" }, { "error: ${it.message}" }) ?: "Meshtastic only"
                    "cli" -> r.meshcore?.localCli(parts.getOrElse(2) { "" })?.fold({ it }, { "error: ${it.message}" }) ?: "MeshCore only"
                    "advert" -> r.meshcore?.advertise()?.fold({ "advert sent" }, { "error: ${it.message}" }) ?: "MeshCore only"
                    "announce" -> r.reticulum?.announce()?.fold({ "announced" }, { "error: ${it.message}" }) ?: "Reticulum only"
                    "status" -> r.reticulum?.deviceInfo?.value ?: "?"
                    else -> "unknown subcommand; type help"
                }
            }
            else -> "unknown command; type help"
        }
        if (out.isNotEmpty()) lines.addAll(out.lines())
    }

    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth().background(if (org.highbridge.app.ui.theme.LocalHbOled.current) androidx.compose.ui.graphics.Color.Black else StPaulMeshPalette.NightBg).padding(8.dp), state = list) {
            items(lines) { Text(it, color = if (it.startsWith(">")) StPaulMeshPalette.NightAmber else StPaulMeshPalette.NightFg, fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
        }
        Row(Modifier.padding(8.dp)) {
            OutlinedTextField(input, { input = it }, Modifier.weight(1f), placeholder = { Text(tr("type help")) }, singleLine = true, textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace))
            TextButton(onClick = { val c = input; input = ""; scope.launch { run(c) } }) { Text(tr("Run")) }
        }
    }
}

/**
 * Installs a firmware file over USB-C (or Bluetooth, for nRF52 packages): one downloaded in Firmware updates, or any
 * file on the phone. The install card works out what the file is, including the board files inside Meshtastic's zips.
 */
@Composable
private fun FlashTab() {
    val app = HighbridgeApp.instance
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var picked by remember { mutableStateOf<Pair<File, String?>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val radios by app.radios.radios.collectAsState()
    val info = (radios[ProtocolType.MESHTASTIC] ?: radios[ProtocolType.MESHCORE])?.deviceInfo?.collectAsState()?.value
    // Files from Firmware updates sit in a folder per project; the system file picker can't see that folder, so list them here.
    val downloaded = remember {
        firmwareDir(ctx).walkTopDown().filter { it.isFile && !it.name.endsWith(".part") && it.parentFile?.name != "packages" }.sortedByDescending { it.lastModified() }.take(6).toList()
    }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    val name = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                        ?: uri.lastPathSegment?.substringAfterLast('/') ?: "firmware.bin"
                    val dir = File(ctx.cacheDir, "picked-firmware").apply { mkdirs() }
                    File(dir, name.replace(Regex("[^A-Za-z0-9._-]"), "_")).also { out ->
                        ctx.contentResolver.openInputStream(uri)!!.use { i -> out.outputStream().use { o -> i.copyTo(o) } }
                    }
                }
            }.onSuccess { picked = it to null; error = null }.onFailure { error = tr("Couldn't read that file") }
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        HbCard(Modifier.padding(horizontal = 16.dp)) {
            Text(tr("1. Choose firmware"), fontWeight = FontWeight.Bold)
            Text(tr("Download it in Firmware updates, which installs it right there, or use a file you already have."), fontSize = 12.sp)
            OutlinedButton(onClick = { pick.launch(arrayOf("*/*")) }) { Text(tr("Pick a .bin, .uf2 or .zip file")) }
            if (downloaded.isNotEmpty()) {
                Text(tr("Downloaded in Firmware updates"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                downloaded.forEach { f ->
                    TextButton(onClick = { picked = f to f.parentFile?.name?.replace('_', ' ')?.takeIf { it in UpdateChecker.projects() } }) { Text(f.name, fontSize = 12.sp) }
                }
            }
            error?.let { Text(it, color = StPaulMeshPalette.Danger, fontSize = 12.sp) }
        }
        picked?.let { (f, project) -> FirmwareInstallCard(f, project, info, UpdateChecker.boardHint(info), onClose = { picked = null }) }
    }
}

@Composable
private fun BackupTab() {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        HbCard { Text(tr("Back up, restore and erase"), fontWeight = FontWeight.Bold); org.highbridge.app.ui.RadioBackupCard(rememberPhoneCable()) }
    }
}

@SuppressLint("MissingPermission")
@Composable
private fun DfuTab() {
    val ctx = LocalContext.current
    var address by remember { mutableStateOf("") }
    var zip by remember { mutableStateOf<Uri?>(null) }
    val bonded = remember { runCatching { ctx.getSystemService(BluetoothManager::class.java).adapter.bondedDevices.toList() }.getOrDefault(emptyList()) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { zip = it }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Update nRF52 radios (RAK4631, T-Echo, T114) over Bluetooth with the firmware's \"ota.zip\". On Meshtastic, run \"mt dfu\" in the Terminal first.", style = MaterialTheme.typography.bodyMedium)
        OutlinedTextField(address, { address = it.uppercase() }, Modifier.fillMaxWidth(), label = { Text(tr("Bluetooth address")) }, singleLine = true)
        bonded.forEach { d -> TextButton(onClick = { address = d.address }) { Text("${d.name ?: "Device"} · ${d.address}") } }
        OutlinedButton(onClick = { pick.launch(arrayOf("application/zip", "application/octet-stream")) }) { Text(zip?.lastPathSegment ?: "Pick firmware .zip") }
        Button(enabled = address.length == 17 && zip != null, onClick = {
            BleDfu.start(ctx, address, null, zip!!)
            ctx.toast(tr("Update started; progress is in the notification"), long = true)
        }) { Text(tr("Start Bluetooth update")) }
    }
}

/**
 * Checks GitHub Releases, explains what each project and file is for, and installs the downloaded file right here,
 * so there's no need to go to USB-C & flashing afterwards.
 */
@Composable
fun UpdatesScreen() {
    val app = HighbridgeApp.instance
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var project by remember { mutableStateOf("Meshtastic") }
    var sources by remember { mutableStateOf(UpdateChecker.projects()) }
    var stale by remember { mutableStateOf(false) }
    var nightly by remember(project) { mutableStateOf(false) }
    var includePre by remember { mutableStateOf(false) }
    var releases by remember { mutableStateOf<List<UpdateChecker.Release>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var dl by remember { mutableFloatStateOf(0f) }
    var downloading by remember { mutableStateOf<String?>(null) }
    var openRelease by remember { mutableStateOf<Long?>(null) }
    var files by remember { mutableStateOf<List<UpdateChecker.Asset>?>(null) }
    var ready by remember { mutableStateOf<Pair<File, String>?>(null) }
    var tipsOpen by rememberSaveable { mutableStateOf(true) }
    val radios by app.radios.radios.collectAsState()
    // The radio running this project, for "newer than yours"; otherwise any mesh radio, for its board name.
    val own = when (UpdateChecker.kind(project)) { "Meshtastic" -> radios[ProtocolType.MESHTASTIC]; "MeshCore" -> radios[ProtocolType.MESHCORE]; "RNode" -> radios[ProtocolType.RETICULUM]; else -> null }
    val ownInfo = own?.deviceInfo?.collectAsState()?.value
    val installed = (own ?: radios[ProtocolType.MESHTASTIC] ?: radios[ProtocolType.MESHCORE])?.deviceInfo?.collectAsState()?.value
    var filter by remember(project, installed) { mutableStateOf(UpdateChecker.boardHint(installed)) }
    LaunchedEffect(project, includePre, nightly) {
        error = null; releases = emptyList(); openRelease = null; files = null; loading = true
        runCatching { if (nightly) UpdateChecker.nightly() else UpdateChecker.releases(project, includePre) }.onSuccess { releases = it; stale = !nightly && UpdateChecker.fromCache }.onFailure { error = it.message ?: "No connection" }
        loading = false
    }
    // Bring the install card into view as soon as a download finishes.
    LaunchedEffect(ready) { if (ready != null) listState.animateScrollToItem(2) }
    fun openUrl(u: String) = ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(u)))
    fun download(a: UpdateChecker.Asset, proj: String) {
        if (downloading != null) return
        downloading = a.url; dl = 0f
        scope.launch {
            runCatching { UpdateChecker.download(a, File(firmwareDir(ctx), proj.replace(' ', '_'))) { dl = it } }
                .onSuccess { ready = it to proj }
                .onFailure { ctx.toast(tr("Download failed: %s").format(it.message ?: ""), long = true) }
            downloading = null; dl = 0f
        }
    }
    LazyColumn(Modifier.fillMaxSize(), state = listState) {
        item { HbHeader(tr("Firmware updates"), tr("From each project's GitHub releases"), onBack = { nav.popBackStack() }) }
        item {
            installed?.let { info ->
                HbCard(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text("Your radio · $info", fontWeight = FontWeight.Bold)
                    if (!loading && !stale && ready == null) (releases.firstOrNull { it.id == openRelease } ?: releases.firstOrNull())?.let { release ->
                            UpdateChecker.buildStatus(info, release)?.let { Text(it) }
                        }
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) { sources.forEach { p -> FilterChip(project == p, { project = p }, { Text(p) }) }
                org.highbridge.app.ui.FirmwareSources({ app.prefs.setCheckup("fw-sources", it) }) { sources = UpdateChecker.projects(); if (project !in sources) project = "MeshCore" } }
            HbCard(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(FirmwareGuide.about(project), fontSize = 13.sp)
                Row(Modifier.fillMaxWidth().clickable { tipsOpen = !tipsOpen }, verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("Which file do I need?"), Modifier.weight(1f), fontWeight = FontWeight.Bold)
                    Icon(if (tipsOpen) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, if (tipsOpen) tr("Hide tips") else tr("Show tips"))
                }
                if (tipsOpen) FirmwareGuide.tips(project).forEach { Text("• $it", fontSize = 13.sp) }
            }
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Include alpha / pre-releases"), Modifier.weight(1f)); Switch(includePre, { includePre = it }, enabled = !nightly)
            }
            if (project == "Meshtastic") {
                Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Nightly firmware", Modifier.weight(1f))
                    Switch(nightly, { nightly = it }, enabled = downloading == null)
                }
                if (nightly) Text("Untested development build. No published checksum. Back up your settings before installation.",
                    Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.error)
            }
            OutlinedTextField(filter, { filter = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), singleLine = true,
                label = { Text(tr("Board (filters the file list)")) }, placeholder = { Text(tr("e.g. heltec-v3, rak4631, t-echo")) })
            UpdateChecker.replaceWarning(project, installed)?.let { Text(tr(it), Modifier.padding(16.dp, 4.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.tertiary) }
            UpdateChecker.WEB_FLASHERS[project]?.let { url -> TextButton(onClick = { openUrl(url) }, Modifier.padding(horizontal = 8.dp)) { Text("Open the $project web flasher") } }
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
            error?.let { Text("Couldn't check: $it", Modifier.padding(16.dp), color = StPaulMeshPalette.Danger) }
            if (stale && releases.isNotEmpty()) Text(tr("No connection to GitHub, so this is the list saved last time."), Modifier.padding(16.dp, 4.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.tertiary)
            if (!loading && error == null && releases.isEmpty())
                Text(if (includePre) "No releases found." else "No stable releases in the latest 40. Turn on pre-releases to see newer builds.", Modifier.padding(16.dp))
        }
        ready?.let { (f, p) -> item(key = "install") { FirmwareInstallCard(f, p, installed, filter, onClose = { ready = null }) } }
        items(releases, key = { it.id }) { r ->
            Column(Modifier.padding(16.dp, 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${r.tag}${if (r.prerelease) " · pre-release" else ""}", fontWeight = FontWeight.Bold)
                        Text(listOfNotNull(r.publishedAt.take(10).ifBlank { null }, if (UpdateChecker.isUpdateFor(project, r.tag, ownInfo)) "newer than yours" else null).joinToString(" · "),
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = {
                        if (openRelease == r.id) { openRelease = null; files = null } else {
                            openRelease = r.id; files = null
                            val proj = project
                            scope.launch {
                                runCatching { if (r.id == -1L) r.assets else UpdateChecker.allAssets(proj, r.id) }
                                    .onSuccess { all -> if (openRelease == r.id) files = all.filter { FirmwareGuide.installable(proj, it.name) } }
                                    .onFailure { e -> if (openRelease == r.id) { files = emptyList(); ctx.toast(e.message, long = true) } }
                            }
                        }
                    }) { Text(if (openRelease == r.id) "Hide files" else "Show files") }
                }
                if (openRelease == r.id) {
                    val list = files
                    when {
                        list == null -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp))
                        list.isEmpty() -> Column {
                            Text(tr("No firmware files are attached to this release. Use the web flasher instead."), fontSize = 13.sp)
                            UpdateChecker.WEB_FLASHERS[project]?.let { url -> TextButton(onClick = { openUrl(url) }) { Text(tr("Open web flasher")) } }
                        }
                        else -> {
                            val matching = list.filter { FirmwareZip.matches(it.name, filter) }
                            // Meshtastic names its zips by chip, not board, so show them all if the board name matches none.
                            val byChip = matching.isEmpty() && project == "Meshtastic"
                            val shown = (if (byChip) list else matching).sortedByDescending { FirmwareGuide.isBestMatch(project, it.name, installed) }
                            Text(when {
                                byChip -> tr("Meshtastic names these zips by chip, not board, so here is every one.")
                                filter.isNotBlank() -> tr("%1\$d of %2\$d files match \"%3\$s\"").format(shown.size, list.size, filter)
                                else -> tr("%d files").format(list.size)
                            }, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (shown.isEmpty()) TextButton(onClick = { filter = "" }) { Text(tr("Clear the board filter")) }
                            Text(tr("Tap a file to download it. Ways to install it appear above the list."), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            shown.take(60).forEach { a ->
                                Row(Modifier.fillMaxWidth().clickable(enabled = downloading == null) { download(a, project) }.padding(vertical = 6.dp), verticalAlignment = Alignment.Top) {
                                    Icon(Icons.Filled.Download, tr("Download"), Modifier.padding(top = 2.dp).size(20.dp), tint = MaterialTheme.colorScheme.primary)
                                    Column(Modifier.weight(1f).padding(start = 10.dp)) {
                                        Text(a.name, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                        FirmwareFileHelp(FirmwareGuide.describe(project, a.name), FirmwareGuide.isBestMatch(project, a.name, installed),
                                            if (a.sizeBytes > 0) "%.1f MB".format(a.sizeBytes / 1_048_576.0) else "Nightly · untested")
                                        if (downloading == a.url) LinearProgressIndicator(progress = { dl }, Modifier.fillMaxWidth().padding(top = 4.dp))
                                    }
                                }
                            }
                            if (shown.size > 60) Text(tr("Type more of your board's name to narrow the list."), fontSize = 12.sp)
                        }
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        }
    }
}
