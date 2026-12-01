// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Bug reports from the apps. A report goes to stpaulmesh.com, which emails it to the developer; nothing is kept
 * there. If that fails, or the person prefers, the same text opens in their own email app addressed to [TO].
 */
object BugReport {
    const val TO = "Chris@stpaulradioauthority.com"
    const val ENDPOINT = "https://stpaulmesh.com/api/highbridge/bug"

    data class Report(val version: String, val platform: String, val title: String, val details: String, val steps: String,
                      val email: String, val diagnostics: String, val log: String)

    private val B64 = Regex("[A-Za-z0-9+/]{20,}={0,2}")
    private val HEX = Regex("\\b[0-9a-fA-F]{16,}\\b")
    private val EMAIL = Regex("[^\\s@<>]+@[^\\s@<>]+\\.[A-Za-z]{2,}")
    private val COORD = Regex("-?\\b\\d{1,3}\\.\\d{4,}\\b")
    private val COORD_INT = Regex("(?i)\\b(lat|lon|latitude|longitude)(_i)?\\s*[=:]\\s*-?\\d+")
    private val SECRET = Regex("(?i)\\b(password|passwd|psk|pin|private[_ ]?key|secret|token)\\b\\s*[=:]\\s*\\S+")
    private val MESSAGE = Regex("(?i)\\b(msg|text|payload)\\s*[=:]\\s*.*$")

    /**
     * Strips what a log line shouldn't carry off the device: keys and other long codes, email addresses, positions,
     * passwords and message text. Node IDs such as !a1b2c3d4 stay, because they're needed to make sense of a log.
     */
    fun redact(line: String): String = line
        .replace(SECRET) { it.groupValues[1] + "=[hidden]" }
        .replace(MESSAGE) { it.groupValues[1] + "=[message]" }
        .replace(COORD_INT) { it.groupValues[1] + (it.groupValues[2]) + "=[position]" }
        .replace(EMAIL, "[email]")
        .replace(B64, "[code]")
        .replace(HEX, "[code]")
        .replace(COORD, "[position]")

    private fun js(s: String): String = buildString {
        append('"')
        for (c in s) when {
            c == '"' -> append("\\\""); c == '\\' -> append("\\\\"); c == '\n' -> append("\\n"); c == '\r' -> append("\\r"); c == '\t' -> append("\\t")
            c < ' ' -> append("\\u%04x".format(c.code)); else -> append(c)
        }
        append('"')
    }

    fun json(r: Report): String = "{\"v\":1,\"app\":\"Highbridge\"," + listOf("version" to r.version, "platform" to r.platform, "title" to r.title,
        "details" to r.details, "steps" to r.steps, "email" to r.email, "diagnostics" to r.diagnostics, "log" to r.log)
        .joinToString(",") { (k, v) -> js(k) + ":" + js(v) } + "}"

    /** The same report as an email body, shortened to fit what email apps accept in a link. */
    fun emailBody(r: Report, max: Int = 1800): String {
        val head = buildString {
            appendLine(r.details); if (r.steps.isNotBlank()) { appendLine(); appendLine("Steps:"); appendLine(r.steps) }
            appendLine(); appendLine("Highbridge ${r.version} · ${r.platform}")
            if (r.diagnostics.isNotBlank()) { appendLine(); appendLine(r.diagnostics) }
        }
        val withLog = if (r.log.isBlank()) head else head + "\nRecent log:\n" + r.log
        return if (withLog.length <= max) withLog else withLog.take(max - 20) + "\n[…shortened]"
    }

    /** Posts the report. Returns the reference the server gives it, like HB-7Q2K. */
    suspend fun send(r: Report): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val c = java.net.URL(ENDPOINT).openConnection() as java.net.HttpURLConnection
            c.connectTimeout = 15_000; c.readTimeout = 30_000; c.requestMethod = "POST"; c.doOutput = true
            c.setRequestProperty("content-type", "application/json; charset=utf-8")
            c.setRequestProperty("User-Agent", "Highbridge/${r.version}")
            c.outputStream.use { it.write(json(r).encodeToByteArray()) }
            val code = c.responseCode
            val body = (if (code in 200..299) c.inputStream else c.errorStream)?.use { it.readBytes().decodeToString() } ?: ""
            c.disconnect()
            fun field(k: String) = Regex("\"$k\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(body)?.groupValues?.get(1)
            if (code !in 200..299) error(field("error") ?: "The server answered $code")
            field("ref") ?: ""
        }
    }
}

/**
 * The bug report form, shared by both apps. [diagnostics] describes the app, device and radios without anything
 * personal; [radioLog] is the recent radio log, which is only sent if the person ticks it and is redacted first.
 * [openMail] opens the person's email app with a subject and body, returning false if it couldn't.
 */
@Composable
fun BugReportPanel(
    version: String, platform: String,
    diagnostics: () -> String, radioLog: () -> List<String>,
    openMail: (subject: String, body: String) -> Boolean,
    notify: (text: String, ok: Boolean) -> Unit,
) {
    var title by rememberSaveable { mutableStateOf("") }
    var details by rememberSaveable { mutableStateOf("") }
    var steps by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var withDiag by rememberSaveable { mutableStateOf(true) }
    var withLog by rememberSaveable { mutableStateOf(false) }
    var preview by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    var sentRef by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val hint = MaterialTheme.colorScheme.onSurfaceVariant
    fun build() = BugReport.Report(version, platform, title.trim(), details.trim(), steps.trim(), email.trim(),
        if (withDiag) diagnostics() else "", if (withLog) radioLog().takeLast(150).joinToString("\n") { BugReport.redact(it) } else "")
    val emailOk = email.isBlank() || Regex("^[^\\s@<>]+@[^\\s@<>]+\\.[^\\s@<>]+$").matches(email.trim())

    sentRef?.let { ref ->
        Text(tr("Thanks! Your report was sent."), fontWeight = FontWeight.SemiBold)
        if (ref.isNotBlank()) Text(tr("Its reference is %s, in case you write about it later.").format(ref), fontSize = 13.sp)
        OutlinedButton(onClick = { sentRef = null; title = ""; details = ""; steps = "" }) { Text(tr("Report something else")) }
        return
    }
    Text(tr("Tell us what went wrong, and it goes straight to the developer. Nothing you type is posted publicly."), fontSize = 13.sp, color = hint)
    OutlinedTextField(title, { title = it.take(150) }, Modifier.widthIn(max = 640.dp).fillMaxWidth(), singleLine = true,
        label = { Text(tr("What went wrong, in a few words")) })
    OutlinedTextField(details, { details = it.take(6000) }, Modifier.widthIn(max = 640.dp).fillMaxWidth().heightIn(min = 120.dp), minLines = 4,
        label = { Text(tr("What happened, and what did you expect?")) })
    OutlinedTextField(steps, { steps = it.take(3000) }, Modifier.widthIn(max = 640.dp).fillMaxWidth(), minLines = 2,
        label = { Text(tr("How to make it happen again (optional)")) })
    OutlinedTextField(email, { email = it.trim().take(200) }, Modifier.widthIn(max = 640.dp).fillMaxWidth(), singleLine = true, isError = !emailOk,
        label = { Text(tr("Your email, if you'd like a reply (optional)")) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
    Toggle(tr("Include app and radio details"), withDiag, tr("Versions, this device's model and system, and which radios are connected and how. No names, keys, messages or locations.")) { withDiag = it }
    Toggle(tr("Include the recent radio log"), withLog, tr("Helps with connection and radio problems. Keys, passwords, message text, email addresses and positions are removed first.")) { withLog = it }
    if (withDiag || withLog) TextButton(onClick = { preview = !preview }) { Text(tr(if (preview) "Hide what's included" else "See exactly what's included")) }
    if (preview) {
        val r = build()
        SelectionContainer {
            Column(Modifier.padding(start = 8.dp)) {
                if (r.diagnostics.isNotBlank()) Text(r.diagnostics, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                if (r.log.isNotBlank()) Text(r.log, fontFamily = FontFamily.Monospace, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
                if (withLog && r.log.isBlank()) Text(tr("The radio log is empty right now."), fontSize = 12.sp, color = hint)
            }
        }
    }
    if (sending) LinearProgressIndicator(Modifier.widthIn(max = 640.dp).fillMaxWidth())
    Line {
        Button(enabled = !sending && title.trim().length >= 3 && emailOk, onClick = {
            sending = true
            scope.launch {
                BugReport.send(build()).fold({ sentRef = it }, { notify(tr("Couldn't send it: %s. Try again, or use your email app.").format(it.message ?: ""), false) })
                sending = false
            }
        }) { Text(tr("Send report")) }
        OutlinedButton(enabled = title.trim().length >= 3, onClick = {
            if (!openMail("Highbridge bug: " + title.trim(), BugReport.emailBody(build()))) notify(tr("No email app is set up. Write to %s.").format(BugReport.TO), false)
        }) { Text(tr("Use my email app instead")) }
    }
    Text(tr("Reports go to %s.").format(BugReport.TO), fontSize = 12.sp, color = hint)
}
