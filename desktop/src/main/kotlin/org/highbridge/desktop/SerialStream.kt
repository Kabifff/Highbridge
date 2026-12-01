// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import com.fazecast.jSerialComm.SerialPort
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.core.protocol.link.StreamLink
import org.highbridge.protocol.meshcore.MC
import org.highbridge.protocol.meshtastic.MeshtasticSerialLink
import org.meshtastic.proto.ToRadio
import java.io.ByteArrayOutputStream

/** A COM port (USB serial) as a byte stream. */
class SerialStream(val portName: String, private val baud: Int = 115_200, private val label: String = portName) : StreamLink {
    override val name: String get() = label
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _incoming = MutableSharedFlow<ByteArray>(extraBufferCapacity = 512, onBufferOverflow = BufferOverflow.SUSPEND)
    override val incoming: SharedFlow<ByteArray> = _incoming
    private val _open = MutableStateFlow(false)
    override val isOpen: StateFlow<Boolean> = _open
    private var port: SerialPort? = null
    private val writeLock = Mutex()

    override suspend fun open(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val p = SerialPort.getCommPort(portName)
            p.setComPortParameters(baud, 8, SerialPort.ONE_STOP_BIT, SerialPort.NO_PARITY)
            p.setFlowControl(SerialPort.FLOW_CONTROL_DISABLED)
            p.setComPortTimeouts(SerialPort.TIMEOUT_READ_SEMI_BLOCKING, 200, 1000)
            check(p.openPort()) { "Couldn't open $portName. Close any other program that is using it (a serial monitor, another radio app) and try again." }
            // Both lines high, which is "run" on ESP32 boards with an auto-reset circuit.
            p.setDTR(); p.setRTS()
            port = p
            _open.value = true
            scope.launch {
                val buf = ByteArray(4096)
                try {
                    while (isActive && p.isOpen) {
                        val n = p.readBytes(buf, buf.size)
                        if (n < 0) break
                        if (n > 0) _incoming.emit(buf.copyOf(n))
                    }
                } catch (_: Exception) { }
                _open.value = false
            }
            Unit
        }
    }

    override suspend fun write(data: ByteArray): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            writeLock.withLock {
                val p = port ?: error("Not connected")
                var off = 0
                while (off < data.size) {
                    val n = p.writeBytes(data, data.size - off, off)
                    if (n <= 0) error("The radio on $portName stopped answering. Check the cable.")
                    off += n
                }
            }
        }
    }

    override fun close() {
        _open.value = false
        runCatching { port?.closePort() }
        port = null
        scope.cancel()
    }
}

data class ComPort(val name: String, val description: String, val vid: Int, val pid: Int) {
    val label get() = if (description.isBlank() || description == name) name else "$name · $description"
}

object SerialPorts {
    fun list(): List<ComPort> = runCatching {
        SerialPort.getCommPorts().map { ComPort(if (Install.isMacOS) it.systemPortPath else it.systemPortName, it.portDescription.ifBlank { it.descriptivePortName }, it.vendorID, it.productID) }
            .filter { !Install.isMacOS || it.name.startsWith("/dev/cu.") }
            .sortedWith(compareBy<ComPort> { it.name.removePrefix("COM").toIntOrNull() ?: 999 }.thenBy { it.name })
    }.getOrDefault(emptyList())

    /** Opens the port briefly and asks which kind of radio is on it: MeshCore companion or Meshtastic. */
    suspend fun detect(port: String, baud: Int = 115_200): ProtocolType? {
        val s = SerialStream(port, baud)
        s.open().getOrThrow()
        val seen = ByteArrayOutputStream()
        val lock = Any()
        val job = CoroutineScope(Dispatchers.IO).launch(start = CoroutineStart.UNDISPATCHED) { s.incoming.collect { synchronized(lock) { seen.write(it) } } }
        fun bytes() = synchronized(lock) { seen.toByteArray() }
        fun clear() = synchronized(lock) { seen.reset() }
        try {
            delay(400)
            repeat(2) { attempt ->
                clear()
                s.write(MC.serialFrame(MC.appStart()))
                if (waitFor(1500) { isMeshCoreReply(bytes()) }) return ProtocolType.MESHCORE
                clear()
                s.write(ByteArray(32) { MeshtasticSerialLink.START2.toByte() })
                s.write(MeshtasticSerialLink.frame(ToRadio(want_config_id = 0x48420001).encode()))
                if (waitFor(2500) { hasMeshtasticFrame(bytes()) }) return ProtocolType.MESHTASTIC
                if (attempt == 0) delay(1500) // the board may have restarted when the port opened
            }
            return null
        } finally {
            job.cancel()
            s.close()
            delay(300)
        }
    }

    private suspend fun waitFor(ms: Long, ok: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { if (ok()) return true; delay(50) }
        return ok()
    }

    private fun isMeshCoreReply(b: ByteArray): Boolean {
        for (i in 0 until b.size - 3) if (b[i] == '>'.code.toByte() && (b[i + 3].toInt() and 0xFF) == MC.RESP_SELF_INFO) return true
        return false
    }

    private fun hasMeshtasticFrame(b: ByteArray): Boolean {
        for (i in 0 until b.size - 1) if ((b[i].toInt() and 0xFF) == MeshtasticSerialLink.START1 && (b[i + 1].toInt() and 0xFF) == MeshtasticSerialLink.START2) return true
        return false
    }
}
