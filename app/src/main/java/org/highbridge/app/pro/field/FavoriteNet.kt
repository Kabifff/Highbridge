// SPDX-License-Identifier: GPL-3.0-or-later
package org.highbridge.app.pro.field

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.UUID

data class FavoriteNet(val name: String, val network: String, val target: String, val day: DayOfWeek, val time: LocalTime) {
    init {
        require(network in networks && name.isNotBlank() && target.isNotBlank())
        require(name.length <= 48 && target.length <= 48 && (name + target).none { it.isISOControl() })
        require(time.second == 0 && time.nano == 0)
    }
    fun next(now: Instant): Instant {
        val date = now.atZone(ZoneOffset.UTC).toLocalDate().with(TemporalAdjusters.nextOrSame(day))
        val start = date.atTime(time).toInstant(ZoneOffset.UTC)
        return if (start < now) start.plusSeconds(604800) else start
    }
    /** Use the same one-hour window as the exported event, including across midnight. */
    fun windowStart(now: Instant): Instant = next(now.minusSeconds(3600).plusNanos(1))

    fun directory(): String = if (network == "RF") "https://qso1.net/nets"
        else "https://qso1.net/nets/" + network.lowercase(java.util.Locale.ROOT)
    fun calendar(now: Instant = Instant.now()): String {
        val fmt = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'", java.util.Locale.ROOT).withZone(ZoneOffset.UTC)
        val start = next(now)
        fun line(s: String): String {
            val escaped = s.replace("\\", "\\\\").replace(",", "\\,").replace(";", "\\;")
            return buildString {
                var size = 0
                var i = 0
                while (i < escaped.length) {
                    val c = String(Character.toChars(escaped.codePointAt(i)))
                    val bytes = c.toByteArray().size
                    if (size + bytes > 75) { append("\r\n "); size = 1 }
                    append(c); size += bytes; i += c.length
                }
            }
        }
        val id = UUID.nameUUIDFromBytes(listOf(name,network,target,day,time).joinToString("\u0000").toByteArray())
        return listOf("BEGIN:VCALENDAR","VERSION:2.0","PRODID:-//Highbridge//Net control//EN","BEGIN:VEVENT",
            "UID:$id@highbridge","DTSTAMP:${fmt.format(now)}","DTSTART:${fmt.format(start)}","DURATION:PT1H",
            "RRULE:FREQ=WEEKLY",line("SUMMARY:$name"),line("DESCRIPTION:$network · $target"),"URL:${directory()}",
            "BEGIN:VALARM","ACTION:DISPLAY","TRIGGER:-PT10M",line("DESCRIPTION:$name starts in 10 minutes"),
            "END:VALARM","END:VEVENT","END:VCALENDAR").joinToString("\r\n", postfix = "\r\n")
    }
    companion object {
        val networks = linkedMapOf("RF" to "", "AllStarLink" to "https://www.allstarlink.org/nodelist/",
            "EchoLink" to "https://www.echolink.org/logins.jsp", "DMR" to "https://dmrlist.com/brandmeister-talkgroups/",
            "M17" to "https://m17-project.github.io/hostfiles/M17Hosts.json")
        fun read(file: File): List<FavoriteNet> {
            if (!file.exists()) return emptyList()
            val a = JSONArray(file.readText())
            return List(a.length()) { i -> with(a.getJSONObject(i)) {
                FavoriteNet(getString("name"),getString("network"),getString("target"),
                    DayOfWeek.valueOf(getString("day")),LocalTime.parse(getString("time")))
            } }
        }
        fun write(file: File, nets: List<FavoriteNet>) {
            val a = JSONArray()
            nets.forEach { a.put(JSONObject().put("name",it.name).put("network",it.network)
                .put("target",it.target).put("day",it.day.name).put("time",it.time.toString())) }
            NetRoster.writeArray(file, a)
        }
    }
}

@Composable
internal fun Favorites(file: File, export: @Composable (FavoriteNet) -> Unit) {
    var nets by remember(file) { mutableStateOf<List<FavoriteNet>?>(null) }
    var name by remember { mutableStateOf("") }
    var target by remember { mutableStateOf("") }
    var time by remember { mutableStateOf("") }
    var day by remember { mutableStateOf(LocalDate.now(ZoneOffset.UTC).dayOfWeek) }
    var network by remember { mutableStateOf("RF") }
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var edit by remember { mutableStateOf(false) }
    val uri = LocalUriHandler.current
    val clipboard = LocalClipboardManager.current
    var now by remember { mutableStateOf(Instant.now()) }
    LaunchedEffect(nets.isNullOrEmpty()) {
        while (!nets.isNullOrEmpty()) {
            now = Instant.now()
            kotlinx.coroutines.delay(60_000L - Math.floorMod(now.toEpochMilli(), 60_000L))
        }
    }
    val scope = rememberCoroutineScope()
    LaunchedEffect(file) {
        runCatching { withContext(Dispatchers.IO) { FavoriteNet.read(file) } }
            .onSuccess { nets = it }.onFailure { note = "Cannot read favorites. Saved file preserved." }
    }
    fun save(items: List<FavoriteNet>, adding: Boolean) {
        if (busy || nets == null) return
        busy = true
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { FavoriteNet.write(file, items) } }
                .onSuccess {
                    nets = items
                    note = if (adding) "" else "Removed locally. Imported calendar events stay in your calendar."
                    if (adding) { edit = false; name = ""; target = "" }
                }.onFailure { note = "Could not save favorites." }
            busy = false
        }
    }
    HorizontalDivider()
    Text("Favorite nets", style = MaterialTheme.typography.titleMedium)
    Text("Import a weekly one-hour event into your calendar for a 10-minute reminder. Times stay fixed in UTC.")
    OutlinedButton(enabled = nets != null && !busy, onClick = { edit = !edit }) { Text(if (edit) "Cancel" else "Add weekly net") }
    if (edit) {
        OutlinedTextField(name,{ name = it.take(48) },singleLine=true,label={ Text("Net name") })
        NetChoice("Network",network,FavoriteNet.networks.keys.toList()) {
            if (network != it) target = ""
            network = it
        }
        if (network == "M17") ReflectorPicker { target = it }
        OutlinedTextField(target,{ target = it.take(48) },singleLine=true,label={ Text("Frequency, node, talkgroup or reflector") })
        NetChoice("Day",day.name,DayOfWeek.values().map { it.name }) { day = DayOfWeek.valueOf(it) }
        OutlinedTextField(time,{ time = it.take(5) },singleLine=true,label={ Text("UTC time (HH:mm)") })
        Button(enabled = !busy, onClick = {
            runCatching { FavoriteNet(name.trim(),network,target.trim(),day,LocalTime.parse(time)) }
                .onSuccess { if (it in nets.orEmpty()) note = "Already saved." else save(nets.orEmpty() + it,true) }
                .onFailure { note = "Enter a name, destination and UTC time such as 19:30." }
        }) { Text("Save favorite") }
    }
    if (note.isNotBlank()) Text(note)
    nets.orEmpty().sortedBy { it.windowStart(now) }.forEach { net -> key(net) {
        Text(net.name,style=MaterialTheme.typography.titleSmall)
        Text("${net.day} ${net.time} UTC · ${net.network} · ${net.target}")
        val start = net.windowStart(now)
        val local = start.atZone(ZoneId.systemDefault())
        val minutes = (Duration.between(now, start).toMillis() + 59_999) / 60_000
        Text(when {
            start <= now -> "Scheduled now · check the directory for live status"
            minutes <= 10 -> "Starts in $minutes min"
            else -> local.format(DateTimeFormatter.ofPattern("EEE, MMM d · HH:mm z"))
        }, color = MaterialTheme.colorScheme.primary)
        export(net)
        Row {
            TextButton(onClick = {
                runCatching { uri.openUri(net.directory()) }.onFailure { note = "Open ${net.directory()} in a browser." }
            }) { Text("Find nets ↗") }
            TextButton(onClick = {
                clipboard.setText(AnnotatedString(net.target))
                note = "Destination copied."
            }) { Text("Copy destination") }
        }
        Row {
            val link = FavoriteNet.networks.getValue(net.network)
            if (link.isNotEmpty()) TextButton(onClick = {
                runCatching { uri.openUri(link) }.onFailure { note = "Open $link in a browser." }
            }) { Text(if (net.network == "M17") "Host list ↗" else "Directory ↗") }
            TextButton(enabled = !busy,onClick = { save(nets.orEmpty() - net,false) }) { Text("Remove") }
        }
    } }
}

@Composable
internal fun NetChoice(label: String, value: String, options: List<String>, change: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick={ open = true }) { Text("$label · $value ▾") }
        DropdownMenu(expanded=open,onDismissRequest={ open=false }) {
            options.forEach { item -> DropdownMenuItem(text={ Text(item) },onClick={ change(item); open=false }) }
        }
    }
}
