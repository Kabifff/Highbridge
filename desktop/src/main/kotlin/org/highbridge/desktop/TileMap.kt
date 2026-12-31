// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sinh
import kotlin.math.tan

/** A map look: where its tiles come from and who to credit. */
data class TileStyle(val key: String, val label: String, val url: (Int, Int, Int) -> String, val credit: String, val maxZoom: Int = 18)

object TileStyles {
    private fun usgs(layer: String) = { z: Int, x: Int, y: Int -> "https://basemap.nationalmap.gov/arcgis/rest/services/$layer/MapServer/tile/$z/$y/$x" }
    val ALL = listOf(
        TileStyle("osm", "Street", { z, x, y -> "https://tile.openstreetmap.org/$z/$x/$y.png" }, "© OpenStreetMap contributors"),
        TileStyle("topo", "Topographic", { z, x, y -> "https://tile.opentopomap.org/$z/$x/$y.png" }, "© OpenStreetMap contributors, SRTM · style © OpenTopoMap (CC-BY-SA)", 17),
        TileStyle("usgs-topo", "USGS topo", usgs("USGSTopo"), "USGS The National Map", 16),
        TileStyle("satellite", "Satellite", usgs("USGSImageryOnly"), "USGS The National Map: orthoimagery", 16),
        TileStyle("hybrid", "Hybrid", usgs("USGSImageryTopo"), "USGS The National Map", 16),
        TileStyle("terrain", "Terrain", usgs("USGSShadedReliefOnly"), "USGS The National Map: shaded relief", 16),
    )
    fun of(key: String) = ALL.firstOrNull { it.key == key } ?: ALL.first()
}

/** Map tiles, cached on disk so the map works offline for places you've already looked at. */
object Tiles {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http = HttpClient.newBuilder().proxy(java.net.ProxySelector.getDefault()).followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(10)).build()
    private val limit = Semaphore(4)
    private val mem = object : LinkedHashMap<String, ImageBitmap>(512, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?) = size > 400
    }
    private val loading = ConcurrentHashMap.newKeySet<String>()
    private val failed = ConcurrentHashMap<String, Long>()
    /** Changes whenever a tile arrives, so the map redraws. */
    val version = MutableStateFlow(0)
    var cacheDir: File = File(System.getProperty("java.io.tmpdir"), "highbridge-tiles")
    var userAgent = "Highbridge-desktop (+https://github.com/Kabifff/Highbridge)"
    /** Saving power: use saved tiles however old they are, instead of downloading fresh ones. */
    @Volatile var keepOld = false
    @Volatile var offline: OfflineTiles? = null
        set(v) { field = v; synchronized(mem) { mem.clear() }; failed.clear(); version.value++ }
    @Volatile var style: TileStyle = TileStyles.ALL.first()
        set(v) { if (v != field) { field = v; synchronized(mem) { mem.clear() }; failed.clear(); version.value++ } }

    fun get(z: Int, x: Int, y: Int): ImageBitmap? {
        val st = style
        val local = offline
        if (z > (local?.maxZoom ?: st.maxZoom) || (local != null && z < local.minZoom)) return null
        val key = if (local != null) "offline:${local.file.path}:$z/$x/$y" else (if (st.key == "osm") "" else "${st.key}/") + "$z/$x/$y"
        synchronized(mem) { mem[key] }?.let { return it }
        if ((failed[key] ?: 0) > System.currentTimeMillis() - 60_000) return null
        if (loading.add(key)) scope.launch {
            try {
                limit.withPermit {
                    val f = File(cacheDir, "$key.png")
                    val bytes = if (local != null) local.tile(z, x, y) ?: return@withPermit else if (f.isFile && (keepOld || f.lastModified() > System.currentTimeMillis() - 30L * 86_400_000)) f.readBytes() else {
                        val req = HttpRequest.newBuilder(URI(st.url(z, x, y)))
                            .header("User-Agent", userAgent).timeout(Duration.ofSeconds(20)).build()
                        val resp = http.send(req, HttpResponse.BodyHandlers.ofByteArray())
                        if (resp.statusCode() != 200) { if (f.isFile) f.readBytes() else error("HTTP ${resp.statusCode()}") }
                        else resp.body().also { f.parentFile.mkdirs(); f.writeBytes(it) }
                    }
                    val img = org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap()
                    if (style == st && offline === local) synchronized(mem) { mem[key] = img }
                    version.value++
                }
            } catch (_: Exception) {
                failed[key] = System.currentTimeMillis()
            } finally { loading.remove(key) }
        }
        return null
    }
}

data class MapMarker(val key: String, val lat: Double, val lon: Double, val label: String, val color: Color, val highlight: Boolean = false)

/** A line drawn under the markers, such as a link between two repeaters. */
data class MapLine(val lat1: Double, val lon1: Double, val lat2: Double, val lon2: Double, val color: Color, val width: Float = 2f)

object Mercator {
    fun x(lon: Double, world: Double) = (lon + 180.0) / 360.0 * world
    fun y(lat: Double, world: Double): Double {
        val r = Math.toRadians(lat.coerceIn(-85.0511, 85.0511))
        return (1.0 - ln(tan(r) + 1.0 / cos(r)) / PI) / 2.0 * world
    }
    fun lon(x: Double, world: Double) = x / world * 360.0 - 180.0
    fun lat(y: Double, world: Double) = Math.toDegrees(atan(sinh(PI * (1.0 - 2.0 * y / world))))
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TileMap(
    markers: List<MapMarker>,
    startLat: Double, startLon: Double, startZoom: Int,
    modifier: Modifier = Modifier,
    onMove: (lat: Double, lon: Double, zoom: Int) -> Unit = { _, _, _ -> },
    onSelect: (String?) -> Unit = {},
    /** How strongly the map tiles show (markers stay fully drawn). */
    tileAlpha: Float = 1f,
    lines: List<MapLine> = emptyList(),
    /** Distance circles around a spot, in metres. */
    ringsAt: Pair<Double, Double>? = null, rings: List<Double> = emptyList(),
) {
    val density = LocalDensity.current.density
    val tile = 256.0 * density
    var zoom by remember { mutableStateOf(startZoom.coerceIn(2, 18)) }
    var cx by remember { mutableStateOf(Mercator.x(startLon, tile * 2.0.pow(zoom))) }
    var cy by remember { mutableStateOf(Mercator.y(startLat, tile * 2.0.pow(zoom))) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val tick by Tiles.version.collectAsState()
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(fontSize = 12.sp, color = Color(0xFF1B1B1B))

    fun world() = tile * 2.0.pow(zoom)
    fun report() = onMove(Mercator.lat(cy, world()), Mercator.lon(cx, world()), zoom)
    fun zoomBy(delta: Int, anchor: Offset = Offset(size.width / 2f, size.height / 2f)) {
        val nz = (zoom + delta).coerceIn(2, 18)
        if (nz == zoom) return
        val ax = cx + (anchor.x - size.width / 2.0)
        val ay = cy + (anchor.y - size.height / 2.0)
        val f = 2.0.pow(nz - zoom)
        cx = ax * f - (anchor.x - size.width / 2.0)
        cy = ay * f - (anchor.y - size.height / 2.0)
        zoom = nz
        report()
    }
    fun screenOf(m: MapMarker): Offset {
        val w = world()
        return Offset((Mercator.x(m.lon, w) - cx + size.width / 2.0).toFloat(), (Mercator.y(m.lat, w) - cy + size.height / 2.0).toFloat())
    }
    fun fitAll() {
        if (markers.isEmpty() || size == IntSize.Zero) return
        var z = 16
        while (z > 2) {
            val w = tile * 2.0.pow(z)
            val xs = markers.map { Mercator.x(it.lon, w) }; val ys = markers.map { Mercator.y(it.lat, w) }
            if (xs.max() - xs.min() < size.width * 0.8 && ys.max() - ys.min() < size.height * 0.8) break
            z--
        }
        zoom = z
        val w = world()
        cx = markers.map { Mercator.x(it.lon, w) }.let { (it.max() + it.min()) / 2 }
        cy = markers.map { Mercator.y(it.lat, w) }.let { (it.max() + it.min()) / 2 }
        report()
    }

    Box(modifier.clipToBounds()) {
        Canvas(
            Modifier.fillMaxSize().background(Color(0xFFE6E2D8)).onSizeChanged { size = it }
                .pointerInput(Unit) { detectDragGestures(onDragEnd = { report() }) { change, drag -> change.consume(); cx -= drag.x; cy -= drag.y } }
                .pointerInput(markers) {
                    detectTapGestures(onDoubleTap = { zoomBy(1, it) }) { tap ->
                        val hit = markers.minByOrNull { (screenOf(it) - tap).getDistance() }?.takeIf { (screenOf(it) - tap).getDistance() < 18 * density }
                        onSelect(hit?.key)
                    }
                }
                .onPointerEvent(PointerEventType.Scroll) { e ->
                    val c = e.changes.first()
                    val dy = c.scrollDelta.y
                    if (dy != 0f) zoomBy(if (dy < 0) 1 else -1, c.position)
                }
        ) {
            if (tick < 0) return@Canvas
            val n = 1 shl zoom
            val left = cx - size.width / 2.0
            val top = cy - size.height / 2.0
            val tx0 = floor(left / tile).toInt(); val tx1 = floor((left + size.width) / tile).toInt()
            val ty0 = floor(top / tile).toInt().coerceAtLeast(0); val ty1 = floor((top + size.height) / tile).toInt().coerceAtMost(n - 1)
            val px = tile.toInt() + 1
            for (ty in ty0..ty1) for (tx in tx0..tx1) {
                val wx = ((tx % n) + n) % n
                val dst = IntOffset((tx * tile - left).toInt(), (ty * tile - top).toInt())
                val img = Tiles.get(zoom, wx, ty)
                if (img != null) drawImage(img, dstOffset = dst, dstSize = IntSize(px, px), alpha = tileAlpha.coerceIn(0.2f, 1f))
                else drawRect(Color(0xFFDAD5C8), topLeft = Offset(dst.x.toFloat(), dst.y.toFloat()), size = androidx.compose.ui.geometry.Size(px - 1f, px - 1f))
            }
            val w = world()
            for (l in lines) drawLine(l.color, Offset((Mercator.x(l.lon1, w) - left).toFloat(), (Mercator.y(l.lat1, w) - top).toFloat()),
                Offset((Mercator.x(l.lon2, w) - left).toFloat(), (Mercator.y(l.lat2, w) - top).toFloat()), l.width * density)
            ringsAt?.let { (la, lo) ->
                val c = screenOf(MapMarker("", la, lo, "", Color.Unspecified, false)); val metresPerPx = 40_075_016.7 * kotlin.math.cos(Math.toRadians(la)) / w
                for (d in rings) {
                    val r = (d / metresPerPx).toFloat()
                    drawCircle(Color(0xB30B5A7C), r, c, style = Stroke(1.5f * density))
                    val t = measurer.measure(org.highbridge.app.kit.RangeRings.label(d), labelStyle)
                    if (r > t.size.width) drawText(t, topLeft = Offset(c.x - t.size.width / 2f, c.y - r - t.size.height))
                }
            }
            for (m in markers) {
                val p = screenOf(m)
                if (p.x < -50 || p.y < -50 || p.x > size.width + 50 || p.y > size.height + 50) continue
                val r = (if (m.highlight) 9f else 7f) * density
                drawCircle(Color.White, r + 2 * density, p)
                drawCircle(m.color, r, p)
                if (m.highlight) drawCircle(Color(0xFFF0A030), r + 5 * density, p, style = Stroke(2.5f * density))
                if (zoom >= 12 || m.highlight) {
                    val layout = measurer.measure(m.label.take(24), labelStyle)
                    val tl = Offset(p.x + r + 4 * density, p.y - layout.size.height / 2f)
                    drawRect(Color(0xE6FFFFFF), tl - Offset(2 * density, 0f), androidx.compose.ui.geometry.Size(layout.size.width + 4 * density, layout.size.height.toFloat()))
                    drawText(layout, topLeft = tl)
                }
            }
        }
        Column(Modifier.align(Alignment.TopEnd).padding(10.dp)) {
            SmallFloatingActionButton(onClick = { zoomBy(1) }) { Icon(Icons.Default.Add, "Zoom in") }
            SmallFloatingActionButton(onClick = { zoomBy(-1) }) { Icon(Icons.Default.Remove, "Zoom out") }
            SmallFloatingActionButton(onClick = { fitAll() }) { Icon(Icons.Default.CenterFocusStrong, "Show every node") }
        }
        Text(
            (Tiles.offline?.credit ?: Tiles.style.credit), fontSize = 11.sp, color = Color(0xFF333333),
            modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp).background(Color(0xCCFFFFFF), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

