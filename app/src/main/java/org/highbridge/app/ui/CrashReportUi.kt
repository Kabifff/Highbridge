// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Offers reports the app saved after a crash, a freeze or a problem it recovered from, while the person's choice is
 * "Ask me first": Always send, Send this time, or Don't send, with the exact text one tap away. Closing it without
 * choosing keeps the reports for next time.
 */
@Composable
fun CrashReportPrompt(asking: Boolean) {
    val pending by CrashReports.pending.collectAsState()
    var later by remember { mutableStateOf(emptySet<String>()) }
    var showing by remember { mutableStateOf(false) }
    val waiting = pending.filter { it.id !in later }
    if (!asking || waiting.isEmpty()) return
    val first = waiting.first()
    AlertDialog(
        onDismissRequest = { later = later + waiting.map { it.id } },
        title = {
            Text(tr(when (first.kind) {
                CrashReports.Kind.CRASH -> "Highbridge closed unexpectedly"
                CrashReports.Kind.FREEZE -> "Highbridge stopped responding"
                CrashReports.Kind.PROBLEM -> "Highbridge ran into a problem"
            }))
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("Send a report so the developer can fix it? It has the error and what the app was doing, but no names, messages, places or keys."))
                if (first.source == "watch") Text(tr("This one comes from your watch."), fontSize = 13.sp)
                if (waiting.size > 1) Text(tr("%d reports are waiting.").format(waiting.size), fontSize = 13.sp)
                TextButton(onClick = { showing = !showing }, modifier = Modifier.padding(0.dp)) {
                    Text(tr(if (showing) "Hide what's in it" else "What's in it?"))
                }
                if (showing) SelectionContainer {
                    Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState())) {
                        waiting.forEach {
                            Text(CrashReports.text(it).replace("\t", "    ").trimEnd(), fontFamily = FontFamily.Monospace, fontSize = 10.sp, lineHeight = 13.sp,
                                modifier = Modifier.padding(bottom = 12.dp))
                        }
                    }
                }
            }
        },
        confirmButton = { Button(onClick = { CrashReports.sendAlways() }) { Text(tr("Always send")) } },
        dismissButton = {
            Row {
                TextButton(onClick = { CrashReports.dontSend() }) { Text(tr("Don't send")) }
                TextButton(onClick = { CrashReports.sendNow(waiting.map { it.id }.toSet()) }) { Text(tr("Send this time")) }
            }
        },
    )
}

/** The choice in Settings: ask first (the default), send automatically, or don't make reports at all. */
@Composable
fun CrashReportSetting(policy: CrashReports.Policy, onChange: (CrashReports.Policy) -> Unit) {
    val hint = MaterialTheme.colorScheme.onSurfaceVariant
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        listOf(
            CrashReports.Policy.ASK to ("Ask me first" to "When Highbridge crashes, freezes or hits a problem, it saves a report and asks before sending it."),
            CrashReports.Policy.AUTO to ("Send automatically" to "Reports go quietly in the background, at most a few a day, so the developer can fix what went wrong."),
            CrashReports.Policy.OFF to ("Don't make reports" to "Nothing is saved or sent. You can still report a bug yourself."),
        ).forEach { (p, words) ->
            Row(Modifier.fillMaxWidth().selectable(selected = policy == p, role = Role.RadioButton, onClick = { onChange(p) }).padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = policy == p, onClick = null)
                Column(Modifier.padding(start = 8.dp)) {
                    Text(tr(words.first), fontWeight = FontWeight.SemiBold)
                    Text(tr(words.second), fontSize = 12.sp, color = hint)
                }
            }
        }
        Text(tr("Reports go to %s. They hold the error, the app's version and state, and what it did in the last few minutes: no names, messages, places, keys or addresses.").format(BugReport.TO),
            fontSize = 12.sp, color = hint, modifier = Modifier.padding(top = 4.dp))
    }
}
