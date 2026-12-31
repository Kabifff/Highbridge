// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.highbridge.app.kit.BatteryTrend
import org.highbridge.app.kit.ChecklistRun
import org.highbridge.app.kit.Checklist
import org.highbridge.app.kit.Checklists
import org.highbridge.app.kit.FieldReport
import org.highbridge.app.kit.MapFiles
import org.highbridge.app.kit.NameLookalike
import org.highbridge.app.kit.NetworkScan
import org.highbridge.app.kit.NodeNote
import org.highbridge.app.kit.NodeNotes
import org.highbridge.app.kit.PrefixCensus
import org.highbridge.app.kit.RadioIdentity
import org.highbridge.app.kit.ReadAloud
import org.highbridge.app.kit.SafetyText
import org.highbridge.app.kit.Sarneg
import org.highbridge.app.kit.TripKeeper
import org.highbridge.core.protocol.MeshCorePresets
import org.highbridge.core.protocol.MeshRadio
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.protocol.meshcore.MC
import org.highbridge.protocol.meshcore.MeshCoreRadio
import org.highbridge.protocol.meshtastic.MeshtasticRadio
import java.time.LocalDate
import kotlin.math.abs

// Field kit: trips, reports, code words, checklists and node upkeep, shared by the Android, Windows and Mac apps. Each app
// supplies a KitHost (its radios, nodes, storage, files and card style) and a menu entry per tool.

/** A node as the tools need it. [key] is "PROTOCOL:id". */
class KitNode(val key: String, val name: String, val favorite: Boolean, val lat: Double?, val lon: Double?) {
    val network get() = key.substringBefore(':')
}

class KitHost(
    val radios: Map<ProtocolType, MeshRadio>, val nodes: List<KitNode>, val here: Pair<Double, Double>?, val battery: Int?, val trip: TripKeeper,
    val load: (String) -> String?, val save: (String, String?) -> Unit, val notify: (text: String, ok: Boolean) -> Unit,
    /** Sends to a chat; returns what went wrong, or null. */
    val send: suspend (conv: String, text: String) -> String?,
    val copy: (String) -> Unit,
    /** Lets the person keep a text file; the app says how it went. */
    val saveFile: (name: String, mime: String, text: String) -> Unit,
    /** Lets the person pick a text file. */
    val openFile: (onText: (String) -> Unit) -> Unit,
    val places: List<MapFiles.Place>, val addPlaces: suspend (List<MapFiles.Place>) -> Unit,
    /** A node's battery voltage over time. */
    val batteryHistory: suspend (key: String) -> List<Pair<Long, Double>>,
    val speak: (String) -> Unit,
    val section: @Composable (title: String, subtitle: String?, content: @Composable () -> Unit) -> Unit,
) {
    val meshCore get() = radios[ProtocolType.MESHCORE] as? MeshCoreRadio
    val meshtastic get() = radios[ProtocolType.MESHTASTIC] as? MeshtasticRadio
}

enum class KitGroup { SAFETY, MAPS, SIGNAL, NETWORK }
enum class KitTool(val route: String, val group: KitGroup, val title: String, val subtitle: String, val keywords: String) {
    TRIP("trip", KitGroup.SAFETY, "Trip plan and SOS", "Check in with the people who matter, see who's overdue, and repeat an SOS until someone answers", "welfare contacts reminder overdue emergency are you ok"),
    REPORT("fieldreport", KitGroup.SAFETY, "Field reports", "SALUTE, 9-line and hazard reports, split to fit the radio", "salute 9line medevac hazard form"),
    CODE("codewords", KitGroup.SAFETY, "Code words", "Hide numbers from casual listeners with a shared ten-letter word", "sarneg code grid numbers"),
    CHECKLIST("checklists", KitGroup.SAFETY, "Checklists", "Tick off what matters, with a record of when", "list pack before trip repeater install"),
    ALOUD("readaloud", KitGroup.SAFETY, "Read aloud", "Hear SOS, check-ins or messages while your hands are busy", "speak voice tts driving"),
    FILES("mapfiles", KitGroup.MAPS, "Map files", "Bring in and save places as KML, GeoJSON or GPX", "import export google earth caltopo gaia"),
    SCAN("netscan", KitGroup.SIGNAL, "Network scan", "Find other MeshCore networks near you by listening on each setting", "search preset frequency listen find mesh"),
    NOTES("nodenotes", KitGroup.NETWORK, "Node notes", "Your own notes and tags on nodes", "journal tag remember"),
    NAMES("namecheck", KitGroup.NETWORK, "Name and ID check", "Names that copy a favorite's, and repeaters that share an ID", "lookalike impersonate prefix collision clash"),
    BATTERY("batterywatch", KitGroup.NETWORK, "Battery watch", "Which nodes will run out first", "voltage trend solar low days left"),
    CARRY("carryover", KitGroup.NETWORK, "Carry over name and location", "Keep a radio's name and place when you switch firmware or radios", "convert meshtastic meshcore migrate move"),
}

@Composable
fun KitScreen(tool: KitTool, h: KitHost) = when (tool) {
    KitTool.TRIP -> Trip(h)
    KitTool.REPORT -> Reports(h)
    KitTool.CODE -> CodeWords(h)
    KitTool.CHECKLIST -> ChecklistTool(h)
    KitTool.ALOUD -> Aloud(h)
    KitTool.FILES -> Files(h)
    KitTool.SCAN -> Scan(h)
    KitTool.NOTES -> Notes(h)
    KitTool.NAMES -> NameCheck(h)
    KitTool.BATTERY -> BatteryWatch(h)
    KitTool.CARRY -> CarryOver(h)
}

// ------------------------------------------------------------------ shared pieces

private fun whenIs(ms: Long) = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date(ms))
private fun place(p: Pair<Double, Double>) = "%.5f,%.5f".format(java.util.Locale.US, p.first, p.second)

@Composable
private fun Field(value: String, label: String, hint: String = "", lines: Int = 1, onChange: (String) -> Unit) =
    OutlinedTextField(value, onChange, Modifier.fillMaxWidth(), singleLine = lines == 1, minLines = lines, label = { Text(label) }, placeholder = { if (hint.isNotEmpty()) Text(hint) })

@Composable
private fun Toggle(label: String, on: Boolean, change: (Boolean) -> Unit) =
    Row(verticalAlignment = Alignment.CenterVertically) { Text(label, Modifier.weight(1f)); Switch(on, change) }

@Composable
private fun Sure(title: String, text: String, yes: String, onNo: () -> Unit, onYes: () -> Unit) =
    AlertDialog(onDismissRequest = onNo, title = { Text(title) }, text = { Text(text) }, confirmButton = { Button(onClick = { onNo(); onYes() }) { Text(yes) } },
        dismissButton = { TextButton(onClick = onNo) { Text(tr("Cancel")) } })

/** Picks a node from a searchable list, favorites first. */
@Composable
private fun NodePicker(label: String, nodes: List<KitNode>, enabled: Boolean = true, onPick: (KitNode) -> Unit) {
    var open by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { open = true }, enabled = enabled) { Text(label) }
    if (!open) return
    var q by remember { mutableStateOf("") }
    val list = remember(nodes, q) { nodes.filter { q.isBlank() || it.name.contains(q.trim(), true) || it.key.substringAfter(':').contains(q.trim(), true) }.sortedByDescending { it.favorite }.take(80) }
    AlertDialog(onDismissRequest = { open = false }, title = { Text(label) }, confirmButton = { TextButton(onClick = { open = false }) { Text(tr("Cancel")) } }, text = {
        Column {
            Field(q, tr("Search by name or key")) { q = it }
            if (nodes.isEmpty()) Note(tr("No nodes heard yet."))
            androidx.compose.foundation.lazy.LazyColumn(Modifier.height(320.dp)) {
                items(list.size, key = { list[it].key }) { i -> val n = list[i]
                    Column(Modifier.fillMaxWidth().clickable { onPick(n); open = false }.padding(vertical = 8.dp)) { Text((if (n.favorite) "★ " else "") + n.name); Note(tag(n.key) + " · " + n.key.substringAfter(':').take(12)) }
                }
            }
        }
    })
}
private fun tag(key: String) = runCatching { ProtocolType.valueOf(key.substringBefore(':')).shortTag }.getOrDefault("")

/** Where a message goes: a channel of a connected radio, or a person. Returns the chat's key. */
@Composable
private fun ChatPick(h: KitHost, picked: String?, onPick: (String) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val channels = h.radios.filterKeys { it == ProtocolType.MESHTASTIC || it == ProtocolType.MESHCORE }.flatMap { (p, r) ->
        r.channels.collectAsState().value.map { "${p.name}:ch:${it.index}" to "${p.shortTag} · " + it.name.ifBlank { tr("Main channel") } } }
    val title = picked?.let { c -> channels.firstOrNull { it.first == c }?.second ?: h.nodes.firstOrNull { dm(it.key) == c }?.name ?: c }
    if (h.radios.isEmpty()) { Note(tr("Connect a radio to send this.")); return }
    Line {
        OutlinedButton(onClick = { menu = true }) { Text(tr("Channel")) }
        NodePicker(tr("Person"), h.nodes.filter { n -> h.radios.keys.any { it.name == n.network } }) { onPick(dm(it.key)) }
    }
    HbMenu(menu, { menu = false }, channels.map { it.second }) { onPick(channels[it].first); menu = false }
    title?.let { Text(tr("To: %s").format(it), fontWeight = FontWeight.SemiBold) }
}
private fun dm(key: String) = key.substringBefore(':') + ":dm:" + key.substringAfter(':')
private fun room(h: KitHost, conv: String?): Int = conv?.let { c -> h.radios.entries.firstOrNull { it.key.name == c.substringBefore(':') }?.value?.maxPayloadBytes } ?: 140

// ------------------------------------------------------------------ trip plan and SOS

const val SOS_NOTE = "SOS goes out over your radios to whoever is in range. Delivery is not guaranteed: radios can be out of range, switched off or disconnected, and an SOS may never reach emergency services. Highbridge is not a replacement for calling your local emergency number. Radio messages can be public."

@Composable
private fun Trip(h: KitHost) {
    val t = h.trip; val s by t.state.collectAsState(); val p = s.plan
    val scope = rememberCoroutineScope()
    var askSos by remember { mutableStateOf(false) }; var note by remember { mutableStateOf("") }; var minutes by remember(p.overdueMin) { mutableStateOf(p.overdueMin.toString()) }
    fun said(r: Pair<Int, Int>) = h.notify(if (r.first == 0) tr("Not sent. Is the radio connected?") else tr("Sent to %1\$d of %2\$d people").format(r.first, r.second), r.first > 0)
    s.asks.forEach { a ->
        h.section(if (a.sos) tr("SOS from %s").format(a.name) else tr("%s asks if you're OK").format(a.name), whenIs(a.timeMs)) {
            SelectionContainer { Text(a.text) }
            Line {
                if (a.sos) Button(onClick = { scope.launch { if (!t.answer(a)) h.notify(tr("Not sent. Is the radio connected?"), false) } }) { Text(tr("Say I'm getting help")) }
                else listOf("I'm OK", SafetyText.NEED_HELP).forEach { st -> Button(onClick = { scope.launch { if (!t.reply(a, st)) h.notify(tr("Not sent. Is the radio connected?"), false) } }) { Text(tr(st)) } }
                TextButton(onClick = { t.dismiss(a) }) { Text(tr("Dismiss")) }
            }
            if (a.sos) Note(tr("This stops their radio repeating the SOS, so only send it if you really are getting help."))
        }
    }
    val sos = s.sos
    h.section(tr("SOS"), tr("Goes to the main channel of each connected mesh radio and to your trip contacts, again and again until someone answers.")) {
        if (sos == null) Button(onClick = { askSos = true }, enabled = h.radios.isNotEmpty(), colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text(tr("Send SOS")) }
        else {
            Text(sos.answeredBy?.let { tr("Answered by %s").format(it) } ?: if (sos.sends == 0) tr("Not sent yet. It goes out as soon as a radio connects.") else tr("Times sent: %1\$d, last at %2\$s").format(sos.sends, whenIs(sos.lastMs)), fontWeight = FontWeight.Bold)
            Line {
                Button(onClick = { scope.launch { t.endSos(true) } }) { Text(tr("I'm safe: tell everyone")) }
                if (sos.answeredBy != null) OutlinedButton(onClick = { t.keepSosGoing() }) { Text(tr("Keep sending")) }
                TextButton(onClick = { scope.launch { t.endSos(false) } }) { Text(tr("Stop without telling")) }
            }
            Note(tr("Keep Highbridge open and the radio connected. Repeats stop when the app closes."))
        }
        Note(tr(SOS_NOTE))
    }
    if (askSos) Sure(tr("Send SOS?"), tr("Everyone in range gets it, with your location if it's known. It repeats every 5 minutes at first, then less often."), tr("Send SOS"), { askSos = false }) {
        scope.launch { if (t.startSos() == 0) h.notify(tr("Not sent yet. It goes out as soon as a radio connects."), false) } }

    h.section(tr("Trip"), if (s.active) tr("Started %s").format(whenIs(s.startedMs!!)) else tr("Choose up to 6 people, then start when you leave.")) {
        if (!s.active) Field(p.name, tr("Trip name")) { t.setPlan(p.copy(name = it.take(60))) }
        p.members.forEach { m ->
            val heard = s.heard[m.key]
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(m.name, fontWeight = FontWeight.SemiBold)
                    if (s.active) Text(if (m.key in s.overdue) tr("Overdue") else heard?.let { whenIs(it.timeMs) + ": " + tr(it.text) } ?: tr("Nothing heard yet"), fontSize = 12.sp,
                        color = if (m.key in s.overdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                    if (s.askedMs != null) Note(s.answers[m.key]?.let { tr("Answered: %s").format(tr(it.text)) } ?: tr("No answer yet"))
                }
                if (!s.active) TextButton(onClick = { t.setPlan(p.copy(members = p.members - m)) }) { Text(tr("Remove")) }
            }
        }
        if (!s.active) {
            NodePicker(tr("Add a person"), h.nodes.filter { n -> p.members.none { it.key == n.key } && (n.network == "MESHCORE" || n.network == "MESHTASTIC") }, p.members.size < TripKeeper.MAX_MEMBERS) { n -> t.setPlan(p.copy(members = p.members + TripKeeper.Member(n.key, n.name))) }
            Field(minutes, tr("Overdue after this many minutes of silence (15 to 1440)")) { v -> minutes = v.filter { it.isDigit() }.take(4); minutes.toIntOrNull()?.takeIf { it in 15..1440 }?.let { t.setPlan(p.copy(overdueMin = it)) } }
            Text(tr("Remind me to check in"))
            Line { listOf(0, 30, 60, 120).forEach { m -> FilterChip(p.reminderMin == m, { t.setPlan(p.copy(reminderMin = m)) }, { Text(if (m == 0) tr("Off") else tr("%d min").format(m)) }) } }
            Toggle(tr("Include my location in check-ins"), p.shareLocation) { t.setPlan(p.copy(shareLocation = it)) }
            Toggle(tr("Include this device's battery"), p.shareBattery) { t.setPlan(p.copy(shareBattery = it)) }
        }
        if (s.active) OutlinedButton(onClick = { t.stop() }) { Text(tr("End trip")) } else Button(onClick = { t.start() }, enabled = p.members.isNotEmpty()) { Text(tr("Start trip")) }
    }
    if (p.members.isNotEmpty()) h.section(tr("Check in"), tr("Sent as a direct message to each person on the trip.")) {
        Line { SafetyText.STATUSES.forEach { st -> OutlinedButton(onClick = { scope.launch { said(t.checkIn(st)) } }) { Text(tr(st)) } } }
        TextButton(onClick = { scope.launch { said(t.askEveryone()) } }) { Text(tr("Ask everyone if they're OK")) }
    }
    h.section(tr("Ready to go?"), null) { ready(h, p).forEach { (ok, text) -> Text((if (ok) "✓ " else "! ") + text, fontSize = 13.sp, color = if (ok) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error) } }
    h.section(tr("Trip log"), tr("Kept only on this device.")) {
        Field(note, tr("Add a note")) { note = it.take(300) }
        Line {
            OutlinedButton(onClick = { t.note(note); note = "" }, enabled = note.isNotBlank()) { Text(tr("Add")) }
            TextButton(onClick = { h.saveFile("trip-log.txt", "text/plain", t.exportLog()) }, enabled = s.log.isNotEmpty()) { Text(tr("Save as a file")) }
            TextButton(onClick = { t.clearLog() }, enabled = s.log.isNotEmpty()) { Text(tr("Clear")) }
        }
        s.log.take(30).forEach { Text(whenIs(it.timeMs) + "  " + it.text, fontSize = 12.sp) }
    }
}

/** What to sort out before leaving. */
private fun ready(h: KitHost, p: TripKeeper.Plan): List<Pair<Boolean, String>> = buildList {
    val nets = h.radios.keys.map { it.name }.toSet()
    add(if (h.radios.keys.any { it == ProtocolType.MESHCORE || it == ProtocolType.MESHTASTIC }) true to tr("A mesh radio is connected") else false to tr("No mesh radio is connected"))
    add(if (p.members.isNotEmpty()) true to tr("People chosen: %d").format(p.members.size) else false to tr("Nobody chosen for the trip"))
    val far = p.members.filter { it.key.substringBefore(':') !in nets }
    if (p.members.isNotEmpty() && nets.isNotEmpty() && far.isNotEmpty()) add(false to tr("No connected radio reaches: %s").format(far.joinToString { it.name }))
    add(if (h.here != null) true to tr("Location known") else false to tr("Location unknown, so an SOS won't say where you are"))
    h.battery?.let { add(if (it >= 30) true to tr("Battery at %d%%").format(it) else false to tr("Battery only at %d%%").format(it)) }
}

// ------------------------------------------------------------------ reports

@Composable
private fun Reports(h: KitHost) {
    var kind by remember { mutableStateOf(FieldReport.Kind.SALUTE) }; val v = remember { mutableStateMapOf<String, String>() }; var to by remember { mutableStateOf<String?>(null) }; val run = rememberRunner()
    h.section(tr("Field reports"), tr("Fill in what you know and leave the rest empty.")) {
        Line { FieldReport.Kind.entries.forEach { k -> FilterChip(kind == k, { kind = k; v.clear() }, { Text(tr(k.title)) }) } }
        kind.fields.forEach { f -> Field(v[f.code].orEmpty(), tr(f.label), tr(f.hint)) { v[f.code] = it.take(200) } }
        Line {
            h.here?.let { p -> OutlinedButton(onClick = { v[kind.place] = place(p) }) { Text(tr("Use my location")) } }
            kind.time?.let { c -> OutlinedButton(onClick = { v[c] = java.time.Instant.now().toString().take(16) + "Z" }) { Text(tr("Time is now")) } }
        }
    }
    val parts = FieldReport.encode(kind, v, room(h, to))
    h.section(tr("Send"), tr("Anyone on the channel can read a report.")) {
        ChatPick(h, to) { to = it }
        if (parts.isNotEmpty()) { Note(if (parts.size == 1) tr("One message:") else tr("%d messages:").format(parts.size)); parts.forEach { SelectionContainer { Text(it, fontSize = 13.sp) } } }
        RunButton(run, tr("Send report"), tr("Sending…"), enabled = parts.isNotEmpty() && to != null && !(kind == FieldReport.Kind.HAZARD && v["H"].isNullOrBlank())) { val conv = to!!
            run.start {
                parts.forEachIndexed { i, m -> if (i > 0) delay(4_000); h.send(conv, m)?.let { e -> error(tr("Part %1\$d of %2\$d wasn't sent: %3\$s").format(i + 1, parts.size, tr(e))) } }
                h.notify(tr("Report sent"), true)
            }
        }
        if (parts.isNotEmpty()) TextButton(onClick = { h.copy(parts.joinToString("\n")) }) { Text(tr("Copy")) }
    }
}

// ------------------------------------------------------------------ code words

private const val CODES = "sarneg"

/** What a code-word message says, under it in the chat, when this device has the word. */
@Composable
fun CodeWordLine(text: String, load: (String) -> String?) {
    val body = remember(text) { Sarneg.body(text) } ?: return
    val word = Sarneg.fromJson(load(CODES))?.wordFor(LocalDate.now())
    Text(if (word == null) tr("Written with a code word you don't have") else tr("Reads: %s").format(Sarneg.decode(word, body)), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun CodeWords(h: KitHost) {
    var keys by remember { mutableStateOf(Sarneg.fromJson(h.load(CODES))) }; var word by remember { mutableStateOf("") }; var shared by remember { mutableStateOf("") }
    var day by remember { mutableStateOf(LocalDate.now().plusDays(1).toString()) }; var dayWord by remember { mutableStateOf("") }
    var plain by remember { mutableStateOf("") }; var coded by remember { mutableStateOf("") }; var to by remember { mutableStateOf<String?>(null) }; val run = rememberRunner()
    fun keep(k: Sarneg.Keys?) { keys = k; h.save(CODES, k?.toJson()) }
    fun use(text: String) = runCatching { Sarneg.parseShare(text) }.onSuccess { keep(it); word = ""; shared = "" }.onFailure { h.notify(tr(it.message ?: "Didn't work"), false) }
    h.section(tr("Your code word"), tr("Ten different letters stand for 0 to 9. This only hides numbers from casual listeners. It is not encryption, and a few messages are enough to break it.")) {
        keys?.let { k -> Text(k.wordFor(LocalDate.now()), fontSize = 22.sp, fontWeight = FontWeight.Bold)
            if (Sarneg.isWellKnown(k.wordFor(LocalDate.now()))) Text(tr("This word is printed in public guides. Choose another."), color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
        Field(word, tr("New code word"), "e.g. FLYINGROCK") { word = Sarneg.normalize(it).take(10) }
        if (word.isNotEmpty()) Sarneg.problem(word)?.let { Note(tr(it)) }
        Line {
            Button(onClick = { keep(Sarneg.Keys(word, keys?.daily.orEmpty())); word = "" }, enabled = Sarneg.problem(word) == null) { Text(tr("Use this word")) }
            OutlinedButton(onClick = { word = Sarneg.random() }) { Text(tr("Random word")) }
        }
        keys?.let { k ->
            HorizontalDivider(); Text(tr("Words for certain days"), fontWeight = FontWeight.SemiBold)
            k.daily.toSortedMap().forEach { (d, w) -> Row(verticalAlignment = Alignment.CenterVertically) { Text("$d  $w", Modifier.weight(1f)); TextButton(onClick = { keep(k.copy(daily = k.daily - d)) }) { Text(tr("Remove")) } } }
            Field(day, tr("Day (year-month-day)")) { day = it.trim() }; Field(dayWord, tr("Word for that day")) { dayWord = Sarneg.normalize(it).take(10) }
            OutlinedButton(onClick = { keep(k.copy(daily = k.daily + (LocalDate.parse(day).toString() to dayWord))); dayWord = "" },
                enabled = Sarneg.problem(dayWord) == null && k.daily.size < Sarneg.MAX_DAYS && runCatching { LocalDate.parse(day) }.isSuccess) { Text(tr("Add this day")) }
        }
    }
    h.section(tr("Share with your team"), tr("Give the words in person or over a private channel. Notoryx apps read them too.")) {
        keys?.let { k -> Line { OutlinedButton(onClick = { h.copy(k.share()) }) { Text(tr("Copy the code words")) }; TextButton(onClick = { keep(null) }) { Text(tr("Forget them")) } } }
        Field(shared, tr("Paste code words from someone")) { shared = it }
        OutlinedButton(onClick = { use(shared) }, enabled = shared.isNotBlank()) { Text(tr("Use these")) }
    }
    val k = keys ?: return; val w = k.wordFor(LocalDate.now())
    h.section(tr("Write"), tr("Only the numbers are hidden. The words go out as you type them.")) {
        Field(plain, tr("Message with numbers"), "e.g. meet at 4512 8830") { plain = it.take(150) }
        if (plain.isNotBlank()) SelectionContainer { Text(Sarneg.message(w, plain)) }
        if (h.meshtastic?.isLicensed == true) Text(tr("Your Meshtastic radio is in ham mode. Ham rules don't allow hiding what a message says, so it can't be sent from here."), color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
        else {
            ChatPick(h, to) { to = it }
            val fits = Sarneg.message(w, plain).toByteArray().size <= room(h, to)
            if (!fits) Note(tr("Too long for one message."))
            RunButton(run, tr("Send"), tr("Sending…"), enabled = plain.isNotBlank() && to != null && fits) { val conv = to!!; val m = Sarneg.message(w, plain); run.start { h.send(conv, m)?.let { error(tr(it)) }; plain = ""; h.notify(tr("Sent"), true) } }
        }
    }
    h.section(tr("Read"), tr("Coded messages in your chats show what they say right under them.")) {
        Field(coded, tr("Paste a coded message")) { coded = it }
        if (coded.isNotBlank()) SelectionContainer { Text(Sarneg.decode(w, Sarneg.body(coded) ?: coded), fontWeight = FontWeight.SemiBold) }
    }
}

// ------------------------------------------------------------------ checklists

@Composable
private fun ChecklistTool(h: KitHost) {
    var all by remember { mutableStateOf(Checklists.decode(h.load("checklists")) ?: Checklists.Saved(Checklists.starters { tr(it) })) }
    var edit by remember { mutableStateOf<Int?>(null) }; var name by remember { mutableStateOf("") }; var items by remember { mutableStateOf("") }
    fun keep(s: Checklists.Saved) { all = s; h.save("checklists", Checklists.encode(s)) }
    all.running?.let { r ->
        h.section(r.name, tr("%1\$d of %2\$d done").format(r.done, r.items.size)) {
            LinearProgressIndicator({ if (r.items.isEmpty()) 0f else r.done / r.items.size.toFloat() }, Modifier.fillMaxWidth())
            r.items.forEachIndexed { i, (t, at) ->
                Row(Modifier.fillMaxWidth().clickable { keep(all.copy(running = r.toggle(i, System.currentTimeMillis()))) }, verticalAlignment = Alignment.CenterVertically) { Checkbox(at != null, null, Modifier.padding(8.dp)); Column { Text(t); at?.let { Note(whenIs(it)) } } } }
            Line {
                Button(onClick = { keep(all.copy(running = null, past = (listOf(r.copy(finishedMs = System.currentTimeMillis())) + all.past).take(50))) }) { Text(tr("Finish")) }
                TextButton(onClick = { keep(all.copy(running = null)) }) { Text(tr("Discard")) }
            }
        }
    }
    h.section(tr("Your lists"), null) {
        all.lists.forEachIndexed { i, l ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text(l.name, fontWeight = FontWeight.SemiBold); Note(tr("%d items").format(l.items.size)) }
                TextButton(onClick = { edit = i; name = l.name; items = l.items.joinToString("\n") }) { Text(tr("Edit")) }
                OutlinedButton(onClick = { keep(all.copy(running = ChecklistRun(l.name, System.currentTimeMillis(), l.items.map { it to null }))) }, enabled = all.running == null && l.items.isNotEmpty()) { Text(tr("Start")) }
            }
        }
        TextButton(onClick = { edit = -1; name = ""; items = "" }) { Text(tr("New list")) }
    }
    if (all.past.isNotEmpty()) h.section(tr("Finished"), null) {
        all.past.take(10).forEach { r -> Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(r.name); Note(whenIs(r.finishedMs ?: r.startedMs) + " · " + tr("%1\$d of %2\$d done").format(r.done, r.items.size)) }
            TextButton(onClick = { h.saveFile("checklist.txt", "text/plain", r.export()) }) { Text(tr("Save as a file")) } } }
    }
    edit?.let { i ->
        AlertDialog(onDismissRequest = { edit = null }, title = { Text(if (i < 0) tr("New list") else tr("Edit list")) },
            text = { Column { Field(name, tr("Name")) { name = it.take(60) }; Field(items, tr("One item per line"), lines = 6) { items = it } } },
            confirmButton = { Button(enabled = name.isNotBlank() && items.isNotBlank(), onClick = { val l = Checklist(name.trim(), Checklists.items(items)); keep(all.copy(lists = if (i < 0) all.lists + l else all.lists.toMutableList().also { it[i] = l })); edit = null }) { Text(tr("Save")) } },
            dismissButton = { Row { if (i >= 0) TextButton(onClick = { keep(all.copy(lists = all.lists.filterIndexed { n, _ -> n != i })); edit = null }) { Text(tr("Delete")) }; TextButton(onClick = { edit = null }) { Text(tr("Cancel")) } } })
    }
}

// ------------------------------------------------------------------ read aloud

const val ALOUD_KEY = "read-aloud"

@Composable
private fun Aloud(h: KitHost) {
    var mode by remember { mutableStateOf(h.load(ALOUD_KEY) ?: "OFF") }
    h.section(tr("Read aloud"), tr("Reads messages that would show a notification, using this device's own voice. Quiet hours and muted chats stay quiet, and coded messages are never read.")) {
        Line { ReadAloud.MODES.forEach { (k, label) -> FilterChip(mode == k, { mode = k; h.save(ALOUD_KEY, k) }, { Text(tr(label)) }) } }
        OutlinedButton(onClick = { h.speak(ReadAloud.text("ALL", "TEST:dm:x", "Highbridge", "This is how messages will sound.")!!) }) { Text(tr("Hear a sample")) }
        Note(tr("Anyone nearby can hear it."))
    }
}

// ------------------------------------------------------------------ map files

@Composable
private fun Files(h: KitHost) {
    val scope = rememberCoroutineScope(); var found by remember { mutableStateOf<MapFiles.Read?>(null) }; var withNodes by remember { mutableStateOf(false) }
    h.section(tr("Bring in places"), tr("From a KML, GeoJSON or GPX file. They show as pins on your map and aren't sent to anyone.")) {
        Button(onClick = { h.openFile { text -> runCatching { MapFiles.read(text) }.onSuccess { found = it }.onFailure { h.notify(tr(if (it is IllegalArgumentException) it.message ?: "Didn't work" else "That isn't a KML, GeoJSON or GPX file."), false) } } }) { Text(tr("Choose a file")) }
        found?.let { f ->
            Verdict(tr("Places found: %d").format(f.places.size))
            if (f.shapes > 0) Note(tr("Lines and areas aren't brought in: %d").format(f.shapes))
            f.places.take(10).forEach { Note(it.name.ifBlank { tr("Pin") } + " · " + place(it.lat to it.lon)) }
            Button(enabled = f.places.isNotEmpty(), onClick = { scope.launch { h.addPlaces(f.places); found = null; h.notify(tr("Added to your map"), true) } }) { Text(tr("Add to my map")) }
        }
    }
    val out = h.places + if (withNodes) h.nodes.filter { it.lat != null && it.lon != null }.map { MapFiles.Place(it.name, tag(it.key), it.lat!!, it.lon!!) } else emptyList()
    h.section(tr("Save places"), tr("For Google Earth, CalTopo, Gaia GPS and other map apps.")) {
        Toggle(tr("Include nodes with a location"), withNodes) { withNodes = it }
        Note(tr("Places in the file: %d").format(out.size))
        Line {
            OutlinedButton(onClick = { h.saveFile("highbridge-places.kml", "application/vnd.google-earth.kml+xml", MapFiles.kml("Highbridge", out)) }, enabled = out.isNotEmpty()) { Text("KML") }
            OutlinedButton(onClick = { h.saveFile("highbridge-places.geojson", "application/geo+json", MapFiles.geoJson(out)) }, enabled = out.isNotEmpty()) { Text("GeoJSON") }
        }
    }
}

// ------------------------------------------------------------------ network scan

@Composable
private fun Scan(h: KitHost) {
    val mc = h.meshCore; val me = mc?.selfInfo?.collectAsState()?.value; val sos = h.trip.state.collectAsState().value.sos
    if (mc == null || me == null) { h.section(tr("Connect a MeshCore radio first."), null) {}; return }
    var secs by remember { mutableStateOf(20) }; var step by remember { mutableStateOf(0 to "") }; var results by remember { mutableStateOf<List<NetworkScan.Found>?>(null) }; val run = rememberRunner()
    // Only settings near the radio's own band: its antenna can't hear the others.
    val targets = remember(me.publicKey.contentHashCode()) { NetworkScan.distinct(MeshCorePresets.ALL.map { NetworkScan.Setting(it.name, it.frequencyKhz, (it.bandwidthKhz * 1000).toInt(), it.spreadingFactor, it.codingRate) }).filter { abs(it.freqKhz - me.freqKhz) <= 70_000 } }
    h.section(tr("Network scan"), tr("Your radio listens on one setting after another. It sends nothing, and goes back to its own settings at the end.")) {
        Note(tr("You won't get or send messages while it runs."))
        Line { listOf(10, 20, 60).forEach { s -> FilterChip(secs == s, { secs = s }, { Text(tr("%d s each").format(s)) }) } }
        Note(tr("%1\$d settings, about %2\$d minutes").format(targets.size, (targets.size * (secs + 1) + 59) / 60))
        if (sos != null) Text(tr("End your SOS first. A scan would stop it getting out."), color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
        RunButton(run, tr("Start scan"), enabled = sos == null) {
            run.start {
                results = null; val now = mc.selfInfo.value ?: error(tr("Connect a MeshCore radio first."))
                results = NetworkScan.of(mc, h.save).run(NetworkScan.setting(now), targets, secs * 1000L) { i, r -> step = i + 1 to targets.getOrNull(i)?.name.orEmpty(); results = r }
                if (h.load(NetworkScan.KEY) != null) error(tr("Couldn't put the radio's settings back. Highbridge tries again the next time it connects."))
            }
        }
        if (run.busy && step.first <= targets.size) Note("${step.first}/${targets.size} · ${step.second}")
        results?.let { r ->
            if (r.isEmpty() && !run.busy) Text(tr("Nothing heard. Quiet networks can take longer: try 60 seconds each."))
            r.sortedByDescending { it.packets }.forEach { f ->
                Column(Modifier.padding(vertical = 4.dp)) { Text(f.setting.name, fontWeight = FontWeight.SemiBold); Note(f.setting.summary); Note(tr("Packets: %1\$d · best signal: %2\$s · repeaters: %3\$d").format(f.packets, db(f.bestSnr), f.senders)) } }
            if (r.isNotEmpty()) Note(tr("To join one, choose its preset in your radio's settings. Check first that you may transmit there."))
        }
    }
}

// ------------------------------------------------------------------ node notes

@Composable
private fun Notes(h: KitHost) {
    var all by remember { mutableStateOf(NodeNotes.decode(h.load("node-notes"))) }; var q by remember { mutableStateOf("") }
    var on by remember { mutableStateOf<String?>(null) }; var text by remember { mutableStateOf("") }; var tags by remember { mutableStateOf("") }
    fun open(key: String) { on = key; text = all[key]?.note.orEmpty(); tags = all[key]?.tags.orEmpty().joinToString(" ") }
    fun keep(m: Map<String, NodeNote>) { all = m; h.save("node-notes", NodeNotes.encode(m)); on = null }
    h.section(tr("Node notes"), tr("Kept only on this device.")) {
        NodePicker(tr("Write about a node"), h.nodes) { open(it.key) }
        if (all.isNotEmpty()) Field(q, tr("Search notes and tags")) { q = it }
        all.entries.filter { NodeNotes.matches(it.value, q) }.sortedByDescending { it.value.changedMs }.forEach { (k, n) ->
            Column(Modifier.fillMaxWidth().clickable { open(k) }.padding(vertical = 6.dp)) { Text(n.name, fontWeight = FontWeight.SemiBold); if (n.note.isNotBlank()) Text(n.note, fontSize = 13.sp); if (n.tags.isNotEmpty()) Note(n.tags.joinToString(" ") { "#$it" }) }
        }
    }
    on?.let { k -> val name = h.nodes.firstOrNull { it.key == k }?.name ?: all[k]?.name ?: k
        AlertDialog(onDismissRequest = { on = null }, title = { Text(name) }, text = { Column { Field(text, tr("Note"), lines = 4) { text = it.take(2000) }; Field(tags, tr("Tags"), "e.g. solar roof") { tags = it } } },
            confirmButton = { Button(onClick = { val n = NodeNote(name, text.trim(), NodeNotes.tags(tags), System.currentTimeMillis()); keep(if (n.note.isEmpty() && n.tags.isEmpty()) all - k else all + (k to n)) }) { Text(tr("Save")) } },
            dismissButton = { Row { if (k in all) TextButton(onClick = { keep(all - k) }) { Text(tr("Delete")) }; TextButton(onClick = { on = null }) { Text(tr("Cancel")) } } })
    }
}

// ------------------------------------------------------------------ names and IDs

@Composable
private fun NameCheck(h: KitHost) {
    val alike = remember(h.nodes) { NameLookalike.find(h.nodes.map { NameLookalike.Named(it.key, it.name, it.favorite, it.network) }) }
    h.section(tr("Names that copy a favorite's"), tr("Looks for swapped letters such as 0 for o. A match can be innocent: check the key with the person.")) {
        if (h.nodes.none { it.favorite }) Note(tr("Mark the nodes you trust as favorites first."))
        else if (alike.isEmpty()) Verdict(tr("No copies found"))
        alike.take(30).forEach { (n, f) -> Text(tr("%1\$s looks like your favorite %2\$s").format(n.name, f.name), fontWeight = FontWeight.SemiBold); Note(tag(n.key) + " " + n.key.substringAfter(':') + "  /  " + f.key.substringAfter(':')) }
    }
    var bytes by remember { mutableStateOf(1) }; var q by remember { mutableStateOf("") }
    val contacts = h.meshCore?.contacts?.collectAsState()?.value.orEmpty()
    val reps = remember(contacts) { contacts.values.filter { it.isRepeater || it.isRoom }.associate { MC.hex(it.publicKey) to it.name } }
    val census = remember(reps, bytes) { PrefixCensus(reps, bytes) }; var free by remember(census) { mutableStateOf(emptyList<String>()) }
    h.section(tr("Repeater IDs"), tr("MeshCore paths name a repeater by the first 1 to 3 bytes of its key. Two that share them get mixed up in paths.")) {
        if (reps.isEmpty()) { Note(tr("No repeaters known yet. They're added as your radio hears their adverts.")); return@section }
        Line { (1..3).forEach { b -> FilterChip(bytes == b, { bytes = b }, { Text(if (b == 1) tr("1 byte") else tr("%d bytes").format(b)) }) } }
        Verdict(if (census.clashes.isEmpty()) tr("No two repeaters share an ID") else tr("Shared IDs: %d").format(census.clashes.size))
        census.clashes.take(30).forEach { (id, l) -> Text("$id  " + l.joinToString { it.second }, fontSize = 13.sp) }
        Field(q, tr("Who has this ID?"), "e.g. A3") { q = it }
        census.lookup(q).take(20).forEach { (k, n) -> Text("${k.take(8)}  $n", fontSize = 13.sp) }
        OutlinedButton(onClick = { free = census.free(8) }) { Text(tr("Suggest free IDs")) }
        if (free.isNotEmpty()) SelectionContainer { Text(free.joinToString("  "), fontWeight = FontWeight.SemiBold) }
        Note(tr("Free only among the repeaters your radio knows."))
    }
}

// ------------------------------------------------------------------ battery watch

@Composable
private fun BatteryWatch(h: KitHost) {
    val names = h.nodes.associate { it.key to it.name }
    var rows by remember { mutableStateOf<List<Pair<String, BatteryTrend>>?>(null) }
    LaunchedEffect(names.keys) { rows = names.keys.mapNotNull { k -> BatteryTrend.of(h.batteryHistory(k), System.currentTimeMillis())?.let { k to it } }.sortedWith(compareBy({ it.second.status.ordinal }, { it.second.daysLeft ?: 1e9 })) }
    h.section(tr("Battery watch"), tr("From the voltages nodes sent over the last week. A solar node's voltage goes up and down, so it often has no forecast.")) {
        val r = rows
        if (r == null) LinearProgressIndicator(Modifier.fillMaxWidth()) else if (r.isEmpty()) Text(tr("No battery readings yet. They build up as nodes send telemetry, or when you ask a repeater for its status."))
        r.orEmpty().take(100).forEach { (k, b) ->
            val bad = b.status == BatteryTrend.Status.LOW || b.status == BatteryTrend.Status.FALLING
            Column(Modifier.padding(vertical = 4.dp)) {
                Text(names[k] ?: k, fontWeight = FontWeight.SemiBold)
                Text("%.2f V · ".format(b.volts) + when (b.status) { BatteryTrend.Status.LOW -> tr("Low"); BatteryTrend.Status.FALLING -> tr("Falling"); BatteryTrend.Status.QUIET -> tr("No reading for 3 days"); BatteryTrend.Status.OK -> tr("Fine") }, color = if (bad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface, fontSize = 13.sp)
                Note((if (b.sure && b.daysLeft != null) tr("About %d days left").format(b.daysLeft.toInt()) + " · " else "") + tr("Readings: %1\$d, last %2\$s").format(b.readings, whenIs(b.lastMs)))
            }
        }
    }
}

// ------------------------------------------------------------------ carry over

@Composable
private fun CarryOver(h: KitHost) {
    var kept by remember { mutableStateOf(RadioIdentity.fromJson(h.load("radio-identity"))) }; val run = rememberRunner()
    val mesh = h.radios.filterKeys { it == ProtocolType.MESHCORE || it == ProtocolType.MESHTASTIC }
    h.section(tr("1. Keep them"), tr("Before you change firmware, or from the old radio.")) {
        if (mesh.isEmpty()) Note(tr("Connect a Meshtastic or MeshCore radio first."))
        mesh.forEach { (p, r) ->
            val info = r.deviceInfo.collectAsState().value.orEmpty(); val nodes by r.discoveredNodes.collectAsState(); val id by r.myNodeId.collectAsState(); val self = (r as? MeshCoreRadio)?.selfInfo?.collectAsState()?.value
            val own = nodes.firstOrNull { it.id == id }; val name = self?.name ?: own?.longName.orEmpty()
            OutlinedButton(enabled = name.isNotBlank(), onClick = {
                val k = RadioIdentity.of(name, self?.lat ?: own?.latitude, self?.lon ?: own?.longitude, p.shortTag, info.substringAfter("· ", "").trim(), System.currentTimeMillis())
                kept = k; h.save("radio-identity", k.toJson()) }) { Text(tr("Keep from %s").format("${p.shortTag} · $name")) }
        }
    }
    val k = kept ?: return
    h.section(tr("2. Put them on a radio"), tr("Channels, keys and messages don't carry over: Meshtastic and MeshCore can't read each other's.")) {
        Facts(listOf(tr("Name") to k.name, tr("Location") to (if (k.lat != null && k.lon != null) place(k.lat to k.lon) else tr("None")), tr("Kept") to "${k.from} · ${whenIs(k.savedMs)}"))
        RadioIdentity.board(k.board)?.let { (c, m) -> Note(tr("This board's files are called %1\$s for MeshCore and %2\$s for Meshtastic.").format(c, m)) }
        var place by remember { mutableStateOf(true) }
        if (k.lat != null) Toggle(tr("Set the location too"), place) { place = it }
        mesh.forEach { (p, r) ->
            val fit = RadioIdentity.fit(k.name, p == ProtocolType.MESHCORE)
            RunButton(run, tr("Put on %s").format("${p.shortTag} · $fit"), tr("Setting…"), enabled = fit.isNotBlank()) { run.start { put(r, k, fit, place); h.notify(tr("Done. Check the name and location in the radio's settings."), true) } }
            if (p == ProtocolType.MESHCORE && k.lat != null && fit.toByteArray().size > 23) Note(tr("With a location, other radios may see only the first 23 letters of a long name."))
        }
    }
}

/** A radio that has just been set up can still be busy, so each step gets a few tries. */
private suspend fun put(r: MeshRadio, k: RadioIdentity, name: String, place: Boolean) {
    suspend fun tries(step: suspend () -> Result<Unit>) { var last = step(); var n = 1; while (last.isFailure && n++ < 4) { delay(3_000); last = step() }; last.getOrThrow() }
    tries { r.setOwnerName(name, RadioIdentity.shortName(name)) }
    val la = k.lat; val lo = k.lon
    if (place && la != null && lo != null) { delay(1_000); tries { when (r) { is MeshCoreRadio -> r.setAdvertPosition(la, lo); is MeshtasticRadio -> r.setFixedPosition(la, lo, null); else -> Result.success(Unit) } } }
}
