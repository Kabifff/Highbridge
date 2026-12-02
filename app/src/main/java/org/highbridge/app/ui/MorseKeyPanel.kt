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
import androidx.compose.runtime.LaunchedEffect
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.highbridge.app.pro.CwKeyer

/**
 * A Morse key for writing messages: tap or hold the big key (short is a dot, long is a dash),
 * or use the dot and dash buttons. Letters appear in the message box as you pause.
 * [incoming] carries presses from the phone's own buttons (Settings › Phone buttons).
 */
@Composable
fun MorseKeyPanel(onText: (String) -> Unit, onBackspace: () -> Unit, onClose: () -> Unit,
                  incoming: kotlinx.coroutines.channels.ReceiveChannel<MorseElement>? = null) {
    val scope = rememberCoroutineScope()
    val typer = remember { MorseTyper(scope, onText, onBackspace) }
    val tone = remember { CwKeyer(650.0) }
    var sound by remember { mutableStateOf(true) }
    var down by remember { mutableStateOf(false) }
    DisposableEffect(Unit) { onDispose { typer.cancel(); tone.release() } }
    // Phone buttons play their own sidetone, so these go straight to the typer.
    if (incoming != null) LaunchedEffect(incoming) { for (e in incoming) typer.handle(e) }

    suspend fun beep(ms: Long) { if (sound) { tone.keyDown(); delay(ms); tone.keyUp() } }

    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Morse key"), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text("${typer.keying.wpm} " + tr("wpm"), fontSize = 12.sp)
            Text("  " + tr("Sound"), fontSize = 12.sp)
            Switch(sound, { sound = it }, Modifier.padding(start = 4.dp))
            TextButton(onClick = { typer.finishLetter(); onClose() }) { Text(tr("Done")) }
        }
        Text((typer.pattern.ifEmpty { " " }).replace('.', '·').replace('-', '–') + if (typer.last.isNotEmpty() && typer.pattern.isEmpty()) "   → ${typer.last}" else "",
            fontFamily = FontFamily.Monospace, fontSize = 20.sp)
        Box(
            Modifier.fillMaxWidth().height(76.dp).clip(RoundedCornerShape(14.dp))
                .background(if (down) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primaryContainer)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown()
                        typer.handle(MorseElement.KeyDown)
                        val t0 = System.currentTimeMillis()
                        down = true
                        if (sound) tone.keyDown()
                        waitForUpOrCancellation()
                        tone.keyUp()
                        down = false
                        typer.handle(MorseElement.Press(System.currentTimeMillis() - t0))
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Text(tr("Tap for a dot, hold for a dash"), color = if (down) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(onClick = { typer.handle(MorseElement.Dot); scope.launch { beep(typer.keying.dotMs.toLong()) } }, Modifier.weight(1f)) { Text("•", fontSize = 22.sp) }
            OutlinedButton(onClick = { typer.handle(MorseElement.Dash); scope.launch { beep((typer.keying.dotMs * 3).toLong()) } }, Modifier.weight(1f)) { Text("–", fontSize = 22.sp) }
            OutlinedButton(onClick = { typer.handle(MorseElement.Space) }) { Text(tr("Space")) }
            OutlinedButton(onClick = { typer.handle(MorseElement.Backspace) }) { Text("⌫") }
        }
    }
}
