@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui.screens

import org.highbridge.app.ui.tr

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.launch
import org.highbridge.app.HighbridgeApp
import org.highbridge.app.LocalNav
import org.highbridge.app.data.WardriveSampleEntity
import org.highbridge.app.pro.WardriveRules
import org.highbridge.app.pro.WardriveRules.Mode
import org.highbridge.app.pro.WardriveRules.Palette
import org.highbridge.app.radio.Wardriver
import org.highbridge.app.ui.HbCard
import org.highbridge.app.ui.HbHeader
import org.highbridge.app.ui.HistoryChart
import org.highbridge.app.ui.SectionLabel
import org.highbridge.app.ui.timeAgo
import org.highbridge.app.ui.toast
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.protocol.meshcore.MC
import org.highbridge.protocol.meshcore.MeshCoreRadio
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon
import org.osmdroid.views.overlay.Polyline
import java.io.File

/** Wardriving: drive or walk around with your radio and map where the mesh reaches. */
@Composable
fun WardriveScreen() {
    val app = HighbridgeApp.instance
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val wd = app.radios.wardriver
    val st by wd.state.collectAsState()
    val radios by app.radios.radios.collectAsState()
    val choices = Wardriver.PROTOCOLS
    // Start on the network you wardrove last, when that radio is connected, so a MeshCore driver with both
    // radios connected isn't quietly switched to Meshtastic.
    val last = choices.firstOrNull { it.name == app.prefs.wardriveProto.value }
    var proto by remember { mutableStateOf(st.protocol ?: last?.takeIf { it in radios } ?: choices.firstOrNull { it in radios } ?: last ?: ProtocolType.MESHTASTIC) }
    var tab by remember { mutableIntStateOf(0) }
    /** A finished session picked under Sessions to look at on the map; null = the one recording now. */
    var shown by remember { mutableStateOf<Long?>(null) }

    // Keep the screen on while this screen is open and recording, like a dash-mounted map.
    DisposableEffect(st.running) {
        val w = (ctx as? ComponentActivity)?.window
        if (st.running) w?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { w?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
    // osmdroid shuts a map down for good whenever it leaves the window, which happens every time you scroll it out of
    // sight or switch tabs. So the map stays alive while it's out of sight, and this screen shuts it down when it closes.
    val mapView = remember {
        // Starts where you are or where the main map was; the drive's first fix takes over from there.
        val app = HighbridgeApp.instance
        val at = org.highbridge.app.pro.field.MapStart.run { pick(app.radios.myLocation.value, decode(app.prefs.checkup(KEY)), emptyList()) }
        MapView(ctx).apply { setDestroyMode(false); setMultiTouchControls(true); setTileSource(TileSourceFactory.MAPNIK)
            controller.setZoom(if (at.rank == 3) 15.0 else at.zoom); controller.setCenter(GeoPoint(at.lat, at.lon)) }
    }
    DisposableEffect(Unit) { onDispose { mapView.onDetach() } }

    Column(Modifier.fillMaxSize().imePadding()) {
        HbHeader(tr("Wardriving"), tr("Map where the mesh reaches"), onBack = { nav.popBackStack() }, actions = {
            TextButton(onClick = { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(wd.coverageUrl(proto)))) }) { Text(tr("Live map")) }
        })
        TabRow(tab, containerColor = MaterialTheme.colorScheme.background) {
            listOf("Drive", "Log", "Sessions", "Settings").forEachIndexed { i, t -> Tab(tab == i, { tab = i }, text = { Text(tr(t), maxLines = 1) }) }
        }
        when (tab) {
            0 -> DriveTab(mapView, proto, { proto = it }, shown, { shown = null })
            1 -> LogTab()
            2 -> SessionsTab(onShow = { shown = it; tab = 0 })
            else -> SettingsTab(proto)
        }
    }
}

@Composable
private fun DriveTab(mapView: MapView, proto: ProtocolType, setProto: (ProtocolType) -> Unit, shown: Long?, backToLive: () -> Unit) {
    val app = HighbridgeApp.instance
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val wd = app.radios.wardriver
    val st by wd.state.collectAsState()
    val radios by app.radios.radios.collectAsState()
    val upload by app.prefs.wardriveUpload.collectAsState()
    val fwd by app.prefs.wdFwdUrl.collectAsState()
    val modePref by app.prefs.wdMode.collectAsState()
    val palette = Palette.of(app.prefs.wdPalette.collectAsState().value)
    val opacity by app.prefs.wdOpacity.collectAsState()
    val squares by app.prefs.wdSquares.collectAsState()
    val grid by app.prefs.wdGrid.collectAsState()
    val showHeld by app.prefs.wdShowHeld.collectAsState()
    val lines by app.prefs.wdLines.collectAsState()
    val marker by app.prefs.wdMarker.collectAsState()
    val meshCore = proto == ProtocolType.MESHCORE
    val mode = remember(modePref, proto, st.running, st.mode) { if (st.running) st.mode ?: wd.modeFor(proto) else wd.modeFor(proto) }
    val net = Wardriver::networkName
    val session = shown ?: st.session
    val samples by remember(session) { app.db.dao().wardriveSession(session) }.collectAsState(emptyList())
    var askShare by remember { mutableStateOf(false) }

    fun begin() = runCatching { wd.start(proto) }.onFailure { ctx.toast(it.message, long = true) }
    val consentV by app.prefs.wardriveConsentVersion.collectAsState()
    val consented = consentV >= Wardriver.CONSENT_VERSION
    var startAfterConsent by remember { mutableStateOf(true) }
    // Wardriving maps where the radio hears the mesh, so it needs precise location, also with the screen off (shown by a
    // notification with a Stop button). Asked here, when you start, never at launch.
    val askPrecise = org.highbridge.app.ui.rememberPermissionAsk("location-precise", org.highbridge.app.ui.Perms.location(precise = true),
        tr("Wardriving records where your radio hears the mesh, so it needs your precise location, also while the screen is off. A notification shows while it runs, with a button to stop."),
        granted = { org.highbridge.app.ui.Perms.hasPrecise(it) }) { ok ->
        when {
            !ok -> ctx.toast(tr("Wardriving needs precise location. Nothing was started."), long = true)
            !consented -> { startAfterConsent = true; askShare = true }
            else -> begin()
        }
    }
    if (askShare) ShareConsentDialog(startAfterConsent, onDismiss = { askShare = false }) { shared ->
        askShare = false
        if (startAfterConsent) begin()
    }

    // Follow your position until you drag the map yourself; the button on the map turns it back on.
    var follow by remember { mutableStateOf(true) }
    DisposableEffect(mapView) {
        @SuppressLint("ClickableViewAccessibility")
        val l = android.view.View.OnTouchListener { v, e ->
            v.parent?.requestDisallowInterceptTouchEvent(true)   // let the map, not the page, take drags that start on it
            if (e.actionMasked == android.view.MotionEvent.ACTION_MOVE) follow = false
            false
        }
        mapView.setOnTouchListener(l)
        onDispose { mapView.setOnTouchListener(null) }
    }
    val contacts by remember(radios) { (radios[ProtocolType.MESHCORE] as? MeshCoreRadio)?.contacts ?: kotlinx.coroutines.flow.MutableStateFlow(emptyMap()) }.collectAsState()
    LaunchedEffect(samples, palette, opacity, squares, grid, showHeld, lines, contacts) {
        drawWardrive(mapView, samples, palette, opacity, squares, grid, showHeld, if (lines) contacts.values.toList() else emptyList())
    }
    LaunchedEffect(shown, samples) {
        if (shown != null && samples.isNotEmpty()) {
            follow = false
            runCatching { mapView.zoomToBoundingBox(org.osmdroid.util.BoundingBox.fromGeoPoints(samples.map { GeoPoint(it.lat, it.lon) }).increaseByScale(1.3f), true, 40) }
        }
    }
    LaunchedEffect(st.fix, st.bearing, marker) {
        mapView.overlays.removeAll { it is Marker && it.id == "me" }
        val (la, lo) = st.fix ?: return@LaunchedEffect
        mapView.overlays += Marker(mapView).apply {
            id = "me"; position = GeoPoint(la, lo); setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER); infoWindow = null
            icon = markerIcon(ctx, marker, st.bearing ?: 0f); setOnMarkerClickListener { _, _ -> true }
        }
        mapView.invalidate()
    }
    var centered by remember { mutableStateOf(false) }
    LaunchedEffect(st.fix, follow) {
        val (la, lo) = st.fix ?: return@LaunchedEffect
        if (!follow || shown != null) return@LaunchedEffect
        val here = GeoPoint(la, lo)
        // Jump the first time, then glide only when you've actually moved, so the map isn't nudged on every update.
        if (!centered) { mapView.controller.setCenter(here); centered = true }
        else if ((mapView.mapCenter as GeoPoint).distanceToAsDouble(here) > 15) mapView.controller.animateTo(here)
    }

    LazyColumn {
        item {
            Row(Modifier.padding(16.dp, 8.dp, 16.dp, 0.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Wardriver.PROTOCOLS.forEach { p -> FilterChip(proto == p, { if (!st.running) setProto(p) }, { Text(net(p)) }) }
            }
        }
        if (!st.running) item {
            Column(Modifier.padding(horizontal = 16.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Mode.entries.filter { meshCore || !it.meshCoreOnly }.forEach { m ->
                        FilterChip(mode == m, { app.prefs.setWdMode(m.name); if (m != Mode.MANUAL) app.prefs.setWardrivePing(true) }, { Text(tr(m.label)) })
                    }
                }
                Text(tr(mode.help), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item {
            HbCard(Modifier.padding(16.dp, 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(12.dp).background(if (st.running) Color(0xFF2EA043) else MaterialTheme.colorScheme.outline, CircleShape))
                    Text(if (st.running) "  ${net(st.protocol)} ${tr(st.mode?.label ?: "")} · ${st.note}" else "  " + tr("Not recording"),
                        Modifier.weight(1f), fontWeight = FontWeight.Bold)
                    st.noise?.takeIf { st.running }?.let { n -> NoiseChip(n, st.noiseBase) }
                }
                if (st.running || st.samples > 0) {
                    FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Count("TX", "${st.pingsHeard}/${st.pings}"); Count("RX", "${st.rx}")
                        if (st.protocol == ProtocolType.MESHCORE) { Count("DISC", "${st.disc}"); Count("TRC", "${st.traces}") }
                        if (st.held > 0) Count(tr("Held"), "${st.held}")
                        if (upload) Count(tr("Map"), "${st.uploaded}")
                        if (fwd.isNotBlank()) Count(tr("Sent"), "${st.forwarded}")
                    }
                    val gps = listOfNotNull(
                        st.accuracyM?.let { tr("GPS ±%.0f m").format(it) },
                        st.altitudeM?.let { tr("%.0f m up").format(it) },
                        st.sinceLastM?.let { tr("%.0f m since the last ping").format(it) },
                        st.bestSnr?.let { tr("best SNR %.1f dB").format(it) })
                    if (gps.isNotEmpty()) Text(gps.joinToString(" · "), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    st.listening?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary) }
                    if (upload && st.uploadError != null) Text(tr("Last try to share failed: %s").format(st.uploadError), fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                    if (st.forwardError != null) Text(tr("Your endpoint: %s").format(st.forwardError), fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                }
                FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!st.running) Button(onClick = {
                        if (proto !in radios) ctx.toast(tr("Connect your %s radio first").format(net(proto)), long = true)
                        else askPrecise()
                    }) { Text(tr("Start")) }
                    else {
                        Button(onClick = { wd.stop(tr("Stopped")) }) { Text(tr("Stop")) }
                        OutlinedButton(onClick = { wd.pingNow()?.let { ctx.toast(it) } }) { Text(tr("Ping now")) }
                    }
                    if (upload || fwd.isNotBlank()) OutlinedButton(onClick = { scope.launch { ctx.toast(shareMessage(wd.uploadAll()), long = true) } }) { Text(tr("Share now")) }
                }
            }
        }
        if (st.top.isNotEmpty()) item {
            Column(Modifier.padding(horizontal = 16.dp)) {
                Text(tr("Best heard last time"), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                st.top.forEachIndexed { i, h ->
                    Text("${i + 1}. ${wd.name(h.id)}" + (h.snr?.let { " · SNR %.1f dB".format(it) } ?: "") + (h.rssi?.let { " · $it dBm" } ?: ""), fontSize = 13.sp)
                }
            }
        }
        item {
            if (shown != null) Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Showing a past session"), Modifier.weight(1f), fontSize = 13.sp)
                TextButton(onClick = { backToLive(); follow = true }) { Text(tr("Back to now")) }
            }
            // osmdroid draws outside its own bounds while it loads and scrolls, which covered the buttons above,
            // so the map lives in a clipped box.
            Box(Modifier.fillMaxWidth().height(340.dp).padding(16.dp, 8.dp).clip(RoundedCornerShape(12.dp)).clipToBounds()) {
                AndroidView({ (mapView.parent as? android.view.ViewGroup)?.removeView(mapView); mapView }, Modifier.fillMaxSize())
                if (!follow && st.fix != null) SmallFloatingActionButton(onClick = { follow = true; backToLive(); st.fix?.let { (la, lo) -> mapView.controller.animateTo(GeoPoint(la, lo)) } },
                    modifier = Modifier.align(Alignment.BottomEnd).padding(10.dp)) { Icon(Icons.Default.MyLocation, tr("Follow me")) }
            }
            FlowRow(Modifier.padding(16.dp, 0.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                listOf(palette.strong to "Strong", palette.fair to "Fair", palette.weak to "Weak", palette.veryWeak to "Very weak", palette.none to "Nothing heard")
                    .forEach { (c, l) -> Text("● " + tr(l), color = Color(0xFF000000.toInt() or c), fontSize = 12.sp) }
                if (showHeld) Text("○ " + tr("Held back"), color = Color(0xFFE0B000), fontSize = 12.sp)
            }
        }
        item {
            Text(tr("Pings stop near your region's airtime limit. Every mode also records what your radio overhears."),
                Modifier.padding(16.dp, 8.dp), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// Prominent disclosure and consent before any location leaves the phone. Asked again whenever the disclosure or the
// recipient changes (Wardriver.CONSENT_VERSION), so an old yes never covers something different.
@Composable
private fun ShareConsentDialog(startAfterConsent: Boolean, onDismiss: () -> Unit, onDone: (shared: Boolean) -> Unit) {
    val p = HighbridgeApp.instance.prefs
    org.highbridge.app.ui.HbAlertDialog(onDismissRequest = onDismiss,
        title = { Text(tr("Share your coverage?")) },
        text = { Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(tr("While wardriving, Highbridge uses your precise location, also with the screen off, to record where your radio hears the mesh. These recordings stay on this phone."))
            Text(tr("If you share, St. Paul Mesh (stpaulmesh.com) receives each sample's position rounded to about 10 m, its time and signal readings, every couple of minutes while you drive. The results appear on a public coverage map."))
            Text(tr("No names, node IDs or device details are sent. Positions with times can still reveal where you travelled, so set a home privacy circle below: nothing inside it is recorded or shared."))
            Text(tr("You can stop sharing any time on this screen or under Settings › Privacy and data; samples not yet sent then stay on your phone. Deleting a session here removes it from your phone, not from the public map."),
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } },
        confirmButton = { TextButton(onClick = {
            p.setWardriveUpload(true); p.setWardriveAsked(true); p.setWardriveConsentVersion(Wardriver.CONSENT_VERSION)
            onDone(true) }) { Text(tr(if (startAfterConsent) "Share and start" else "Share")) } },
        dismissButton = { TextButton(onClick = {
            p.setWardriveUpload(false); p.setWardriveAsked(true)
            onDone(false) }) { Text(tr("Keep on my phone")) } })
}

@Composable
private fun Count(label: String, value: String) {
    Box(Modifier.background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 3.dp)) {
        Text("$label $value", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** The noise floor, coloured against your quietest readings this session: green near them, yellow higher, red much higher. */
@Composable
private fun NoiseChip(noise: Int, base: Int?) {
    val over = base?.let { noise - it } ?: 0
    val c = when { over <= 3 -> Color(0xFF2EA043); over <= 8 -> Color(0xFFD4A017); else -> Color(0xFFC83228) }
    Box(Modifier.background(c, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp)) {
        Text(tr("Noise %d dBm").format(noise), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

/** Draws a session's coverage: dots or grid squares, held-back pings as yellow rings, lines to the repeaters that answered. */
private fun drawWardrive(mv: MapView, samples: List<WardriveSampleEntity>, palette: Palette, opacityPct: Int, squares: Boolean, grid: Int,
                         showHeld: Boolean, repeaters: List<MC.Contact>) {
    mv.overlays.removeAll { it is Polygon || it is Polyline }
    val alpha = (opacityPct.coerceIn(30, 100) * 255) / 100
    val coverage = samples.filter { it.kind != WardriveRules.DEFER && it.kind != WardriveRules.NOISE }
    if (squares) {
        coverage.groupBy { WardriveRules.cellKey(it.lat, it.lon, grid) }.values.forEach { cell ->
            val best = cell.filter { it.heard > 0 && it.kind != WardriveRules.DEAD && it.kind != WardriveRules.DROP }.maxByOrNull { it.snr ?: -99f }
            val c = if (best != null) WardriveRules.color(best.kind, best.heard, best.snr, palette, alpha) else WardriveRules.color(WardriveRules.DEAD, 0, null, palette, alpha)
            mv.overlays += Polygon(mv).apply {
                points = WardriveRules.cellCorners(cell[0].lat, cell[0].lon, grid).map { GeoPoint(it.first, it.second) }
                fillPaint.color = c; outlinePaint.color = c; outlinePaint.strokeWidth = 1f
                setOnClickListener { _, _, _ -> false }
            }
        }
    } else coverage.forEach { s ->
        mv.overlays += Polygon(mv).apply {
            points = Polygon.pointsAsCircle(GeoPoint(s.lat, s.lon), 30.0)
            val c = WardriveRules.color(s.kind, s.heard, s.snr, palette, alpha); fillPaint.color = c; outlinePaint.color = c
            setOnClickListener { _, _, _ -> false }
        }
    }
    if (showHeld) samples.filter { it.kind == WardriveRules.DEFER }.forEach { s ->
        mv.overlays += Polygon(mv).apply {
            points = Polygon.pointsAsCircle(GeoPoint(s.lat, s.lon), 22.0)
            fillPaint.color = 0; outlinePaint.color = android.graphics.Color.rgb(224, 176, 0); outlinePaint.strokeWidth = 5f
            setOnClickListener { _, _, _ -> false }
        }
    }
    if (repeaters.isNotEmpty()) {
        val placed = repeaters.filter { it.lat != 0.0 || it.lon != 0.0 }.map { MC.hex(it.publicKey) to GeoPoint(it.lat, it.lon) }
        coverage.filter { it.heard > 0 && it.source != null && it.kind in setOf(WardriveRules.HEARD, WardriveRules.DISC, WardriveRules.TRACE) }.forEach { s ->
            val id = s.source!!.removePrefix("rpt:").lowercase()
            val to = placed.filter { (k, _) -> k.startsWith(id) || id.startsWith(k) }.singleOrNull()?.second ?: return@forEach
            mv.overlays += Polyline(mv).apply {
                setPoints(listOf(GeoPoint(s.lat, s.lon), to))
                outlinePaint.color = WardriveRules.color(s.kind, s.heard, s.snr, palette, 140); outlinePaint.strokeWidth = 3f
                setOnClickListener { _, _, _ -> false }
            }
        }
    }
    mv.invalidate()
}

/** Your position on the map: an arrow that turns with your heading, or a symbol you picked. */
private fun markerIcon(ctx: android.content.Context, style: String, bearing: Float): BitmapDrawable {
    val d = ctx.resources.displayMetrics.density
    val size = (34 * d).toInt()
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(bmp)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    val symbol = MARKERS.firstOrNull { it.first == style }?.second
    if (symbol == null) {
        // Arrow: blue with a white edge, pointing the way you're heading.
        c.rotate(bearing, size / 2f, size / 2f)
        val path = android.graphics.Path().apply {
            moveTo(size / 2f, size * 0.08f); lineTo(size * 0.82f, size * 0.88f); lineTo(size / 2f, size * 0.68f); lineTo(size * 0.18f, size * 0.88f); close()
        }
        p.color = android.graphics.Color.rgb(25, 118, 210); p.style = Paint.Style.FILL; c.drawPath(path, p)
        p.color = android.graphics.Color.WHITE; p.style = Paint.Style.STROKE; p.strokeWidth = 2.5f * d; c.drawPath(path, p)
    } else {
        p.color = android.graphics.Color.WHITE; c.drawCircle(size / 2f, size / 2f, size / 2f - d, p)
        p.textSize = size * 0.62f; p.textAlign = Paint.Align.CENTER
        c.drawText(symbol, size / 2f, size / 2f - (p.descent() + p.ascent()) / 2, p)
    }
    return BitmapDrawable(ctx.resources, bmp)
}

/** Position marker styles: name to the symbol drawn (none = the heading arrow). */
private val MARKERS = listOf("ARROW" to null, "CAR" to "🚗", "BIKE" to "🚲", "WALK" to "🚶", "BOAT" to "⛵", "DOG" to "🐕")

@Composable
private fun LogTab() {
    val app = HighbridgeApp.instance
    val ctx = LocalContext.current
    val clip = LocalClipboardManager.current
    val wd = app.radios.wardriver
    val log by wd.log.collectAsState()
    val st by wd.state.collectAsState()
    var filter by remember { mutableStateOf("ALL") }
    var search by remember { mutableStateOf("") }
    val shownLog = log.filter { e ->
        (filter == "ALL" || (filter == "ERRORS" && e.error) || e.type == filter) &&
            (search.isBlank() || e.text.contains(search, true) || (e.repeater?.contains(search, true) == true))
    }
    Column(Modifier.fillMaxSize()) {
        FlowRow(Modifier.padding(16.dp, 8.dp, 16.dp, 0.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("ALL" to "All", "TX" to "TX", "RX" to "RX", "DISC" to "DISC", "TRACE" to "TRACE", "HELD" to "Held", "ERRORS" to "Errors").forEach { (k, l) ->
                FilterChip(filter == k, { filter = k }, { Text(tr(l)) })
            }
        }
        OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth().padding(16.dp, 4.dp), singleLine = true, label = { Text(tr("Search by repeater or text")) })
        Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = {
                clip.setText(AnnotatedString(shownLog.reversed().joinToString("\n") { e -> "%tT %s %s".format(e.timeMs, e.type, e.text) }))
                ctx.toast(tr("Copied"))
            }, enabled = shownLog.isNotEmpty()) { Text(tr("Copy log")) }
            val scope = rememberCoroutineScope()
            TextButton(onClick = { scope.launch { exportSession(ctx, st.session) } }, enabled = st.session != 0L) { Text(tr("Export samples (CSV)")) }
            TextButton(onClick = { wd.clearLog() }, enabled = log.isNotEmpty()) { Text(tr("Clear")) }
        }
        if (shownLog.isEmpty()) Text(tr(if (log.isEmpty()) "Nothing yet. The log fills while you wardrive." else "Nothing matches."), Modifier.padding(16.dp), fontSize = 13.sp)
        LazyColumn(Modifier.fillMaxSize()) {
            items(shownLog) { e ->
                Row(Modifier.fillMaxWidth().padding(16.dp, 4.dp), verticalAlignment = Alignment.Top) {
                    Text("%tR".format(e.timeMs), fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Box(Modifier.padding(horizontal = 6.dp).background(typeColor(e.type, e.error), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp)) {
                        Text(e.type, fontSize = 10.sp, color = Color.White, fontWeight = FontWeight.Bold)
                    }
                    Text(e.text, Modifier.weight(1f), fontSize = 13.sp, color = if (e.error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}

private fun typeColor(type: String, error: Boolean) = when {
    error -> Color(0xFFC83228)
    type == "TX" -> Color(0xFF2E7D32); type == "RX" -> Color(0xFF7B1FA2); type == "DISC" || type == "TRACE" -> Color(0xFF00838F)
    type == "HELD" -> Color(0xFFB08800); else -> Color(0xFF607D8B)
}

/** Writes a session's samples to a CSV file and opens the share sheet. */
private suspend fun exportSession(ctx: android.content.Context, session: Long) {
    val rows = HighbridgeApp.instance.db.dao().wardriveSessionNow(session).map { Wardriver.rowOf(it) }
    if (rows.isEmpty()) { ctx.toast(tr("Nothing recorded in this session yet")); return }
    val dir = File(ctx.cacheDir, "exports").apply { mkdirs() }
    val f = File(dir, "wardrive-%tF-%tH%tM.csv".format(session, session, session))
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { f.writeText(WardriveRules.csv(rows)) }
    shareFile(ctx, f, "text/csv")
}

@Composable
private fun SessionsTab(onShow: (Long) -> Unit) {
    val app = HighbridgeApp.instance
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val st by app.radios.wardriver.state.collectAsState()
    val sessions by app.db.dao().wardriveSessions().collectAsState(emptyList())
    var graph by remember { mutableStateOf<Long?>(null) }
    LazyColumn {
        if (sessions.isEmpty()) item { Text(tr("None yet."), Modifier.padding(16.dp), fontSize = 13.sp) }
        items(sessions, key = { it.session }) { s ->
            Column(Modifier.fillMaxWidth().padding(16.dp, 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${Wardriver.networkName(ProtocolType.entries.firstOrNull { it.name == s.protocol })} · " +
                        (s.mode?.let { m -> tr(Mode.entries.firstOrNull { it.name == m }?.label ?: m) + " · " } ?: "") + timeAgo(s.firstMs),
                        Modifier.weight(1f), fontWeight = FontWeight.Bold)
                    if (st.running && st.session == s.session) Box(Modifier.background(Color(0xFFC83228), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 1.dp)) {
                        Text(tr("LIVE"), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Text(tr("%d samples · %d min").format(s.samples, (s.lastMs - s.firstMs) / 60_000) +
                    tr(" · %d pings, %d discoveries, %d traces · %d noise readings").format(s.pings, s.disc, s.traces, s.noiseReadings) +
                    (if (s.pending > 0) " · " + tr("%d not shared yet").format(s.pending) else ""), fontSize = 12.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    TextButton(onClick = { onShow(s.session) }) { Text(tr("Show on map")) }
                    if (s.noiseReadings > 0) TextButton(onClick = { graph = if (graph == s.session) null else s.session }) { Text(tr("Noise floor")) }
                    TextButton(onClick = { scope.launch { exportSession(ctx, s.session) } }) { Text(tr("Export CSV")) }
                    if (!(st.running && st.session == s.session)) TextButton(onClick = { scope.launch { app.db.dao().deleteWardriveSession(s.session) } }) { Text(tr("Delete")) }
                }
                if (graph == s.session) {
                    val pts by produceState(emptyList<Pair<Long, Double>>(), s.session) {
                        val rows = app.db.dao().wardriveNoise(s.session)
                        value = (rows.filter { it.kind == WardriveRules.NOISE }.ifEmpty { rows }).map { it.timeMs to it.noise!!.toDouble() }
                    }
                    HistoryChart(tr("Noise floor"), pts, "dBm")
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        }
        item { Text(tr("Deleting a session removes it from this phone. Coverage already shared stays on the map, mixed with everyone else's."),
            Modifier.padding(16.dp), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun SettingsTab(proto: ProtocolType) {
    val app = HighbridgeApp.instance
    val p = app.prefs
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val st by app.radios.wardriver.state.collectAsState()
    val me by app.radios.myLocation.collectAsState()
    val radios by app.radios.radios.collectAsState()
    val mc = radios[ProtocolType.MESHCORE] as? MeshCoreRadio
    val repeaters = (mc?.contacts?.collectAsState()?.value ?: emptyMap()).values.filter { it.isRepeater }.sortedBy { it.name.lowercase() }
    val meshCore = proto == ProtocolType.MESHCORE
    val consented = p.wardriveConsentVersion.collectAsState().value >= Wardriver.CONSENT_VERSION
    var askShare by remember { mutableStateOf(false) }
    if (askShare) ShareConsentDialog(startAfterConsent = false, onDismiss = { askShare = false }) { askShare = false }

    LazyColumn(Modifier.fillMaxSize()) {
        item { SectionLabel(tr("Pings")) }
        item {
            Column(Modifier.padding(horizontal = 16.dp)) {
                Text(tr("Every"))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    WardriveRules.INTERVALS.forEach { s -> FilterChip(p.wdInterval.collectAsState().value == s, { p.setWdInterval(s) }, { Text("$s s") }) }
                }
                Text(tr("Meshtastic never pings more than once a minute, and Passive mode asks every 30 seconds."), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(tr("After moving at least"), Modifier.padding(top = 8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(25, 50, 100, 250).forEach { m -> FilterChip(p.wdMinDist.collectAsState().value == m, { p.setWdMinDist(m) }, { Text("$m m") }) }
                }
                SettingSwitch(tr("Include my position in pings"),
                    tr("MeshCore: off sends only a random tag, so people listening don't learn where you are. On adds your position, for coverage maps that read it from the air. Meshtastic pings are always positions."),
                    p.wdWithPos.collectAsState().value) { p.setWdWithPos(it) }
            }
        }
        if (meshCore) item {
            Column(Modifier.padding(horizontal = 16.dp)) {
                Text(tr("Trace mode's repeater"), Modifier.padding(top = 8.dp))
                RepeaterField(p.wdTraceId.collectAsState().value, { p.setWdTraceId(it) }, repeaters, tr("Its id: 2, 4 or 8 hex digits"), idLengths = setOf(2, 4, 8))
            }
        }
        item { SectionLabel(tr("Smart pinging")) }
        item {
            Column(Modifier.padding(horizontal = 16.dp)) {
                SettingSwitch(tr("Skip squares already covered"),
                    tr("Holds a ping back in a square where you already heard the mesh recently, and sends it as soon as you reach a square that hasn't. Saves airtime on roads you drive every day. Discovery requests aren't held back."),
                    p.wdSmart.collectAsState().value) { p.setWdSmart(it) }
                Text(tr("Covered means heard within"))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(1, 7, 14, 30, 90).forEach { d -> FilterChip(p.wdSmartDays.collectAsState().value == d, { p.setWdSmartDays(d) }, { Text(tr("%d d").format(d)) }) }
                }
                Text(tr("Square size"), Modifier.padding(top = 8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(p.wdGrid.collectAsState().value == 300, { p.setWdGrid(300) }, { Text(tr("300 m (simpler)")) })
                    FilterChip(p.wdGrid.collectAsState().value == 100, { p.setWdGrid(100) }, { Text(tr("100 m (detailed)")) })
                }
                SettingSwitch(tr("Show held-back pings"), tr("Yellow rings on the map where a ping was held back."), p.wdShowHeld.collectAsState().value) { p.setWdShowHeld(it) }
            }
        }
        item { SectionLabel(tr("Your vehicle")) }
        item {
            Column(Modifier.padding(horizontal = 16.dp)) {
                Text(tr("A repeater riding along with you would make everywhere look covered. Enter its id and Highbridge ignores it; a copy that came through it counts for the repeater before it."),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                RepeaterField(p.wdCarId.collectAsState().value, { p.setWdCarId(it) }, repeaters, tr("Your vehicle's repeater (optional)"))
                SettingSwitch(tr("Ignore very strong signals"), tr("Anything at −30 dBm or stronger is a radio right next to you, not the mesh."),
                    p.wdDropStrong.collectAsState().value) { p.setWdDropStrong(it) }
            }
        }
        item { SectionLabel(tr("Session")) }
        item {
            Column(Modifier.padding(horizontal = 16.dp)) {
                if (meshCore) SettingSwitch(tr("Count unanswered requests as dead spots"), tr("When no repeater answers a discovery request, mark the spot as nothing heard."),
                    p.wdDiscDrop.collectAsState().value) { p.setWdDiscDrop(it) }
                SettingSwitch(tr("Stop after 30 minutes without moving"), tr("So a session doesn't run all night if you forget it."), p.wdAutoStop.collectAsState().value) { p.setWdAutoStop(it) }
                if (meshCore) SettingSwitch(tr("Remove #wardriving from the radio afterwards"), tr("Frees the channel slot when you stop."), p.wdRemoveCh.collectAsState().value) { p.setWdRemoveCh(it) }
            }
        }
        item { SectionLabel(tr("Sounds")) }
        item {
            Column(Modifier.padding(horizontal = 16.dp)) {
                val on = p.wdSounds.collectAsState().value
                SettingSwitch(tr("Sounds"), tr("So you can keep your eyes on the road."), on) { p.setWdSounds(it) }
                if (on) {
                    SettingSwitch(tr("Ping sent"), null, p.wdSoundPing.collectAsState().value) { p.setWdSoundPing(it) }
                    SettingSwitch(tr("A repeater answered"), null, p.wdSoundReply.collectAsState().value) { p.setWdSoundReply(it) }
                    SettingSwitch(tr("Radio lost (three beeps)"), null, p.wdSoundLost.collectAsState().value) { p.setWdSoundLost(it) }
                }
            }
        }
        item { SectionLabel(tr("Map")) }
        item {
            Column(Modifier.padding(horizontal = 16.dp)) {
                Text(tr("Colours"))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Palette.entries.forEach { pal -> FilterChip(p.wdPalette.collectAsState().value == pal.name, { p.setWdPalette(pal.name) }, { Text(tr(pal.label)) }) }
                }
                val op = p.wdOpacity.collectAsState().value
                Text(tr("Coverage opacity: %d%%").format(op), Modifier.padding(top = 8.dp))
                Slider(op.toFloat(), { p.setWdOpacity(it.toInt()) }, valueRange = 30f..100f, steps = 6)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(!p.wdSquares.collectAsState().value, { p.setWdSquares(false) }, { Text(tr("Dots")) })
                    FilterChip(p.wdSquares.collectAsState().value, { p.setWdSquares(true) }, { Text(tr("Grid squares")) })
                }
                Text(tr("Your position"), Modifier.padding(top = 8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MARKERS.forEach { (k, sym) -> FilterChip(p.wdMarker.collectAsState().value == k, { p.setWdMarker(k) }, { Text(sym ?: "➤") }) }
                }
                if (meshCore) SettingSwitch(tr("Lines to repeaters"), tr("Draws a line from each answer to the repeater that gave it, when the repeater shares its position."),
                    p.wdLines.collectAsState().value) { p.setWdLines(it) }
            }
        }
        if (meshCore) item { SectionLabel(tr("Repeater nicknames")) }
        if (meshCore) item {
            Column(Modifier.padding(horizontal = 16.dp)) {
                var text by remember { mutableStateOf(p.wdNicknames.value) }
                OutlinedTextField(text, { text = it; p.setWdNicknames(it) }, Modifier.fillMaxWidth(), minLines = 2,
                    label = { Text(tr("One per line: id=name")) }, placeholder = { Text("4e=Capitol\n77=Highland") })
                Text(tr("Up to 8 characters each. Shown in the log and the best-heard list, on this phone only."), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item { SectionLabel(tr("Sharing")) }
        item {
            Column(Modifier.padding(horizontal = 16.dp)) {
                SettingSwitch(tr("Share with the stpaulmesh.com map"),
                    tr("Sends position (rounded to about 10 m), time and signal only. No names, node IDs or anything about you."),
                    p.wardriveUpload.collectAsState().value && consented) { on ->
                    if (on && !consented) askShare = true else p.setWardriveUpload(on)
                }
                val home = p.wardriveHome.collectAsState().value
                val hideM = p.wardriveHideM.collectAsState().value
                Text(tr("Home privacy circle"), Modifier.padding(top = 8.dp))
                Text(if (home.isBlank()) tr("Not set. Set it at home so nothing is recorded within %d m of your house.").format(hideM)
                    else tr("Nothing is recorded within %d m of your home.").format(hideM), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = {
                        val here = st.fix ?: me
                        if (here == null) ctx.toast(tr("Waiting for your location")) else { p.setWardriveHome("%.5f,%.5f".format(java.util.Locale.US, here.first, here.second)); ctx.toast(tr("Home circle set here")) }
                    }) { Text(tr("I'm home: set it here")) }
                    if (home.isNotBlank()) TextButton(onClick = { p.setWardriveHome("") }) { Text(tr("Clear")) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(200, 400, 800).forEach { m -> FilterChip(hideM == m, { p.setWardriveHideM(m) }, { Text("$m m") }) }
                }
            }
        }
        if (meshCore) item {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(tr("Also send to your own endpoint"), fontWeight = FontWeight.SemiBold)
                Text(tr("For a coverage map you run yourself, or another one that takes wardriving data. MeshCore samples go there 50 at a time, in the JSON other wardriving maps accept: type, position, time, noise floor, signal and the repeaters involved. Only what you record after saving the address is sent."),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                var url by remember { mutableStateOf(p.wdFwdUrl.value) }
                var confirmFwd by remember { mutableStateOf<String?>(null) }
                var key by remember { mutableStateOf(p.wdFwdKey.value) }
                OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("https address or setup link")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                OutlinedTextField(key, { key = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("API key (optional)")) },
                    visualTransformation = PasswordVisualTransformation())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        if (url.isBlank()) { p.setWdFwdUrl(""); p.setWdFwdKey(""); key = ""; ctx.toast(tr("Nothing goes to an endpoint now")); return@Button }
                        val parsed = WardriveRules.parseEndpoint(url)
                        if (parsed == null) { ctx.toast(tr("That isn't an https address"), long = true); return@Button }
                        url = parsed.first; parsed.second?.let { key = it }
                        confirmFwd = parsed.first
                    }) { Text(tr("Save")) }
                    if (p.wdFwdUrl.collectAsState().value.isNotBlank()) TextButton(onClick = { url = ""; key = ""; p.setWdFwdUrl(""); p.setWdFwdKey(""); p.setWdFwdConfirmed("") }) { Text(tr("Stop sending")) }
                }
                // Informed consent for a new recipient: name the server and what it gets before anything goes there.
                confirmFwd?.let { target ->
                    org.highbridge.app.ui.HbAlertDialog(onDismissRequest = { confirmFwd = null },
                        title = { Text(tr("Send coverage to %s?").format(android.net.Uri.parse(target).host ?: target)) },
                        text = { Text(tr("From now on, MeshCore samples you record go to this server, run by someone other than St. Paul Mesh: position, time, signal, noise and the ids of the repeaters involved, plus your radio's short id if you switch that on. Its owner decides what happens to them. Samples inside your home privacy circle are never sent.")) },
                        confirmButton = { TextButton(onClick = {
                            confirmFwd = null
                            scope.launch {
                                app.db.dao().markAllForwarded()
                                p.setWdFwdUrl(target); p.setWdFwdKey(key.trim()); p.setWdFwdConfirmed(target)
                                ctx.toast(tr("Saved. What you record from now on goes there too."), long = true)
                            }
                        }) { Text(tr("Send there")) } },
                        dismissButton = { TextButton(onClick = { confirmFwd = null }) { Text(tr("Cancel")) } })
                }
                SettingSwitch(tr("Include my radio's short id"), tr("The first 8 hex digits of its key, so the map can credit you. Off sends nothing that identifies you."),
                    p.wdFwdContact.collectAsState().value) { p.setWdFwdContact(it) }
                SettingSwitch(tr("My radio has an external antenna"), tr("Sent along so the map can tell a roof antenna from a handheld."),
                    p.wdExtAntenna.collectAsState().value) { p.setWdExtAntenna(it) }
            }
        }
        item { androidx.compose.foundation.layout.Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun SettingSwitch(title: String, help: String?, on: Boolean, set: (Boolean) -> Unit) {
    Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title)
            help?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Switch(on, set)
    }
}

/** A repeater id typed in, or picked from the repeaters the MeshCore radio knows. */
@Composable
private fun RepeaterField(value: String, set: (String) -> Unit, repeaters: List<MC.Contact>, label: String, idLengths: Set<Int>? = null) {
    var text by remember { mutableStateOf(value) }
    var menu by remember { mutableStateOf(false) }
    val clean = text.trim()
    val bad = clean.isNotEmpty() && (!clean.all { it in "0123456789abcdefABCDEF" } || (idLengths != null && clean.length !in idLengths) || clean.length % 2 != 0)
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(text, { t -> text = t.take(64); val c = t.trim(); if (c.isEmpty() || (c.all { it in "0123456789abcdefABCDEF" } && c.length % 2 == 0)) set(c.lowercase()) },
            Modifier.weight(1f), singleLine = true, isError = bad, label = { Text(label) })
        if (repeaters.isNotEmpty()) Box {
            TextButton(onClick = { menu = true }) { Text(tr("Pick")) }
            DropdownMenu(menu, { menu = false }) {
                repeaters.take(60).forEach { r ->
                    val id = MC.hex(r.publicKey, if (idLengths != null) 1 else 4)
                    DropdownMenuItem(text = { Text("${r.name} (${MC.hex(r.publicKey, 2).uppercase()})") }, onClick = { text = id; set(id); menu = false })
                }
            }
        }
    }
}

/** What "Share now" tells you: which map got how much, or that everything was already shared. */
internal fun shareMessage(r: Wardriver.ShareResult): String {
    val sent = r.sent.entries.joinToString("\n") { (p, n) ->
        (if (n == 1) tr("Shared 1 sample with the %s map").format(Wardriver.networkName(p))
         else tr("Shared %d samples with the %s map").format(n, Wardriver.networkName(p)))
    }
    val lines = ArrayList<String>()
    when {
        r.error != null && sent.isNotEmpty() -> lines += sent + "\n" + tr("Some couldn't be sent: %s").format(r.error)
        r.error != null -> lines += tr("Couldn't share with stpaulmesh.com: %s").format(r.error)
        sent.isNotEmpty() -> lines += sent
    }
    r.forwarded?.takeIf { it > 0 }?.let { lines += tr("Sent %d samples to your endpoint").format(it) }
    r.forwardError?.let { lines += tr("Couldn't send to your endpoint: %s").format(it) }
    if (lines.isNotEmpty()) return lines.joinToString("\n")
    return if (r.mapOn) tr("Nothing new to share: everything you recorded is already on the stpaulmesh.com map.") else tr("Nothing new to send.")
}
