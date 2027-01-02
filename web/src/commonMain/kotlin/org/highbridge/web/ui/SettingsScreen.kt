// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.web.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.highbridge.web.Browser
import org.highbridge.web.BuildInfo
import org.highbridge.web.Reports
import org.highbridge.web.Texts
import org.highbridge.web.WebHub

@Composable
fun SettingsScreen(hub: WebHub) {
    val scope = rememberCoroutineScope()
    val settings by hub.store.settings.collectAsState()
    val log by hub.log.collectAsState()
    var name by remember(settings.name) { mutableStateOf(settings.name) }
    var confirmClear by remember { mutableStateOf(false) }
    var bugTitle by remember { mutableStateOf("") }
    var bugText by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var showLog by remember { mutableStateOf(false) }
    var withLog by remember { mutableStateOf(false) }

    PageColumn {
        PageTitle("Settings")
        SectionCard("Your name on the mesh", settings.name.ifBlank { "Not set" }) {
            Text("Set on each radio when it connects. Leave it empty to keep the name your radio already has.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(name, { name = it.take(31) }, Modifier.fillMaxWidth(), placeholder = { Text("Name") }, singleLine = true)
            Spacer(Modifier.height(8.dp))
            Button(onClick = {
                hub.store.updateSettings { it.copy(name = name.trim()) }
                scope.launch { hub.applyName().forEach { hub.toast(it.second) } }
            }) { Text("Save and set on radios") }
        }

        SectionCard("Look", when (settings.theme) { "light" -> "Atomic Saint Paul"; "dark" -> "West Seventh After Dark"; else -> "Like this computer" } + if (settings.oled) " · Pure black" else "") {
            @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("system" to "Like this computer", "light" to "Atomic Saint Paul", "dark" to "West Seventh After Dark").forEach { (k, label) ->
                    FilterChip(selected = settings.theme == k, onClick = { hub.store.updateSettings { it.copy(theme = k) } }, label = { Text(label) })
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Pure black (OLED)")
                    Text("True black backgrounds whenever the dark theme shows. Saves battery on OLED screens and is easier on night vision.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(settings.oled, { v -> hub.store.updateSettings { it.copy(oled = v) } })
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Show the West Seventh picture")
                    Text("The drawing of Saint Paul at the top of Chats. Turn it off for more room.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(settings.skyline, { v -> hub.store.updateSettings { it.copy(skyline = v) } })
            }
        }

        SectionCard("Problem reports", when (settings.reports) { "always" -> "Send automatically"; "never" -> "Don't send"; else -> "Ask me" } + " · Report a bug") {
            Text("When something goes wrong, Highbridge can send a short report to its developer: the error, the app version and the browser name. Never your messages, names or keys.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("ask" to "Ask me", "always" to "Send automatically", "never" to "Don't send").forEach { (k, label) ->
                    FilterChip(selected = settings.reports == k, onClick = { hub.store.updateSettings { it.copy(reports = k) } }, label = { Text(label) })
                }
            }
            Spacer(Modifier.height(16.dp))
            Text("Report a bug", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(bugTitle, { bugTitle = it }, Modifier.fillMaxWidth(), placeholder = { Text("In a few words") }, singleLine = true)
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(bugText, { bugText = it }, Modifier.fillMaxWidth(), placeholder = { Text("What happened, and what did you expect?") }, minLines = 3)
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Include the activity log")
                    Text("Helps with errors that keep coming back and with connection problems. Keys, email addresses and positions are removed first.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(withLog, { withLog = it })
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    sending = true
                    scope.launch {
                        Reports.send(bugTitle.ifBlank { "Bug report" }, bugText, "", log = if (withLog) hub.logText(150) else "").fold(
                            { ref -> hub.toast("Thanks! Report sent${if (ref.isNotBlank()) " ($ref)" else ""}"); bugTitle = ""; bugText = "" },
                            { hub.toast("Couldn't send it (${it.message}). Try “Send by email” instead.") })
                        sending = false
                    }
                }, enabled = !sending && bugText.isNotBlank()) { Text(if (sending) "Sending…" else "Send report") }
                OutlinedButton(onClick = { Reports.email(bugTitle.ifBlank { "Bug report" }, bugText, if (withLog) hub.logText(150) else "") }, enabled = bugText.isNotBlank()) { Text("Send by email") }
            }
        }

        SectionCard("Activity log", "${log.size} lines since this page opened") {
            Text("What Highbridge and your radios did, including errors and the messages it showed you. Useful when something keeps going wrong: copy it into a bug report or an email.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { showLog = !showLog }) { Text(if (showLog) "Hide log" else "Show log") }
                OutlinedButton(onClick = { Browser.copy(hub.logText()); hub.toast("Activity log copied") }, enabled = log.isNotEmpty()) { Text("Copy log") }
                TextButton(onClick = { hub.clearLog() }, enabled = log.isNotEmpty()) { Text("Clear") }
            }
            if (showLog) {
                Spacer(Modifier.height(8.dp))
                SelectionContainer {
                    Column(Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                        Text(log.takeLast(300).joinToString("\n").ifBlank { "Nothing yet." }, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                    }
                }
            }
        }

        SectionCard("This browser", "Saved messages") {
            Text("Messages and settings are saved in this browser only. Clearing them doesn't touch your radios.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = { confirmClear = true }) { Text("Delete saved messages") }
        }

        SectionCard("About", "${Browser.appName} ${BuildInfo.VERSION}") {
            Text("${Browser.appName} ${BuildInfo.VERSION}", style = MaterialTheme.typography.bodyLarge)
            Text("Made in Saint Paul. Free software under the GNU GPL 3.0 or later. Named for Saint Paul's High Bridge, which joins the West 7th neighborhood to the West Side bluffs.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
            Text(Browser.aboutLine(),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            var license by remember { mutableStateOf(false) }
            TextButton(onClick = { license = !license }) { Text("QR Code Kotlin 4.5.0 · MIT license") }
            if (license) Text(org.highbridge.web.QR_LICENSE, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { Browser.open(Texts.DOWNLOAD_URL) }) { Text("Get the apps") }
                TextButton(onClick = { Browser.open(Texts.SOURCE_URL) }) { Text("Source code") }
                TextButton(onClick = { Browser.open(Texts.PRIVACY_URL) }) { Text("Privacy") }
                TextButton(onClick = { Browser.open(Texts.SITE_URL) }) { Text("stpaulmesh.com") }
            }
        }
    }

    if (confirmClear) AlertDialog(onDismissRequest = { confirmClear = false },
        title = { Text("Delete saved messages?") },
        text = { Text("Every message saved in this browser is deleted. Your radios keep their own settings and channels.") },
        confirmButton = { TextButton(onClick = { hub.store.clearMessages(); confirmClear = false; hub.toast("Messages deleted") }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } })
}

/** The one-time question about problem reports, shown the first time something goes wrong. */
@Composable
fun ReportPrompt(hub: WebHub) {
    val pending by Reports.pending.collectAsState()
    val settings by hub.store.settings.collectAsState()
    if (pending.isEmpty() || settings.reports != "ask") return
    AlertDialog(onDismissRequest = {},
        title = { Text("Highbridge ran into a problem") },
        text = { Text("Send a problem report to the Highbridge developer? It has the error, the app version and the browser name, never your messages, names or keys. You'll only be asked once; change it any time in Settings.") },
        confirmButton = { TextButton(onClick = { Reports.answer(true) }) { Text("Send, now and later") } },
        dismissButton = { TextButton(onClick = { Reports.answer(false) }) { Text("Don't send") } })
}
