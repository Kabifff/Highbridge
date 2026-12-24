// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.protocol.meshtastic

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import org.highbridge.core.protocol.link.StreamLink
import java.io.ByteArrayOutputStream

/** Moves whole ToRadio / FromRadio protobufs to and from a Meshtastic radio. */
interface MeshtasticLink {
    val name: String
    val frames: SharedFlow<ByteArray>
    val logs: SharedFlow<String>
    /** False once the Bluetooth link or USB port goes away. */
    val connected: kotlinx.coroutines.flow.StateFlow<Boolean>
    suspend fun open()
    suspend fun send(toRadio: ByteArray)
    /** Called after want_config is sent; BLE needs to start draining FromRadio. */
    suspend fun afterWantConfig() {}
    fun close()
}

/** Meshtastic over USB serial: each protobuf is framed as 0x94 0xC3 len_hi len_lo payload. Other bytes are debug log text. */
class MeshtasticSerialLink(private val stream: StreamLink) : MeshtasticLink {
    override val name: String get() = stream.name
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _frames = MutableSharedFlow<ByteArray>(extraBufferCapacity = 1024, onBufferOverflow = BufferOverflow.SUSPEND)
    override val frames: SharedFlow<ByteArray> = _frames
    private val _logs = MutableSharedFlow<String>(extraBufferCapacity = 256, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val logs: SharedFlow<String> = _logs
    override val connected get() = stream.isOpen
    /** Whole frames found in the bytes just read, waiting to be passed on in the order they came. */
    private val ready = ArrayList<ByteArray>()
    private val deframer = StreamDeframer({ ready.add(it) }, { _logs.tryEmit(it) })

    override suspend fun open() {
        if (!stream.isOpen.value) stream.open().getOrThrow()
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            stream.incoming.collect { chunk ->
                chunk.forEach { deframer.feed(it) }
                ready.forEach { _frames.emit(it) }
                ready.clear()
            }
        }
        // Wake a sleeping radio and make it drop any half-received frame.
        stream.write(ByteArray(32) { START2.toByte() })
    }

    override suspend fun send(toRadio: ByteArray) { stream.write(frame(toRadio)).getOrThrow() }
    override fun close() { scope.cancel(); stream.close() }

    companion object {
        const val START1 = 0x94
        const val START2 = 0xC3
        const val MAX_LEN = 512
        fun frame(payload: ByteArray): ByteArray {
            require(payload.size <= MAX_LEN) { "Meshtastic frame too large" }
            return byteArrayOf(START1.toByte(), START2.toByte(), (payload.size shr 8).toByte(), payload.size.toByte()) + payload
        }
    }
}

/** Splits a serial byte stream into Meshtastic frames, passing stray printable text through as log lines. */
class StreamDeframer(private val onFrame: (ByteArray) -> Unit, private val onLog: (String) -> Unit) {
    private var state = 0
    private var len = 0
    private val buf = ByteArrayOutputStream()
    private val line = StringBuilder()

    fun feed(b: Byte) {
        val v = b.toInt() and 0xFF
        when (state) {
            0 -> if (v == MeshtasticSerialLink.START1) state = 1 else logChar(v)
            1 -> state = when (v) {
                MeshtasticSerialLink.START2 -> 2
                MeshtasticSerialLink.START1 -> 1 // a stray first byte; this one may start the real frame
                else -> { logChar(v); 0 }
            }
            2 -> { len = v shl 8; state = 3 }
            3 -> {
                len = len or v
                if (len == 0 || len > MeshtasticSerialLink.MAX_LEN) state = 0 else { buf.reset(); state = 4 }
            }
            4 -> {
                buf.write(v)
                if (buf.size() == len) { onFrame(buf.toByteArray()); state = 0 }
            }
        }
    }

    private fun logChar(v: Int) {
        when {
            v == '\n'.code -> { if (line.isNotBlank()) onLog(line.toString().trimEnd()); line.setLength(0) }
            v == '\r'.code -> {}
            v in 0x20..0x7E || v == '\t'.code -> { line.append(v.toChar()); if (line.length > 500) { onLog(line.toString()); line.setLength(0) } }
        }
    }
}

/**
 * The start of [s] that fits in [maxBytes] of UTF-8, never ending in half a character. The firmware's limits on names
 * and descriptions are bytes, and it refuses a message that breaks one.
 */
internal fun fitBytes(s: String, maxBytes: Int): String {
    var used = 0
    var i = 0
    while (i < s.length) {
        val pair = s[i].isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate()
        used += when { pair -> 4; s[i].code < 0x80 -> 1; s[i].code < 0x800 -> 2; else -> 3 }
        if (used > maxBytes) return s.substring(0, i)
        i += if (pair) 2 else 1
    }
    return s
}
