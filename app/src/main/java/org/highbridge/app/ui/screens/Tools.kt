// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui.screens

import org.highbridge.app.ui.tr
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Terrain
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SettingsInputAntenna

import org.highbridge.app.ui.toast
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.launch
import org.highbridge.app.HighbridgeApp
import org.highbridge.app.LocalNav
import org.highbridge.app.data.GeofenceEntity
import org.highbridge.app.pro.AtakCotBridge
import org.highbridge.app.pro.Geo
import org.highbridge.app.pro.GpxTrackRecorder
import org.highbridge.app.pro.TopologyBuilder
import org.highbridge.app.pro.TrackPoint
import org.highbridge.app.pro.Zambretti
import org.highbridge.app.radio.toMeshNode
import org.highbridge.app.ui.HbCard
import org.highbridge.app.ui.HbHeader
import org.highbridge.app.ui.SectionLabel
import org.highbridge.app.ui.theme.StPaulMeshPalette
import org.highbridge.app.ui.theme.protocolColorOf
import org.highbridge.app.ui.timeAgo
import org.highbridge.app.ui.Gap
import java.io.File
import java.util.Calendar
import kotlin.math.cos
import kotlin.math.sin

/** Field tools, in groups that open like menus, with a search and the tools you used last on top. */
val FIELD_TOOL_GROUPS: List<org.highbridge.app.ui.MenuGroup> get() {
    fun e(route: String, title: String, sub: String, keys: String = "") = org.highbridge.app.ui.MenuEntry(route, title, sub, keys)
    fun kit(g: org.highbridge.app.ui.KitGroup) = org.highbridge.app.ui.KitTool.entries.filter { it.group == g }.map { e(it.route, it.title, it.subtitle, it.keywords) }
    return listOf(
        org.highbridge.app.ui.MenuGroup("checkup", "Mesh check-up", "Test your MeshCore radio, the repeaters around you and your messages",
            org.highbridge.app.ui.CheckTool.entries.map { e(it.route, it.title, it.subtitle, it.keywords + " meshcore") }),
        org.highbridge.app.ui.MenuGroup("plan", "Plan and watch", "Where a repeater should go, and how the mesh is doing", listOf(
            e("siteplan", "Site planner", "Score a place, find a better one, or a spot for a relay", "repeater location terrain score relay compare"),
            e("horizon", "Horizon view", "Which repeaters stand above the hills around you", "skyline line of sight camera"),
            e("meshhealth", "Mesh health", "Which repeaters are up, and alerts when one goes quiet", "analyzer observers down alert watch map corescope"),
        )),
        org.highbridge.app.ui.MenuGroup("safety", "Safety and messages", "Check in, call for help, find and automate messages", listOf(
            e("checkin", "Check-in & SOS", "One tap to tell everyone you're OK, or that you need help", "emergency help ok"),
            e("search", "Search messages", "Find any message on any network", "find"),
            e("automations", "Automations", "Scheduled messages, keyword replies and webhooks such as IFTTT", "schedule webhook ifttt auto reply"),
            e("ringtones", "Ringtones", "Tunes for your radio's buzzer and this phone's message alerts", "rtttl buzzer tune sound"),
        ) + kit(org.highbridge.app.ui.KitGroup.SAFETY)),
        org.highbridge.app.ui.MenuGroup("maps", "Maps and navigation", "Where you are, where you've been and what's around you", listOf(
            e("geofences", "Geofences", "Alerts when a node leaves an area or drifts off a trail", "fence area trail alert"),
            e("tracks", "GPX tracks", "Record where you went and export GPX 1.1", "gpx record trail"),
            e("ar", "AR view", "Point the camera to see nodes, pins and landmarks; drop a pin ahead", "camera augmented reality"),
            e("rangefinder", "Rangefinder", "How far away and how tall something is, using the camera and the phone's tilt", "distance height"),
            e("weather", "Barometer forecast", "Offline Zambretti forecast from pressure", "weather pressure"),
        ) + kit(org.highbridge.app.ui.KitGroup.MAPS)),
        org.highbridge.app.ui.MenuGroup("coverage", "Coverage and signal", "How far your radios reach, and how much airtime you use", listOf(
            e("wardrive", "Wardriving", "Map where Meshtastic and MeshCore reach, live on stpaulmesh.com", "coverage map drive"),
            e("rangetest", "Range test", "Ping, log signal by location, see a heatmap", "heatmap ping"),
            e("simulation", "Mesh simulation", "Try a virtual bridge, packet loss and moving nodes without a radio", "virtual lab offline simulator"),
            e("monitor", "Receive monitor", "Chart signal strength and export public packet metadata", "packet capture jsonl rssi"),
            e("diagnostics", "Node diagnostics", "Freeze a snapshot, filter weak nodes and export CSV", "battery signal health report"),
            e("rflab", "RF calculators", "Antenna lengths, EIRP, SWR, path loss, Fresnel clearance and battery life", "power watts dbm coax horizon runtime"),
            e("predict", "Coverage prediction", "How far an antenna should reach, from height, power and gain", "antenna link budget"),
            e("los", "Line of sight", "Hills and the earth's curve between you and a node", "terrain fresnel"),
            e("airtime", "Airtime meter", "How much of the legal duty cycle you've used", "duty cycle"),
        ) + kit(org.highbridge.app.ui.KitGroup.SIGNAL)),
        org.highbridge.app.ui.MenuGroup("network", "Network insight", "Who hears whom, and what your radio hears", listOf(
            e("topology", "Topology graph", "Who hears whom, by hops and signal, without GPS", "graph hops"),
            e("packetlog", "Packet log (MeshCore)", "Every packet your radio hears, live: type, route, repeaters and signal", "rx log sniffer"),
            e("discover", "Discover (MeshCore)", "Adverts heard nearby, with one tap to add them", "adverts contacts nearby"),
        ) + kit(org.highbridge.app.ui.KitGroup.NETWORK)),
        org.highbridge.app.ui.MenuGroup("sdr", "Radio waves", "Listen to the air with a USB receiver or this phone's own radios", listOf(
            e("sdr", "Software radio", "Listen, scan and see the band; aircraft, ships, sensors and weather alerts", "sdr rtl-sdr dongle hackrf portapack mayhem airspy spectrum waterfall fm am ssb scanner ads-b ais noaa receiver"),
            e("sdr?tab=MESH", "Mesh band check", "Find a quieter LoRa frequency, with a USB receiver", "lora busy frequency survey noise"),
            e("phoneradios", "This phone's radios", "Wi-Fi, Bluetooth, cell towers and GPS satellites around you", "wifi bluetooth cell tower gps satellite signal finder"),
        )),
        org.highbridge.app.ui.MenuGroup("ham", "Ham radio", "APRS, call signs and Morse code", listOf(
            e("hamref", "Ham reference", "Grid distance and bearing, phonetic alphabet and Q codes", "maidenhead navigation rst"),
            e("netcontrol", "Net control", "Check in stations, track traffic and find live nets", "ham radio nets roster allstar echolink dmr m17 p25 ysf"),
            e("qsolog", "Contact logbook", "Log radio contacts locally and export ADIF", "qso ham logs callsign"),
            e("aprs", "APRS", "Ham radio positions and messages: internet, TNC, beacons and a mesh gateway", "aprs-is tnc kiss"),
            e("callsign", "Call sign lookup", "Who holds a ham radio call sign, with grid square and license class", "fcc license qrz"),
            e("morse", "Morse code", "Translate, play as sound, light or vibration, and key Morse", "cw"),
        )),
        org.highbridge.app.ui.MenuGroup("links", "Links to other apps", "ATAK and Reticulum pages", listOf(
            e("atak", "ATAK bridge", "Send node positions to ATAK as Cursor on Target", "tak cot itak wintak"),
            e("micron", "NomadNet browser", "Read Micron pages from Reticulum nodes", "reticulum nomadnet micron"),
        ).filter { it.route != "micron" || org.highbridge.app.rns.ReticulumSupport.AVAILABLE }),
    )
}

@Composable
fun ToolsScreen() {
    val nav = LocalNav.current
    val app = HighbridgeApp.instance
    val groups = remember { FIELD_TOOL_GROUPS }
    val recentStored by app.prefs.recentTools.collectAsState()
    var query by remember { mutableStateOf("") }
    fun open(route: String) { app.prefs.setRecentTools(org.highbridge.app.ui.GroupedMenu.pushRecent(app.prefs.recentTools.value, route)); nav.navigate(route) }
    val found = org.highbridge.app.ui.GroupedMenu.search(groups, query)
    val recent = org.highbridge.app.ui.GroupedMenu.recent(groups, recentStored)
    LazyColumn(Modifier.fillMaxSize()) {
        item { HbHeader(tr("Field tools"), tr("Work offline, anywhere"), onBack = { nav.popBackStack() }) }
        item {
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp), singleLine = true,
                placeholder = { Text(tr("Search tools")) },
                leadingIcon = { androidx.compose.material3.Icon(Icons.Filled.Search, null) },
                trailingIcon = { if (query.isNotEmpty()) TextButton(onClick = { query = "" }) { Text(tr("Clear")) } })
        }
        if (query.isNotBlank()) {
            if (found.isEmpty()) item { Text(tr("No tool matches that."), Modifier.padding(20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(found, key = { "f:" + it.route }) { t -> ToolRow(t) { open(t.route) } }
        } else {
            if (recent.isNotEmpty()) {
                item { SectionLabel(tr("Used lately")) }
                item {
                    androidx.compose.foundation.lazy.LazyRow(contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(recent, key = { "r:" + it.route }) { t -> androidx.compose.material3.AssistChip(onClick = { open(t.route) }, label = { Text(tr(t.title)) }) }
                    }
                }
            }
            item { SectionLabel(tr("All tools")) }
            items(groups, key = { "g:" + it.key }) { g ->
                Column(Modifier.padding(horizontal = 20.dp, vertical = 5.dp)) {
                    HbCard {
                        org.highbridge.app.ui.CollapsibleSection(tr(g.title), org.highbridge.app.ui.GroupedMenu.summary(g), key = "tools:" + g.key,
                            titleStyle = MaterialTheme.typography.titleMedium,
                            leading = { ToolGroupIcon(g.key) }) {
                            g.entries.forEachIndexed { i, t ->
                                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                                ToolRow(t, inset = false) { open(t.route) }
                            }
                        }
                    }
                }
            }
            item { Gap(16) }
        }
    }
}

@Composable
private fun ToolRow(t: org.highbridge.app.ui.MenuEntry, inset: Boolean = true, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = if (inset) 20.dp else 4.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(tr(t.title), fontWeight = FontWeight.Bold); Text(tr(t.subtitle), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        androidx.compose.material3.Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A coloured tile with an icon for each group, so the closed list is quick to scan. */
@Composable
private fun ToolGroupIcon(key: String) {
    val icons = Icons.Filled
    val dark = org.highbridge.app.ui.isDarkUi
    val (icon, color) = when (key) {
        "checkup" -> icons.NetworkCheck to MaterialTheme.colorScheme.primary
        "plan" -> icons.Terrain to (if (dark) StPaulMeshPalette.NightAmber else StPaulMeshPalette.Bronze)
        "safety" -> icons.HealthAndSafety to (if (dark) StPaulMeshPalette.BrickLight else StPaulMeshPalette.SchmidtBrick)
        "maps" -> icons.Explore to (if (dark) StPaulMeshPalette.NightWave else StPaulMeshPalette.Wave)
        "coverage" -> icons.CellTower to (if (dark) StPaulMeshPalette.NightAmber else StPaulMeshPalette.Bronze)
        "network" -> icons.Hub to (if (dark) StPaulMeshPalette.MeshCoreDark else StPaulMeshPalette.MeshCore)
        "ham" -> icons.SettingsInputAntenna to (if (dark) StPaulMeshPalette.AprsDark else StPaulMeshPalette.Aprs)
        else -> icons.Link to MaterialTheme.colorScheme.primary
    }
    Box(Modifier.size(40.dp).background(color.copy(alpha = 0.18f), RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
        androidx.compose.material3.Icon(icon, null, tint = color)
    }
}

@Composable
fun CheckInScreen() {
    val app = HighbridgeApp.instance
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val radios by app.radios.radios.collectAsState()
    var confirmSos by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        HbHeader(tr("Check-in & SOS"), tr("Sends on channel 0 of every connected radio"), onBack = { nav.popBackStack() })
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(if (radios.isEmpty()) "Connect a radio first." else "Will send through ${radios.keys.joinToString { it.shortTag }}, with your location if the phone has one.")
            Button(onClick = { scope.launch { val s = app.radios.broadcastStatus(false); ctx.toast(if (s.isEmpty()) "Nothing sent" else "Check-in sent on ${s.joinToString()}", long = true) } },
                Modifier.fillMaxWidth().height(64.dp), enabled = radios.isNotEmpty()) { Text(tr("I'm OK — check in"), fontSize = 18.sp) }
            Button(onClick = { if (confirmSos) { confirmSos = false; scope.launch { val s = app.radios.broadcastStatus(true); ctx.toast("SOS sent on ${s.joinToString()}", long = true) } } else confirmSos = true },
                Modifier.fillMaxWidth().height(64.dp), enabled = radios.isNotEmpty(), colors = ButtonDefaults.buttonColors(containerColor = StPaulMeshPalette.Danger)) {
                Text(if (confirmSos) "Tap again to send SOS" else "SOS — I need help", fontSize = 18.sp)
            }
            Text(tr("An SOS is a message to everyone on the mesh. It does not call emergency services. Call 911 (or your local number) if you can."),
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(tr(org.highbridge.app.ui.SOS_NOTE), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun TopologyScreen() {
    val app = HighbridgeApp.instance
    val nav = LocalNav.current
    val nodes by app.db.dao().nodes().collectAsState(emptyList())
    val routes by app.db.dao().routes().collectAsState(emptyList())
    val radios by app.radios.radios.collectAsState()
    val stale by app.prefs.staleMinutes.collectAsState()
    val myIds = radios.mapNotNull { (p, r) -> r.myNodeId.value?.let { p.name to it } }.toMap()
    val graph = remember(nodes, routes, myIds) { TopologyBuilder.build(myIds, nodes, routes, stale * 60_000L) }
    val measurer = rememberTextMeasurer()
    val ink = MaterialTheme.colorScheme.onSurface
    val ringColor = MaterialTheme.colorScheme.outline
    Column(Modifier.fillMaxSize()) {
        HbHeader(tr("Topology"), tr("Rings are hops from you; lines are traceroutes, labelled with SNR"), onBack = { nav.popBackStack() })
        Canvas(Modifier.fillMaxWidth().aspectRatio(1f).padding(12.dp)) {
            val c = Offset(size.width / 2, size.height / 2)
            val maxHop = (graph.nodes.maxOfOrNull { it.hops } ?: 1).coerceIn(1, 7)
            val step = size.minDimension / 2 / (maxHop + 0.5f)
            for (h in 1..maxHop) drawCircle(ringColor, step * h, c, style = Stroke(1.5f))
            val pos = HashMap<String, Offset>()
            graph.nodes.groupBy { it.hops }.forEach { (hop, ns) ->
                ns.forEachIndexed { i, n ->
                    val a = 2 * Math.PI * i / ns.size + hop * 0.6
                    pos[n.key] = if (hop == 0) c + Offset((i - (ns.size - 1) / 2f) * 30f, 0f) else c + Offset((cos(a) * step * hop).toFloat(), (sin(a) * step * hop).toFloat())
                }
            }
            for (e in graph.edges) {
                val a = pos[e.from] ?: continue; val b = pos[e.to] ?: continue
                val col = when { e.snr == null -> StPaulMeshPalette.Stone; e.snr >= 0 -> StPaulMeshPalette.Wave; e.snr >= -10 -> StPaulMeshPalette.Gold; else -> StPaulMeshPalette.SchmidtBrick }
                drawLine(col, a, b, 4f)
                e.snr?.let { drawText(measurer, "%.0f".format(it), (a + b) / 2f, TextStyle(fontSize = 10.sp, color = ink)) }
            }
            for (n in graph.nodes) {
                val p = pos[n.key] ?: continue
                val col = protocolColorOf(n.protocol)
                drawCircle(if (n.hops == 0) StPaulMeshPalette.Gold else col, if (n.hops == 0) 14f else 10f, p)
                drawText(measurer, n.label, p + Offset(12f, -8f), TextStyle(fontSize = 10.sp, color = ink))
            }
        }
        Text("${graph.nodes.size - myIds.size} nodes · ${graph.edges.size} links. Run traceroutes from a node's page to add links.", Modifier.padding(20.dp), fontSize = 12.sp)
    }
}

@Composable
fun CompassScreen(key: String) {
    val app = HighbridgeApp.instance
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val nodes by app.db.dao().nodes().collectAsState(emptyList())
    val me by app.radios.myLocation.collectAsState()
    val metric by app.prefs.metric.collectAsState()
    val n = nodes.firstOrNull { it.key == key }
    var heading by remember { mutableFloatStateOf(0f) }
    DisposableEffect(Unit) {
        val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val rot = FloatArray(9); val ori = FloatArray(3)
        val l = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) { SensorManager.getRotationMatrixFromVector(rot, e.values); SensorManager.getOrientation(rot, ori); heading = Math.toDegrees(ori[0].toDouble()).toFloat() }
            override fun onAccuracyChanged(s: Sensor?, a: Int) {}
        }
        sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)?.let { sm.registerListener(l, it, SensorManager.SENSOR_DELAY_UI) }
        onDispose { sm.unregisterListener(l) }
    }
    val bearing = if (me != null && n?.lat != null && n.lon != null) Geo.bearingDeg(me!!.first, me!!.second, n.lat, n.lon).toFloat() else null
    val dist = if (me != null && n?.lat != null && n.lon != null) Geo.distanceM(me!!.first, me!!.second, n.lat, n.lon) else null
    val green = MaterialTheme.colorScheme.primary
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        HbHeader(tr("Compass"), n?.longName ?: "", onBack = { nav.popBackStack() })
        if (bearing == null) Text(tr("Waiting for your location and the node's position…"), Modifier.padding(20.dp))
        else {
            Box(Modifier.padding(24.dp).size(280.dp).rotate(bearing - heading), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    drawCircle(StPaulMeshPalette.Line, size.minDimension / 2, style = Stroke(4f))
                    val c = Offset(size.width / 2, size.height / 2)
                    drawPath(Path().apply { moveTo(c.x, 20f); lineTo(c.x - 40f, c.y); lineTo(c.x + 40f, c.y); close() }, green)
                    drawCircle(StPaulMeshPalette.Gold, 12f, c)
                }
            }
            Text(Geo.formatDistance(dist!!, metric), style = MaterialTheme.typography.headlineMedium, color = green)
            Text(tr("Bearing %.0f° %s").format(bearing, Geo.compassPoint(bearing.toDouble())))
            if (n?.lat != null && n.lon != null) Text(tr("Grid square") + ": " + Geo.maidenhead(n.lat, n.lon))
            if (n?.lat != null && n.lon != null) Geo.mgrs(n.lat, n.lon)?.let { Text("MGRS: $it") }
            val myAlt by app.radios.myAltitudeM.collectAsState()
            elevationLine(n?.altM?.toDouble(), myAlt, metric)?.let { Text(it) }
            Text(tr("Hold the phone flat and point the arrow ahead of you."), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun GeofenceScreen() {
    val app = HighbridgeApp.instance
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val fences by app.db.dao().geofences().collectAsState(emptyList())
    val nodes by app.db.dao().nodes().collectAsState(emptyList())
    val me by app.radios.myLocation.collectAsState()
    var name by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf("CIRCLE") }
    var radius by remember { mutableStateOf("300") }
    var points by remember { mutableStateOf("") }
    var nodeKey by remember { mutableStateOf<String?>(null) }
    LazyColumn(Modifier.fillMaxSize()) {
        item { HbHeader(tr("Geofences"), tr("Get an alert when a node leaves an area"), onBack = { nav.popBackStack() }) }
        item {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                HbCard {
                    OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Name, like \"Harriet Island\"") }, singleLine = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("CIRCLE" to "Circle", "POLYGON" to "Area", "TRAIL" to "Trail drift").forEach { (k, l) -> FilterChip(kind == k, { kind = k }, { Text(l) }) }
                    }
                    OutlinedTextField(points, { points = it }, Modifier.fillMaxWidth(), label = { Text(if (kind == "CIRCLE") "Center: lat,lon" else "Points: lat,lon; lat,lon; …") })
                    if (kind == "CIRCLE") TextButton(onClick = { me?.let { points = "%.6f,%.6f".format(it.first, it.second) } }, enabled = me != null) { Text(tr("Use my location")) }
                    if (kind != "POLYGON") OutlinedTextField(radius, { radius = it.filter { c -> c.isDigit() } }, Modifier.fillMaxWidth(), label = { Text(if (kind == "TRAIL") "Allowed drift (m)" else "Radius (m)") })
                    Text("Watch: ${nodes.firstOrNull { it.key == nodeKey }?.longName ?: "every node"}", fontSize = 13.sp)
                    androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        item { FilterChip(nodeKey == null, { nodeKey = null }, { Text(tr("All")) }) }
                        items(nodes.filter { it.lat != null }.take(30)) { n -> FilterChip(nodeKey == n.key, { nodeKey = n.key }, { Text(n.shortName) }) }
                    }
                    Button(enabled = name.isNotBlank() && Geo.parsePoints(points).isNotEmpty(), onClick = {
                        scope.launch { app.db.dao().upsertGeofence(GeofenceEntity(name = name, kind = kind, points = points, radiusM = radius.toDoubleOrNull() ?: 300.0, nodeKey = nodeKey)) }
                        name = ""; points = ""
                    }) { Text(tr("Add geofence")) }
                }
            }
        }
        items(fences, key = { it.rowId }) { g ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text(g.name, fontWeight = FontWeight.Bold); Text("${g.kind.lowercase()} · ${if (g.kind == "POLYGON") "" else "${g.radiusM.toInt()} m · "}${nodes.firstOrNull { it.key == g.nodeKey }?.longName ?: "all nodes"}", fontSize = 12.sp) }
                Switch(g.active, { on -> scope.launch { app.db.dao().upsertGeofence(g.copy(active = on)) } })
                TextButton(onClick = { scope.launch { app.db.dao().deleteGeofence(g.rowId) } }) { Text(tr("Delete")) }
            }
        }
    }
}

@Composable
fun WeatherScreen() {
    val app = HighbridgeApp.instance
    val nav = LocalNav.current
    val ctx = LocalContext.current
    var phoneHpa by remember { mutableStateOf<Float?>(null) }
    var history by remember { mutableStateOf<List<org.highbridge.app.data.TelemetryEntity>>(emptyList()) }
    var altitude by remember { mutableStateOf("214") } // Saint Paul is about 214 m above sea level
    DisposableEffect(Unit) {
        val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val l = object : SensorEventListener { override fun onSensorChanged(e: SensorEvent) { phoneHpa = e.values[0] }; override fun onAccuracyChanged(s: Sensor?, a: Int) {} }
        sm.getDefaultSensor(Sensor.TYPE_PRESSURE)?.let { sm.registerListener(l, it, SensorManager.SENSOR_DELAY_NORMAL) }
        onDispose { sm.unregisterListener(l) }
    }
    LaunchedEffect(Unit) { history = app.db.dao().pressureSince(System.currentTimeMillis() - 4 * 3600_000L) }
    val now = history.lastOrNull()?.pressureHpa ?: phoneHpa
    val threeHoursAgo = history.firstOrNull { it.timeMs <= System.currentTimeMillis() - 2.5 * 3600_000 }?.pressureHpa
    val alt = altitude.toDoubleOrNull() ?: 0.0
    val month = Calendar.getInstance().get(Calendar.MONTH)
    val north = (app.radios.myLocation.value?.first ?: 45.0) >= 0
    val summer = if (north) month in 3..8 else month !in 3..8
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        HbHeader(tr("Barometer forecast"), tr("Zambretti, offline"), onBack = { nav.popBackStack() })
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (now == null) Text(tr("This phone has no barometer and no node has sent pressure yet. Nodes with a BME280 or BMP280 sensor report it in telemetry."))
            else {
                val sl = Zambretti.seaLevel(now.toDouble(), alt)
                val trend = threeHoursAgo?.let { Zambretti.trendOf(now - it.toDouble()) } ?: Zambretti.Trend.STEADY
                HbCard {
                    Text(Zambretti.forecast(sl, trend, summer), style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
                    Text(tr("%.1f hPa at sea level · %s").format(sl, trend.name.lowercase()))
                    if (threeHoursAgo == null) Text(tr("Trend needs about 3 hours of readings; assuming steady for now."), fontSize = 12.sp)
                }
            }
            OutlinedTextField(altitude, { altitude = it }, Modifier.fillMaxWidth(), label = { Text(tr("Your altitude (m)")) }, singleLine = true)
            Text(tr("Zambretti is a rule of thumb from 1915, right roughly three times in four. Check an official forecast when you can."), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun RangeTestScreen() {
    val app = HighbridgeApp.instance
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val running by app.radios.rangeTestRunning.collectAsState()
    val results by app.db.dao().rangeTests().collectAsState(emptyList())
    LazyColumn(Modifier.fillMaxSize()) {
        item { HbHeader(tr("Range test"), tr("Meshtastic range-test pings and a signal heatmap"), onBack = { nav.popBackStack() }) }
        item {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Turn on the Range Test module on both radios. One sends a numbered ping each minute; the other logs signal and location. Open the map and turn on \"Range test\" to see the heatmap.", style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { app.radios.setRangeTest(!running) }, enabled = app.radios.meshtastic != null) { Text(if (running) "Stop sending pings" else "Send pings every minute") }
                    OutlinedButton(onClick = {
                        val f = File(File(ctx.cacheDir, "exports").apply { mkdirs() }, "range-test.csv")
                        f.writeText("time,protocol,from,text,snr,rssi,lat,lon\n" + results.joinToString("\n") { "${it.timeMs},${it.protocol},${it.fromId},${org.highbridge.app.pro.csvCell(it.text)},${it.snr},${it.rssi},${it.lat},${it.lon}" })
                        shareFile(ctx, f, "text/csv")
                    }, enabled = results.isNotEmpty()) { Text(tr("Export CSV")) }
                }
                TextButton(onClick = { scope.launch { app.db.dao().clearRange() } }) { Text(tr("Clear log")) }
            }
        }
        items(results.take(200)) { r ->
            Text("${timeAgo(r.timeMs)} · ${r.fromId} · ${r.text} · SNR ${r.snr ?: "?"} · RSSI ${r.rssi ?: "?"}${if (r.lat != null) " · %.4f,%.4f".format(r.lat, r.lon) else ""}", Modifier.padding(horizontal = 20.dp, vertical = 4.dp), fontSize = 12.sp)
        }
    }
}

@Composable
fun TracksScreen() {
    val app = HighbridgeApp.instance
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val ids by app.db.dao().trackIds().collectAsState(emptyList())
    val recording by app.radios.trackRecording.collectAsState()
    val stats by app.radios.trackStats.collectAsState()
    val metric by app.prefs.metric.collectAsState()
    LazyColumn(Modifier.fillMaxSize()) {
        item { HbHeader(tr("GPX tracks"), tr("Record and export GPX 1.1"), onBack = { nav.popBackStack() }) }
        item {
            Column(Modifier.padding(20.dp)) {
                val askPrecise = org.highbridge.app.ui.rememberPermissionAsk("location-precise", org.highbridge.app.ui.Perms.location(precise = true),
                    tr("A GPS track needs your precise location, also while the screen is off. A notification shows while it records, with a button to stop. The track stays on this phone unless you export it."),
                    granted = { org.highbridge.app.ui.Perms.hasPrecise(it) }) { ok ->
                    if (ok) { app.prefs.setUseLocation(true); app.location.start(); app.radios.startTrack() }
                    else ctx.toast(tr("Track recording needs precise location."), long = true)
                }
                Button(onClick = { if (recording) app.radios.stopTrack() else askPrecise() }) { Text(tr(if (recording) "Stop recording" else "Start recording")) }
                if (recording) Text(tr("Recording") + ": ${stats.first} " + tr("points") + " · " +
                    (if (metric) "%.2f km".format(stats.second / 1000) else "%.2f mi".format(stats.second / 1609.344)), fontWeight = FontWeight.Bold)
                Text(tr("While recording, the GPS checks every 10 seconds and saves a point each time you've moved 10 m (33 ft), so standing still doesn't fill the track. Restarting the app ends the recording."),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        items(ids) { id ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(java.text.DateFormat.getDateTimeInstance().format(java.util.Date(id)), Modifier.weight(1f))
                TextButton(onClick = {
                    scope.launch {
                        val rec = GpxTrackRecorder()
                        app.db.dao().track(id).forEach { rec.add(TrackPoint(it.lat, it.lon, it.altM, it.timeMs)) }
                        val f = File(File(ctx.cacheDir, "exports").apply { mkdirs() }, "highbridge-track-$id.gpx").apply { writeText(rec.exportGpx("Highbridge track")) }
                        shareFile(ctx, f, "application/gpx+xml")
                    }
                }) { Text(tr("Export")) }
                TextButton(onClick = { scope.launch { app.db.dao().deleteTrack(id) } }) { Text(tr("Delete")) }
            }
        }
    }
}

@Composable
fun AtakScreen() {
    val app = HighbridgeApp.instance
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val on by app.prefs.atakEnabled.collectAsState()
    val nodes by app.db.dao().nodes().collectAsState(emptyList())
    Column(Modifier.fillMaxSize()) {
        HbHeader(tr("ATAK bridge"), tr("Cursor on Target over UDP multicast"), onBack = { nav.popBackStack() })
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) { Text(tr("Send node positions to ATAK"), Modifier.weight(1f)); Switch(on, { app.prefs.setAtak(it) }) }
            Text(tr("Positions go to 239.2.3.1:6969 on this phone's network, where ATAK, iTAK and WinTAK listen by default."), fontSize = 13.sp)
            OutlinedButton(onClick = {
                scope.launch {
                    var n = 0
                    nodes.filter { it.lat != null }.forEach { e -> AtakCotBridge.buildCotXml(e.toMeshNode())?.let { if (AtakCotBridge.sendUdp(it).isSuccess) n++ } }
                    ctx.toast("Sent $n positions")
                }
            }) { Text(tr("Send all positions now")) }
        }
    }
}

@Composable
fun AirtimeScreen() {
    val app = HighbridgeApp.instance
    val nav = LocalNav.current
    val pct by app.radios.airtimePercent.collectAsState()
    val region by app.prefs.region.collectAsState()
    Column(Modifier.fillMaxSize()) {
        HbHeader(tr("Airtime meter"), region.label, onBack = { nav.popBackStack() })
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(tr("%.2f%% of the last hour").format(pct), style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
            if (region.hasDutyCycleLimit) {
                androidx.compose.material3.LinearProgressIndicator(progress = { (pct / region.dutyCyclePercent).coerceIn(0f, 1f) }, Modifier.fillMaxWidth().height(10.dp))
                Text("${region.label} allows ${region.dutyCyclePercent}% duty cycle. Highbridge warns at 80% and holds messages at 100%.")
            } else Text("${region.label} has no duty-cycle limit, but less airtime means a healthier mesh for everyone.")
            Text(tr("This counts what this phone sent, estimated from packet size and radio settings."), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

fun shareFile(ctx: Context, f: File, mime: String) {
    val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share"))
}

