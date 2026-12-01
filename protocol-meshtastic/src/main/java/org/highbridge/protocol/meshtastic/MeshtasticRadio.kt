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
        scope.launch {
            link.connected.first { !it }
            _state.value = ConnectionState.Error("${link.name} disconnected")
            link.close()
        }
        heartbeat = scope.launch {
            while (isActive) { delay(5 * 60_000L); runCatching { link.send(ToRadio(heartbeat = Heartbeat()).encode()) } }
        }
    }.onFailure { _state.value = ConnectionState.Error(it.message ?: "Connection failed"); link.close() }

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
        f.metadata?.let { _device.value = "Meshtastic ${it.firmware_version} · ${it.hw_model.name}" }
        f.node_info?.let { if (it.num == myNum) ownUser = it.user; upsertNode(it) }
        f.channel?.let { ch ->
            channelSlots[ch.index] = ch
            _channels.value = channelSlots.values.filter { it.role != Channel.Role.DISABLED }.map {
                MeshChannel(it.index, it.settings?.name?.ifBlank { if (it.index == 0) "Primary" else "Channel ${it.index}" } ?: "Channel ${it.index}",
                    protocol, isEncrypted = (it.settings?.psk?.size ?: 0) > 1)
            }
        }
        f.config?.lora?.let { loraConfig = it }
        f.config?.let { c ->
            val cur = _settings.value
            _settings.value = cur.copy(device = c.device ?: cur.device, position = c.position ?: cur.position, power = c.power ?: cur.power,
                lora = c.lora ?: cur.lora, security = c.security ?: cur.security, network = c.network ?: cur.network, display = c.display ?: cur.display,
        bluetooth = c.bluetooth ?: cur.bluetooth)
        }
        f.moduleConfig?.let { m ->
            val cur = _settings.value
            _settings.value = cur.copy(mqtt = m.mqtt ?: cur.mqtt, telemetry = m.telemetry ?: cur.telemetry, neighborInfo = m.neighbor_info ?: cur.neighborInfo,
                storeForward = m.store_forward ?: cur.storeForward, rangeTest = m.range_test ?: cur.rangeTest, externalNotification = m.external_notification ?: cur.externalNotification,
                cannedMessage = m.canned_message ?: cur.cannedMessage, detectionSensor = m.detection_sensor ?: cur.detectionSensor, paxcounter = m.paxcounter ?: cur.paxcounter, serial = m.serial ?: cur.serial, audio = m.audio ?: cur.audio,
                remoteHardware = m.remote_hardware ?: cur.remoteHardware, ambientLighting = m.ambient_lighting ?: cur.ambientLighting, tak = m.tak ?: cur.tak,
                trafficManagement = m.traffic_management ?: cur.trafficManagement)
        }
        f.log_record?.let { _events.emit(RadioEvent.Log(protocol, "${it.source}: ${it.message}")) }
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
        nodes[n.num] = node
        publishNodes(node)
    }

    private fun publishNodes(changed: MeshNode) {
        _nodes.value = nodes.values.filter { it.id != _myId.value }.sortedByDescending { it.lastHeardMs }
        _events.tryEmit(RadioEvent.NodeUpdated(protocol, changed))
    }

    private fun touch(num: Int, snr: Float?, rssi: Int?, hops: Int?, edit: (MeshNode) -> MeshNode = { it }) {
        if (num == 0 || num == myNum) return
        val old = nodes[num] ?: MeshNode(idOf(num), idOf(num).takeLast(4), idOf(num), protocol)
        val n = edit(old.copy(snr = snr ?: old.snr, rssi = rssi ?: old.rssi, hopsAway = hops ?: old.hopsAway, lastHeardMs = System.currentTimeMillis()))
        nodes[num] = n
        publishNodes(n)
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
        when (d.portnum) {
            PortNum.TEXT_MESSAGE_APP -> _incoming.emit(MeshPacket(idOf(p.id), protocol, from, nodes[p.from]?.shortName ?: from.takeLast(4),
                toId, p.channel, MeshPayload.Text(bytes.decodeToString(), replyTo = d.reply_id.takeIf { it != 0 }?.let { idOf(it) }, emoji = d.emoji != 0)))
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
                    temperatureC = em?.temperature, humidityPct = em?.relative_humidity, pressureHpa = em?.barometric_pressure))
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
            PortNum.ADMIN_APP -> runCatching { AdminMessage.ADAPTER.decode(bytes) }.getOrNull()?.let { a ->
                if (a.session_passkey.size > 0) passkeys[p.from] = a.session_passkey
                if (p.from != myNum) {
                    // A remote node answering our remote-admin requests.
                    val cur = _remote.value[from] ?: Settings()
                    var next = cur
                    a.get_config_response?.let { c -> next = merge(next, c) }
                    a.get_module_config_response?.let { m -> next = mergeModule(next, m) }
                    if (next !== cur) _remote.value = _remote.value + (from to next)
                }
                if (p.from == myNum) a.get_config_response?.lora?.let { loraConfig = it }
                a.get_device_metadata_response?.let { _device.value = "Meshtastic ${it.firmware_version} · ${it.hw_model.name}" }
                _events.emit(RadioEvent.AdminReply(protocol, from, a.toString().take(400)))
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
            name = name.take(29), description = description.take(99), icon = icon)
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

    override suspend fun sendPosition(lat: Double, lon: Double, altitudeM: Int?): Result<Unit> = runCatching {
        val pos = Position(latitude_i = (lat * 1e7).toInt(), longitude_i = (lon * 1e7).toInt(), altitude = altitudeM,
            time = (System.currentTimeMillis() / 1000).toInt())
        sendData(0, BROADCAST, PortNum.POSITION_APP, pos.encode(), wantAck = false)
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
    )
    private val _settings = MutableStateFlow(Settings())
    val settings: StateFlow<Settings> = _settings

    private fun merge(cur: Settings, c: Config) = cur.copy(device = c.device ?: cur.device, position = c.position ?: cur.position, power = c.power ?: cur.power,
        lora = c.lora ?: cur.lora, security = c.security ?: cur.security, network = c.network ?: cur.network, display = c.display ?: cur.display,
        bluetooth = c.bluetooth ?: cur.bluetooth)
    private fun mergeModule(cur: Settings, m: org.meshtastic.proto.ModuleConfig) = cur.copy(mqtt = m.mqtt ?: cur.mqtt, telemetry = m.telemetry ?: cur.telemetry,
        neighborInfo = m.neighbor_info ?: cur.neighborInfo, storeForward = m.store_forward ?: cur.storeForward, rangeTest = m.range_test ?: cur.rangeTest,
        externalNotification = m.external_notification ?: cur.externalNotification, cannedMessage = m.canned_message ?: cur.cannedMessage,
        detectionSensor = m.detection_sensor ?: cur.detectionSensor, paxcounter = m.paxcounter ?: cur.paxcounter, serial = m.serial ?: cur.serial, audio = m.audio ?: cur.audio,
                remoteHardware = m.remote_hardware ?: cur.remoteHardware, ambientLighting = m.ambient_lighting ?: cur.ambientLighting, tak = m.tak ?: cur.tak,
                trafficManagement = m.traffic_management ?: cur.trafficManagement)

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
            detection_sensor = st.detectionSensor, paxcounter = st.paxcounter, traffic_management = st.trafficManagement, tak = st.tak)
        return org.meshtastic.proto.DeviceProfile(long_name = longName, short_name = shortName, config = cfg, module_config = mods).encode()
    }

    /** Writes a DeviceProfile back to the radio in one edit transaction. The radio reboots afterwards. Returns the sections written. */
    suspend fun importProfile(bytes: ByteArray, keepSecurity: Boolean = true): Result<Int> = runCatching {
        val p = org.meshtastic.proto.DeviceProfile.ADAPTER.decode(bytes)
        var n = 0
        admin(AdminMessage(begin_edit_settings = true))
        if (p.long_name != null || p.short_name != null) {
            admin(AdminMessage(set_owner = User(long_name = p.long_name ?: "", short_name = p.short_name ?: ""))); n++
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
                m.traffic_management?.let { org.meshtastic.proto.ModuleConfig(traffic_management = it) }, m.tak?.let { org.meshtastic.proto.ModuleConfig(tak = it) })
                .forEach { admin(AdminMessage(set_module_config = it)); n++; kotlinx.coroutines.delay(300) }
        }
        p.canned_messages?.takeIf { it.isNotBlank() }?.let { admin(AdminMessage(set_canned_message_module_messages = it)); n++ }
        admin(AdminMessage(commit_edit_settings = true))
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
    suspend fun requestRemoteSettings(nodeId: String): Result<Unit> = runCatching {
        val to = numOf(nodeId)
        listOf(AdminMessage.ConfigType.DEVICE_CONFIG, AdminMessage.ConfigType.POSITION_CONFIG, AdminMessage.ConfigType.POWER_CONFIG,
            AdminMessage.ConfigType.LORA_CONFIG, AdminMessage.ConfigType.SECURITY_CONFIG).forEach { admin(AdminMessage(get_config_request = it), to); kotlinx.coroutines.delay(1500) }
        listOf(AdminMessage.ModuleConfigType.MQTT_CONFIG, AdminMessage.ModuleConfigType.TELEMETRY_CONFIG, AdminMessage.ModuleConfigType.NEIGHBORINFO_CONFIG,
            AdminMessage.ModuleConfigType.STOREFORWARD_CONFIG, AdminMessage.ModuleConfigType.RANGETEST_CONFIG, AdminMessage.ModuleConfigType.EXTNOTIF_CONFIG,
            AdminMessage.ModuleConfigType.SERIAL_CONFIG, AdminMessage.ModuleConfigType.AUDIO_CONFIG, AdminMessage.ModuleConfigType.REMOTEHARDWARE_CONFIG,
            AdminMessage.ModuleConfigType.AMBIENTLIGHTING_CONFIG, AdminMessage.ModuleConfigType.DETECTIONSENSOR_CONFIG, AdminMessage.ModuleConfigType.PAXCOUNTER_CONFIG,
            AdminMessage.ModuleConfigType.TRAFFICMANAGEMENT_CONFIG, AdminMessage.ModuleConfigType.TAK_CONFIG)
            .forEach { admin(AdminMessage(get_module_config_request = it), to); kotlinx.coroutines.delay(1500) }
    }

    /** Writes one config section (device, position, power, network, display, security…) in an edit transaction. [target] = a remote node. */
    suspend fun setConfig(c: Config, target: String? = null): Result<Unit> = runCatching {
        if (target != null) {
            val to = numOf(target)
            admin(AdminMessage(set_config = c), to)
            _remote.value = _remote.value + (target to merge(_remote.value[target] ?: Settings(), c))
            return@runCatching
        }
        admin(AdminMessage(begin_edit_settings = true)); admin(AdminMessage(set_config = c)); admin(AdminMessage(commit_edit_settings = true))
        val cur = _settings.value
        _settings.value = cur.copy(device = c.device ?: cur.device, position = c.position ?: cur.position, power = c.power ?: cur.power,
            lora = c.lora ?: cur.lora, security = c.security ?: cur.security, network = c.network ?: cur.network, display = c.display ?: cur.display,
        bluetooth = c.bluetooth ?: cur.bluetooth)
    }

    /** Writes several config and module sections in one edit transaction, so the radio restarts at most once. */
    suspend fun applySettings(configs: List<Config>, modules: List<org.meshtastic.proto.ModuleConfig>): Result<Unit> = runCatching {
        admin(AdminMessage(begin_edit_settings = true))
        configs.forEach { admin(AdminMessage(set_config = it)) }
        modules.forEach { admin(AdminMessage(set_module_config = it)) }
        admin(AdminMessage(commit_edit_settings = true))
        var cur = _settings.value
        configs.forEach { c -> cur = merge(cur, c) }
        modules.forEach { m -> cur = mergeModule(cur, m) }
        _settings.value = cur
    }

    /** Writes one module section (MQTT, telemetry, neighbour info, store & forward, range test…). */
    suspend fun setModule(m: org.meshtastic.proto.ModuleConfig, target: String? = null): Result<Unit> = runCatching {
        if (target != null) {
            admin(AdminMessage(set_module_config = m), numOf(target))
            _remote.value = _remote.value + (target to mergeModule(_remote.value[target] ?: Settings(), m))
            return@runCatching
        }
        admin(AdminMessage(begin_edit_settings = true)); admin(AdminMessage(set_module_config = m)); admin(AdminMessage(commit_edit_settings = true))
        val cur = _settings.value
        _settings.value = cur.copy(mqtt = m.mqtt ?: cur.mqtt, telemetry = m.telemetry ?: cur.telemetry, neighborInfo = m.neighbor_info ?: cur.neighborInfo,
            storeForward = m.store_forward ?: cur.storeForward, rangeTest = m.range_test ?: cur.rangeTest, externalNotification = m.external_notification ?: cur.externalNotification,
            cannedMessage = m.canned_message ?: cur.cannedMessage, detectionSensor = m.detection_sensor ?: cur.detectionSensor, paxcounter = m.paxcounter ?: cur.paxcounter, serial = m.serial ?: cur.serial, audio = m.audio ?: cur.audio,
                remoteHardware = m.remote_hardware ?: cur.remoteHardware, ambientLighting = m.ambient_lighting ?: cur.ambientLighting, tak = m.tak ?: cur.tak,
                trafficManagement = m.traffic_management ?: cur.trafficManagement)
        if (m.mqtt != null) refreshMqttProxy()
    }

    /** Favourite / ignore on the radio itself, so it also affects what the radio shows and relays to you. */
    suspend fun setFavoriteOnRadio(nodeId: String, favorite: Boolean): Result<Unit> = runCatching {
        val n = numOf(nodeId); admin(if (favorite) AdminMessage(set_favorite_node = n) else AdminMessage(remove_favorite_node = n))
    }
    suspend fun setIgnoredOnRadio(nodeId: String, ignored: Boolean): Result<Unit> = runCatching {
        val n = numOf(nodeId); admin(if (ignored) AdminMessage(set_ignored_node = n) else AdminMessage(remove_ignored_node = n))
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
    suspend fun setRingtone(rtttl: String): Result<Unit> = runCatching {
        require(rtttl.length <= 230) { "The radio stores tunes up to 230 characters" }
        admin(AdminMessage(set_ringtone_message = rtttl))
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
    suspend fun setCannedMessages(messages: String): Result<Unit> = runCatching { admin(AdminMessage(set_canned_message_module_messages = messages.take(200))) }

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
        admin(AdminMessage(set_owner = User(id = _myId.value ?: "", long_name = longName.take(39), short_name = shortName.take(4))))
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
