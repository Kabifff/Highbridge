// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.radio

import android.content.Context
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.concurrent.atomic.AtomicInteger

/** Reads short texts aloud with the phone's own voice. Starts the voice only when there's something to say. */
class Speaker(private val ctx: Context) {
    private var tts: TextToSpeech? = null
    private var ready = false
    private val early = ArrayDeque<String>()
    private val waiting = AtomicInteger()
    private var n = 0

    /** Drops the text when several are already waiting, so a busy channel can't leave it talking for minutes. */
    @Synchronized fun speak(text: String) {
        if (ready) { say(text); return }
        if (early.size < 5) early += text
        if (tts == null) tts = TextToSpeech(ctx) { status -> started(status == TextToSpeech.SUCCESS) }
    }

    @Synchronized private fun started(ok: Boolean) {
        val t = tts
        if (!ok || t == null) { early.clear(); tts = null; return }
        t.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) { waiting.decrementAndGet() }
            @Deprecated("Deprecated in Java") override fun onError(id: String?) { waiting.decrementAndGet() }
        })
        ready = true
        while (early.isNotEmpty()) say(early.removeFirst())
    }

    private fun say(text: String) {
        if (waiting.get() >= 5) return
        waiting.incrementAndGet()
        if (tts?.speak(text, TextToSpeech.QUEUE_ADD, null, "hb${n++}") != TextToSpeech.SUCCESS) waiting.decrementAndGet()
    }
}
