// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.highbridge.app.flasher.EspRomFlasher
import org.highbridge.app.flasher.FirmwareGuide
import org.highbridge.app.flasher.FirmwareZip
import org.highbridge.app.flasher.Uf2
import org.highbridge.app.flasher.UpdateChecker
import org.highbridge.app.ui.tr
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.protocol.meshtastic.MeshtasticRadio
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

private const val BOOTLOADER = FirmwareGuide.BOOTLOADER
private val PROJECTS = listOf("Meshtastic", "MeshCore", BOOTLOADER)

/** What a file is for, from the shared firmware guide (already translated, so RawText). */
@Composable
private fun FileHelp(info: FirmwareGuide.FileInfo?, bestMatch: Boolean = false) {
    info?.let {
        RawText(it.kind, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.primary)
        RawText(it.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (bestMatch) RawText("★ " + tr("Best match for your radio"), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.tertiary)
}

private fun parseOffset(s: String): Int? = s.trim().lowercase().removePrefix("0x").takeIf { it.isNotEmpty() }?.toIntOrNull(16)

@Composable
fun FirmwareScreen(hub: Hub) {
    val radios by hub.radios.collectAsState()
    val scope = rememberCoroutineScope()
    val log = remember { mutableStateListOf<String>() }
    var busy by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf(0f) }
    fun say(line: String) { scope.launch { log.add(line) } }
    fun task(title: String, block: suspend () -> Unit) {
        if (busy != null) return
        busy = title; progress = 0f
        scope.launch {
            runCatching { block() }.onFailure { say("Error: ${it.message ?: it.toString()}") }
            busy = null
        }
    }

    // 1. Where the firmware comes from
    var project by remember { mutableStateOf("Meshtastic") }
    var sources by remember { mutableStateOf(UpdateChecker.customSources) }
    var stale by remember { mutableStateOf(false) }
    var nightly by remember(project) { mutableStateOf(false) }
    var includePre by remember { mutableStateOf(false) }
    var releases by remember { mutableStateOf<List<UpdateChecker.Release>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var checkError by remember { mutableStateOf<String?>(null) }
    var openRelease by remember { mutableStateOf<Long?>(null) }
    var files by remember { mutableStateOf<List<UpdateChecker.Asset>?>(null) }
    var dl by remember { mutableStateOf(0f) }
    var tipsOpen by remember { mutableStateOf(true) }
    val proto = when (UpdateChecker.kind(project)) { "Meshtastic" -> ProtocolType.MESHTASTIC; "MeshCore" -> ProtocolType.MESHCORE; else -> null }
    val infoRadio = proto?.let { radios[it] } ?: radios[ProtocolType.MESHTASTIC] ?: radios[ProtocolType.MESHCORE]
    val installed = infoRadio?.deviceInfo?.collectAsState()?.value
    var filter by remember(project, installed) { mutableStateOf(UpdateChecker.boardHint(installed)) }

    // 2. The file to install
    var source by remember { mutableStateOf<File?>(null) }
    var entries by remember { mutableStateOf<List<String>>(emptyList()) }
    var image by remember { mutableStateOf<FirmwareImage?>(null) }
    var dfu by remember { mutableStateOf<WirelessUpdate.DfuPackage?>(null) }
    var dfuFile by remember { mutableStateOf<File?>(null) }
    var offset by remember { mutableStateOf("0x10000") }

    // 3. The radio
    var ports by remember { mutableStateOf(SerialPorts.list()) }
    var port by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            val now = withContext(Dispatchers.IO) { SerialPorts.list() }
            if (now != ports) ports = now
            if (port == null || ports.none { it.name == port }) port = ports.firstOrNull { hub.radioOnPort(it.name) != null }?.name ?: ports.firstOrNull()?.name
            delay(2_000)
        }
    }

    val cable = remember { DesktopCable(hub) { port } }

    LaunchedEffect(project, includePre, nightly) {
        checkError = null; releases = emptyList(); openRelease = null; files = null; loading = true
        runCatching { if (nightly) UpdateChecker.nightly() else UpdateChecker.releases(project, includePre) }.onSuccess { releases = it; stale = !nightly && UpdateChecker.fromCache }.onFailure { checkError = it.message ?: "No connection" }
        loading = false
    }

    fun useImage(img: FirmwareImage) {
        image = img
        offset = "0x%x".format(EspRomFlasher.offsetFor(img.name))
        say("Ready: ${img.name} (${img.bytes.size / 1024} KB)")
    }
    fun useFile(f: File) {
        source = f; image = null; entries = emptyList(); dfu = null
        if (f.name.endsWith(".zip", true) && WirelessUpdate.isDfuPackage(f)) {
            runCatching { WirelessUpdate.readDfuPackage(f) }
                .onSuccess { dfu = it; dfuFile = f; say("${f.name} is a Bluetooth update package for nRF52 radios (${it.image.size / 1024} KB). Install it below.") }
                .onFailure { say("Error: ${it.message}") }
        } else if (f.name.endsWith(".zip", true)) {
            runCatching { FirmwareFiles.zipEntries(f) }
                .onSuccess { entries = it; if (it.isEmpty()) say("${f.name} has no firmware files inside.") else say("Opened ${f.name}. Pick your board's file below.") }
                .onFailure { say("Error: ${it.message}") }
        } else runCatching { FirmwareImage(f.name, FirmwareZip.readImage(f)) }.onSuccess { useImage(it) }.onFailure { say("Couldn't read ${f.name}: ${it.message}") }
    }

    Column(Modifier.fillMaxSize()) {
        ScreenTitle("Firmware", "Update Meshtastic, MeshCore and the nRF52 bootloader over USB.")
        ScrollPage {
            // ---------- Connected radios ----------
            val mesh = listOf(ProtocolType.MESHTASTIC, ProtocolType.MESHCORE).mapNotNull { p -> radios[p]?.let { p to it } }
            if (mesh.isNotEmpty()) SectionCard("Your radios") {
                mesh.forEach { (p, r) ->
                    val info by r.deviceInfo.collectAsState()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ProtocolTag(p); Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(info ?: Hub.label(p), fontWeight = FontWeight.Medium)
                            ports.firstOrNull { hub.radioOnPort(it.name) == p }?.let {
                                Text("On ${it.name}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (r is MeshtasticRadio) TextButton(enabled = busy == null, onClick = {
                            task("Restarting into the bootloader") {
                                r.enterDfuMode().getOrThrow()
                                say("Asked the radio to restart into its bootloader. nRF52 radios show up as a new drive; then press \"The drive is already showing\" below.")
                                delay(1_500); hub.disconnect(p)
                            }
                        }) { Text("Restart into bootloader") }
                    }
                }
                Text("\"Restart into bootloader\" is for nRF52 radios (RAK4631, T-Echo, Heltec T114) and works over Bluetooth too. ESP32 radios don't need it.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            // ---------- 1. Get firmware ----------
            SectionCard("1. Get firmware", "Straight from each project's releases on GitHub, or a file you already have.") {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Picker("Project", (PROJECTS + sources).map { it to it }, project) { project = it }
                    org.highbridge.app.ui.FirmwareSources({ hub.saveCheckup("fw-sources", it) }) { sources = UpdateChecker.customSources; if ('/' in project && project !in sources) project = "MeshCore" }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(includePre, { includePre = it }, enabled = !nightly); Spacer(Modifier.width(6.dp)); Text("Include alpha and beta builds")
                    }
                    Spacer(Modifier.weight(1f))
                    OutlinedButton(onClick = {
                        val d = FileDialog(null as Frame?, "Choose firmware", FileDialog.LOAD).apply { file = "*.bin;*.uf2;*.zip"; isVisible = true }
                        if (d.file != null) useFile(File(d.directory, d.file))
                    }) { Icon(Icons.Default.FolderOpen, null); Spacer(Modifier.width(6.dp)); Text("Use a file on this computer") }
                }
                if (project == "Meshtastic") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(nightly, { nightly = it }, enabled = busy == null)
                        Spacer(Modifier.width(6.dp))
                        Text("Nightly firmware")
                    }
                    if (nightly) Text("Untested development build. No published checksum. Back up settings first.", color = MaterialTheme.colorScheme.error)
                }
                installed?.let { info ->
                    Text("Your radio · $info", style = MaterialTheme.typography.bodySmall)
                    if (!loading && !stale && busy == null) (releases.firstOrNull { it.id == openRelease } ?: releases.firstOrNull())?.let { release ->
                        UpdateChecker.buildStatus(info, release)?.let { Text(it) }
                    }
                }
                OutlinedTextField(filter, { filter = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Your board (narrows the file lists)") }, placeholder = { Text("e.g. heltec-v3, heltec_v4, rak4631, t-echo, t114") })
                RawText(FirmwareGuide.about(project), style = MaterialTheme.typography.bodySmall)
                Row(Modifier.clickable { tipsOpen = !tipsOpen }, verticalAlignment = Alignment.CenterVertically) {
                    Text("Which file do I need?", fontWeight = FontWeight.SemiBold)
                    Icon(if (tipsOpen) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
                }
                if (tipsOpen) FirmwareGuide.tips(project).forEach { RawText("• $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                UpdateChecker.replaceWarning(project, installed)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary) }
                UpdateChecker.WEB_FLASHERS[project]?.let { LinkText("Or use the $project web flasher in your browser", it) }
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                checkError?.let { Text("Couldn't check GitHub: $it", color = MaterialTheme.colorScheme.error) }
                if (stale && releases.isNotEmpty()) Text("No connection to GitHub, so this is the list saved last time.", color = MaterialTheme.colorScheme.tertiary)
                if (!loading && checkError == null && releases.isEmpty())
                    Text(if (includePre) "No releases found." else "No stable releases in the latest 40. Turn on alpha and beta builds to see newer ones.")
                if (dl > 0f && dl < 1f) LinearProgressIndicator(progress = { dl }, Modifier.fillMaxWidth())
                releases.forEach { r ->
                    HorizontalDivider()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(r.tag + if (r.prerelease) " · pre-release" else "", fontWeight = FontWeight.SemiBold)
                            val newer = proto != null && radios[proto] != null && UpdateChecker.isUpdateFor(project, r.tag, installed)
                            Text(listOfNotNull(r.publishedAt.take(10).ifBlank { null }, if (newer) "newer than yours" else null).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(onClick = {
                            if (openRelease == r.id) { openRelease = null; files = null } else {
                                openRelease = r.id; files = null
                                val proj = project
                                scope.launch {
                                    runCatching { if (r.id == -1L) r.assets else UpdateChecker.allAssets(proj, r.id) }
                                        .onSuccess { all -> if (openRelease == r.id) files = all.filter { FirmwareGuide.installable(proj, it.name) } }
                                        .onFailure { e -> if (openRelease == r.id) { files = emptyList(); say("Error: ${e.message}") } }
                                }
                            }
                        }) { Text(if (openRelease == r.id) "Hide files" else "Show files") }
                    }
                    if (openRelease == r.id) {
                        val list = files
                        when {
                            list == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                            list.isEmpty() -> Text("No files here that Highbridge can install. Try the web flasher.", style = MaterialTheme.typography.bodySmall)
                            else -> {
                                val matching = list.filter { FirmwareFiles.matches(it.name, filter) }
                                // Meshtastic's zips are named by chip, not board, so show them all if the board name matches none.
                                val shown = (if (matching.isEmpty() && project == "Meshtastic") list else matching)
                                    .sortedByDescending { FirmwareGuide.isBestMatch(project, it.name, installed) }
                                Text("${shown.size} of ${list.size} files" + if (filter.isNotBlank() && shown.size == matching.size && matching.isNotEmpty()) " match \"$filter\"" else "",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (shown.isEmpty()) TextButton(onClick = { filter = "" }) { Text("Clear the board name") }
                                shown.take(60).forEach { a ->
                                    Row(Modifier.fillMaxWidth().clickable(enabled = busy == null && (dl == 0f || dl >= 1f)) {
                                        val proj = project
                                        scope.launch {
                                            dl = 0.001f
                                            runCatching { UpdateChecker.download(a, File(FirmwareFiles.dir(hub.store), proj.replace(' ', '_'))) { dl = it } }
                                                // Fold the list away so the next step sits right below.
                                                .onSuccess { say("Downloaded ${it.name}"); useFile(it); openRelease = null; files = null }
                                                .onFailure { say("Download failed: ${it.message}") }
                                            dl = 0f
                                        }
                                    }.padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
                                        Icon(Icons.Default.Download, null, Modifier.padding(top = 2.dp).size(18.dp), tint = MaterialTheme.colorScheme.primary)
                                        Spacer(Modifier.width(8.dp))
                                        Column(Modifier.weight(1f)) {
                                            RawText(a.name, fontSize = 13.sp)
                                            FileHelp(FirmwareGuide.describe(project, a.name), FirmwareGuide.isBestMatch(project, a.name, installed))
                                        }
                                        Text(if (a.sizeBytes > 0) "%.1f MB".format(a.sizeBytes / 1_048_576.0) else "Nightly · untested", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                if (shown.size > 60) Text("Type more of your board's name to narrow the list.", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }

            // ---------- 2. Pick the file for your board (zips) ----------
            val src = source
            if (src != null && entries.isNotEmpty()) SectionCard("2. Pick your board's file", "Inside ${src.name}") {
                val proj = FirmwareGuide.guessProject(src.name) ?: project
                val shown = entries.filter { FirmwareFiles.matches(it.substringAfterLast('/'), filter) }
                    .sortedByDescending { FirmwareGuide.isBestMatch(proj, it, installed) }
                Text("${shown.size} of ${entries.size} files" + if (filter.isNotBlank()) " match \"$filter\" (change the board name above)" else "",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("A .factory.bin is a full install. The plain .bin updates the firmware and keeps your settings. An -ota.zip updates an nRF52 radio over Bluetooth.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                shown.take(80).forEach { e ->
                    val name = e.substringAfterLast('/')
                    Row(Modifier.fillMaxWidth().clickable(enabled = busy == null) {
                        if (e.endsWith(".zip", true)) runCatching { FirmwareFiles.extractEntry(src, e, File(FirmwareFiles.dir(hub.store), "packages")) }
                            .onSuccess { f -> val keep = entries; val from = src; useFile(f); source = from; entries = keep }.onFailure { say("Error: ${it.message}") }
                        else runCatching { FirmwareFiles.readEntry(src, e) }.onSuccess { useImage(it); dfu = null }.onFailure { say("Error: ${it.message}") }
                    }, verticalAlignment = Alignment.Top) {
                        RadioButton(image?.name == name || dfu?.name == name, null)
                        Spacer(Modifier.width(6.dp))
                        Column(Modifier.weight(1f).padding(top = 2.dp)) {
                            RawText(name, fontSize = 13.sp)
                            FileHelp(FirmwareGuide.describe(proj, name), FirmwareGuide.isBestMatch(proj, name, installed))
                        }
                    }
                }
                if (shown.isEmpty()) TextButton(onClick = { filter = "" }) { Text("Show every board") }
            }

            // ---------- 3. Install ----------
            SectionCard(if (src != null && entries.isNotEmpty()) "3. Install" else "2. Install") {
                val img = image
                if (img != null || dfu != null) {
                    org.highbridge.app.ui.InstallChecklist(src, img?.name ?: dfuFile?.name, busy, progress)
                }
                if (img == null) Text(if (dfu != null) "This file is a Bluetooth update package: send it with \"Update without a cable\" below. To update over USB, choose the board's .uf2 file instead."
                    else "Choose a firmware file above first.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                else {
                    Text(img.name, fontWeight = FontWeight.SemiBold)
                    if (img.isUf2) {
                        runCatching { Uf2.validate(img.bytes) }.fold(
                            { Text("UF2 for ${Uf2.familyName(it.familyId)} · ${it.bytes / 1024} KB", style = MaterialTheme.typography.bodySmall) },
                            { Text(it.message ?: "Not a valid UF2 file", color = MaterialTheme.colorScheme.error) })
                    } else {
                        Text("ESP32 image · ${img.bytes.size / 1024} KB", style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(offset, { offset = it }, Modifier.width(320.dp), singleLine = true, isError = parseOffset(offset) == null,
                            label = { Text("Where it goes in flash") },
                            supportingText = { Text("0x0 for full installs (factory or merged), 0x10000 for updates") })
                    }
                    if (img.name.startsWith("update-", true) || project == BOOTLOADER && img.isUf2)
                        Text("Keep the radio plugged in until it restarts on its own. If it doesn't start normally afterwards, install Meshtastic or MeshCore again (for MeshCore, erase the flash first with MeshCore's web flasher).",
                            color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.bodySmall)
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (ports.isEmpty()) Text("No USB radio found. Plug it in with a data cable.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else Picker("USB port", ports.map { c -> c.name to (c.label + (hub.radioOnPort(c.name)?.let { " · ${Hub.label(it)} connected" } ?: "")) }, port ?: "") { port = it }
                }

                val p = port
                val portInfo = ports.firstOrNull { it.name == p }
                if (img != null && !img.isUf2) {
                    Button(enabled = busy == null && p != null && parseOffset(offset) != null, onClick = {
                        val off = parseOffset(offset)!!
                        val wantChip = FirmwareGuide.espChipFor(src?.name ?: img.name)
                        task("Installing ${img.name}") {
                            hub.releasePort(p!!)?.let { say("Disconnected the $it radio from $p") }
                            say("Restarting the radio into its ESP32 bootloader…")
                            withContext(Dispatchers.IO) {
                                val sp = JscEspPort.open(p)
                                try {
                                    val f = EspRomFlasher(JscEspPort(sp), portInfo?.vid == 0x303A) { say(it) }
                                    val chip = f.connect()
                                    if (wantChip != null && chip != wantChip && !chip.startsWith("ESP32 family"))
                                        error("This file is for $wantChip but the radio is an $chip. Nothing was written. Pick the zip for $chip.")
                                    f.speedUp()
                                    f.flash(img.bytes, off) { progress = it }
                                } finally { runCatching { sp.closePort() } }
                            }
                            say("Done! The radio is restarting. Connect it again on the Radios screen.")
                        }
                    }) { Icon(Icons.Default.SystemUpdateAlt, null); Spacer(Modifier.width(6.dp)); Text("Install") }
                    Text("If it can't reach the bootloader, hold the radio's BOOT button (PRG on Heltec) while you plug it in, then press Install.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (img != null && img.isUf2) {
                    suspend fun copyTo(drive: File) {
                        say("Copying to ${Uf2Drive.describe(drive)}…")
                        val restarted = Uf2Drive.copy(drive, img) { progress = it }
                        say(if (restarted) "Done! The radio restarted with ${img.name}. Connect it again on the Radios screen."
                            else "Copied, but the drive is still showing. If the radio doesn't restart within a minute, unplug it and plug it back in.")
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(enabled = busy == null && p != null && runCatching { Uf2.validate(img.bytes) }.isSuccess, onClick = {
                            task("Installing ${img.name}") {
                                val before = withContext(Dispatchers.IO) { Uf2Drive.drives().map { it.path }.toSet() }
                                hub.releasePort(p!!)?.let { say("Disconnected the $it radio from $p") }
                                say("Restarting the radio into its bootloader…")
                                Uf2Drive.touch1200(p)
                                val drive = Uf2Drive.waitForDrive(before)
                                    ?: error("No bootloader drive showed up. Double-press the radio's reset button quickly; when a new drive appears in File Explorer, press \"The drive is already showing\".")
                                copyTo(drive)
                            }
                        }) { Icon(Icons.Default.SystemUpdateAlt, null); Spacer(Modifier.width(6.dp)); Text("Restart into bootloader and install") }
                        OutlinedButton(enabled = busy == null && runCatching { Uf2.validate(img.bytes) }.isSuccess, onClick = {
                            task("Installing ${img.name}") {
                                val drives = withContext(Dispatchers.IO) { Uf2Drive.drives() }
                                val drive = when (drives.size) {
                                    0 -> error("No bootloader drive is showing. Double-press the radio's reset button quickly and wait for a new drive to appear in File Explorer.")
                                    1 -> drives.first()
                                    else -> error("More than one bootloader drive is showing (${drives.joinToString { it.path.trimEnd('\\') }}). Unplug the radios you aren't updating.")
                                }
                                copyTo(drive)
                            }
                        }) { Text("The drive is already showing") }
                    }
                }
                source?.takeIf { dfu != null && it.name.endsWith(".zip", true) }?.let { org.highbridge.app.ui.Nrf52CableInstall(cable, dfuFile ?: it, busy == null) }
                busy?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall)
                    if (progress > 0f) LinearProgressIndicator(progress = { progress }, Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                if (log.isNotEmpty()) SelectionContainer {
                    Column { log.takeLast(30).forEach { Text(it, fontFamily = FontFamily.Monospace, fontSize = 12.sp) } }
                }
            }

            SectionCard("Back up, restore and erase") { org.highbridge.app.ui.RadioBackupCard(cable) }

            val espImage = image?.takeIf { !it.isUf2 && runCatching { org.highbridge.app.flasher.Esp32OtaCore.checkImage(it.name, it.bytes) }.isSuccess }
            if (espImage != null || dfu != null) WirelessCard(hub, espImage, dfu, busy, ::task, ::say) { progress = it }
        }
    }
}


/** ESP32 updates over Wi-Fi or Bluetooth (Meshtastic's OTA loader) and nRF52 updates over Bluetooth (Nordic DFU). */
@Composable
private fun WirelessCard(hub: Hub, esp: FirmwareImage?, dfu: WirelessUpdate.DfuPackage?, busy: String?,
                         task: (String, suspend () -> Unit) -> Unit, say: (String) -> Unit, setProgress: (Float) -> Unit) {
    val radios by hub.radios.collectAsState()
    val mt = radios[ProtocolType.MESHTASTIC] as? MeshtasticRadio
    val mc = radios[ProtocolType.MESHCORE] as? org.highbridge.protocol.meshcore.MeshCoreRadio
    SectionCard("Update without a cable", "Experimental. If an update over the air fails, the radio keeps its old firmware or waits in its updater; you can always finish over USB.") {
        if (!BleHelper.isSupported) Text("Bluetooth updates need Windows or macOS.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (Install.isMacOS) Text("Mac Bluetooth firmware updates are experimental and not hardware-tested. Prefer USB for important radios; only update a spare radio with the correct firmware.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (esp != null) {
            Text("ESP32: ${esp.name}", fontWeight = FontWeight.SemiBold)
            Text("For Meshtastic 2.7.18 or newer installed with the web flasher (it includes the OTA loader). Connect the radio in Highbridge first.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            var host by remember { mutableStateOf((hub.linkOf(ProtocolType.MESHTASTIC) as? LinkSpec.Tcp)?.host ?: "") }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(host, { host = it.trim() }, Modifier.width(220.dp), singleLine = true, label = { Text("Radio's IP address") })
                Button(enabled = busy == null && mt != null && host.isNotBlank(), onClick = {
                    task("Updating over Wi-Fi") {
                        val radio = mt ?: error("Connect the Meshtastic radio first")
                        say("Asking the radio to restart into its updater…")
                        radio.rebootToOta(true, org.highbridge.app.flasher.Esp32OtaCore.sha256(esp.bytes)).getOrThrow()
                        hub.disconnect(ProtocolType.MESHTASTIC)
                        org.highbridge.app.flasher.Esp32OtaCore.updateWifi(host, esp.bytes, say, setProgress).getOrThrow()
                    }
                }) { Text("Update over Wi-Fi") }
                OutlinedButton(enabled = busy == null && mt != null && BleHelper.isSupported && BleHelper.helperExe() != null, onClick = {
                    task("Updating over Bluetooth") {
                        val radio = mt ?: error("Connect the Meshtastic radio first")
                        val known = (hub.linkOf(ProtocolType.MESHTASTIC) as? LinkSpec.Ble)?.id
                        say("Asking the radio to restart into its updater…")
                        radio.rebootToOta(false, org.highbridge.app.flasher.Esp32OtaCore.sha256(esp.bytes)).getOrThrow()
                        hub.disconnect(ProtocolType.MESHTASTIC)
                        delay(8_000)
                        say("Looking for the updater over Bluetooth…")
                        val candidates = WirelessUpdate.scan(12) { WirelessUpdate.looksLikeEspOta(it) || it.id == known }
                        val found = if (Install.isMacOS) {
                            val loaders = candidates.filter { WirelessUpdate.looksLikeEspOta(it) }
                            loaders.firstOrNull { it.id == known } ?: loaders.singleOrNull()
                                ?: error("Could not uniquely identify the OTA loader. Disconnect other updaters or use Wi-Fi or USB.")
                        } else candidates.firstOrNull { WirelessUpdate.looksLikeEspOta(it) || it.id == known }
                            ?: error("The updater did not show up over Bluetooth. Try Wi-Fi or USB.")
                        WirelessUpdate.esp32Ble(found.id, esp.bytes, say, setProgress)
                    }
                }) { Text("Update over Bluetooth") }
            }
        }
        if (dfu != null) {
            Text("nRF52: ${dfu.name}", fontWeight = FontWeight.SemiBold)
            Text("1. Put the radio in Bluetooth update mode. It then shows up as AdaDFU.", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (mt != null) OutlinedButton(enabled = busy == null, onClick = { task("Restarting into the bootloader") {
                    mt.enterDfuMode().getOrThrow(); delay(1_000); hub.disconnect(ProtocolType.MESHTASTIC)
                    say("Asked the Meshtastic radio to restart into its bootloader. If it's plugged into USB it may show up as a drive instead; unplug it to use Bluetooth.")
                } }) { Text("Restart the Meshtastic radio") }
                if (mc != null) OutlinedButton(enabled = busy == null, onClick = { task("Restarting into Bluetooth update mode") {
                    mc.localCli("start ota").getOrThrow(); delay(1_000); hub.disconnect(ProtocolType.MESHCORE)
                    say("Asked the MeshCore radio to restart into Bluetooth update mode.")
                } }) { Text("Restart the MeshCore radio") }
            }
            Text("Or double-press the radio's reset button while it's unplugged from USB.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("2. Find it and send the update.", style = MaterialTheme.typography.bodySmall)
            var found by remember { mutableStateOf<List<BleDevice>?>(null) }
            OutlinedButton(enabled = busy == null && BleHelper.isSupported && BleHelper.helperExe() != null, onClick = { task("Looking for radios in update mode") {
                found = WirelessUpdate.scan(10) { WirelessUpdate.looksLikeDfu(it) }.filter { WirelessUpdate.looksLikeDfu(it) || it.name.isNotBlank() }.take(12)
                say(if (found.isNullOrEmpty()) "Nothing found. Make sure the radio is in update mode and close by." else "Found ${found!!.size} device(s).")
            } }) { Text("Find radios in update mode") }
            found?.forEach { d ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(d.name.ifBlank { d.id }, fontWeight = if (WirelessUpdate.looksLikeDfu(d)) FontWeight.SemiBold else FontWeight.Normal)
                        Text(listOfNotNull(d.id, d.rssi?.let { "$it dBm" }, if (WirelessUpdate.looksLikeDfu(d)) "in update mode" else null).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Button(enabled = busy == null, onClick = { task("Updating ${d.name.ifBlank { d.id }} over Bluetooth") { WirelessUpdate.nrfDfu(d.id, dfu, say, setProgress) } }) { Text("Update") }
                }
            }
        }
    }
}
