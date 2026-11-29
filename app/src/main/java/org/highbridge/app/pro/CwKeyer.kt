// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.pro

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.sin

/** A 700 Hz sidetone for the straight key, plus timing-based decoding of what was keyed. */
class CwKeyer(private val toneHz: Double = 700.0) {
    private val rate = 44_100
    private val track: AudioTrack
    init {
        val cycle = (rate / toneHz).toInt() * 20
        val samples = ShortArray(cycle) { i ->
            (sin(2 * PI * toneHz * i / rate) * 0.5 * Short.MAX_VALUE).toInt().toShort()
        }
        track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(samples.size * 2).build()
        track.write(samples, 0, samples.size)
        track.setLoopPoints(0, samples.size, -1)
    }
    fun keyDown() { runCatching { track.stop(); track.reloadStaticData(); track.play() } }
    fun keyUp() { runCatching { track.pause() } }
    fun release() { runCatching { track.release() } }

    /** Plays a text as Morse at [wpm] words per minute (PARIS timing). */
    suspend fun playText(text: String, wpm: Int = 15) {
        val unit = 1200L / wpm
        for (ch in MorseCodec.encode(text)) {
            when (ch) {
                '.' -> { keyDown(); kotlinx.coroutines.delay(unit); keyUp(); kotlinx.coroutines.delay(unit) }
                '-' -> { keyDown(); kotlinx.coroutines.delay(unit * 3); keyUp(); kotlinx.coroutines.delay(unit) }
                ' ' -> kotlinx.coroutines.delay(unit * 2)
                '/' -> kotlinx.coroutines.delay(unit * 4)
            }
        }
    }
}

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
