// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui.screens

import android.hardware.usb.UsbManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.highbridge.app.HighbridgeApp
import org.highbridge.app.LocalNav
import org.highbridge.app.pro.Geo
import org.highbridge.app.sdr.Sdr
import org.highbridge.app.ui.HbCard
import org.highbridge.app.ui.HbFoldCard
import org.highbridge.app.ui.HbHeader
import org.highbridge.app.ui.MapFocus
import org.highbridge.app.ui.theme.StPaulMeshPalette
import org.highbridge.app.ui.timeAgo
import org.highbridge.app.ui.toast
import org.highbridge.app.ui.tr
import org.highbridge.sdr.Decode
import org.highbridge.sdr.Demod
import org.highbridge.sdr.Job
import org.highbridge.sdr.MeshBand
import org.highbridge.sdr.Presets
import org.highbridge.sdr.SameAlert
import org.highbridge.sdr.SdrState
import org.highbridge.sdr.SensorDecoder
import org.highbridge.sdr.Slot
import org.highbridge.sdr.Ship

internal enum class SdrTab(val label: String) { LISTEN("Listen"), AIRCRAFT("Aircraft"), SHIPS("Ships"), SENSORS("Sensors"), APRS("APRS"), ALERTS("Weather alerts"), MESH("Mesh band") }

internal fun tabOf(j: Job?): SdrTab? = when (j) {
    is Job.Listen -> when (j.decode) { Decode.APRS -> SdrTab.APRS; Decode.ALERTS -> SdrTab.ALERTS; else -> SdrTab.LISTEN }
    is Job.Scan -> SdrTab.LISTEN; Job.Aircraft -> SdrTab.AIRCRAFT; Job.Ships -> SdrTab.SHIPS; is Job.Sensors -> SdrTab.SENSORS; is Job.Survey -> SdrTab.MESH; null -> null
}
internal fun mhz(hz: Long) = "%.4f".format(hz / 1e6).removeSuffix("0")
/** "162.55" is MHz; "7200 k" or "1010 khz" is kHz. */
internal fun parseHz(s: String): Long? {
    val t = s.trim().lowercase().replace(',', '.'); val n = Regex("^\\d+(\\.\\d+)?").find(t)?.value?.toDoubleOrNull() ?: return null
    return Math.round(n * when { t.endsWith("k") || t.endsWith("khz") -> 1e3; t.endsWith("g") || t.endsWith("ghz") -> 1e9; t.endsWith(" hz") -> 1.0; else -> 1e6 })
}

/** A USB receiver as a radio you can see: listen, scan, follow aircraft and ships, read sensors, check the mesh band. */
@Composable
fun SdrScreen(startTab: String?) {
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val s by Sdr.engine.state.collectAsState()
    val preparing by Sdr.preparing.collectAsState()
    var tab by rememberSaveable { mutableStateOf(runCatching { SdrTab.valueOf(startTab!!) }.getOrNull() ?: tabOf(s.job.takeIf { _ -> s.running }) ?: SdrTab.LISTEN) }
    var network by rememberSaveable { mutableStateOf(false) }
    var address by rememberSaveable { mutableStateOf(Sdr.tcpAddress) }
    var plugged by remember { mutableStateOf(Sdr.dongle() != null) }
    LaunchedEffect(Unit) { while (true) { plugged = Sdr.dongle() != null; delay(1_500) } }

    /** Starts [j], asking for the dongle first if Android hasn't allowed it yet. */
    fun start(j: Job) {
        if (s.running || network) { if (network) Sdr.tcpAddress = address; Sdr.start(j, address.takeIf { network }); return }
        Sdr.startOnUsb(j) { ctx.toast(it, long = true) }
    }

    Column(Modifier.fillMaxSize()) {
        HbHeader(tr("Software radio"), when {
            s.running -> s.info?.name.orEmpty() + if (tabOf(s.job) != tab) " · " + tr(tabOf(s.job)?.label.orEmpty()) else ""
            preparing -> tr("Switching the PortaPack to HackRF mode…"); s.starting -> tr("Starting…"); plugged -> tr("Dongle ready"); else -> tr("No dongle plugged in") },
            onBack = { nav.popBackStack() }) {
            if (s.running || s.starting) IconButton(onClick = { Sdr.engine.stop() }) { Icon(Icons.Filled.Stop, tr("Stop"), tint = MaterialTheme.colorScheme.primary) }
        }
        LazyRow(Modifier.padding(vertical = 6.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(SdrTab.entries) { t -> FilterChip(t == tab, { tab = t }, { Text(tr(t.label)) }) }
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            s.error?.let { HbCard { Text(tr(it), color = MaterialTheme.colorScheme.error) } }
            if (s.dropped > 40) Note(tr("This phone can't keep up. Choose a narrower view under Receiver settings."))
            if (!s.running && !s.starting && (!plugged || network)) SourceCard(network, { network = it }, address, { address = it })
            val mine = s.running && tabOf(s.job) == tab
            when (tab) {
                SdrTab.LISTEN -> ListenTab(s, mine, ::start)
                SdrTab.AIRCRAFT -> AircraftTab(s, mine, ::start)
                SdrTab.SHIPS -> ShipsTab(s, mine, ::start)
                SdrTab.SENSORS -> SensorsTab(s, mine, ::start)
                SdrTab.APRS -> AprsTab(s, mine, ::start)
                SdrTab.ALERTS -> AlertsTab(s, mine, ::start)
                SdrTab.MESH -> MeshTab(mine, ::start)
            }
            ReceiverSettings(s)
        }
    }
}

@Composable private fun Note(t: String) = Text(t, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
@Composable private fun StartButton(label: String, onClick: () -> Unit) = Button(onClick, Modifier.fillMaxWidth()) { Text(tr(label)) }

@Composable
private fun SourceCard(network: Boolean, setNetwork: (Boolean) -> Unit, address: String, setAddress: (String) -> Unit) = HbCard {
    Text(tr("Receiver"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(!network, { setNetwork(false) }, { Text(tr("This phone's USB port")) })
        FilterChip(network, { setNetwork(true) }, { Text(tr("Over the network")) })
    }
    if (network) {
        OutlinedTextField(address, setAddress, Modifier.fillMaxWidth(), label = { Text(tr("Address")) }, placeholder = { Text("192.168.1.20:1234") }, singleLine = true)
        Note(tr("For a dongle on a computer or Raspberry Pi running rtl_tcp. rtl_tcp has no password, so use it on your own network only."))
    } else Note(tr("Plug a receiver into the phone with a USB-C (OTG) adapter: an RTL-SDR (such as the Blog V3 and V4), a HackRF, a HackRF with PortaPack Mayhem, or an Airspy R2 or Mini. No other app or driver is needed."))
}

// ---------------------------------------------------------------- listening

@Composable
private fun ListenTab(s: SdrState, mine: Boolean, start: (Job) -> Unit) {
    val ctx = LocalContext.current
    val e = Sdr.engine
    val live = s.job as? Job.Listen; val scan = s.job as? Job.Scan
    var hz by rememberSaveable { mutableStateOf(live?.takeIf { mine }?.hz ?: Sdr.lastHz) }
    var demod by rememberSaveable { mutableStateOf(live?.takeIf { mine }?.demod ?: Sdr.lastDemod) }
    var width by rememberSaveable { mutableIntStateOf(live?.takeIf { mine }?.width ?: demod.width) }
    var squelch by rememberSaveable { mutableStateOf(live?.takeIf { mine }?.squelch) }
    var zoom by rememberSaveable { mutableIntStateOf(1) }
    var typing by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    val scanning = mine && scan != null
    fun apply(h: Long = hz, d: Demod = demod, w: Int = width, q: Float? = squelch, begin: Boolean = false) {
        hz = h.coerceIn(100_000, 6_000_000_000); demod = d; width = w; squelch = q
        Sdr.lastHz = hz; Sdr.lastDemod = d
        if (begin || mine) start(Job.Listen(hz, d, w, q))
    }
    fun go(h: Long, d: Demod, w: Int = d.width) = apply(h, d, w, if (d == demod) squelch else null, begin = true)
    val shown = if (scanning && s.holding) s.hz else hz

    if (typing) {
        var t by remember { mutableStateOf(mhz(hz)) }; val v = parseHz(t)
        org.highbridge.app.ui.HbAlertDialog(onDismissRequest = { typing = false }, title = { Text(tr("Frequency")) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(t, { t = it }, singleLine = true, label = { Text("MHz") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                s.info?.range?.let { Note(tr("This receiver covers %s to %s MHz.").format(mhz(it.first), mhz(it.last))) }
            } },
            confirmButton = { TextButton(enabled = v != null, onClick = { typing = false; go(v!!, demod, width) }) { Text(tr("Tune")) } },
            dismissButton = { TextButton(onClick = { typing = false }) { Text(tr("Cancel")) } })
    }
    if (naming) {
        var n by remember { mutableStateOf(mhz(shown) + " MHz") }
        org.highbridge.app.ui.HbAlertDialog(onDismissRequest = { naming = false }, title = { Text(tr("Save bookmark")) },
            text = { OutlinedTextField(n, { n = it.take(40) }, singleLine = true, label = { Text(tr("Name")) }) },
            confirmButton = { TextButton(enabled = n.isNotBlank(), onClick = { naming = false; Sdr.bookmark(Sdr.Bookmark(n, shown, scan?.demod?.takeIf { scanning } ?: demod, scan?.width?.takeIf { scanning } ?: width)) }) { Text(tr("Save")) } },
            dismissButton = { TextButton(onClick = { naming = false }) { Text(tr("Cancel")) } })
    }

    HbCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { apply(hz - demod.step) }, enabled = !scanning) { Icon(Icons.Filled.Remove, tr("Lower")) }
            Column(Modifier.weight(1f).clickable(enabled = !scanning, onClickLabel = tr("Type a frequency")) { typing = true }, horizontalAlignment = Alignment.CenterHorizontally) {
                Text(if (scanning && !s.holding) tr("Scanning…") else mhz(shown), fontSize = 32.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                Text(if (scanning) tr(scan!!.name) else "MHz · ${demod.label}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = { apply(hz + demod.step) }, enabled = !scanning) { Icon(Icons.Filled.Add, tr("Higher")) }
        }
        if (mine) {
            val bar = ((s.levelDb + 100) / 90).coerceIn(0f, 1f)
            LinearProgressIndicator(progress = { bar }, Modifier.fillMaxWidth(), color = if (s.open) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (s.open) tr("Signal %d dB").format(s.levelDb.toInt()) else tr("Quiet (%d dB)").format(s.levelDb.toInt()), Modifier.weight(1f), fontSize = 12.sp)
                IconButton(onClick = { e.setMuted(!s.muted) }) { Icon(if (s.muted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp, tr(if (s.muted) "Sound on" else "Mute")) }
                IconButton(onClick = { naming = true }) { Icon(Icons.Filled.Bookmark, tr("Save bookmark")) }
                IconButton(onClick = { if (s.recording) { e.stopRecording(); ctx.toast(tr("Recording saved")) } else runCatching { Sdr.record() }.onFailure { ctx.toast(it.message, long = true) } }) {
                    Icon(if (s.recording) Icons.Filled.Stop else Icons.Filled.FiberManualRecord, tr(if (s.recording) "Stop recording" else "Record"), tint = if (s.recording) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface) }
            }
            if (scanning) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = s.holding, onClick = { e.skipChannel() }) { Text(tr("Skip this one")) }
                TextButton(onClick = { go(if (s.holding) s.hz else hz, scan!!.demod, scan.width) }) { Text(tr("Stay here")) }
            }
        } else StartButton("Listen") { apply(begin = true) }
    }
    if (mine) {
        BandScope(e.spectrum, if (scanning && !s.holding) 0 else shown, scan?.width?.takeIf { scanning } ?: width, if (scanning) 1 else zoom, squelch.takeIf { !scanning }, side = when (demod) { Demod.USB -> 1; Demod.LSB -> -1; else -> 0 },
            onTune = { h -> if (!scanning) apply(if (demod == Demod.USB || demod == Demod.LSB || demod == Demod.CW) h else Math.round(h.toDouble() / demod.step) * demod.step) }, onDrag = { d -> if (!scanning) apply(hz + d) })
        if (!scanning) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Zoom"), fontSize = 12.sp); listOf(1, 2, 4, 8, 16).forEach { z -> FilterChip(zoom == z, { zoom = z }, { Text("$z×") }) }
        }
    }
    if (!scanning) HbCard {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Demod.entries.forEach { d -> FilterChip(d == demod, { apply(d = d, w = d.width, q = null) }, { Text(tr(d.label)) }) }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Width"), fontSize = 12.sp)
            demod.widths.forEach { w -> FilterChip(w == width, { apply(w = w) }, { Text(if (w >= 1000) "%s kHz".format((w / 1000f).toString().removeSuffix(".0")) else "$w Hz") }) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(tr("Squelch")); Note(squelch?.let { tr("Silent below %d dB").format(it.toInt()) } ?: tr("Off: you hear everything, noise too")) }
            Switch(squelch != null, { apply(q = if (it) (if (mine) s.levelDb + 6 else -60f) else null) })
        }
        squelch?.let { q -> Slider(q.coerceIn(-110f, -5f), { apply(q = it) }, valueRange = -110f..-5f) }
    }

    val marks by Sdr.bookmarks.collectAsState()
    if (marks.isNotEmpty()) HbFoldCard(tr("Bookmarks"), marks.size.toString(), key = "sdr:marks", startOpen = true) {
        marks.forEach { b -> Row(Modifier.clickable { go(b.hz, b.demod, b.width) }, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(b.name); Note("${mhz(b.hz)} MHz · ${tr(b.demod.label)}") }
            IconButton(onClick = { Sdr.forget(b) }) { Icon(Icons.Filled.Delete, tr("Delete")) }
        } }
        if (marks.size > 1) OutlinedButton(onClick = { val d = marks.first().demod; start(Job.Scan(marks.filter { it.demod == d }.map { it.hz }, d, marks.first().width, name = "Bookmarks")) }) { Text(tr("Scan bookmarks")) }
    }
    HbFoldCard(tr("Scan"), tr("Look for someone talking"), key = "sdr:scan") {
        Presets.SCANS.forEach { r -> Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(tr(r.name)); Note("${mhz(r.from)}–${mhz(r.to)} MHz · ${tr(r.demod.label)}") }
            TextButton(onClick = { start(Job.Scan(r.channels(), r.demod, name = r.name)) }) { Text(tr("Scan")) }
        } }
    }
    HbFoldCard(tr("Places to listen"), tr("Weather, aircraft, boats, ham and more"), key = "sdr:presets") {
        Presets.GROUPS.forEach { g ->
            Text(tr(g.name), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            g.items.forEach { p -> Row(Modifier.fillMaxWidth().clickable { go(p.hz, p.demod) }.padding(vertical = 6.dp)) { Text(tr(p.name), Modifier.weight(1f)); Text(mhz(p.hz), color = MaterialTheme.colorScheme.onSurfaceVariant) } }
        }
    }
    var saved by remember { mutableStateOf(Sdr.recordings()) }
    LaunchedEffect(s.recording) { saved = Sdr.recordings() }
    if (saved.isNotEmpty()) HbFoldCard(tr("Recordings"), saved.size.toString(), key = "sdr:rec") {
        saved.forEach { f -> Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(f.nameWithoutExtension.replace('_', ' '), fontSize = 14.sp); Note("${(f.length() - 44) / 96_000} s · ${f.length() / 1024} KB") }
            IconButton(onClick = { shareFile(ctx, f, "audio/wav") }) { Icon(Icons.Filled.Share, tr("Share")) }
            IconButton(onClick = { f.delete(); saved = Sdr.recordings() }) { Icon(Icons.Filled.Delete, tr("Delete")) }
        } }
    }
    Note(tr("Rules about listening differ by country. In many places you may not listen to some services, or share or act on what you hear."))
}

// ---------------------------------------------------------------- aircraft and ships

@Composable
private fun away(lat: Double?, lon: Double?): String? {
    val app = HighbridgeApp.instance
    val me by app.radios.myLocation.collectAsState(); val metric by app.prefs.metric.collectAsState()
    val m = me ?: return null
    if (lat == null || lon == null) return null
    return Geo.formatDistance(Geo.distanceM(m.first, m.second, lat, lon), metric) + " " + Geo.compassPoint(Geo.bearingDeg(m.first, m.second, lat, lon))
}
@Composable
private fun Item(title: String, detail: String, end: String? = null, warn: String? = null, onClick: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold); Note(detail)
            warn?.let { Text(it, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error) }
        }
        end?.let { Text(it, fontSize = 13.sp) }
    }
    HorizontalDivider()
}

@Composable
private fun AircraftTab(s: SdrState, mine: Boolean, start: (Job) -> Unit) {
    val nav = LocalNav.current
    val list by Sdr.engine.aircraft.collectAsState(); val me by HighbridgeApp.instance.radios.myLocation.collectAsState()
    HbCard {
        Text(tr("Planes and helicopters announce who and where they are on 1090 MHz. Best with the antenna outside or at a window."))
        if (!mine) StartButton("Find aircraft") { start(Job.Aircraft) }
        else {
            Text(tr("%d heard, %d with a position").format(list.size, list.count { it.lat != null }), fontWeight = FontWeight.SemiBold)
            OutlinedButton(onClick = { nav.navigate("map") }) { Text(tr("Show on the map")) }
        }
    }
    if (mine && list.isNotEmpty()) HbCard {
        list.sortedWith(compareBy({ it.emergency == null }, { a -> val m = me; if (a.lat == null) 1e12 else if (m == null) 0.0 else Geo.distanceM(m.first, m.second, a.lat!!, a.lon!!) }, { it.icao })).forEach { a ->
            Item(a.callsign ?: a.hex, listOfNotNull(a.hex.takeIf { a.callsign != null }, if (a.onGround) tr("On the ground") else a.altitudeFt?.let { "%,d ft".format(it) }, a.speedKn?.let { "$it kn" },
                a.climbFpm?.takeIf { it > 200 || it < -200 }?.let { if (it > 0) "↑" else "↓" }, a.squawk?.let { tr("Squawk") + " $it" }).joinToString(" · "), away(a.lat, a.lon), a.emergency?.let { tr(it) },
                if (a.lat == null) null else ({ MapFocus.show(a.lat!!, a.lon!!, a.callsign ?: a.hex); nav.navigate("map") }))
        }
    }
    if (mine && list.isEmpty()) Note(tr("Nothing yet. Planes need a clear view of the sky; a short antenna (about 7 cm per side) works best here."))
}

@Composable
private fun ShipsTab(s: SdrState, mine: Boolean, start: (Job) -> Unit) {
    val nav = LocalNav.current
    val list by Sdr.engine.ships.collectAsState()
    HbCard {
        Text(tr("Ships and river tows report their name, position and course on 162 MHz (AIS). It reaches from a few to a few dozen miles, depending on the antenna."))
        if (!mine) StartButton("Find ships") { start(Job.Ships) }
        else {
            Text(tr("%d heard, %d with a position").format(list.size, list.count { it.lat != null }), fontWeight = FontWeight.SemiBold)
            OutlinedButton(onClick = { nav.navigate("map") }) { Text(tr("Show on the map")) }
        }
    }
    if (mine) { BandScope(Sdr.engine.spectrum, 0, 0, 1, null)
        if (list.isNotEmpty()) HbCard { list.forEach { v ->
            Item(v.name ?: v.mmsi.toString(), listOfNotNull(when (v.kind) { Ship.Kind.BASE -> tr("Shore station"); Ship.Kind.AID -> tr("Buoy or marker"); else -> v.typeName?.let { tr(it) } }, v.speedKn?.let { "%.1f kn".format(it) }, v.courseDeg?.let { "%.0f°".format(it) },
                v.lengthM?.let { "$it m" }, v.destination?.let { "→ $it" }).joinToString(" · "), away(v.lat, v.lon), null, if (v.lat == null) null else ({ MapFocus.show(v.lat!!, v.lon!!, v.name ?: v.mmsi.toString()); nav.navigate("map") }))
        } }
    }
}

// ---------------------------------------------------------------- sensors, APRS, alerts

@Composable
private fun SensorsTab(s: SdrState, mine: Boolean, start: (Job) -> Unit) {
    val list by Sdr.engine.sensors.collectAsState(); val metric by HighbridgeApp.instance.prefs.metric.collectAsState()
    val now = (s.job as? Job.Sensors)?.hz.takeIf { mine }
    HbCard {
        Text(tr("Wireless thermometers and weather stations nearby send a reading every minute or so."))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { SensorDecoder.FREQUENCIES.forEach { f -> FilterChip(now == f, { start(Job.Sensors(f)) }, { Text("${mhz(f)} MHz") }) } }
        Note(tr("Understands Acurite Tower, LaCrosse TX141TH, Ambient Weather WH31, Fine Offset WH65 stations and Nexus-type thermometers. Others use different formats and don't show up."))
    }
    if (mine) BandScope(Sdr.engine.spectrum, 0, 0, 1, null)
    if (list.isNotEmpty()) HbCard {
        list.forEach { r -> Item(r.model, listOfNotNull(tr("ID") + " ${r.id}", r.channel?.let { tr("channel") + " $it" }, r.windMs?.let { tr("Wind") + if (metric) " %.1f m/s".format(it) else " %.0f mph".format(it * 2.23694) }, r.gustMs?.let { tr("Gust") + if (metric) " %.1f m/s".format(it) else " %.0f mph".format(it * 2.23694) },
            r.windDirDeg?.let { Geo.compassPoint(it.toDouble()) }, r.rainMm?.let { tr("Rain total") + if (metric) " %.1f mm".format(it) else " %.2f in".format(it / 25.4) }, timeAgo(r.at)).joinToString(" · "),
            listOfNotNull(r.tempC?.let { if (metric) "%.1f °C".format(it) else "%.1f °F".format(it * 9 / 5 + 32) }, r.humidity?.let { "$it%" }).joinToString("  "), tr("Battery low").takeIf { r.batteryOk == false }) }
        TextButton(onClick = { Sdr.engine.clearSensors() }) { Text(tr("Clear")) }
    } else if (mine) Note(tr("Listening. Readings appear as sensors send them."))
}

@Composable
private fun AprsTab(s: SdrState, mine: Boolean, start: (Job) -> Unit) {
    val nav = LocalNav.current
    val list by Sdr.stations.collectAsState()
    HbCard {
        Text(tr("Hear ham radio positions, weather and messages without a TNC or a license. Nothing is sent, on the air or online."))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Presets.APRS.forEach { (n, f) -> FilterChip(mine && (s.job as? Job.Listen)?.hz == f, { start(Job.Listen(f, Demod.NFM, 16_000, decode = Decode.APRS)) }, { Text(tr(n)) }) }
        }
        if (mine) MuteRow(s)
    }
    if (mine) BandScope(Sdr.engine.spectrum, s.hz, 16_000, 4, null)
    if (list.isNotEmpty()) HbCard { list.forEach { a -> Item(a.call, listOf(a.text, a.path, timeAgo(a.at)).filter { it.isNotBlank() }.joinToString(" · "), away(a.lat, a.lon), null,
        if (a.lat == null) null else ({ MapFocus.show(a.lat, a.lon!!, a.call); nav.navigate("map") })) } }
}

@Composable
private fun MuteRow(s: SdrState) = Row(verticalAlignment = Alignment.CenterVertically) { Text(tr("Play the sound"), Modifier.weight(1f)); Switch(!s.muted, { Sdr.engine.setMuted(!it) }) }

@Composable
private fun AlertsTab(s: SdrState, mine: Boolean, start: (Job) -> Unit) {
    val list by Sdr.engine.alerts.collectAsState()
    var counties by remember { mutableStateOf(Sdr.counties) }; var tests by remember { mutableStateOf(Sdr.testAlerts) }
    HbCard {
        Text(tr("NOAA Weather Radio and Weatheradio Canada send a coded burst before each warning. Highbridge notifies you when it hears one, also with the screen off."))
        Text(tr("Your station"), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Presets.WEATHER.sorted().forEach { f -> FilterChip(mine && (s.job as? Job.Listen)?.hz == f, { start(Job.Listen(f, Demod.NFM, 16_000, decode = Decode.ALERTS)) }, { Text("%.3f".format(f / 1e6)) }) }
        }
        Note(tr("Pick the one that comes in clearest; only one or two reach any place."))
        if (mine) { MuteRow(s); Note(tr("Signal %d dB").format(s.levelDb.toInt())) }
        Text(tr("This is an extra. Keep phone alerts on and don't rely on it alone for safety."), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
    if (mine) BandScope(Sdr.engine.spectrum, s.hz, 16_000, 4, null)
    HbFoldCard(tr("Which alerts"), if (Regex("\\d{5}").containsMatchIn(counties)) tr("Chosen counties") else tr("Every county this station covers"), key = "sdr:counties") {
        OutlinedTextField(counties, { counties = it.filter { c -> c.isDigit() || c in " ,;" }.take(300); Sdr.counties = counties }, Modifier.fillMaxWidth(), label = { Text(tr("County codes (FIPS), separated by commas")) }, placeholder = { Text("27123, 27053") })
        Note(tr("Five digits each: 27123 is Ramsey County, Minnesota. Leave empty for all."))
        Row(verticalAlignment = Alignment.CenterVertically) { Text(tr("Notify me of weekly tests too"), Modifier.weight(1f)); Switch(tests, { tests = it; Sdr.testAlerts = it }) }
    }
    if (list.isNotEmpty()) HbCard {
        list.forEach { a -> Item(tr(a.eventName), listOf(a.states().joinToString(", "), a.station.trim(), tr("Until %s").format(java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(a.expiresAt())))).filter { it.isNotBlank() }.joinToString(" · "),
            timeAgo(a.issuedAt), tr("Warning").takeIf { a.severity == SameAlert.Severity.WARNING }) }
        TextButton(onClick = { Sdr.engine.clearAlerts() }) { Text(tr("Clear")) }
    }
}

// ---------------------------------------------------------------- mesh band

@Composable
private fun MeshTab(mine: Boolean, start: (Job) -> Unit) {
    val r by Sdr.engine.survey.collectAsState()
    var band by rememberSaveable { mutableStateOf(MeshBand.ALL.first().id) }; var width by rememberSaveable { mutableIntStateOf(250_000) }
    var picked by remember(band, width) { mutableStateOf<Slot?>(null) }
    val b = MeshBand.ALL.first { it.id == band }
    fun go() = start(Job.Survey(b, width))
    HbCard {
        Text(tr("See which parts of the LoRa band are busy where you are, and find a quieter frequency for your radios."))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { MeshBand.ALL.forEach { x -> FilterChip(x.id == band, { band = x.id; if (mine) start(Job.Survey(x, width)) }, { Text(tr(x.label)) }) } }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Channel width"), fontSize = 12.sp)
            listOf(62_500, 125_000, 250_000, 500_000).forEach { w -> FilterChip(w == width, { width = w; if (mine) start(Job.Survey(b, w)) }, { Text("%s kHz".format((w / 1000f).toString().removeSuffix(".0"))) }) }
        }
        if (!mine) StartButton("Check the band") { go() }
    }
    val res = r?.takeIf { it.band.id == band && it.width == width }
    if (res == null) { if (mine) Note(tr("Listening across the band…")); return }
    HbCard {
        Text(tr("Time in use"), fontWeight = FontWeight.SemiBold)
        SurveyBars(res, picked, MaterialTheme.colorScheme.primary, StPaulMeshPalette.Gold, MaterialTheme.colorScheme.onSurfaceVariant, MaterialTheme.colorScheme.outline.copy(alpha = .4f)) { picked = it }
        Note(tr("%d passes over the band. A dot marks the quietest places. Tap a bar for details.").format(res.sweeps))
        picked?.let { p -> res.slots.getOrNull(p.index - 1)?.let { x -> Text("${mhz(x.center)} MHz · " + tr("in use %s of the time").format(share(x.busy)) + " · " + tr("strongest %d dB").format(x.peakDb.toInt()), fontWeight = FontWeight.SemiBold) } }
        if (res.sweeps < 60) Note(tr("Mesh messages are short and rare. Leave it running for ten minutes or more for a fair picture."))
    }
    HbCard {
        Text(tr("Quietest here"), fontWeight = FontWeight.SemiBold)
        res.quietest().forEach { x -> Item("${mhz(x.center)} MHz", tr("in use %s of the time").format(share(x.busy))) }
        Text(tr("Where meshes usually are"), fontWeight = FontWeight.SemiBold)
        b.known.forEach { k -> res.at(k.hz)?.let { x -> Item(k.name, "${mhz(k.hz)} MHz", share(x.busy)) } }
        Note(tr("Everyone in a mesh must use the same frequency, so agree on a change together. Stay inside your country's band and its power and airtime limits."))
    }
}
private fun share(f: Float) = if (f <= 0f) "0%" else if (f < 0.01f) "<1%" else "%.0f%%".format(f * 100)

// ---------------------------------------------------------------- receiver settings

/** The receiver's own step nearest to [g]: a gain chosen on one receiver may not exist on another. */
private fun gainText(s: SdrState, g: Int): String {
    val near = s.info?.gains?.minByOrNull { kotlin.math.abs(it - g) } ?: g
    return if (s.info?.gainSteps == true) "${near / 10} / ${s.info!!.gains.last() / 10}" else "%.1f dB".format(near / 10f)
}

@Composable
private fun ReceiverSettings(s: SdrState) = HbFoldCard(tr("Receiver settings"), s.gain?.let { tr("Gain") + " " + gainText(s, it) } ?: tr("Automatic gain"), key = "sdr:settings") {
    val gains = s.info?.gains?.takeIf { it.isNotEmpty() } ?: org.highbridge.sdr.Rtl2832.GAINS.toList()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(tr("Automatic gain")); Note(tr("Turn off to set it by hand: less near strong transmitters, more for weak signals.")) }
        Switch(s.gain == null, { Sdr.setGain(if (it) null else gains[gains.size * 2 / 3]) })
    }
    s.gain?.let { g -> val at = gains.indices.minByOrNull { kotlin.math.abs(gains[it] - g) } ?: 0
        Text(gainText(s, gains[at])); Slider(at.toFloat(), { Sdr.setGain(gains[it.toInt().coerceIn(gains.indices)]) }, valueRange = 0f..(gains.size - 1).toFloat(), steps = maxOf(0, gains.size - 2)) }
    var ppm by remember { mutableStateOf(s.ppm.toString()) }
    OutlinedTextField(ppm, { t -> ppm = t.filterIndexed { i, c -> c.isDigit() || (c == '-' && i == 0) }.take(4); (if (ppm.isEmpty()) 0 else ppm.toIntOrNull())?.let { Sdr.setPpm(it.coerceIn(-200, 200)) } }, label = { Text(tr("Frequency correction (ppm)")) }, singleLine = true)
    var rate by remember { mutableIntStateOf(Sdr.engine.listenRate) }
    Text(tr("How much of the band to show"), fontSize = 13.sp)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf(240_000 to "240 kHz", 960_000 to "960 kHz", 1_920_000 to "1.9 MHz").forEach { (r, l) -> FilterChip(rate == r, { Sdr.setRate(r); rate = r }, { Text(l) }) } }
    Note(tr("Wider uses more battery."))
    if (s.running && s.info?.biasTee == true) Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(tr("Antenna power (bias tee)")); Note(tr("Sends %s V up the antenna cable for an amplifier. Leave off with a plain antenna: some short the cable, which can damage the dongle.").format("%.1f".format(s.info?.biasVolts ?: 4.5f))) }
        Switch(s.biasTee, { Sdr.engine.setBiasTee(it) })
    }
}
