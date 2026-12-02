// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.highbridge.app.pro.MorseKeying

// Plain Kotlin plus Compose state, shared by the Android and Windows apps.

/** One thing a Morse key did: a straight key going down and coming up, a paddle dot or dash, or a correction. */
sealed interface MorseElement {
    /** A straight key went down. Holds the letter open until it comes back up. */
    data object KeyDown : MorseElement
    /** A straight key came up after [ms]: short is a dot, long is a dash. */
    data class Press(val ms: Long) : MorseElement
    data object Dot : MorseElement
    data object Dash : MorseElement
    /** Ends the letter now and adds a space. */
    data object Space : MorseElement
    /** Drops the letter being keyed, or the last character typed. */
    data object Backspace : MorseElement
}

/**
 * Turns key presses into text as you key: a short pause ends the letter, a longer one adds a space.
 * The timing follows your speed. [onText] gets each letter (or a space); [onBackspace] asks to delete one character.
 */
class MorseTyper(private val scope: CoroutineScope, private val onText: (String) -> Unit, private val onBackspace: () -> Unit = {}) {
    val keying = MorseKeying()
    /** Dots and dashes of the letter being keyed. */
    var pattern by mutableStateOf(""); private set
    /** The last letter finished, to show next to the pattern. */
    var last by mutableStateOf(""); private set
    private var gapJob: Job? = null

    fun handle(e: MorseElement) {
        gapJob?.cancel()
        when (e) {
            MorseElement.KeyDown -> return
            is MorseElement.Press -> keying.press(e.ms)
            MorseElement.Dot -> keying.add('.')
            MorseElement.Dash -> keying.add('-')
            MorseElement.Space -> { finishLetter(); onText(" "); return }
            MorseElement.Backspace -> { if (keying.pattern.isNotEmpty()) { keying.clearLetter(); pattern = "" } else onBackspace(); return }
        }
        pattern = keying.pattern
        gapJob = scope.launch {
            delay(keying.letterGapMs)
            finishLetter()
            delay(keying.wordGapMs - keying.letterGapMs)
            onText(" ")
        }
    }

    /** Ends the letter being keyed right away (for Done or Send). */
    fun finishLetter() {
        gapJob?.cancel()
        keying.finishLetter()?.let { onText(it); last = it }
        pattern = ""
    }

    fun cancel() { gapJob?.cancel() }
}
