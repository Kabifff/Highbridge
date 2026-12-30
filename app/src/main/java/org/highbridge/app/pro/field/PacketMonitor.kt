// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.pro.field

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.highbridge.core.protocol.*
import org.json.JSONObject
import java.time.Instant

/** Opt-in, bounded, metadata-only capture. No contents, IDs, positions or keys. */
data class PacketObservation(val protocol: ProtocolType, val type: String, val timestamp: Long, val bytes: Int? = null,
    val hops: Int? = null, val rssi: Int? = null, val snr: Float? = null) {
    fun json() = JSONObject().put("protocol",protocol.name).put("type",type).put("utc",Instant.ofEpochMilli(timestamp).toString())
        .put("bytes",bytes ?: JSONObject.NULL).put("hops",hops ?: JSONObject.NULL)
        .put("rssi_dbm",rssi ?: JSONObject.NULL).put("snr_db",snr ?: JSONObject.NULL)
}
class PacketMonitor(private val capacity: Int = 500) {
    init { require(capacity in 1..5000) }
    private val _active = MutableStateFlow(false)
    val active = _active.asStateFlow()
    private val _rows = MutableStateFlow<List<PacketObservation>>(emptyList())
    val rows = _rows.asStateFlow()
    @Synchronized fun start() { _active.value = true }
    @Synchronized fun stop() { _active.value = false }
    @Synchronized fun reset() { _active.value = false; _rows.value = emptyList() }
    @Synchronized fun clear() { _rows.value = emptyList() }
    @Synchronized fun observe(packet: MeshPacket) {
        if (!_active.value) return
        // Do not record any private message metadata.
        if (!packet.isBroadcast) return
        val (type,size) = when(val payload = packet.payload) {
            is MeshPayload.Text -> "Public text" to payload.body.toByteArray(Charsets.UTF_8).size
            is MeshPayload.Binary -> "Public binary" to payload.data.size
        }
        append(PacketObservation(packet.protocol,type,packet.timestampMs,size,packet.hops))
    }
    @Synchronized fun observe(event: RadioEvent.RxLog) {
        if (!_active.value) return
        // Low-level reports may be encrypted. Keep only aggregate RF metrics;
        // no sender, receiver, channel, path hash or decrypted data.
        val kind = if (event.protocol == ProtocolType.MESHCORE && event.routeType >= 0)
            org.highbridge.protocol.meshcore.MC.payloadTypeName(event.payloadType) + " · " + org.highbridge.protocol.meshcore.MC.routeTypeName(event.routeType)
        else "RF receive"
        append(PacketObservation(event.protocol,kind,event.timeMs,bytes=event.bytes.takeIf { it > 0 },hops=event.pathLen,rssi=event.rssi,snr=event.snr))
    }
    private fun append(row: PacketObservation) { _rows.value = (_rows.value + row).takeLast(capacity) }
}
