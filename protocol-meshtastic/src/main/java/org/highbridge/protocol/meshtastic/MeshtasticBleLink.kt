// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.protocol.meshtastic

import android.bluetooth.BluetoothDevice
import android.content.Context
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.highbridge.core.protocol.link.GattClient
import java.util.UUID

/** Meshtastic over Bluetooth LE: write ToRadio, read FromRadio until empty whenever FromNum notifies. */
class MeshtasticBleLink(context: Context, device: BluetoothDevice) : MeshtasticLink {
    @android.annotation.SuppressLint("MissingPermission")
    override val name: String = device.name ?: device.address
    val gatt = GattClient(context, device)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _frames = MutableSharedFlow<ByteArray>(extraBufferCapacity = 1024, onBufferOverflow = BufferOverflow.SUSPEND)
    override val frames: SharedFlow<ByteArray> = _frames
    private val _logs = MutableSharedFlow<String>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val logs: SharedFlow<String> = _logs
    private val drainLock = Mutex()
    private var job: Job? = null
    override val connected get() = gatt.connected

    override suspend fun open() {
        gatt.ensureBonded()
        gatt.connect(512, required = mapOf(SERVICE to listOf(TO_RADIO, FROM_RADIO, FROM_NUM)))
        check(gatt.hasService(SERVICE)) { "Not a Meshtastic radio (service missing)" }
        job = scope.launch(start = CoroutineStart.UNDISPATCHED) { gatt.notifications.collect { if (it.uuid == FROM_NUM) drain() } }
        gatt.enableNotifications(SERVICE, FROM_NUM)
    }

    private suspend fun drain() = drainLock.withLock {
        while (true) {
            val bytes = runCatching { gatt.read(SERVICE, FROM_RADIO) }.getOrNull() ?: break
            if (bytes.isEmpty()) break
            _frames.emit(bytes)
        }
    }

    override suspend fun afterWantConfig() { drain() }
    override suspend fun send(toRadio: ByteArray) { gatt.write(SERVICE, TO_RADIO, toRadio); drain() }
    override fun close() { job?.cancel(); gatt.close(); scope.cancel() }

    companion object {
        val SERVICE: UUID = UUID.fromString("6ba1b218-15a8-461f-9fa8-5dcae273eafd")
        val TO_RADIO: UUID = UUID.fromString("f75c76d2-129e-4dad-a1dd-7866124401e7")
        val FROM_RADIO: UUID = UUID.fromString("2c55e69e-4993-11ed-b878-0242ac120002")
        val FROM_NUM: UUID = UUID.fromString("ed9da18c-a800-4f66-a670-aa7547e34453")
    }
}

