// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package org.highbridge.web.link

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCSignatureOverride
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CompletableDeferred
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
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.core.protocol.link.StreamLink
import org.highbridge.protocol.meshcore.MC
import org.highbridge.protocol.meshtastic.MeshtasticLink
import org.highbridge.web.compat.RadioThread
import platform.CoreBluetooth.CBAdvertisementDataLocalNameKey
import platform.CoreBluetooth.CBAdvertisementDataServiceUUIDsKey
import platform.CoreBluetooth.CBCentralManager
import platform.CoreBluetooth.CBCentralManagerDelegateProtocol
import platform.CoreBluetooth.CBCharacteristic
import platform.CoreBluetooth.CBCharacteristicPropertyWrite
import platform.CoreBluetooth.CBCharacteristicWriteWithResponse
import platform.CoreBluetooth.CBCharacteristicWriteWithoutResponse
import platform.CoreBluetooth.CBManagerStatePoweredOff
import platform.CoreBluetooth.CBManagerStatePoweredOn
import platform.CoreBluetooth.CBManagerStateUnauthorized
import platform.CoreBluetooth.CBManagerStateUnsupported
import platform.CoreBluetooth.CBPeripheral
import platform.CoreBluetooth.CBPeripheralDelegateProtocol
import platform.CoreBluetooth.CBService
import platform.CoreBluetooth.CBUUID
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.NSNumber
import platform.Foundation.create
import platform.darwin.NSObject
import platform.darwin.dispatch_get_main_queue
import platform.posix.memcpy

/** The Bluetooth radios an iPhone can see: Meshtastic, MeshCore and WhisperOS. Everything here runs on the main thread. */
object IosBluetooth {
    enum class Power { UNKNOWN, ON, OFF, UNAUTHORIZED, UNSUPPORTED }

    /** A radio seen while scanning. [protocol] is a guess from its advertisement; connecting checks for sure. */
    class Found(val id: String, val name: String, val rssi: Int, val protocol: ProtocolType?, internal val peripheral: CBPeripheral)

    private val _power = MutableStateFlow(Power.UNKNOWN)
    val power: StateFlow<Power> = _power
    private val _found = MutableStateFlow<List<Found>>(emptyList())
    val found: StateFlow<List<Found>> = _found
    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning

    private val delegate = CentralDelegate()
    private var managerOrNull: CBCentralManager? = null
    /** Made on first use, which is when iOS asks for Bluetooth permission. */
    internal val manager: CBCentralManager
        get() = managerOrNull ?: CBCentralManager(delegate, dispatch_get_main_queue()).also { managerOrNull = it }
    private var wantScan = false
    internal val radios = mutableMapOf<String, IosBleRadio>()

    /** Starts looking for radios (asking for Bluetooth permission the first time). Call [stopScan] when done. */
    fun startScan() {
        wantScan = true
        _found.value = emptyList()
        if (manager.state == CBManagerStatePoweredOn) scanNow()
    }

    fun stopScan() {
        wantScan = false
        _scanning.value = false
        managerOrNull?.takeIf { it.state == CBManagerStatePoweredOn }?.stopScan()
    }

    private fun scanNow() {
        // No service filter: MeshCore radios don't always put the UART service in their advertisement.
        manager.scanForPeripheralsWithServices(null, null)
        _scanning.value = true
    }

    /** The radio for a scanned device, made once per device. */
    fun radio(found: Found): IosBleRadio = radios.getOrPut(found.id) { IosBleRadio(found.peripheral, found.name) }

    internal fun onState(state: Long) {
        _power.value = when (state) {
            CBManagerStatePoweredOn -> Power.ON
            CBManagerStatePoweredOff -> Power.OFF
            CBManagerStateUnauthorized -> Power.UNAUTHORIZED
            CBManagerStateUnsupported -> Power.UNSUPPORTED
            else -> Power.UNKNOWN
        }
        if (state == CBManagerStatePoweredOn && wantScan) scanNow()
        if (state != CBManagerStatePoweredOn) radios.values.forEach { it.onDisconnected(null) }
    }

    internal fun onDiscovered(p: CBPeripheral, advertisement: Map<Any?, *>, rssi: Int) {
        val advName = advertisement[CBAdvertisementDataLocalNameKey] as? String
        val name = (p.name ?: advName ?: "").trim()
        val services = (advertisement[CBAdvertisementDataServiceUUIDsKey] as? List<*>).orEmpty()
            .mapNotNull { (it as? CBUUID)?.UUIDString?.lowercase() }
        val protocol = when {
            BleUuids.MT_SERVICE in services || name.startsWith("Meshtastic", ignoreCase = true) -> ProtocolType.MESHTASTIC
            BleUuids.NUS_SERVICE in services || name.startsWith("MeshCore", ignoreCase = true) || MC.isWhisperOSName(name) -> ProtocolType.MESHCORE
            else -> null
        }
        if (protocol == null) return
        val id = p.identifier.UUIDString
        val f = Found(id, name.ifBlank { "Bluetooth radio" }, rssi, protocol, p)
        _found.value = (_found.value.filter { it.id != id } + f).sortedByDescending { it.rssi }
    }
}

private class CentralDelegate : NSObject(), CBCentralManagerDelegateProtocol {
    override fun centralManagerDidUpdateState(central: CBCentralManager) = IosBluetooth.onState(central.state)

    override fun centralManager(central: CBCentralManager, didDiscoverPeripheral: CBPeripheral, advertisementData: Map<Any?, *>, RSSI: NSNumber) =
        IosBluetooth.onDiscovered(didDiscoverPeripheral, advertisementData, RSSI.intValue)

    @ObjCSignatureOverride
    override fun centralManager(central: CBCentralManager, didConnectPeripheral: CBPeripheral) {
        IosBluetooth.radios[didConnectPeripheral.identifier.UUIDString]?.onConnected()
    }

    @ObjCSignatureOverride
    override fun centralManager(central: CBCentralManager, didFailToConnectPeripheral: CBPeripheral, error: NSError?) {
        IosBluetooth.radios[didFailToConnectPeripheral.identifier.UUIDString]?.onDisconnected(error?.localizedDescription ?: "Couldn't connect")
    }

    @ObjCSignatureOverride
    override fun centralManager(central: CBCentralManager, didDisconnectPeripheral: CBPeripheral, error: NSError?) {
        IosBluetooth.radios[didDisconnectPeripheral.identifier.UUIDString]?.onDisconnected(error?.localizedDescription)
    }
}

/**
 * One Bluetooth radio. CoreBluetooth answers each request with a callback, so each one here waits for its answer,
 * one request at a time, all on the main thread.
 */
class IosBleRadio internal constructor(private val peripheral: CBPeripheral, val name: String) {
    val id: String get() = peripheral.identifier.UUIDString
    val isWhisperOS: Boolean get() = MC.isWhisperOSName(name)
    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected
    private val lock = Mutex()
    private val delegate = PeripheralDelegate(this)
    private var connecting: CompletableDeferred<Unit>? = null
    private var servicesFound: CompletableDeferred<Unit>? = null
    private val characteristicsFound = mutableMapOf<String, CompletableDeferred<Unit>>()
    private val reads = mutableMapOf<String, CompletableDeferred<ByteArray>>()
    private val writes = mutableMapOf<String, CompletableDeferred<Unit>>()
    private val notifySet = mutableMapOf<String, CompletableDeferred<Unit>>()
    private val listeners = mutableMapOf<String, (ByteArray) -> Unit>()

    init { peripheral.delegate = delegate }

    suspend fun connect() = onMain {
        if (_connected.value) return@onMain
        val d = CompletableDeferred<Unit>().also { connecting = it }
        IosBluetooth.manager.connectPeripheral(peripheral, null)
        try {
            withTimeout(20_000) { d.await() }
            val s = CompletableDeferred<Unit>().also { servicesFound = it }
            peripheral.discoverServices(listOf(CBUUID.UUIDWithString(BleUuids.MT_SERVICE), CBUUID.UUIDWithString(BleUuids.NUS_SERVICE)))
            withTimeout(15_000) { s.await() }
        } catch (e: Throwable) { disconnect(); throw e } // a half-made connection would make the next try skip all this
    }

    /** Which firmware this radio runs, from the services it offers. */
    fun detect(): ProtocolType? = when {
        service(BleUuids.MT_SERVICE) != null -> ProtocolType.MESHTASTIC
        service(BleUuids.NUS_SERVICE) != null -> ProtocolType.MESHCORE
        else -> null
    }

    private fun service(uuid: String): CBService? =
        peripheral.services.orEmpty().filterIsInstance<CBService>().firstOrNull { it.UUID.UUIDString.equals(uuid, ignoreCase = true) }

    suspend fun characteristic(serviceUuid: String, uuid: String): CBCharacteristic = onMain {
        val svc = service(serviceUuid) ?: error("This radio doesn't offer the expected Bluetooth service")
        fun find() = svc.characteristics.orEmpty().filterIsInstance<CBCharacteristic>().firstOrNull { it.UUID.UUIDString.equals(uuid, ignoreCase = true) }
        find() ?: run {
            val d = characteristicsFound.getOrPut(serviceUuid.lowercase()) {
                CompletableDeferred<Unit>().also { peripheral.discoverCharacteristics(null, svc) }
            }
            try { withTimeout(15_000) { d.await() } } catch (e: Throwable) { characteristicsFound.remove(serviceUuid.lowercase()); throw e } // so the next try asks again
            find() ?: error("Missing characteristic $uuid")
        }
    }

    suspend fun subscribe(c: CBCharacteristic, onValue: (ByteArray) -> Unit) = onMain {
        lock.withLock {
            listeners[key(c)] = onValue
            val d = CompletableDeferred<Unit>().also { notifySet[key(c)] = it }
            peripheral.setNotifyValue(true, c)
            withTimeout(10_000) { d.await() }
        }
    }

    suspend fun read(c: CBCharacteristic): ByteArray = onMain {
        lock.withLock {
            val d = CompletableDeferred<ByteArray>().also { reads[key(c)] = it }
            peripheral.readValueForCharacteristic(c)
            withTimeout(10_000) { d.await() }
        }
    }

    suspend fun write(c: CBCharacteristic, data: ByteArray) = onMain {
        lock.withLock {
            if (c.properties and CBCharacteristicPropertyWrite != 0uL) {
                val d = CompletableDeferred<Unit>().also { writes[key(c)] = it }
                peripheral.writeValue(data.toNSData(), c, CBCharacteristicWriteWithResponse)
                withTimeout(10_000) { d.await() }
            } else {
                peripheral.writeValue(data.toNSData(), c, CBCharacteristicWriteWithoutResponse)
            }
        }
    }

    fun disconnect() {
        _connected.value = false
        IosBluetooth.manager.cancelPeripheralConnection(peripheral)
    }

    internal fun onConnected() { _connected.value = true; connecting?.complete(Unit) }

    internal fun onDisconnected(why: String?) {
        _connected.value = false
        val e = IllegalStateException(why ?: "$name disconnected")
        connecting?.completeExceptionally(e)
        servicesFound?.completeExceptionally(e)
        (characteristicsFound.values + reads.values + writes.values + notifySet.values).forEach { it.completeExceptionally(e) }
        characteristicsFound.clear(); reads.clear(); writes.clear(); notifySet.clear()
    }

    internal fun onServices(error: NSError?) {
        servicesFound?.let { if (error == null) it.complete(Unit) else it.completeExceptionally(IllegalStateException(error.localizedDescription)) }
    }

    internal fun onCharacteristics(service: CBService, error: NSError?) {
        characteristicsFound[service.UUID.UUIDString.lowercase()]?.let {
            if (error == null) it.complete(Unit) else it.completeExceptionally(IllegalStateException(error.localizedDescription))
        }
    }

    internal fun onValue(c: CBCharacteristic, error: NSError?) {
        val bytes = c.value?.toByteArray() ?: ByteArray(0)
        val pending = reads.remove(key(c))
        when {
            pending != null && error != null -> pending.completeExceptionally(IllegalStateException(error.localizedDescription))
            pending != null -> pending.complete(bytes)
            error == null -> listeners[key(c)]?.invoke(bytes)
        }
    }

    internal fun onWritten(c: CBCharacteristic, error: NSError?) {
        writes.remove(key(c))?.let { if (error == null) it.complete(Unit) else it.completeExceptionally(IllegalStateException(error.localizedDescription)) }
    }

    internal fun onNotifySet(c: CBCharacteristic, error: NSError?) {
        notifySet.remove(key(c))?.let { if (error == null) it.complete(Unit) else it.completeExceptionally(IllegalStateException(error.localizedDescription)) }
    }

    private fun key(c: CBCharacteristic) = c.UUID.UUIDString.lowercase()

    private suspend fun <T> onMain(block: suspend () -> T): T = withContext(Dispatchers.Main) { block() }
}

private class PeripheralDelegate(private val radio: IosBleRadio) : NSObject(), CBPeripheralDelegateProtocol {
    override fun peripheral(peripheral: CBPeripheral, didDiscoverServices: NSError?) = radio.onServices(didDiscoverServices)

    @ObjCSignatureOverride
    override fun peripheral(peripheral: CBPeripheral, didDiscoverCharacteristicsForService: CBService, error: NSError?) =
        radio.onCharacteristics(didDiscoverCharacteristicsForService, error)

    @ObjCSignatureOverride
    override fun peripheral(peripheral: CBPeripheral, didUpdateValueForCharacteristic: CBCharacteristic, error: NSError?) =
        radio.onValue(didUpdateValueForCharacteristic, error)

    @ObjCSignatureOverride
    override fun peripheral(peripheral: CBPeripheral, didWriteValueForCharacteristic: CBCharacteristic, error: NSError?) =
        radio.onWritten(didWriteValueForCharacteristic, error)

    @ObjCSignatureOverride
    override fun peripheral(peripheral: CBPeripheral, didUpdateNotificationStateForCharacteristic: CBCharacteristic, error: NSError?) =
        radio.onNotifySet(didUpdateNotificationStateForCharacteristic, error)
}

/** A MeshCore (or WhisperOS) companion over the Nordic UART Service: one notification per frame, one write per frame. */
class IosNusStream(private val radio: IosBleRadio) : StreamLink {
    override val name: String get() = radio.name
    private val _incoming = MutableSharedFlow<ByteArray>(extraBufferCapacity = 512, onBufferOverflow = BufferOverflow.SUSPEND)
    override val incoming: SharedFlow<ByteArray> = _incoming
    private val _open = MutableStateFlow(false)
    override val isOpen: StateFlow<Boolean> = _open
    private val scope = CoroutineScope(SupervisorJob() + RadioThread.dispatcher)
    private var rx: CBCharacteristic? = null

    override suspend fun open(): Result<Unit> = runCatching {
        if (_open.value) return@runCatching
        if (!radio.connected.value) radio.connect()
        rx = radio.characteristic(BleUuids.NUS_SERVICE, BleUuids.NUS_RX)
        val tx = radio.characteristic(BleUuids.NUS_SERVICE, BleUuids.NUS_TX)
        radio.subscribe(tx) { frame -> if (!_incoming.tryEmit(frame)) scope.launch { _incoming.emit(frame) } }
        _open.value = true
        scope.launch { radio.connected.first { !it }; _open.value = false }
        Unit
    }

    override suspend fun write(data: ByteArray): Result<Unit> = runCatching { radio.write(rx ?: error("Not connected"), data) }

    override fun close() { _open.value = false; scope.cancel(); radio.disconnect() }
}

/** Meshtastic over Bluetooth: write ToRadio; read FromRadio until it's empty whenever FromNum notifies. */
class IosMeshtasticBleLink(private val radio: IosBleRadio) : MeshtasticLink {
    override val name: String get() = radio.name
    private val scope = CoroutineScope(SupervisorJob() + RadioThread.dispatcher)
    private val _frames = MutableSharedFlow<ByteArray>(extraBufferCapacity = 1024, onBufferOverflow = BufferOverflow.SUSPEND)
    override val frames: SharedFlow<ByteArray> = _frames
    private val _logs = MutableSharedFlow<String>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val logs: SharedFlow<String> = _logs
    override val connected: StateFlow<Boolean> get() = radio.connected
    private val drainLock = Mutex()
    private var toRadio: CBCharacteristic? = null
    private var fromRadio: CBCharacteristic? = null

    override suspend fun open() {
        if (!radio.connected.value) radio.connect()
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

internal fun NSData.toByteArray(): ByteArray {
    val n = length.toInt()
    if (n == 0) return ByteArray(0)
    val out = ByteArray(n)
    out.usePinned { memcpy(it.addressOf(0), bytes, length) }
    return out
}

internal fun ByteArray.toNSData(): NSData =
    if (isEmpty()) NSData() else usePinned { NSData.create(bytes = it.addressOf(0), length = size.toULong()) }
