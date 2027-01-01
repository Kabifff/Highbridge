// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.protocol.meshtastic

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okio.ByteString.Companion.toByteString
import org.highbridge.core.protocol.ConnectionState
import org.highbridge.core.protocol.EncryptedChannel
import org.highbridge.core.protocol.LoRaAirtime
import org.highbridge.core.protocol.MeshChannel
import org.highbridge.core.protocol.MeshNode
import org.highbridge.core.protocol.MeshPacket
import org.highbridge.core.protocol.MeshPayload
import org.highbridge.core.protocol.MeshRadio
import org.highbridge.core.protocol.MeshtasticLoRaConfig
import org.highbridge.core.protocol.MeshtasticModemPreset
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.core.protocol.RadioEvent
import org.meshtastic.proto.AdminMessage
import org.meshtastic.proto.Channel
import org.meshtastic.proto.ChannelSettings
import org.meshtastic.proto.Config
import org.meshtastic.proto.Data
import org.meshtastic.proto.FromRadio
import org.meshtastic.proto.Heartbeat
import org.meshtastic.proto.NodeInfo
import org.meshtastic.proto.NeighborInfo
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.Position
import org.meshtastic.proto.Waypoint
import org.meshtastic.proto.RouteDiscovery
import org.meshtastic.proto.Routing
import org.meshtastic.proto.Telemetry
import org.meshtastic.proto.ToRadio
import org.meshtastic.proto.User
import java.security.SecureRandom
import org.meshtastic.proto.MeshPacket as MtPacket

/**
 * Meshtastic client over BLE or USB serial.
 * Handshake: send want_config_id, receive my_info / node_info / channel / config until config_complete_id.
 */
class MeshtasticRadio(private val link: MeshtasticLink) : MeshRadio {
    override val protocol = ProtocolType.MESHTASTIC
    /** Meshtastic Data payload limit (DATA_PAYLOAD_LEN = 233). */
    override val maxPayloadBytes: Int = 228

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val rng = SecureRandom()
    private val _state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    override val connectionState: StateFlow<ConnectionState> = _state
    private val nodes = linkedMapOf<Int, MeshNode>()
    private val _nodes = MutableStateFlow<List<MeshNode>>(emptyList())
    override val discoveredNodes: StateFlow<List<MeshNode>> = _nodes
    private val _channels = MutableStateFlow<List<MeshChannel>>(emptyList())
    override val channels: StateFlow<List<MeshChannel>> = _channels
    private val _incoming = MutableSharedFlow<MeshPacket>(extraBufferCapacity = 256, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val incomingPackets: Flow<MeshPacket> = _incoming.asSharedFlow()
    private val _events = MutableSharedFlow<RadioEvent>(extraBufferCapacity = 512, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val events: Flow<RadioEvent> = _events.asSharedFlow()
    private val _myId = MutableStateFlow<String?>(null)
    override val myNodeId: StateFlow<String?> = _myId
    private val _device = MutableStateFlow<String?>(null)
    override val deviceInfo: StateFlow<String?> = _device

    private var myNum = 0
    private var configId = 0
    private val configDone = MutableStateFlow(false)
    private val channelSlots = sortedMapOf<Int, Channel>()
    private var loraConfig: Config.LoRaConfig? = null
    /** True when the radio already uses [region] with [preset] (so re-applying would only cause a needless restart). */
    fun usesLoRa(region: Int, preset: Int): Boolean = loraConfig?.let { it.use_preset && it.region.value == region && it.modem_preset.value == preset } == true
    private var heartbeat: Job? = null

    /** Current LoRa settings read from the radio, if known. */
    val currentLora: Config.LoRaConfig? get() = loraConfig

    /** The key (PSK) of the channel in [index], as the radio reported it, for sharing; null if the slot is empty. */
    fun channelKey(index: Int): ByteArray? = channelSlots[index]?.takeIf { it.role != Channel.Role.DISABLED }?.settings?.psk?.toByteArray()

    override suspend fun connect(address: String): Result<Unit> = runCatching {
        _state.value = ConnectionState.Connecting(link.name)
        link.open()
        scope.launch(start = CoroutineStart.UNDISPATCHED) { link.frames.collect { runCatching { handle(FromRadio.ADAPTER.decode(it)) } } }
        scope.launch(start = CoroutineStart.UNDISPATCHED) { link.logs.collect { _events.emit(RadioEvent.Log(protocol, it)) } }
        configId = rng.nextInt(Int.MAX_VALUE - 1) + 1
        link.send(ToRadio(want_config_id = configId).encode())
        link.afterWantConfig()
        val ok = withTimeoutOrNull(45_000) { configDone.first { it } }
        if (ok == null) error("The radio didn't finish sending its settings. Is it a Meshtastic radio?")
        _state.value = ConnectionState.Connected(link.name, _myId.value ?: "?")
        heartbeat = scope.launch {
            while (isActive) { delay(5 * 60_000L); runCatching { link.send(ToRadio(heartbeat = Heartbeat()).encode()) } }
        }
        scope.launch {
            link.connected.first { !it }
            // Stop working for a radio that's gone. A leftover MQTT session would fight the reconnected radio's, which
            // uses the same client id, so the broker would keep dropping one for the other.
            heartbeat?.cancel()
            mqttProxy.stop()
            _state.value = ConnectionState.Error("${link.name} disconnected")
            link.close()
        }
        Unit
    }.onFailure {
        _state.value = ConnectionState.Error(it.message ?: "Connection failed")
        mqttProxy.stop()
        link.close()
        scope.cancel()
    }

    override suspend fun disconnect() {
        heartbeat?.cancel()
        runCatching { link.send(ToRadio(disconnect = true).encode()) }
        mqttProxy.stop()
        scope.cancel() // first, so the drop watcher doesn't report a user disconnect as an error
        link.close()
        _state.value = ConnectionState.Disconnected
    }

    private suspend fun handle(f: FromRadio) {
        f.my_info?.let {
            myNum = it.my_node_num
            _myId.value = idOf(myNum)
        }
        f.metadata?.let { md ->
            _device.value = "Meshtastic ${md.firmware_version} · ${md.hw_model.name}"; _settings.update { it.copy(metadata = md) }
            _mirrorScreen.value = MirrorScreen.of(md.display)
        }
        f.display_palette?.let { mirror.onPalette(it) }
        f.display_frame?.let { fr -> mirror.onFrame(fr)?.let { _mirrorFrame.value = it } }
        f.node_info?.let { if (it.num == myNum) { ownUser = it.user; _settings.update { st -> st.copy(owner = it.user) } }; upsertNode(it) }
        f.channel?.let { ch ->
            channelSlots[ch.index] = ch
            _settings.update { it.copy(channels = it.channels + (ch.index to ch)) }
            _channels.value = channelSlots.values.filter { it.role != Channel.Role.DISABLED }.map {
                MeshChannel(it.index, it.settings?.name?.ifBlank { if (it.index == 0) "Primary" else "Channel ${it.index}" } ?: "Channel ${it.index}",
                    protocol, isEncrypted = (it.settings?.psk?.size ?: 0) > 1)
            }
        }
        f.config?.lora?.let { loraConfig = it }
        f.config?.let { c -> _settings.update { merge(it, c) } }
        f.moduleConfig?.let { m -> _settings.update { mergeModule(it, m) } }
        f.deviceuiConfig?.let { ui -> _settings.update { it.copy(deviceUi = ui) } }
        f.clientNotification?.let { n ->
            if (n.message.isNotBlank()) { _events.emit(RadioEvent.Log(protocol, "Radio says: ${n.message}")); _notices.tryEmit(n.message) }
        }
        f.log_record?.let { _events.emit(RadioEvent.Log(protocol, "${it.source}: ${it.message}")) }
        f.lockdown_status?.let { st ->
            _lockdown.value = Lockdown(st.state.name, st.lock_reason, st.boots_remaining, st.valid_until_epoch.toLong() and 0xFFFFFFFFL, st.backoff_seconds)
            if (st.state == org.meshtastic.proto.LockdownStatus.State.LOCKED)
                _events.emit(RadioEvent.Log(protocol, "This radio is in lockdown mode and locked. Enter its passphrase under Meshtastic settings › Lockdown mode."))
        }
        f.mqttClientProxyMessage?.let { m ->
            mqttProxy.publish(m.topic, m.data_?.toByteArray() ?: m.text?.toByteArray() ?: ByteArray(0), m.retained)
        }
        if (f.config_complete_id != null && f.config_complete_id == configId) { configDone.value = true; refreshMqttProxy() }
        if (f.rebooted == true) { configDone.value = false; runCatching { link.send(ToRadio(want_config_id = configId).encode()) } }
        f.packet?.let { handlePacket(it) }
    }

    private fun upsertNode(n: NodeInfo) {
        val old = nodes[n.num]
        // Radios without a GPS fix report 0, 0; treat only that pair as "no position", so a node on the
        // equator or the prime meridian still keeps a real zero.
        val pos = n.position?.takeIf { (it.latitude_i ?: 0) != 0 || (it.longitude_i ?: 0) != 0 }
        val node = MeshNode(
            id = idOf(n.num),
            shortName = n.user?.short_name?.ifBlank { null } ?: old?.shortName ?: idOf(n.num).takeLast(4),
            longName = n.user?.long_name?.ifBlank { null } ?: old?.longName ?: idOf(n.num),
            protocol = protocol,
            snr = n.snr.takeIf { it != 0f } ?: old?.snr,
            hopsAway = n.hops_away ?: old?.hopsAway ?: 0,
            latitude = pos?.let { (it.latitude_i ?: 0) * 1e-7 } ?: old?.latitude,
            longitude = pos?.let { (it.longitude_i ?: 0) * 1e-7 } ?: old?.longitude,
            batteryPct = n.device_metrics?.battery_level ?: old?.batteryPct,
            voltage = n.device_metrics?.voltage ?: old?.voltage,
            lastHeardMs = if (n.last_heard > 0) n.last_heard * 1000L else old?.lastHeardMs ?: 0L,
        )
        if (old == null && n.num != 0 && n.num != myNum) discovered()
        nodes[n.num] = node
        publishNodes(node)
    }

    // Count only first sightings after initial radio sync. Never include received names in the summary.
    private val discoveries = MutableStateFlow(0)
    private fun discovered() {
        if (!configDone.value || discoveries.getAndUpdate { it + 1 } != 0) return
        scope.launch {
            delay(10_000)
            val count = discoveries.getAndUpdate { 0 }
            if (_state.value is ConnectionState.Connected) {
                _events.emit(RadioEvent.Notice(protocol, org.highbridge.core.protocol.NoticeKind.NEW_CONTACT,
                    if (count == 1) "1 new Meshtastic node" else "$count new Meshtastic nodes"))
            }
        }
    }

    private fun publishNodes(changed: MeshNode) {
        _nodes.value = nodes.values.filter { it.id != _myId.value }.sortedByDescending { it.lastHeardMs }
        _events.tryEmit(RadioEvent.NodeUpdated(protocol, changed))
    }

    private fun touch(num: Int, snr: Float?, rssi: Int?, hops: Int?, edit: (MeshNode) -> MeshNode = { it }) {
        if (num == 0 || num == myNum) return
        if (num !in nodes.keys) discovered()
        val old = nodes[num] ?: MeshNode(idOf(num), idOf(num).takeLast(4), idOf(num), protocol)
        val n = edit(old.copy(snr = snr ?: old.snr, rssi = rssi ?: old.rssi, hopsAway = hops ?: old.hopsAway, lastHeardMs = System.currentTimeMillis()))
        nodes[num] = n
        publishNodes(n)
    }

    /**
     * The repeater that passed a packet on to us. Firmware 2.6 and newer only gives the last byte of its node number,
     * so it's named when exactly one known node ends in that byte. Null when the packet came straight from its sender.
     */
    private fun relayOf(relayByte: Int, from: Int, hops: Int?): String? {
        val b = relayByte and 0xFF
        if (b == 0 || hops == null || hops == 0 || b == (from and 0xFF)) return null
        val matches = nodes.keys.filter { (it and 0xFF) == b && it != myNum }
        return if (matches.size == 1) idOf(matches[0]) else "%02x".format(b)
    }

    private suspend fun handlePacket(p: MtPacket) {
        val d = p.decoded ?: return
        val from = idOf(p.from)
        val hops = if (p.hop_start > 0) (p.hop_start - p.hop_limit).coerceAtLeast(0) else null
        val snr = p.rx_snr.takeIf { it != 0f }
        val rssi = p.rx_rssi?.takeIf { it != 0 }
        touch(p.from, snr, rssi, hops)
        if (p.from != myNum) _events.emit(RadioEvent.Heard(protocol, from, snr, rssi, hops))
        val toId = if (p.to == BROADCAST) null else idOf(p.to)
        val bytes = d.payload.toByteArray()
        val relay = relayOf(p.relay_node, p.from, hops)
        when (d.portnum) {
            PortNum.TEXT_MESSAGE_APP -> _incoming.emit(MeshPacket(idOf(p.id), protocol, from, nodes[p.from]?.shortName ?: from.takeLast(4),
                toId, p.channel, MeshPayload.Text(bytes.decodeToString(), replyTo = d.reply_id.takeIf { it != 0 }?.let { idOf(it) }, emoji = d.emoji != 0),
                hops = hops, relayNode = relay))
            PortNum.WAYPOINT_APP -> runCatching { Waypoint.ADAPTER.decode(bytes) }.getOrNull()?.let { w ->
                val lat = w.latitude_i ?: return@let
                val lon = w.longitude_i ?: return@let
                val expire = w.expire.toLong() and 0xFFFFFFFFL
                _events.emit(RadioEvent.Waypoint(protocol, w.id, w.name, w.description, lat * 1e-7, lon * 1e-7, w.icon, expire * 1000,
                    from, deleted = expire in 1 until System.currentTimeMillis() / 1000))
            }
            PortNum.POSITION_APP -> runCatching { Position.ADAPTER.decode(bytes) }.getOrNull()?.let { pos ->
                val lat = pos.latitude_i ?: return@let
                val lon = pos.longitude_i ?: return@let
                if (lat == 0 && lon == 0) return@let // no GPS fix
                touch(p.from, null, null, null) { it.copy(latitude = lat * 1e-7, longitude = lon * 1e-7) }
                _events.emit(RadioEvent.Position(protocol, from, lat * 1e-7, lon * 1e-7, pos.altitude, if (pos.time > 0) pos.time * 1000L else System.currentTimeMillis()))
            }
            PortNum.NODEINFO_APP -> runCatching { User.ADAPTER.decode(bytes) }.getOrNull()?.let { u ->
                touch(p.from, null, null, null) { it.copy(shortName = u.short_name.ifBlank { it.shortName }, longName = u.long_name.ifBlank { it.longName }) }
            }
            PortNum.TELEMETRY_APP -> runCatching { Telemetry.ADAPTER.decode(bytes) }.getOrNull()?.let { t ->
                val dm = t.device_metrics; val em = t.environment_metrics
                if (dm != null) touch(p.from, null, null, null) { it.copy(batteryPct = dm.battery_level ?: it.batteryPct, voltage = dm.voltage ?: it.voltage) }
                _events.emit(RadioEvent.Telemetry(protocol, from, if (t.time > 0) t.time * 1000L else System.currentTimeMillis(),
                    batteryPct = dm?.battery_level, voltage = dm?.voltage ?: em?.voltage, channelUtil = dm?.channel_utilization, airUtilTx = dm?.air_util_tx,
                    temperatureC = em?.temperature, humidityPct = em?.relative_humidity, pressureHpa = em?.barometric_pressure,
                    readings = TelemetryReadings.of(t)))
            }
            PortNum.ROUTING_APP -> runCatching { Routing.ADAPTER.decode(bytes) }.getOrNull()?.let { r ->
                if (d.request_id != 0) {
                    val err = r.error_reason
                    val ok = err == null || err == Routing.Error.NONE
                    _events.emit(RadioEvent.Ack(protocol, idOf(d.request_id), ok, if (ok) null else err?.name))
                }
                r.route_reply?.let { emitRoute(p.from, it) }
            }
            PortNum.TRACEROUTE_APP -> if (d.request_id != 0) runCatching { RouteDiscovery.ADAPTER.decode(bytes) }.getOrNull()?.let { emitRoute(p.from, it) }
            PortNum.RANGE_TEST_APP -> _events.emit(RadioEvent.RangeTest(protocol, from, bytes.decodeToString(), snr, rssi, System.currentTimeMillis()))
            PortNum.NEIGHBORINFO_APP -> runCatching { NeighborInfo.ADAPTER.decode(bytes) }.getOrNull()?.let { ni ->
                // Who this node hears directly, with the signal of each link: broadcast every few hours, or an answer to a request.
                val reporter = if (ni.node_id != 0) idOf(ni.node_id) else from
                val list = ni.neighbors.filter { it.node_id != 0 }.map { NeighborLink(idOf(it.node_id), it.snr.takeIf { s -> s != 0f }) }
                _neighbors.update { it + (reporter to NeighborReport(System.currentTimeMillis(), list, ni.node_broadcast_interval_secs)) }
            }
            PortNum.ADMIN_APP -> runCatching { AdminMessage.ADAPTER.decode(bytes) }.getOrNull()?.let { a ->
                if (a.session_passkey.size > 0) passkeys[p.from] = a.session_passkey
                if (a.session_passkey.size > 0) passkeyAt[p.from] = System.currentTimeMillis()
                // Our own radio answers our local requests too (owner, canned messages, ringtone, touchscreen settings).
                val local = p.from == myNum
                val cur = if (local) _settings.value else _remote.value[from] ?: Settings()
                var next = cur
                a.get_config_response?.let { c -> next = merge(next, c) }
                a.get_module_config_response?.let { m -> next = mergeModule(next, m) }
                a.get_owner_response?.let { u -> next = next.copy(owner = u) }
                a.get_ui_config_response?.let { ui -> next = next.copy(deviceUi = ui) }
                a.get_canned_message_module_messages_response?.let { t -> next = next.copy(cannedText = t) }
                a.get_ringtone_response?.let { t -> next = next.copy(ringtone = t) }
                a.get_channel_response?.let { ch -> next = next.copy(channels = next.channels + (ch.index to ch)) }
                a.get_device_metadata_response?.let { md -> next = next.copy(metadata = md) }
                if (next != cur) { if (local) _settings.value = next else _remote.update { it + (from to next) } }
                if (local) a.get_config_response?.lora?.let { loraConfig = it }
                if (local) a.get_device_metadata_response?.let { _device.value = "Meshtastic ${it.firmware_version} · ${it.hw_model.name}" }
                _events.emit(RadioEvent.AdminReply(protocol, from, a.toString().take(400)))
            }
            PortNum.MESH_BEACON_APP -> runCatching { org.meshtastic.proto.MeshBeacon.ADAPTER.decode(bytes) }.getOrNull()?.let { b ->
                val inv = BeaconInvite.of(b, from, nodes[p.from]?.longName ?: from, System.currentTimeMillis()) ?: return@let
                _beacons.value = (listOf(inv) + _beacons.value.filter { it.key != inv.key }).take(20)
                _events.emit(RadioEvent.Log(protocol, "Mesh beacon from ${inv.fromName}: ${inv.message.ifBlank { inv.summary() }}"))
            }
            PortNum.PRIVATE_APP -> _incoming.emit(MeshPacket(idOf(p.id), protocol, from, nodes[p.from]?.shortName ?: from.takeLast(4),
                toId, p.channel, MeshPayload.Binary(PortNum.PRIVATE_APP.value, bytes)))
            else -> {}
        }
    }

    private suspend fun emitRoute(destNum: Int, r: RouteDiscovery) {
        _events.emit(RadioEvent.Route(protocol, idOf(destNum), r.route.map { idOf(it) }, r.snr_towards.map { it / 4f },
            r.route_back.map { idOf(it) }, r.snr_back.map { it / 4f }))
    }

    private fun newPacketId(): Int = rng.nextInt(Int.MAX_VALUE - 1) + 1

    private suspend fun sendData(channelIndex: Int, to: Int, port: PortNum, payload: ByteArray, wantAck: Boolean, wantResponse: Boolean = false,
                                 replyId: Int = 0, emoji: Boolean = false): String {
        require(payload.size <= 233) { "Too large for one Meshtastic packet" }
        val id = newPacketId()
        val pkt = MtPacket(to = to, channel = channelIndex, id = id, want_ack = wantAck, hop_limit = loraConfig?.hop_limit?.takeIf { it > 0 } ?: 3,
            decoded = Data(portnum = port, payload = payload.toByteString(), want_response = wantResponse, reply_id = replyId, emoji = if (emoji) 1 else 0))
        link.send(ToRadio(packet = pkt).encode())
        val preset = loraConfig?.modem_preset?.value?.let { MeshtasticModemPreset.fromCode(it) } ?: MeshtasticModemPreset.LONG_FAST
        _events.tryEmit(RadioEvent.Airtime(protocol, LoRaAirtime.timeOnAirMs(payload.size + 32, LoRaAirtime.forPreset(preset)).toLong()))
        return idOf(id)
    }

    private fun numOf(id: String?): Int = if (id == null) BROADCAST else id.removePrefix("!").toLong(16).toInt()

    override suspend fun sendText(channelIndex: Int, text: String, toNodeId: String?): Result<String> = runCatching {
        sendData(channelIndex, numOf(toNodeId), PortNum.TEXT_MESSAGE_APP, text.toByteArray(), wantAck = true)
    }

    override suspend fun sendText(channelIndex: Int, text: String, toNodeId: String?, replyTo: String?, emoji: Boolean): Result<String> = runCatching {
        sendData(channelIndex, numOf(toNodeId), PortNum.TEXT_MESSAGE_APP, text.toByteArray(), wantAck = true,
            replyId = replyTo?.let { runCatching { numOf(it) }.getOrDefault(0) } ?: 0, emoji = emoji)
    }

    override suspend fun sendWaypoint(channelIndex: Int, id: Int, name: String, description: String, lat: Double, lon: Double, icon: Int, expireMs: Long): Result<Int> = runCatching {
        val wid = if (id != 0) id else (newPacketId() and 0x7FFFFFFF).coerceAtLeast(1)
        val w = Waypoint(id = wid, latitude_i = (lat * 1e7).toInt(), longitude_i = (lon * 1e7).toInt(), expire = (expireMs / 1000).toInt(),
            name = fitBytes(name, 29), description = fitBytes(description, 99), icon = icon)
        sendData(channelIndex, BROADCAST, PortNum.WAYPOINT_APP, w.encode(), wantAck = false)
        wid
    }

    /** Position broadcast with want_ack: the radio reports an (implicit) ack once a neighbour rebroadcasts it. */
    override suspend fun sendWardrivePing(lat: Double, lon: Double): Result<String> = runCatching {
        val pos = Position(latitude_i = (lat * 1e7).toInt(), longitude_i = (lon * 1e7).toInt(), time = (System.currentTimeMillis() / 1000).toInt())
        sendData(0, BROADCAST, PortNum.POSITION_APP, pos.encode(), wantAck = true)
    }

    override suspend fun sendBinary(channelIndex: Int, portId: Int, data: ByteArray, toNodeId: String?): Result<String> = runCatching {
        val port = PortNum.fromValue(portId) ?: PortNum.PRIVATE_APP
        sendData(channelIndex, numOf(toNodeId), port, data, wantAck = toNodeId != null)
    }

    /** How good the phone's (or computer's) GPS fix is, sent along with positions so other apps can judge them. */
    data class GpsQuality(val satsInView: Int? = null, val pdop: Double? = null, val hdop: Double? = null)
    @Volatile var gpsQuality: GpsQuality? = null

    override suspend fun sendPosition(lat: Double, lon: Double, altitudeM: Int?): Result<Unit> = runCatching {
        val q = gpsQuality
        // DOP goes on the air in hundredths, as the firmware sends it.
        val pos = Position(latitude_i = (lat * 1e7).toInt(), longitude_i = (lon * 1e7).toInt(), altitude = altitudeM,
            time = (System.currentTimeMillis() / 1000).toInt(), location_source = Position.LocSource.LOC_EXTERNAL,
            sats_in_view = q?.satsInView?.coerceIn(0, 255) ?: 0,
            PDOP = q?.pdop?.let { (it * 100).toInt().coerceIn(0, 9999) } ?: 0,
            HDOP = q?.hdop?.let { (it * 100).toInt().coerceIn(0, 9999) } ?: 0)
        sendData(0, BROADCAST, PortNum.POSITION_APP, pos.encode(), wantAck = false)
    }

    /** One node another hears directly, and how well (SNR in dB, if it said). */
    data class NeighborLink(val nodeId: String, val snr: Float?)
    /** A node's list of the nodes it hears directly, as it last sent it. */
    data class NeighborReport(val timeMs: Long, val neighbors: List<NeighborLink>, val intervalSecs: Int = 0)
    private val _neighbors = MutableStateFlow<Map<String, NeighborReport>>(emptyMap())
    /** Neighbor lists heard on the mesh or asked for, by node id. */
    val neighbors: StateFlow<Map<String, NeighborReport>> = _neighbors

    /**
     * Asks a node for the nodes it hears directly. It answers if its neighbor info module is on; firmware 2.5 and later
     * answer at most every few minutes, and the answer also shows up whenever the node broadcasts it.
     */
    suspend fun requestNeighborInfo(nodeId: String): Result<Unit> = runCatching {
        sendData(0, numOf(nodeId), PortNum.NEIGHBORINFO_APP, NeighborInfo(node_id = myNum).encode(), wantAck = false, wantResponse = true)
    }

    override suspend fun requestTraceroute(nodeId: String): Result<Unit> = runCatching {
        sendData(0, numOf(nodeId), PortNum.TRACEROUTE_APP, RouteDiscovery().encode(), wantAck = false, wantResponse = true)
    }

    suspend fun sendRangeTest(seq: Int): Result<String> = runCatching {
        sendData(0, BROADCAST, PortNum.RANGE_TEST_APP, "seq $seq".toByteArray(), wantAck = false)
    }

    /** MQTT client proxy: runs while the radio's MQTT module asks for it (proxy to client enabled). */
    val mqttProxy = MqttProxy(scope, { topic, payload, retained ->
        link.send(ToRadio(mqttClientProxyMessage = org.meshtastic.proto.MqttClientProxyMessage(topic = topic, data_ = payload.toByteString(), retained = retained)).encode())
    }, { _events.tryEmit(RadioEvent.Log(protocol, it)) })

    /** Starts or stops the proxy to match the radio's MQTT settings and channels with downlink on. */
    fun refreshMqttProxy() {
        val m = _settings.value.mqtt
        if (m == null || !m.enabled || !m.proxy_to_client_enabled) { mqttProxy.stop(); return }
        val addr = m.address.ifBlank { MqttProxy.DEFAULT_HOST }
        val host = addr.substringBefore(':')
        val port = addr.substringAfter(':', "").toIntOrNull() ?: if (m.tls_enabled) 8883 else 1883
        val root = m.root.ifBlank { "msh" }
        val chans = channelSlots.values.filter { it.role != Channel.Role.DISABLED && it.settings?.downlink_enabled == true }
            .map { it.settings?.name?.ifBlank { null } ?: "LongFast" }
        val topics = (chans.flatMap { listOf("$root/2/e/$it/+") + if (m.json_enabled) listOf("$root/2/json/$it/+") else emptyList() } + "$root/2/e/PKI/+").distinct()
        mqttProxy.start(MqttProxy.Config(host, port, m.tls_enabled, m.username.ifBlank { if (addr == MqttProxy.DEFAULT_HOST) MqttProxy.DEFAULT_USER else "" },
            m.password.ifBlank { if (addr == MqttProxy.DEFAULT_HOST) MqttProxy.DEFAULT_PASS else "" }, "highbridge-" + (myNodeId.value ?: "x").removePrefix("!"), topics))
    }

    /** Everything the radio reported about its settings during the handshake, kept current as you change it. */
    data class Settings(
        val device: Config.DeviceConfig? = null, val position: Config.PositionConfig? = null, val power: Config.PowerConfig? = null,
        val lora: Config.LoRaConfig? = null, val security: Config.SecurityConfig? = null, val network: Config.NetworkConfig? = null,
        val display: Config.DisplayConfig? = null,
        val mqtt: org.meshtastic.proto.ModuleConfig.MQTTConfig? = null, val telemetry: org.meshtastic.proto.ModuleConfig.TelemetryConfig? = null,
        val neighborInfo: org.meshtastic.proto.ModuleConfig.NeighborInfoConfig? = null, val storeForward: org.meshtastic.proto.ModuleConfig.StoreForwardConfig? = null,
        val rangeTest: org.meshtastic.proto.ModuleConfig.RangeTestConfig? = null, val externalNotification: org.meshtastic.proto.ModuleConfig.ExternalNotificationConfig? = null,
        val cannedMessage: org.meshtastic.proto.ModuleConfig.CannedMessageConfig? = null, val detectionSensor: org.meshtastic.proto.ModuleConfig.DetectionSensorConfig? = null,
        val paxcounter: org.meshtastic.proto.ModuleConfig.PaxcounterConfig? = null,
        val serial: org.meshtastic.proto.ModuleConfig.SerialConfig? = null, val audio: org.meshtastic.proto.ModuleConfig.AudioConfig? = null,
        val remoteHardware: org.meshtastic.proto.ModuleConfig.RemoteHardwareConfig? = null, val ambientLighting: org.meshtastic.proto.ModuleConfig.AmbientLightingConfig? = null,
        val tak: org.meshtastic.proto.ModuleConfig.TAKConfig? = null,
        val trafficManagement: org.meshtastic.proto.ModuleConfig.TrafficManagementConfig? = null,
        val bluetooth: Config.BluetoothConfig? = null,
        val statusMessage: org.meshtastic.proto.ModuleConfig.StatusMessageConfig? = null,
        val meshBeacon: org.meshtastic.proto.ModuleConfig.MeshBeaconConfig? = null,
        /** Touchscreen (MUI) settings; only radios with that interface have them. */
        val deviceUi: org.meshtastic.proto.DeviceUIConfig? = null,
        val owner: User? = null,
        val cannedText: String? = null,
        val ringtone: String? = null,
        /** Channel slots by index, disabled ones included. */
        val channels: Map<Int, Channel> = emptyMap(),
        val metadata: org.meshtastic.proto.DeviceMetadata? = null,
    ) {
        // 2.8 reduced the NodeInfo long name to 25 UTF-8 bytes. Use the target's
        // metadata for remote edits. Keep the previous limit for unknown firmware.
        fun fitOwnerName(name: String): String {
            val parts = metadata?.firmware_version?.trim()?.removePrefix("v")?.split('.')
            val major = parts?.getOrNull(0)?.toIntOrNull() ?: 0
            val minor = parts?.getOrNull(1)?.toIntOrNull() ?: 0
            return fitBytes(name, if (major > 2 || (major == 2 && minor >= 8)) 25 else 39)
        }

        fun mutedConversation(conv: String): Boolean {
            val prefix = "MESHTASTIC:ch:"
            if (!conv.startsWith(prefix)) return false
            val index = conv.removePrefix(prefix).toIntOrNull() ?: return false
            return channels[index]?.settings?.module_settings?.is_muted == true
        }

        /** One part's current settings as protobuf bytes, or null if the radio hasn't sent it yet. */
        fun bytesOf(s: MtSection): ByteArray? = when (s) {
            MtSection.DEVICE -> device?.encode(); MtSection.POSITION -> position?.encode(); MtSection.POWER -> power?.encode()
            MtSection.NETWORK -> network?.encode(); MtSection.DISPLAY -> display?.encode(); MtSection.LORA -> lora?.encode()
            MtSection.BLUETOOTH -> bluetooth?.encode(); MtSection.SECURITY -> security?.encode(); MtSection.UI -> deviceUi?.encode()
            MtSection.MQTT -> mqtt?.encode(); MtSection.SERIAL -> serial?.encode(); MtSection.ALERTS -> externalNotification?.encode()
            MtSection.STORE_FORWARD -> storeForward?.encode(); MtSection.RANGE_TEST -> rangeTest?.encode(); MtSection.TELEMETRY -> telemetry?.encode()
            MtSection.CANNED -> cannedMessage?.encode(); MtSection.AUDIO -> audio?.encode(); MtSection.REMOTE_HARDWARE -> remoteHardware?.encode()
            MtSection.NEIGHBORS -> neighborInfo?.encode(); MtSection.AMBIENT_LIGHT -> ambientLighting?.encode(); MtSection.DETECTION -> detectionSensor?.encode()
            MtSection.PAXCOUNTER -> paxcounter?.encode(); MtSection.STATUS -> statusMessage?.encode(); MtSection.TRAFFIC -> trafficManagement?.encode()
            MtSection.TAK -> tak?.encode(); MtSection.BEACON -> meshBeacon?.encode(); MtSection.OWNER -> owner?.encode()
            MtSection.CANNED_TEXT, MtSection.RINGTONE, MtSection.CHANNELS, MtSection.METADATA -> null
        }
        /** Whether this radio reports it was built without [s]. */
        fun excludes(s: MtSection) = s.excluded != 0 && ((metadata?.excluded_modules ?: 0) and s.excluded) != 0
    }
    private val _settings = MutableStateFlow(Settings())
    val settings: StateFlow<Settings> = _settings

    private fun merge(cur: Settings, c: Config) = cur.copy(device = c.device ?: cur.device, position = c.position ?: cur.position, power = c.power ?: cur.power,
        lora = c.lora ?: cur.lora, security = mergeSecurity(cur.security, c.security), network = c.network ?: cur.network, display = c.display ?: cur.display,
        bluetooth = c.bluetooth ?: cur.bluetooth)
    /** A security reply without the private key (remote nodes never send it) keeps the copy we already hold. */
    private fun mergeSecurity(cur: Config.SecurityConfig?, new: Config.SecurityConfig?): Config.SecurityConfig? =
        if (new == null) cur else if (new.private_key.size == 0 && cur != null && cur.private_key.size == 32 && new.public_key == cur.public_key) new.copy(private_key = cur.private_key) else new
    private fun mergeModule(cur: Settings, m: org.meshtastic.proto.ModuleConfig) = cur.copy(mqtt = m.mqtt ?: cur.mqtt, telemetry = m.telemetry ?: cur.telemetry,
        neighborInfo = m.neighbor_info ?: cur.neighborInfo, storeForward = m.store_forward ?: cur.storeForward, rangeTest = m.range_test ?: cur.rangeTest,
        externalNotification = m.external_notification ?: cur.externalNotification, cannedMessage = m.canned_message ?: cur.cannedMessage,
        detectionSensor = m.detection_sensor ?: cur.detectionSensor, paxcounter = m.paxcounter ?: cur.paxcounter, serial = m.serial ?: cur.serial, audio = m.audio ?: cur.audio,
                remoteHardware = m.remote_hardware ?: cur.remoteHardware, ambientLighting = m.ambient_lighting ?: cur.ambientLighting, tak = m.tak ?: cur.tak,
                trafficManagement = m.traffic_management ?: cur.trafficManagement, statusMessage = m.statusmessage ?: cur.statusMessage,
                meshBeacon = m.mesh_beacon ?: cur.meshBeacon)

    /**
     * The whole radio setup as a Meshtastic DeviceProfile (the same .cfg format the official apps export):
     * owner names, every config and module section, and canned messages.
     */
    fun exportProfile(longName: String?, shortName: String?): ByteArray {
        val st = _settings.value
        val cfg = org.meshtastic.proto.LocalConfig(device = st.device, position = st.position, power = st.power, network = st.network,
            display = st.display, lora = st.lora, bluetooth = st.bluetooth, security = st.security)
        val mods = org.meshtastic.proto.LocalModuleConfig(mqtt = st.mqtt, serial = st.serial, external_notification = st.externalNotification,
            store_forward = st.storeForward, range_test = st.rangeTest, telemetry = st.telemetry, canned_message = st.cannedMessage, audio = st.audio,
            remote_hardware = st.remoteHardware, neighbor_info = st.neighborInfo, ambient_lighting = st.ambientLighting,
            detection_sensor = st.detectionSensor, paxcounter = st.paxcounter, traffic_management = st.trafficManagement, tak = st.tak,
            statusmessage = st.statusMessage, mesh_beacon = st.meshBeacon)
        val fixed = if (st.position?.fixed_position == true) nodes[myNum]?.let { n ->
            val lat = n.latitude; val lon = n.longitude
            if (lat != null && lon != null) Position(latitude_i = (lat * 1e7).toInt(), longitude_i = (lon * 1e7).toInt()) else null
        } else null
        return org.meshtastic.proto.DeviceProfile(long_name = longName, short_name = shortName, config = cfg, module_config = mods,
            fixed_position = fixed, ringtone = st.ringtone, canned_messages = st.cannedText,
            is_unmessagable = st.owner?.is_unmessagable, is_licensed = st.owner?.is_licensed).encode()
    }

    /** Writes a DeviceProfile back to the radio in one edit transaction. The radio reboots afterwards. Returns the sections written. */
    suspend fun importProfile(bytes: ByteArray, keepSecurity: Boolean = true): Result<Int> = runCatching {
        val p = org.meshtastic.proto.DeviceProfile.ADAPTER.decode(bytes)
        var n = 0
        admin(AdminMessage(begin_edit_settings = true))
        if (p.long_name != null || p.short_name != null || p.is_unmessagable != null) {
            val cur = ownUser ?: User(id = _myId.value ?: "")
            admin(AdminMessage(set_owner = cur.copy(long_name = p.long_name?.let { settings.value.fitOwnerName(it) } ?: cur.long_name,
                short_name = p.short_name?.let { fitBytes(it, 4) } ?: cur.short_name,
                is_unmessagable = p.is_unmessagable ?: cur.is_unmessagable))); n++
        }
        p.config?.let { c ->
            listOfNotNull(c.device?.let { Config(device = it) }, c.position?.let { Config(position = it) }, c.power?.let { Config(power = it) },
                c.network?.let { Config(network = it) }, c.display?.let { Config(display = it) }, c.lora?.let { Config(lora = it) },
                c.bluetooth?.let { Config(bluetooth = it) }, c.security?.takeIf { !keepSecurity }?.let { Config(security = it) })
                .forEach { admin(AdminMessage(set_config = it)); n++; kotlinx.coroutines.delay(300) }
        }
        p.module_config?.let { m ->
            listOfNotNull(m.mqtt?.let { org.meshtastic.proto.ModuleConfig(mqtt = it) }, m.serial?.let { org.meshtastic.proto.ModuleConfig(serial = it) },
                m.external_notification?.let { org.meshtastic.proto.ModuleConfig(external_notification = it) },
                m.store_forward?.let { org.meshtastic.proto.ModuleConfig(store_forward = it) }, m.range_test?.let { org.meshtastic.proto.ModuleConfig(range_test = it) },
                m.telemetry?.let { org.meshtastic.proto.ModuleConfig(telemetry = it) }, m.canned_message?.let { org.meshtastic.proto.ModuleConfig(canned_message = it) },
                m.audio?.let { org.meshtastic.proto.ModuleConfig(audio = it) }, m.remote_hardware?.let { org.meshtastic.proto.ModuleConfig(remote_hardware = it) },
                m.neighbor_info?.let { org.meshtastic.proto.ModuleConfig(neighbor_info = it) }, m.ambient_lighting?.let { org.meshtastic.proto.ModuleConfig(ambient_lighting = it) },
                m.detection_sensor?.let { org.meshtastic.proto.ModuleConfig(detection_sensor = it) }, m.paxcounter?.let { org.meshtastic.proto.ModuleConfig(paxcounter = it) },
                m.traffic_management?.let { org.meshtastic.proto.ModuleConfig(traffic_management = it) }, m.tak?.let { org.meshtastic.proto.ModuleConfig(tak = it) },
                m.statusmessage?.let { org.meshtastic.proto.ModuleConfig(statusmessage = it) }, m.mesh_beacon?.let { org.meshtastic.proto.ModuleConfig(mesh_beacon = it) })
                .forEach { admin(AdminMessage(set_module_config = it)); n++; kotlinx.coroutines.delay(300) }
        }
        p.canned_messages?.takeIf { it.isNotBlank() }?.let { admin(AdminMessage(set_canned_message_module_messages = it)); n++ }
        p.ringtone?.takeIf { it.isNotBlank() }?.let { admin(AdminMessage(set_ringtone_message = it)); n++ }
        admin(AdminMessage(commit_edit_settings = true))
        p.fixed_position?.takeIf { (it.latitude_i ?: 0) != 0 || (it.longitude_i ?: 0) != 0 }?.let { admin(AdminMessage(set_fixed_position = it)); n++ }
        n
    }

    /** Settings fetched from other nodes for remote administration, by node id. */
    private val _remote = MutableStateFlow<Map<String, Settings>>(emptyMap())
    val remoteSettings: StateFlow<Map<String, Settings>> = _remote
    /** Firmware 2.5+: each remote admin write must carry the passkey from that node's last admin reply. */
    private val passkeys = java.util.concurrent.ConcurrentHashMap<Int, okio.ByteString>()

    /**
     * Asks a remote node for its settings. It answers only if this radio's public key is in its admin keys
     * (Settings › Security on that node) or it still has the legacy admin channel on.
     */
    suspend fun requestRemoteSettings(nodeId: String): Result<Unit> =
        requestSections(nodeId, listOf(MtSection.METADATA, MtSection.OWNER) + MtSection.EDITABLE.filter { it != MtSection.OWNER })

    // ---- The radio's own screen, mirrored (firmware 2.8.3 and later) ----

    private val mirror = ScreenMirrorDecoder()
    private val _mirrorScreen = MutableStateFlow<MirrorScreen?>(null)
    /** The radio's screen, when its firmware can mirror it; null otherwise. */
    val mirrorScreen: StateFlow<MirrorScreen?> = _mirrorScreen
    private val _mirrorFrame = MutableStateFlow<MirrorFrame?>(null)
    /** The latest complete picture of the radio's screen while mirroring is on. */
    val mirrorFrame: StateFlow<MirrorFrame?> = _mirrorFrame

    /**
     * Starts or stops a live copy of the radio's screen. The radio sends a new picture after each change, and stops
     * when asked or when this connection closes. Only works on the radio this app is connected to.
     */
    suspend fun setScreenMirror(on: Boolean): Result<Unit> = runCatching {
        if (on) mirror.reset() else _mirrorFrame.value = null
        localAdmin(AdminMessage(set_display_mirror = on))
    }

    /** Asks for one picture of the radio's screen (best for e-ink screens, which redraw slowly). */
    suspend fun requestScreenFrame(): Result<Unit> = runCatching { localAdmin(AdminMessage(get_display_frame_request = true)) }

    /** Presses one of the radio's buttons from the app ([ScreenMirrorDecoder.KEY_UP] and so on), or types [kbChar]. */
    suspend fun pressRadioKey(eventCode: Int, kbChar: Int = 0): Result<Unit> = runCatching {
        localAdmin(AdminMessage(send_input_event = AdminMessage.InputEvent(event_code = eventCode, kb_char = kbChar)))
    }

    /** Touches the radio's touchscreen at a point in screen pixels. */
    suspend fun touchRadioScreen(x: Int, y: Int): Result<Unit> = runCatching {
        localAdmin(AdminMessage(send_input_event = AdminMessage.InputEvent(touch_x = x, touch_y = y)))
    }

    /**
     * An admin request to the connected radio only: no acknowledgement asked for (a key press each time would only add
     * noise) and no airtime counted, since it never goes on the air.
     */
    private suspend fun localAdmin(msg: AdminMessage) {
        val pkt = MtPacket(to = myNum, id = newPacketId(), want_ack = false, decoded = Data(portnum = PortNum.ADMIN_APP, payload = msg.encode().toByteString()))
        link.send(ToRadio(packet = pkt).encode())
    }

    // ---- Mesh beacon invitations heard by the radio ----

    private val _beacons = MutableStateFlow<List<BeaconInvite>>(emptyList())
    /** Mesh beacons the radio passed on, newest first (needs "Listen for beacons" in the radio's beacon settings). */
    val beacons: StateFlow<List<BeaconInvite>> = _beacons
    fun dismissBeacon(key: String) { _beacons.value = _beacons.value.filter { it.key != key } }

    /** True when the radio already uses the region, preset and slot a beacon offers (or the beacon offers none). */
    fun matchesBeacon(inv: BeaconInvite): Boolean {
        val l = loraConfig ?: return false
        return (inv.region == null || l.region.value == inv.region) && (inv.preset == null || (l.use_preset && l.modem_preset.value == inv.preset)) &&
            (inv.frequencySlot == null || l.channel_num == inv.frequencySlot)
    }

    /** Moves the radio to the region, preset and slot a beacon offers, keeping every other LoRa setting. The radio restarts. */
    suspend fun applyBeaconRadio(inv: BeaconInvite): Result<Unit> = runCatching {
        val base = loraConfig ?: Config.LoRaConfig()
        val region = inv.region?.let { Config.LoRaConfig.RegionCode.fromValue(it) ?: error("This firmware doesn't know that region") } ?: base.region
        val preset = inv.preset?.let { Config.LoRaConfig.ModemPreset.fromValue(it) ?: error("This firmware doesn't know that preset") } ?: base.modem_preset
        val lora = base.copy(region = region, use_preset = true, modem_preset = preset, channel_num = inv.frequencySlot ?: base.channel_num)
        admin(AdminMessage(set_config = Config(lora = lora)))
        loraConfig = lora
    }

    /**
     * Lockdown mode, on firmware built with it: the radio encrypts its stored settings, channels and node list behind a
     * passphrase. [state] is NEEDS_PROVISION, LOCKED, UNLOCKED, UNLOCK_FAILED or DISABLED.
     */
    data class Lockdown(val state: String, val reason: String = "", val bootsRemaining: Int = 0, val validUntilEpoch: Long = 0, val backoffSeconds: Int = 0)

    private val _lockdown = MutableStateFlow<Lockdown?>(null)
    /** Null until the radio reports it; firmware without lockdown mode never does. */
    val lockdown: StateFlow<Lockdown?> = _lockdown

    /**
     * Sets the passphrase (first time) or unlocks with it. [boots] is how many restarts the radio may unlock itself
     * for before it asks again (1 or more; the firmware's own default when 0), and [maxSessionMinutes] caps each
     * unlocked session (0 = no cap).
     */
    suspend fun lockdownUnlock(passphrase: String, boots: Int, maxSessionMinutes: Int = 0): Result<Unit> = runCatching {
        val bytes = passphrase.toByteArray(Charsets.UTF_8)
        require(bytes.size in 1..32) { "The passphrase must be 1 to 32 bytes" }
        admin(org.meshtastic.proto.AdminMessage(lockdown_auth = org.meshtastic.proto.LockdownAuth(passphrase = bytes.toByteString(),
            boots_remaining = boots.coerceIn(0, 1000), max_session_seconds = maxSessionMinutes.coerceIn(0, 7 * 24 * 60) * 60)))
    }

    /** Locks the radio now: it forgets every unlocked session and restarts locked. */
    suspend fun lockdownLockNow(): Result<Unit> = runCatching {
        admin(org.meshtastic.proto.AdminMessage(lockdown_auth = org.meshtastic.proto.LockdownAuth(lock_now = true)))
    }

    /** Turns lockdown mode off: the radio decrypts its stored data and restarts normally. Needs the passphrase. */
    suspend fun lockdownDisable(passphrase: String): Result<Unit> = runCatching {
        val bytes = passphrase.toByteArray(Charsets.UTF_8)
        require(bytes.size in 1..32) { "The passphrase must be 1 to 32 bytes" }
        admin(org.meshtastic.proto.AdminMessage(lockdown_auth = org.meshtastic.proto.LockdownAuth(passphrase = bytes.toByteString(), disable = true)))
    }

    private val _notices = MutableSharedFlow<String>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /** Messages that the radio wants the person to see, such as "managed mode needs an admin key". */
    val notices: Flow<String> = _notices.asSharedFlow()
    /** Pause between admin messages to another node, so a burst of requests doesn't crowd the mesh. */
    var remoteGapMs = 1500L
    /** When each node last gave us a fresh admin passkey (they expire after about five minutes). */
    private val passkeyAt = java.util.concurrent.ConcurrentHashMap<Int, Long>()

    /** The settings Highbridge holds for [target] (null = this radio), as they arrive. */
    fun settingsFor(target: String?): Settings = if (target == null) _settings.value else _remote.value[target] ?: Settings()

    /**
     * Asks [target] (null = this radio) for [sections], one request at a time so the mesh isn't flooded.
     * Replies arrive later in [settings] or [remoteSettings]. This radio sends most parts during connection
     * already; asking again is how to refresh the owner, canned messages, ringtone and touchscreen settings.
     */
    suspend fun requestSections(target: String?, sections: Collection<MtSection>): Result<Unit> = runCatching {
        val to = if (target == null) myNum else numOf(target)
        val gap = if (target == null) 150L else remoteGapMs
        for (s in sections.distinct()) {
            if (s == MtSection.CHANNELS) {
                // get_channel_request carries the slot index plus one, so slot 0 isn't sent as "nothing".
                for (i in 0 until 8) { admin(AdminMessage(get_channel_request = i + 1), to); delay(gap) }
                continue
            }
            admin(s.request() ?: continue, to)
            delay(gap)
        }
    }

    /**
     * Writes whole parts of the setup to [target] (null = this radio): each value is that part's protobuf bytes as
     * the settings screen edited them. On this radio they go in one edit transaction, so it restarts at most once.
     */
    suspend fun saveSections(changes: Map<MtSection, ByteArray>, target: String? = null): Result<Unit> = runCatching {
        val to = if (target == null) myNum else numOf(target)
        if (target != null) freshPasskey(to)
        val local = target == null
        val inTx = local && changes.keys.any { it.isConfig || it.isModule || it == MtSection.OWNER }
        if (inTx) admin(AdminMessage(begin_edit_settings = true))
        var next = settingsFor(target)
        for ((s, bytes) in changes) {
            when {
                s == MtSection.UI -> MtSection.uiOf(bytes).let { admin(AdminMessage(store_ui_config = it), to); next = next.copy(deviceUi = it) }
                s == MtSection.OWNER -> {
                    val requested = MtSection.ownerOf(bytes)
                    val u = requested.copy(long_name = next.fitOwnerName(requested.long_name), short_name = fitBytes(requested.short_name, 4))
                    admin(AdminMessage(set_owner = u), to)
                    next = next.copy(owner = u)
                    if (local) ownUser = u
                }
                s.isConfig -> MtSection.configOf(s, bytes).let { c -> admin(AdminMessage(set_config = c), to); next = merge(next, c); if (local) c.lora?.let { loraConfig = it } }
                s.isModule -> MtSection.moduleOf(s, bytes).let { m -> admin(AdminMessage(set_module_config = m), to); next = mergeModule(next, m) }
                else -> error("Can't write $s")
            }
            if (!local) delay(remoteGapMs)
        }
        if (inTx) admin(AdminMessage(commit_edit_settings = true))
        if (local) { _settings.value = next; if (MtSection.MQTT in changes) refreshMqttProxy() } else _remote.update { it + (target!! to next) }
    }

    /** Writes one channel slot's settings (name, key, uplink/downlink, position precision, mute) to [target]. */
    suspend fun saveChannel(index: Int, settings: ChannelSettings, target: String? = null): Result<Unit> = runCatching {
        val to = if (target == null) myNum else numOf(target)
        if (target != null) freshPasskey(to)
        val old = settingsFor(target).channels[index]
        val role = old?.role?.takeIf { it != Channel.Role.DISABLED } ?: if (index == 0) Channel.Role.PRIMARY else Channel.Role.SECONDARY
        val ch = Channel(index = index, settings = settings, role = role)
        admin(AdminMessage(set_channel = ch), to)
        if (target == null) {
            channelSlots[index] = ch
            _settings.update { it.copy(channels = it.channels + (index to ch)) }
            _channels.value = (_channels.value.filter { it.index != index } + MeshChannel(index, settings.name.ifBlank { if (index == 0) "Primary" else "Channel $index" },
                protocol, isEncrypted = settings.psk.size > 1)).sortedBy { it.index }
        } else {
            updateRemote(target) { it.copy(channels = it.channels + (index to ch)) }
        }
    }

    /** Pins [target] (null = this radio) to a spot, so it shares that instead of a GPS fix, and turns fixed position on. */
    suspend fun setFixedPosition(lat: Double, lon: Double, altitudeM: Int?, target: String? = null): Result<Unit> = runCatching {
        require(lat in -90.0..90.0 && lon in -180.0..180.0) { "That isn't a valid position" }
        adminTo(AdminMessage(set_fixed_position = Position(latitude_i = (lat * 1e7).toInt(), longitude_i = (lon * 1e7).toInt(), altitude = altitudeM,
            time = (System.currentTimeMillis() / 1000).toInt())), target).getOrThrow()
        markFixed(target, true)
        // touch() leaves our own node alone, so store the new spot here (profile exports read it).
        if (target == null) nodes[myNum]?.let { val n = it.copy(latitude = lat, longitude = lon); nodes[myNum] = n; publishNodes(n) }
    }

    /** Forgets the stored spot and turns fixed position off. */
    suspend fun removeFixedPosition(target: String? = null): Result<Unit> = runCatching {
        adminTo(AdminMessage(remove_fixed_position = true), target).getOrThrow()
        markFixed(target, false)
    }

    private fun markFixed(target: String?, on: Boolean) {
        val mark = { cur: Settings -> cur.copy(position = (cur.position ?: Config.PositionConfig()).copy(fixed_position = on)) }
        if (target == null) _settings.update(mark) else updateRemote(target, mark)
    }

    private fun updateRemote(target: String, change: (Settings) -> Settings) = _remote.update { it + (target to change(it[target] ?: Settings())) }

    /** Sets the clock of [target] (null = this radio) to this device's time. */
    suspend fun syncClock(target: String? = null): Result<Unit> =
        adminTo(AdminMessage(set_time_only = (System.currentTimeMillis() / 1000).toInt()), target)

    /** Sends any admin command to [target] (null = this radio), with the session key a remote node needs. */
    suspend fun adminTo(msg: AdminMessage, target: String? = null): Result<Unit> = runCatching {
        val to = if (target == null) myNum else numOf(target)
        if (target != null) freshPasskey(to)
        admin(msg, to)
    }

    /**
     * Firmware 2.5+ only accepts a remote admin write carrying a passkey it handed out in the last few minutes.
     * If ours is older than four minutes, ask the node for something small first and wait briefly for the new key.
     */
    private suspend fun freshPasskey(to: Int) {
        val at = passkeyAt[to] ?: 0L
        if (System.currentTimeMillis() - at < 240_000) return
        admin(AdminMessage(get_device_metadata_request = true), to)
        withTimeoutOrNull(12_000) { while ((passkeyAt[to] ?: 0L) <= at) delay(200) }
    }

    /** Writes one config section (device, position, power, network, display, security…) in an edit transaction. [target] = a remote node. */
    suspend fun setConfig(c: Config, target: String? = null): Result<Unit> = runCatching {
        if (target != null) {
            val to = numOf(target)
            admin(AdminMessage(set_config = c), to)
            updateRemote(target) { merge(it, c) }
            return@runCatching
        }
        admin(AdminMessage(begin_edit_settings = true)); admin(AdminMessage(set_config = c)); admin(AdminMessage(commit_edit_settings = true))
        _settings.update { merge(it, c) }
        c.lora?.let { loraConfig = it }
    }

    /** Writes several config and module sections in one edit transaction, so the radio restarts at most once. */
    suspend fun applySettings(configs: List<Config>, modules: List<org.meshtastic.proto.ModuleConfig>): Result<Unit> = runCatching {
        admin(AdminMessage(begin_edit_settings = true))
        configs.forEach { admin(AdminMessage(set_config = it)) }
        modules.forEach { admin(AdminMessage(set_module_config = it)) }
        admin(AdminMessage(commit_edit_settings = true))
        configs.forEach { c -> _settings.update { merge(it, c) }; c.lora?.let { loraConfig = it } }
        modules.forEach { m -> _settings.update { mergeModule(it, m) } }
        if (modules.any { it.mqtt != null }) refreshMqttProxy()
    }

    /** Writes one module section (MQTT, telemetry, neighbour info, store & forward, range test…). */
    suspend fun setModule(m: org.meshtastic.proto.ModuleConfig, target: String? = null): Result<Unit> = runCatching {
        if (target != null) {
            admin(AdminMessage(set_module_config = m), numOf(target))
            updateRemote(target) { mergeModule(it, m) }
            return@runCatching
        }
        admin(AdminMessage(begin_edit_settings = true)); admin(AdminMessage(set_module_config = m)); admin(AdminMessage(commit_edit_settings = true))
        _settings.update { mergeModule(it, m) }
        if (m.mqtt != null) refreshMqttProxy()
    }

    /**
     * Favourite / ignore on the radio itself, so it also affects what the radio shows and relays to you.
     * [target] is another node to change over the mesh (remote admin), or null for this radio.
     */
    suspend fun setFavoriteOnRadio(nodeId: String, favorite: Boolean, target: String? = null): Result<Unit> {
        val n = numOf(nodeId)
        return adminTo(if (favorite) AdminMessage(set_favorite_node = n) else AdminMessage(remove_favorite_node = n), target)
    }
    suspend fun setIgnoredOnRadio(nodeId: String, ignored: Boolean, target: String? = null): Result<Unit> {
        val n = numOf(nodeId)
        return adminTo(if (ignored) AdminMessage(set_ignored_node = n) else AdminMessage(remove_ignored_node = n), target)
    }
    suspend fun shutdown(): Result<Unit> = runCatching { admin(AdminMessage(shutdown_seconds = 2)) }
    /** Reboots an ESP32 radio into its OTA loader, which will only accept an image with this SHA-256. */
    suspend fun rebootToOta(wifi: Boolean, sha256: ByteArray): Result<Unit> = runCatching {
        admin(AdminMessage(ota_request = AdminMessage.OTAEvent(reboot_ota_mode = if (wifi) org.meshtastic.proto.OTAMode.OTA_WIFI else org.meshtastic.proto.OTAMode.OTA_BLE,
            ota_hash = sha256.toByteString())))
    }
    /**
     * Licensed (ham) mode: your call sign becomes the node name, encryption is turned off as FCC Part 97
     * requires, and power limits follow your license instead of Part 15. [frequencyMHz] 0 = keep the current one.
     */
    suspend fun setHamMode(callSign: String, txPowerDbm: Int, frequencyMHz: Float = 0f): Result<Unit> = runCatching {
        val cs = callSign.trim().uppercase()
        require(Regex("^[A-Z0-9]{1,3}[0-9][A-Z0-9]{0,4}$").matches(cs)) { "That doesn't look like a call sign" }
        admin(AdminMessage(set_ham_mode = org.meshtastic.proto.HamParameters(call_sign = cs, tx_power = txPowerDbm, frequency = frequencyMHz,
            short_name = cs.takeLast(4), long_name = cs)))
        ownUser = (ownUser ?: User(id = _myId.value ?: "")).copy(long_name = cs, short_name = cs.takeLast(4), is_licensed = true)
    }
    /** Sets the RTTTL tune the radio's buzzer plays for alerts (External Notification module). */
    suspend fun setRingtone(rtttl: String, target: String? = null): Result<Unit> = runCatching {
        require(rtttl.length <= 230) { "The radio stores tunes up to 230 characters" }
        adminTo(AdminMessage(set_ringtone_message = rtttl), target).getOrThrow()
        if (target == null) _settings.update { it.copy(ringtone = rtttl) }
        else updateRemote(target) { it.copy(ringtone = rtttl) }
    }

    /** Asks the radio to play its current tune once (newer firmware; older radios ignore it). */
    suspend fun playRingtone(): Result<Unit> = runCatching { admin(AdminMessage(play_ringtone_request = true)) }

    /** This radio's own user record (names, and the licensed flag once ham mode is on). */
    @Volatile var ownUser: User? = null; private set
    val isLicensed: Boolean get() = ownUser?.is_licensed == true

    /**
     * Station identification: broadcasts this node's user record, which carries the call sign in licensed mode.
     * Other nodes update their lists quietly; nothing appears in anyone's chat.
     */
    suspend fun sendStationId(): Result<Unit> = runCatching {
        val u = ownUser ?: error("This radio hasn't sent its own details yet")
        sendData(0, BROADCAST, PortNum.NODEINFO_APP, u.encode(), wantAck = false)
    }
    suspend fun nodeDbReset(): Result<Unit> = runCatching { admin(AdminMessage(nodedb_reset = true)) }
    /** Erases all settings (keeps nothing but the firmware). [device] = also erase keys and the node database. */
    suspend fun factoryReset(device: Boolean): Result<Unit> = runCatching { admin(if (device) AdminMessage(factory_reset_device = 1) else AdminMessage(factory_reset_config = 1)) }
    suspend fun setCannedMessages(messages: String, target: String? = null): Result<Unit> = runCatching {
        val m = fitBytes(messages, 200)
        adminTo(AdminMessage(set_canned_message_module_messages = m), target).getOrThrow()
        if (target == null) _settings.update { it.copy(cannedText = m) }
        else updateRemote(target) { it.copy(cannedText = m) }
    }

    private suspend fun admin(msg: AdminMessage, to: Int = myNum) {
        val withKey = passkeys[to]?.let { msg.copy(session_passkey = it) } ?: msg
        // Remote admin goes on the "admin" channel if one exists (legacy), otherwise on 0 with PKI encryption.
        val ch = if (to == myNum) 0 else channelSlots.values.firstOrNull { it.settings?.name.equals("admin", true) }?.index ?: 0
        sendData(ch, to, PortNum.ADMIN_APP, withKey.encode(), wantAck = true, wantResponse = true)
    }

    /** Restart, shut down or reset a remote node (needs admin rights there). */
    suspend fun remoteAction(nodeId: String, msg: AdminMessage): Result<Unit> = runCatching { admin(msg, numOf(nodeId)) }

    override suspend fun applyChannel(channel: EncryptedChannel): Result<Unit> = runCatching {
        require(channel.protocol == ProtocolType.MESHTASTIC)
        val settings = ChannelSettings(name = channel.name, psk = channel.rawKeyBytes().toByteString())
        val ch = Channel(index = channel.slotIndex, settings = settings,
            role = if (channel.slotIndex == 0) Channel.Role.PRIMARY else Channel.Role.SECONDARY)
        admin(AdminMessage(set_channel = ch))
        channelSlots[ch.index] = ch
        _channels.value = (_channels.value.filter { it.index != ch.index } + MeshChannel(ch.index, channel.name, protocol, isEncrypted = true)).sortedBy { it.index }
    }

    /** Disables a secondary channel slot. */
    suspend fun removeChannel(index: Int): Result<Unit> = runCatching {
        require(index in 1..7) { "Only secondary channels (1–7) can be removed" }
        admin(AdminMessage(set_channel = Channel(index = index, role = Channel.Role.DISABLED)))
        channelSlots.remove(index)
        _channels.value = _channels.value.filter { it.index != index }
    }

    /** Writes region, preset, hop limit and power. Power 0 means "region maximum". */
    suspend fun applyLoRa(cfg: MeshtasticLoRaConfig): Result<Unit> = runCatching {
        val base = loraConfig ?: Config.LoRaConfig()
        val region = Config.LoRaConfig.RegionCode.fromValue(cfg.region.code) ?: error("Firmware doesn't know region ${cfg.region.label}")
        val preset = Config.LoRaConfig.ModemPreset.fromValue(cfg.preset.code) ?: error("Unknown preset")
        val lora = base.copy(use_preset = true, region = region, modem_preset = preset, hop_limit = cfg.hopLimit,
            tx_enabled = true, tx_power = cfg.effectiveTxPowerDbm, channel_num = cfg.frequencySlot)
        admin(AdminMessage(set_config = Config(lora = lora)))
        loraConfig = lora
    }

    override suspend fun setOwnerName(longName: String, shortName: String): Result<Unit> = runCatching {
        // Start from the radio's own record: a bare one would also switch licensed (ham) mode off.
        val u = (ownUser ?: User(id = _myId.value ?: "")).copy(long_name = settings.value.fitOwnerName(longName), short_name = fitBytes(shortName, 4))
        admin(AdminMessage(set_owner = u))
        ownUser = u
        _settings.update { it.copy(owner = u) }
    }

    suspend fun requestMetadata(): Result<Unit> = runCatching { admin(AdminMessage(get_device_metadata_request = true)) }

    /** Reboot into the nRF52 / ESP32 bootloader for firmware updates. */
    suspend fun enterDfuMode(): Result<Unit> = runCatching { admin(AdminMessage(enter_dfu_mode_request = true)) }
    suspend fun reboot(seconds: Int = 2): Result<Unit> = runCatching { admin(AdminMessage(reboot_seconds = seconds)) }

    companion object {
        const val BROADCAST = -1 // 0xFFFFFFFF
        fun idOf(num: Int): String = "!%08x".format(num)
    }
}
