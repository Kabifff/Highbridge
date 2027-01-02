// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.protocol.meshtastic

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.DataInputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * A small MQTT 3.1.1 client (QoS 0) for Meshtastic's "client proxy": a radio without its own internet
 * hands MQTT messages to the phone, which talks to the broker for it.
 */
class MqttProxy(
    private val scope: CoroutineScope,
    private val toRadio: suspend (topic: String, payload: ByteArray, retained: Boolean) -> Unit,
    private val log: (String) -> Unit,
) {
    data class Config(val host: String, val port: Int, val tls: Boolean, val user: String, val pass: String, val clientId: String, val topics: List<String>)

    private val _status = MutableStateFlow("Off")
    val status: StateFlow<String> = _status
    private var job: Job? = null
    /** The connected session's socket and stream; null between sessions. */
    @Volatile private var socket: Socket? = null
    @Volatile private var out: OutputStream? = null
    /** Bumped by stop(), so a session that was still connecting when stopped can't take over. */
    private val generation = java.util.concurrent.atomic.AtomicInteger(0)
    private val lock = Mutex()

    fun start(c: Config) {
        stop()
        val gen = generation.get()
        job = scope.launch(Dispatchers.IO) {
            var backoff = 5_000L
            while (isActive && gen == generation.get()) {
                val began = System.nanoTime()
                runCatching { session(c, gen) }.onFailure {
                    if (gen == generation.get()) { _status.value = "Disconnected: ${it.message}"; log("MQTT: ${it.message}") }
                }
                // A session that held for a while was fine, so the next outage starts with a short wait again.
                if (System.nanoTime() - began > 180_000_000_000L) backoff = 5_000L
                delay(backoff); backoff = minOf(backoff * 2, 120_000L)
            }
        }
    }

    fun stop() {
        generation.incrementAndGet()
        job?.cancel(); job = null
        val s = socket
        socket = null; out = null
        runCatching { s?.close() } // unblocks the session's read so it finishes
        _status.value = "Off"
    }

    /** A message the radio wants published. Dropped when no session is connected. */
    suspend fun publish(topic: String, payload: ByteArray, retained: Boolean) {
        val t = utf8(topic)
        lock.withLock {
            val o = out ?: return@withLock
            runCatching { o.write(packet(0x30 or (if (retained) 1 else 0), t + payload)); o.flush() }
                .onFailure { log("MQTT: publish failed: ${it.message}") }
        }
    }

    /** Desktop can supply its platform trust store before the first connection. */
    var tlsFactory: () -> SSLSocketFactory = { SSLSocketFactory.getDefault() as SSLSocketFactory }

    /**
     * A TLS connection to the broker that checks the certificate is for [host]. A bare SSLSocket only checks that the
     * certificate chains to a trusted CA, not whose it is, so without this anyone on the network path could present
     * their own valid certificate and read the login and the mesh traffic.
     */
    private fun tlsSocket(host: String, port: Int): Socket {
        val raw = Socket().apply { connect(InetSocketAddress(host, port), 10_000) }
        try {
            val ssl = tlsFactory().createSocket(raw, host, port, true) as SSLSocket
            ssl.sslParameters = ssl.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
            ssl.soTimeout = 10_000
            ssl.startHandshake()
            return ssl
        } catch (e: Exception) {
            runCatching { raw.close() }
            throw e
        }
    }

    private suspend fun session(c: Config, gen: Int) {
        _status.value = "Connecting to ${c.host}"
        var s: Socket? = null
        var ping: Job? = null
        try {
            // Everything up to the broker's OK uses this session's own socket; it's only shared
            // (for publish and ping) once the login worked and the session is still current.
            val sock = if (c.tls) tlsSocket(c.host, c.port)
                else Socket().also { s = it }.apply { connect(InetSocketAddress(c.host, c.port), 10_000) }
            s = sock
            sock.soTimeout = 15_000
            val o = sock.getOutputStream()
            val input = DataInputStream(sock.getInputStream())
            // CONNECT: protocol "MQTT" level 4, clean session, username/password if set, keep-alive 60 s.
            var flags = 0x02
            if (c.user.isNotEmpty()) flags = flags or 0x80
            if (c.pass.isNotEmpty()) flags = flags or 0x40
            var body = utf8("MQTT") + byteArrayOf(4, flags.toByte(), 0, 60) + utf8(c.clientId)
            if (c.user.isNotEmpty()) body += utf8(c.user)
            if (c.pass.isNotEmpty()) body += utf8(c.pass)
            o.write(packet(0x10, body)); o.flush()
            val (type, ack) = read(input)
            check(type shr 4 == 2 && ack.size >= 2 && ack[1].toInt() == 0) { "Broker refused the login (code ${ack.getOrNull(1)})" }
            // SUBSCRIBE to every topic, QoS 0.
            var sub = byteArrayOf(0, 1)
            c.topics.forEach { sub += utf8(it) + byteArrayOf(0) }
            o.write(packet(0x82, sub)); o.flush()
            lock.withLock {
                if (gen != generation.get()) return // stopped while connecting
                socket = sock; out = o
            }
            // The broker answers every ping (sent each 45 s), so a longer silence means the connection is dead.
            sock.soTimeout = 100_000
            _status.value = "Connected to ${c.host}"
            log("MQTT proxy connected to ${c.host}, ${c.topics.size} topics")
            ping = scope.launch(Dispatchers.IO) {
                while (isActive) { delay(45_000); lock.withLock { if (out === o) runCatching { o.write(byteArrayOf(0xC0.toByte(), 0)); o.flush() } } }
            }
            while (true) {
                val (t, p) = read(input)
                if (t shr 4 == 3 && p.size >= 2) { // PUBLISH
                    val tl = ((p[0].toInt() and 0xFF) shl 8) or (p[1].toInt() and 0xFF)
                    if (2 + tl > p.size) continue
                    val topic = String(p, 2, tl)
                    var i = 2 + tl
                    if ((t shr 1) and 3 > 0) i += 2 // packet id for QoS 1/2 (we subscribe at 0, but be safe)
                    if (i <= p.size) toRadio(topic, p.copyOfRange(i, p.size), t and 1 == 1)
                }
            }
        } finally {
            ping?.cancel()
            if (socket === s) { socket = null; out = null }
            runCatching { s?.close() }
        }
    }

    private fun read(input: DataInputStream): Pair<Int, ByteArray> {
        val type = input.readUnsignedByte()
        var mult = 1; var len = 0
        while (true) { val b = input.readUnsignedByte(); len += (b and 0x7F) * mult; if (b and 0x80 == 0) break; mult *= 128; check(mult < 128 * 128 * 128 * 128) }
        check(len <= MAX_PACKET) { "The broker sent a message of $len bytes, which is too large" }
        val p = ByteArray(len); input.readFully(p)
        return type to p
    }

    companion object {
        /** Meshtastic's public broker and its published shared login. */
        const val DEFAULT_HOST = "mqtt.meshtastic.org"
        const val DEFAULT_USER = "meshdev"
        const val DEFAULT_PASS = "large4cats"
        /** Mesh messages are a few hundred bytes; the length is the broker's word, so don't allocate just anything. */
        private const val MAX_PACKET = 1 shl 20

        fun utf8(s: String): ByteArray { val b = s.toByteArray(); return byteArrayOf((b.size shr 8).toByte(), b.size.toByte()) + b }
        fun packet(header: Int, body: ByteArray): ByteArray {
            var len = body.size
            val lenBytes = mutableListOf<Byte>()
            do { var d = len % 128; len /= 128; if (len > 0) d = d or 0x80; lenBytes += d.toByte() } while (len > 0)
            return byteArrayOf(header.toByte()) + lenBytes.toByteArray() + body
        }
    }
}
