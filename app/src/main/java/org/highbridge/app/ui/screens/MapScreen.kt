// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui.screens

import org.highbridge.app.kit.RangeRings
import org.highbridge.app.ui.tr

import org.highbridge.app.ui.toast
import android.graphics.Color as AColor
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.TextButton
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Check
import androidx.compose.foundation.layout.size
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import org.highbridge.app.HighbridgeApp
import org.highbridge.app.LocalNav
import org.highbridge.app.data.GeofenceEntity
import org.highbridge.app.data.NodeEntity
import org.highbridge.app.data.RangeTestEntity
import org.highbridge.app.pro.Geo
import org.highbridge.app.pro.field.MapStart
import org.highbridge.app.ui.HbHeader
import org.highbridge.app.ui.theme.StPaulMeshPalette
import org.highbridge.app.ui.theme.protocolColorOf
import org.highbridge.app.ui.timeAgo
import org.highbridge.core.protocol.ProtocolType
import org.osmdroid.tileprovider.modules.OfflineTileProvider
import org.osmdroid.tileprovider.tilesource.FileBasedTileSource
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.tileprovider.util.SimpleRegisterReceiver
import org.osmdroid.tileprovider.cachemanager.CacheManager
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon
import org.osmdroid.views.overlay.Polyline
import java.io.File

/** Offline-capable community map with per-protocol or combined views. */
@Composable
fun MapScreen() {
    val app = HighbridgeApp.instance
    val ctx = LocalContext.current
    val nav = LocalNav.current
    val nodes by app.db.dao().nodes().collectAsState(emptyList())
    val range by app.db.dao().rangeTests().collectAsState(emptyList())
    val fences by app.db.dao().geofences().collectAsState(emptyList())
    val me by app.radios.myLocation.collectAsState()
    val style by app.prefs.mapStyle.collectAsState()
    val opacity by app.prefs.mapOpacity.collectAsState()
    var opacityDialog by remember { mutableStateOf(false) }
    val stale by app.prefs.staleMinutes.collectAsState()
    var filter by remember { mutableStateOf<Set<ProtocolType>>(ProtocolType.entries.toSet()) }
    var ringStep by remember { mutableStateOf(app.prefs.checkup(RangeRings.KEY)) }
    val rings = if (ringStep == null) listOf(1000.0, 3000.0, 8000.0) else RangeRings.metres(RangeRings.step(ringStep))
    var heatmap by remember { mutableStateOf(false) }
    var hideStale by remember { mutableStateOf(true) }
    var favoritesOnly by remember { mutableStateOf(false) }
    var coverage by remember { mutableStateOf(false) }
    var showRoutes by remember { mutableStateOf(false) }
    // From the software radio, while it's following them.
    var showSdr by remember { mutableStateOf(true) }
    val planes by org.highbridge.app.sdr.Sdr.engine.aircraft.collectAsState()
    val ships by org.highbridge.app.sdr.Sdr.engine.ships.collectAsState()
    val offAir by org.highbridge.app.sdr.Sdr.stations.collectAsState()
    var heard by remember { mutableStateOf("ALL") }
    var kind by remember { mutableStateOf("ALL") }
    val predicted by org.highbridge.app.pro.LinkBudget.shownOnMap.collectAsState()
    val healthOn by app.meshHealth.onMap.collectAsState()
    val healthMesh by app.meshHealth.mesh.collectAsState()
    val routes by app.db.dao().routes().collectAsState(emptyList())
    val waypoints by remember { app.db.dao().waypoints(System.currentTimeMillis()) }.collectAsState(emptyList())
    val myCoverage by app.db.dao().wardriveAllProtocols().collectAsState(emptyList())
    var firstSite by remember { mutableStateOf<GeoPoint?>(null) }
    var dropAt by remember { mutableStateOf<GeoPoint?>(null) }
    var openWaypoint by remember { mutableStateOf<org.highbridge.app.data.WaypointEntity?>(null) }
    var menu by remember { mutableStateOf(false) }
    var mbtiles by remember { mutableStateOf(File(ctx.filesDir, "osmdroid").listFiles()?.firstOrNull { it.extension == "mbtiles" }) }
    // This screen shuts the map down itself when it closes (below), so osmdroid mustn't do it on its own whenever the
    // view leaves the window: drawing on a map it has shut down crashes the app.
    val mapView = remember { MapView(ctx).apply { setDestroyMode(false); setMultiTouchControls(true); controller.setZoom(MapStart.WORLD.zoom); controller.setCenter(GeoPoint(MapStart.WORLD.lat, MapStart.WORLD.lon)); zoomController.setVisibility(org.osmdroid.views.CustomZoomButtonsController.Visibility.NEVER) } }
    var cluster by remember { mutableStateOf(true) }
    var bucketZoom by remember(mapView) { mutableStateOf(mapView.zoomLevelDouble.toInt()) }
    var stationList by remember { mutableStateOf(false) }
    DisposableEffect(mapView) {
        val listener = object : org.osmdroid.events.MapListener {
            override fun onZoom(event: org.osmdroid.events.ZoomEvent): Boolean {
                bucketZoom = event.zoomLevel.toInt()
                return false
            }
            override fun onScroll(event: org.osmdroid.events.ScrollEvent) = false
        }
        mapView.addMapListener(listener)
        onDispose { mapView.removeMapListener(listener) }
    }
    val pinned by org.highbridge.app.ui.MapFocus.point.collectAsState()
    // Opens on you, else your last view, else your nodes, and moves to a better one as it turns up (the first GPS fix),
    // until you move the map yourself.
    var moved by remember { mutableStateOf(false) }
    var placed by remember { mutableStateOf(0) }
    val savedView = remember { MapStart.decode(app.prefs.checkup(MapStart.KEY)) }
    val withPlace = nodes.any { it.lat != null }
    LaunchedEffect(me, withPlace, moved) {
        if (moved || pinned != null || predicted != null) return@LaunchedEffect
        val v = MapStart.pick(me, savedView, nodes.mapNotNull { n -> n.lat?.let { la -> n.lon?.let { la to it } } })
        if (v.rank > placed) { placed = v.rank; mapView.controller.setZoom(v.zoom); mapView.controller.setCenter(GeoPoint(v.lat, v.lon)) }
    }
    val noLocation = org.highbridge.app.ui.rememberLocationFix()
    LaunchedEffect(pinned) { pinned?.let { p -> mapView.controller.setZoom(15.0); mapView.controller.animateTo(GeoPoint(p.lat, p.lon)) } }
    LaunchedEffect(predicted) { predicted?.let { c -> mapView.controller.animateTo(GeoPoint(c.lat, c.lon)); mapView.zoomToBoundingBox(org.osmdroid.util.BoundingBox.fromGeoPoints(Polygon.pointsAsCircle(GeoPoint(c.lat, c.lon), c.radiusM)), true, 40) } }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) mapView.onResume() else if (e == Lifecycle.Event.ON_PAUSE) mapView.onPause() }
        lifecycle.addObserver(obs); onDispose {
            lifecycle.removeObserver(obs)
            if (moved || placed > 0) mapView.mapCenter.let { app.prefs.setCheckup(MapStart.KEY, MapStart.encode(it.latitude, it.longitude, mapView.zoomLevelDouble)) }
            mapView.onDetach()
        }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        val dir = File(ctx.filesDir, "osmdroid").apply { mkdirs() }
        val f = File(dir, "imported.mbtiles")
        ctx.contentResolver.openInputStream(uri)?.use { i -> f.outputStream().use { i.copyTo(it) } }
        mbtiles = f; app.prefs.setMapStyle("MBTILES")
        ctx.toast(tr("Offline map imported"))
    }

    if (opacityDialog) androidx.compose.material3.AlertDialog(onDismissRequest = { opacityDialog = false },
        confirmButton = { androidx.compose.material3.TextButton(onClick = { opacityDialog = false }) { Text(tr("Done")) } },
        title = { Text(tr("Map opacity")) },
        text = {
            Column {
                Text(tr("Fade the map so nodes, lines and coverage stand out."))
                androidx.compose.material3.Slider(opacity, { app.prefs.setMapOpacity(it) }, valueRange = 0.2f..1f)
                Text("%d%%".format((opacity * 100).toInt()))
            }
        })
    Column(Modifier.fillMaxSize()) {
        HbHeader(tr("Map"), "${nodes.count { it.lat != null }} nodes with a position", actions = {
            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.Layers, "Map style") }
            org.highbridge.app.ui.HbDropdownMenu(menu, { menu = false }) {
                listOf("STANDARD" to "Street", "TOPO" to "Topographic", "USGS_TOPO" to "USGS topo (US)", "SATELLITE" to "Satellite (US)",
                    "HYBRID" to "Hybrid: satellite with labels (US)", "TERRAIN" to "Terrain: shaded relief (US)", "HYDRO" to "Water features (US)",
                    "NIGHT" to "Night").forEach { (k, l) -> DropdownMenuItem({ Text(l) }, { app.prefs.setMapStyle(k); menu = false }) }
                if (mbtiles != null) DropdownMenuItem({ Text(tr("Offline (.mbtiles)")) }, { app.prefs.setMapStyle("MBTILES"); menu = false })
                DropdownMenuItem({ Text(tr("Import .mbtiles file…")) }, { menu = false; importer.launch(arrayOf("*/*")) })
                DropdownMenuItem({ Text(tr("Map opacity…")) }, { menu = false; opacityDialog = true })
                DropdownMenuItem({ Text(tr("Save this area for offline use")) }, {
                    menu = false
                    runCatching {
                        CacheManager(mapView).downloadAreaAsync(ctx, mapView.boundingBox, mapView.zoomLevelDouble.toInt(), (mapView.zoomLevelDouble + 2).toInt().coerceAtMost(16))
                    }.onFailure { ctx.toast(tr("This map's tile server doesn't allow bulk downloads. Import an .mbtiles file instead."), long = true) }
                })
            }
        })
        LazyRow(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(shownProtocols) { p -> FilterChip(p in filter, { filter = if (p in filter) filter - p else filter + p }, { Text(p.shortTag) }) }
            // Layers and node filters in one menu, so the row above the map stays short.
            item {
                var open by remember { mutableStateOf(false) }
                val n = org.highbridge.app.ui.MapNodeFilter.count(heard, kind, heatmap, favoritesOnly, coverage, showRoutes, !hideStale, rings.isEmpty())
                Box {
                    FilterChip(n > 0, { open = true }, { Text(tr("Filters") + if (n > 0) " · $n" else "") }, leadingIcon = { Icon(Icons.Filled.Tune, null, Modifier.size(18.dp)) })
                    org.highbridge.app.ui.HbDropdownMenu(open, { open = false }) {
                        @Composable fun check(label: String, on: Boolean, flip: () -> Unit) = DropdownMenuItem({ Text(tr(label)) }, flip,
                            leadingIcon = { if (on) Icon(Icons.Filled.Check, null) else androidx.compose.foundation.layout.Spacer(Modifier.size(24.dp)) })
                        @Composable fun head(t: String) = Text(tr(t).uppercase(), Modifier.padding(horizontal = 16.dp, vertical = 6.dp), fontSize = 11.sp,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        head("On the map")
                        check("Range test", heatmap) { heatmap = !heatmap }
                        check("My coverage", coverage) { coverage = !coverage }
                        check("Traceroutes", showRoutes) { showRoutes = !showRoutes }
                        if (planes.isNotEmpty() || ships.isNotEmpty() || offAir.isNotEmpty()) check("From the software radio", showSdr) { showSdr = !showSdr }
                        head("Distance rings")
                        RangeRings.STEPS.forEach { s -> check(if (s == 0.0) "Off" else RangeRings.label(s * 1000), ringStep != null && RangeRings.step(ringStep) == s) {
                            ringStep = s.toString(); app.prefs.setCheckup(RangeRings.KEY, ringStep) } }
                        head("Which nodes")
                        check("Group nearby stations", cluster) { cluster = !cluster }
                        check("Hide stale", hideStale) { hideStale = !hideStale }
                        check("Favorites only", favoritesOnly) { favoritesOnly = !favoritesOnly }
                        head("Heard")
                        org.highbridge.app.ui.MapNodeFilter.HEARD.forEach { (k, l) -> check(l, heard == k) { heard = k } }
                        head("Kind")
                        org.highbridge.app.ui.MapNodeFilter.KINDS.forEach { (k, l) -> check(l, kind == k) { kind = k } }
                    }
                }
            }
            if (predicted != null) item { FilterChip(true, { org.highbridge.app.pro.LinkBudget.shownOnMap.value = null }, { Text(tr("Prediction ✕")) }) }
            if (healthOn) item { FilterChip(true, { app.meshHealth.onMap.value = false }, { Text(tr("Mesh health") + " ✕") }) }
            if (firstSite != null) item { FilterChip(true, { firstSite = null }, { Text("Long-press second site · Cancel ✕") }) }
            item { FilterChip(stationList, { stationList = true }, { Text("Station list") }) }
            if (pinned != null) item { FilterChip(true, { org.highbridge.app.ui.MapFocus.point.value = null }, { Text(tr("Place from a message") + " ✕") }) }
        }
        val stationNow = System.currentTimeMillis()
        val stations = nodes.filter { it.lat != null && it.lon != null && ProtocolType.valueOf(it.protocol) in filter && !it.ignored && (!favoritesOnly || it.favorite) }
                    .filter { !hideStale || it.lastHeardMs == 0L || stationNow - it.lastHeardMs < stale * 60_000L }
                    .filter { org.highbridge.app.ui.MapNodeFilter.keep(it.hops?.takeIf { h -> h >= 0 }, it.longName, heard, kind) }
            .sortedBy { it.key }
        if (stationList) androidx.compose.material3.AlertDialog(
            onDismissRequest = { stationList = false },
            title = { Text("Stations on map · ${stations.size}") },
            text = {
                androidx.compose.foundation.lazy.LazyColumn {
                    items(stations.size) { i ->
                        val n = stations[i]
                        TextButton(onClick = {
                            stationList = false
                            nav.navigate("node/${Uri.encode(n.key)}")
                        }) { Text("${n.longName} · ${n.protocol} · ${n.key.substringAfter(':')}") }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { stationList = false }) { Text("Close") } })
        Box(Modifier.weight(1f).clipToBounds()) {   // osmdroid can draw outside its bounds and cover the chips above
            AndroidView({ mapView.apply { setOnTouchListener { _, _ -> moved = true; false } } }, Modifier.fillMaxSize(), update = { mv ->
                applyStyle(mv, style, mbtiles, opacity)
                mv.overlays.clear()
                if (heatmap) drawRange(mv, range)
                if (coverage) drawCoverage(mv, myCoverage)
                drawFences(mv, fences)
                if (showRoutes) drawRoutes(mv, routes, nodes, me)
                if (healthOn) healthMesh?.let { drawHealth(mv, it) }
                predicted?.let { c ->
                    mv.overlays += Polygon(mv).apply { points = Polygon.pointsAsCircle(GeoPoint(c.lat, c.lon), c.radiusM)
                        fillPaint.color = AColor.argb(40, 46, 160, 67); outlinePaint.color = AColor.argb(200, 46, 160, 67); outlinePaint.strokeWidth = 4f; title = c.label }
                }
                pinned?.let { p ->
                    mv.overlays += Marker(mv).apply { position = GeoPoint(p.lat, p.lon); title = p.label; snippet = "%.5f, %.5f".format(p.lat, p.lon)
                        icon = dot(StPaulMeshPalette.SchmidtBrick.toArgb(), 30); setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER) }
                }
                waypoints.forEach { w ->
                    mv.overlays += Marker(mv).apply {
                        position = GeoPoint(w.lat, w.lon); title = w.name; snippet = w.description
                        icon = dot(StPaulMeshPalette.SchmidtBrick.toArgb(), 34, square = true); setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                        setOnMarkerClickListener { _, _ -> openWaypoint = w; true }
                    }
                }
                // Long-press anywhere to drop a pin.
                mv.overlays += org.osmdroid.views.overlay.MapEventsOverlay(object : org.osmdroid.events.MapEventsReceiver {
                    override fun singleTapConfirmedHelper(p: GeoPoint?) = false
                    override fun longPressHelper(p: GeoPoint?): Boolean { dropAt = p; return p != null }
                })
                me?.let { (lat, lon) ->
                    val p = GeoPoint(lat, lon)
                    rings.forEach { r ->
                        mv.overlays += Polygon(mv).apply { points = Polygon.pointsAsCircle(p, r); fillPaint.color = AColor.TRANSPARENT
                            outlinePaint.color = StPaulMeshPalette.Gold.toArgb(); outlinePaint.strokeWidth = 2f; setOnClickListener { _, _, _ -> false } }
                    }
                    mv.overlays += Marker(mv).apply { position = p; title = "You"; icon = dot(StPaulMeshPalette.Gold.toArgb(), 26); setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER) }
                }
                val groups = if (cluster && bucketZoom < 17) stations.groupBy {
                    markerCell(it.lat!!, it.lon!!, bucketZoom)
                }.values else stations.map { listOf(it) }
                mv.contentDescription = "Map with ${stations.size} stations in ${groups.size} markers. Use Station list for details."
                groups.forEach { group ->
                    val n = group.first()
                    if (group.size == 1) mv.overlays += nodeMarker(mv, n, me) { nav.navigate("node/${Uri.encode(n.key)}") }
                    else mv.overlays += groupMarker(mv, group, bucketZoom)
                }
                firstSite?.let { site ->
                    mv.overlays += Marker(mv).apply {
                        position = site
                        title = "First site"
                        icon = dot(StPaulMeshPalette.Gold.toArgb(), 38, square = true)
                        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                    }
                }
                if (showSdr) drawSdr(mv, planes, ships, offAir)
                mv.invalidate()
            })
            IconButton(onClick = {
                val here = me
                if (here != null) {
                    moved = true
                    if (mapView.zoomLevelDouble < 11) mapView.controller.setZoom(MapStart.CLOSE)
                    mapView.controller.animateTo(GeoPoint(here.first, here.second))
                } else {
                    // Nowhere to go yet: get location going, and the map moves to you when the first fix comes in.
                    moved = false; placed = minOf(placed, 2)
                    noLocation?.fix?.invoke() ?: ctx.toast(tr("Still finding where you are. It can take a minute outdoors, longer indoors."))
                }
            },
                Modifier.align(Alignment.TopEnd).padding(12.dp).background(MaterialTheme.colorScheme.surface, RoundedCornerShape(10.dp))) { Icon(Icons.Filled.MyLocation, "Center on me") }
            Row(Modifier.align(Alignment.BottomStart).padding(start = 10.dp, end = 10.dp, bottom = 26.dp).background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp)).padding(8.dp, 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("● Meshtastic", color = StPaulMeshPalette.Meshtastic); Text("● MeshCore", color = StPaulMeshPalette.MeshCore); if (org.highbridge.app.rns.ReticulumSupport.AVAILABLE) Text("● Reticulum", color = StPaulMeshPalette.Reticulum)
                if (nodes.any { it.protocol == "APRS" }) Text("● APRS", color = StPaulMeshPalette.Aprs)
            }
            Text(if (style in setOf("SATELLITE", "USGS_TOPO", "HYBRID", "TERRAIN", "HYDRO")) "USGS The National Map" else "© OpenStreetMap contributors",
                Modifier.align(Alignment.BottomEnd).padding(6.dp), style = MaterialTheme.typography.labelSmall)
        }
    }
    dropAt?.let { p ->
        val first = firstSite
        DropWaypointDialog(p.latitude, p.longitude,
            linkLabel = if (first == null) "Start line of sight here" else "Check line of sight to here",
            onLink = {
                if (first == null) {
                    firstSite = p
                    android.widget.Toast.makeText(ctx, "Long-press the second site on the map", android.widget.Toast.LENGTH_LONG).show()
                } else {
                    val pair = "%.5f,%.5f,%.5f,%.5f".format(java.util.Locale.US, first.latitude, first.longitude, p.latitude, p.longitude)
                    firstSite = null
                    nav.navigate("siteplan?at=" + Uri.encode(pair))
                }
            }) { dropAt = null }
    }
    openWaypoint?.let { w ->
        org.highbridge.app.ui.HbAlertDialog(onDismissRequest = { openWaypoint = null },
            title = { Text(w.name.ifBlank { "Waypoint" }) },
            text = { Text(listOfNotNull(w.description.takeIf { it.isNotBlank() }, "%.5f, %.5f".format(w.lat, w.lon),
                if (w.fromId == "me") "Shared by you" else if (w.fromId == org.highbridge.app.kit.MapFiles.FROM_FILE) tr("From your file") else "Shared by ${w.fromId}",
                if (w.expireMs > 0) "Expires ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(w.expireMs))}" else null).joinToString("\n")) },
            confirmButton = { TextButton(onClick = {
                ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse("geo:${w.lat},${w.lon}?q=${w.lat},${w.lon}(${Uri.encode(w.name)})")))
            }) { Text(tr("Navigate")) } },
            dismissButton = { TextButton(onClick = {
                val wp = w; openWaypoint = null
                kotlinx.coroutines.MainScope().launch { app.radios.deleteWaypoint(wp) }
            }) { Text(tr("Delete")) } })
    }
}

/** Long-press on the map: name a pin and share it with your Meshtastic channel. */
@Composable
internal fun DropWaypointDialog(lat: Double, lon: Double, linkLabel: String? = null, onLink: () -> Unit = {}, onDone: () -> Unit) {
    val app = HighbridgeApp.instance
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var desc by remember { mutableStateOf("") }
    var hours by remember { mutableStateOf(24) }
    val canShare = ProtocolType.MESHTASTIC in app.radios.radios.collectAsState().value
    org.highbridge.app.ui.HbAlertDialog(onDismissRequest = onDone,
        title = { Text(tr("Drop a pin")) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("%.5f, %.5f".format(lat, lon), style = MaterialTheme.typography.labelMedium)
            androidx.compose.material3.OutlinedTextField(name, { name = it.take(29) }, label = { Text(tr("Name")) }, singleLine = true)
            androidx.compose.material3.OutlinedTextField(desc, { desc = it.take(99) }, label = { Text(tr("Note (optional)")) })
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(1 to "1 h", 24 to "1 day", 168 to "1 week", 0 to "Never").forEach { (h, l) -> FilterChip(hours == h, { hours = h }, { Text(l) }) }
            }
            LocalNav.current.let { nav -> TextButton(onClick = { onDone(); nav.navigate("siteplan?at=" + Uri.encode("%.5f,%.5f".format(java.util.Locale.US, lat, lon))) }) { Text(tr("Plan a repeater here")) } }
            if (linkLabel != null) TextButton(onClick = { onDone(); onLink() }) { Text(linkLabel) }
            if (!canShare) Text(tr("Connect a Meshtastic radio to share pins. The pin is kept on this phone either way."), style = MaterialTheme.typography.labelSmall)
        } },
        confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = {
            scope.launch {
                if (canShare) app.radios.shareWaypoint(ProtocolType.MESHTASTIC, name.trim(), desc.trim(), lat, lon, 0x1F4CD, hours)
                    .onSuccess { ctx.toast(tr("Pin shared")) }.onFailure { ctx.toast(it.message, long = true) }
                else app.db.dao().upsertWaypoint(org.highbridge.app.data.WaypointEntity("LOCAL:${System.currentTimeMillis()}", "LOCAL", 0, name.trim(), desc.trim(), lat, lon, 0,
                    if (hours > 0) System.currentTimeMillis() + hours * 3_600_000L else 0L, "me", System.currentTimeMillis()))
                onDone()
            }
        }) { Text(if (canShare) "Share" else "Save") } },
        dismissButton = { TextButton(onClick = onDone) { Text(tr("Cancel")) } })
}

/** Your own wardriving samples: green strong, yellow fair, orange weak, red very weak, grey nothing heard. */
private fun drawCoverage(mv: MapView, samples: List<org.highbridge.app.data.WardriveSampleEntity>) {
    samples.take(3000).forEach { s ->
        mv.overlays += Polygon(mv).apply {
            points = Polygon.pointsAsCircle(GeoPoint(s.lat, s.lon), 35.0)
            val c = coverageColor(s.kind, s.heard, s.snr, org.highbridge.app.pro.WardriveRules.Palette.of(org.highbridge.app.HighbridgeApp.instance.prefs.wdPalette.value))
            fillPaint.color = c; outlinePaint.color = c; outlinePaint.strokeWidth = 1f
            setOnClickListener { _, _, _ -> false }
        }
    }
}

/** Shared with the website legend: same thresholds as stpaulmesh.com. */
fun coverageColor(kind: Int, heard: Int, snr: Float?, palette: org.highbridge.app.pro.WardriveRules.Palette = org.highbridge.app.pro.WardriveRules.Palette.STANDARD): Int =
    org.highbridge.app.pro.WardriveRules.color(kind, heard, snr, palette)

private fun applyStyle(mv: MapView, style: String, mbtiles: File?, opacity: Float = 1f) {
    val tag = mv.tag as? String
    val want = "$style|$opacity"
    if (tag == want) return
    val styleChanged = tag?.substringBefore('|') != style
    mv.tag = want
    mv.overlayManager.tilesOverlay.setColorFilter(tileFilter(style == "NIGHT", opacity))
    if (!styleChanged) { mv.invalidate(); return }
    when (style) {
        "MBTILES" -> if (mbtiles != null) runCatching {
            val provider = OfflineTileProvider(SimpleRegisterReceiver(mv.context), arrayOf(mbtiles))
            mv.setTileProvider(provider)
            provider.archives.firstOrNull()?.tileSources?.firstOrNull()?.let { mv.setTileSource(FileBasedTileSource.getSource(it)) }
            mv.setUseDataConnection(false)
        }
        "TOPO" -> { mv.setUseDataConnection(true); mv.setTileSource(TileSourceFactory.OpenTopo) }
        "SATELLITE" -> { mv.setUseDataConnection(true); mv.setTileSource(UsgsTiles("USGSImageryOnly")) }
        "USGS_TOPO" -> { mv.setUseDataConnection(true); mv.setTileSource(UsgsTiles("USGSTopo")) }
        "HYBRID" -> { mv.setUseDataConnection(true); mv.setTileSource(UsgsTiles("USGSImageryTopo")) }
        "TERRAIN" -> { mv.setUseDataConnection(true); mv.setTileSource(UsgsTiles("USGSShadedReliefOnly")) }
        "HYDRO" -> { mv.setUseDataConnection(true); mv.setTileSource(UsgsTiles("USGSHydroCached")) }
        "NIGHT" -> { mv.setUseDataConnection(true); mv.setTileSource(TileSourceFactory.MAPNIK) }
        else -> { mv.setUseDataConnection(true); mv.setTileSource(TileSourceFactory.MAPNIK) }
    }
}

/** The night style's inverted colors and the map opacity, as one filter for the tiles (null when neither applies). */
private fun tileFilter(night: Boolean, opacity: Float): android.graphics.ColorFilter? {
    if (!night && opacity >= 0.999f) return null
    val m = android.graphics.ColorMatrix()
    if (night) m.set(floatArrayOf(-1f, 0f, 0f, 0f, 255f, 0f, -1f, 0f, 0f, 255f, 0f, 0f, -1f, 0f, 255f, 0f, 0f, 0f, 1f, 0f))
    if (opacity < 0.999f) m.postConcat(android.graphics.ColorMatrix().apply { setScale(1f, 1f, 1f, opacity) })
    return android.graphics.ColorMatrixColorFilter(m)
}

private fun dot(color: Int, sizePx: Int, square: Boolean = false) = GradientDrawable().apply {
    shape = if (square) GradientDrawable.RECTANGLE else GradientDrawable.OVAL
    if (square) cornerRadius = 4f
    setColor(color); setStroke(3, AColor.WHITE); setSize(sizePx, sizePx)
}


/** An arrowhead pointing where a plane or ship is going, or a diamond when that isn't known. */
private fun heading(color: Int, sizePx: Int, deg: Double?): android.graphics.drawable.Drawable {
    val b = android.graphics.Bitmap.createBitmap(sizePx, sizePx, android.graphics.Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(b); val s = sizePx.toFloat()
    c.rotate((deg ?: 0.0).toFloat(), s / 2, s / 2)
    val p = android.graphics.Path().apply { moveTo(s * .5f, s * .06f)
        if (deg != null) { lineTo(s * .86f, s * .9f); lineTo(s * .5f, s * .7f); lineTo(s * .14f, s * .9f) } else { lineTo(s * .85f, s * .5f); lineTo(s * .5f, s * .94f); lineTo(s * .15f, s * .5f) }
        close() }
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    c.drawPath(p, paint); paint.style = android.graphics.Paint.Style.STROKE; paint.strokeWidth = s * .06f; paint.color = AColor.WHITE; c.drawPath(p, paint)
    return android.graphics.drawable.BitmapDrawable(HighbridgeApp.instance.resources, b)
}

/** Repeaters as the mesh analyzer sees them: green up, amber quiet, red down, with lines between those that pass traffic to each other. */
private fun drawHealth(mv: MapView, m: org.highbridge.app.pro.MeshObservers.Mesh) {
    val at = m.nodes.filter { it.lat != null && it.lon != null }.associateBy { it.keyHex }; val now = System.currentTimeMillis()
    m.edges.sortedByDescending { it.count }.take(600).forEach { e -> val a = at[e.a] ?: return@forEach; val b = at[e.b] ?: return@forEach
        mv.overlays += Polyline(mv).apply { setPoints(listOf(GeoPoint(a.lat!!, a.lon!!), GeoPoint(b.lat!!, b.lon!!))); outlinePaint.color = AColor.argb(150, 11, 90, 124); outlinePaint.strokeWidth = if (e.count > 100) 6f else 3f; setOnClickListener { _, _, _ -> false } } }
    at.values.forEach { n -> val s = org.highbridge.app.pro.MeshObservers.state(n.lastHeardMs, now)
        mv.overlays += Marker(mv).apply { position = GeoPoint(n.lat!!, n.lon!!); title = n.name; snippet = tr(s.label) + " · " + tr("last heard") + " " + timeAgo(n.lastHeardMs)
            icon = dot(org.highbridge.app.ui.MeshHealth.color(s).toArgb(), 28, square = true); setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER) } }
}

/** Aircraft (blue), ships (brick) and APRS stations heard off the air (purple). */
private fun drawSdr(mv: MapView, planes: List<org.highbridge.sdr.Aircraft>, ships: List<org.highbridge.sdr.Ship>, stations: List<org.highbridge.app.sdr.Sdr.Station>) {
    val size = (22 * mv.resources.displayMetrics.density).toInt()
    fun mark(lat: Double, lon: Double, name: String, about: String, d: android.graphics.drawable.Drawable) { mv.overlays += Marker(mv).apply { position = GeoPoint(lat, lon); title = name; snippet = about; icon = d; setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER) } }
    planes.forEach { a -> if (a.lat != null) mark(a.lat!!, a.lon!!, a.callsign ?: a.hex, listOfNotNull(a.emergency?.let { tr(it) }, a.altitudeFt?.let { "%,d ft".format(it) }, a.speedKn?.let { "$it kn" }, timeAgo(a.heardAt)).joinToString(" · "),
        heading(if (a.emergency != null) StPaulMeshPalette.Danger.toArgb() else StPaulMeshPalette.MeshCore.toArgb(), size, a.trackDeg)) }
    ships.forEach { v -> if (v.lat != null) mark(v.lat!!, v.lon!!, v.name ?: v.mmsi.toString(), listOfNotNull(v.typeName?.let { tr(it) }, v.speedKn?.let { "%.1f kn".format(it) }, v.destination?.let { "→ $it" }, timeAgo(v.heardAt)).joinToString(" · "),
        heading(StPaulMeshPalette.SchmidtBrick.toArgb(), size, (v.headingDeg?.toDouble() ?: v.courseDeg).takeIf { v.kind == org.highbridge.sdr.Ship.Kind.SHIP })) }
    stations.forEach { s -> if (s.lat != null) mark(s.lat, s.lon!!, s.call, listOf(s.text, timeAgo(s.at)).filter { it.isNotBlank() }.joinToString(" · "), dot(StPaulMeshPalette.Aprs.toArgb(), 26)) }
}

/** Fixed Web Mercator cells keep cluster membership stable when panning. */
internal fun markerCell(lat: Double, lon: Double, zoom: Int): Pair<Int,Int> {
    val cells = 8 shl zoom.coerceIn(0, 17)
    val y = kotlin.math.asinh(kotlin.math.tan(Math.toRadians(lat.coerceIn(-85.05112878,85.05112878))))
    return (((lon + 180) / 360 * cells).toInt().coerceIn(0,cells-1) to
        ((1 - y / Math.PI) * 0.5 * cells).toInt().coerceIn(0,cells-1))
}

private fun groupMarker(mv: MapView, group: List<NodeEntity>, zoom: Int) = Marker(mv).apply {
    position = GeoPoint(group.map { it.lat!! }.average(), group.map { it.lon!! }.average())
    title = "${group.size} stations"
    snippet = group.take(4).joinToString { it.longName }
    val size = (36 * mv.resources.displayMetrics.density).toInt().coerceAtLeast(32)
    val bitmap = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    val center = size / 2f
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    paint.color = AColor.WHITE
    canvas.drawCircle(center,center,center,paint)
    paint.color = AColor.rgb(24,65,59)
    canvas.drawCircle(center,center,center * .9f,paint)
    paint.color = AColor.WHITE
    paint.textAlign = android.graphics.Paint.Align.CENTER
    paint.textSize = size * .33f
    canvas.drawText(if (group.size > 999) "999+" else group.size.toString(), center, center - (paint.ascent()+paint.descent())/2, paint)
    icon = android.graphics.drawable.BitmapDrawable(mv.resources, bitmap)
    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
    setOnMarkerClickListener { marker, map ->
        map.controller.animateTo(marker.position, (zoom + 2).coerceAtMost(17).toDouble(), 350L)
        true
    }
}

private fun nodeMarker(mv: MapView, n: NodeEntity, me: Pair<Double, Double>?, onOpen: () -> Unit) = Marker(mv).apply {
    position = GeoPoint(n.lat!!, n.lon!!)
    val repeater = n.longName.contains("repeater", true) || n.longName.contains("rptr", true)
    icon = dot(protocolColorOf(n.protocol).toArgb(), if (repeater) 30 else 26, square = repeater)
    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
    title = n.longName
    snippet = buildString {
        append(timeAgo(n.lastHeardMs))
        n.snr?.let { append(" · SNR %.1f dB".format(it)) }
        if (me != null) append(" · " + Geo.formatDistance(Geo.distanceM(me.first, me.second, n.lat, n.lon), false))
    }
    setOnMarkerClickListener { m, _ -> if (m.isInfoWindowShown) { onOpen(); true } else { m.showInfoWindow(); true } }
}

/** Colours each range-test reception by SNR: green strong, gold fair, brick weak. */
private fun drawRange(mv: MapView, samples: List<RangeTestEntity>) {
    for (r in samples) {
        val lat = r.lat ?: continue; val lon = r.lon ?: continue
        val snr = r.snr ?: -20f
        val c = when { snr >= 0 -> StPaulMeshPalette.Wave; snr >= -10 -> StPaulMeshPalette.Gold; else -> StPaulMeshPalette.SchmidtBrick }
        mv.overlays += Polygon(mv).apply {
            points = Polygon.pointsAsCircle(GeoPoint(lat, lon), 60.0)
            fillPaint.color = c.copy(alpha = .55f).toArgb(); outlinePaint.color = AColor.TRANSPARENT
            title = "SNR %.1f · RSSI ${r.rssi}".format(snr)
        }
    }
}

private fun drawFences(mv: MapView, fences: List<GeofenceEntity>) {
    for (g in fences.filter { it.active }) {
        val pts = Geo.parsePoints(g.points).map { GeoPoint(it.first, it.second) }
        if (pts.isEmpty()) continue
        val color = StPaulMeshPalette.SchmidtBrick.toArgb()
        when (g.kind) {
            "CIRCLE" -> mv.overlays += Polygon(mv).apply { points = Polygon.pointsAsCircle(pts[0], g.radiusM); fillPaint.color = AColor.argb(30, 142, 59, 43); outlinePaint.color = color; title = g.name }
            "POLYGON" -> mv.overlays += Polygon(mv).apply { points = pts; fillPaint.color = AColor.argb(30, 142, 59, 43); outlinePaint.color = color; title = g.name }
            "TRAIL" -> mv.overlays += Polyline(mv).apply { setPoints(pts); outlinePaint.color = color; outlinePaint.strokeWidth = 6f; title = g.name }
        }
    }
}

/**
 * USGS The National Map tiles: public domain (US government work), so saving areas for offline use is
 * allowed, unlike OpenStreetMap's servers. Coverage is the United States. ArcGIS order is z/y/x.
 */
private class UsgsTiles(private val layer: String) : org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase(
    "USGS-$layer", 0, 16, 256, "", arrayOf("https://basemap.nationalmap.gov/arcgis/rest/services/$layer/MapServer/tile/"),
    "USGS The National Map",
    org.osmdroid.tileprovider.tilesource.TileSourcePolicy(2, org.osmdroid.tileprovider.tilesource.TileSourcePolicy.FLAG_USER_AGENT_MEANINGFUL)
) {
    override fun getTileURLString(pMapTileIndex: Long): String =
        baseUrl + org.osmdroid.util.MapTileIndex.getZoom(pMapTileIndex) + "/" + org.osmdroid.util.MapTileIndex.getY(pMapTileIndex) + "/" + org.osmdroid.util.MapTileIndex.getX(pMapTileIndex)
}

/** Draws each node's latest traceroute as a line through every hop whose position is known; dashed where a hop has no position. */
private fun drawRoutes(mv: MapView, routes: List<org.highbridge.app.data.RouteEntity>, nodes: List<NodeEntity>, me: Pair<Double, Double>?) {
    val pos = nodes.filter { it.lat != null && it.lon != null }.associate { "${it.protocol}|${it.id}" to GeoPoint(it.lat!!, it.lon!!) }
    for (r in routes.distinctBy { it.protocol + it.destId }) {
        val ids = r.hops.split(',').filter { it.isNotBlank() } + r.destId
        val known = ids.map { pos["${r.protocol}|$it"] }
        val pts = listOfNotNull(me?.let { GeoPoint(it.first, it.second) }) + known.filterNotNull()
        if (pts.size < 2) continue
        mv.overlays += Polyline(mv).apply {
            setPoints(pts)
            outlinePaint.color = protocolColorOf(r.protocol).toArgb(); outlinePaint.strokeWidth = 5f
            if (known.any { it == null }) outlinePaint.pathEffect = android.graphics.DashPathEffect(floatArrayOf(18f, 12f), 0f)
            title = "Traceroute to ${r.destId}: ${ids.size - 1} hop${if (ids.size == 2) "" else "s"}" + (if (r.snrs.isNotBlank()) " · SNR ${r.snrs}" else "")
        }
    }
}
