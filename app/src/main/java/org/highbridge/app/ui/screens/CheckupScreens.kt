// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui.screens

import android.Manifest
import android.content.Context
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import org.highbridge.app.HighbridgeApp
import org.highbridge.app.LocalNav
import org.highbridge.app.pro.Geo
import org.highbridge.app.ui.CheckHost
import org.highbridge.app.ui.CheckTool
import org.highbridge.app.ui.HbCard
import org.highbridge.app.ui.HbHeader
import org.highbridge.app.ui.HeardAt
import org.highbridge.app.ui.HorizonLayer
import org.highbridge.app.ui.HorizonTool
import org.highbridge.app.ui.MeshCheckTool
import org.highbridge.app.ui.MeshHealthTool
import org.highbridge.app.ui.NetworkDetail
import org.highbridge.app.ui.PlanHost
import org.highbridge.app.ui.SitePlannerTool
import org.highbridge.app.ui.SkylineView
import org.highbridge.app.ui.toast
import org.highbridge.app.ui.tr
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.protocol.meshcore.MeshCoreRadio
import java.io.File
import kotlin.math.abs
import kotlin.math.sin

// The Mesh check-up, planning and mesh health tools (ui/MeshCheckUi.kt and ui/SitePlanUi.kt) on Android: this phone's
// position, compass, camera and sound, and Highbridge's own cards.

/** Where the phone points: heading from true north and tilt above level, in whole degrees. [on] false keeps the sensors off. */
@Composable
private fun rememberPointing(on: Boolean, upright: Boolean): Pair<Float, Float>? {
    val ctx = LocalContext.current; val me by HighbridgeApp.instance.radios.myLocation.collectAsState()
    var at by remember { mutableStateOf<Pair<Float, Float>?>(null) }
    val decl = remember(me?.first?.toInt(), me?.second?.toInt()) { me?.let { GeomagneticField(it.first.toFloat(), it.second.toFloat(), 0f, System.currentTimeMillis()).declination } ?: 0f }
    DisposableEffect(on, upright, decl) {
        val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val s = if (on) sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) else null
        val rot = FloatArray(9); val up = FloatArray(9); val o = FloatArray(3)
        val l = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                SensorManager.getRotationMatrixFromVector(rot, e.values)
                if (upright) { SensorManager.remapCoordinateSystem(rot, SensorManager.AXIS_X, SensorManager.AXIS_Z, up); SensorManager.getOrientation(up, o) } else SensorManager.getOrientation(rot, o)
                val h = ((Math.toDegrees(o[0].toDouble()) + decl + 360) % 360).toFloat(); val p = -Math.toDegrees(o[1].toDouble()).toFloat()
                val was = at
                if (was == null || abs((h - was.first + 540) % 360 - 180) >= 1 || abs(p - was.second) >= 1) at = h to p
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        if (s != null) sm.registerListener(l, s, SensorManager.SENSOR_DELAY_UI) else at = null
        onDispose { sm.unregisterListener(l) }
    }
    return at
}

/** A short beep, higher for a stronger signal. */
private fun beep(level: Float) {
    val rate = 22_050; val n = rate / 8; val hz = 350 + 1500 * level
    val pcm = ShortArray(n) { i -> val fade = minOf(1.0, i / 200.0, (n - i) / 400.0); (sin(2 * Math.PI * hz * i / rate) * fade * 14_000).toInt().toShort() }
    runCatching {
        val t = AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(n * 2).build()
        t.write(pcm, 0, n); t.setNotificationMarkerPosition(n)
        t.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
            override fun onMarkerReached(x: AudioTrack) = x.release()
            override fun onPeriodicNotification(x: AudioTrack) {}
        }, android.os.Handler(android.os.Looper.getMainLooper()))
        t.play()
    }
}

@Composable
private fun rememberHost(heading: Float? = null): CheckHost {
    val app = HighbridgeApp.instance; val nav = LocalNav.current; val ctx = LocalContext.current
    val radios by app.radios.radios.collectAsState(); val metric by app.prefs.metric.collectAsState(); val me by app.radios.myLocation.collectAsState()
    val health = app.meshHealth; val mesh by health.mesh.collectAsState(); val address by health.address.collectAsState()
    val known = remember(mesh) { health.known }
    lateinit var host: CheckHost
    host = CheckHost(mc = radios[ProtocolType.MESHCORE] as? MeshCoreRadio, metric = metric, country = java.util.Locale.getDefault().country, here = me, network = known,
        load = app.prefs::checkup, save = app.prefs::setCheckup, notify = { t, ok -> ctx.toast(t, long = !ok) }, password = app.prefs::repeaterPassword, open = { nav.navigate(it) },
        heading = heading, tone = ::beep, planner = true,
        whoHeard = if (address.isBlank()) null else { id -> (health.api()?.whoHeard(id) ?: Result.success(emptyList())).map { l -> l.map { h -> HeardAt(h.station, h.hops, h.snr,
            me?.let { m -> if (h.lat != null && h.lon != null) Geo.distanceM(m.first, m.second, h.lat, h.lon) else null }) } } },
        networkView = { key -> NetworkDetail(health, key, host) },
        section = { title, subtitle, content -> HbCard {
            Text(title, fontWeight = FontWeight.Bold); subtitle?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }; content()
        } })
    return host
}

@Composable
internal fun CheckPage(title: String, subtitle: String, content: @Composable () -> Unit) {
    val nav = LocalNav.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        HbHeader(tr(title), tr(subtitle), onBack = { nav.popBackStack() })
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
    }
}

@Composable
fun MeshCheckScreen(tool: CheckTool) {
    val at = rememberPointing(tool == CheckTool.FOX, upright = false)
    val host = rememberHost(at?.first)
    CheckPage(tool.title, tool.subtitle) { MeshCheckTool(tool, host) }
}

@Composable
private fun rememberPlan(host: CheckHost, start: Pair<Double, Double>? = null): PlanHost {
    val app = HighbridgeApp.instance; val ctx = LocalContext.current
    return PlanHost(host, app.terrain, app.meshHealth, savePdf = { name, bytes ->
        runCatching { val f = File(ctx.cacheDir, "exports").apply { mkdirs() }.resolve(name); f.writeBytes(bytes); shareFile(ctx, f, "application/pdf") }.onFailure { ctx.toast(it.message, long = true) }
    }, start = start)
}

/** Accept one point or a pair of points from a map. */
internal fun siteCoordinates(at: String?): List<Pair<Double, Double>> {
    val fields = at?.split(',') ?: return emptyList()
    if (fields.size != 2 && fields.size != 4) return emptyList()
    return fields.chunked(2).map {
        val lat = it[0].toDoubleOrNull() ?: return emptyList()
        val lon = it[1].toDoubleOrNull() ?: return emptyList()
        if (lat !in -85.0..85.0 || lon !in -180.0..180.0) return emptyList()
        lat to lon
    }
}

@Composable
fun SitePlanScreen(at: String?) {
    val points = remember(at) { siteCoordinates(at) }
    CheckPage("Site planner", "Score a place, find a better one, or a spot for a relay") { SitePlannerTool(rememberPlan(rememberHost(), points.firstOrNull()), points.getOrNull(1)) }
}

@Composable
fun MeshHealthScreen() {
    val nav = LocalNav.current; val ctx = LocalContext.current
    val watched by HighbridgeApp.instance.meshHealth.watched.collectAsState()
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    // Alerts need Android's permission; asked for when the first repeater is watched.
    androidx.compose.runtime.LaunchedEffect(watched.isNotEmpty()) {
        if (watched.isNotEmpty() && android.os.Build.VERSION.SDK_INT >= 33 && !org.highbridge.app.ui.Perms.has(ctx, Manifest.permission.POST_NOTIFICATIONS)) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    CheckPage("Mesh health", "Which repeaters are up, and alerts when one goes quiet") { MeshHealthTool(rememberPlan(rememberHost())) { nav.navigate("map") { popUpTo("chats"); launchSingleTop = true } } }
}

@Composable
fun HorizonScreen() {
    var camera by remember { mutableStateOf(false) }
    val at = rememberPointing(true, upright = camera)
    val view by HorizonLayer.view.collectAsState()
    val ctx = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) camera = true else ctx.toast(tr("The camera isn't allowed")) }
    val v = view
    if (camera && v != null) { HorizonCamera(v, at ?: (0f to 0f)) { camera = false }; return }
    CheckPage("Horizon view", "Which repeaters stand above the hills around you") {
        HorizonTool(rememberPlan(rememberHost(at?.first)))
        if (v != null) OutlinedButton(onClick = { if (org.highbridge.app.ui.Perms.has(ctx, Manifest.permission.CAMERA)) camera = true else ask.launch(Manifest.permission.CAMERA) }) { Text(tr("Look through the camera")) }
    }
}

@Composable
private fun HorizonCamera(v: org.highbridge.app.pro.Horizon.View, at: Pair<Float, Float>, onClose: () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current; var nudge by remember { mutableFloatStateOf(0f) }
    androidx.activity.compose.BackHandler(onBack = onClose)
    val ctx = LocalContext.current
    DisposableEffect(Unit) { onDispose { val f = ProcessCameraProvider.getInstance(ctx); f.addListener({ runCatching { f.get().unbindAll() } }, ContextCompat.getMainExecutor(ctx)) } }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView({ c -> PreviewView(c).also { pv ->
            val future = ProcessCameraProvider.getInstance(c)
            future.addListener({ val preview = Preview.Builder().build().also { it.surfaceProvider = pv.surfaceProvider }
                runCatching { future.get().run { unbindAll(); bindToLifecycle(lifecycle, CameraSelector.DEFAULT_BACK_CAMERA, preview) } } }, ContextCompat.getMainExecutor(c))
        } }, Modifier.fillMaxSize())
        SkylineView(v, (at.first + nudge + 360) % 360, at.second, Modifier.fillMaxSize(), fov = 45f)
        Row(Modifier.fillMaxWidth().background(Color(0x99000000)), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onClose) { Text(tr("‹ Back"), color = Color.White) }; Text(tr("Horizon view"), color = Color.White, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0x99000000)).padding(12.dp)) {
            Text(tr("If the orange line doesn't sit on the hills, slide to line it up."), color = Color.White, fontSize = 12.sp); Slider(nudge, { nudge = it }, valueRange = -30f..30f)
        }
    }
}
