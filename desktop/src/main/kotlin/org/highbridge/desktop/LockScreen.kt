// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.highbridge.app.pro.AppSecurityManager
import org.highbridge.app.pro.PinResult

/** Shown instead of the app while it's locked with a PIN. */
@Composable
fun LockScreen(hub: Hub) {
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    fun go() {
        if (pin.isEmpty() || busy) return
        busy = true
        val p = pin
        scope.launch {
            error = when (hub.unlock(p)) {
                PinResult.INVALID -> tr("Wrong PIN")
                PinResult.LOCKED_OUT -> tr("Too many wrong tries. Wait a minute and try again.")
                else -> null
            }
            pin = ""; busy = false
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Image(painterResource("highbridge.png"), "Highbridge", Modifier.size(72.dp).clip(RoundedCornerShape(16.dp)))
            Text(tr("Highbridge is locked"), style = MaterialTheme.typography.headlineSmall)
            Text(tr("Your radios stay connected while it's locked."), color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(pin, { pin = it.filter { c -> c.isDigit() }.take(12) }, Modifier.width(240.dp).focusRequester(focus)
                .onPreviewKeyEvent { e -> if (e.key == Key.Enter && e.type == KeyEventType.KeyDown) { go(); true } else false },
                singleLine = true, label = { Text(tr("PIN")) }, visualTransformation = PasswordVisualTransformation())
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button(onClick = { go() }, enabled = pin.length >= 4 && !busy) { Text(if (busy) tr("Checking…") else tr("Unlock")) }
        }
    }
}

/** Settings card: turn the PIN lock on or off, and an optional duress PIN. */
@Composable
fun PinLockCard(hub: Hub) {
    val s by hub.store.settings.collectAsState()
    var pin1 by remember { mutableStateOf("") }
    var pin2 by remember { mutableStateOf("") }
    var duress by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    val scope = rememberCoroutineScope()
    SectionCard("PIN lock", "Asks for a PIN when Highbridge opens, when you minimize it or close it to the tray. Notifications don't show names or text while it's locked.",
        summary = tr(if (s.pinRecord == null) "Off" else "On")) {
        if (s.pinRecord == null) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(pin1, { pin1 = it.filter { c -> c.isDigit() }.take(12) }, Modifier.width(180.dp), singleLine = true, label = { Text(tr("New PIN (4–12 digits)")) }, visualTransformation = PasswordVisualTransformation())
                OutlinedTextField(pin2, { pin2 = it.filter { c -> c.isDigit() }.take(12) }, Modifier.width(180.dp), singleLine = true, label = { Text(tr("Same PIN again")) }, visualTransformation = PasswordVisualTransformation())
            }
            Button(enabled = pin1.length >= 4 && pin1 == pin2, onClick = {
                val p = pin1
                scope.launch {
                    val rec = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { AppSecurityManager.create(p) }
                    hub.store.updateSettings { it.copy(pinRecord = hub.encode(rec), pinFailures = 0, pinLockedUntil = 0L) }
                    pin1 = ""; pin2 = ""; result = true to tr("PIN lock is on. Don't forget the PIN: there's no way to recover it, only to erase Highbridge's data.")
                }
            }) { Text(tr("Turn on PIN lock")) }
            if (pin2.isNotEmpty() && pin1 != pin2) Text(tr("The two PINs don't match."), color = MaterialTheme.colorScheme.error)
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = { hub.lock() }) { Text(tr("Lock now")) }
                OutlinedButton(onClick = { hub.store.updateSettings { it.copy(pinRecord = null, duressRecord = null, pinFailures = 0, pinLockedUntil = 0L) }; result = true to tr("PIN lock is off.") }) { Text(tr("Turn off PIN lock")) }
            }
            Text(tr("Duress PIN"), fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
            Text(tr("Optional. Typing this PIN instead of your real one erases Highbridge's settings, messages, photos and saved map tiles on this computer, then opens an empty app. Radios aren't changed."),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(duress, { duress = it.filter { c -> c.isDigit() }.take(12) }, Modifier.width(200.dp), singleLine = true, label = { Text(tr("Duress PIN")) }, visualTransformation = PasswordVisualTransformation())
                OutlinedButton(enabled = duress.length >= 4, onClick = {
                    val p = duress
                    scope.launch {
                        val rec = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { AppSecurityManager.create(p) }
                        hub.store.updateSettings { it.copy(duressRecord = hub.encode(rec)) }
                        duress = ""; result = true to tr("Duress PIN set. Make sure it's different from your real PIN.")
                    }
                }) { Text(tr("Set duress PIN")) }
                if (s.duressRecord != null) TextButton(onClick = { hub.store.updateSettings { it.copy(duressRecord = null) }; result = true to tr("Duress PIN removed.") }) { Text(tr("Remove it")) }
            }
        }
        result?.let { ResultLines(listOf(it)) }
    }
}
