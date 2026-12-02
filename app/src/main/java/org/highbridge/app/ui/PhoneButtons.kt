// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui

import android.content.Context
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.KeyEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.highbridge.app.data.Prefs
import org.highbridge.app.pro.CwKeyer
import java.util.concurrent.atomic.AtomicInteger

/** A phone button Highbridge can give a new job. Android keeps the power button for itself. */
enum class PhoneButton(val title: String, val hint: String, vararg val keyCodes: Int) {
    VOLUME_UP("Volume up", "Also what most Bluetooth camera remotes send", KeyEvent.KEYCODE_VOLUME_UP),
    VOLUME_DOWN("Volume down", "", KeyEvent.KEYCODE_VOLUME_DOWN),
    HEADSET("Headset button", "The button on a wired headset", KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE),
    CAMERA("Camera button", "Only on phones that have one", KeyEvent.KEYCODE_CAMERA),
}

/** What a phone button can do. [holdMs] > 0 means it only happens after holding that long, so a bump can't trigger it. */
enum class ButtonAction(val title: String, val hint: String, val holdMs: Long = 0, val morse: Boolean = false) {
    NORMAL("Its usual job", "Volume, music and so on, as Android normally does"),
    MORSE_KEY("Morse key", "Tap for a dot, hold for a dash", morse = true),
    MORSE_DOT("Morse dot", "Each press is a dot. Pair it with a dash button.", morse = true),
    MORSE_DASH("Morse dash", "Each press is a dash. Pair it with a dot button.", morse = true),
    MORSE_SPACE("Morse space", "Ends the word now instead of waiting", morse = true),
    MORSE_BACKSPACE("Morse delete", "Removes the letter being keyed, or the last character", morse = true),
    BACK("Go back", "Same as Android's back button"),
    OPEN_MORSE("Open Morse code", "The Morse translator and key"),
    OPEN_MAP("Open the map", ""),
    CHECK_IN("Send a check-in (hold 1 second)", "\"OK\" with your location on every connected radio", holdMs = 1_000),
    SOS("Send SOS (hold 3 seconds)", "To everyone on the mesh. It doesn't call 911.", holdMs = 3_000),
}

/**
 * Gives the phone's buttons new jobs while Highbridge is on screen (Settings › Phone buttons).
 * MainActivity hands every key event here first. Morse presses go to [elements]: the open chat's Morse key or the
 * Morse code screen reads them, and if neither is open the Morse code screen opens to catch them.
 */
object PhoneButtons {
    interface Host {
        fun back()
        fun open(route: String)
        fun say(message: String)
        fun send(sos: Boolean)
    }

    val elements = Channel<MorseElement>(Channel.UNLIMITED)
    /** Screens reading [elements] right now. */
    val listeners = AtomicInteger(0)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var tone: CwKeyer? = null
    private var holdJob: Job? = null

    fun parse(s: String): Map<PhoneButton, ButtonAction> = s.split(',').mapNotNull { kv ->
        val (b, a) = kv.split(':').takeIf { it.size == 2 } ?: return@mapNotNull null
        val button = runCatching { PhoneButton.valueOf(b) }.getOrNull() ?: return@mapNotNull null
        val action = runCatching { ButtonAction.valueOf(a) }.getOrNull() ?: return@mapNotNull null
        button to action
    }.toMap()

    fun format(m: Map<PhoneButton, ButtonAction>): String = m.filterValues { it != ButtonAction.NORMAL }.entries.joinToString(",") { "${it.key.name}:${it.value.name}" }

    fun buttonFor(keyCode: Int): PhoneButton? = PhoneButton.entries.firstOrNull { keyCode in it.keyCodes }

    /** True if the event was used (so Android shouldn't also change the volume). */
    fun onKey(ctx: Context, prefs: Prefs, e: KeyEvent, host: Host): Boolean {
        val button = buttonFor(e.keyCode) ?: return false
        val action = parse(prefs.phoneButtons.value)[button] ?: return false
        if (action == ButtonAction.NORMAL) return false
        when (e.action) {
            KeyEvent.ACTION_DOWN -> if (e.repeatCount == 0) down(ctx, prefs, action, host)
            KeyEvent.ACTION_UP -> if (!e.isCanceled) up(ctx, prefs, action, e.eventTime - e.downTime, host) else stopFeedback(ctx)
        }
        return true
    }

    private fun down(ctx: Context, prefs: Prefs, a: ButtonAction, host: Host) {
        when (a) {
            ButtonAction.MORSE_KEY -> { emit(MorseElement.KeyDown, host); startFeedback(ctx, prefs, 10_000) }
            ButtonAction.MORSE_DOT -> { emit(MorseElement.Dot, host); pulse(ctx, prefs, 90) }
            ButtonAction.MORSE_DASH -> { emit(MorseElement.Dash, host); pulse(ctx, prefs, 270) }
            ButtonAction.MORSE_SPACE -> { emit(MorseElement.Space, host); tick(ctx, prefs) }
            ButtonAction.MORSE_BACKSPACE -> { emit(MorseElement.Backspace, host); tick(ctx, prefs) }
            ButtonAction.CHECK_IN, ButtonAction.SOS -> {
                holdJob?.cancel()
                holdJob = scope.launch {
                    delay(a.holdMs)
                    vibrate(ctx, 400)
                    host.send(sos = a == ButtonAction.SOS)
                }
            }
            else -> {}
        }
    }

    private fun up(ctx: Context, prefs: Prefs, a: ButtonAction, heldMs: Long, host: Host) {
        when (a) {
            ButtonAction.MORSE_KEY -> { stopFeedback(ctx); emit(MorseElement.Press(heldMs), host) }
            ButtonAction.BACK -> host.back()
            ButtonAction.OPEN_MORSE -> host.open("morse")
            ButtonAction.OPEN_MAP -> host.open("map")
            ButtonAction.CHECK_IN, ButtonAction.SOS -> if (heldMs < a.holdMs) {
                holdJob?.cancel()
                host.say(if (a == ButtonAction.SOS) tr("Hold for 3 seconds to send SOS") else tr("Hold for 1 second to check in"))
            }
            else -> {}
        }
    }

    private fun emit(e: MorseElement, host: Host) {
        if (listeners.get() == 0) host.open("morse")
        elements.trySend(e)
    }

    // ---- feedback: a sidetone and/or vibration for as long as the key is down

    private fun startFeedback(ctx: Context, prefs: Prefs, maxMs: Long) {
        if (prefs.buttonMorseSound.value) runCatching { (tone ?: CwKeyer(650.0).also { tone = it }).keyDown() }
        if (prefs.buttonMorseVibrate.value) vibrate(ctx, maxMs)
    }

    private fun stopFeedback(ctx: Context) {
        runCatching { tone?.keyUp() }
        runCatching { ctx.getSystemService(Vibrator::class.java)?.cancel() }
    }

    private fun pulse(ctx: Context, prefs: Prefs, ms: Long) {
        if (prefs.buttonMorseVibrate.value) vibrate(ctx, ms)
        if (prefs.buttonMorseSound.value) scope.launch { runCatching { (tone ?: CwKeyer(650.0).also { tone = it }).keyDown() }; delay(ms); runCatching { tone?.keyUp() } }
    }

    private fun tick(ctx: Context, prefs: Prefs) { if (prefs.buttonMorseVibrate.value) vibrate(ctx, 30) }

    private fun vibrate(ctx: Context, ms: Long) = runCatching {
        ctx.getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
    }
}
