// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.highbridge.app.aprs.CallsignLookup
import org.highbridge.app.pro.Geo
import org.highbridge.app.pro.LineOfSight
import org.highbridge.app.pro.LinkBudget
import org.highbridge.app.pro.Zambretti
import org.highbridge.app.ui.theme.protocolColor
import org.highbridge.core.protocol.LoRaAirtime
import org.highbridge.core.protocol.MeshCorePresets
import org.highbridge.core.protocol.MeshtasticModemPreset
import org.highbridge.core.protocol.ProtocolType
import kotlin.math.PI
import org.highbridge.app.ui.KitGroup
import org.highbridge.app.ui.KitTool
import kotlin.math.cos
import kotlin.math.sin

private fun kit(g: KitGroup) = KitTool.entries.filter { it.group == g }.map { it.title }

/** The desktop tools, grouped the same way as the phone's Field tools. */
internal val DESKTOP_TOOL_GROUPS = listOf(
    "Mesh check-up" to org.highbridge.app.ui.CheckTool.entries.map { it.title },
    "Plan and watch" to listOf("Site planner", "Horizon view", "Mesh health"),
    "Safety and messages" to kit(KitGroup.SAFETY) + "Automations",
    "Maps and navigation" to listOf("GPX tracks", "Geofences", "Weather") + kit(KitGroup.MAPS),
    "Coverage and signal" to listOf("Range", "Line of sight", "Airtime", "RF lab") + kit(KitGroup.SIGNAL),
    "Network insight" to listOf("Network map", "Diagnostics", "Packet monitor") + kit(KitGroup.NETWORK),
    "Ham radio" to listOf("Ham tools", "Morse code", "Net control", "QSO log"),
)

@Composable
fun ToolsScreen(hub: Hub, showMap: () -> Unit = {}) {
    // One menu down the side, in groups, instead of a row of fourteen tabs.
    var tool by remember { mutableStateOf(DesktopCheckup.wanted ?: DESKTOP_TOOL_GROUPS.first().second.first()) }
    LaunchedEffect(tool) { DesktopCheckup.wanted = tool }
    Column(Modifier.fillMaxSize()) {
        ScreenTitle("Tools", "Automations, coverage planning, a map of your mesh, and a few radio extras.")
        Row(Modifier.fillMaxSize()) {
            Column(Modifier.width(230.dp).fillMaxHeight().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(start = 16.dp, end = 8.dp, bottom = 16.dp)) {
                DESKTOP_TOOL_GROUPS.forEach { (group, tools) ->
                    GroupHeading(group)
                    tools.forEach { t ->
                        NavigationDrawerItem(label = { Text(t) }, selected = tool == t, onClick = { tool = t },
                            modifier = Modifier.height(40.dp), shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                    }
                }
            }
            VerticalDivider()
            Box(Modifier.weight(1f)) {
                ScrollPage {
                    when (tool) {
                        in DesktopCheckup.TOOLS -> CheckupTool(hub, tool, showMap) { tool = it }
                        in KIT_TITLES -> KitToolCard(hub, tool)
                        "Automations" -> AutomationsTool(hub)
                        "Range" -> RangeTool()
                        "Line of sight" -> LineOfSightTool(hub)
                        "Network map" -> TopologyTool(hub)
                        "Weather" -> WeatherTool(hub)
                        "Ham tools" -> HamTools(hub)
                        "Morse code" -> MorseTool()
                        "Airtime" -> AirtimeTool(hub)
                        "GPX tracks" -> NodeTrackTool(hub)
                        "Geofences" -> GeofenceTool(hub)
                        "RF lab" -> RfLab()
                        "Net control" -> org.highbridge.app.pro.field.NetDesk(java.io.File(hub.store.dir, "net-roster.json")) { net ->
                            var status by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
                            androidx.compose.material3.OutlinedButton(onClick = {
                                val out = saveFile("Export reminder", "highbridge-net.ics") ?: return@OutlinedButton
                                status = runCatching { out.writeText(net.calendar()); "Reminder saved" }.getOrElse { "Could not save reminder" }
                            }) { androidx.compose.material3.Text("Export reminder") }
                            if (status.isNotEmpty()) androidx.compose.material3.Text(status)
                        }
                        "QSO log" -> QsoLogTool(hub)
                        "Diagnostics" -> MeshDiagnosticsTool(hub)
                        else -> PacketMonitorTool(hub)
                    }
                }
            }
        }
    }
}

private fun d(s: String) = s.trim().replace(',', '.').toDoubleOrNull()

@Composable
private fun DField(label: String, value: String, width: Int = 170, onChange: (String) -> Unit) =
    OutlinedTextField(value, { onChange(it.filter { c -> c.isDigit() || c == '.' || c == '-' || c == ',' }.take(12)) }, Modifier.width(width.dp), singleLine = true, label = { Text(label) })

// ---------- Range estimate ----------

private data class RadioMode(val label: String, val params: LoRaAirtime.Params, val freqMhz: Double)

private val MODES: List<RadioMode> = MeshtasticModemPreset.entries.map { RadioMode("Meshtastic ${it.label}", LoRaAirtime.forPreset(it), 906.875) } +
    MeshCorePresets.ALL.map { RadioMode("MeshCore ${it.name}", LoRaAirtime.forMeshCore(it), it.frequencyMHz) }

@Composable
internal fun RangeTool() {
    var mode by remember { mutableStateOf(MODES.first { it.label.contains("Medium Fast") }) }
    var tx by remember { mutableStateOf("22") }
    var g1 by remember { mutableStateOf("2.15") }
    var g2 by remember { mutableStateOf("2.15") }
    var loss by remember { mutableStateOf("0.5") }
    var h1 by remember { mutableStateOf("10") }
    var h2 by remember { mutableStateOf("1.5") }
    var terrain by remember { mutableStateOf(LinkBudget.Terrain.entries[1]) }
    SectionCard("Range estimate", "A rough guess at how far two radios can talk, from the link budget, terrain and the radio horizon. Hills and buildings in between matter most: check them with Line of sight.") {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Picker("Radio settings", MODES.map { it to it.label }, mode) { mode = it }
            Picker("Terrain", LinkBudget.Terrain.entries.map { it to it.label }, terrain) { terrain = it }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            DField("Transmit power (dBm)", tx) { tx = it }; DField("Cable loss (dB)", loss) { loss = it }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            DField("Antenna gain, yours (dBi)", g1, 200) { g1 = it }; DField("Antenna gain, theirs (dBi)", g2, 200) { g2 = it }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            DField("Your antenna height (m)", h1, 200) { h1 = it }; DField("Their antenna height (m)", h2, 200) { h2 = it }
        }
        val r = runCatching {
            LinkBudget.predict(d(tx)!!, d(g1)!!, d(g2)!!, d(loss)!!, mode.params.sf, mode.params.bandwidthHz, mode.freqMhz, d(h1)!!, d(h2)!!, terrain)
        }.getOrNull()
        if (r == null) Text("Fill in every box with a number.", color = MaterialTheme.colorScheme.error)
        else {
            Text("About %.1f km (%.1f miles)".format(r.rangeKm, r.rangeKm / 1.609), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Text(if (r.limitedByHorizon) "Limited by the curve of the earth: raise an antenna to reach farther." else "Limited by signal strength over this terrain.")
            Text("Link budget %.0f dB · receiver sensitivity %.0f dBm · radio horizon %.1f km · in open air %.0f km".format(r.budgetDb, r.sensitivityDbm, r.horizonKm, r.freeSpaceKm),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ---------- Line of sight ----------

@Composable
internal fun LineOfSightTool(hub: Hub) {
    val settings by hub.store.settings.collectAsState()
    val positions by hub.positions.collectAsState()
    val nodes by hub.nodes.collectAsState()
    val scope = rememberCoroutineScope()
    var lat1 by remember { mutableStateOf(settings.homeLat?.toString() ?: "") }
    var lon1 by remember { mutableStateOf(settings.homeLon?.toString() ?: "") }
    var lat2 by remember { mutableStateOf("") }
    var lon2 by remember { mutableStateOf("") }
    var h1 by remember { mutableStateOf("10") }
    var h2 by remember { mutableStateOf("2") }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Result<LineOfSight.Profile>?>(null) }
    SectionCard("Line of sight", "Checks the ground between two places for hills that block the signal, using elevation data from Open-Meteo (needs the internet).") {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            DField("From latitude", lat1) { lat1 = it }; DField("From longitude", lon1) { lon1 = it }; DField("Antenna height (m)", h1, 160) { h1 = it }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            DField("To latitude", lat2) { lat2 = it }; DField("To longitude", lon2) { lon2 = it }; DField("Antenna height (m)", h2, 160) { h2 = it }
        }
        val withPos = positions.entries.filter { nodes[it.key] != null }.sortedBy { nodes[it.key]?.longName }
        if (withPos.isNotEmpty()) Picker("Or pick a node for \"To\"", withPos.map { it.key to (nodes[it.key]?.longName?.ifBlank { null } ?: it.key.substringAfter(':')) }, "") { k ->
            positions[k]?.let { lat2 = "%.5f".format(it.lat); lon2 = "%.5f".format(it.lon) }
        }
        Button(enabled = !busy && listOf(lat1, lon1, lat2, lon2, h1, h2).all { d(it) != null }, onClick = {
            busy = true
            scope.launch {
                result = LineOfSight.profile(d(lat1)!!, d(lon1)!!, d(lat2)!!, d(lon2)!!, d(h1)!!, d(h2)!!, 915.0)
                busy = false
            }
        }) { Text(if (busy) "Checking…" else "Check") }
        result?.onFailure { Text("Couldn't get elevation data: ${it.message}", color = MaterialTheme.colorScheme.error) }
        result?.getOrNull()?.let { p ->
            val ok = p.clear && p.fresnelClearance >= 0.6
            Text(when {
                ok -> "Clear: the path stays above the ground with room to spare."
                p.clear -> "Barely clear: the ground comes close to the path (%.0f%% of the Fresnel zone free). Expect a weaker signal.".format(p.fresnelClearance.coerceAtLeast(0.0) * 100)
                else -> "Blocked: the ground rises %.0f m above the straight line about %.1f km along.".format(p.worstBlockM, p.worstAtM / 1000)
            }, fontWeight = FontWeight.SemiBold, color = if (ok) Color(0xFF2E7D32) else if (p.clear) Color(0xFFB26A00) else MaterialTheme.colorScheme.error)
            Text("Distance %.1f km".format(p.distanceM / 1000), style = MaterialTheme.typography.bodySmall)
            ProfileChart(p)
        }
    }
}

@Composable
private fun ProfileChart(p: LineOfSight.Profile) {
    val ground = Color(0xFF8D6E63); val beam = Color(0xFF1565C0); val fres = Color(0x551565C0)
    Canvas(Modifier.fillMaxWidth().height(180.dp)) {
        val pts = p.points
        if (pts.size < 2) return@Canvas
        val lo = pts.minOf { minOf(it.groundM, it.losM - it.fresnelM) } - 5
        val hi = pts.maxOf { maxOf(it.groundM, it.losM + it.fresnelM) } + 5
        fun x(dm: Double) = (dm / p.distanceM * size.width).toFloat()
        fun y(h: Double) = (size.height * (1 - (h - lo) / (hi - lo))).toFloat()
        val g = Path().apply { moveTo(0f, size.height); pts.forEach { lineTo(x(it.distM), y(it.groundM)) }; lineTo(size.width, size.height); close() }
        drawPath(g, ground.copy(alpha = 0.6f))
        val top = Path(); val bottom = Path()
        pts.forEachIndexed { i, q -> if (i == 0) { top.moveTo(x(q.distM), y(q.losM + q.fresnelM)); bottom.moveTo(x(q.distM), y(q.losM - q.fresnelM)) } else { top.lineTo(x(q.distM), y(q.losM + q.fresnelM)); bottom.lineTo(x(q.distM), y(q.losM - q.fresnelM)) } }
        drawPath(top, fres, style = Stroke(1.5f)); drawPath(bottom, fres, style = Stroke(1.5f))
        drawLine(beam, Offset(x(pts.first().distM), y(pts.first().losM)), Offset(x(pts.last().distM), y(pts.last().losM)), strokeWidth = 2.5f)
    }
    Text("Brown: the ground. Blue line: the straight path between antennas; the faint lines show the Fresnel zone, which should stay mostly clear.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

// ---------- Topology ----------

@Composable
internal fun TopologyTool(hub: Hub) {
    val nodes by hub.nodes.collectAsState()
    val routes by hub.routes.collectAsState()
    val radios by hub.radios.collectAsState()
    var hours by remember { mutableStateOf(24) }
    val measurer = rememberTextMeasurer()
    val now = System.currentTimeMillis()
    val shown = nodes.filter { now - it.value.lastHeardMs < hours * 3_600_000L }
    SectionCard("Network map", "Every node heard recently, placed by how many hops away it is: the inner ring hears you directly. Lines show routes found with Traceroute (on a node's details).") {
        Picker("Heard in the last", listOf(1 to "hour", 6 to "6 hours", 24 to "day", 168 to "week"), hours) { hours = it }
        if (shown.isEmpty()) { Text("No nodes heard in that time.", color = MaterialTheme.colorScheme.onSurfaceVariant); return@SectionCard }
        val labelStyle = TextStyle(fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface)
        val ringColor = MaterialTheme.colorScheme.outlineVariant
        val meColor = MaterialTheme.colorScheme.primary
        val colors = ProtocolType.entries.associateWith { protocolColor(it) }
        Canvas(Modifier.fillMaxWidth().height(560.dp)) {
            val c = Offset(size.width / 2, size.height / 2)
            val maxHop = (shown.values.maxOf { it.hopsAway.coerceIn(0, 7) } + 1).coerceAtLeast(1)
            val ringStep = minOf(size.width, size.height) / 2 / (maxHop + 0.5f)
            for (r in 1..maxHop) drawCircle(ringColor, ringStep * r, c, style = Stroke(1f))
            val place = HashMap<String, Offset>()
            shown.entries.groupBy { it.value.hopsAway.coerceIn(0, 7) }.forEach { (hop, list) ->
                list.sortedBy { it.key }.forEachIndexed { i, e ->
                    val a = 2 * PI * i / list.size + hop * 0.4
                    place[e.key] = c + Offset((cos(a) * ringStep * (hop + 1)).toFloat(), (sin(a) * ringStep * (hop + 1)).toFloat())
                }
            }
            routes.values.forEach { r ->
                val chain = listOf<String?>(null) + r.hops.map { "${r.protocol.name}:$it" } + "${r.protocol.name}:${r.destId}"
                chain.zipWithNext().forEachIndexed { i, (a, b) ->
                    val pa = if (a == null) c else place[a] ?: return@forEachIndexed
                    val pb = place[b] ?: return@forEachIndexed
                    val snr = r.snrTowards.getOrNull(i)
                    drawLine(when { snr == null -> Color.Gray; snr > 0 -> Color(0xFF2E7D32); snr > -10 -> Color(0xFFF9A825); else -> Color(0xFFC62828) }, pa, pb, strokeWidth = 2f)
                }
            }
            drawCircle(meColor, 10f, c)
            drawText(measurer, "You", c + Offset(12f, -8f), labelStyle)
            shown.forEach { (k, n) ->
                val o = place[k] ?: return@forEach
                drawCircle(colors.getValue(n.protocol), 7f, o)
                drawText(measurer, (n.shortName.ifBlank { n.longName }.ifBlank { n.id }).take(10), o + Offset(9f, -7f), labelStyle)
            }
        }
        Text("${shown.size} nodes · ${radios.keys.joinToString { Hub.label(it) }}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ---------- Weather ----------

@Composable
internal fun WeatherTool(hub: Hub) {
    val telemetry by hub.telemetry.collectAsState()
    val nodes by hub.nodes.collectAsState()
    val withPressure = telemetry.filter { (_, l) -> l.any { it.pressureHpa != null } }
    var key by remember { mutableStateOf<String?>(null) }
    var alt by remember { mutableStateOf("250") }
    SectionCard("Weather forecast", "A simple forecast from air pressure and how it's changing (the Zambretti method), using a node with a pressure sensor. Good for the next 12 hours or so; no internet needed.") {
        if (withPressure.isEmpty()) { Text("No node has sent air pressure yet. Nodes with a BME280 or similar sensor and environment telemetry turned on send it.", color = MaterialTheme.colorScheme.onSurfaceVariant); return@SectionCard }
        val k = key?.takeIf { it in withPressure } ?: withPressure.keys.first()
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Picker("Node", withPressure.keys.map { it to (nodes[it]?.longName?.ifBlank { null } ?: it.substringAfter(':')) }, k) { key = it }
            DField("Its altitude (m)", alt, 150) { alt = it }
        }
        val readings = withPressure[k].orEmpty().filter { it.pressureHpa != null }
        val last = readings.last()
        val ago3h = readings.lastOrNull { last.timeMs - it.timeMs >= 2.5 * 3_600_000 }
        val sea = Zambretti.seaLevel(last.pressureHpa!!.toDouble(), d(alt) ?: 0.0, last.temperatureC?.toDouble() ?: 15.0)
        val trend = ago3h?.let { Zambretti.trendOf((last.pressureHpa - it.pressureHpa!!) * 3.0 * 3_600_000 / (last.timeMs - it.timeMs)) } ?: Zambretti.Trend.STEADY
        val month = java.time.LocalDate.now().monthValue
        Text(Zambretti.forecast(sea, trend, month in 4..9), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        Text("Sea-level pressure %.1f hPa (%.2f inHg), %s".format(sea, sea * 0.02953, when (trend) { Zambretti.Trend.RISING -> "rising"; Zambretti.Trend.FALLING -> "falling"; else -> "steady" }) +
            if (ago3h == null) " (needs about 3 hours of readings to see the trend)" else "", style = MaterialTheme.typography.bodySmall)
        Spark("Pressure hPa", readings.map { it.pressureHpa!! }, Color(0xFF6A1B9A))
    }
}

// ---------- Ham tools ----------

@Composable
internal fun HamTools(hub: Hub) {
    val settings by hub.store.settings.collectAsState()
    val scope = rememberCoroutineScope()
    HamReferenceTools()
    SectionCard("Grid square", "Maidenhead locator, used by hams to say roughly where they are, with the MGRS and UTM grids search-and-rescue teams use.") {
        var lat by remember { mutableStateOf(settings.homeLat?.toString() ?: "") }
        var lon by remember { mutableStateOf(settings.homeLon?.toString() ?: "") }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { DField("Latitude", lat) { lat = it }; DField("Longitude", lon) { lon = it } }
        val la = d(lat); val lo = d(lon)
        if (la != null && lo != null && la in -90.0..90.0 && lo in -180.0..180.0) SelectionContainer {
            Column {
                RawText(Geo.maidenhead(la, lo, 8), style = MaterialTheme.typography.headlineSmall, fontFamily = FontFamily.Monospace)
                Geo.mgrs(la, lo)?.let { RawText("MGRS $it", fontFamily = FontFamily.Monospace) }
                Geo.utm(la, lo)?.let { RawText("UTM $it", fontFamily = FontFamily.Monospace) }
            }
        }
    }
    SectionCard("Call sign lookup", "US call signs from the FCC (callook.info), others from HamDB. Needs the internet.") {
        var call by remember { mutableStateOf("") }
        var out by remember { mutableStateOf<String?>(null) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(call, { call = it.uppercase().filter { c -> c.isLetterOrDigit() || c == '/' }.take(10) }, Modifier.width(200.dp), singleLine = true, label = { Text("Call sign") })
            OutlinedButton(enabled = call.length >= 3, onClick = { scope.launch {
                out = CallsignLookup.lookup(call).fold({ i -> listOfNotNull(i.call, i.name, CallsignLookup.className(i.licenseClass)?.let { "$it class" }, i.place, i.grid?.let { "grid $it" }, i.expires?.let { "expires $it" }).joinToString(" · ") },
                    { "Not found: ${it.message}" })
            } }) { Text("Look up") }
        }
        out?.let { SelectionContainer { Text(it) } }
    }
    SectionCard("ATAK and WinTAK", "Shows mesh nodes that share a position as markers in ATAK or WinTAK on this network (Cursor-on-Target over UDP multicast 239.2.3.1:6969), refreshed every 30 seconds.") {
        Toggle("Send node positions to TAK", settings.atak) { v -> hub.store.updateSettings { it.copy(atak = v) } }
    }
}

// ---------- Morse ----------

// ---------- Airtime ----------

@Composable
internal fun AirtimeTool(hub: Hub) {
    val radios by hub.radios.collectAsState()
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(5_000); tick++ } }
    SectionCard("Airtime", "How much of the last hour each radio spent transmitting, as the radio reports it. In the US there's no legal limit, but a busy channel hurts everyone: under 10% is polite. In Europe the limit is usually 10%.") {
        if (radios.isEmpty()) Text("Connect a radio first.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        key(tick) {
            radios.keys.filter { it == ProtocolType.MESHTASTIC || it == ProtocolType.MESHCORE }.forEach { p ->
                val pct = hub.airtimePercent(p)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(Hub.label(p), Modifier.width(120.dp))
                    LinearProgressIndicator(progress = { (pct / 10).toFloat().coerceIn(0f, 1f) }, Modifier.width(300.dp))
                    Spacer(Modifier.width(10.dp)); Text("%.2f%%".format(pct))
                }
            }
        }
    }
}


// A local, opt-in track of position changes reported by one radio node.
// Keep this tool open while recording; no system location permissions or uploads.
@Composable
private fun NodeTrackTool(hub: Hub) {
    val nodes by hub.nodes.collectAsState()
    val available = nodes.filterValues { it.latitude != null && it.longitude != null }
    var selected by remember { mutableStateOf("") }
    var recording by remember { mutableStateOf(false) }
    var count by remember { mutableStateOf(0) }
    var last by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var result by remember { mutableStateOf("") }
    val recorder = remember { org.highbridge.app.pro.GpxTrackRecorder() }
    val node = nodes[selected]
    LaunchedEffect(recording, selected, node?.latitude, node?.longitude) {
        if (recording) {
            val lat = node?.latitude
            val lon = node?.longitude
            if (lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0 &&
                (lat != 0.0 || lon != 0.0) && last != (lat to lon) && count < 100_000) {
                recorder.record(lat, lon)
                last = lat to lon
                count = recorder.count()
            }
            if (count >= 100_000) recording = false
        }
    }
    SectionCard("GPX node track", "Record positions reported by one mesh node while this tab is open. Export before leaving the tab; the track stays in memory until you save it. Only record nodes you have permission to track.") {
        if (!recording && count == 0) Picker("Node", listOf("" to "Choose a node") +
            available.entries.map { it.key to (it.value.longName + " · " + it.value.protocol.name) }, selected) { selected = it }
        else Text("Node: " + (node?.longName ?: selected))
        Text("$count track points")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(enabled = selected in available && !recording, onClick = { recording = true }) { Text("Record") }
            OutlinedButton(enabled = recording, onClick = { recording = false }) { Text("Stop") }
            OutlinedButton(enabled = !recording && count > 0, onClick = {
                val file = saveFile("Save GPX track", "highbridge-track.gpx") ?: return@OutlinedButton
                result = runCatching { file.writeText(recorder.exportGpx(node?.longName ?: "Highbridge Track")); "Saved " + file.name }
                    .getOrElse { "Could not save track: " + it.message }
            }) { Text("Export GPX") }
            OutlinedButton(enabled = !recording && count > 0, onClick = {
                recorder.clear(); count = 0; last = null; result = ""
            }) { Text("Clear") }
        }
        if (result.isNotBlank()) Text(result)
    }
}
