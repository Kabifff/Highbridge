// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.highbridge.app.pro.MorseCodec
import org.highbridge.app.pro.morseSteps
import org.highbridge.app.ui.MorseElement
import org.highbridge.app.ui.MorseTyper
import kotlin.math.PI
import kotlin.math.sin

/**
 * A tone through the speakers that sounds while [on] is true: the sidetone for keying and for playing Morse back.
 * It fades in and out over a few milliseconds so it doesn't click.
 */
class Sidetone(private val hz: Double = 700.0) {
    @Volatile var on = false
    @Volatile private var running = false
    private var thread: Thread? = null

    fun open() {
        if (thread != null) return
        running = true
        thread = Thread({
            runCatching {
                val rate = 22_050f
                val fmt = javax.sound.sampled.AudioFormat(rate, 16, 1, true, false)
                javax.sound.sampled.AudioSystem.getSourceDataLine(fmt).use { line ->
                    line.open(fmt, 2048); line.start()
                    val n = 220                                // 10 ms a chunk keeps the delay short
                    val buf = ByteArray(n * 2)
                    var phase = 0.0; var amp = 0.0
                    val step = 2 * PI * hz / rate
                    while (running) {
                        for (i in 0 until n) {
                            amp += ((if (on) 1.0 else 0.0) - amp) * 0.03
                            val v = (sin(phase) * 9000 * amp).toInt()
                            phase += step; if (phase > 2 * PI) phase -= 2 * PI
                            buf[2 * i] = v.toByte(); buf[2 * i + 1] = (v shr 8).toByte()
                        }
                        line.write(buf, 0, buf.size)
                    }
                    line.flush()
                }
            }
        }, "sidetone").apply { isDaemon = true; start() }
    }

    fun close() { running = false; on = false; thread = null }
}

private fun cleanMorse(s: String) = s.map { when (it) { '·', '•', '∙' -> '.'; '–', '—', '_', '−' -> '-'; else -> it } }.filter { it in ".-/ " }.joinToString("")

/** Morse code: translate both ways, play it back as sound or a light on screen, and key it with the keyboard or mouse. */
@Composable
internal fun MorseTool() {
    val scope = rememberCoroutineScope()
    val clip = LocalClipboardManager.current
    var text by remember { mutableStateOf("") }
    var morse by remember { mutableStateOf("") }
    var wpm by remember { mutableStateOf(15) }
    var sound by remember { mutableStateOf(true) }
    var flash by remember { mutableStateOf(true) }
    var lit by remember { mutableStateOf(false) }
    var playJob by remember { mutableStateOf<Job?>(null) }
    val tone = remember { Sidetone() }

    var typed by remember { mutableStateOf("") }
    val typer = remember {
        MorseTyper(scope, onText = { add -> typed = if (add == " " && (typed.isEmpty() || typed.endsWith(" "))) typed else typed + add },
            onBackspace = { typed = typed.dropLast(1) })
    }
    var keySound by remember { mutableStateOf(true) }
    var down by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    var heldSince by remember { mutableStateOf(0L) }
    val keyFocus = remember { FocusRequester() }

    DisposableEffect(Unit) { tone.open(); onDispose { typer.cancel(); playJob?.cancel(); tone.close() } }

    fun play() {
        playJob?.cancel()
        val steps = morseSteps(morse, wpm)
        playJob = scope.launch {
            try {
                for ((on, ms) in steps) {
                    if (on) { tone.on = sound; lit = true; delay(ms); tone.on = false; lit = false } else delay(ms)
                }
            } finally { tone.on = false; lit = false; playJob = null }
        }
    }

    fun keyDown() { if (down) return; down = true; heldSince = System.currentTimeMillis(); typer.handle(MorseElement.KeyDown); tone.on = keySound }
    fun keyUp() { if (!down) return; down = false; tone.on = false; typer.handle(MorseElement.Press(System.currentTimeMillis() - heldSince)) }
    fun element(e: MorseElement, beepUnits: Int = 0) {
        typer.handle(e)
        if (beepUnits > 0 && keySound) scope.launch { tone.on = true; delay((typer.keying.dotMs * beepUnits).toLong()); tone.on = false }
    }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SectionCard("Translate", "Type words to see the Morse, or type Morse to read it.") {
            OutlinedTextField(text, { text = it.take(500); morse = MorseCodec.encode(text) }, Modifier.fillMaxWidth(), label = { Text("Text") })
            OutlinedTextField(morse, { morse = cleanMorse(it).take(2000); text = MorseCodec.decode(morse) }, Modifier.fillMaxWidth(),
                label = { Text("Morse (. and -, a space between letters, / between words)") },
                textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Picker("Speed", listOf(5, 10, 15, 20, 25).map { it to "$it " + tr("words a minute") }, wpm) { wpm = it }
                FilterChip(sound, { sound = !sound }, { Text("Sound") })
                FilterChip(flash, { flash = !flash }, { Text("Light on screen") })
                if (playJob == null) Button(enabled = morse.isNotBlank(), onClick = { play() }) { Text("Play") }
                else OutlinedButton(onClick = { playJob?.cancel() }) { Text("Stop") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(enabled = morse.isNotBlank(), onClick = { clip.setText(AnnotatedString(morse)) }) { Text("Copy Morse") }
                TextButton(enabled = text.isNotBlank(), onClick = { clip.setText(AnnotatedString(text)) }) { Text("Copy text") }
                TextButton(enabled = text.isNotEmpty() || morse.isNotEmpty(), onClick = { text = ""; morse = "" }) { Text("Clear") }
            }
            if (flash) Box(Modifier.fillMaxWidth().height(28.dp).clip(RoundedCornerShape(8.dp))
                .background(if (lit) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant))
        }

        SectionCard("Key it", if (Install.isMacOS) "Click the key, or press Space while it has focus: tap for a dot, hold for a dash. Paddles: [ or Left Option for a dot, ] or Right Option for a dash. Return adds a space and Delete deletes."
            else "Click the key, or press Space while it has focus: tap for a dot, hold for a dash. Paddles: [ or Left Ctrl for a dot, ] or Right Ctrl for a dash. Enter adds a space and Backspace deletes.") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RawText((typer.pattern.ifEmpty { " " }).replace('.', '·').replace('-', '–') + if (typer.last.isNotEmpty() && typer.pattern.isEmpty()) "   → ${typer.last}" else "",
                    Modifier.weight(1f), fontFamily = FontFamily.Monospace, fontSize = 20.sp)
                RawText("${typer.keying.wpm} " + tr("wpm") + "  ", fontSize = 12.sp)
                Text("Sound", fontSize = 12.sp)
                Switch(keySound, { keySound = it }, Modifier.padding(start = 6.dp))
            }
            Box(
                Modifier.fillMaxWidth().height(110.dp).clip(RoundedCornerShape(14.dp))
                    .background(if (down) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primaryContainer)
                    .then(if (focused) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(14.dp)) else Modifier)
                    .focusRequester(keyFocus).onFocusChanged { focused = it.isFocused }.focusable()
                    .onKeyEvent { e ->
                        val isDown = e.type == KeyEventType.KeyDown
                        // Macs have Option on both sides but usually only a left Control, so the paddles use Option there.
                        val dotKey = if (Install.isMacOS) Key.AltLeft else Key.CtrlLeft
                        val dashKey = if (Install.isMacOS) Key.AltRight else Key.CtrlRight
                        when (e.key) {
                            Key.Spacebar -> { if (isDown) keyDown() else keyUp(); true }
                            Key.LeftBracket, Key.Period, dotKey -> { if (isDown) element(MorseElement.Dot, 1); true }
                            Key.RightBracket, Key.Minus, dashKey -> { if (isDown) element(MorseElement.Dash, 3); true }
                            Key.Enter -> { if (isDown) element(MorseElement.Space); true }
                            Key.Backspace -> { if (isDown) element(MorseElement.Backspace); true }
                            else -> false
                        }
                    }
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown()
                            runCatching { keyFocus.requestFocus() }
                            keyDown()
                            waitForUpOrCancellation()
                            keyUp()
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(if (focused) "Space: tap for a dot, hold for a dash" else "Click here, then key with Space or the mouse",
                    color = if (down) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onPrimaryContainer)
            }
            Box(Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(12.dp)) {
                if (typed.isEmpty()) Text("What you key shows up here.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                else RawText(typed, style = MaterialTheme.typography.titleMedium)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(enabled = typed.isNotBlank(), onClick = { typer.finishLetter(); clip.setText(AnnotatedString(typed.trim())) }) { Text("Copy") }
                TextButton(enabled = typed.isNotBlank(), onClick = { typer.finishLetter(); text = typed.trim(); morse = MorseCodec.encode(text) }) { Text("Translate it") }
                TextButton(enabled = typed.isNotEmpty(), onClick = { typer.cancel(); typed = "" }) { Text("Clear") }
            }
        }

        SectionCard("Letters and numbers") {
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789".forEach { c ->
                    Row(Modifier.width(96.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        RawText("$c", Modifier.width(18.dp), fontWeight = FontWeight.Bold)
                        RawText(MorseCodec.encode("$c").replace('.', '·').replace('-', '–'), fontFamily = FontFamily.Monospace)
                    }
                }
            }
        }
    }
}
