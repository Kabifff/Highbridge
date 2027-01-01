// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.highbridge.app.pro.WordPredictor
import org.highbridge.app.pro.csvCell
import org.highbridge.core.protocol.ConnectionState
import org.highbridge.core.protocol.link.StreamLink
import org.highbridge.core.protocol.link.TcpStreamLink
import org.highbridge.protocol.meshcore.MC
import org.highbridge.protocol.meshcore.MeshCoreLink
import org.highbridge.protocol.meshtastic.MeshtasticLink
import org.highbridge.protocol.meshtastic.MeshtasticRadio
import org.highbridge.protocol.meshtastic.MeshtasticSerialLink
import org.highbridge.protocol.meshtastic.MeshtasticWebSocketLink
import org.highbridge.protocol.meshtastic.MqttProxy
import org.highbridge.protocol.meshtastic.StreamDeframer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.meshtastic.proto.ModuleConfig
import java.io.DataInputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.security.KeyStore
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.TrustManagerFactory
import kotlin.concurrent.thread

/** The byte-level links to radios: order, resynchronising, and what's left behind when a radio goes away. */
class LinkTest {
    private class Bytes : StreamLink {
        override val name = "bytes"
        override val incoming = MutableSharedFlow<ByteArray>(extraBufferCapacity = 64)
        override val isOpen = MutableStateFlow(false)
        override suspend fun open() = runCatching { isOpen.value = true }
        override suspend fun write(data: ByteArray) = Result.success(Unit)
        override fun close() { isOpen.value = false }
    }

    private fun number(b: ByteArray) = (b[0].toInt() and 0xFF) or ((b[1].toInt() and 0xFF) shl 8)
    private fun numbered(n: Int) = byteArrayOf(n.toByte(), (n shr 8).toByte())

    @Test fun framesKeepTheirOrder() = runBlocking {
        val want = (0 until 2_000).toList()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val mtBytes = Bytes(); val mt = MeshtasticSerialLink(mtBytes); val gotMt = CopyOnWriteArrayList<Int>()
        scope.launch(start = CoroutineStart.UNDISPATCHED) { mt.frames.collect { gotMt += number(it) } }
        mt.open()
        val mcBytes = Bytes(); val mc = MeshCoreLink(mcBytes, isSerial = true); val gotMc = CopyOnWriteArrayList<Int>()
        scope.launch(start = CoroutineStart.UNDISPATCHED) { mc.frames.collect { gotMc += number(it) } }
        mc.open()
        want.chunked(100).forEach { part ->
            mtBytes.incoming.emit(part.map { MeshtasticSerialLink.frame(numbered(it)) }.reduce(ByteArray::plus))
            // Radio to app frames start with '>' where the app's own start with '<'.
            mcBytes.incoming.emit(part.map { MC.serialFrame(numbered(it)).also { f -> f[0] = '>'.code.toByte() } }.reduce(ByteArray::plus))
        }
        withTimeout(10_000) { while (gotMt.size < want.size || gotMc.size < want.size) delay(10) }
        assertEquals(want, gotMt.toList()); assertEquals(want, gotMc.toList())
        mt.close(); mc.close(); scope.cancel()
    }

    @Test fun aStrayStartByteDoesNotLoseTheFrame() {
        val got = mutableListOf<ByteArray>()
        val d = StreamDeframer({ got += it }, {})
        (byteArrayOf(MeshtasticSerialLink.START1.toByte()) + MeshtasticSerialLink.frame(byteArrayOf(1, 2, 3))).forEach { d.feed(it) }
        assertEquals(listOf(1, 2, 3), got.single().map { it.toInt() })
    }

    @Test fun wifiRadiosAreNotCalledUsb() {
        assertEquals("Wi-Fi", MeshCoreLink(TcpStreamLink("192.0.2.1", 5000), isSerial = true).transport)
        assertEquals("USB", MeshCoreLink(Bytes(), isSerial = true).transport)
    }

    @Test fun namesFitTheFirmwareInBytesAndKeepHamMode() = runBlocking {
        val fake = FakeMeshtastic(); val radio = MeshtasticRadio(fake)
        assertTrue(radio.connect("").isSuccess)
        assertTrue(radio.setOwnerName("é".repeat(30), "🛰️Sat").isSuccess)
        val u = fake.sent.last { it.second.set_owner != null }.second.set_owner!!
        assertEquals("é".repeat(12), u.long_name)   // Firmware 2.8.1 allows 25 bytes, two per é
        assertEquals("🛰", u.short_name)             // 4 bytes allowed
        assertTrue("licensed mode stays on", u.is_licensed)
        radio.disconnect()
    }

    /** A broker that accepts any login, then says nothing. */
    private class Broker : AutoCloseable {
        val server = ServerSocket(0, 5, InetAddress.getLoopbackAddress())
        @Volatile var logins = 0
        @Volatile var ended = 0
        init {
            thread(isDaemon = true) {
                runCatching {
                    while (true) {
                        val s = server.accept()
                        thread(isDaemon = true) {
                            runCatching {
                                val i = DataInputStream(s.getInputStream())
                                i.readUnsignedByte(); i.readFully(ByteArray(i.readUnsignedByte()))
                                s.getOutputStream().apply { write(byteArrayOf(0x20, 2, 0, 0)); flush() }
                                logins++
                                while (i.read() >= 0) Unit
                            }
                            ended++; s.close()
                        }
                    }
                }
            }
        }
        override fun close() = server.close()
    }

    private class Droppable(val fake: FakeMeshtastic) : MeshtasticLink by fake { override val connected = MutableStateFlow(true) }

    @Test fun mqttSessionEndsWithItsRadio() = runBlocking {
        Broker().use { broker ->
            val link = Droppable(FakeMeshtastic()); val radio = MeshtasticRadio(link)
            assertTrue(radio.connect("").isSuccess)
            radio.setModule(ModuleConfig(mqtt = ModuleConfig.MQTTConfig(enabled = true, proxy_to_client_enabled = true, root = "msh",
                address = "127.0.0.1:${broker.server.localPort}", username = "u", password = "p"))).getOrThrow()
            withTimeout(10_000) { while (broker.logins == 0) delay(20) }
            link.connected.value = false
            // The broker can observe EOF before stop() returns and the radio publishes its error.
            withTimeout(10_000) {
                while (broker.ended == 0 || radio.connectionState.value !is ConnectionState.Error) delay(20)
            }
            assertTrue(radio.connectionState.value is ConnectionState.Error)
            assertEquals("Off", radio.mqttProxy.status.value)
            radio.disconnect()
        }
    }

    @Test fun mqttRefusesAnAbsurdLength() = runBlocking {
        val server = ServerSocket(0, 5, InetAddress.getLoopbackAddress())
        thread(isDaemon = true) {
            runCatching {
                val s = server.accept()
                // "268 million bytes follow"
                s.getOutputStream().apply { write(byteArrayOf(0x20, -1, -1, -1, 0x7F)); flush() }
                s.getInputStream().read(ByteArray(4096)); Thread.sleep(5_000)
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val log = CopyOnWriteArrayList<String>()
        val proxy = MqttProxy(scope, { _, _, _ -> }, { log += it })
        proxy.start(MqttProxy.Config("127.0.0.1", server.localPort, false, "", "", "test", listOf("msh/#")))
        withTimeout(5_000) { while (log.none { "too large" in it }) delay(20) }
        proxy.stop(); scope.cancel(); server.close()
    }

    /** Connects by wss:// to a server on this machine whose trusted certificate is for [certName]; returns the error, if any. */
    private suspend fun wssErrorWithCertificateFor(certName: String): Throwable? {
        val file = File.createTempFile("highbridge", ".p12").apply { delete() }
        val pass = "test-only".toCharArray()
        val before = SSLContext.getDefault()
        var server: ServerSocket? = null
        try {
            val made = ProcessBuilder("${System.getProperty("java.home")}/bin/keytool", "-genkeypair", "-alias", "a", "-keyalg", "EC", "-dname", "CN=$certName",
                "-ext", "SAN=dns:$certName", "-validity", "2", "-storetype", "PKCS12", "-keystore", file.path, "-storepass", String(pass)).redirectErrorStream(true).start()
            val said = made.inputStream.readBytes().decodeToString()
            assertEquals(said, 0, made.waitFor())
            val ks = KeyStore.getInstance("PKCS12").apply { file.inputStream().use { load(it, pass) } }
            val trust = KeyStore.getInstance("PKCS12").apply { load(null, null); setCertificateEntry("a", ks.getCertificate("a")) }
            val km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(ks, pass) }
            val tm = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(trust) }
            val ctx = SSLContext.getInstance("TLS").apply { init(km.keyManagers, tm.trustManagers, null) }
            SSLContext.setDefault(ctx)
            val srv = ctx.serverSocketFactory.createServerSocket(0, 5, InetAddress.getLoopbackAddress()).also { server = it }
            thread(isDaemon = true) {
                runCatching {
                    srv.accept().use { s ->
                        val head = s.getInputStream().bufferedReader()
                        val key = generateSequence { head.readLine()?.takeIf { it.isNotEmpty() } }.first { it.startsWith("Sec-WebSocket-Key: ") }.substringAfter(": ")
                        val accept = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray()))
                        s.getOutputStream().apply { write("HTTP/1.1 101 Switching Protocols\r\nSec-WebSocket-Accept: $accept\r\n\r\n".toByteArray()); flush() }
                        Thread.sleep(2_000)
                    }
                }
            }
            val link = MeshtasticWebSocketLink("wss://localhost:${srv.localPort}")
            return runCatching { link.open() }.exceptionOrNull().also { link.close() }
        } finally {
            SSLContext.setDefault(before); server?.close(); file.delete()
        }
    }

    @Test fun secureWebSocketChecksWhoseCertificateItIs() = runBlocking {
        val wrong = wssErrorWithCertificateFor("someone-else.example")
        assertTrue("a trusted certificate for another host is refused: $wrong", wrong is SSLException)
        assertNull(wssErrorWithCertificateFor("localhost"))
    }

    @Test fun csvCellsCannotBecomeFormulas() {
        assertEquals("\"'=HYPERLINK(\"\"http://x\"\")\"", csvCell("=HYPERLINK(\"http://x\")"))
        assertEquals("\"'@SUM(A1)\"", csvCell("@SUM(A1)"))
        assertEquals("\"-5.2\"", csvCell("-5.2"))
        assertEquals("\"hello, there\"", csvCell("hello, there"))
    }

    @Test fun thePredictorForgets() {
        val p = WordPredictor.seeded()
        p.learn("zanzibar rendezvous"); assertEquals(listOf("zanzibar"), p.suggest("zan"))
        p.reset()
        assertTrue(p.suggest("zan").isEmpty()); assertFalse(p.suggest("sig").isEmpty())
    }
}
