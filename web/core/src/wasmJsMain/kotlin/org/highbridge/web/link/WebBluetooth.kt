// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.web.link

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.core.protocol.link.StreamLink
import org.highbridge.protocol.meshcore.MC
import org.highbridge.protocol.meshtastic.MeshtasticLink
import kotlin.js.Promise

object BleUuids {
    const val MT_SERVICE = "6ba1b218-15a8-461f-9fa8-5dcae273eafd"
    const val MT_TO_RADIO = "f75c76d2-129e-4dad-a1dd-7866124401e7"
    const val MT_FROM_RADIO = "2c55e69e-4993-11ed-b878-0242ac120002"
    const val MT_FROM_NUM = "ed9da18c-a800-4f66-a670-aa7547e34453"
    /** Nordic UART Service: MeshCore (and WhisperOS) companions. */
    const val NUS_SERVICE = "6e400001-b5a3-f393-e0a9-e50e24dcca9e"
    const val NUS_RX = "6e400002-b5a3-f393-e0a9-e50e24dcca9e" // browser -> radio
    const val NUS_TX = "6e400003-b5a3-f393-e0a9-e50e24dcca9e" // radio -> browser
}

private fun bleSupported(): Boolean = js("typeof navigator !== 'undefined' && !!navigator.bluetooth && typeof navigator.bluetooth.requestDevice === 'function'")
private fun bleAvailability(): Promise<JsAny?> = js("(navigator.bluetooth.getAvailability ? navigator.bluetooth.getAvailability() : Promise.resolve(true))")
private fun bleRequest(mt: String, nus: String): Promise<JsAny?> = js("""navigator.bluetooth.requestDevice({
  filters: [ { services: [mt] }, { services: [nus] }, { namePrefix: 'MeshCore' }, { namePrefix: 'Whisper' }, { namePrefix: 'Meshtastic' } ],
  optionalServices: [mt, nus]
})""")
private fun jsTrue(v: JsAny): Boolean = js("v === true")
private fun deviceName(d: JsAny): String = js("d.name || ''")
private fun deviceId(d: JsAny): String = js("d.id || ''")
private fun gattConnect(d: JsAny): Promise<JsAny?> = js("d.gatt.connect()")
private fun gattConnected(d: JsAny): Boolean = js("!!(d.gatt && d.gatt.connected)")
private fun gattDisconnect(d: JsAny): Unit = js("{ try { if (d.gatt && d.gatt.connected) d.gatt.disconnect(); } catch (e) {} }")
private fun onDisconnected(d: JsAny, cb: () -> Unit): Unit = js("{ d.addEventListener('gattserverdisconnected', () => cb()); }")
private fun primaryService(server: JsAny, uuid: String): Promise<JsAny?> = js("server.getPrimaryService(uuid)")
private fun characteristic(service: JsAny, uuid: String): Promise<JsAny?> = js("service.getCharacteristic(uuid)")
private fun startNotify(c: JsAny, cb: (JsAny) -> Unit): Promise<JsAny?> = js("""(() => {
  c.addEventListener('characteristicvaluechanged', ev => {
    const v = ev.target.value;
    cb(new Uint8Array(v.buffer.slice(v.byteOffset, v.byteOffset + v.byteLength)));
  });
  return c.startNotifications();
})()""")
private fun readValue(c: JsAny): Promise<JsAny?> = js("c.readValue()")
private fun writeValue(c: JsAny, data: JsAny): Promise<JsAny?> =
    js("(c.properties && c.properties.write && c.writeValueWithResponse) ? c.writeValueWithResponse(data) : (c.writeValueWithoutResponse ? c.writeValueWithoutResponse(data) : c.writeValue(data))")

/** Bluetooth radios through Web Bluetooth: Chrome, Edge, Opera and other Chromium browsers (not Firefox or Safari). */
object WebBluetooth {
    val isSupported: Boolean get() = bleSupported()

    /** False when the computer has no Bluetooth adapter or it's turned off. */
    suspend fun isAvailable(): Boolean = runCatching { bleAvailability().awaitJs()?.let { jsTrue(it) } ?: false }.getOrDefault(false)

    /** Opens the browser's Bluetooth picker, showing Meshtastic, MeshCore and WhisperOS radios. Must run straight from a click. */
    suspend fun requestDevice(): BleRadio =
        BleRadio(bleRequest(BleUuids.MT_SERVICE, BleUuids.NUS_SERVICE).awaitJs() ?: throw WebApiException("NotFoundError", "No device selected"))
}

/**
 * One Bluetooth radio. All GATT operations go through one lock, because browsers refuse a second operation
 * while one is still running.
 */
class BleRadio(val device: JsAny) {
    val name: String get() = deviceName(device).ifBlank { "Bluetooth radio" }
    val id: String get() = deviceId(device)
    val isWhisperOS: Boolean get() = MC.isWhisperOSName(name)
    private val lock = Mutex()
    private var server: JsAny? = null
    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected
    private var listening = false

    suspend fun connect() {
        if (!listening) { listening = true; onDisconnected(device) { _connected.value = false } }
        server = lock.withLock { gattConnect(device).awaitJs() }
        _connected.value = true
    }

    /** Which firmware this radio runs, from the services it offers. */
    suspend fun detect(): ProtocolType? = when {
        service(BleUuids.MT_SERVICE) != null -> ProtocolType.MESHTASTIC
        service(BleUuids.NUS_SERVICE) != null -> ProtocolType.MESHCORE
        else -> null
    }

    suspend fun service(uuid: String): JsAny? = lock.withLock {
        val s = server ?: error("Not connected")
        try { primaryService(s, uuid).awaitJs() } catch (e: WebApiException) { if (e.name == "NotFoundError") null else throw e }
    }

    suspend fun characteristic(serviceUuid: String, uuid: String): JsAny {
        val svc = service(serviceUuid) ?: error("This radio doesn't offer the expected Bluetooth service")
        return lock.withLock { characteristic(svc, uuid).awaitJs() ?: error("Missing characteristic $uuid") }
    }

    suspend fun subscribe(c: JsAny, onValue: (ByteArray) -> Unit) = lock.withLock { startNotify(c) { v -> onValue(v.toByteArray()) }.awaitJs() }
    suspend fun read(c: JsAny): ByteArray = lock.withLock { readValue(c).awaitJs()?.toByteArray() ?: ByteArray(0) }
    suspend fun write(c: JsAny, data: ByteArray) { lock.withLock { writeValue(c, data.toUint8Array()).awaitJs() } }

    fun disconnect() { gattDisconnect(device); _connected.value = false }
    val isGattConnected: Boolean get() = gattConnected(device)
}

/** A MeshCore (or WhisperOS) companion over the Nordic UART Service: one notification per frame, one write per frame. */
class NusStream(private val radio: BleRadio) : StreamLink {
    override val name: String get() = radio.name
    private val _incoming = MutableSharedFlow<ByteArray>(extraBufferCapacity = 512, onBufferOverflow = BufferOverflow.SUSPEND)
    override val incoming: SharedFlow<ByteArray> = _incoming
    /** Open once the UART characteristics are ready (not merely when Bluetooth is connected), until Bluetooth drops. */
    private val _open = MutableStateFlow(false)
    override val isOpen: StateFlow<Boolean> = _open
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var rx: JsAny? = null

    override suspend fun open(): Result<Unit> = runCatching {
        if (_open.value) return@runCatching
        if (!radio.isGattConnected) radio.connect()
        rx = radio.characteristic(BleUuids.NUS_SERVICE, BleUuids.NUS_RX)
        val tx = radio.characteristic(BleUuids.NUS_SERVICE, BleUuids.NUS_TX)
        radio.subscribe(tx) { frame -> if (!_incoming.tryEmit(frame)) scope.launch { _incoming.emit(frame) } }
        _open.value = true
        scope.launch { radio.connected.first { !it }; _open.value = false }
        Unit
    }

    override suspend fun write(data: ByteArray): Result<Unit> = runCatching {
        radio.write(rx ?: error("Not connected"), data)
    }

    override fun close() { _open.value = false; scope.cancel(); radio.disconnect() }
}

/** Meshtastic over Bluetooth: write ToRadio; read FromRadio until it's empty whenever FromNum notifies. */
class WebMeshtasticBleLink(private val radio: BleRadio) : MeshtasticLink {
    override val name: String get() = radio.name
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _frames = MutableSharedFlow<ByteArray>(extraBufferCapacity = 1024, onBufferOverflow = BufferOverflow.SUSPEND)
    override val frames: SharedFlow<ByteArray> = _frames
    private val _logs = MutableSharedFlow<String>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val logs: SharedFlow<String> = _logs
    override val connected: StateFlow<Boolean> get() = radio.connected
    private val drainLock = Mutex()
    private var toRadio: JsAny? = null
    private var fromRadio: JsAny? = null

    override suspend fun open() {
        if (!radio.isGattConnected) radio.connect()
        toRadio = radio.characteristic(BleUuids.MT_SERVICE, BleUuids.MT_TO_RADIO)
        fromRadio = radio.characteristic(BleUuids.MT_SERVICE, BleUuids.MT_FROM_RADIO)
        val fromNum = radio.characteristic(BleUuids.MT_SERVICE, BleUuids.MT_FROM_NUM)
        radio.subscribe(fromNum) { scope.launch { drain() } }
    }

    private suspend fun drain() = drainLock.withLock {
        val c = fromRadio ?: return@withLock
        while (true) {
            val bytes = runCatching { radio.read(c) }.getOrNull() ?: break
            if (bytes.isEmpty()) break
            _frames.emit(bytes)
        }
    }

    override suspend fun afterWantConfig() { drain() }
    override suspend fun send(toRadio: ByteArray) { radio.write(this.toRadio ?: error("Not connected"), toRadio); drain() }
    override fun close() { scope.cancel(); radio.disconnect() }
}
