// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.pro

// Plain Kotlin (no Android APIs), so the Windows app shares it.

/** Turns key-down / key-up durations into dots, dashes and gaps, adapting to the operator's speed. */
class CwTimingDecoder {
    private val sb = StringBuilder()
    private var dotMs = 100.0

    fun onTone(durationMs: Long) {
        if (durationMs < dotMs * 2) { sb.append('.'); dotMs = dotMs * 0.8 + durationMs * 0.2 }
        else { sb.append('-'); dotMs = dotMs * 0.8 + (durationMs / 3.0) * 0.2 }
    }

    fun onGap(durationMs: Long) {
        when {
            durationMs > dotMs * 5 -> if (!sb.endsWith(" / ")) sb.append(" / ")
            durationMs > dotMs * 2 -> if (!sb.endsWith(" ")) sb.append(' ')
        }
    }

    val morse: String get() = sb.toString().trim()
    val text: String get() = MorseCodec.decode(morse.replace(" / ", " / "))
    fun clear() { sb.setLength(0) }
}

/**
 * Typing with a Morse key: each press becomes a dot or a dash (adapting to your speed), a short pause
 * ends the letter and a longer pause ends the word. Works with one big key or separate dot and dash buttons.
 */
class MorseKeying(startDotMs: Double = 120.0) {
    var dotMs = startDotMs; private set
    private val letter = StringBuilder()
    val pattern: String get() = letter.toString()
    val wpm: Int get() = (1200 / dotMs).toInt().coerceIn(3, 60)
    val letterGapMs: Long get() = (dotMs * 3).toLong().coerceIn(250, 1500)
    val wordGapMs: Long get() = (dotMs * 7).toLong().coerceIn(700, 3500)

    /** A key press of [ms]: short is a dot, long is a dash. */
    fun press(ms: Long): Char {
        val c = if (ms < dotMs * 2) '.' else '-'
        dotMs = (dotMs * 0.8 + (if (c == '.') ms.toDouble() else ms / 3.0) * 0.2).coerceIn(40.0, 400.0)
        letter.append(c)
        return c
    }

    fun add(c: Char) { if (c == '.' || c == '-') letter.append(c) }

    /** Ends the letter being keyed and returns it ("?" if the pattern isn't a letter), or null if nothing was keyed. */
    fun finishLetter(): String? {
        if (letter.isEmpty()) return null
        val out = MorseCodec.decode(letter.toString()).ifBlank { "?" }
        letter.setLength(0)
        return out
    }

    fun clearLetter() = letter.setLength(0)
}

/**
 * Morse as written by [MorseCodec.encode] (dots, dashes, spaces between letters, / between words) turned into
 * on/off steps in milliseconds at [wpm] words a minute, using standard PARIS timing: a dash is three dots,
 * one dot of silence inside a letter, three between letters and seven between words.
 */
fun morseSteps(morse: String, wpm: Int): List<Pair<Boolean, Long>> {
    val unit = 1200L / wpm.coerceIn(3, 60)
    val out = mutableListOf<Pair<Boolean, Long>>()
    fun off(units: Int) {
        if (out.isNotEmpty() && !out.last().first) out[out.lastIndex] = false to (out.last().second + units * unit) else out += false to units * unit
    }
    val words = morse.split('/').map { w -> w.trim().split(Regex("\\s+")).filter { l -> l.any { it == '.' || it == '-' } } }.filter { it.isNotEmpty() }
    words.forEachIndexed { wi, letters ->
        letters.forEachIndexed { li, letter ->
            letter.filter { it == '.' || it == '-' }.forEach { c -> out += true to (if (c == '.') unit else unit * 3); off(1) }
            if (li < letters.lastIndex) off(2)
        }
        if (wi < words.lastIndex) off(6)
    }
    if (out.isNotEmpty() && !out.last().first) out.removeAt(out.lastIndex)
    return out
}
