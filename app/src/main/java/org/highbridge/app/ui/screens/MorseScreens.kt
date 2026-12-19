// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui.screens

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.highbridge.app.HighbridgeApp
import org.highbridge.app.LocalNav
import org.highbridge.app.pro.CwKeyer
import org.highbridge.app.pro.MorseCodec
import org.highbridge.app.pro.morseSteps
import org.highbridge.app.ui.ButtonAction
import org.highbridge.app.ui.HbCard
import org.highbridge.app.ui.HbHeader
import org.highbridge.app.ui.MorseElement
import org.highbridge.app.ui.MorseTyper
import org.highbridge.app.ui.PhoneButton
import org.highbridge.app.ui.PhoneButtons
import org.highbridge.app.ui.tr

/** The camera flash as a light for sending Morse. Turning the torch on needs no camera permission. */
private class Torch(ctx: Context) {
    private val cm = ctx.getSystemService(CameraManager::class.java)
    val id: String? = runCatching {
        cm?.cameraIdList?.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
    }.getOrNull()
    fun set(on: Boolean) { id?.let { runCatching { cm?.setTorchMode(it, on) } } }
}

/** Typed Morse made tidy: the dot and dash look-alikes people paste become . and -. */
private fun cleanMorse(s: String) = s.map { when (it) { '·', '•', '∙' -> '.'; '–', '—', '_', '−' -> '-'; else -> it } }.filter { it in ".-/ " }.joinToString("")

/** Morse code: a translator both ways, playback as sound, light or vibration, and a key you tap or hold. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MorseScreen() {
    val app = HighbridgeApp.instance
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val clip = LocalClipboardManager.current
    var text by rememberSaveable { mutableStateOf("") }
    var morse by rememberSaveable { mutableStateOf("") }
    var wpm by rememberSaveable { mutableIntStateOf(15) }
    var sound by rememberSaveable { mutableStateOf(true) }
    var light by rememberSaveable { mutableStateOf(false) }
    var buzz by rememberSaveable { mutableStateOf(false) }
    var playJob by remember { mutableStateOf<Job?>(null) }
    val tone = remember { CwKeyer() }
    val torch = remember { Torch(ctx) }
    val vibrator = remember { ctx.getSystemService(Vibrator::class.java) }

    var typed by rememberSaveable { mutableStateOf("") }
    val typer = remember {
        MorseTyper(scope, onText = { add -> typed = if (add == " " && (typed.isEmpty() || typed.endsWith(" "))) typed else typed + add },
            onBackspace = { typed = typed.dropLast(1) })
    }
    var down by remember { mutableStateOf(false) }
    var keySound by rememberSaveable { mutableStateOf(true) }

    // Morse keyed on the phone's buttons lands here when no chat is open.
    DisposableEffect(Unit) {
        PhoneButtons.listeners.incrementAndGet()
        onDispose { PhoneButtons.listeners.decrementAndGet(); typer.cancel(); playJob?.cancel(); tone.release(); torch.set(false) }
    }
    LaunchedEffect(Unit) { for (e in PhoneButtons.elements) typer.handle(e) }
    val buttonsRaw by app.prefs.phoneButtons.collectAsState()
    val morseButtons = PhoneButtons.parse(buttonsRaw).filterValues { it.morse }

    fun play() {
        playJob?.cancel()
        val steps = morseSteps(morse, wpm)
        playJob = scope.launch {
            try {
                for ((on, ms) in steps) {
                    if (!on) { delay(ms); continue }
                    if (sound) tone.keyDown()
                    if (light) torch.set(true)
                    if (buzz) runCatching { vibrator?.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE)) }
                    delay(ms)
                    tone.keyUp(); torch.set(false)
                }
            } finally { tone.keyUp(); torch.set(false); playJob = null }
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        HbHeader(tr("Morse code"), tr("Translate, play and key Morse"), onBack = { nav.popBackStack() })
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            HbCard {
                Text(tr("Translate"), fontWeight = FontWeight.Bold)
                Text(tr("Type words to see the Morse, or type Morse to read it."), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(text, { text = it.take(500); morse = MorseCodec.encode(text) }, Modifier.fillMaxWidth(), label = { Text(tr("Text")) })
                OutlinedTextField(morse, { morse = cleanMorse(it).take(2000); text = MorseCodec.decode(morse) }, Modifier.fillMaxWidth(),
                    label = { Text(tr("Morse (. and -, a space between letters, / between words)")) }, textStyle = TextStyle(fontFamily = FontFamily.Monospace))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { clip.setText(AnnotatedString(morse)) }, enabled = morse.isNotBlank()) { Text(tr("Copy Morse")) }
                    TextButton(onClick = { clip.setText(AnnotatedString(text)) }, enabled = text.isNotBlank()) { Text(tr("Copy text")) }
                    TextButton(onClick = { text = ""; morse = "" }, enabled = text.isNotEmpty() || morse.isNotEmpty()) { Text(tr("Clear")) }
                }
                Text(tr("Speed"))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(5, 10, 15, 20, 25).forEach { w -> FilterChip(wpm == w, { wpm = w }, { Text("$w " + tr("wpm")) }) }
                }
                Text(tr("Play it as"))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(sound, { sound = !sound }, { Text(tr("Sound")) })
                    if (torch.id != null) FilterChip(light, { light = !light }, { Text(tr("Flashlight")) })
                    if (vibrator?.hasVibrator() == true) FilterChip(buzz, { buzz = !buzz }, { Text(tr("Vibration")) })
                }
                if (playJob == null) Button(onClick = { play() }, enabled = morse.isNotBlank() && (sound || light || buzz)) { Text(tr("Play")) }
                else OutlinedButton(onClick = { playJob?.cancel() }) { Text(tr("Stop")) }
            }

            HbCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("Key it"), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Text("${typer.keying.wpm} " + tr("wpm") + "  ", fontSize = 12.sp)
                    Text(tr("Sound"), fontSize = 12.sp)
                    Switch(keySound, { keySound = it }, Modifier.padding(start = 4.dp))
                }
                Text(tr("Tap for a dot, hold for a dash. A short pause ends the letter, a longer one adds a space."),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text((typer.pattern.ifEmpty { " " }).replace('.', '·').replace('-', '–') + if (typer.last.isNotEmpty() && typer.pattern.isEmpty()) "   → ${typer.last}" else "",
                    fontFamily = FontFamily.Monospace, fontSize = 20.sp)
                Box(
                    Modifier.fillMaxWidth().height(110.dp).clip(RoundedCornerShape(16.dp))
                        .background(if (down) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primaryContainer)
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                awaitFirstDown()
                                typer.handle(MorseElement.KeyDown)
                                val t0 = System.currentTimeMillis()
                                down = true
                                if (keySound) tone.keyDown()
                                waitForUpOrCancellation()
                                tone.keyUp()
                                down = false
                                typer.handle(MorseElement.Press(System.currentTimeMillis() - t0))
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) { Text(tr("Tap for a dot, hold for a dash"), color = if (down) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onPrimaryContainer) }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    suspend fun beep(ms: Long) { if (keySound) { tone.keyDown(); delay(ms); tone.keyUp() } }
                    OutlinedButton(onClick = { typer.handle(MorseElement.Dot); scope.launch { beep(typer.keying.dotMs.toLong()) } }, Modifier.weight(1f)) { Text("•", fontSize = 22.sp) }
                    OutlinedButton(onClick = { typer.handle(MorseElement.Dash); scope.launch { beep((typer.keying.dotMs * 3).toLong()) } }, Modifier.weight(1f)) { Text("–", fontSize = 22.sp) }
                    OutlinedButton(onClick = { typer.handle(MorseElement.Space) }) { Text(tr("Space")) }
                    OutlinedButton(onClick = { typer.handle(MorseElement.Backspace) }) { Text("⌫") }
                }
                Box(Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(12.dp)) {
                    Text(typed.ifEmpty { tr("What you key shows up here.") }, style = MaterialTheme.typography.titleMedium,
                        color = if (typed.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { typer.finishLetter(); clip.setText(AnnotatedString(typed.trim())) }, enabled = typed.isNotBlank()) { Text(tr("Copy")) }
                    TextButton(onClick = { typer.finishLetter(); text = typed.trim(); morse = MorseCodec.encode(text) }, enabled = typed.isNotBlank()) { Text(tr("Translate it")) }
                    TextButton(onClick = { typer.cancel(); typed = "" }, enabled = typed.isNotEmpty()) { Text(tr("Clear")) }
                }
                if (morseButtons.isEmpty()) {
                    Text(tr("You can also key with the phone's volume buttons."), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = { nav.navigate("buttons") }) { Text(tr("Set up phone buttons")) }
                } else {
                    Text(tr("Keying with") + ": " + morseButtons.entries.joinToString { tr(it.key.title) + " (" + tr(it.value.title) + ")" },
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            HbCard {
                Text(tr("Letters and numbers"), fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ("ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789").forEach { c ->
                        Row(Modifier.width(92.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text("$c", fontWeight = FontWeight.Bold, modifier = Modifier.width(18.dp))
                            Text(MorseCodec.encode("$c").replace('.', '·').replace('-', '–'), fontFamily = FontFamily.Monospace)
                        }
                    }
                }
            }
        }
    }
}

/** Settings › Phone buttons: what the volume, headset and camera buttons do while Highbridge is open. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PhoneButtonsScreen() {
    val app = HighbridgeApp.instance
    val nav = LocalNav.current
    val p = app.prefs
    val raw by p.phoneButtons.collectAsState()
    val map = PhoneButtons.parse(raw)
    val sound by p.buttonMorseSound.collectAsState()
    val vibrate by p.buttonMorseVibrate.collectAsState()
    fun set(m: Map<PhoneButton, ButtonAction>) = p.setPhoneButtons(PhoneButtons.format(m))

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        HbHeader(tr("Phone buttons"), tr("New jobs for the volume and other buttons"), onBack = { nav.popBackStack() })
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(tr("These work while Highbridge is open on the screen. Choose Its usual job to give a button back to Android."),
                fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(tr(org.highbridge.app.ui.SOS_NOTE), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            HbCard {
                Text(tr("Quick setups"), fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { set(map + (PhoneButton.VOLUME_UP to ButtonAction.MORSE_KEY) + (PhoneButton.VOLUME_DOWN to ButtonAction.BACK)) }) { Text(tr("Morse key and back")) }
                    OutlinedButton(onClick = { set(map + (PhoneButton.VOLUME_UP to ButtonAction.MORSE_DOT) + (PhoneButton.VOLUME_DOWN to ButtonAction.MORSE_DASH)) }) { Text(tr("Dot and dash paddles")) }
                    OutlinedButton(onClick = { set(emptyMap()) }, enabled = map.isNotEmpty()) { Text(tr("Back to normal")) }
                }
            }
            PhoneButton.entries.forEach { b ->
                HbCard {
                    Text(tr(b.title), fontWeight = FontWeight.Bold)
                    if (b.hint.isNotEmpty()) Text(tr(b.hint), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    ActionPicker(map[b] ?: ButtonAction.NORMAL) { a -> set(map + (b to a)) }
                }
            }
            HbCard {
                Text(tr("Morse keying"), fontWeight = FontWeight.Bold)
                Row(verticalAlignment = Alignment.CenterVertically) { Text(tr("Sound while keying"), Modifier.weight(1f)); Switch(sound, { p.setButtonMorseSound(it) }) }
                Row(verticalAlignment = Alignment.CenterVertically) { Text(tr("Vibrate while keying"), Modifier.weight(1f)); Switch(vibrate, { p.setButtonMorseVibrate(it) }) }
                Text(tr("Morse keyed on these buttons goes into the chat you have open. If no chat is open, Morse code opens to catch it."),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { nav.navigate("morse") }) { Text(tr("Try it in Morse code")) }
            }
            HbCard {
                Text(tr("The power button"), fontWeight = FontWeight.Bold)
                Text(tr("Android keeps the power button for itself, so no app can change what it does. On Samsung phones you can make a double press of the side button open Highbridge: Settings › Advanced features › Side button."),
                    fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun ActionPicker(current: ButtonAction, onPick: (ButtonAction) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }, Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text(tr(current.title))
                if (current.hint.isNotEmpty()) Text(tr(current.hint), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("▾")
        }
        DropdownMenu(open, { open = false }) {
            ButtonAction.entries.forEach { a ->
                DropdownMenuItem(text = {
                    Column {
                        Text(tr(a.title), fontWeight = if (a == current) FontWeight.Bold else FontWeight.Normal)
                        if (a.hint.isNotEmpty()) Text(tr(a.hint), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }, onClick = { open = false; onPick(a) })
            }
        }
    }
}
