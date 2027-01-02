// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.highbridge.app.pro.Geo
import org.highbridge.app.pro.Ground
import org.highbridge.app.pro.Horizon
import org.highbridge.app.pro.KnownRepeater
import org.highbridge.app.pro.LineOfSight
import org.highbridge.app.pro.LinkModel
import org.highbridge.app.pro.MeshObservers
import org.highbridge.app.pro.RepeaterWatch
import org.highbridge.app.pro.SimplePdf
import org.highbridge.app.pro.SitePlanner
import org.highbridge.app.pro.Terrain
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

// Planning over real ground, and the mesh as an analyzer sees it. Shared by the Android, Windows and Mac apps.

/**
 * What the mesh analyzer said last, kept in [file] so its repeaters can be named and placed without internet, and the
 * repeaters being watched. [load] and [save] are the app's settings.
 */
class MeshHealth(private val file: File, private val userAgent: String, private val load: (String) -> String?, private val save: (String, String?) -> Unit) {
    private val _mesh = MutableStateFlow<MeshObservers.Mesh?>(null)
    val mesh: StateFlow<MeshObservers.Mesh?> = _mesh
    private val _address = MutableStateFlow(load(ADDRESS).orEmpty())
    val address: StateFlow<String> = _address
    private val _watched = MutableStateFlow(RepeaterWatch.decode(load(WATCHED)))
    val watched: StateFlow<List<RepeaterWatch.Item>> = _watched
    /** Drawn over the app's map while on. */
    val onMap = MutableStateFlow(false)

    init { runCatching { if (file.isFile) _mesh.value = read(JSONObject(file.readText())) } }

    fun api(): MeshObservers? = _address.value.takeIf { it.isNotBlank() }?.let { runCatching { MeshObservers(it, userAgent) }.getOrNull() }
    val known: List<KnownRepeater> get() = _mesh.value?.nodes?.map { it.known() }.orEmpty()

    /** Sets the analyzer's address ("" turns it off). Another server's repeaters are forgotten. False if it isn't a usable address. */
    fun setAddress(a: String): Boolean {
        val n = if (a.isBlank()) "" else MeshObservers.normalize(a) ?: return false
        if (n != _address.value) { _address.value = n; save(ADDRESS, n.ifEmpty { null }); _mesh.value = null; file.delete(); onMap.value = false }
        return true
    }

    suspend fun refresh(): Result<Unit> {
        val a = api() ?: return Result.success(Unit)
        return a.mesh().map { m -> _mesh.value = m; withContext(Dispatchers.IO) { runCatching { file.parentFile?.mkdirs(); file.writeText(write(m).toString()) } }; Unit }
    }

    fun watch(i: RepeaterWatch.Item) = put(_watched.value.filterNot { it.keyHex == i.keyHex } + i)
    fun unwatch(key: String) = put(_watched.value.filterNot { it.keyHex == key })
    private fun put(l: List<RepeaterWatch.Item>) { _watched.value = l; save(WATCHED, if (l.isEmpty()) null else RepeaterWatch.encode(l)) }

    /** Asks about every watched repeater and returns what to tell the person. */
    suspend fun checkWatched(): List<RepeaterWatch.Alert> {
        val a = api() ?: return emptyList()
        val before = _watched.value
        if (before.isEmpty()) return emptyList()
        val (now, alerts) = RepeaterWatch.check(before, a)
        // Someone may have stopped watching one, or changed its limit, while this was asking.
        val cur = _watched.value
        put(cur.map { c -> now.firstOrNull { it.keyHex == c.keyHex }?.copy(limitHours = c.limitHours) ?: c })
        return alerts.filter { al -> cur.any { it.keyHex == al.item.keyHex } }
    }

    companion object {
        private const val ADDRESS = "analyzer"; private const val WATCHED = "watched"

        fun alertTitle(a: RepeaterWatch.Alert) = (if (a.back) tr("%s is back") else tr("%s has gone quiet")).format(a.item.name)
        fun alertText(a: RepeaterWatch.Alert) = (if (a.back) tr("The mesh hears it again after %s.") else tr("Nothing on the mesh has heard it for %s.")).format(span(a.silentMs))
        fun span(ms: Long): String { val h = ms / MeshObservers.HOUR; return if (h < 48) tr("%d hours").format(h) else tr("%d days").format(h / 24) }

        internal fun write(m: MeshObservers.Mesh) = JSONObject().put("t", m.fetchedMs).put("n", JSONArray().also { a -> m.nodes.forEach { n ->
            a.put(JSONObject().put("k", n.keyHex).put("n", n.name).put("h", n.lastHeardMs).put("m", n.room).also { o -> n.lat?.let { o.put("a", it) }; n.lon?.let { o.put("o", it) }; n.relayed24h?.let { o.put("r", it) } }) } })
            .put("e", JSONArray().also { a -> m.edges.forEach { e -> a.put(JSONArray().put(e.a).put(e.b).put(e.count).put(e.snr ?: JSONObject.NULL)) } })
        internal fun read(o: JSONObject): MeshObservers.Mesh {
            val n = o.getJSONArray("n"); val e = o.getJSONArray("e")
            return MeshObservers.Mesh((0 until n.length()).map { n.getJSONObject(it) }.map { MeshObservers.Node(it.getString("k"), it.getString("n"), if (it.has("a")) it.getDouble("a") else null, if (it.has("o")) it.getDouble("o") else null,
                it.getLong("h"), if (it.has("r")) it.getInt("r") else null, it.optBoolean("m")) },
                (0 until e.length()).map { e.getJSONArray(it) }.map { MeshObservers.Edge(it.getString(0), it.getString(1), it.getInt(2), if (it.isNull(3)) null else it.getDouble(3)) }, o.getLong("t"))
        }

        fun color(s: MeshObservers.State) = when (s) { MeshObservers.State.UP -> Color(0xFF2E7D32); MeshObservers.State.QUIET -> Color(0xFFE09000); MeshObservers.State.DOWN -> Color(0xFFC62828); else -> Color(0xFF8A8A8A) }
    }
}

/** The extra things the planner needs besides [CheckHost]. */
class PlanHost(val check: CheckHost, val terrain: Terrain, val health: MeshHealth,
               /** Saves or shares a finished PDF. */ val savePdf: (name: String, bytes: ByteArray) -> Unit,
               /** Where a map or another screen asked to plan. */ val start: Pair<Double, Double>? = null,
               /** How far up the phone is tilted, in degrees, while its camera shows behind the horizon. */ val pitch: Float? = null)

private val Strong = Color(0xFF2E7D32); private val Likely = Color(0xFF7CB342); private val Maybe = Color(0xFFE09000); private val No = Color(0xFFC62828)
private fun color(l: LinkModel.Link) = when (l.rating) { LinkModel.Rating.STRONG -> Strong; LinkModel.Rating.LIKELY -> Likely; LinkModel.Rating.MAYBE -> Maybe; else -> No }
/** Never 0 or 100: an estimate isn't a promise. */
private fun percent(l: LinkModel.Link) = Math.round(l.chance * 100).toInt().coerceIn(1, 99)
private fun height(m: Double, metric: Boolean) = if (metric) "%.0f m".format(m) else "%.0f ft".format(m * 3.281)
private const val COORDS = "%.5f, %.5f"
private fun coords(lat: Double, lon: Double) = String.format(Locale.US, COORDS, lat, lon)
private fun parseCoords(s: String): Pair<Double, Double>? = s.split(',', ' ', ';').filter { it.isNotBlank() }.mapNotNull { it.trim().toDoubleOrNull() }
    .takeIf { it.size == 2 && it[0] in -85.0..85.0 && it[1] in -180.0..180.0 }?.let { it[0] to it[1] }

/** The radio's own settings where they're known, so estimates fit this mesh. */
private fun radioOf(host: CheckHost, clutter: LinkModel.Clutter, theirs: Double): LinkModel.Radio {
    val me = host.mc?.selfInfo?.value ?: return LinkModel.Radio(clutter = clutter, theirHeightM = theirs)
    return LinkModel.Radio(me.freqKhz / 1000.0, me.bwHz.toDouble(), me.sf, me.txPower.toDouble(), clutter = clutter, theirHeightM = theirs)
}

@Composable
private fun PlacePick(h: PlanHost, text: String, label: String, source: (String?) -> Unit = {}, onText: (String) -> Unit) {
    val known = rememberKnown(h.check.mc, h.check)
    OutlinedTextField(text, { source(null); onText(it.take(60)) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(label) }, placeholder = { Text("44.94000, -93.10000") })
    Line {
        h.check.here?.let { (a, b) -> OutlinedButton(onClick = { source(null); onText(coords(a, b)) }) { Text(tr("Where I am")) } }
        RepeaterPicker(h.check, known.filter { it.lat != null }, null, tr("At a repeater")) { source(it.keyHex); onText(coords(it.lat!!, it.lon!!)) }
    }
}

// ------------------------------------------------------------------ site planner

@Composable
fun SitePlannerTool(h: PlanHost, end: Pair<Double, Double>? = null) {
    val host = h.check; val metric = host.metric; val scope = rememberCoroutineScope()
    val known = rememberKnown(host.mc, host)
    var place by remember(h.start) { mutableStateOf((h.start ?: host.here)?.let { coords(it.first, it.second) }.orEmpty()) }
    var other by remember(end) { mutableStateOf(end?.let { coords(it.first, it.second) }.orEmpty()) }
    var mast by remember { mutableFloatStateOf(6f) }; var theirs by remember { mutableFloatStateOf(8f) }
    var clutter by remember { mutableStateOf(LinkModel.Clutter.MIXED) }
    var mode by remember(end) { mutableIntStateOf(if (end == null) 0 else 2) }
    var plan by remember { mutableStateOf<SitePlanner.Plan?>(null) }; var second by remember { mutableStateOf<SitePlanner.Plan?>(null) }; var taller by remember { mutableStateOf<SitePlanner.Plan?>(null) }
    var direct by remember { mutableStateOf<LinkModel.Link?>(null) }
    var relay by remember { mutableStateOf<SitePlanner.Relay?>(null) }
    var ground by remember { mutableStateOf<Ground?>(null) }
    var busy by remember { mutableStateOf(false) }; var note by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var saved by remember { mutableStateOf(SitePlanner.decode(host.load("plans"))) }
    var selectedKey by remember(h.start) { mutableStateOf<String?>(null) }
    var scoredKey by remember { mutableStateOf<String?>(null) }
    val placed = known.count { it.lat != null }
    val radio = radioOf(host, clutter, theirs.toDouble())
    fun clear() { direct = null; plan = null; second = null; taller = null; relay = null; note = null }
    fun work(block: suspend () -> Unit) { if (busy) return; busy = true; note = null; scope.launch { try { withContext(Dispatchers.Default) { block() } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { note = (e.message ?: "Didn't work") to false } finally { busy = false } } }
    fun score() = work {
        val origin = selectedKey
        val a = parseCoords(place) ?: error("Enter a place as latitude, longitude")
        val g = h.terrain.around(a.first, a.second, SitePlanner.RANGE_M).getOrThrow(); ground = g
        val p = SitePlanner.plan(g, SitePlanner.Site(a.first, a.second, mast.toDouble()), known, radio)
        scoredKey = origin; plan = p; taller = SitePlanner.taller(g, p, 5.0, known, radio); second = null; relay = null
        if (mode == 1) parseCoords(other)?.let { b -> val g2 = h.terrain.around(b.first, b.second, SitePlanner.RANGE_M).getOrThrow(); second = SitePlanner.plan(g2, SitePlanner.Site(b.first, b.second, mast.toDouble()), known, radio) } ?: run { if (mode == 1) error("Enter the second place as latitude, longitude") }
    }
    fun findRelay() = work {
        val a = parseCoords(place) ?: error("Enter a place as latitude, longitude"); val b = parseCoords(other) ?: error("Enter the second place as latitude, longitude")
        direct = null
        relay = null
        check(kotlin.math.abs(a.second - b.second) <= 180) { "This terrain source cannot cross the date line." }
        check(Geo.distanceM(a.first, a.second, b.first, b.second) >= 1.0) { "Choose two separate places." }
        check(Geo.distanceM(a.first, a.second, b.first, b.second) < 100_000) { "Those places are more than 100 km apart" }
        val pad = 0.1; val g = h.terrain.box(minOf(a.first, b.first) - pad, minOf(a.second, b.second) - pad, maxOf(a.first, b.first) + pad, maxOf(a.second, b.second) + pad).getOrThrow()
        direct = LinkModel.link(g, a.first, a.second, theirs.toDouble(), b.first, b.second, theirs.toDouble(), radio)
        relay = SitePlanner.relay(g, SitePlanner.Site(a.first, a.second, theirs.toDouble()), SitePlanner.Site(b.first, b.second, theirs.toDouble()), mast.toDouble(), radio) ?: error("Those places are too close to need one")
    }

    host.section(tr("Site planner"), tr("Scores a place for a repeater or a home station, from the ground between it and the repeaters around it.")) {
        Line(gapDp = 6) { listOf("Score a place", "Compare two", "Link two places").forEachIndexed { i, t -> FilterChip(mode == i, { mode = i; clear() }, { Text(tr(t)) }) } }
        PlacePick(h, place, if (mode == 0) tr("Place (latitude, longitude)") else tr("First place"), source = { selectedKey = it }) { place = it; clear() }
        if (mode > 0) PlacePick(h, other, tr("Second place")) { other = it; clear() }
        Text(tr("Antenna above the ground") + ": " + height(mast.toDouble(), metric), fontSize = 13.sp); Slider(mast, { mast = it }, valueRange = 1f..40f)
        Text(tr("Their antennas, roughly") + ": " + height(theirs.toDouble(), metric), fontSize = 13.sp); Slider(theirs, { theirs = it }, valueRange = 2f..40f)
        Line(gapDp = 6) { LinkModel.Clutter.entries.forEach { c -> FilterChip(clutter == c, { clutter = c }, { Text(tr(c.label)) }) } }
        Button(onClick = { if (mode == 2) findRelay() else score() }, enabled = !busy) { Text(if (busy) tr("Working…") else if (mode == 2) "Check path and find a relay" else tr("Score it")) }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        note?.let { (t, ok) -> Text(tr(t), color = if (ok) Strong else MaterialTheme.colorScheme.error, fontSize = 13.sp) }
        if (mode != 2 && placed < 3) Note(tr("Only %d repeaters with a known place. Scores count only those; a mesh analyzer (under Mesh health) adds more.").format(placed))
        Note(tr("An estimate from ground heights, about 50 m apart. Single buildings and trees aren't in it, so test before you build. Ground heights come from Terrain Tiles on AWS and need internet the first time; the area you look at is sent there."))
    }
    val p = plan
    if (p != null) {
        PlanCard(host, if (second == null) tr(p.grade) else tr("First place") + ": " + tr(p.grade), p)
        second?.let { s ->
            PlanCard(host, tr("Second place") + ": " + tr(s.grade), s)
            host.section(when { p.score > s.score + 4 -> tr("The first place is better."); s.score > p.score + 4 -> tr("The second place is better."); else -> tr("They come out about the same.") }, null) {
                val a = p.good.map { it.to.keyHex }.toSet(); val b = s.good.map { it.to.keyHex }.toSet()
                p.good.filter { it.to.keyHex !in b }.takeIf { it.isNotEmpty() }?.let { l -> Text(tr("Only from the first") + ": " + l.joinToString { it.to.name }, fontSize = 13.sp) }
                s.good.filter { it.to.keyHex !in a }.takeIf { it.isNotEmpty() }?.let { l -> Text(tr("Only from the second") + ": " + l.joinToString { it.to.name }, fontSize = 13.sp) }
            }
        }
        if (second == null) host.section(tr("Make it better"), null) {
            taller?.let { t -> val new = t.good.filter { n -> p.good.none { it.to.keyHex == n.to.keyHex } }
                Text(if (new.isEmpty()) tr("Another %s of mast wouldn't reach any more repeaters.").format(height(5.0, metric)) else tr("Another %s of mast should add: %s").format(height(5.0, metric), new.joinToString { it.to.name }), fontSize = 13.sp) }
            Line {
                listOf(1000.0, 3000.0).forEach { r -> OutlinedButton(enabled = !busy, onClick = { work {
                    val b = SitePlanner.better(ground!!, p, r, known, radio)
                    if (b == null) note = "No better spot found that close." to true
                    else { selectedKey = null; scoredKey = null; place = coords(b.site.lat, b.site.lon); plan = b; taller = SitePlanner.taller(ground!!, b, 5.0, known, radio); note = "Moved to a better spot nearby. Check that you can use that land." to true }
                } }) { Text(tr("Better spot within %s").format(Geo.formatDistance(r, metric))) } }
                OutlinedButton(onClick = {
                    val name = known.firstOrNull { it.keyHex == scoredKey }?.name ?: "Site ${saved.size + 1}"
                    saved = listOf(SitePlanner.Saved(name, p.site.lat, p.site.lon, p.site.heightM, p.score, System.currentTimeMillis(), scoredKey)) + saved.take(49)
                    host.save("plans", SitePlanner.encode(saved)); host.notify(tr("Plan saved"), true)
                }) { Text(tr("Save plan")) }
                OutlinedButton(onClick = { h.savePdf("Highbridge site plan.pdf", planPdf(p, radio, metric)) }) { Text(tr("Save as PDF")) }
            }
        }
        LinkList(host, p, ground, radio)
    }
    direct?.let { link ->
        host.section("Direct line of sight", null) {
            LinkLine("End to end", link, metric)
            GroundChart(link.profile)
            Text(tr("Expected signal %.0f dB · hills cost %.0f dB").format(link.snr, link.hillLossDb), fontSize = 12.sp)
        }
    }
    relay?.let { r ->
        host.section(tr("Best spot for a relay"), coords(r.site.lat, r.site.lon)) {
            listOf(tr("First place") to r.first, tr("Second place") to r.second).forEach { (n, l) -> LinkLine(n, l, metric) }
            if (r.chance < 0.5) Text(tr("Even the best spot is doubtful. Try a taller mast, or two relays."), color = Maybe, fontSize = 13.sp)
            OutlinedButton(onClick = { selectedKey = null; place = coords(r.site.lat, r.site.lon); mode = 0; clear(); score() }) { Text(tr("Score this spot")) }
        }
    }
    if (saved.isNotEmpty()) host.section(tr("Saved plans"), null) {
        saved.forEach { s -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.weight(1f).clickable { selectedKey = s.sourceKey; place = coords(s.lat, s.lon); mast = s.heightM.toFloat().coerceIn(1f, 40f); mode = 0; clear() }) { Text("${s.name} · ${s.score}")
                s.sourceKey?.let { key -> Note((known.firstOrNull { it.keyHex == key }?.name ?: tr("Repeater")) + " · " + key) }
                Note(coords(s.lat, s.lon) + " · " + height(s.heightM, metric)) }
            TextButton(onClick = { saved = saved - s; host.save("plans", SitePlanner.encode(saved)) }) { Text(tr("Delete")) }
        } }
    }
}

@Composable
private fun PlanCard(host: CheckHost, title: String, p: SitePlanner.Plan) = host.section(title, coords(p.site.lat, p.site.lon) + " · " + tr("ground at %s").format(height(p.groundM, host.metric))) {
    Text("${p.score}", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold, color = if (p.score >= 50) Strong else if (p.score >= 25) Maybe else No)
    listOf(Triple("Repeaters in reach", p.reachPts, 40), Triple("Separate sites, so one failure doesn't cut you off", p.routePts, 30), Triple("Directions covered", p.directionPts, 30)).forEach { (t, v, of) ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text(tr(t), Modifier.weight(1f), fontSize = 13.sp); Text("$v / $of", fontSize = 13.sp) }
        LinearProgressIndicator({ v.toFloat() / of }, Modifier.fillMaxWidth())
    }
    Radar(p)
    if (p.gaps.isNotEmpty() && p.gaps.size < 8) Note(tr("No coverage toward: %s").format(p.gaps.joinToString()))
}

/** Repeaters by direction and distance, north up; directions without a working link are shaded. */
@Composable
private fun Radar(p: SitePlanner.Plan) {
    val ink = MaterialTheme.colorScheme.outline; val text = MaterialTheme.colorScheme.onSurface; val m = rememberTextMeasurer()
    val far = (p.links.maxOfOrNull { it.link.distanceM } ?: 10_000.0).coerceAtLeast(2000.0)
    Canvas(Modifier.width(280.dp).height(280.dp).padding(6.dp)) {
        val c = Offset(size.width / 2, size.height / 2); val r = size.minDimension / 2 - 14
        for (i in 0..7) if (Geo.compassPoint(i * 45.0) in p.gaps) drawArc(No.copy(alpha = 0.10f), i * 45f - 112.5f, 45f, true, Offset(c.x - r, c.y - r), androidx.compose.ui.geometry.Size(2 * r, 2 * r))
        drawCircle(ink, r, c, style = Stroke(1.5f)); drawCircle(ink, r / 2, c, style = Stroke(1f))
        p.links.sortedBy { it.link.chance }.forEach { l ->
            val a = Math.toRadians(l.link.bearing - 90); val d = (l.link.distanceM / far * r).toFloat(); val o = Offset(c.x + cos(a).toFloat() * d, c.y + sin(a).toFloat() * d)
            if (l.link.works) drawLine(color(l.link).copy(alpha = 0.6f), c, o, 2.5f); drawCircle(color(l.link), 6f, o)
        }
        drawCircle(text, 5f, c)
        val t = m.measure("N", TextStyle(fontSize = 11.sp, color = text)); drawText(t, topLeft = Offset(c.x - t.size.width / 2, c.y - r - t.size.height + 2))
    }
}

@Composable
private fun LinkLine(name: String, l: LinkModel.Link, metric: Boolean) = Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
    Column(Modifier.weight(1f)) { Text(name, fontSize = 13.sp); Note(Geo.formatDistance(l.distanceM, metric) + " " + Geo.compassPoint(l.bearing) + " · " + tr(l.sight.label)) }
    Text("%s · %d%%".format(tr(l.rating.label), percent(l)), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = color(l))
}

@Composable
private fun LinkList(host: CheckHost, p: SitePlanner.Plan, ground: Ground?, radio: LinkModel.Radio) = host.section(tr("Links from here"), tr("The chance each one works in its weaker direction. Tap one for the ground in between.")) {
    var open by remember(p) { mutableStateOf<String?>(null) }; var all by remember(p) { mutableStateOf(false) }
    if (p.links.isEmpty()) Note(tr("No repeaters with a known place within 40 km."))
    (if (all) p.links else p.links.take(12)).forEach { l ->
        Column(Modifier.fillMaxWidth().clickable { open = if (open == l.to.keyHex) null else l.to.keyHex }.padding(vertical = 4.dp)) {
            LinkLine(l.to.name, l.link, host.metric)
            if (open == l.to.keyHex) {
                GroundChart(l.link.profile)
                Text(tr("Expected signal %.0f dB · hills cost %.0f dB").format(l.link.snr, l.link.hillLossDb), fontSize = 12.sp)
                val fix = remember(l) { ground?.let { SitePlanner.fix(it, p.site, l.to, l.link, radio) } }
                fix?.let { f -> Text(when {
                    f.startsWith("mast:") -> tr("%s more mast should fix it.").format(height(f.substringAfter(':').toDouble(), host.metric))
                    f.startsWith("gain:") -> tr("An antenna with about %s dB more gain should fix it.").format(f.substringAfter(':'))
                    else -> tr("The ground blocks this one. It needs a relay in between.")
                }, fontSize = 12.sp) }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
    if (!all && p.links.size > 12) TextButton(onClick = { all = true }) { Text(tr("Show all %d").format(p.links.size)) }
}

@Composable
private fun GroundChart(p: LineOfSight.Profile) {
    val ground = MaterialTheme.colorScheme.secondary; val line = if (p.clear) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
    Canvas(Modifier.fillMaxWidth().height(110.dp)) {
        val lo = p.points.minOf { minOf(it.groundM, it.losM - it.fresnelM) } - 5; val hi = p.points.maxOf { maxOf(it.groundM, it.losM + it.fresnelM) } + 5
        fun x(d: Double) = (d / p.distanceM * size.width).toFloat()
        fun y(e: Double) = (size.height - (e - lo) / (hi - lo) * size.height).toFloat()
        drawPath(Path().apply { moveTo(0f, size.height); p.points.forEach { lineTo(x(it.distM), y(it.groundM)) }; lineTo(size.width, size.height); close() }, ground.copy(alpha = 0.55f))
        val dash = Stroke(1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))
        listOf(1, -1).forEach { s -> drawPath(Path().apply { p.points.forEachIndexed { i, q -> val v = y(q.losM + s * q.fresnelM); if (i == 0) moveTo(x(q.distM), v) else lineTo(x(q.distM), v) } }, line.copy(alpha = 0.5f), style = dash) }
        drawLine(line, Offset(0f, y(p.points.first().losM)), Offset(size.width, y(p.points.last().losM)), 3f)
    }
}

/** A plan on paper: the score, the radar and every link. */
internal fun planPdf(p: SitePlanner.Plan, radio: LinkModel.Radio, metric: Boolean, date: String = java.time.LocalDate.now().toString()): ByteArray {
    val d = SimplePdf(); d.page()
    d.color(0.1, 0.25, 0.18); d.text(54.0, 64.0, tr("Site plan"), 22.0, true)
    d.color(0.2, 0.2, 0.2); d.text(54.0, 84.0, coords(p.site.lat, p.site.lon) + "  -  " + date, 11.0)
    d.text(54.0, 100.0, tr("Antenna above the ground") + ": " + height(p.site.heightM, metric) + ", " + tr("ground at %s").format(height(p.groundM, metric)), 11.0)
    d.text(54.0, 116.0, "%.3f MHz, SF%d, %.0f dBm, %s".format(radio.freqMhz, radio.sf, radio.txDbm, tr(radio.clutter.label)), 11.0)
    d.text(54.0, 156.0, "${p.score} / 100", 28.0, true); d.text(54.0, 176.0, tr(p.grade), 13.0, true)
    listOf("Repeaters in reach" to "${p.reachPts} / 40", "Separate sites" to "${p.routePts} / 30", "Directions covered" to "${p.directionPts} / 30").forEachIndexed { i, (a, b) -> d.text(54.0, 200.0 + i * 16, tr(a) + ": " + b, 11.0) }
    if (p.gaps.isNotEmpty()) d.text(54.0, 252.0, tr("No coverage toward: %s").format(p.gaps.joinToString()), 11.0)
    val cx = 450.0; val cy = 190.0; val r = 95.0; val far = (p.links.maxOfOrNull { it.link.distanceM } ?: 10_000.0).coerceAtLeast(2000.0)
    d.color(0.6, 0.6, 0.6); d.circle(cx, cy, r); d.circle(cx, cy, r / 2); d.text(cx - 4, cy - r - 4, "N", 10.0, true)
    fun ink(l: LinkModel.Link) = color(l).let { d.color(it.red.toDouble(), it.green.toDouble(), it.blue.toDouble()) }
    p.links.forEach { l -> val a = Math.toRadians(l.link.bearing - 90); val k = l.link.distanceM / far * r; ink(l.link)
        if (l.link.works) d.line(cx, cy, cx + cos(a) * k, cy + sin(a) * k); d.circle(cx + cos(a) * k, cy + sin(a) * k, 2.6, true) }
    var y = 320.0
    d.color(0.1, 0.25, 0.18); d.text(54.0, y, tr("Links from here"), 13.0, true); y += 20
    p.links.forEach { l ->
        if (y > 720) { d.page(); y = 60.0 }
        d.color(0.2, 0.2, 0.2); d.text(54.0, y, l.to.name.take(38), 10.0); d.text(280.0, y, Geo.formatDistance(l.link.distanceM, metric) + " " + Geo.compassPoint(l.link.bearing), 10.0); d.text(370.0, y, tr(l.link.sight.label), 10.0)
        ink(l.link); d.text(460.0, y, "%s, %d%%".format(tr(l.link.rating.label), percent(l.link)), 10.0, true); y += 15
    }
    d.color(0.4, 0.4, 0.4); d.text(54.0, 760.0, tr("An estimate from ground heights. Buildings and trees aren't in it. Made with Highbridge."), 8.5)
    return d.bytes()
}

// ------------------------------------------------------------------ horizon

@Composable
fun HorizonTool(h: PlanHost) {
    val host = h.check; val scope = rememberCoroutineScope(); val known = rememberKnown(host.mc, host)
    var place by remember(h.start) { mutableStateOf((h.start ?: host.here)?.let { coords(it.first, it.second) }.orEmpty()) }
    var up by remember { mutableFloatStateOf(2f) }
    var view by remember { mutableStateOf<Horizon.View?>(null) }; var busy by remember { mutableStateOf(false) }; var error by remember { mutableStateOf<String?>(null) }
    var facing by remember { mutableFloatStateOf(0f) }; var follow by remember { mutableStateOf(host.heading != null) }
    val az = if (follow) host.heading ?: facing else facing
    host.section(tr("Horizon view"), tr("The skyline of the ground around a place, out to 40 km, and which repeaters stand above it.")) {
        PlacePick(h, place, tr("Place (latitude, longitude)")) { place = it; view = null }
        Text(tr("Antenna above the ground") + ": " + height(up.toDouble(), host.metric), fontSize = 13.sp)
        Line(gapDp = 6) { listOf("In your hand" to 1.5f, "On a car" to 2f, "On a pole" to 6f, "On a mast" to 15f).forEach { (t, v) -> FilterChip(up == v, { up = v; view = null }, { Text(tr(t)) }) } }
        Button(enabled = !busy, onClick = { busy = true; error = null; scope.launch {
            val r = runCatching { withContext(Dispatchers.Default) { val a = parseCoords(place) ?: error("Enter a place as latitude, longitude")
                Horizon.view(h.terrain.around(a.first, a.second, SitePlanner.RANGE_M).getOrThrow(), a.first, a.second, up.toDouble(), known, radioOf(host, LinkModel.Clutter.MIXED, 8.0)) } }
            busy = false; r.onSuccess { view = it }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; error = it.message }
        } }) { Text(if (busy) tr("Working…") else tr("Show the horizon")) }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        error?.let { Text(tr(it), color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
        view?.let { v ->
            if (host.heading != null) Line { FilterChip(follow, { follow = !follow }, { Text(tr("Follow the compass")) }) }
            SkylineView(v, az, null)
            if (!follow) Slider(facing, { facing = it }, valueRange = 0f..359f)
            Note(tr("Facing %s (%d°)").format(Geo.compassPoint(az.toDouble()), az.toInt()))
        }
    }
    view?.let { v ->
        LaunchedEffect(v) { HorizonLayer.view.value = v }
        listOf("Likely" to v.marks.filter { it.link.works }, "Worth testing" to v.marks.filter { it.link.rating == LinkModel.Rating.MAYBE }, "Unlikely" to v.marks.filter { it.link.rating == LinkModel.Rating.UNLIKELY }).forEach { (t, l) ->
            if (l.isNotEmpty()) host.section(tr(t), null) { l.take(20).forEach { LinkLine(it.to.name, it.link, host.metric) } }
        }
        if (v.marks.isEmpty()) Note(tr("No repeaters with a known place within 40 km."))
    }
}

/** The last horizon worked out, for drawing over the camera. */
object HorizonLayer { val view = MutableStateFlow<Horizon.View?>(null) }

/** 90 degrees of skyline around [azimuth]. With [pitch] (over a camera) heights follow the phone's tilt and nothing is filled. */
@Composable
fun SkylineView(v: Horizon.View, azimuth: Float, pitch: Float?, modifier: Modifier = Modifier.fillMaxWidth().height(200.dp), fov: Float = 90f) {
    val m = rememberTextMeasurer(); val land = MaterialTheme.colorScheme.secondary; val ink = if (pitch == null) MaterialTheme.colorScheme.onSurface else Color.White
    Canvas(modifier) {
        val lo = pitch?.let { it - fov * size.height / size.width / 2 } ?: minOf(-2f, (v.skyline.minOrNull() ?: 0.0).toFloat()); val hi = pitch?.let { it + fov * size.height / size.width / 2 } ?: maxOf(4f, (v.skyline.maxOrNull() ?: 0.0).toFloat() + 2)
        fun x(az: Double): Float { val d = ((az - azimuth + 540) % 360 - 180).toFloat(); return size.width / 2 + d / fov * size.width }
        fun y(el: Double) = (size.height * (hi - el.toFloat()) / (hi - lo))
        val path = Path(); var first = true; val half = (fov / 2 / Horizon.STEP).toInt() + 2; val mid = (azimuth / Horizon.STEP).toInt(); val n = v.skyline.size
        for (i in mid - half..mid + half) { val px = size.width / 2 + (i * Horizon.STEP - azimuth) / fov * size.width; val py = y(v.skyline[((i % n) + n) % n]); if (first) { path.moveTo(px, py); first = false } else path.lineTo(px, py) }
        if (pitch == null) { val fill = Path().apply { addPath(path); lineTo(size.width * 1.2f, size.height); lineTo(-size.width * 0.2f, size.height); close() }; drawPath(fill, land.copy(alpha = 0.5f)) }
        drawPath(path, if (pitch == null) land else Color(0xFFF0A030), style = Stroke(3f))
        for (a in 0 until 360 step 45) { val px = x(a.toDouble()); if (px in 0f..size.width) { val t = m.measure(Geo.compassPoint(a.toDouble()), TextStyle(fontSize = 11.sp, color = ink)); drawText(t, topLeft = Offset(px - t.size.width / 2, size.height - t.size.height)) } }
        var row = 0
        v.marks.sortedBy { it.link.chance }.takeLast(30).forEach { k -> val px = x(k.link.bearing); if (px in 0f..size.width) { val py = y(k.elevationDeg).coerceIn(6f, size.height - 6f)
            val c = when (k.link.sight) { LinkModel.Sight.CLEAR -> Strong; LinkModel.Sight.PARTLY -> Maybe; else -> No }
            drawCircle(c, 6f, Offset(px, py)); val t = m.measure(k.to.name.take(18), TextStyle(fontSize = 10.sp, color = ink)); val ty = 2f + (row++ % 5) * t.size.height
            drawLine(c.copy(alpha = 0.5f), Offset(px, py), Offset(px, ty + t.size.height), 1.5f); drawText(t, topLeft = Offset((px - t.size.width / 2).coerceIn(0f, maxOf(0f, size.width - t.size.width)), ty)) } }
    }
}

// ------------------------------------------------------------------ mesh health

@Composable
fun MeshHealthTool(h: PlanHost, showMap: () -> Unit) {
    val host = h.check; val health = h.health; val scope = rememberCoroutineScope()
    val address by health.address.collectAsState(); val mesh by health.mesh.collectAsState(); val watched by health.watched.collectAsState()
    var typed by remember(address) { mutableStateOf(address) }; var busy by remember { mutableStateOf(false) }; var error by remember { mutableStateOf<String?>(null) }
    var filter by remember { mutableStateOf<MeshObservers.State?>(null) }; var q by remember { mutableStateOf("") }; var open by remember { mutableStateOf<String?>(null) }
    fun refresh() { if (busy) return; busy = true; error = null; scope.launch { try { health.refresh().onFailure { error = it.message ?: "Didn't work" } } finally { busy = false } } }
    LaunchedEffect(address) { val m = mesh; if (address.isNotBlank() && (m == null || System.currentTimeMillis() - m.fetchedMs > 10 * 60_000)) refresh() }
    host.section(tr("Mesh analyzer"), tr("Many areas run a website that collects what listening stations hear. Highbridge can ask it which repeaters are up and who heard your messages.")) {
        OutlinedTextField(typed, { typed = it.trim() }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("Its web address")) }, placeholder = { Text("https://analyzer.example.org") })
        Line {
            if (typed != address) Button(onClick = { if (!health.setAddress(typed)) error = "That isn't a secure web address (https://)" else error = null }) { Text(tr("Save")) }
            if (address.isNotBlank()) { OutlinedButton(onClick = { refresh() }, enabled = !busy) { Text(tr("Refresh")) }; TextButton(onClick = { health.setAddress("") }) { Text(tr("Stop using it")) } }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        error?.let { Text(tr(it), color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
        Note(tr("Works with CoreScope servers. Ask your local mesh group for the address. It sees your internet address, the repeaters you look up or watch, and the ids of messages you test."))
    }
    val m = mesh ?: return
    val now = System.currentTimeMillis(); val states = m.nodes.associate { it.keyHex to MeshObservers.state(it.lastHeardMs, now) }
    host.section(tr("Mesh health"), tr("Updated") + " " + ageText(m.fetchedMs)) {
        Line(gapDp = 6) { MeshObservers.State.entries.forEach { s -> val n = states.values.count { it == s }; if (n > 0) FilterChip(filter == s, { filter = if (filter == s) null else s }, { Text(tr(s.label) + " $n", color = MeshHealth.color(s)) }) } }
        Note(tr("Online: heard within a day. Quiet: within three days. Offline: longer. A repeater no station can hear also looks offline."))
        OutlinedButton(onClick = { health.onMap.value = true; showMap() }) { Text(tr("Show on the map")) }
        OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text(tr("Search by name or key")) })
        val me = host.here
        val list = m.nodes.filter { (filter == null || states[it.keyHex] == filter) && (q.isBlank() || it.name.contains(q.trim(), true) || it.keyHex.startsWith(q.trim(), true)) }
            .sortedBy { n -> if (me != null && n.lat != null && n.lon != null) Geo.distanceM(me.first, me.second, n.lat, n.lon) else 1e12 }
        list.take(60).forEach { n ->
            Column(Modifier.fillMaxWidth().clickable { open = if (open == n.keyHex) null else n.keyHex }.padding(vertical = 6.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text(n.name, Modifier.weight(1f)); val s = states.getValue(n.keyHex); Text(tr(s.label), color = MeshHealth.color(s), fontWeight = FontWeight.SemiBold, fontSize = 13.sp) }
                Note(listOfNotNull(ageText(n.lastHeardMs, now), away(host, n.known()), n.relayed24h?.let { tr("%d packets passed on today").format(it) }).joinToString(" · "))
                if (open == n.keyHex) NetworkDetail(health, n.keyHex, host)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
        if (list.size > 60) Note(tr("%d more. Search to narrow the list.").format(list.size - 60))
    }
    if (watched.isNotEmpty()) host.section(tr("Watched repeaters"), tr("Checked every half hour. You get one alert when a repeater goes quiet and one when it's back.")) {
        watched.forEach { w -> Column(Modifier.fillMaxWidth()) {
            Text(w.name + if (w.downSinceMs > 0) " · " + tr("quiet") else "", fontWeight = FontWeight.SemiBold, color = if (w.downSinceMs > 0) No else MaterialTheme.colorScheme.onSurface)
            if (w.lastHeardMs > 0) Note(tr("Last heard") + " " + ageText(w.lastHeardMs, now))
            Line(gapDp = 6) { RepeaterWatch.LIMITS.forEach { l -> FilterChip(w.limitHours == l, { health.watch(w.copy(limitHours = l)) }, { Text(tr("%d hours").format(l)) }) }; TextButton(onClick = { health.unwatch(w.keyHex) }) { Text(tr("Stop watching")) } }
            w.outages.take(5).forEach { (a, b) -> Note(tr("Was silent for %s, back %s").format(MeshHealth.span(b - a), ageText(b, now))) }
        } }
    }
}

/** What the analyzer says about one repeater: up or down, busy or not, who hears it, its links and two weeks of history. */
@Composable
fun NetworkDetail(health: MeshHealth, keyHex: String, host: CheckHost) {
    val mesh by health.mesh.collectAsState(); val watched by health.watched.collectAsState()
    val n = mesh?.nodes?.firstOrNull { it.keyHex.equals(keyHex, true) }
    if (health.api() == null) { Note(tr("Set up a mesh analyzer under Mesh health to see this.")); return }
    if (n == null) { Note(tr("The mesh analyzer doesn't know this one.")); return }
    val now = System.currentTimeMillis(); val s = MeshObservers.state(n.lastHeardMs, now)
    var d by remember(keyHex) { mutableStateOf<Result<MeshObservers.Detail>?>(null) }
    LaunchedEffect(keyHex) { d = health.api()?.detail(keyHex) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(tr(s.label) + " · " + tr("last heard") + " " + ageText(n.lastHeardMs, now), color = MeshHealth.color(s), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        val names = mesh!!.nodes.associate { it.keyHex to it.name }
        val links = mesh!!.edges.filter { it.a == n.keyHex || it.b == n.keyHex }.sortedByDescending { it.count }
        if (links.isNotEmpty()) Text(tr("Passes traffic with") + ": " + links.take(8).joinToString { names[if (it.a == n.keyHex) it.b else it.a] ?: (if (it.a == n.keyHex) it.b else it.a).take(8).uppercase() }, fontSize = 13.sp)
        d?.onSuccess { x ->
            if (x.days.isNotEmpty()) DayBars(x.days)
            x.availablePct?.let { Note(tr("Heard from in %.0f%% of the last two weeks").format(it)) }
            if (x.heardBy.isNotEmpty()) Text(tr("Stations that hear it") + ": " + x.heardBy.take(6).joinToString { it.name + (it.snr?.let { v -> " (%.0f dB)".format(v) } ?: "") }, fontSize = 13.sp)
            else Text(tr("No listening station hears it directly, so an alert about it could be wrong."), color = Maybe, fontSize = 13.sp)
        }?.onFailure { Note(tr("No history for it right now.")) } ?: LinearProgressIndicator(Modifier.fillMaxWidth())
        val w = watched.any { it.keyHex == n.keyHex }
        OutlinedButton(onClick = { if (w) health.unwatch(n.keyHex) else { health.watch(RepeaterWatch.Item(n.keyHex, n.name, lastHeardMs = n.lastHeardMs, downSinceMs = if (now - n.lastHeardMs >= 24 * MeshObservers.HOUR && n.lastHeardMs > 0) n.lastHeardMs else 0)); host.notify(tr("You'll be told if it goes quiet"), true) } }) { Text(if (w) tr("Stop watching") else tr("Watch it")) }
    }
}

@Composable
private fun DayBars(days: List<MeshObservers.Day>) {
    val c = MaterialTheme.colorScheme.primary; val max = days.maxOf { it.packets }.coerceAtLeast(1)
    Canvas(Modifier.fillMaxWidth().height(60.dp)) { val w = size.width / days.size; days.forEachIndexed { i, d -> val h = size.height * d.packets / max; drawRect(c, Offset(i * w + 2, size.height - h), androidx.compose.ui.geometry.Size(w - 4, h)) } }
    Note(tr("Packets a day, %s to %s").format(days.first().label, days.last().label))
}
