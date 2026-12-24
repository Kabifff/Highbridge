// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.protocol.meshtastic

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * Meshtastic's WebSocket API (firmware 2.8.3 and later on ESP32 radios with Wi-Fi, and meshtasticd): one ToRadio or
 * FromRadio protobuf per binary WebSocket message, at `ws://radio/api/v1/ws` (or `wss://` behind a proper
 * certificate). Useful where only web ports get through, such as a meshtasticd reached through a reverse proxy.
 * A small RFC 6455 client, so no extra library is needed.
 */
class MeshtasticWebSocketLink(private val url: String) : MeshtasticLink {
    private val uri: URI = parse(url)
    override val name: String get() = uri.host + (if (uri.port > 0) ":${uri.port}" else "")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _frames = MutableSharedFlow<ByteArray>(extraBufferCapacity = 1024, onBufferOverflow = BufferOverflow.SUSPEND)
    override val frames: SharedFlow<ByteArray> = _frames
    private val _logs = MutableSharedFlow<String>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val logs: SharedFlow<String> = _logs
    private val _connected = MutableStateFlow(false)
    override val connected: StateFlow<Boolean> = _connected
    private var socket: Socket? = null
    private var out: OutputStream? = null
    private val writeLock = Mutex()
    private val rng = SecureRandom()

    override suspend fun open(): Unit = withContext(Dispatchers.IO) {
        val secure = uri.scheme.equals("wss", true)
        val port = if (uri.port > 0) uri.port else if (secure) 443 else 80
        val raw = Socket()
        try { handshake(raw, secure, port) } catch (e: Exception) { runCatching { raw.close() }; throw e }
    }

    private fun handshake(raw: Socket, secure: Boolean, port: Int) {
        raw.tcpNoDelay = true; raw.keepAlive = true; raw.soTimeout = 15_000
        raw.connect(InetSocketAddress(uri.host, port), 8_000)
        val s = if (secure) tls(raw, port) else raw
        val input = DataInputStream(s.getInputStream().buffered())
        val output = s.getOutputStream()
        val key = Base64.getEncoder().encodeToString(ByteArray(16).also { rng.nextBytes(it) })
        val path = (uri.rawPath?.ifBlank { null } ?: DEFAULT_PATH) + (uri.rawQuery?.let { "?$it" } ?: "")
        val hostHeader = uri.host + if ((secure && port != 443) || (!secure && port != 80)) ":$port" else ""
        output.write(("GET $path HTTP/1.1\r\nHost: $hostHeader\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
            "Sec-WebSocket-Key: $key\r\nSec-WebSocket-Version: 13\r\nUser-Agent: Highbridge\r\n\r\n").toByteArray(Charsets.ISO_8859_1))
        output.flush()
        val status = readLine(input)
        val headers = generateSequence { readLine(input).takeIf { it.isNotEmpty() } }.toList()
        if (!status.contains(" 101")) {
            error(if (status.contains(" 404")) "This radio has no WebSocket API. It needs Meshtastic firmware 2.8.3 or later with Wi-Fi on." else "The radio refused the connection ($status)")
        }
        val accept = headers.firstOrNull { it.startsWith("Sec-WebSocket-Accept:", true) }?.substringAfter(':')?.trim()
        check(accept == acceptFor(key)) { "The radio's WebSocket answer didn't check out" }
        s.soTimeout = 0
        socket = s; out = output
        _connected.value = true
        scope.launch {
            try { readLoop(input) } catch (_: Exception) { }
            _connected.value = false
        }
    }

    /** A bare SSLSocket accepts any trusted certificate, whoever it was issued to; this also checks that it's for this host. */
    private fun tls(raw: Socket, port: Int): Socket {
        val ssl = (javax.net.ssl.SSLSocketFactory.getDefault() as javax.net.ssl.SSLSocketFactory)
            .createSocket(raw, uri.host, port, true) as javax.net.ssl.SSLSocket
        ssl.sslParameters = ssl.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
        ssl.startHandshake()
        return ssl
    }

    private suspend fun readLoop(input: DataInputStream) {
        val message = ByteArrayOutputStream()
        var messageOp = 0
        while (scope.isActive) {
            val b0 = input.readUnsignedByte(); val b1 = input.readUnsignedByte()
            val fin = b0 and 0x80 != 0; val op = b0 and 0x0F
            var len = (b1 and 0x7F).toLong()
            if (len == 126L) len = input.readUnsignedShort().toLong() else if (len == 127L) len = input.readLong()
            require(len in 0..MAX_MESSAGE) { "WebSocket message too large" }
            val mask = if (b1 and 0x80 != 0) ByteArray(4).also { input.readFully(it) } else null
            val payload = ByteArray(len.toInt()).also { input.readFully(it) }
            if (mask != null) for (i in payload.indices) payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
            when (op) {
                0x8 -> { runCatching { send(0x8, ByteArray(0)) }; return }      // close
                0x9 -> send(0xA, payload)                                        // ping → pong
                0xA -> {}
                0x0, 0x1, 0x2 -> {
                    if (op != 0) { message.reset(); messageOp = op }
                    message.write(payload)
                    require(message.size() <= MAX_MESSAGE) { "WebSocket message too large" }
                    if (fin) { if (messageOp == 0x2) _frames.emit(message.toByteArray()) else _logs.tryEmit(message.toString(Charsets.UTF_8)); message.reset() }
                }
            }
        }
    }

    override suspend fun send(toRadio: ByteArray) { send(0x2, toRadio) }

    /** One frame, masked as the protocol requires of clients. */
    private suspend fun send(op: Int, payload: ByteArray): Unit = withContext(Dispatchers.IO) {
        val bytes = frame(op, payload)
        writeLock.withLock { (out ?: error("Not connected")).apply { write(bytes); flush() } }
        Unit
    }

    private fun frame(op: Int, payload: ByteArray): ByteArray {
        val head = ByteArrayOutputStream(14)
        head.write(0x80 or op)
        when {
            payload.size < 126 -> head.write(0x80 or payload.size)
            payload.size <= 0xFFFF -> { head.write(0x80 or 126); head.write(payload.size shr 8); head.write(payload.size and 0xFF) }
            else -> { head.write(0x80 or 127); for (i in 7 downTo 0) head.write(((payload.size.toLong() shr (8 * i)) and 0xFF).toInt()) }
        }
        val mask = ByteArray(4).also { rng.nextBytes(it) }
        head.write(mask)
        val body = ByteArray(payload.size) { (payload[it].toInt() xor mask[it % 4].toInt()).toByte() }
        return head.toByteArray() + body
    }

    override fun close() {
        // A polite goodbye if the line is still up; best effort, without waiting on anything.
        if (_connected.value) runCatching { out?.apply { write(frame(0x8, ByteArray(0))); flush() } }
        _connected.value = false
        runCatching { socket?.close() }
        scope.cancel()
    }

    companion object {
        const val DEFAULT_PATH = "/api/v1/ws"
        private const val MAX_MESSAGE = 1L shl 20
        private const val GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"

        /** True for text that names a WebSocket address (ws:// or wss://). */
        fun isWebSocketAddress(text: String) = text.trim().let { it.startsWith("ws://", true) || it.startsWith("wss://", true) }

        /** "ws://192.168.1.50" or "wss://host/api/v1/ws"; the path defaults to the firmware's. */
        fun parse(text: String): URI {
            val u = runCatching { URI(text.trim()) }.getOrElse { throw IllegalArgumentException("That isn't a WebSocket address. Write it like ws://192.168.1.50") }
            require(u.scheme.equals("ws", true) || u.scheme.equals("wss", true)) { "A WebSocket address starts with ws:// or wss://" }
            require(!u.host.isNullOrBlank()) { "The address needs the radio's name or IP address after ws://" }
            return u
        }

        internal fun acceptFor(key: String): String =
            Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest((key + GUID).toByteArray(Charsets.ISO_8859_1)))

        private fun readLine(input: InputStream): String {
            val sb = StringBuilder()
            while (true) {
                val c = input.read()
                if (c < 0) error("The radio closed the connection")
                if (c == '\n'.code) return sb.toString().trimEnd('\r')
                sb.append(c.toChar())
                require(sb.length < 4096) { "The radio's answer was too long" }
            }
        }
    }
}
