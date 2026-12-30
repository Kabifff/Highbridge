// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.pro.field

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import org.highbridge.core.protocol.*
import org.highbridge.feature.bridge.MeshBridgeEngine
import org.highbridge.feature.bridge.BridgeRule
import org.highbridge.feature.bridge.BridgeStats

data class SimMessage(val protocol: ProtocolType, val sender: String, val body: String, val status: String, val privateMessage: Boolean = false)
data class SimSnapshot(
    val nodes: List<MeshNode>,
    val messages: List<SimMessage> = emptyList(),
    val connected: Set<ProtocolType> = setOf(ProtocolType.MESHTASTIC, ProtocolType.MESHCORE),
    val bridgeEnabled: Boolean = true,
    val bidirectional: Boolean = true,
    val lossPercent: Int = 0,
    val attempts: Int = 0,
    val dropped: Int = 0,
    val stats: BridgeStats = BridgeStats(),
)

/**
 * In-memory sandbox. No Hub, Store, physical links, sockets, HTTP, or system
 * location. All commands are invoked sequentially by the UI (or a test).
 * The production MeshBridgeEngine handles forwarding and deduplication.
 */
class MeshSimulation(private val scope: CoroutineScope, private val roll: () -> Int = { kotlin.random.Random.nextInt(100) }) {
    companion object {
        val protocols = listOf(ProtocolType.MESHTASTIC, ProtocolType.MESHCORE)
        fun initialNodes(): List<MeshNode> = protocols.flatMapIndexed { group, p ->
            (1..3).map { i ->
                MeshNode("sim-$group-$i", "${p.shortTag}$i",
                    listOf("Base", "Trail", "Relay")[i-1] + " " + p.shortTag, p,
                    rssi = -65 - i * 9, snr = 10f - i * 2f, hopsAway = i-1,
                    latitude = 44.94 + group * .018 + i * .005,
                    longitude = -93.12 + group * .012 + i * .009,
                    batteryPct = 100 - i * 12)
            }
        }
    }
    private val _state = MutableStateFlow(SimSnapshot(initialNodes()))
    val state = _state.asStateFlow()
    private var sequence = 0
    private val transports = protocols.associateWith { VirtualTransport(it) }
    private var engine = newEngine()
    private fun newEngine() = MeshBridgeEngine(transports, scope)
    private fun change(f: (SimSnapshot) -> SimSnapshot) { _state.value = f(_state.value) }
    private fun add(m: SimMessage) = change { it.copy(messages = (it.messages + m).takeLast(250)) }
    private fun stats() = change { it.copy(stats = engine.stats.value.copy(isRunning = it.bridgeEnabled)) }

    fun setBridge(enabled: Boolean, bidirectional: Boolean = state.value.bidirectional) {
        change { it.copy(bridgeEnabled = enabled, bidirectional = bidirectional) }
        engine.updateRules(listOf(BridgeRule("simulation", ProtocolType.MESHTASTIC, 0,
            ProtocolType.MESHCORE, 0, bidirectional = bidirectional, enabled = enabled)))
        stats()
    }
    fun setLoss(percent: Int) = change { it.copy(lossPercent = percent.coerceIn(0,100)) }
    fun setConnected(p: ProtocolType, connected: Boolean) {
        require(p in protocols)
        change { it.copy(connected = if (connected) it.connected + p else it.connected - p) }
        transports.getValue(p).setConnected(connected)
        add(SimMessage(p, "System", if (connected) "Virtual radio reconnected" else "Virtual radio disconnected", "Event"))
    }
    fun tick() = change { s ->
        s.copy(nodes = s.nodes.mapIndexed { i,n ->
            if (n.protocol !in s.connected) n else n.copy(
                latitude = n.latitude!! + if (i % 2 == 0) .0004 else -.0003,
                longitude = n.longitude!! + .0002,
                batteryPct = ((n.batteryPct ?: 100) - 1).coerceAtLeast(0),
                rssi = ((n.rssi ?: -85) + if (i % 2 == 0) -1 else 1).coerceIn(-120,-35),
                lastHeardMs = System.currentTimeMillis())
        })
    }
    private fun passes(p: ProtocolType): Boolean {
        val s = state.value
        val ok = p in s.connected && roll() >= s.lossPercent
        change { it.copy(attempts = it.attempts + 1, dropped = it.dropped + if (ok) 0 else 1) }
        return ok
    }
    suspend fun send(nodeId: String, body: String, privateMessage: Boolean = false) {
        val node = state.value.nodes.firstOrNull { it.id == nodeId } ?: return
        val message = body.trim().take(500)
        if (message.isEmpty()) return
        val p = node.protocol
        if (!passes(p)) {
            add(SimMessage(p, node.shortName, message, "Dropped", privateMessage))
            return
        }
        add(SimMessage(p, node.shortName, message, "Received", privateMessage))
        val packet = MeshPacket("sim-in-${++sequence}", p, node.id, node.shortName,
            if (privateMessage) "sim-local" else null, 0, MeshPayload.Text(message))
        if (state.value.bridgeEnabled) engine.handleIncoming(packet, transports.getValue(p))
        stats()
    }
    fun reset() {
        engine.stop()
        _state.value = SimSnapshot(initialNodes())
        sequence = 0
        transports.values.forEach { it.setConnected(true) }
        engine = newEngine()
        stats()
    }

    private inner class VirtualTransport(override val protocol: ProtocolType) : MeshTransport {
        override val maxPayloadBytes = if (protocol == ProtocolType.MESHCORE) 160 else 228
        private val connection = MutableStateFlow<ConnectionState>(ConnectionState.Connected("Virtual radio", "sim-local"))
        override val connectionState: StateFlow<ConnectionState> = connection.asStateFlow()
        override val discoveredNodes = MutableStateFlow<List<MeshNode>>(emptyList())
        override val channels = MutableStateFlow(listOf(MeshChannel(0, "Demo public", protocol, false)))
        override val incomingPackets = emptyFlow<MeshPacket>()
        fun setConnected(on: Boolean) { connection.value = if (on) ConnectionState.Connected("Virtual radio", "sim-local") else ConnectionState.Disconnected }
        override suspend fun connect(address: String): Result<Unit> { setConnected(true); return Result.success(Unit) }
        override suspend fun disconnect() { setConnected(false) }
        override suspend fun sendText(channelIndex: Int, text: String, toNodeId: String?): Result<String> {
            if (!passes(protocol)) {
                add(SimMessage(protocol, "Bridge", text, "Dropped"))
                return Result.failure(IllegalStateException("Virtual radio disconnected or packet lost"))
            }
            add(SimMessage(protocol, "Bridge", text, "Forwarded"))
            return Result.success("sim-out-${++sequence}")
        }
        override suspend fun sendBinary(channelIndex: Int, portId: Int, data: ByteArray, toNodeId: String?): Result<String> =
            Result.failure(UnsupportedOperationException("Binary simulation is not implemented"))
    }
}
