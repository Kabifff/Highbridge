// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.highbridge.app.pro.Automations
import org.highbridge.app.pro.Automations.Action
import org.highbridge.app.pro.Automations.Rule
import org.highbridge.app.pro.Automations.Trigger

/** Triggers supported on desktop. */
private val TRIGGERS = listOf(Trigger.DAILY, Trigger.EVERY, Trigger.KEYWORD, Trigger.NODE_BACK, Trigger.NODE_QUIET, Trigger.NODE_BATTERY, Trigger.GEOFENCE)
private val ACTIONS = Action.entries
private fun actionLabel(a: Action) = if (a == Action.NOTIFY) "Show a notification on this computer" else a.label

@Composable
fun AutomationsTool(hub: Hub) {
    val settings by hub.store.settings.collectAsState()
    val log by hub.automationLog.collectAsState()
    val rules = remember(settings.automations) { Automations.load(settings.automations) }
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<Rule?>(null) }

    SectionCard("Automations", "Let Highbridge do things for you while it's running: scheduled broadcasts, replies to keywords, webhooks and IFTTT. A computer that stays on makes a good automation station.") {
        if (rules.isEmpty()) Text("No automations yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        rules.forEach { r ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(r.enabled, { v -> hub.saveAutomations(rules.map { if (it.id == r.id) it.copy(enabled = v) else it }) })
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(r.name, fontWeight = FontWeight.Medium)
                    Text(describe(r, hub), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = { scope.launch { hub.runAutomation(r) } }) { Text("Run now") }
                TextButton(onClick = { editing = r }) { Text("Edit") }
                TextButton(onClick = { hub.saveAutomations(rules.filter { it.id != r.id }) }) { Text("Delete") }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { editing = Rule(name = "", trigger = Trigger.DAILY, triggerValue = "08:00", action = Action.SEND, text = "Good morning from {grid}") }) {
                Icon(Icons.Default.Add, null); Spacer(Modifier.width(6.dp)); Text("New automation")
            }
            Text("Or start from:", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Automations.templates().forEach { t ->
                AssistChip({ editing = t.rule.copy(name = tr(t.rule.name), id = System.currentTimeMillis()) }, { Text(t.title) })
            }
        }
        Text("In messages you can use {from}, {text}, {network}, {time} and {grid}.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (log.isNotEmpty()) SectionCard("What ran") { SelectionContainer { Column { log.take(30).forEach { Text(it, fontFamily = FontFamily.Monospace, fontSize = 12.sp) } } } }

    editing?.let { r -> RuleEditor(hub, r, onSave = { new -> hub.saveAutomations(if (rules.any { it.id == new.id }) rules.map { if (it.id == new.id) new else it } else rules + new); editing = null }, onCancel = { editing = null }) }
}

private fun describe(r: Rule, hub: Hub): String {
    val whenTxt = when (r.trigger) {
        Trigger.DAILY -> "Every day at ${r.triggerValue}" + if (r.triggerScope.length == 7 && r.triggerScope != "1111111") " (some days)" else ""
        Trigger.EVERY -> "Every ${r.triggerValue} minutes"
        Trigger.KEYWORD -> "When a message says \"${r.triggerValue}\"" + if (r.triggerScope.isNotBlank()) " in ${hub.chatTitle(r.triggerScope)}" else ""
        Trigger.NODE_BACK -> "When a node is back after ${r.triggerValue} minutes away"
        Trigger.NODE_QUIET -> "When ${if (r.triggerScope.isBlank()) "a favorite node" else hub.nodes.value[r.triggerScope]?.longName?.ifBlank { null } ?: r.triggerScope.substringAfter(':')} isn't heard for ${r.triggerValue} minutes"
        Trigger.NODE_BATTERY -> "When ${if (r.triggerScope.isBlank()) "a node" else hub.nodes.value[r.triggerScope]?.longName?.ifBlank { null } ?: r.triggerScope.substringAfter(':')}'s battery drops below ${r.triggerValue}%"
        else -> r.trigger.label
    }
    val what = when (r.action) {
        Action.SEND -> "send to ${if (r.target.isBlank()) "?" else hub.chatTitle(r.target)}"
        else -> actionLabel(r.action).replaceFirstChar { it.lowercase() }
    }
    return "$whenTxt: $what"
}

@Composable
private fun RuleEditor(hub: Hub, start: Rule, onSave: (Rule) -> Unit, onCancel: () -> Unit) {
    val messages by hub.store.messages.collectAsState()
    val radios by hub.radios.collectAsState()
    val nodes by hub.nodes.collectAsState()
    val chats = remember(messages, radios) {
        (messages.keys + radios.values.flatMap { r -> r.channels.value.map { "${r.protocol.name}:ch:${it.index}" } }).distinct().map { it to hub.chatTitle(it) }
    }
    var r by remember { mutableStateOf(start) }
    AlertDialog(onDismissRequest = onCancel, title = { Text(if (start.name.isBlank()) "New automation" else "Edit automation") }, modifier = Modifier.widthIn(max = 640.dp),
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(r.name, { r = r.copy(name = it.take(40)) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Name") })
                Picker("When", TRIGGERS.map { it to it.label }, r.trigger) { t ->
                    r = r.copy(trigger = t, triggerScope = "", triggerValue = when (t) { Trigger.DAILY -> "08:00"; Trigger.EVERY -> "60"; Trigger.NODE_BACK, Trigger.NODE_QUIET -> "120"; Trigger.NODE_BATTERY -> "20"; else -> "" })
                }
                when (r.trigger) {
                    Trigger.DAILY -> {
                        OutlinedTextField(r.triggerValue, { r = r.copy(triggerValue = it.filter { c -> c.isDigit() || c == ':' }.take(5)) }, Modifier.width(160.dp), singleLine = true, label = { Text("Time (24-hour, HH:mm)") })
                        val mask = r.triggerScope.takeIf { it.length == 7 } ?: "1111111"
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun").forEachIndexed { i, d ->
                                FilterChip(mask[i] == '1', { r = r.copy(triggerScope = mask.toCharArray().also { a -> a[i] = if (a[i] == '1') '0' else '1' }.concatToString()) }, { Text(d) })
                                Spacer(Modifier.width(4.dp))
                            }
                        }
                    }
                    Trigger.EVERY -> NumField("Every how many minutes (10 or more)", r.triggerValue) { r = r.copy(triggerValue = it) }
                    Trigger.KEYWORD -> {
                        OutlinedTextField(r.triggerValue, { r = r.copy(triggerValue = it.take(30)) }, Modifier.width(260.dp), singleLine = true, label = { Text("Word to watch for") })
                        Picker("In", listOf("" to "Any chat") + chats, r.triggerScope) { r = r.copy(triggerScope = it) }
                    }
                    Trigger.NODE_BACK -> {
                        NumField("Away at least (minutes)", r.triggerValue) { r = r.copy(triggerValue = it) }
                        Picker("Node", listOf("" to "Any node") + nodes.entries.map { it.key to (it.value.longName.ifBlank { it.value.id }) }, r.triggerScope) { r = r.copy(triggerScope = it) }
                    }
                    Trigger.NODE_QUIET -> {
                        NumField("Not heard for (minutes, 15 or more)", r.triggerValue) { r = r.copy(triggerValue = it) }
                        Picker("Node", listOf("" to "Your favorite nodes") + nodes.entries.map { it.key to (it.value.longName.ifBlank { it.value.id }) }, r.triggerScope) { r = r.copy(triggerScope = it) }
                    }
                    Trigger.NODE_BATTERY -> {
                        NumField("Below this percent", r.triggerValue) { r = r.copy(triggerValue = it.take(2)) }
                        Picker("Node", listOf("" to "Any node") + nodes.entries.map { it.key to (it.value.longName.ifBlank { it.value.id }) }, r.triggerScope) { r = r.copy(triggerScope = it) }
                    }
                    Trigger.GEOFENCE -> Picker("Fence", listOf("" to "Any geofence") + DesktopFence.load(hub.store.settings.value.geofences).map { it.id to it.name }, r.triggerScope) { r = r.copy(triggerScope = it) }
                    else -> {}
                }
                Picker("Then", ACTIONS.map { it to actionLabel(it) }, r.action) { r = r.copy(action = it) }
                when (r.action) {
                    Action.SEND -> Picker("Chat", chats, r.target) { r = r.copy(target = it) }
                    Action.WEBHOOK -> OutlinedTextField(r.target, { r = r.copy(target = it.trim()) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Web address (https://…)") })
                    Action.IFTTT -> OutlinedTextField(r.target, { r = r.copy(target = it.trim()) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("IFTTT Webhooks key|event name") })
                    else -> {}
                }
                if (r.action in setOf(Action.SEND, Action.NOTIFY, Action.WEBHOOK, Action.IFTTT))
                    OutlinedTextField(r.text, { r = r.copy(text = it.take(200)) }, Modifier.fillMaxWidth(), label = { Text("Message") })
            }
        },
        confirmButton = { TextButton(enabled = r.name.isNotBlank() && (r.action != Action.SEND || r.target.isNotBlank()) &&
            (r.trigger != Trigger.NODE_QUIET || (r.triggerValue.toIntOrNull() ?: 0) >= Automations.MIN_QUIET_MINUTES) &&
            (r.trigger != Trigger.NODE_BATTERY || (r.triggerValue.toIntOrNull() ?: -1) in 1..99), onClick = { onSave(r) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } })
}
