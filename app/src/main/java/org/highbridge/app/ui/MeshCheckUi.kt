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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.highbridge.app.pro.FoxHunt
import org.highbridge.app.pro.Geo
import org.highbridge.app.pro.KnownRepeater
import org.highbridge.app.pro.LinkBudget
import org.highbridge.app.pro.MeshTestVerdict
import org.highbridge.app.pro.RadioCheck
import org.highbridge.app.pro.RepeaterHealth
import org.highbridge.app.pro.StationScore
import org.highbridge.app.pro.TrafficStats
import org.highbridge.core.protocol.LoRaAirtime
import org.highbridge.core.protocol.MeshCorePresets
import org.highbridge.core.protocol.RadioEvent
import org.highbridge.protocol.meshcore.MC
import org.highbridge.protocol.meshcore.MeshCoreRadio
import org.highbridge.protocol.meshcore.MeshProbe
import kotlin.math.cos
import kotlin.math.sin

// Mesh check-up: tests of the MeshCore mesh around you, shared by the Android, Windows, Mac, web and iPhone apps. Each app
// supplies a CheckHost (its radio, position, storage and card style) and a menu entry per tool.

/** Who heard a message, from a mesh analyzer: the station, how many hops away, its signal and how far it is from you. */
data class HeardAt(val station: String, val hops: Int, val snr: Double?, val distanceM: Double?)

/** What the tools need from the app around them. */
class CheckHost(
    val mc: MeshCoreRadio?,
    val metric: Boolean,
    val country: String?,
    val here: Pair<Double, Double>?,
    /** Repeaters a mesh analyzer knows, on top of the radio's contacts. */
    val network: List<KnownRepeater> = emptyList(),
    val load: (String) -> String?,
    val save: (String, String?) -> Unit,
    val notify: (text: String, ok: Boolean) -> Unit,
    val password: (id: String) -> String? = { null },
    /** Opens another tool by its [CheckTool.route]. */
    val open: (String) -> Unit,
    /** Which way the device points, in degrees from north, on phones with a compass. */
    val heading: Float? = null,
    /** Plays a tone for a signal level from 0 (weak) to 1 (strong), where the app can. */
    val tone: ((Float) -> Unit)? = null,
    /** Asks the mesh analyzer who heard a message; null when none is set up. */
    val whoHeard: (suspend (contentHash: String) -> Result<List<HeardAt>>)? = null,
    /** What the mesh analyzer says about a repeater. */
    val networkView: (@Composable (keyHex: String) -> Unit)? = null,
    /** False where there's no site planner (the web and iPhone versions). */
    val planner: Boolean = false,
    val section: @Composable (title: String, subtitle: String?, content: @Composable () -> Unit) -> Unit,
)

enum class CheckTool(val route: String, val title: String, val subtitle: String, val keywords: String) {
    GUIDE("checkup", "What's wrong?", "Pick the problem and Highbridge runs the right tests", "help guided troubleshoot message didn't arrive nobody hears me"),
    RADIO("radiocheck", "Radio check", "Is your radio on the settings your area uses?", "frequency preset spreading factor settings"),
    STATION("station", "Station score", "How good your spot and antenna are, out of 100", "score doctor antenna rating"),
    NEARBY("nearby", "Who's in range", "Repeaters answer with how well they hear you", "nearby discover repeaters range"),
    PING("mcping", "Ping a repeater", "Signal there and back, to one repeater", "ping test signal"),
    TRACE("pathtrace", "Path trace", "Signal on every hop of a path, out and back", "trace route hops"),
    TEST("meshtest", "Message test", "Send a test message and see who passes it on", "repeat relay delivered flood"),
    SWEEP("sweep", "Signal sweep", "Ping every repeater around you, one by one", "ping all many range"),
    REPEATER("repeatercheck", "Repeater check", "Is a repeater healthy? Its own numbers, explained", "battery noise health neighbours admin"),
    TRAFFIC("traffic", "Live traffic", "Who's carrying packets around you, and yours", "packets busy repeaters carry"),
    FOX("foxhunt", "Find by signal", "Track down a radio by how strong it is", "fox hunt direction locate find");
}

@Composable
fun MeshCheckTool(tool: CheckTool, host: CheckHost) {
    val mc = host.mc
    if (mc == null) {
        host.section(tr("Connect a MeshCore radio first."), tr("These tests go out through your own radio, so they show what it can really reach.")) {
            if (host.planner) Text(tr("You can plan a site or look at the mesh's health without one."), fontSize = 13.sp)
        }
        return
    }
    when (tool) {
        CheckTool.GUIDE -> Guide(mc, host)
        CheckTool.RADIO -> RadioCheckTool(mc, host)
        CheckTool.STATION -> StationTool(mc, host)
        CheckTool.NEARBY -> NearbyTool(mc, host)
        CheckTool.PING -> PingTool(mc, host)
        CheckTool.TRACE -> TraceTool(mc, host)
        CheckTool.TEST -> TestTool(mc, host)
        CheckTool.SWEEP -> SweepTool(mc, host)
        CheckTool.REPEATER -> RepeaterTool(mc, host)
        CheckTool.TRAFFIC -> TrafficTool(mc, host)
        CheckTool.FOX -> FoxTool(mc, host)
    }
}

// ------------------------------------------------------------------ shared pieces

private val Good = Color(0xFF2E7D32); private val Fair = Color(0xFFB26A00); private val Poor = Color(0xFFC62828)

@Composable internal fun Note(text: String) = Text(text, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
@Composable internal fun Verdict(text: String, color: Color = MaterialTheme.colorScheme.primary) = Text(text, fontWeight = FontWeight.SemiBold, color = color)

internal fun db(v: Float?): String = if (v == null) "?" else "%.1f dB".format(v)
/** How much room a signal has above the weakest the radio can read at [sf]. */
internal fun signalColor(snr: Float?, sf: Int): Color = when { snr == null -> Color.Gray; snr - LinkBudget.snrLimitDb(sf) >= 10 -> Good; snr - LinkBudget.snrLimitDb(sf) >= 4 -> Fair; else -> Poor }

@Composable
internal fun rememberKnown(mc: MeshCoreRadio?, host: CheckHost): List<KnownRepeater> {
    val contacts = mc?.contacts?.collectAsState()?.value.orEmpty()
    return remember(contacts, host.network) { KnownRepeater.merge(contacts.values, host.network) }
}

/** "3.2 km NE", or null when either place isn't known. */
internal fun away(host: CheckHost, k: KnownRepeater?): String? {
    val me = host.here ?: return null
    val la = k?.lat ?: return null; val lo = k.lon ?: return null
    return Geo.formatDistance(Geo.distanceM(me.first, me.second, la, lo), host.metric) + " " + Geo.compassPoint(Geo.bearingDeg(me.first, me.second, la, lo))
}

/** Picks one repeater from a searchable list, nearest first. */
@Composable
internal fun RepeaterPicker(host: CheckHost, known: List<KnownRepeater>, picked: KnownRepeater?, label: String = tr("Choose a repeater"), onPick: (KnownRepeater) -> Unit) {
    var open by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { open = true }) { Text(picked?.name ?: label) }
    if (!open) return
    var q by remember { mutableStateOf("") }
    val me = host.here
    val list = remember(known, q, me) {
        known.filter { q.isBlank() || it.name.contains(q.trim(), true) || it.keyHex.startsWith(q.trim(), true) }
            .sortedBy { k -> if (me != null && k.lat != null && k.lon != null) Geo.distanceM(me.first, me.second, k.lat, k.lon) else 1e12 }.take(60)
    }
    AlertDialog(onDismissRequest = { open = false }, title = { Text(label) },
        confirmButton = { TextButton(onClick = { open = false }) { Text(tr("Cancel")) } },
        text = {
            Column {
                OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text(tr("Search by name or key")) })
                if (known.isEmpty()) Note(tr("No repeaters known yet. They're added as your radio hears their adverts."))
                androidx.compose.foundation.lazy.LazyColumn(Modifier.height(320.dp)) {
                    items(list.size, key = { list[it].keyHex }) { i ->
                        val k = list[i]
                        Column(Modifier.fillMaxWidth().clickable { onPick(k); open = false }.padding(vertical = 8.dp)) {
                            Text(k.name); Note(listOfNotNull(k.keyHex.take(8).uppercase(), away(host, k)).joinToString(" · "))
                        }
                    }
                }
            }
        })
}

/** Runs one test at a time, with a Stop button, and shows what went wrong if it fails. */
internal class Runner(private val scope: kotlinx.coroutines.CoroutineScope) {
    var job by mutableStateOf<Job?>(null); private set
    var error by mutableStateOf<String?>(null)
    val busy get() = job != null
    fun start(block: suspend () -> Unit) {
        if (busy) return
        error = null
        job = scope.launch { try { block() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { error = e.message ?: "Didn't work" } finally { job = null } }
    }
    fun stop() { job?.cancel(); job = null }
}
@Composable internal fun rememberRunner(): Runner { val s = rememberCoroutineScope(); return remember { Runner(s) } }

@Composable
internal fun RunButton(r: Runner, label: String, busyLabel: String = tr("Listening…"), enabled: Boolean = true, onClick: () -> Unit) {
    Line {
        Button(onClick = onClick, enabled = enabled && !r.busy) { Text(if (r.busy) busyLabel else label) }
        if (r.busy) OutlinedButton(onClick = { r.stop() }) { Text(tr("Stop")) }
    }
    if (r.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    r.error?.let { Text(tr(it), color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
}

// ------------------------------------------------------------------ radio check

@Composable
private fun RadioCheckTool(mc: MeshCoreRadio, host: CheckHost) {
    val me = mc.selfInfo.collectAsState().value ?: return
    var preset by remember { mutableStateOf(RadioCheck.preset(me, host.country)) }
    var menu by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var answered by remember { mutableStateOf<Int?>(null) }
    val run = rememberRunner()
    val rows = RadioCheck.rows(me, preset); val ok = RadioCheck.sameMesh(me, preset)
    host.section(tr("Radio check"), tr("Radios only hear each other when frequency, bandwidth and spreading factor all match.")) {
        Line {
            OutlinedButton(onClick = { menu = true }) { Text(tr("Compare with") + ": " + preset.name) }
            HbMenu(menu, { menu = false }, MeshCorePresets.CURRENT.map { it.name }) { preset = MeshCorePresets.CURRENT[it]; menu = false }
        }
        Verdict(if (ok) tr("Your radio matches the settings used here.") else tr("Your radio is on different settings, so it can't hear this mesh."), if (ok) Good else Poor)
        rows.forEach { r ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(tr(r.setting), Modifier.weight(1f), fontSize = 13.sp)
                Text(if (r.same) r.yours else "${r.yours} → ${r.theirs}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (r.same) Good else if (r.matters) Poor else Fair)
            }
        }
        if (rows.any { !it.same && !it.matters }) Note(tr("A different coding rate still gets through. Matching it saves a little airtime."))
        Facts(listOf(tr("Transmit power") to "${me.txPower} dBm (" + tr("most this radio can do: %d").format(me.maxTxPower) + ")"))
        if (rows.any { !it.same }) Button(onClick = { confirm = true }) { Text(tr("Use these settings")) }
        RunButton(run, tr("Ask who's in range")) { run.start { answered = null; answered = MeshProbe(mc).nearby().getOrThrow().size } }
        answered?.let { n ->
            Verdict(if (n > 0) tr("Confirmed: %d repeaters answered on these settings.").format(n) else tr("Nobody answered. That can also mean no repeater is in direct range."), if (n > 0) Good else Fair)
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text(tr("Change your radio's settings?")) },
        text = { Text(tr("Sets the %s preset: %s, %s kHz, SF%d. Your transmit power stays as it is. Only use a preset meant for where you are: others may not be legal there.")
            .format(preset.name, "%.3f MHz".format(preset.frequencyMHz), "%.2f".format(preset.bandwidthKhz).trimEnd('0').trimEnd('.'), preset.spreadingFactor)) },
        confirmButton = { TextButton(onClick = { confirm = false; run.start { mc.applyPreset(preset, me.txPower).getOrThrow(); host.notify(tr("Settings changed"), true) } }) { Text(tr("Change them")) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(tr("Cancel")) } })
}

@Composable
internal fun HbMenu(open: Boolean, onClose: () -> Unit, items: List<String>, onPick: (Int) -> Unit) {
    androidx.compose.material3.DropdownMenu(open, onClose) { items.forEachIndexed { i, t -> androidx.compose.material3.DropdownMenuItem({ Text(t) }, { onPick(i) }) } }
}

// ------------------------------------------------------------------ who's in range, station score

@Composable
private fun NearList(list: List<MeshProbe.Near>, known: List<KnownRepeater>, host: CheckHost, sf: Int) {
    list.forEach { n ->
        val k = known.firstOrNull { it.keyHex.startsWith(n.keyHex) }
        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Text(k?.name ?: (tr("Unknown") + " " + n.keyHex.take(8).uppercase()), fontWeight = FontWeight.SemiBold)
            Line(gapDp = 12) {
                Text(tr("It hears you") + " " + db(n.remoteSnr), fontSize = 13.sp, color = signalColor(n.remoteSnr, sf))
                Text(tr("You hear it") + " " + db(n.snr), fontSize = 13.sp, color = signalColor(n.snr, sf))
            }
            Note(listOfNotNull(if (n.nodeType == MC.ADV_TYPE_ROOM) tr("Room server") else null, "${n.rssi} dBm", away(host, k)).joinToString(" · "))
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun NearbyTool(mc: MeshCoreRadio, host: CheckHost) {
    val known = rememberKnown(mc, host); val run = rememberRunner()
    val list = remember { mutableStateListOf<MeshProbe.Near>() }
    var done by remember { mutableStateOf(false) }
    val sf = mc.selfInfo.collectAsState().value?.sf ?: 7
    host.section(tr("Who's in range"), tr("Asks every repeater and room server in direct range to answer. Nothing is passed on by others. They need MeshCore 1.10 or later.")) {
        RunButton(run, tr("Ask now")) { list.clear(); done = false; run.start { val r = MeshProbe(mc).nearby { list.add(it) }.getOrThrow(); list.clear(); list.addAll(r); done = true } }
        if (done && list.isEmpty()) Verdict(tr("Nobody answered."), Fair)
        if (done && list.isEmpty()) Note(tr("Try again from a window or outdoors. If others nearby get answers, run the radio check."))
        NearList(list, known, host, sf)
    }
}

@Composable
private fun StationTool(mc: MeshCoreRadio, host: CheckHost) {
    val me = mc.selfInfo.collectAsState().value ?: return
    val known = rememberKnown(mc, host); val run = rememberRunner()
    var heard by remember { mutableStateOf<List<MeshProbe.Near>?>(null) }
    host.section(tr("Station score"), tr("Asks the repeaters in range twice and scores your settings, how many answer, and the signal in both directions.")) {
        RunButton(run, tr("Score my station")) { run.start { heard = null; heard = askTwice(mc) } }
        heard?.let { h ->
            ScoreCard(StationScore.of(h, me.sf, RadioCheck.sameMesh(me, RadioCheck.preset(me, host.country))))
            if (host.planner) TextButton(onClick = { host.open("siteplan") }) { Text(tr("See what a taller antenna would add")) }
            NearList(h, known, host, me.sf)
        }
    }
}

/** Two rounds of "who's in range", since single answers get lost; keeps each repeater's better one. */
private suspend fun askTwice(mc: MeshCoreRadio): List<MeshProbe.Near> {
    val p = MeshProbe(mc)
    return (p.nearby().getOrThrow() + p.nearby().getOrThrow()).groupBy { it.keyHex }.map { (_, l) -> l.maxByOrNull { minOf(it.snr, it.remoteSnr) }!! }.sortedByDescending { minOf(it.snr, it.remoteSnr) }
}

@Composable
private fun ScoreCard(r: StationScore.Result) {
    val color = if (r.score >= 60) Good else if (r.score >= 40) Fair else Poor
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("${r.score}", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold, color = color)
        Text(tr(r.grade), style = MaterialTheme.typography.titleMedium, color = color)
    }
    Text(tr(r.advice))
    r.parts.forEach { p ->
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text(tr(p.label), fontSize = 13.sp); Text("${p.points} / ${p.of}", fontSize = 13.sp) }
            LinearProgressIndicator({ p.points.toFloat() / p.of }, Modifier.fillMaxWidth())
        }
    }
}

// ------------------------------------------------------------------ ping, trace, sweep

@Composable
private fun PingTool(mc: MeshCoreRadio, host: CheckHost) {
    val known = rememberKnown(mc, host); val run = rememberRunner()
    val sf = mc.selfInfo.collectAsState().value?.sf ?: 7
    var target by remember { mutableStateOf<KnownRepeater?>(null) }
    val results = remember { mutableStateListOf<MeshProbe.Ping?>() }
    host.section(tr("Ping a repeater"), tr("Goes straight to one repeater and back, with nothing passed on. It has to be in direct range.")) {
        RepeaterPicker(host, known, target) { target = it; results.clear() }
        away(host, target)?.let { Note(it) }
        RunButton(run, tr("Ping"), tr("Waiting…"), enabled = target != null) { run.start { results.add(0, MeshProbe(mc).ping(target!!.keyHex).getOrThrow()); while (results.size > 20) results.removeAt(results.size - 1) } }
        results.forEach { p ->
            if (p == null) Text(tr("No answer"), color = Poor, fontSize = 13.sp)
            else Line(gapDp = 12) {
                Text(tr("It hears you") + " " + db(p.there), fontSize = 13.sp, color = signalColor(p.there, sf)); Text(tr("You hear it") + " " + db(p.back), fontSize = 13.sp, color = signalColor(p.back, sf))
                Text("%.1f s".format(p.ms / 1000.0), fontSize = 13.sp)
            }
        }
        if (results.size >= 3) Note(tr("%d of %d answered").format(results.count { it != null }, results.size))
        if (results.isNotEmpty() && results.all { it == null }) Note(tr("No answer can mean it's out of direct range, down, or that the ping got lost. Try a few times before deciding."))
    }
}

@Composable
private fun TraceTool(mc: MeshCoreRadio, host: CheckHost) {
    val known = rememberKnown(mc, host); val run = rememberRunner()
    val sf = mc.selfInfo.collectAsState().value?.sf ?: 7
    var text by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<MeshProbe.PathResult?>(null) }
    var tried by remember { mutableStateOf(false) }
    val ids = MeshProbe.parsePath(text)
    host.section(tr("Path trace"), tr("Goes through the repeaters you list, in order, and back the same way. Each one reports how well it heard the stop before it.")) {
        OutlinedTextField(text, { text = it.take(200); tried = false; result = null }, Modifier.fillMaxWidth(), label = { Text(tr("Repeater ids, nearest first")) }, placeholder = { Text("a1, b2, c3") })
        Line {
            RepeaterPicker(host, known, null, tr("Add a repeater")) { k ->
                // Everything on one path has to be the same length: follow what's typed, or use 4 bytes.
                val n = ids?.firstOrNull()?.length ?: 8
                text = (ids.orEmpty() + k.keyHex.take(n)).joinToString(", "); result = null; tried = false
            }
            if (text.isNotEmpty()) TextButton(onClick = { text = ""; result = null; tried = false }) { Text(tr("Clear")) }
        }
        if (text.isNotBlank() && ids == null) Text(tr("Use 2, 4 or 8 hex digits per repeater, all the same length."), color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
        ids?.let { Note(it.joinToString(" → ") { i -> KnownRepeater.label(known, i) }) }
        RunButton(run, tr("Trace"), tr("Waiting…"), enabled = ids != null) { run.start { result = null; result = MeshProbe(mc).tracePath(ids!!).getOrThrow(); tried = true } }
        if (tried && result == null) {
            Verdict(tr("It didn't come back."), Poor); Note(tr("One link on the way didn't work. Shorten the path from the far end until it answers: the first one you removed is where it stops."))
        }
        result?.let { r ->
            var from = tr("You")
            @Composable fun hop(to: String, snr: Float?) { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("$from → $to", Modifier.weight(1f), fontSize = 13.sp); Text(db(snr), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = signalColor(snr, sf)) }; from = to }
            Text(tr("Way out"), fontWeight = FontWeight.SemiBold); r.out.forEach { hop(KnownRepeater.label(known, it.id), it.snr) }
            Text(tr("Way back"), fontWeight = FontWeight.SemiBold); r.back.forEach { hop(KnownRepeater.label(known, it.id), it.snr) }; hop(tr("You"), r.home)
            val weakest = (r.out + r.back).mapNotNull { it.snr }.plus(r.home).minOrNull()
            Note(tr("Weakest hop: %s. Took %s.").format(db(weakest), "%.1f s".format(r.ms / 1000.0)))
        }
    }
}

@Composable
private fun SweepTool(mc: MeshCoreRadio, host: CheckHost) {
    val known = rememberKnown(mc, host); val run = rememberRunner()
    val sf = mc.selfInfo.collectAsState().value?.sf ?: 7
    var reach by remember { mutableIntStateOf(1) }; var tries by remember { mutableIntStateOf(1) }
    var done by remember { mutableIntStateOf(0) }
    val results = remember { mutableStateListOf<Pair<KnownRepeater, MeshProbe.Ping?>>() }
    val me = host.here
    // Round numbers in whichever unit the app shows.
    val unit = if (host.metric) 1000.0 else 1609.344; val reaches = if (host.metric) listOf(5, 15, 30, 80) else listOf(3, 10, 20, 50); val radiusM = reaches[reach] * unit
    val near = remember(known, radiusM, me) { if (me == null) emptyList() else known.filter { it.lat != null && it.lon != null && Geo.distanceM(me.first, me.second, it.lat, it.lon) <= radiusM }
        .sortedBy { Geo.distanceM(me.first, me.second, it.lat!!, it.lon!!) }.take(80) }
    host.section(tr("Signal sweep"), tr("Pings each repeater around you in turn. They take turns so the channel stays free for others.")) {
        if (me == null) { Text(tr("This needs your location."), color = Fair); return@section }
        Line(gapDp = 6) { reaches.forEachIndexed { i, v -> FilterChip(reach == i, { if (!run.busy) reach = i }, { Text("$v " + if (host.metric) "km" else "mi") }) } }
        Line(gapDp = 6) { listOf(1, 2, 3).forEach { v -> FilterChip(tries == v, { if (!run.busy) tries = v }, { Text(if (v == 1) tr("1 try") else tr("%d tries").format(v)) }) } }
        // Up to two ids of 5 seconds each when nobody answers, plus the rest between.
        Note(tr("%d repeaters, up to about %d min").format(near.size, (near.size * tries * 12 + 59) / 60))
        RunButton(run, tr("Start"), "$done / ${near.size}", enabled = near.isNotEmpty()) {
            results.clear(); done = 0
            val list = near
            run.start { MeshProbe(mc).sweep(list.map { it.keyHex }, tries) { k, p -> done++; results.add(list.first { it.keyHex == k } to p) } }
        }
        if (results.isNotEmpty()) Verdict(tr("%d of %d answered").format(results.count { it.second != null }, results.size))
        results.sortedByDescending { it.second?.back ?: -99f }.forEach { (k, p) ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f)) { Text(k.name, fontSize = 13.sp); Note(away(host, k).orEmpty()) }
                Text(if (p == null) tr("No answer") else "↑ ${db(p.there)}  ↓ ${db(p.back)}", fontSize = 13.sp, color = if (p == null) Color.Gray else signalColor(p.back, sf))
            }
        }
        if (results.any { it.second != null }) Note(tr("↑ how it hears you, ↓ how you hear it"))
    }
}

// ------------------------------------------------------------------ message test

private class TestOutcome(val copies: List<MeshProbe.Copy>, val heard: List<HeardAt>?, val heardError: String?)

/** Sends the message, listens, then asks the analyzer (if there is one) a few times, since stations report with a delay. */
private suspend fun runTest(mc: MeshCoreRadio, host: CheckHost, channel: Int, text: String, onCopy: (MeshProbe.Copy) -> Unit, onAsking: () -> Unit): TestOutcome {
    val r = MeshProbe(mc).meshTest(channel, text, onCopy).getOrThrow()
    val ask = host.whoHeard; val id = r.contentHash
    if (ask == null || id == null) return TestOutcome(r.copies, null, null)
    onAsking()
    var last: Result<List<HeardAt>> = Result.success(emptyList())
    for (i in 0 until 4) { last = ask(id); if (last.getOrNull()?.isNotEmpty() == true) break; delay(4_000) }
    return TestOutcome(r.copies, last.getOrNull(), last.exceptionOrNull()?.message)
}

@Composable
private fun ChannelPick(mc: MeshCoreRadio, picked: Int?, onPick: (Int) -> Unit) {
    val channels by mc.channels.collectAsState()
    var open by remember { mutableStateOf(false) }
    LaunchedEffect(channels) { if (picked == null) channels.firstOrNull { it.name.removePrefix("#").equals("test", true) }?.let { onPick(it.index) } }
    Line {
        OutlinedButton(onClick = { open = true }) { Text(tr("Channel") + ": " + (channels.firstOrNull { it.index == picked }?.name ?: tr("choose one"))) }
        HbMenu(open, { open = false }, channels.map { it.name }) { onPick(channels[it].index); open = false }
    }
    Note(tr("Everyone on that channel sees the test message. A #test channel is the polite place for it."))
}

private fun testText() = "Mesh test " + (1..4).map { "23456789ABCDEFGHJKLMNPQRSTUVWXYZ".random() }.joinToString("")

@Composable
private fun TestOutcomeView(o: TestOutcome, known: List<KnownRepeater>, host: CheckHost, sf: Int, settingsOk: Boolean) {
    val repeaters = o.copies.mapNotNull { it.path.lastOrNull() }.toSet().size
    Verdict(tr(MeshTestVerdict.of(repeaters, settingsOk, o.heard?.size)), if (repeaters > 0 || (o.heard?.size ?: 0) > 0) Good else Poor)
    o.copies.forEach { c ->
        Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
            Text((listOf(tr("You")) + c.path.map { KnownRepeater.label(known, it) }).joinToString(" → "), fontSize = 13.sp)
            Text("SNR ${db(c.snr)} · ${c.rssi} dBm", fontSize = 12.sp, color = signalColor(c.snr, sf))
        }
    }
    o.heard?.takeIf { it.isNotEmpty() }?.let { l ->
        Text(tr("Listening stations that heard it"), fontWeight = FontWeight.SemiBold)
        l.mapNotNull { it.distanceM }.maxOrNull()?.let { Note(tr("Farthest: %s").format(Geo.formatDistance(it, host.metric))) }
        l.forEach { h -> Text(listOfNotNull(h.station, if (h.hops == 1) tr("1 hop") else tr("%d hops").format(h.hops), h.snr?.let { "%.1f dB".format(it) }, h.distanceM?.let { Geo.formatDistance(it, host.metric) }).joinToString(" · "), fontSize = 13.sp) }
    }
    o.heardError?.let { Note(tr("The mesh analyzer couldn't be asked: %s").format(tr(it))) }
}

@Composable
private fun TestTool(mc: MeshCoreRadio, host: CheckHost) {
    val me = mc.selfInfo.collectAsState().value ?: return
    val known = rememberKnown(mc, host); val run = rememberRunner()
    var channel by remember { mutableStateOf<Int?>(null) }
    val live = remember { mutableStateListOf<MeshProbe.Copy>() }
    var asking by remember { mutableStateOf(false) }
    var out by remember { mutableStateOf<TestOutcome?>(null) }
    host.section(tr("Message test"), tr("Sends one short message and listens for 15 seconds to every repeater that passes it on, with the route each copy took.")) {
        ChannelPick(mc, channel) { channel = it }
        RunButton(run, tr("Send the test"), if (asking) tr("Asking who heard it…") else tr("Listening…"), enabled = channel != null) {
            live.clear(); out = null; asking = false
            run.start { out = runTest(mc, host, channel!!, testText(), { live.add(it) }, { asking = true }) }
        }
        val o = out
        if (o == null) live.forEach { c -> Text((listOf(tr("You")) + c.path.map { KnownRepeater.label(known, it) }).joinToString(" → "), fontSize = 13.sp) }
        else TestOutcomeView(o, known, host, me.sf, RadioCheck.sameMesh(me, RadioCheck.preset(me, host.country)))
        if (host.whoHeard == null && host.planner) TextButton(onClick = { host.open("meshhealth") }) { Text(tr("Set up a mesh analyzer to see how far it got")) }
    }
}

// ------------------------------------------------------------------ guided checks

/** Checks you ran, newest first, as "time|question|answer" lines. */
object CheckLog {
    const val KEY = "checks"
    data class Entry(val timeMs: Long, val question: String, val answer: String)
    fun decode(s: String?): List<Entry> = s.orEmpty().lineSequence().mapNotNull { l ->
        val p = l.split('|', limit = 3); if (p.size < 3) null else Entry(p[0].toLongOrNull() ?: return@mapNotNull null, p[1], p[2]) }.toList()
    fun add(s: String?, e: Entry): String = (listOf(e) + decode(s)).take(30).joinToString("\n") { "${it.timeMs}|${it.question.clean()}|${it.answer.clean()}" }
    private fun String.clean() = replace('|', '/').replace('\n', ' ')
}

private val QUESTIONS = listOf("Why didn't my message get through?", "Nobody hears me", "Is anybody around?", "Is a repeater down, or is it me?", "Is my repeater working?", "Where should my repeater go?")

@Composable
private fun Guide(mc: MeshCoreRadio, host: CheckHost) {
    var q by remember { mutableStateOf<Int?>(null) }
    var log by remember { mutableStateOf(CheckLog.decode(host.load(CheckLog.KEY))) }
    fun keep(question: Int, answer: String) {
        val s = CheckLog.add(host.load(CheckLog.KEY), CheckLog.Entry(System.currentTimeMillis(), QUESTIONS[question], answer)); host.save(CheckLog.KEY, s); log = CheckLog.decode(s)
    }
    host.section(tr("What's wrong?"), tr("Highbridge runs the tests that fit and tells you what they mean.")) {
        QUESTIONS.forEachIndexed { i, t ->
            if (i == 5 && !host.planner) return@forEachIndexed
            OutlinedButton(onClick = { when (i) { 4 -> host.open(CheckTool.REPEATER.route); 5 -> host.open("siteplan"); else -> q = i } }, Modifier.fillMaxWidth()) { Text(tr(t)) }
        }
    }
    when (q) {
        0 -> androidx.compose.runtime.key(0) { GuideMessage(mc, host) { keep(0, it) } }
        1 -> androidx.compose.runtime.key(1) { GuideHeard(mc, host) { keep(1, it) } }
        2 -> NearbyTool(mc, host)
        3 -> androidx.compose.runtime.key(3) { GuideDown(mc, host) { keep(3, it) } }
    }
    if (log.isNotEmpty()) host.section(tr("Earlier checks"), null) {
        log.take(8).forEach { e -> Column { Text(tr(e.question), fontWeight = FontWeight.SemiBold, fontSize = 13.sp); Note(ageText(e.timeMs) + " · " + tr(e.answer)) } }
        TextButton(onClick = { host.save(CheckLog.KEY, null); log = emptyList() }) { Text(tr("Clear")) }
    }
}

internal fun ageText(ms: Long, now: Long = System.currentTimeMillis()): String {
    val m = (now - ms) / 60_000
    return when { ms <= 0 -> tr("never"); m < 1 -> tr("just now"); m < 60 -> tr("%d min ago").format(m); m < 48 * 60 -> tr("%d h ago").format(m / 60); else -> tr("%d days ago").format(m / 1440) }
}

@Composable
private fun GuideMessage(mc: MeshCoreRadio, host: CheckHost, keep: (String) -> Unit) {
    val me = mc.selfInfo.collectAsState().value ?: return
    val known = rememberKnown(mc, host); val run = rememberRunner()
    var channel by remember { mutableStateOf<Int?>(null) }; var out by remember { mutableStateOf<TestOutcome?>(null) }
    val ok = RadioCheck.sameMesh(me, RadioCheck.preset(me, host.country))
    host.section(tr(QUESTIONS[0]), tr("Checks your settings, then sends a test message and follows it.")) {
        Verdict(if (ok) "✓ " + tr("Your radio matches the settings used here.") else tr("Your radio is on different settings, so it can't hear this mesh."), if (ok) Good else Poor)
        if (!ok) Button(onClick = { host.open(CheckTool.RADIO.route) }) { Text(tr("Open the radio check")) }
        ChannelPick(mc, channel) { channel = it }
        RunButton(run, tr("Send the test"), enabled = channel != null) {
            out = null; run.start { val o = runTest(mc, host, channel!!, testText(), {}, {}); out = o
                keep(MeshTestVerdict.of(o.copies.mapNotNull { it.path.lastOrNull() }.toSet().size, ok, o.heard?.size)) }
        }
        out?.let { o ->
            TestOutcomeView(o, known, host, me.sf, ok)
            Text(tr("Still stuck with one person?"), fontWeight = FontWeight.SemiBold)
            Note(tr("Reset the path on their page so the next message finds a new way, and ask them to run this check too."))
            if (o.copies.isEmpty()) TextButton(onClick = { host.open(CheckTool.STATION.route) }) { Text(tr("Score my station")) }
        }
    }
}

@Composable
private fun GuideHeard(mc: MeshCoreRadio, host: CheckHost, keep: (String) -> Unit) {
    val me = mc.selfInfo.collectAsState().value ?: return
    val known = rememberKnown(mc, host); val run = rememberRunner()
    var heard by remember { mutableStateOf<List<MeshProbe.Near>?>(null) }
    val ok = RadioCheck.sameMesh(me, RadioCheck.preset(me, host.country))
    host.section(tr(QUESTIONS[1]), tr("Checks your settings and scores your station from real answers.")) {
        Verdict(if (ok) "✓ " + tr("Your radio matches the settings used here.") else tr("Your radio is on different settings, so it can't hear this mesh."), if (ok) Good else Poor)
        if (!ok) Button(onClick = { host.open(CheckTool.RADIO.route) }) { Text(tr("Open the radio check")) }
        RunButton(run, tr("Score my station")) { heard = null; run.start { val h = askTwice(mc); heard = h; keep(StationScore.of(h, me.sf, ok).advice) } }
        heard?.let { h -> ScoreCard(StationScore.of(h, me.sf, ok)); NearList(h, known, host, me.sf) }
        if (heard != null && host.planner) Button(onClick = { host.open("siteplan") }) { Text(tr("See what a taller antenna would add")) }
    }
}

@Composable
private fun GuideDown(mc: MeshCoreRadio, host: CheckHost, keep: (String) -> Unit) {
    val known = rememberKnown(mc, host); val run = rememberRunner()
    var target by remember { mutableStateOf<KnownRepeater?>(null) }; var answer by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    host.section(tr(QUESTIONS[3]), tr("Pings it three times, then checks whether anything else still answers you.")) {
        RepeaterPicker(host, known, target) { target = it; answer = null }
        target?.let { t -> host.networkView?.invoke(t.keyHex) }
        RunButton(run, tr("Check"), enabled = target != null) {
            answer = null
            run.start {
                val p = MeshProbe(mc); var hit: MeshProbe.Ping? = null
                for (i in 0 until 3) { hit = p.ping(target!!.keyHex).getOrThrow(); if (hit != null) break; delay(1_500) }
                val others = if (hit != null) 1 else p.nearby().getOrThrow().count { !target!!.keyHex.startsWith(it.keyHex) }
                val a = when {
                    hit != null -> "It's up: it answered you directly."
                    others > 0 -> "Other repeaters answer you, so your radio is fine. This one is down or out of your direct range."
                    else -> "Nothing answers you, so the problem is probably on your side, or no repeater is in range here."
                }
                answer = a to (hit != null); keep(a)
            }
        }
        answer?.let { (a, up) -> Verdict(tr(a), if (up) Good else Fair) }
    }
}

// ------------------------------------------------------------------ repeater check

@Composable
private fun RepeaterTool(mc: MeshCoreRadio, host: CheckHost) {
    val known = rememberKnown(mc, host); val run = rememberRunner()
    val me = mc.selfInfo.collectAsState().value
    var target by remember { mutableStateOf<KnownRepeater?>(null) }
    host.section(tr("Repeater check"), tr("Only reads: nothing on the repeater is changed.")) { RepeaterPicker(host, known, target) { target = it } }
    val t = target ?: return
    val id = t.keyHex.take(12)
    host.networkView?.let { v -> host.section(tr("What the mesh sees"), null) { v(t.keyHex) } }
    androidx.compose.runtime.key(t.keyHex) {
        var pw by remember { mutableStateOf(host.password(id).orEmpty()) }
        var status by remember { mutableStateOf<MC.RepeaterStatus?>(null) }
        var admin by remember { mutableStateOf(false) }
        var tips by remember { mutableStateOf<List<String>?>(null) }
        var neighbours by remember { mutableStateOf<List<MC.Neighbour>?>(null) }
        var change by remember { mutableStateOf<Pair<Set<String>, Set<String>>?>(null) }
        var step by remember { mutableStateOf("") }
        var rounds by remember { mutableIntStateOf(0) }
        host.section(tr("What it says itself"), tr("A guest login is enough for its health. With the admin password it also checks its neighbours and settings.")) {
            if (mc.contact(id) == null) { Text(tr("Add it to your radio's contacts first (Discover), so it can be logged in to."), color = Fair); return@section }
            OutlinedTextField(pw, { pw = it.take(15) }, Modifier.widthIn(max = 360.dp).fillMaxWidth(), singleLine = true, label = { Text(tr("Password (blank for guest)")) }, visualTransformation = PasswordVisualTransformation())
            RunButton(run, tr("Check it"), step.ifEmpty { tr("Waiting…") }) {
                status = null; tips = null; neighbours = null; change = null; admin = false
                run.start {
                    step = tr("Logging in…")
                    // The admin note comes with the login's text answer.
                    val ok = coroutineScope {
                        val who = async(start = CoroutineStart.UNDISPATCHED) { withTimeoutOrNull(25_000) { mc.events.first { it is RadioEvent.AdminReply && id.startsWith(it.fromId) && it.text.startsWith("Log") } as RadioEvent.AdminReply } }
                        mc.login(id, pw).onFailure { who.cancel() }.getOrThrow()
                        who.await()
                    } ?: error("No answer to the login. It may be out of reach right now.")
                    if (!ok.text.startsWith("Logged in")) error("It refused that password.")
                    admin = ok.text.contains("admin")
                    step = tr("Reading its health…")
                    status = coroutineScope {
                        val s = async(start = CoroutineStart.UNDISPATCHED) { withTimeoutOrNull(25_000) { mc.repeaterStatus.first { id.startsWith(it.first) }.second } }
                        mc.requestStatus(id).onFailure { s.cancel() }.getOrThrow(); s.await()
                    } ?: error("It let you in but didn't send its status. Try again.")
                    rounds++
                    if (!admin) return@start
                    step = tr("Reading its neighbours…")
                    mc.neighbours(id).getOrNull()?.let { l ->
                        neighbours = l.sortedByDescending { it.snr }
                        val now = l.map { it.prefixHex.take(8) }.toSet(); val key = "nb:$id"
                        host.load(key)?.split(',')?.filter { it.isNotEmpty() }?.toSet()?.let { before -> change = RepeaterHealth.neighbourChange(before, now) }
                        host.save(key, now.joinToString(","))
                    }
                    step = tr("Reading its settings…")
                    val got = HashMap<String, String>()
                    RepeaterHealth.SETTINGS.forEach { k -> runCatching { mc.remoteGet(id, k) }.getOrNull()?.let { got[k] = it } }
                    if (got.isNotEmpty()) tips = RepeaterHealth.suggestions(got, me)
                }
            }
        }
        status?.let { s ->
            val facts = RepeaterHealth.facts(s); val v = RepeaterHealth.verdict(facts)
            fun color(l: RepeaterHealth.Level) = when (l) { RepeaterHealth.Level.GOOD -> Good; RepeaterHealth.Level.WATCH -> Fair; else -> Poor }
            host.section(tr(v), null) {
                facts.forEach { f ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(Modifier.weight(1f)) { Text(tr(f.label), fontSize = 13.sp); Text(tr(f.meaning), fontSize = 12.sp, color = color(f.level)) }
                        Text(f.value, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    }
                }
                mc.history?.let { NodeHistoryCharts(it, mc.contact(id)?.prefixHex ?: id, rounds, host.notify) }
            }
        }
        neighbours?.let { l ->
            host.section(tr("Repeaters it hears"), tr("%d in direct range of it").format(l.size)) {
                change?.let { (new, gone) ->
                    if (new.isNotEmpty()) Text(tr("New since last time") + ": " + new.joinToString { KnownRepeater.label(known, it) }, color = Good, fontSize = 13.sp)
                    if (gone.isNotEmpty()) Text(tr("Gone since last time") + ": " + gone.joinToString { KnownRepeater.label(known, it) }, color = Poor, fontSize = 13.sp)
                }
                l.forEach { n -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(KnownRepeater.label(known, n.prefixHex), Modifier.weight(1f), fontSize = 13.sp)
                    Text(db(n.snr) + " · " + ageText(System.currentTimeMillis() - n.secondsAgo * 1000), fontSize = 13.sp, color = signalColor(n.snr, me?.sf ?: 7)) } }
            }
        }
        tips?.let { l -> host.section(tr("Settings"), null) { if (l.isEmpty()) Verdict(tr("Nothing stands out."), Good) else l.forEach { Text("• " + tr(it), fontSize = 13.sp) } } }
    }
}

// ------------------------------------------------------------------ live traffic

@Composable
private fun TrafficTool(mc: MeshCoreRadio, host: CheckHost) {
    val known = rememberKnown(mc, host)
    val me = mc.selfInfo.collectAsState().value
    var on by remember { mutableStateOf(true) }; var round by remember { mutableIntStateOf(0) }
    val stats = remember(mc, round) { TrafficStats(me?.let { LoRaAirtime.Params(it.sf, it.bwHz.toDouble(), it.cr, preambleSymbols = 8) }) }
    var snap by remember(stats) { mutableStateOf(stats.snapshot(System.currentTimeMillis())) }
    LaunchedEffect(stats, on) {
        if (!on) return@LaunchedEffect
        launch { mc.events.collect { e -> when (e) { is RadioEvent.RxLog -> stats.add(e); is RadioEvent.Repeat -> stats.addMine(e); else -> {} } } }
        while (true) { snap = stats.snapshot(System.currentTimeMillis()); delay(1_000) }
    }
    host.section(tr("Live traffic"), tr("Every packet your radio hears while this is open. Messages stay encrypted; only the radio details show.")) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Switch(on, { on = it }); Text(tr("Listening")); TextButton(onClick = { round++ }) { Text(tr("Start over")) } }
        Facts(listOfNotNull(tr("Packets") to "${snap.packets}", snap.busyPct?.let { tr("Channel in use") to "%.1f%%".format(it) }, tr("Straight from the sender, or on a set path") to "${snap.direct}"))
        if (snap.packets == 0) Note(tr("Nothing yet. A quiet mesh can go minutes without a packet."))
        snap.types.forEach { (t, n) -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text(tr(MC.payloadTypeName(t)), fontSize = 13.sp); Text("$n", fontSize = 13.sp) } }
    }
    if (snap.repeaters.isNotEmpty()) host.section(tr("Repeaters carrying traffic"), tr("Packets you heard from each, and how many of your own channel messages it passed on.")) {
        val max = snap.repeaters.maxOf { it.packets }.coerceAtLeast(1)
        snap.repeaters.take(25).forEach { r -> Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text(KnownRepeater.label(known, r.id), Modifier.weight(1f), fontSize = 13.sp)
                Text("${r.packets}" + (if (r.mine > 0) " · " + tr("yours: %d").format(r.mine) else "") + " · " + db(r.bestSnr), fontSize = 13.sp) }
            LinearProgressIndicator({ r.packets.toFloat() / max }, Modifier.fillMaxWidth())
        } }
    }
    if (snap.recent.isNotEmpty()) host.section(tr("Latest packets"), null) {
        snap.recent.take(20).forEach { p -> Column {
            Text(tr(MC.payloadTypeName(p.payloadType)) + " · " + db(p.snr) + " · ${p.bytes} B", fontSize = 13.sp)
            if (p.path.isNotEmpty()) Note(p.path.joinToString(" → ") { KnownRepeater.label(known, it) })
        } }
    }
}

// ------------------------------------------------------------------ find by signal

@Composable
private fun FoxTool(mc: MeshCoreRadio, host: CheckHost) {
    val known = rememberKnown(mc, host)
    var target by remember { mutableStateOf<KnownRepeater?>(null) }
    var on by remember { mutableStateOf(false) }; var sound by remember { mutableStateOf(false) }
    val fox = remember { FoxHunt() }; var tick by remember { mutableIntStateOf(0) }
    var turnFrom by remember { mutableStateOf<Long?>(null) }
    val now by rememberUpdatedState(host); val loud by rememberUpdatedState(sound)
    fun took(snr: Float, rssi: Int?) {
        fox.add(FoxHunt.Reading(System.currentTimeMillis(), snr, rssi, now.here?.first, now.here?.second, now.heading)); tick++
        if (loud) now.tone?.invoke((((rssi?.toFloat() ?: (snr * 2 - 95)) + 120) / 80).coerceIn(0f, 1f))
    }
    LaunchedEffect(on, target) {
        val t = target; if (!on || t == null) return@LaunchedEffect
        // Pings it, and also counts anything it passes on in between. Signal strength comes with those; a ping's answer has SNR only.
        launch { mc.events.collect { e -> if (e is RadioEvent.RxLog && e.routeType <= 1 && e.lastHop?.let { t.keyHex.startsWith(it) && KnownRepeater.byId(known, it) != null } == true) took(e.snr, null) } }
        val p = MeshProbe(mc)
        while (true) { val r = p.ping(t.keyHex).getOrNull(); if (r == null) { fox.miss(); tick++ } else took(r.back, null); delay(4_000) }
    }
    host.section(tr("Find by signal"), tr("For a radio whose place you don't know. Walk or drive, and follow the signal as it gets stronger. It has to be a repeater or room server.")) {
        RepeaterPicker(host, known, target) { target = it; fox.clear(); tick++; turnFrom = null }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Switch(on, { on = it }, enabled = target != null); Text(tr("Ping it every few seconds"))
        }
        if (host.tone != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Switch(sound, { sound = it }); Text(tr("Beep: higher means stronger")) }
        if (tick >= 0) fox.current()?.let { c ->
            Text("%.1f dB".format(c), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
            Verdict(when (fox.trend()) { 1 -> tr("Warmer: getting stronger"); -1 -> tr("Colder: getting weaker"); else -> tr("About the same") }, when (fox.trend()) { 1 -> Good; -1 -> Poor; else -> MaterialTheme.colorScheme.onSurfaceVariant })
            fox.best()?.let { b ->
                val d = if (b.lat != null && b.lon != null && host.here != null) Geo.formatDistance(Geo.distanceM(host.here.first, host.here.second, b.lat, b.lon), host.metric) + " " + Geo.compassPoint(Geo.bearingDeg(host.here.first, host.here.second, b.lat, b.lon)) else null
                Note(tr("Strongest so far: %s").format(db(b.snr)) + (d?.let { ", $it " + tr("from here") } ?: "") + " · " + ageText(b.timeMs))
            }
            HistoryChart(tr("Signal"), fox.readings.takeLast(120).map { it.timeMs to it.snr.toDouble() }, "dB", 1)
        }
        if (fox.missed >= 3) Text(tr("%d pings in a row without an answer").format(fox.missed), color = Poor, fontSize = 13.sp)
        Note(tr("Close to the radio the number stops climbing at about 12 dB. Put your body between it and your radio to weaken the signal, then go on."))
    }
    if (host.heading != null && target != null) host.section(tr("Which way?"), tr("Hold a directional antenna, or the radio against your chest, and turn slowly all the way round: about 5 seconds for each direction.")) {
        Button(onClick = { turnFrom = System.currentTimeMillis(); on = true; tick++ }) { Text(if (turnFrom == null) tr("Start turning") else tr("Turn again")) }
        turnFrom?.let { from ->
            if (tick >= 0) Rose(fox.rose(from), host.heading)
            fox.bearing(from)?.let { b -> Verdict(tr("Strongest toward %s (%d°)").format(Geo.compassPoint(b.toDouble()), b), Good) } ?: Note(tr("Keep turning: it needs readings from at least half the directions, and one that stands out."))
        }
    }
}

/** Signal by direction, north up, with a line for where the phone points. */
@Composable
private fun Rose(levels: List<Float>, heading: Float) {
    val ink = MaterialTheme.colorScheme.outline; val fill = MaterialTheme.colorScheme.primary; val me = MaterialTheme.colorScheme.tertiary
    val known = levels.filter { !it.isNaN() }; val lo = known.minOrNull() ?: 0f; val hi = known.maxOrNull() ?: 1f
    Canvas(Modifier.width(220.dp).height(220.dp)) {
        val c = Offset(size.width / 2, size.height / 2); val r = size.minDimension / 2 - 4
        drawCircle(ink, r, c, style = Stroke(1.5f)); drawCircle(ink, r / 2, c, style = Stroke(1f))
        levels.forEachIndexed { i, v -> if (!v.isNaN()) { val k = if (hi - lo < 0.5f) 1f else 0.25f + 0.75f * (v - lo) / (hi - lo)
            drawArc(fill.copy(alpha = 0.35f + 0.5f * k), i * 30f - 105f, 30f, true, Offset(c.x - r * k, c.y - r * k), androidx.compose.ui.geometry.Size(2 * r * k, 2 * r * k)) } }
        val a = (heading - 90) / 180 * kotlin.math.PI.toFloat(); drawLine(me, c, Offset(c.x + cos(a) * r, c.y + sin(a) * r), 4f)
        drawLine(ink, Offset(c.x, c.y - r), Offset(c.x, c.y - r + 14), 4f)
    }
}
