// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.web

import kotlinx.coroutines.sync.withLock
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.protocol.meshcore.MeshCoreLink
import org.highbridge.protocol.meshcore.MeshCoreRadio
import org.highbridge.protocol.meshtastic.MeshtasticRadio
import org.highbridge.protocol.meshtastic.MeshtasticSerialLink
import org.highbridge.web.link.IosBluetooth
import org.highbridge.web.link.IosMeshtasticBleLink
import org.highbridge.web.link.IosNusStream
import org.highbridge.web.link.IosTcpStream

// Connecting radios on iPhone: Bluetooth (a radio found by IosBluetooth's scan) and Wi-Fi (TCP to the radio).

/** Connects to a radio found by the Bluetooth scan and works out which firmware it runs. */
suspend fun WebHub.connectBluetooth(found: IosBluetooth.Found): Result<Unit> = runCatching {
    IosBluetooth.stopScan()
    val ble = IosBluetooth.radio(found)
    connectLock.withLock {
        _busy.value = ble.name
        try {
            onRadio {
                ble.connect()
                when (ble.detect()) {
                    ProtocolType.MESHTASTIC -> {
                        val link = IosMeshtasticBleLink(ble)
                        attach(MeshtasticRadio(link), RadioInfo(ProtocolType.MESHTASTIC, "Bluetooth", ble.name, false)) { link.close() }
                    }
                    ProtocolType.MESHCORE -> {
                        val stream = IosNusStream(ble)
                        attach(MeshCoreRadio(MeshCoreLink(stream, isSerial = false)), RadioInfo(ProtocolType.MESHCORE, "Bluetooth", ble.name, ble.isWhisperOS)) { stream.close() }
                    }
                    else -> { ble.disconnect(); error("${ble.name} isn't a Meshtastic or MeshCore radio (it doesn't offer their Bluetooth service).") }
                }
            }
        } finally { _busy.value = null }
    }
}.onFailure { log("Couldn't connect by Bluetooth: ${it::class.simpleName}: ${it.message}") }

/**
 * A radio with Wi-Fi, over TCP: Meshtastic on port 4403, MeshCore companions on port 5000. [address] is its name or
 * IP address, with a port after a colon if it isn't the usual one.
 */
suspend fun WebHub.connectWifi(address: String, protocol: ProtocolType): Result<Unit> = runCatching {
    val (host, port) = IosTcpStream.parse(address, if (protocol == ProtocolType.MESHCORE) 5000 else 4403)
    require(host.isNotBlank()) { "Type the radio's name or IP address" }
    connectLock.withLock {
        _busy.value = "$host:$port"
        try {
            onRadio {
                val stream = IosTcpStream(host, port)
                stream.open().getOrThrow()
                when (protocol) {
                    ProtocolType.MESHCORE ->
                        attach(MeshCoreRadio(MeshCoreLink(stream, isSerial = true)), RadioInfo(ProtocolType.MESHCORE, "Wi-Fi", "$host:$port", false)) { stream.close() }
                    else -> {
                        val link = MeshtasticSerialLink(stream)
                        attach(MeshtasticRadio(link), RadioInfo(ProtocolType.MESHTASTIC, "Wi-Fi", "$host:$port", false)) { link.close() }
                    }
                }
            }
        } finally { _busy.value = null }
    }
}.onFailure { log("Couldn't connect over Wi-Fi: ${it.message}") }
