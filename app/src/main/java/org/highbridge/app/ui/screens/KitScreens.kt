// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui.screens

import android.content.Context
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.documentfile.provider.DocumentFile
import com.hoho.android.usbserial.driver.UsbSerialDriver
import com.hoho.android.usbserial.driver.UsbSerialPort
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.highbridge.app.HighbridgeApp
import org.highbridge.app.data.WaypointEntity
import org.highbridge.app.flasher.EspPort
import org.highbridge.app.flasher.EspRomFlasher
import org.highbridge.app.flasher.RadioBackups
import org.highbridge.app.flasher.Uf2Flasher
import org.highbridge.app.flasher.UsbEspPort
import org.highbridge.app.kit.MapFiles
import org.highbridge.app.ui.HbCard
import org.highbridge.app.ui.KitHost
import org.highbridge.app.ui.KitNode
import org.highbridge.app.ui.KitScreen
import org.highbridge.app.ui.KitTool
import org.highbridge.app.ui.RadioCable
import org.highbridge.app.ui.toast
import org.highbridge.app.ui.tr
import org.highbridge.core.protocol.link.UsbDevices
import org.highbridge.protocol.meshcore.NodeHistory
import java.io.File

// The field kit (ui/KitUi.kt) and the cable backups (ui/BackupUi.kt) on Android.

@Composable
fun KitToolScreen(tool: KitTool) {
    val app = HighbridgeApp.instance; val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    val clip = androidx.compose.ui.platform.LocalClipboardManager.current
    val radios by app.radios.radios.collectAsState(); val me by app.radios.myLocation.collectAsState(); val battery by app.power.batteryPct.collectAsState()
    val stored by app.db.dao().nodes().collectAsState(emptyList())
    val pins by remember { app.db.dao().waypoints(System.currentTimeMillis()) }.collectAsState(emptyList())
    val mine = radios.mapNotNull { (p, r) -> r.myNodeId.value?.let { "${p.name}:$it" } }.toSet()
    val nodes = remember(stored, mine) { stored.filter { it.key !in mine && !it.ignored && !it.id.startsWith("name:") }.map { KitNode(it.key, it.longName.ifBlank { it.shortName.ifBlank { it.id } }, it.favorite, it.lat, it.lon) } }
    val got = remember { mutableStateOf<((String) -> Unit)?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { ctx.contentResolver.openInputStream(uri)!!.use { s ->
                val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(64 * 1024)
                while (true) { val n = s.read(buf); if (n < 0) break; out.write(buf, 0, n); check(out.size() <= 20_000_000) { "That file is too big." } }
                out.toString("UTF-8")
            } } }.onSuccess { got.value?.invoke(it) }.onFailure { ctx.toast(tr(it.message ?: "Couldn't read that file"), long = true) }
        }
    }
    val host = KitHost(radios, nodes, me?.let { app.radios.sharedPosition(it.first, it.second) }, battery, app.radios.trip, load = app.prefs::checkup, save = app.prefs::setCheckup,
        notify = { t, ok -> ctx.toast(t, long = !ok) }, send = { c, t -> app.radios.sendText(c, t).exceptionOrNull()?.let { it.message ?: "Not sent" } },
        copy = { clip.setText(androidx.compose.ui.text.AnnotatedString(it)); ctx.toast(tr("Copied")) },
        saveFile = { name, mime, text -> runCatching { val f = File(ctx.cacheDir, "exports").apply { mkdirs() }.resolve(name); f.writeText(text); shareFile(ctx, f, mime) }.onFailure { ctx.toast(it.message, long = true) } },
        openFile = { f -> got.value = f; pick.launch(arrayOf("*/*")) },
        places = pins.map { MapFiles.Place(it.name, it.description, it.lat, it.lon) },
        addPlaces = { l -> l.forEach { p -> val id = kotlin.random.Random.nextInt(1, Int.MAX_VALUE)
            app.db.dao().upsertWaypoint(WaypointEntity("FILE:$id", "MESHTASTIC", id, p.name, p.about, p.lat, p.lon, 0, 0, MapFiles.FROM_FILE, System.currentTimeMillis())) } },
        batteryHistory = { k -> withContext(Dispatchers.IO) {
            val since = System.currentTimeMillis() - 14 * 86_400_000L
            val told = app.db.dao().telemetry(k).first().mapNotNull { t -> t.voltage?.let { t.timeMs to it.toDouble() } }
            val asked = if (k.startsWith("MESHCORE:")) app.radios.nodeHistory.samples(k.substringAfter(':'), since).mapNotNull { s -> s.values[NodeHistory.BATTERY]?.let { s.timeMs to it } } else emptyList()
            (told.filter { it.first >= since } + asked).distinctBy { it.first / 1000 }.sortedBy { it.first }
        } },
        speak = app.radios.speaker::speak,
        section = { title, subtitle, content -> HbCard {
            Text(title, fontWeight = FontWeight.Bold); subtitle?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }; content()
        } })
    CheckPage(tool.title, tool.subtitle) { KitScreen(tool, host) }
}

/** Backups, restores and cable installs through the phone's USB-C port. [pickDrive] shows Android's folder picker. */
class PhoneCable(private val ctx: Context, private val pickDrive: suspend () -> Uri?) : RadioCable {
    private val app = HighbridgeApp.instance
    private val usb = ctx.getSystemService(UsbManager::class.java)
    override val backups = RadioBackups(File(ctx.filesDir, "radio-backups"))
    private var old: String? = null

    private suspend fun drivers() = withContext(Dispatchers.IO) { UsbDevices.drivers(usb) }
    private suspend fun one(): UsbSerialDriver {
        val d = drivers()
        if (d.isEmpty()) error("Plug the radio into this phone with a USB-C data cable.")
        val it = d.singleOrNull() ?: error("Plug in only the radio you want to change.")
        if (!requestUsbPermission(ctx, it.device)) error("USB permission denied")
        app.radios.radios.value.keys.forEach { p -> app.radios.disconnect(p) }
        return it
    }
    /** A radio in its bootloader is a USB drive as well as a serial port. */
    private fun hasDrive(d: UsbDevice) = (0 until d.interfaceCount).any { d.getInterface(it).interfaceClass == UsbConstants.USB_CLASS_MASS_STORAGE }

    override suspend fun <T> esp(say: (String) -> Unit, block: suspend (EspRomFlasher) -> T): T {
        val d = one()
        say("Restarting the radio into its ESP32 bootloader…")
        return withContext(Dispatchers.IO) {
            val port = d.ports.first(); port.open(usb.openDevice(d.device) ?: error("Can't open the device"))
            try { block(EspRomFlasher(UsbEspPort(port), d.device.vendorId == 0x303A) { say(it) }) } finally { runCatching { port.close() } }
        }
    }

    override suspend fun enterBootloader(say: (String) -> Unit): String? {
        val d = one()
        old = if (hasDrive(d.device)) null else d.device.deviceName
        if (old != null) { say("Restarting the radio into its bootloader…"); Uf2Flasher.touch1200(usb, d); delay(1_500) }
        return null
    }

    override suspend fun currentUf2(say: (String) -> Unit): Pair<String, ByteArray> {
        enterBootloader(say)
        say("Pick the radio's drive in the folder picker (often called RAK4631, TECHOBOOT or similar).")
        delay(2_500)
        val tree = DocumentFile.fromTreeUri(ctx, pickDrive() ?: error("No drive was picked.")) ?: error("Can't open that drive")
        return withContext(Dispatchers.IO) {
            fun read(name: String) = tree.findFile(name)?.let { f -> ctx.contentResolver.openInputStream(f.uri)?.use { it.readBytes() } }
            val info = read("INFO_UF2.TXT")?.decodeToString() ?: error("That doesn't look like a UF2 bootloader drive (no INFO_UF2.TXT)")
            say("Copying the firmware from the radio's drive…")
            val data = read("CURRENT.UF2") ?: error("This radio's bootloader doesn't offer a copy of its firmware.")
            (info.lines().firstOrNull { it.startsWith("Model:") }?.substringAfter(':')?.trim() ?: "nRF52") to data
        }
    }

    override suspend fun bootloaderPort(attempt: Int, say: (String) -> Unit): Pair<EspPort, () -> Unit> {
        // The bootloader is a new USB device to Android, so it shows up again and needs permission again.
        val end = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < end) {
            val d = drivers().singleOrNull { it.device.deviceName != old }
            if (d != null) {
                if (!requestUsbPermission(ctx, d.device)) error("USB permission denied")
                val opened = withContext(Dispatchers.IO) { runCatching { d.ports.first().also { p -> p.open(usb.openDevice(d.device) ?: error("Can't open the device"))
                    p.setParameters(115_200, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE); p.dtr = true } }.getOrNull() }
                if (opened != null) { delay(300); return UsbEspPort(opened) to { opened.close() } }
            }
            delay(400)
        }
        error("The radio's bootloader didn't show up as a serial port. Double-press its reset button quickly and try again.")
    }

    override fun export(f: File) { runCatching { shareFile(ctx, f, "application/octet-stream") }.onFailure { ctx.toast(it.message, long = true) } }
}

@Composable
fun rememberPhoneCable(): PhoneCable {
    val ctx = LocalContext.current; val waiting = remember { mutableStateOf<CompletableDeferred<Uri?>?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { waiting.value?.complete(it) }
    return remember { PhoneCable(ctx) { CompletableDeferred<Uri?>().also { waiting.value = it; pick.launch(null) }.await() } }
}
