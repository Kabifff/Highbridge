// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui.screens

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import android.hardware.usb.UsbManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.highbridge.app.HighbridgeApp
import org.highbridge.app.flasher.BleDfu
import org.highbridge.app.flasher.EspRomFlasher
import org.highbridge.app.flasher.FirmwareGuide
import org.highbridge.app.flasher.FirmwareZip
import org.highbridge.app.flasher.Uf2
import org.highbridge.app.flasher.Uf2Flasher
import org.highbridge.app.flasher.UsbEspPort
import org.highbridge.app.ui.HbCard
import org.highbridge.app.ui.theme.StPaulMeshPalette
import org.highbridge.app.ui.toast
import org.highbridge.app.ui.tr
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.core.protocol.link.UsbDevices
import java.io.File

/** Where downloaded firmware is kept on the phone. */
fun firmwareDir(ctx: Context): File = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "firmware")

/** What a firmware file is for, in a line or two, from [FirmwareGuide]. */
@Composable
fun FirmwareFileHelp(info: FirmwareGuide.FileInfo?, bestMatch: Boolean = false, extra: String? = null) {
    if (info == null && !bestMatch && extra == null) return
    Text(listOfNotNull(info?.kind, extra).joinToString(" · "), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.primary)
    info?.detail?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    if (bestMatch) Text("★ " + tr("Best match for your radio"), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = StPaulMeshPalette.Bronze)
}

/** The progress, messages and "busy" state shared by every way of installing one file. */
private class InstallState(private val scope: CoroutineScope) {
    var busy by mutableStateOf<String?>(null)
    var progress by mutableFloatStateOf(0f)
    val log = mutableStateListOf<String>()
    fun say(line: String) { scope.launch { log.add(line) } }

    /** Runs one install step at a time; errors end up in the log. */
    fun run(title: String, block: suspend () -> Unit) {
        if (busy != null) return
        busy = title; progress = 0f
        scope.launch {
            runCatching { block() }.onFailure { say(tr("Error: %s").format(it.message ?: it.toString())) }
            busy = null
        }
    }
}

/**
 * Installs a firmware file that's already on the phone, right where it was downloaded or picked. Works out what the
 * file is (an ESP32 image, a UF2 file, a Bluetooth update package or a zip of boards) and offers the ways to install it.
 * [project] is where the file came from, if known; [deviceInfo] describes the connected radio, for "best match".
 */
@Composable
fun FirmwareInstallCard(file: File, project: String?, deviceInfo: String?, board: String, onClose: (() -> Unit)? = null) {
    val app = HighbridgeApp.instance
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val st = remember(file) { InstallState(scope) }
    val proj = project ?: FirmwareGuide.guessProject(file.name)
    var loading by remember(file) { mutableStateOf(true) }
    var entries by remember(file) { mutableStateOf<List<String>>(emptyList()) }
    var image by remember(file) { mutableStateOf<Pair<String, ByteArray>?>(null) }
    var dfu by remember(file) { mutableStateOf<File?>(null) }
    var chosen by remember(file) { mutableStateOf<String?>(null) }
    var showAll by remember(file) { mutableStateOf(false) }
    val isZip = file.name.endsWith(".zip", true)

    LaunchedEffect(file) {
        val opened = withContext(Dispatchers.IO) {
            runCatching<Triple<File?, Pair<String, ByteArray>?, List<String>>> {
                when {
                    isZip && FirmwareZip.isDfuPackage(file) -> Triple(file, null, emptyList())
                    isZip -> Triple(null, null, FirmwareZip.entries(file))
                    else -> Triple(null, file.name to FirmwareZip.readImage(file), emptyList())
                }
            }
        }
        opened.onSuccess { (d, img, list) -> dfu = d; image = img; entries = list }
            .onFailure { st.say(tr("Couldn't open %s: %s").format(file.name, it.message ?: "")) }
        loading = false
    }

    HbCard(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(tr("Install"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Text(file.name, fontWeight = FontWeight.Bold)
            }
            onClose?.let { IconButton(onClick = it) { Icon(Icons.Filled.Close, tr("Close")) } }
        }
        FirmwareFileHelp(FirmwareGuide.describe(proj, file.name))

        when {
            loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
            isZip && dfu == null && proj == "RNode" ->
                Text(tr("ESP32 packages hold several parts that go in different places, so install them with rnodeconf on a computer (rnodeconf --autoinstall)."), fontSize = 13.sp)
            entries.isNotEmpty() -> {
                Text(tr("1. Pick your board's file"), fontWeight = FontWeight.Bold)
                val matching = entries.filter { FirmwareZip.matches(it.substringAfterLast('/'), board) }
                val filtered = !showAll && board.isNotBlank() && matching.isNotEmpty()
                val shown = (if (filtered) matching else entries)
                    .sortedByDescending { FirmwareGuide.isBestMatch(proj, it, deviceInfo) }
                Text(when {
                    filtered -> tr("%1\$d of %2\$d files match \"%3\$s\"").format(shown.size, entries.size, board)
                    board.isNotBlank() && matching.isEmpty() -> tr("None match \"%s\", so here is every board.").format(board)
                    else -> tr("%d files").format(entries.size)
                }, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (filtered) TextButton(onClick = { showAll = true }) { Text(tr("Show every board")) }
                shown.take(80).forEach { e ->
                    val name = e.substringAfterLast('/')
                    Row(Modifier.fillMaxWidth().clickable(enabled = st.busy == null) {
                        chosen = e
                        scope.launch {
                            val r = withContext(Dispatchers.IO) {
                                runCatching<Pair<File?, Pair<String, ByteArray>?>> {
                                    if (name.endsWith(".zip", true)) FirmwareZip.extract(file, e, File(firmwareDir(ctx), "packages")) to null
                                    else null to (FirmwareZip.safeEntryName(e) to FirmwareZip.read(file, e))
                                }
                            }
                            r.onSuccess { (pkg, img) -> dfu = pkg; image = img }.onFailure { st.say(tr("Error: %s").format(it.message ?: "")) }
                        }
                    }.padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
                        RadioButton(chosen == e, null)
                        Column(Modifier.weight(1f).padding(start = 6.dp, top = 2.dp)) {
                            Text(name, fontSize = 13.sp)
                            FirmwareFileHelp(FirmwareGuide.describe(proj, name), FirmwareGuide.isBestMatch(proj, name, deviceInfo))
                        }
                    }
                }
                if (shown.size > 80) Text(tr("Type more of your board's name to narrow the list."), fontSize = 12.sp)
                if (image == null && dfu == null) Text(tr("2. Install it: the ways to install appear here once you pick a file."), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            isZip && dfu == null && st.log.isEmpty() -> Text(tr("There's no firmware in this zip that Highbridge can install."), fontSize = 13.sp)
        }

        if (image != null || dfu != null) {
            org.highbridge.app.ui.InstallChecklist(file, image?.first ?: dfu?.name, st.busy, st.progress)
        }
        image?.let { img ->
            if (entries.isNotEmpty()) { HorizontalDivider(); Text(img.first, fontWeight = FontWeight.SemiBold) }
            val isUf2 = img.first.endsWith(".uf2", true) || runCatching { Uf2.validate(img.second) }.isSuccess
            when {
                isUf2 -> Uf2Install(img, st)
                img.first.endsWith(".bin", true) -> {
                    // Meshtastic's zips are built for one chip, so the radio must be that chip.
                    EspUsbInstall(img, FirmwareGuide.zipChip(file.name)?.let { FirmwareGuide.espChipFor(file.name) }, st)
                    val mt by app.radios.radios.collectAsState()
                    val otaOk = runCatching { org.highbridge.app.flasher.Esp32Ota.checkImage(img.first, img.second) }.isSuccess
                    if ((proj == "Meshtastic" || img.first.startsWith("firmware-", true)) && otaOk && mt[ProtocolType.MESHTASTIC] != null) {
                        HorizontalDivider()
                        Text(tr("Without a cable"), fontWeight = FontWeight.Bold)
                        OtaContent(preset = img)
                    }
                }
                else -> Text(tr("Highbridge can't install this kind of file. Use the project's web flasher instead."), fontSize = 13.sp)
            }
        }
        dfu?.let { pkg -> if (entries.isNotEmpty()) HorizontalDivider(); BleDfuInstall(pkg, st); HorizontalDivider(); org.highbridge.app.ui.Nrf52CableInstall(rememberPhoneCable(), pkg, st.busy == null) }

        st.busy?.let {
            Text(it, fontSize = 12.sp)
            if (st.progress > 0f) LinearProgressIndicator(progress = { st.progress }, Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        st.log.takeLast(20).forEach { Text(it, fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
    }
}

/** USB serial devices, checked again every couple of seconds so a radio shows up as soon as it's plugged in. */
@Composable
internal fun rememberUsbDrivers(usb: UsbManager): List<com.hoho.android.usbserial.driver.UsbSerialDriver> {
    var drivers by remember { mutableStateOf(runCatching { UsbDevices.drivers(usb) }.getOrDefault(emptyList())) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(2_000)
            val now = withContext(Dispatchers.IO) { runCatching { UsbDevices.drivers(usb) }.getOrDefault(emptyList()) }
            if (now.map { it.device.deviceName } != drivers.map { it.device.deviceName }) drivers = now
        }
    }
    return drivers
}

@Composable
private fun UsbDeviceList(drivers: List<com.hoho.android.usbserial.driver.UsbSerialDriver>) {
    if (drivers.isEmpty()) Text(tr("Plug the radio into this phone with a USB-C data cable."), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    drivers.forEach { d -> Text(UsbDevices.describe(d.device), fontSize = 13.sp) }
}

private fun parseOffset(s: String): Int? = s.trim().lowercase().removePrefix("0x").takeIf { it.isNotEmpty() }?.toIntOrNull(16)

/** An ESP32 image over USB-C, through the chip's ROM bootloader. */
@Composable
private fun EspUsbInstall(img: Pair<String, ByteArray>, wantChip: String?, st: InstallState) {
    val app = HighbridgeApp.instance
    val ctx = LocalContext.current
    val usb = remember { ctx.getSystemService(UsbManager::class.java) }
    val drivers = rememberUsbDrivers(usb)
    var offset by remember(img.first) { mutableStateOf("0x%x".format(EspRomFlasher.offsetFor(img.first))) }
    Text(tr("Over USB-C"), fontWeight = FontWeight.Bold)
    Text(tr("ESP32 image · %d KB").format(img.second.size / 1024), fontSize = 12.sp)
    UsbDeviceList(drivers)
    OutlinedTextField(offset, { offset = it }, Modifier.fillMaxWidth(), singleLine = true, isError = parseOffset(offset) == null,
        label = { Text(tr("Flash offset (0x0 for factory/merged images, 0x10000 for app updates)")) })
    Button(enabled = st.busy == null && drivers.isNotEmpty() && parseOffset(offset) != null, onClick = {
        val d = drivers.first(); val off = parseOffset(offset)!!
        st.run(tr("Installing %s").format(img.first)) {
            if (!requestUsbPermission(ctx, d.device)) error(tr("USB permission denied"))
            app.radios.radios.value.keys.forEach { app.radios.disconnect(it) }
            withContext(Dispatchers.IO) {
                val conn = usb.openDevice(d.device) ?: error(tr("Can't open the device"))
                val port = d.ports.first(); port.open(conn)
                try {
                    val f = EspRomFlasher(UsbEspPort(port), d.device.vendorId == 0x303A) { st.say(it) }
                    val chip = f.connect()
                    if (wantChip != null && chip != wantChip && !chip.startsWith("ESP32 family"))
                        error(tr("This file is for %1\$s but the radio is an %2\$s. Nothing was written.").format(wantChip, chip))
                    f.speedUp()
                    f.flash(img.second, off) { st.progress = it }
                } finally { runCatching { port.close() } }
            }
            st.say(tr("Done! The radio is restarting. Connect it again from Connect a radio."))
        }
    }) { Text(tr("Install over USB-C")) }
    Text(tr("If it can't reach the bootloader, hold the radio's BOOT button (PRG on Heltec) while you plug it in, then try again."),
        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** A UF2 file for nRF52 or RP2040 radios: restart into the bootloader drive, then copy the file onto it. */
@Composable
private fun Uf2Install(img: Pair<String, ByteArray>, st: InstallState) {
    val app = HighbridgeApp.instance
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val usb = remember { ctx.getSystemService(UsbManager::class.java) }
    val drivers = rememberUsbDrivers(usb)
    val valid = remember(img) { runCatching { Uf2.validate(img.second) } }
    val pickDrive = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        tree ?: return@rememberLauncherForActivityResult
        st.run(tr("Installing %s").format(img.first)) {
            Uf2Flasher.copyToDrive(ctx, tree, img.first, img.second) { st.progress = it }
            st.say(tr("Copied. The radio restarts with the new firmware."))
        }
    }
    Text(tr("Over USB-C"), fontWeight = FontWeight.Bold)
    valid.fold({ Text(tr("UF2 for %1\$s · %2\$d KB").format(Uf2.familyName(it.familyId), it.bytes / 1024), fontSize = 12.sp) },
        { Text(it.message ?: tr("Not a valid UF2 file"), color = StPaulMeshPalette.Danger, fontSize = 12.sp) })
    if (img.first.startsWith("update-", true))
        Text(tr("Keep the radio plugged in until it restarts on its own. If it doesn't start normally afterwards, install Meshtastic or MeshCore again."),
            fontSize = 12.sp, color = MaterialTheme.colorScheme.tertiary)
    UsbDeviceList(drivers)
    Text(tr("This restarts the board into its bootloader drive. Then pick the drive (often called RAK4631, TECHOBOOT or similar) in the folder picker."), fontSize = 12.sp)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(enabled = st.busy == null && valid.isSuccess, onClick = {
            scope.launch {
                drivers.firstOrNull()?.let { d ->
                    if (requestUsbPermission(ctx, d.device)) {
                        app.radios.radios.value.keys.forEach { app.radios.disconnect(it) }
                        runCatching { Uf2Flasher.touch1200(usb, d) }.onSuccess { st.say(tr("Sent 1200-baud reset; wait for the drive to appear")) }
                    }
                }
                delay(2_500)
                pickDrive.launch(null)
            }
        }) { Text(tr("Reboot to bootloader and copy")) }
        TextButton(enabled = st.busy == null && valid.isSuccess, onClick = { pickDrive.launch(null) }) { Text(tr("The drive is already showing")) }
    }
}

/** A Nordic Bluetooth update package for nRF52 radios. */
@SuppressLint("MissingPermission")
@Composable
private fun BleDfuInstall(pkg: File, st: InstallState) {
    val app = HighbridgeApp.instance
    val ctx = LocalContext.current
    val radios by app.radios.radios.collectAsState()
    var address by remember { mutableStateOf("") }
    val bonded = remember { runCatching { ctx.getSystemService(BluetoothManager::class.java).adapter.bondedDevices.toList() }.getOrDefault(emptyList()) }
    Text(tr("Over Bluetooth"), fontWeight = FontWeight.Bold)
    Text(tr("1. Put the radio in Bluetooth update mode. It then shows up as AdaDFU."), fontSize = 12.sp)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (radios[ProtocolType.MESHTASTIC] != null) OutlinedButton(enabled = st.busy == null, onClick = {
            st.run(tr("Restarting into the bootloader")) {
                app.radios.meshtastic?.enterDfuMode()?.getOrThrow(); delay(1_000); app.radios.disconnect(ProtocolType.MESHTASTIC)
                st.say(tr("Asked the Meshtastic radio to restart into its bootloader. If it's plugged into USB it may show up as a drive instead; unplug it to use Bluetooth."))
            }
        }) { Text(tr("Restart the Meshtastic radio")) }
        if (radios[ProtocolType.MESHCORE] != null) OutlinedButton(enabled = st.busy == null, onClick = {
            st.run(tr("Restarting into Bluetooth update mode")) {
                app.radios.meshcore?.localCli("start ota")?.getOrThrow(); delay(1_000); app.radios.disconnect(ProtocolType.MESHCORE)
                st.say(tr("Asked the MeshCore radio to restart into Bluetooth update mode."))
            }
        }) { Text(tr("Restart the MeshCore radio")) }
    }
    Text(tr("Or double-press the radio's reset button while it's unplugged from USB."), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(tr("2. Choose the radio and send the update."), fontSize = 12.sp)
    OutlinedTextField(address, { address = it.uppercase().trim() }, Modifier.fillMaxWidth(), label = { Text(tr("Bluetooth address")) }, singleLine = true)
    bonded.forEach { d -> TextButton(onClick = { address = d.address }) { Text("${d.name ?: tr("Device")} · ${d.address}") } }
    Button(enabled = address.length == 17 && st.busy == null, onClick = {
        BleDfu.start(ctx, address, null, pkg)
        ctx.toast(tr("Update started; progress is in the notification"), long = true)
    }) { Text(tr("Start Bluetooth update")) }
}
