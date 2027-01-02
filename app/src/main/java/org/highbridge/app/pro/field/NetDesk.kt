// SPDX-License-Identifier: GPL-3.0-or-later
package org.highbridge.app.pro.field

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.util.Locale

data class CheckIn(val call: String, val time: Instant, val traffic: Boolean)

object NetRoster {
    fun add(rows: List<CheckIn>, raw: String, traffic: Boolean, now: Instant = Instant.now()): List<CheckIn> {
        val call = raw.trim().uppercase(Locale.ROOT)
        require(call.matches(Regex("[A-Z0-9]+(?:/[A-Z0-9]+)*")) && call.length in 3..20 &&
            call.any(Char::isLetter) && call.any(Char::isDigit)) { "Enter a call sign." }
        require(rows.none { it.call == call }) { "$call is already checked in." }
        return rows + CheckIn(call, now, traffic)
    }

    fun read(file: File): List<CheckIn> {
        if (!file.exists()) return emptyList()
        val data = JSONArray(file.readText())
        var rows = emptyList<CheckIn>()
        for (i in 0 until data.length()) {
            val entry = data.getJSONObject(i)
            rows = add(rows, entry.getString("call"), entry.getBoolean("traffic"), Instant.parse(entry.getString("utc")))
        }
        return rows
    }

    fun write(file: File, rows: List<CheckIn>) {
        val data = JSONArray()
        rows.forEach { data.put(JSONObject().put("call", it.call).put("utc", it.time.toString()).put("traffic", it.traffic)) }
        writeArray(file, data)
    }

    internal fun writeArray(file: File, data: JSONArray) {
        val tmp = Files.createTempFile(file.absoluteFile.parentFile.toPath(), "roster-", ".tmp")
        try {
            Files.write(tmp, data.toString().toByteArray())
            Files.move(tmp, file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally { Files.deleteIfExists(tmp) }
    }

    fun csv(rows: List<CheckIn>) = buildString {
        appendLine("call,utc,traffic_pending")
        rows.forEach { appendLine("${NodeReport.cell(it.call)},${it.time},${it.traffic}") }
    }
}

@Composable
fun NetDesk(file: File, export: @Composable (FavoriteNet) -> Unit) {
    val scope = rememberCoroutineScope()
    val uri = LocalUriHandler.current
    val clipboard = LocalClipboardManager.current
    var rows by remember(file) { mutableStateOf(emptyList<CheckIn>()) }
    var call by remember { mutableStateOf("") }
    var traffic by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(true) }
    var loaded by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<CheckIn?>(null) }
    var frequency by remember { mutableStateOf("") }
    var mode by remember { mutableStateOf("FM") }
    var confirm by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    LaunchedEffect(file) {
        runCatching { withContext(Dispatchers.IO) { NetRoster.read(file) } }
            .onSuccess { rows = it; loaded = true }
            .onFailure { note = "Cannot read net-roster.json. The original file has been preserved." }
        busy = false
    }
    val ready = loaded && !busy
    fun save(next: List<CheckIn>, resetInput: Boolean = false) {
        if (!ready) return
        busy = true
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { NetRoster.write(file, next) } }
                .onSuccess {
                    rows = next
                    if (resetInput) { call = ""; traffic = false }
                    note = ""
                }.onFailure { note = "Could not save the roster." }
            busy = false
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Net check-ins", style = MaterialTheme.typography.titleLarge)
        Text("Saved locally in check-in order. No transmission or automatic upload.")
        OutlinedButton(onClick = {
            runCatching { uri.openUri("https://qso1.net/nets") }.onFailure { note = "Open https://qso1.net/nets in a browser." }
        }) { Text("Find live nets on QSO One ↗") }
        OutlinedTextField(call, { call = it.take(20) }, Modifier.fillMaxWidth(), enabled = ready,
            singleLine = true, label = { Text("Call sign") })
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Checkbox(traffic, { traffic = it }, enabled = ready)
            Text("Has traffic")
            Spacer(Modifier.weight(1f))
            Button(enabled = ready && call.isNotBlank(), onClick = {
                runCatching { NetRoster.add(rows, call, traffic) }
                    .onSuccess { save(it, true) }.onFailure { note = it.message.orEmpty() }
            }) { Text("Check in") }
        }
        if (note.isNotBlank()) Text(note)
        Text("${rows.size} stations · ${rows.count { it.traffic }} with traffic", style = MaterialTheme.typography.titleMedium)
        if (rows.isNotEmpty()) Row {
            TextButton(onClick = { clipboard.setText(AnnotatedString(NetRoster.csv(rows))); note = "CSV copied." }) { Text("Copy CSV") }
            TextButton(enabled = ready, onClick = { confirm = true }) { Text("New net") }
        }
        rows.forEachIndexed { i, entry ->
            HorizontalDivider()
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("${i + 1}. ${entry.call}")
                    Text(entry.time.toString().take(19).replace('T', ' ') + " UTC", style = MaterialTheme.typography.bodySmall)
                }
                TextButton(enabled = ready, onClick = { selected = entry }) { Text("Log QSO") }
                TextButton(enabled = ready, onClick = {
                    save(rows.toMutableList().apply { set(i, entry.copy(traffic = !entry.traffic)) })
                }) { Text(if (entry.traffic) "Clear traffic" else "Mark traffic") }
            }
        }
        Favorites(file.resolveSibling("favorite-nets.json"), export)
    }
    selected?.let { entry ->
        AlertDialog(onDismissRequest = { if (!busy) selected = null },
            title = { Text("Log contact with ${entry.call}") },
            text = { Column {
                Text("Confirm a two-way contact at the check-in time, ${entry.time}. Signal reports will be blank.")
                OutlinedTextField(frequency, { frequency = it.take(20) }, singleLine = true, label = { Text("Frequency (MHz)") })
                NetChoice("Mode", mode, QsoExport.modes) { mode = it }
            } },
            confirmButton = { TextButton(enabled = !busy && (frequency.replace(',', '.').toDoubleOrNull() ?: 0.0).let { it > 0 && it < 100000 }, onClick = {
                val q = Qso(entry.call, frequency.replace(',', '.').toDouble(), mode, "", "", entry.time)
                busy = true
                scope.launch {
                    note = runCatching { withContext(Dispatchers.IO) {
                        val log = LocalQsoLog(file.resolveSibling("qso-log.json"))
                        if (q in log.load()) "Contact already logged." else { log.append(q); "Contact saved to the logbook." }
                    } }.getOrElse { "Could not save the contact." }
                    busy = false
                    selected = null
                }
            }) { Text("Save QSO") } },
            dismissButton = { TextButton(enabled = !busy, onClick = { selected = null }) { Text("Cancel") } })
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false },
        title = { Text("Start a new net?") },
        text = { Text("This clears all ${rows.size} check-ins. Copy the CSV first if you want to keep them.") },
        confirmButton = { TextButton(onClick = { confirm = false; save(emptyList(), true) }) { Text("Clear roster") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } })
}
