// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.core.protocol.link.StreamLink
import org.highbridge.protocol.meshtastic.MeshtasticLink
import org.json.JSONObject
import java.io.BufferedWriter
import java.io.File
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class BleError(message: String, val code: String = "") : Exception(message)

/** A Bluetooth radio found by a scan. */
data class BleDevice(val id: String, val name: String, val rssi: Int?, val services: Set<String>, val paired: Boolean) {
    /** Best guess from the advertised services and the name; null if it doesn't look like a mesh radio. */
    val protocol: ProtocolType? get() = when {
        services.any { it.equals(MeshtasticUuids.SERVICE, true) } -> ProtocolType.MESHTASTIC
        name.startsWith("MeshCore", true) -> ProtocolType.MESHCORE
        org.highbridge.protocol.meshcore.MC.isWhisperOSName(name) -> ProtocolType.MESHCORE // WhisperOS speaks MeshCore's companion protocol
        services.any { it.equals(NusUuids.SERVICE, true) } -> ProtocolType.MESHCORE
        Regex("_[0-9a-fA-F]{4}$").containsMatchIn(name) -> ProtocolType.MESHTASTIC
        else -> null
    }
}

object MeshtasticUuids {
    const val SERVICE = "6ba1b218-15a8-461f-9fa8-5dcae273eafd"
    const val TO_RADIO = "f75c76d2-129e-4dad-a1dd-7866124401e7"
    const val FROM_RADIO = "2c55e69e-4993-11ed-b878-0242ac120002"
    const val FROM_NUM = "ed9da18c-a800-4f66-a670-aa7547e34453"
}

object NusUuids {
    const val SERVICE = "6e400001-b5a3-f393-e0a9-e50e24dcca9e"
    const val RX = "6e400002-b5a3-f393-e0a9-e50e24dcca9e" // computer -> radio
    const val TX = "6e400003-b5a3-f393-e0a9-e50e24dcca9e" // radio -> computer
}

/**
 * One running copy of the Bluetooth helper (HighbridgeBle.exe). Each Bluetooth connection gets its own copy,
 * so two radios can be connected over Bluetooth at the same time.
 */
class BleHelper(private val command: (() -> List<String>)? = null) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var process: Process? = null
    @Volatile private var writer: BufferedWriter? = null
    /** Guards which helper process is current and the state its events change. */
    private val stateLock = Any()
    /** Keeps commands to the helper whole. Never held while handling the helper's events, so a slow write can't hold them up. */
    private val writeLock = Any()
    private val commandLock = Mutex()
    private val nextReq = AtomicInteger(1)
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<JSONObject>>()
    private val _notifications = MutableSharedFlow<Pair<String, ByteArray>>(extraBufferCapacity = 1024, onBufferOverflow = BufferOverflow.SUSPEND)
    /** (characteristic UUID, value) for every notification from the radio. */
    val notifications: SharedFlow<Pair<String, ByteArray>> = _notifications
    // The reader thread can't suspend, so buffer notifications here and let a coroutine emit them.
    private val notificationChannel = Channel<Pair<String, ByteArray>>(Channel.UNLIMITED)
    private val notificationJob = scope.launch {
        for (notification in notificationChannel) _notifications.emit(notification)
    }
    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()
    private val _devices = MutableStateFlow<Map<String, BleDevice>>(emptyMap())
    val devices: StateFlow<Map<String, BleDevice>> = _devices.asStateFlow()
    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()
    @Volatile var adapterProblem: String? = null
        private set
    var mtu: Int = 20
        private set

    val isRunning get() = process?.isAlive == true

    fun start() = synchronized(stateLock) {
        if (isRunning) return@synchronized
        adapterProblem = null
        val cmd = command?.invoke() ?: listOf((helperExe() ?: throw BleError("The Bluetooth helper is missing. Reinstall Highbridge, or connect with USB or Wi-Fi instead.")).absolutePath)
        val p = ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        process = p
        writer = p.outputStream.bufferedWriter(Charsets.UTF_8)
        Thread({
            runCatching {
                p.inputStream.bufferedReader(Charsets.UTF_8).forEachLine { line ->
                    synchronized(stateLock) {
                        if (process === p) runCatching { onLine(JSONObject(line)) }
                    }
                }
            }
            synchronized(stateLock) {
                // An old helper may exit after a new session has started. Never
                // let it clear the new session's state or complete its requests.
                if (process === p) {
                    _connected.value = false
                    _scanning.value = false
                    pending.values.forEach { it.completeExceptionally(BleError("The Bluetooth helper stopped", "helper_stopped")) }
                    pending.clear()
                    process = null
                    writer = null
                }
            }
        }, "ble-helper-reader").apply { isDaemon = true }.start()
        Unit
    }

    private fun onLine(o: JSONObject) {
        when (val ev = o.optString("ev")) {
            "device" -> {
                val id = o.optString("id")
                val services = o.optJSONArray("services")?.let { a -> (0 until a.length()).map { a.getString(it).lowercase() }.toSet() } ?: emptySet()
                _devices.value = _devices.value.toMutableMap().apply {
                    val old = this[id]
                    this[id] = BleDevice(id, o.optString("name").ifBlank { old?.name ?: "" },
                        if (o.has("rssi")) o.optInt("rssi") else old?.rssi, (old?.services ?: emptySet()) + services,
                        o.optBoolean("paired") || old?.paired == true)
                }
            }
            "scanDone" -> _scanning.value = false
            "noadapter" -> adapterProblem = o.optString("message")
            "notify" -> {
                val data = Base64.getDecoder().decode(o.optString("data"))
                if (notificationChannel.trySend(o.optString("char").lowercase() to data).isFailure)
                    System.err.println("Bluetooth notification lost: the helper's notification channel is closed")
            }
            "disconnected" -> _connected.value = false
            "connected" -> { mtu = maxOf(20, o.optInt("mtu", 23) - 3); _connected.value = true; complete(o) }
            "ok", "value", "error" -> complete(o)
            else -> if (ev == "ready") Unit
        }
    }

    private fun complete(o: JSONObject) {
        val req = o.optInt("req", 0)
        pending.remove(req)?.complete(o)
    }

    // CoreBluetooth callbacks have no request ID; keep one operation in flight per helper.
    private suspend fun call(cmd: JSONObject, timeoutMs: Long = 20_000): JSONObject =
        if (Install.isMacOS) commandLock.withLock { callImpl(cmd, timeoutMs) } else callImpl(cmd, timeoutMs)

    private suspend fun callImpl(cmd: JSONObject, timeoutMs: Long): JSONObject {
        start()
        val req = nextReq.getAndIncrement()
        val done = CompletableDeferred<JSONObject>()
        pending[req] = done
        cmd.put("req", req)
        val reply = try {
            withContext(Dispatchers.IO) {
                val output = writer ?: throw BleError("The Bluetooth helper stopped", "helper_stopped")
                try {
                    synchronized(writeLock) { output.apply { write(cmd.toString()); newLine(); flush() } }
                } catch (_: java.io.IOException) {
                    throw BleError("The Bluetooth helper stopped", "helper_stopped")   // it exited while we were writing
                }
            }
            // Not withTimeout: its exception counts as a cancellation, which would quietly stop the caller.
            withTimeoutOrNull(timeoutMs) { done.await() } ?: throw BleError("The radio didn't answer over Bluetooth in time", "timeout")
        } finally { pending.remove(req) }
        if (reply.optString("ev") == "error") throw BleError(reply.optString("message", "Bluetooth error"), reply.optString("code"))
        return reply
    }

    suspend fun scan(seconds: Int = 10) {
        _devices.value = emptyMap()
        _scanning.value = true
        runCatching { call(JSONObject().put("cmd", "scan").put("seconds", seconds)) }.onFailure { _scanning.value = false; throw it }
    }

    /** [pair] false for firmware updaters (nRF52 bootloader, ESP32 OTA loader), which don't pair. */
    suspend fun connect(id: String, pin: String, pair: Boolean = true): JSONObject =
        call(JSONObject().put("cmd", "connect").put("id", id).put("pin", pin).put("pair", pair), timeoutMs = 60_000)

    suspend fun subscribe(service: String, char: String) { call(JSONObject().put("cmd", "subscribe").put("service", service).put("char", char)) }

    suspend fun write(service: String, char: String, data: ByteArray) {
        call(JSONObject().put("cmd", "write").put("service", service).put("char", char).put("data", Base64.getEncoder().encodeToString(data)))
    }

    suspend fun read(service: String, char: String): ByteArray =
        Base64.getDecoder().decode(call(JSONObject().put("cmd", "read").put("service", service).put("char", char)).optString("data"))

    fun close() {
        val (p, w) = synchronized(stateLock) {
            val old = process to writer
            process = null
            writer = null
            _connected.value = false
            _scanning.value = false
            pending.values.forEach { it.completeExceptionally(BleError("Bluetooth session closed", "closed")) }
            pending.clear()
            old
        }
        runCatching { w?.let { out -> synchronized(writeLock) { out.apply { write("{\"cmd\":\"quit\"}"); newLine(); flush() } } } }
        notificationChannel.close()
        notificationJob.cancel()
        if (p != null) Thread { if (!p.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)) p.destroy() }.start()
        scope.cancel()
    }

    companion object {
        fun helperExe(): File? {
            if (Install.isMacOS) {
                val relative = "HighbridgeBle.app/Contents/MacOS/HighbridgeBle"
                return listOfNotNull(
                    Install.exe?.parentFile?.parentFile?.let { File(it, "Helpers/$relative") },
                    System.getProperty("compose.application.resources.dir")?.let { File(it, "../../Helpers/$relative") },
                    File("macos-ble/build", relative), File("desktop/macos-ble/build", relative),
                ).firstOrNull { it.isFile && it.canExecute() }
            }
            val candidates = listOfNotNull(
                System.getProperty("compose.application.resources.dir")?.let { File(it, "HighbridgeBle.exe") },
                File("resources/windows/HighbridgeBle.exe"),
                File("desktop/resources/windows/HighbridgeBle.exe"),
            )
            return candidates.firstOrNull { it.isFile }
        }

        val isSupported get() = isWindows || Install.isMacOS
        val isWindows get() = System.getProperty("os.name").orEmpty().startsWith("Windows")
    }
}

/** Opens a helper, connects and pairs, retrying with the PIN when Windows says the radio needs one. */
private suspend fun BleHelper.connectChecked(id: String, pin: String) {
    try { connect(id, pin) }
    catch (e: BleError) {
        if (!Install.isMacOS && e.code == "auth" && pin.isBlank())
            throw BleError("This radio needs its Bluetooth PIN. Type the PIN shown on the radio (often 123456) and connect again.", "auth")
        throw e
    }
}

/** Meshtastic over Bluetooth on Windows: write ToRadio, read FromRadio until empty whenever FromNum notifies. */
class MeshtasticWinBleLink(private val id: String, override val name: String, private val pin: String) : MeshtasticLink {
    private val helper = BleHelper()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _frames = MutableSharedFlow<ByteArray>(extraBufferCapacity = 1024, onBufferOverflow = BufferOverflow.SUSPEND)
    override val frames: SharedFlow<ByteArray> = _frames
    private val _logs = MutableSharedFlow<String>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val logs: SharedFlow<String> = _logs
    override val connected: StateFlow<Boolean> get() = helper.connected
    private val drainLock = Mutex()
    private var job: Job? = null

    override suspend fun open() {
        helper.start()
        helper.connectChecked(id, pin)
        job = scope.launch { helper.notifications.collect { (ch, _) -> if (ch == MeshtasticUuids.FROM_NUM) runCatching { drain() } } }
        try { helper.subscribe(MeshtasticUuids.SERVICE, MeshtasticUuids.FROM_NUM) }
        catch (e: BleError) {
            if (!Install.isMacOS && e.code == "auth" && pin.isBlank()) throw BleError("This radio needs its Bluetooth PIN. Type the PIN shown on the radio (often 123456) and connect again.", "auth")
            throw e
        }
    }

    private suspend fun drain() = drainLock.withLock {
        while (true) {
            val bytes = runCatching { helper.read(MeshtasticUuids.SERVICE, MeshtasticUuids.FROM_RADIO) }.getOrNull() ?: break
            if (bytes.isEmpty()) break
            _frames.emit(bytes)
        }
    }

    override suspend fun afterWantConfig() { drain() }
    override suspend fun send(toRadio: ByteArray) { helper.write(MeshtasticUuids.SERVICE, MeshtasticUuids.TO_RADIO, toRadio); drain() }
    override fun close() { job?.cancel(); helper.close(); scope.cancel() }
}

/** Nordic UART over Bluetooth on Windows (MeshCore companion radios). Each notification is one frame. */
class NusWinBleStream(private val id: String, override val name: String, private val pin: String) : StreamLink {
    private val helper = BleHelper()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _incoming = MutableSharedFlow<ByteArray>(extraBufferCapacity = 512, onBufferOverflow = BufferOverflow.SUSPEND)
    override val incoming: SharedFlow<ByteArray> = _incoming
    override val isOpen: StateFlow<Boolean> get() = helper.connected
    private var job: Job? = null
    private val writeLock = Mutex()

    override suspend fun open(): Result<Unit> = runCatching {
        helper.start()
        helper.connectChecked(id, pin)
        job = scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { helper.notifications.collect { (ch, data) -> if (ch == NusUuids.TX) _incoming.emit(data) } }
        try { helper.subscribe(NusUuids.SERVICE, NusUuids.TX) }
        catch (e: BleError) {
            if (!Install.isMacOS && e.code == "auth" && pin.isBlank()) throw BleError("This radio needs its Bluetooth PIN. Type the PIN shown on the radio (often 123456) and connect again.", "auth")
            throw e
        }
    }

    override suspend fun write(data: ByteArray): Result<Unit> = runCatching {
        val chunk = maxOf(20, helper.mtu)
        writeLock.withLock { // one message at a time, so two senders' pieces can't mix
            var i = 0
            while (i < data.size) { val end = minOf(data.size, i + chunk); helper.write(NusUuids.SERVICE, NusUuids.RX, data.copyOfRange(i, end)); i = end }
        }
    }

    override fun close() { job?.cancel(); helper.close(); scope.cancel() }
}
