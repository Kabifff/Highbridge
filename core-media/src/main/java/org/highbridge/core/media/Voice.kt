// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.core.media

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.coroutines.coroutineContext

/** Records 8 kHz mono PCM for Codec2 and plays decoded voice notes back. */
object VoiceIO {
    const val SAMPLE_RATE = 8000
    /** Longest voice note: 20 s at 1200 bps is 3 KB, about 22 LoRa frames. */
    const val MAX_SECONDS = 20

    @SuppressLint("MissingPermission")
    suspend fun record(stopWhen: () -> Boolean, onLevel: (Float) -> Unit = {}): ShortArray = withContext(Dispatchers.IO) {
        val min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        var rec: AudioRecord? = null
        var started = false
        try {
            val r = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 3200))
            rec = r
            check(r.state == AudioRecord.STATE_INITIALIZED) { "Microphone not available" }
            val out = ArrayList<Short>(SAMPLE_RATE * MAX_SECONDS)
            val buf = ShortArray(320)
            r.startRecording(); started = true
            while (coroutineContext.isActive && !stopWhen() && out.size < SAMPLE_RATE * MAX_SECONDS) {
                val n = r.read(buf, 0, buf.size)
                if (n <= 0) continue
                var peak = 0
                for (i in 0 until n) { out.add(buf[i]); peak = maxOf(peak, kotlin.math.abs(buf[i].toInt())) }
                onLevel(peak / 32768f)
            }
            out.toShortArray()
        } finally {
            rec?.let { r -> try { if (started) r.stop() } finally { r.release() } }
        }
    }

    /** Push-to-talk: hands over [blockSamples] of audio at a time while recording, until [stopWhen]. */
    @SuppressLint("MissingPermission")
    suspend fun stream(stopWhen: () -> Boolean, blockSamples: Int = SAMPLE_RATE, maxSeconds: Int = 120, onLevel: (Float) -> Unit = {},
                       onBlock: suspend (ShortArray) -> Unit) = withContext(Dispatchers.IO) {
        val min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        var rec: AudioRecord? = null
        var started = false
        try {
            val r = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(min, blockSamples * 4))
            rec = r
            check(r.state == AudioRecord.STATE_INITIALIZED) { "Microphone not available" }
            val block = ShortArray(blockSamples)
            var fill = 0; var total = 0
            val buf = ShortArray(320)
            r.startRecording(); started = true
            while (coroutineContext.isActive && !stopWhen() && total < SAMPLE_RATE * maxSeconds) {
                val n = r.read(buf, 0, buf.size)
                if (n <= 0) continue
                var peak = 0
                for (i in 0 until n) {
                    block[fill++] = buf[i]; peak = maxOf(peak, kotlin.math.abs(buf[i].toInt()))
                    if (fill == blockSamples) { onBlock(block.copyOf()); fill = 0 }
                }
                total += n
                onLevel(peak / 32768f)
            }
            if (fill > SAMPLE_RATE / 4) onBlock(block.copyOf(fill - fill % 320))
        } finally {
            rec?.let { r -> try { if (started) r.stop() } finally { r.release() } }
        }
    }

    /** Plays live push-to-talk blocks one after another as they arrive, without gaps between them. */
    class LivePlayer {
        private val queue = kotlinx.coroutines.channels.Channel<ShortArray>(32)
        private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)
        init {
            scope.launch {
                var track: AudioTrack? = null
                try {
                    while (true) {
                        val first = kotlinx.coroutines.withTimeoutOrNull(4_000) { queue.receive() }
                        if (first == null) {
                            try { track?.stop() } finally { track?.release(); track = null }
                            continue
                        }
                        val t = track ?: AudioTrack.Builder()
                            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                            .setAudioFormat(AudioFormat.Builder().setSampleRate(SAMPLE_RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                            .setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(SAMPLE_RATE * 4).build().also { it.play(); track = it }
                        t.write(first, 0, first.size)
                    }
                } finally { track?.release() }
            }
        }
        fun enqueue(pcm: ShortArray) { queue.trySend(pcm) }
    }

    suspend fun play(pcm: ShortArray) = withContext(Dispatchers.IO) {
        if (pcm.isEmpty()) return@withContext
        var track: AudioTrack? = null
        try {
            val t = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(SAMPLE_RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(pcm.size * 2).build()
            track = t
            t.write(pcm, 0, pcm.size)
            t.play()
            kotlinx.coroutines.delay(pcm.size * 1000L / SAMPLE_RATE + 200)
        } finally {
            track?.release()
        }
    }

    /** Small header so the receiver knows which Codec2 mode was used: [mode] + codec2 bytes. */
    fun pack(mode: Int, encoded: ByteArray): ByteArray = byteArrayOf(mode.toByte()) + encoded
    fun unpack(data: ByteArray): Pair<Int, ByteArray> = (data.firstOrNull()?.toInt() ?: NativeCodec2.MODE_1200) to data.copyOfRange(minOf(1, data.size), data.size)

    /** Writes 16-bit mono PCM as a .wav so a voice note can be saved or shared. */
    fun toWav(pcm: ShortArray): ByteArray {
        val data = ByteArrayOutputStream()
        pcm.forEach { data.write(it.toInt() and 0xFF); data.write((it.toInt() shr 8) and 0xFF) }
        val d = data.toByteArray()
        val h = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray()).putInt(36 + d.size).put("WAVE".toByteArray()).put("fmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(1).putInt(SAMPLE_RATE).putInt(SAMPLE_RATE * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(d.size)
        return h.array() + d
    }
}
