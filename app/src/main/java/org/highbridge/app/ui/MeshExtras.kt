// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.highbridge.protocol.meshcore.MeshCoreRadio
import org.highbridge.protocol.meshcore.NodeHistory
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URI
import java.net.URL
import kotlin.math.abs
import kotlin.math.max

/**
 * Message and radio extras shared by the Android and desktop apps (plain Compose and Java, no platform code):
 * repeats heard for a message, location and link previews, the noise floor monitor, and history charts.
 */

// ------------------------------------------------------------------ heard repeats

/** One copy of a channel message heard on air: the repeaters it passed through, and its signal here. */
data class HeardCopy(val path: List<String>, val snr: Float, val rssi: Int, val timeMs: Long) {
    companion object {
        /** Stored as one line per copy: "time|snr|rssi|hop,hop". */
        fun encode(list: List<HeardCopy>): String = list.joinToString("\n") { "${it.timeMs}|${it.snr}|${it.rssi}|${it.path.joinToString(",")}" }
        fun decode(s: String?): List<HeardCopy> = s.orEmpty().lines().mapNotNull { l ->
            val p = l.split('|'); if (p.size < 4) null
            else HeardCopy(p[3].split(',').filter { it.isNotBlank() }, p[1].toFloatOrNull() ?: return@mapNotNull null, p[2].toIntOrNull() ?: 0, p[0].toLongOrNull() ?: 0)
        }
        /** Adds [c] unless the same path is already there (a copy heard twice). Keeps the 40 newest. */
        fun add(existing: String?, c: HeardCopy): String {
            val list = decode(existing)
            if (list.any { it.path == c.path }) return encode(list)
            return encode((list + c).takeLast(40))
        }
    }
}

/** "Heard 3 repeats" under a message you sent, or "Reached you 2 ways" for a received one; tap for the list. */
@Composable
fun HeardRepeatsChip(encoded: String?, outgoing: Boolean, nameOf: (String) -> String?, modifier: Modifier = Modifier) {
    val list = remember(encoded) { HeardCopy.decode(encoded) }
    if (list.isEmpty() || (!outgoing && list.size < 2)) return
    var open by remember { mutableStateOf(false) }
    val label = if (outgoing) (if (list.size == 1) tr("Heard 1 repeat") else tr("Heard %d repeats").format(list.size))
    else tr("Reached you %d ways").format(list.size)
    Text("↻ $label", modifier.clickable { open = true }.padding(horizontal = 6.dp, vertical = 2.dp), fontSize = 11.sp,
        color = MaterialTheme.colorScheme.primary)
    if (open) HeardRepeatsDialog(list, outgoing, nameOf) { open = false }
}

@Composable
fun HeardRepeatsDialog(list: List<HeardCopy>, outgoing: Boolean, nameOf: (String) -> String?, onDismiss: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, confirmButton = { TextButton(onClick = onDismiss) { Text(tr("Close")) } },
        title = { Text(tr(if (outgoing) "Repeats heard" else "Paths it took")) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(tr(if (outgoing) "Each line is a repeater your radio heard passing your message on, with how strong it was here."
                    else "Each line is a copy of this message that reached your radio by a different route."), fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                list.sortedByDescending { it.snr }.forEach { c ->
                    val names = c.path.map { h -> nameOf(h) ?: h.uppercase() }
                    Column {
                        Text(if (outgoing) names.lastOrNull() ?: tr("Direct") else if (names.isEmpty()) tr("Direct from the sender") else names.joinToString(" → "),
                            fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(listOfNotNull("SNR %.1f dB".format(c.snr), "RSSI ${c.rssi} dBm",
                            if (c.path.size == 1) tr("1 hop") else tr("%d hops").format(c.path.size),
                            if (outgoing && names.size > 1) tr("via") + " " + names.dropLast(1).joinToString(" → ") else null).joinToString(" · "),
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        })
}

// ------------------------------------------------------------------ locations in messages

object MessageLocations {
    data class Spot(val lat: Double, val lon: Double, val text: String)
    private val geo = Regex("""geo:(-?\d{1,2}(?:\.\d+)?),(-?\d{1,3}(?:\.\d+)?)""", RegexOption.IGNORE_CASE)
    private val mapsLink = Regex("""(?:[?&](?:q|query|ll)=|/@)(-?\d{1,2}\.\d+),\s*(-?\d{1,3}\.\d+)""")
    private val osm = Regex("""#map=\d+/(-?\d{1,2}\.\d+)/(-?\d{1,3}\.\d+)""")
    private val plain = Regex("""(?<![\d.])(-?\d{1,2}\.\d{3,})\s*[,;]\s*(-?\d{1,3}\.\d{3,})(?![\d.])""")
    // Compass letters make it plainly a place, so two decimals are enough ("44.95°N 93.09°W"); a bare pair of
    // numbers needs three, so times, versions and frequencies aren't read as places.
    private val hemi = Regex("""(?<![\d.])(\d{1,2}\.\d{2,})\s*[°º]?\s*([NS])(?![a-z])[\s,]+(\d{1,3}\.\d{2,})\s*[°º]?\s*([EW])(?![a-z])""", RegexOption.IGNORE_CASE)

    /** The first place written in [text]: "44.9537, -93.0900", "44.95°N 93.09°W", a geo: link or a map link. */
    fun find(text: String): Spot? {
        for (r in listOf(geo, mapsLink, osm, plain)) r.find(text)?.let { m ->
            val lat = m.groupValues[1].toDoubleOrNull(); val lon = m.groupValues[2].toDoubleOrNull()
            if (lat != null && lon != null && valid(lat, lon)) return Spot(lat, lon, m.value)
        }
        hemi.find(text)?.let { m ->
            val lat = m.groupValues[1].toDouble() * if (m.groupValues[2].equals("S", true)) -1 else 1
            val lon = m.groupValues[3].toDouble() * if (m.groupValues[4].equals("W", true)) -1 else 1
            if (valid(lat, lon)) return Spot(lat, lon, m.value)
        }
        return null
    }
    private fun valid(lat: Double, lon: Double) = abs(lat) <= 90 && abs(lon) <= 180 && !(lat == 0.0 && lon == 0.0)
}

/** A card for a place written in a message: where it is, how far from you, and a button to show it on the map. */
@Composable
fun LocationPreview(spot: MessageLocations.Spot, myLocation: Pair<Double, Double>?, metric: Boolean, onShow: (Double, Double) -> Unit) {
    Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
        modifier = Modifier.padding(top = 4.dp).widthIn(max = 320.dp).clickable { onShow(spot.lat, spot.lon) }) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("📍", fontSize = 22.sp)
            Column(Modifier.weight(1f, fill = false)) {
                Text("%.5f, %.5f".format(spot.lat, spot.lon), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                val away = myLocation?.let { (la, lo) ->
                    val m = org.highbridge.app.pro.Geo.distanceM(la, lo, spot.lat, spot.lon)
                    val b = org.highbridge.app.pro.Geo.bearingDeg(la, lo, spot.lat, spot.lon)
                    org.highbridge.app.pro.Geo.formatDistance(m, metric) + " " + org.highbridge.app.pro.Geo.compassPoint(b) + " " + tr("of you")
                }
                Text(away ?: tr("Tap to show on the map"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** A place a message asked to show; the map centres on it and puts a pin there. */
object MapFocus {
    data class Point(val lat: Double, val lon: Double, val label: String)
    val point = kotlinx.coroutines.flow.MutableStateFlow<Point?>(null)
    fun show(lat: Double, lon: Double, label: String) { point.value = Point(lat, lon, label) }
}

// ------------------------------------------------------------------ link previews

/**
 * Previews for web links in messages: the page's title, summary and picture, or the picture itself for an
 * image link. Only HTTPS, only public addresses (never this network's own devices), small downloads with short
 * timeouts, and nothing is fetched unless the person turned previews on.
 */
object LinkPreviews {
    data class Preview(val url: String, val title: String?, val description: String?, val site: String?, val image: ByteArray?, val isImageLink: Boolean) {
        val isGif get() = image != null && image.size > 4 && image[0] == 'G'.code.toByte() && image[1] == 'I'.code.toByte() && image[2] == 'F'.code.toByte()
    }
    private val url = Regex("""https?://[^\s<>"'()\[\]]+""", RegexOption.IGNORE_CASE)
    private val cache = object : LinkedHashMap<String, Preview?>(64, 0.75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Preview?>?) = size > 80 }
    var pageLimit = 512 * 1024
    var imageLimit = 4 * 1024 * 1024

    /** Web links in [text], trailing punctuation trimmed. */
    fun links(text: String): List<String> = url.findAll(text).map { it.value.trimEnd('.', ',', ';', ':', '!', '?') }.distinct().take(3).toList()

    fun isImageUrl(u: String) = Regex("""\.(png|jpe?g|gif|webp|bmp)(\?.*)?$""", RegexOption.IGNORE_CASE).containsMatchIn(URI(u).path ?: u)

    fun cached(u: String): Preview? = synchronized(cache) { cache[u] }
    fun isCached(u: String) = synchronized(cache) { cache.containsKey(u) }

    /** Fetches (or recalls) the preview for [u]; null when there's nothing worth showing. */
    suspend fun load(u: String): Preview? {
        if (isCached(u)) return cached(u)
        val p = withContext(Dispatchers.IO) { runCatching { fetch(u) }.getOrNull() }
        synchronized(cache) { cache[u] = p }
        return p
    }

    /** Refuses plain HTTP and addresses on this device's own network. */
    fun allowed(u: String): Boolean = runCatching {
        val uri = URI(u)
        if (!uri.scheme.equals("https", true) || uri.host.isNullOrBlank() || uri.userInfo != null) return false
        InetAddress.getAllByName(uri.host).all { a -> !(a.isLoopbackAddress || a.isSiteLocalAddress || a.isLinkLocalAddress || a.isAnyLocalAddress || a.isMulticastAddress ||
            (a.address.size == 16 && (a.address[0].toInt() and 0xFE) == 0xFC) ||
            // 100.64.0.0/10: carrier-grade NAT and VPN overlays such as Tailscale; 0.0.0.0/8: "this network"
            (a.address.size == 4 && ((a.address[0].toInt() and 0xFF) == 100 && (a.address[1].toInt() and 0xC0) == 64 || a.address[0].toInt() == 0))) }
    }.getOrDefault(false)

    private fun open(u: String): HttpURLConnection? {
        var target = u
        repeat(4) {
            if (!allowed(target)) return null
            val c = (URL(target).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false; connectTimeout = 6_000; readTimeout = 8_000
                setRequestProperty("User-Agent", "Mozilla/5.0 (compatible; Highbridge link preview)")
                setRequestProperty("Accept", "text/html,image/*;q=0.9,*/*;q=0.5")
            }
            if (c.responseCode in 300..399) { target = URL(URL(target), c.getHeaderField("Location") ?: return null).toString(); c.disconnect() }
            else return if (c.responseCode in 200..299) c else { c.disconnect(); null }
        }
        return null
    }

    private fun read(c: HttpURLConnection, limit: Int): ByteArray? = c.inputStream.use { input ->
        if (c.contentLengthLong > limit) return null
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (true) { val n = input.read(buf); if (n < 0) break; out.write(buf, 0, n); if (out.size() > limit) return null }
        out.toByteArray()
    }

    private fun image(u: String): ByteArray? {
        val c = open(u) ?: return null
        return try { if (c.contentType?.startsWith("image/") == true) read(c, imageLimit) else null } finally { c.disconnect() }
    }

    private fun fetch(u: String): Preview? {
        val c = open(u) ?: return null
        try {
            val type = c.contentType.orEmpty()
            if (type.startsWith("image/")) return read(c, imageLimit)?.let { Preview(u, null, null, URI(u).host, it, true) }
            if (!type.contains("html")) return null
            // A page cut off at the limit still has its head, which is all a preview needs.
            val bytes = c.inputStream.use { input -> val out = java.io.ByteArrayOutputStream(); val b = ByteArray(16 * 1024)
                while (out.size() < pageLimit) { val n = input.read(b); if (n < 0) break; out.write(b, 0, n) }; out.toByteArray() }
            val charset = Regex("charset=([\\w-]+)", RegexOption.IGNORE_CASE).find(type)?.groupValues?.get(1)
            val html = String(bytes, runCatching { charset(charset ?: "UTF-8") }.getOrDefault(Charsets.UTF_8))
            val meta = metaTags(html)
            val title = meta["og:title"] ?: meta["twitter:title"] ?: Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .find(html)?.groupValues?.get(1)?.let(::unescape)?.trim()
            val desc = meta["og:description"] ?: meta["twitter:description"] ?: meta["description"]
            val img = (meta["og:image"] ?: meta["og:image:url"] ?: meta["twitter:image"])?.let { runCatching { URL(URL(u), it).toString() }.getOrNull() }
            if (title.isNullOrBlank() && desc.isNullOrBlank()) return null
            return Preview(u, title?.take(200), desc?.take(300), meta["og:site_name"] ?: URI(u).host, img?.let { runCatching { image(it) }.getOrNull() }, false)
        } finally { c.disconnect() }
    }

    /** The page's meta tags by property or name, lower case. */
    fun metaTags(html: String): Map<String, String> {
        val out = mutableMapOf<String, String>()
        val attr = Regex("""([\w:-]+)\s*=\s*("([^"]*)"|'([^']*)')""")
        Regex("<meta\\s[^>]*>", RegexOption.IGNORE_CASE).findAll(html.substringBefore("</head>")).forEach { tag ->
            val a = attr.findAll(tag.value).associate { it.groupValues[1].lowercase() to (it.groupValues[3].ifEmpty { it.groupValues[4] }) }
            val key = (a["property"] ?: a["name"])?.lowercase() ?: return@forEach
            val content = a["content"] ?: return@forEach
            if (key !in out && content.isNotBlank()) out[key] = unescape(content).trim()
        }
        return out
    }

    fun unescape(s: String): String = s.replace(Regex("&(#x[0-9a-fA-F]+|#\\d+|amp|lt|gt|quot|apos|#39|nbsp);")) { m ->
        when (val e = m.groupValues[1]) {
            "amp" -> "&"; "lt" -> "<"; "gt" -> ">"; "quot" -> "\""; "apos", "#39" -> "'"; "nbsp" -> " "
            else -> runCatching { String(Character.toChars(if (e.startsWith("#x")) e.substring(2).toInt(16) else e.substring(1).toInt())) }.getOrDefault(m.value)
        }
    }
}

/**
 * Previews for the links and places in one message. [image] draws picture bytes (each app decodes them its own
 * way, including moving GIFs); [onOpen] opens a link; [onShowOnMap] shows a place.
 */
@Composable
fun MessagePreviews(
    text: String,
    linkPreviews: Boolean,
    myLocation: Pair<Double, Double>?,
    metric: Boolean,
    onShowOnMap: (Double, Double) -> Unit,
    onOpen: (String) -> Unit,
    image: @Composable (bytes: ByteArray, modifier: Modifier) -> Unit,
) {
    val spot = remember(text) { MessageLocations.find(text) }
    spot?.let { LocationPreview(it, myLocation, metric, onShowOnMap) }
    if (!linkPreviews) return
    val links = remember(text) { LinkPreviews.links(text) }
    links.forEach { u ->
        val p by produceState(LinkPreviews.cached(u), u) { if (!LinkPreviews.isCached(u)) value = LinkPreviews.load(u) }
        p?.let { pv -> LinkCard(pv, onOpen, image) }
    }
}

@Composable
private fun LinkCard(p: LinkPreviews.Preview, onOpen: (String) -> Unit, image: @Composable (ByteArray, Modifier) -> Unit) {
    Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
        modifier = Modifier.padding(top = 4.dp).widthIn(max = 320.dp).clickable { onOpen(p.url) }) {
        Column {
            p.image?.let { image(it, Modifier.fillMaxWidth().heightIn(max = 220.dp)) }
            if (!p.isImageLink) Column(Modifier.padding(8.dp)) {
                p.site?.let { Text(it, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                p.title?.let { Text(it, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                p.description?.let { Text(it, fontSize = 12.sp, maxLines = 3, overflow = TextOverflow.Ellipsis) }
            }
        }
    }
}

// ------------------------------------------------------------------ charts

/**
 * A small line chart of [points] (time, value) with the range and the first and last times written around it.
 * [unit] goes after the numbers; [decimals] is how many places to show.
 */
@Composable
fun HistoryChart(title: String, points: List<Pair<Long, Double>>, unit: String, decimals: Int = 0, modifier: Modifier = Modifier) {
    if (points.isEmpty()) return
    val line = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outlineVariant
    val fmt = "%.${decimals}f"
    val lo = points.minOf { it.second }; val hi = points.maxOf { it.second }
    Column(modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Text(tr("now") + " " + fmt.format(points.last().second) + " " + unit, fontSize = 12.sp)
        }
        Box(Modifier.fillMaxWidth().height(110.dp)) {
            Canvas(Modifier.fillMaxWidth().height(110.dp)) {
                val t0 = points.first().first; val t1 = max(points.last().first, t0 + 1)
                val span = if (hi - lo < 1e-9) 1.0 else hi - lo
                fun x(t: Long) = ((t - t0).toFloat() / (t1 - t0)) * size.width
                fun y(v: Double) = size.height - 6f - ((v - lo) / span).toFloat() * (size.height - 12f)
                for (g in 0..2) { val gy = 6f + g * (size.height - 12f) / 2; drawLine(grid, Offset(0f, gy), Offset(size.width, gy), 1f) }
                if (points.size == 1) drawCircle(line, 4f, Offset(size.width / 2, y(points[0].second)))
                else {
                    val path = Path()
                    points.forEachIndexed { i, (t, v) -> if (i == 0) path.moveTo(x(t), y(v)) else path.lineTo(x(t), y(v)) }
                    drawPath(path, line, style = Stroke(width = 2.5f))
                    if (points.size <= 60) points.forEach { (t, v) -> drawCircle(line, 2.5f, Offset(x(t), y(v))) }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(whenLabel(points.first().first), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(tr("low") + " " + fmt.format(lo) + " · " + tr("high") + " " + fmt.format(hi) + " " + unit, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(whenLabel(points.last().first), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun whenLabel(ms: Long): String {
    val z = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault())
    val today = java.time.LocalDate.now()
    return if (z.toLocalDate() == today) "%02d:%02d".format(z.hour, z.minute) else "%d/%d %02d:%02d".format(z.monthValue, z.dayOfMonth, z.hour, z.minute)
}

/**
 * Watches the connected radio's noise floor: reads it every few seconds while switched on and draws it, so a
 * noisy spot or a nearby transmitter shows up. Readings stay in memory only.
 */
@Composable
fun NoiseFloorMonitor(mc: MeshCoreRadio) {
    var on by remember(mc) { mutableStateOf(false) }
    val samples = remember(mc) { mutableStateListOf<Triple<Long, Double, Double?>>() }
    var failed by remember(mc) { mutableStateOf(false) }
    LaunchedEffect(on, mc) {
        while (on && isActive) {
            val s = mc.radioStats()
            if (s?.noiseFloor == null) failed = true
            else { failed = false; samples.add(Triple(System.currentTimeMillis(), s.noiseFloor!!.toDouble(), s.lastRssi?.toDouble())); while (samples.size > 400) samples.removeAt(0) }
            delay(3_000)
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Switch(on, { on = it })
        Column {
            Text(tr("Watch the noise floor"), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Text(tr("Reads the radio's background noise every 3 seconds and draws it. Lower is quieter; a jump means something nearby is transmitting."),
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (failed) Text(tr("This radio's firmware doesn't report its noise floor."), fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
    if (samples.isNotEmpty()) {
        HistoryChart(tr("Noise floor"), samples.map { it.first to it.second }, "dBm")
        val rssi = samples.mapNotNull { s -> s.third?.let { s.first to it } }
        if (rssi.isNotEmpty()) HistoryChart(tr("Last packet's signal"), rssi, "dBm")
        TextButton(onClick = { samples.clear() }) { Text(tr("Clear")) }
    }
}

/**
 * Charts of a repeater's, room server's or sensor's past answers, kept by [NodeHistory]: battery, noise floor,
 * signal, traffic and sensor readings. [refresh] changes whenever a new answer arrives.
 */
@Composable
fun NodeHistoryCharts(history: NodeHistory, nodeId: String, refresh: Int, notify: (String, Boolean) -> Unit) {
    var range by remember { mutableIntStateOf(1) }
    var cleared by remember { mutableIntStateOf(0) }
    val clip = LocalClipboardManager.current
    val spans = listOf("24 hours" to 86_400_000L, "7 days" to 7 * 86_400_000L, "30 days" to 30 * 86_400_000L, "All" to Long.MAX_VALUE)
    val samples by produceState(emptyList<NodeHistory.Sample>(), nodeId, refresh, range, cleared) {
        val since = spans[range].second.let { if (it == Long.MAX_VALUE) 0L else System.currentTimeMillis() - it }
        value = withContext(Dispatchers.IO) { history.samples(nodeId, since) }
    }
    Line(gapDp = 6) { spans.forEachIndexed { i, (l, _) -> FilterChip(range == i, { range = i }, label = { Text(tr(l)) }) } }
    if (samples.isEmpty()) { Text(tr("No readings saved yet. Each status or telemetry answer is added here."), fontSize = 12.sp); return }
    fun series(k: String) = samples.mapNotNull { s -> s.values[k]?.let { s.timeMs to it } }
    series(NodeHistory.BATTERY).let { HistoryChart(tr("Battery"), it, "V", 2) }
    series(NodeHistory.NOISE).let { HistoryChart(tr("Noise floor"), it, "dBm") }
    series(NodeHistory.RSSI).let { HistoryChart(tr("Last signal"), it, "dBm") }
    series(NodeHistory.SNR).let { HistoryChart("SNR", it, "dB", 1) }
    NodeHistory.ratePerHour(samples, NodeHistory.RECEIVED).let { HistoryChart(tr("Packets heard per hour"), it, "") }
    NodeHistory.ratePerHour(samples, NodeHistory.SENT).let { HistoryChart(tr("Packets sent per hour"), it, "") }
    series(NodeHistory.TEMPERATURE).let { HistoryChart(tr("Temperature"), it, "°C", 1) }
    series(NodeHistory.HUMIDITY).let { HistoryChart(tr("Humidity"), it, "%") }
    series(NodeHistory.PRESSURE).let { HistoryChart(tr("Air pressure"), it, "hPa", 1) }
    Text(tr("%d readings").format(samples.size), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Line {
        OutlinedButton(onClick = { clip.setText(AnnotatedString(history.csv(nodeId))); notify(tr("Copied as CSV"), true) }) { Text(tr("Copy as CSV")) }
        OutlinedButton(onClick = { history.clear(nodeId); cleared++; notify(tr("History cleared"), true) }) { Text(tr("Clear history")) }
    }
}

// ------------------------------------------------------------------ blocking

/** Senders the person blocked, as "PROTOCOL:id" ("MESHCORE:name:Bob" for a channel sender known only by name). */
object BlockList {
    fun key(protocol: String, fromId: String) = "$protocol:$fromId"
    /**
     * Messages by id that a reply may quote or a reaction may come from, leaving out blocked senders' so a reply to
     * one never shows their name or words. [sender] gives a message's block-list key, or null for your own.
     */
    fun <M> quotable(msgs: List<M>, blocked: Set<String>, id: (M) -> String, sender: (M) -> String?): Map<String, M> =
        msgs.filter { m -> sender(m)?.let { it !in blocked } ?: true }.associateBy(id)
    /** What to show for a block-list entry. */
    fun label(key: String): String {
        val proto = key.substringBefore(':'); val id = key.substringAfter(':')
        val tag = when (proto) { "MESHCORE" -> "MC"; "MESHTASTIC" -> "MT"; "RETICULUM" -> "RNS"; else -> proto }
        return "$tag · " + if (id.startsWith("name:")) id.removePrefix("name:") else id
    }
    fun toJson(s: Set<String>) = JSONArray(s.toList()).toString()
    fun fromJson(s: String?): Set<String> = runCatching { JSONArray(s ?: "[]").let { a -> (0 until a.length()).map { a.getString(it) }.toSet() } }.getOrDefault(emptySet())
}

/** The list of blocked senders with a button to unblock each. */
@Composable
fun BlockedSendersList(blocked: Set<String>, onUnblock: (String) -> Unit) {
    if (blocked.isEmpty()) { Text(tr("Nobody is blocked. To block someone, open a message of theirs and choose Block."), fontSize = 13.sp); return }
    blocked.sorted().forEach { k ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(BlockList.label(k), fontSize = 14.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = { onUnblock(k) }) { Text(tr("Unblock")) }
        }
    }
}

