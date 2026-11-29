// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.highbridge.app.pro.CwKeyer
import org.highbridge.app.pro.MorseKeying

/**
 * A Morse key for writing messages: tap or hold the big key (short is a dot, long is a dash),
 * or use the dot and dash buttons. Letters appear in the message box as you pause.
 */
@Composable
fun MorseKeyPanel(onText: (String) -> Unit, onBackspace: () -> Unit, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val keying = remember { MorseKeying() }
    val tone = remember { CwKeyer(650.0) }
    var sound by remember { mutableStateOf(true) }
    var pattern by remember { mutableStateOf("") }
    var last by remember { mutableStateOf("") }
    var down by remember { mutableStateOf(false) }
    var gapJob by remember { mutableStateOf<Job?>(null) }
    DisposableEffect(Unit) { onDispose { gapJob?.cancel(); tone.release() } }

    // After each element, wait: a short pause ends the letter, a longer one adds a space.
    fun afterElement() {
        pattern = keying.pattern
        gapJob?.cancel()
        gapJob = scope.launch {
            delay(keying.letterGapMs)
            keying.finishLetter()?.let { onText(it); last = it }
            pattern = ""
            delay(keying.wordGapMs - keying.letterGapMs)
            onText(" ")
        }
    }

    suspend fun beep(ms: Long) { if (sound) { tone.keyDown(); delay(ms); tone.keyUp() } }

    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Morse key"), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text("${keying.wpm} " + tr("wpm"), fontSize = 12.sp)
            Text("  " + tr("Sound"), fontSize = 12.sp)
            Switch(sound, { sound = it }, Modifier.padding(start = 4.dp))
            TextButton(onClick = { gapJob?.cancel(); keying.finishLetter()?.let(onText); onClose() }) { Text(tr("Done")) }
        }
        Text((pattern.ifEmpty { " " }).replace('.', '·').replace('-', '–') + if (last.isNotEmpty() && pattern.isEmpty()) "   → $last" else "",
            fontFamily = FontFamily.Monospace, fontSize = 20.sp)
        Box(
            Modifier.fillMaxWidth().height(76.dp).clip(RoundedCornerShape(14.dp))
                .background(if (down) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primaryContainer)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown()
                        gapJob?.cancel()
                        val t0 = System.currentTimeMillis()
                        down = true
                        if (sound) tone.keyDown()
                        waitForUpOrCancellation()
                        tone.keyUp()
                        down = false
                        keying.press(System.currentTimeMillis() - t0)
                        afterElement()
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Text(tr("Tap for a dot, hold for a dash"), color = if (down) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(onClick = { gapJob?.cancel(); keying.add('.'); scope.launch { beep(keying.dotMs.toLong()) }; afterElement() }, Modifier.weight(1f)) { Text("•", fontSize = 22.sp) }
            OutlinedButton(onClick = { gapJob?.cancel(); keying.add('-'); scope.launch { beep((keying.dotMs * 3).toLong()) }; afterElement() }, Modifier.weight(1f)) { Text("–", fontSize = 22.sp) }
            OutlinedButton(onClick = { gapJob?.cancel(); keying.finishLetter()?.let(onText); pattern = ""; onText(" ") }) { Text(tr("Space")) }
            OutlinedButton(onClick = { gapJob?.cancel(); if (keying.pattern.isNotEmpty()) { keying.clearLetter(); pattern = "" } else onBackspace() }) { Text("⌫") }
        }
    }
}
