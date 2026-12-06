// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.web.link

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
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
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.core.protocol.link.StreamLink
import org.highbridge.protocol.meshcore.MC
import org.highbridge.protocol.meshtastic.MeshtasticSerialLink
import org.meshtastic.proto.ToRadio
import kotlin.js.Promise

private fun serialSupported(): Boolean = js("typeof navigator !== 'undefined' && !!navigator.serial && typeof navigator.serial.requestPort === 'function'")
private fun serialRequestPort(): Promise<JsAny?> = js("navigator.serial.requestPort({})")
private fun serialGrantedPorts(): Promise<JsAny?> = js("navigator.serial.getPorts()")
private fun arrayLength(a: JsAny): Int = js("a.length")
private fun arrayAt(a: JsAny, i: Int): JsAny = js("a[i]")
private fun portOpen(p: JsAny, baud: Int): Promise<JsAny?> = js("p.open({ baudRate: baud, bufferSize: 65536 })")
private fun portIsOpen(p: JsAny): Boolean = js("!!p.readable && !!p.writable")
private fun portSignals(p: JsAny, dtr: Boolean, rts: Boolean): Promise<JsAny?> =
    js("(typeof p.setSignals === 'function' ? p.setSignals({ dataTerminalReady: dtr, requestToSend: rts }) : Promise.resolve()).catch(() => null)")
private fun portReader(p: JsAny): JsAny = js("p.readable.getReader()")
private fun portWriter(p: JsAny): JsAny = js("p.writable.getWriter()")
private fun readerRead(r: JsAny): Promise<JsAny?> = js("r.read()")
private fun chunkDone(c: JsAny): Boolean = js("!!c.done")
private fun chunkValue(c: JsAny): JsAny? = js("c.value || null")
private fun writerWrite(w: JsAny, data: JsAny): Promise<JsAny?> = js("w.write(data)")
private fun portUsbIds(p: JsAny): String = js("(() => { const i = (p.getInfo && p.getInfo()) || {}; return (i.usbVendorId != null ? i.usbVendorId.toString(16).padStart(4, '0') : '') + ':' + (i.usbProductId != null ? i.usbProductId.toString(16).padStart(4, '0') : ''); })()")
private fun portRelease(p: JsAny, r: JsAny?, w: JsAny?): Promise<JsAny?> = js("""(async () => {
  try { if (r) { await r.cancel(); r.releaseLock(); } } catch (e) {}
  try { if (w) { w.releaseLock(); } } catch (e) {}
  try { await p.close(); } catch (e) {}
  return null;
})()""")

/** USB radios through the Web Serial API: Chrome, Edge, Opera and other Chromium browsers, and Firefox 151 or newer on a computer. */
object WebSerial {
    val isSupported: Boolean get() = serialSupported()

    /** Opens the browser's port picker. Must run straight from a click. */
    suspend fun requestPort(): JsAny = serialRequestPort().awaitJs() ?: throw WebApiException("NotFoundError", "No port selected")

    /** Ports this site was already allowed to use, so a radio can reconnect without asking again. */
    suspend fun grantedPorts(): List<JsAny> {
        val a = serialGrantedPorts().awaitJs() ?: return emptyList()
        return (0 until arrayLength(a)).map { arrayAt(a, it) }
    }

    /** "vvvv:pppp" USB ids of a port, for a friendlier name (empty parts when the browser doesn't say). */
    fun usbIds(port: JsAny): String = portUsbIds(port)

    /** A name for the port from its USB chip: most mesh boards use one of a few USB-serial chips. */
    fun describe(port: JsAny): String = when (val ids = usbIds(port).substringBefore(':')) {
        "10c4" -> "USB radio (CP210x)"
        "1a86" -> "USB radio (CH34x)"
        "303a" -> "USB radio (ESP32)"
        "239a" -> "USB radio (nRF52)"
        "2886" -> "USB radio (Seeed)"
        "0403" -> "USB radio (FTDI)"
        "" -> "USB radio"
        else -> "USB radio ($ids)"
    }
}

/** A Web Serial port as a byte stream for the shared radio code (the browser twin of the desktop's SerialStream). */
class WebSerialStream(val port: JsAny, private val label: String, private val baud: Int = 115_200) : StreamLink {
    override val name: String get() = label
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _incoming = MutableSharedFlow<ByteArray>(extraBufferCapacity = 512, onBufferOverflow = BufferOverflow.SUSPEND)
    override val incoming: SharedFlow<ByteArray> = _incoming
    private val _open = MutableStateFlow(false)
    override val isOpen: StateFlow<Boolean> = _open
    private var reader: JsAny? = null
    private var writer: JsAny? = null
    private val writeLock = Mutex()

    override suspend fun open(): Result<Unit> = runCatching {
        if (_open.value) return@runCatching
        if (!portIsOpen(port)) {
            try { portOpen(port, baud).awaitJs() }
            catch (e: WebApiException) {
                throw if (e.name == "NetworkError" || e.name == "InvalidStateError")
                    WebApiException(e.name, "Couldn't open the radio's USB port. Close any other tab or program using it (another radio app, a serial monitor) and try again.")
                else e
            }
        }
        // Both lines on, which is "run" on ESP32 boards with an auto-reset circuit (as the desktop app does).
        portSignals(port, true, true).awaitJs()
        writer = portWriter(port)
        val r = portReader(port)
        reader = r
        _open.value = true
        scope.launch {
            try {
                while (isActive) {
                    val chunk = readerRead(r).awaitJs() ?: break
                    if (chunkDone(chunk)) break
                    val bytes = chunkValue(chunk)?.toByteArray() ?: continue
                    if (bytes.isNotEmpty()) _incoming.emit(bytes)
                }
            } catch (_: Throwable) { } // unplugged, or closed
            _open.value = false
        }
        Unit
    }

    override suspend fun write(data: ByteArray): Result<Unit> = runCatching {
        writeLock.withLock {
            val w = writer ?: error("Not connected")
            try { writerWrite(w, data.toUint8Array()).awaitJs() }
            catch (e: WebApiException) { _open.value = false; throw WebApiException(e.name, "The radio stopped answering. Check the USB cable.") }
        }
        Unit
    }

    override fun close() {
        _open.value = false
        scope.cancel()
        val r = reader; val w = writer
        reader = null; writer = null
        portRelease(port, r, w)
    }

    /** Waits for the port to be fully released after [close] (before opening it again). */
    suspend fun closeAndWait() {
        _open.value = false
        scope.cancel()
        val r = reader; val w = writer
        reader = null; writer = null
        runCatching { portRelease(port, r, w).awaitJs() }
    }

    companion object {
        /**
         * Asks the radio on [stream] which firmware it runs, as the desktop app does: a MeshCore companion
         * answers APP_START with its self info; a Meshtastic radio answers want_config with framed protobufs.
         */
        suspend fun detect(stream: WebSerialStream): ProtocolType? {
            val seen = ArrayList<Byte>()
            val job = CoroutineScope(Dispatchers.Default).launch(start = CoroutineStart.UNDISPATCHED) { stream.incoming.collect { seen.addAll(it.toList()) } }
            fun bytes() = seen.toByteArray()
            try {
                delay(400)
                repeat(2) { attempt ->
                    seen.clear()
                    stream.write(MC.serialFrame(MC.appStart()))
                    if (waitFor(1500) { isMeshCoreReply(bytes()) }) return ProtocolType.MESHCORE
                    seen.clear()
                    stream.write(ByteArray(32) { MeshtasticSerialLink.START2.toByte() })
                    stream.write(MeshtasticSerialLink.frame(ToRadio(want_config_id = 0x48420001).encode()))
                    if (waitFor(2500) { hasMeshtasticFrame(bytes()) }) return ProtocolType.MESHTASTIC
                    if (attempt == 0) delay(1500) // the board may have restarted when the port opened
                }
                return null
            } finally {
                job.cancel()
            }
        }

        private suspend fun waitFor(ms: Long, ok: () -> Boolean): Boolean {
            var waited = 0L
            while (waited < ms) { if (ok()) return true; delay(50); waited += 50 }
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
}
