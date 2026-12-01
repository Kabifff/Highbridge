// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.protocol.meshcore

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.highbridge.core.protocol.ConnectionState
import org.highbridge.core.protocol.EncryptedChannel
import org.highbridge.core.protocol.LoRaAirtime
import org.highbridge.core.protocol.MeshChannel
import org.highbridge.core.protocol.MeshCoreRadioPreset
import org.highbridge.core.protocol.MeshNode
import org.highbridge.core.protocol.MeshPacket
import org.highbridge.core.protocol.MeshPayload
import org.highbridge.core.protocol.MeshRadio
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.core.protocol.RadioEvent
import org.highbridge.core.protocol.link.StreamLink
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Frames to and from a MeshCore companion radio. BLE: one notification per frame. USB: '<' / '>' length-prefixed. */
class MeshCoreLink(private val stream: StreamLink, private val isSerial: Boolean) {
    val name get() = stream.name
    val connected get() = stream.isOpen
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _frames = MutableSharedFlow<ByteArray>(extraBufferCapacity = 512, onBufferOverflow = BufferOverflow.SUSPEND)
    val frames = _frames.asSharedFlow()
    private val deframer = MC.SerialDeframer { f -> scope.launch { _frames.emit(f) } }

    suspend fun open() {
        if (!stream.isOpen.value) stream.open().getOrThrow()
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            stream.incoming.collect { chunk -> if (isSerial) chunk.forEach { deframer.feed(it) } else _frames.emit(chunk) }
        }
    }
    suspend fun send(frame: ByteArray) { stream.write(if (isSerial) MC.serialFrame(frame) else frame).getOrThrow() }
    fun close() { scope.cancel(); stream.close() }
}

class MeshCoreRadio(private val link: MeshCoreLink) : MeshRadio {
    override val protocol = ProtocolType.MESHCORE
    override val maxPayloadBytes: Int = MC.MAX_TEXT_LEN

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    override val connectionState: StateFlow<ConnectionState> = _state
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

    private val _contacts = MutableStateFlow<Map<String, MC.Contact>>(emptyMap())
    /** Contacts keyed by 6-byte public-key prefix (hex). */
    val contacts: StateFlow<Map<String, MC.Contact>> = _contacts
    private val _self = MutableStateFlow<MC.SelfInfo?>(null)
    val selfInfo: StateFlow<MC.SelfInfo?> = _self
    private val _repeaterStatus = MutableSharedFlow<Pair<String, MC.RepeaterStatus>>(extraBufferCapacity = 16)
    val repeaterStatus = _repeaterStatus.asSharedFlow()
    private val _loginResults = MutableSharedFlow<Pair<String, Boolean>>(extraBufferCapacity = 16)
    val loginResults = _loginResults.asSharedFlow()

    private val cmdLock = Mutex()
    /** How often to read the battery; longer saves a little power on both ends. */
    @Volatile var batteryPollMs = 60_000L

    /** The command waiting for its reply (opcode and where the reply goes). */
    @Volatile private var pending: Pair<Int, CompletableDeferred<ByteArray>>? = null
    private var contactBuffer = mutableMapOf<String, MC.Contact>()
    private val channelInfo = sortedMapOf<Int, MC.ChannelInfo>() // guarded by itself
    private val ackToPacket = LinkedHashMap<Int, String>()
    private val syncLock = Mutex()
    private var presetForAirtime: LoRaAirtime.Params? = null

    companion object {
        const val WARDRIVE_CHANNEL = "#wardriving"
        val wardriveChannelHash: Int by lazy { MC.channelHash(EncryptedChannel.meshCoreHashtag(WARDRIVE_CHANNEL).rawKeyBytes()) }
    }
    @Volatile private var maxChannels = 8

    override suspend fun connect(address: String): Result<Unit> = runCatching {
        _state.value = ConnectionState.Connecting(link.name)
        link.open()
        scope.launch(start = CoroutineStart.UNDISPATCHED) { link.frames.collect { runCatching { onFrame(it) } } }
        command(MC.appStart()).let { if (it[0].toInt() != MC.RESP_SELF_INFO) error("Not a MeshCore companion radio") }
        runCatching { command(MC.deviceQuery()) }
        runCatching { command(MC.setTime()) }
        refreshContacts()
        refreshChannels()
        syncMessages()
        _state.value = ConnectionState.Connected(link.name, _myId.value ?: "?")
        scope.launch { while (isActive) { delay(batteryPollMs); runCatching { command(MC.battery()) } } }
        scope.launch {
            link.connected.first { !it }
            _state.value = ConnectionState.Error("${link.name} disconnected")
            link.close()
        }
        Unit
    }.onFailure { _state.value = ConnectionState.Error(it.message ?: "Connection failed"); link.close() }

    override suspend fun disconnect() { scope.cancel(); link.close(); _state.value = ConnectionState.Disconnected }

    /** Sends one command and waits for its direct reply (codes below 0x80). Pushes are handled separately. */
    suspend fun command(frame: ByteArray, timeoutMs: Long = 8_000): ByteArray = cmdLock.withLock {
        val d = CompletableDeferred<ByteArray>()
        pending = (frame[0].toInt() and 0xFF) to d
        try {
            link.send(frame)
            withTimeout(timeoutMs) { d.await() }
        } finally { pending = null }
    }

    private suspend fun onFrame(f: ByteArray) {
        if (f.isEmpty()) return
        val code = f[0].toInt() and 0xFF
        when (code) {
            MC.RESP_SELF_INFO -> MC.parseSelfInfo(f)?.let { s ->
                _self.value = s
                _myId.value = MC.hex(s.publicKey, 6)
                presetForAirtime = LoRaAirtime.Params(s.sf, s.bwHz.toDouble(), s.cr, preambleSymbols = 8)
            }
            MC.RESP_DEVICE_INFO -> MC.parseDeviceInfo(f)?.let {
                _device.value = "MeshCore ${it.version} · ${it.manufacturer}".trim(); maxChannels = it.maxChannels.coerceIn(1, 64)
                _settings.update { st -> st.copy(device = it) }
            }
            MC.RESP_CONTACTS_START -> contactBuffer = mutableMapOf()
            MC.RESP_CONTACT, MC.PUSH_NEW_ADVERT -> MC.parseContact(f)?.let { c ->
                if (code == MC.RESP_CONTACT) contactBuffer[c.prefixHex] = c else { noteAdvert(c.prefixHex, c); _contacts.value = _contacts.value + (c.prefixHex to c); publishNodes() }
            }
            MC.RESP_END_OF_CONTACTS -> {
                _contacts.value = contactBuffer.toMap(); savedPrefixes = contactBuffer.keys.toSet(); publishNodes()
                // Fill in names for adverts that arrived as a bare key.
                _discovered.value = _discovered.value.mapValues { (k, d) -> if (d.contact == null) d.copy(contact = contactBuffer[k]) else d }
            }
            MC.RESP_CONTACT_MSG_RECV, MC.RESP_CONTACT_MSG_RECV_V3, MC.RESP_CHANNEL_MSG_RECV, MC.RESP_CHANNEL_MSG_RECV_V3 -> MC.parseMessage(f)?.let { onMessage(it) }
            MC.RESP_CHANNEL_DATA_RECV -> MC.parseChannelData(f)?.let { d ->
                if (d.dataType == MC.DATA_TYPE_HIGHBRIDGE)
                    _incoming.emit(MeshPacket("mc-d-${System.nanoTime()}", protocol, "channel-${d.channelIdx}", "MC", null, d.channelIdx, MeshPayload.Binary(256, d.data)))
            }
            MC.RESP_CHANNEL_INFO -> {} // read by refreshChannels() from the command reply
            MC.PUSH_TELEMETRY_RESPONSE -> MC.parseTelemetry(f)?.let { (prefix, t) ->
                val id = _contacts.value.keys.firstOrNull { it.startsWith(prefix) } ?: prefix
                _events.emit(RadioEvent.Telemetry(protocol, id, System.currentTimeMillis(), voltage = t.voltage, temperatureC = t.temperatureC,
                    humidityPct = t.humidityPct, pressureHpa = t.pressureHpa))
                _events.emit(RadioEvent.AdminReply(protocol, id, "Telemetry: " + listOfNotNull(t.voltage?.let { "%.2f V".format(it) },
                    t.temperatureC?.let { "%.1f °C".format(it) }, t.humidityPct?.let { "%.0f%% RH".format(it) }, t.pressureHpa?.let { "%.1f hPa".format(it) }).joinToString(" · ").ifEmpty { "no sensors" }))
            }
            MC.PUSH_LOG_RX_DATA -> MC.parseRxLog(f)?.let {
                _events.emit(RadioEvent.RxLog(protocol, it.snr, it.rssi, it.payloadType, it.hops, it.lastHop, it.channelHash))
                it.lastHop?.let { hop -> _events.emit(RadioEvent.Heard(protocol, "rpt:$hop", it.snr, it.rssi, 0)) }
            }
            MC.RESP_BATT_AND_STORAGE -> MC.parseBattStorage(f)?.let { b ->
                _settings.update { it.copy(battery = b) }
                _myId.value?.let { _events.emit(RadioEvent.Telemetry(protocol, it, System.currentTimeMillis(), voltage = b.battMv / 1000f)) }
            }
            MC.PUSH_MSG_WAITING -> scope.launch { syncMessages() }
            MC.PUSH_SEND_CONFIRMED -> if (f.size >= 5) {
                val ack = ByteBuffer.wrap(f, 1, 4).order(ByteOrder.LITTLE_ENDIAN).int
                synchronized(ackToPacket) { ackToPacket.remove(ack) }?.let { _events.emit(RadioEvent.Ack(protocol, it, true)) }
            }
            MC.PUSH_ADVERT, MC.PUSH_PATH_UPDATED -> {
                if (code == MC.PUSH_ADVERT && f.size >= 7) noteAdvert(MC.hex(f.copyOfRange(1, 7)), null)
                scope.launch { runCatching { refreshContacts() } }
            }
            MC.PUSH_LOGIN_SUCCESS, MC.PUSH_LOGIN_FAIL -> if (f.size >= 8) {
                val who = MC.hex(f.copyOfRange(2, 8))
                val ok = code == MC.PUSH_LOGIN_SUCCESS
                _loginResults.emit(who to ok)
                _events.emit(RadioEvent.AdminReply(protocol, who, if (ok) "Logged in${if (f[1].toInt() and 1 == 1) " as admin" else ""}" else "Login failed"))
            }
            MC.PUSH_STATUS_RESPONSE -> if (f.size >= 8) {
                val who = MC.hex(f.copyOfRange(2, 8))
                MC.parseStatus(f)?.let { s ->
                    _repeaterStatus.emit(who to s)
                    _events.emit(RadioEvent.AdminReply(protocol, who, "Battery ${s.battMv / 1000.0} V · noise ${s.noiseFloor} dBm · up ${s.upTimeSec / 3600} h · rx ${s.recv} / tx ${s.sent}"))
                    _events.emit(RadioEvent.Telemetry(protocol, who, System.currentTimeMillis(), voltage = s.battMv / 1000f))
                }
            }
            MC.PUSH_TRACE_DATA -> MC.parseTrace(f)?.let { t ->
                val names = t.pathHashes.map { h -> _contacts.value.values.firstOrNull { it.publicKey[0] == h }?.name ?: "%02x".format(h) }
                _events.emit(RadioEvent.Route(protocol, names.lastOrNull() ?: "?", names, t.snrs))
            }
        }
        if (code < 0x80 && code != MC.RESP_CONTACT && code != MC.RESP_CONTACTS_START) pending?.let { (cmd, d) -> if (MC.answers(cmd, code)) d.complete(f) }
    }

    private suspend fun onMessage(m: MC.Message) {
        val now = System.currentTimeMillis()
        if (m.isChannel) {
            // Channel text arrives as "SenderName: message".
            val sep = m.text.indexOf(": ")
            val sender = if (sep in 1..32) m.text.substring(0, sep) else "?"
            val body = if (sep in 1..32) m.text.substring(sep + 2) else m.text
            _incoming.emit(MeshPacket("mc-${m.channelIdx}-${m.timestamp}-${sender.hashCode()}", protocol, "name:$sender", sender, null, m.channelIdx, MeshPayload.Text(body), now))
            if (m.pathLen != 0xFF || m.snr != null) _events.emit(RadioEvent.Heard(protocol, "name:$sender", m.snr, null, MC.hopCount(m.pathLen)))
        } else {
            val prefix = m.senderPrefixHex ?: return
            val contact = _contacts.value[prefix]
            when (m.txtType) {
                MC.TXT_CLI_DATA -> _events.emit(RadioEvent.AdminReply(protocol, prefix, m.text))
                else -> {
                    // Room server posts are signed with the author's 4-byte key prefix: show who wrote them.
                    val author = m.authorPrefixHex?.let { a -> _contacts.value.values.firstOrNull { MC.hex(it.publicKey).startsWith(a) }?.name ?: "@$a" }
                    val name = if (author != null) "$author · ${contact?.name ?: "room"}" else contact?.name ?: prefix.take(4)
                    _incoming.emit(MeshPacket("mc-$prefix-${m.timestamp}-${m.authorPrefixHex ?: ""}", protocol, prefix, name, _myId.value ?: "me", 0, MeshPayload.Text(m.text), now))
                }
            }
            _events.emit(RadioEvent.Heard(protocol, prefix, m.snr, null, MC.hopCount(m.pathLen)))
        }
    }

    private fun publishNodes() {
        _nodes.value = _contacts.value.values.map { c ->
            MeshNode(c.prefixHex, c.name.take(4), c.name + when { c.isRepeater -> " (repeater)"; c.isRoom -> " (room)"; else -> "" }, protocol,
                hopsAway = c.hops ?: -1,
                latitude = c.lat.takeIf { it != 0.0 }, longitude = c.lon.takeIf { it != 0.0 },
                lastHeardMs = c.lastAdvert * 1000L)
        }.sortedByDescending { it.lastHeardMs }
        _nodes.value.forEach { _events.tryEmit(RadioEvent.NodeUpdated(protocol, it)) }
    }

    suspend fun refreshContacts() { command(MC.getContacts(), 20_000) }

    suspend fun refreshChannels() {
        val found = sortedMapOf<Int, MC.ChannelInfo>()
        for (i in 0 until maxChannels) {
            val r = runCatching { command(MC.getChannel(i), 3_000) }.getOrNull() ?: break
            if (r[0].toInt() != MC.RESP_CHANNEL_INFO) break // past the last slot this firmware has
            MC.parseChannelInfo(r)?.let { found[it.idx] = it }
        }
        synchronized(channelInfo) { channelInfo.clear(); channelInfo.putAll(found) }
        _channels.value = found.values.filter { it.name.isNotBlank() }.map { MeshChannel(it.idx, it.name, protocol, isEncrypted = it.idx != 0) }
            .ifEmpty { listOf(MeshChannel(0, "Public", protocol)) }
    }

    /**
     * Wardriving ping: "lat, lon" on the #wardriving hashtag channel (the convention MeshCore coverage
     * maps use), joining that channel in a free slot if needed. Repeats show up as [RadioEvent.RxLog]
     * events with [wardriveChannelHash].
     */
    override suspend fun sendWardrivePing(lat: Double, lon: Double): Result<String> = runCatching {
        val ch = EncryptedChannel.meshCoreHashtag(WARDRIVE_CHANNEL)
        val slot = synchronized(channelInfo) { channelInfo.values.firstOrNull { it.name.equals(WARDRIVE_CHANNEL, true) }?.idx }
            ?: (freeChannelSlot() ?: error("No free channel slot for $WARDRIVE_CHANNEL. Leave a channel first.")).also { s ->
                applyChannel(ch.copy(slotIndex = s)).getOrThrow()
            }
        sendText(slot, "%.5f, %.5f".format(java.util.Locale.US, lat, lon), null).getOrThrow()
    }

    /** The 16-byte secret of the channel in [idx], for sharing; null if the slot is empty. */
    fun channelSecret(idx: Int): ByteArray? = synchronized(channelInfo) { channelInfo[idx]?.takeIf { it.name.isNotBlank() }?.secret?.copyOf() }

    /** Lowest empty channel slot (slot 0 is the Public channel), or null when all are in use. */
    fun freeChannelSlot(): Int? {
        val used = synchronized(channelInfo) { channelInfo.filterValues { it.name.isNotBlank() }.keys.toSet() }
        return (1 until maxChannels).firstOrNull { it !in used }
    }

    /** Empties a channel slot on the radio. */
    suspend fun removeChannel(idx: Int): Result<Unit> = runCatching {
        require(idx > 0) { "The Public channel can't be removed" }
        val r = command(MC.setChannel(idx, "", ByteArray(16)))
        check(r[0].toInt() == MC.RESP_OK) { "Radio refused" }
        refreshChannels()
    }

    private suspend fun syncMessages() = syncLock.withLock {
        repeat(100) {
            val r = runCatching { command(MC.syncNext()) }.getOrNull() ?: return@withLock
            if (r[0].toInt() == MC.RESP_NO_MORE_MESSAGES) return@withLock
        }
    }

    private fun prefixOf(id: String): ByteArray {
        val c = _contacts.value[id] ?: _contacts.value.values.firstOrNull { it.name == id.removePrefix("name:") }
        return c?.publicKey ?: MC.unhex(id.take(12))
    }
    /** A contact by key prefix, or by name for "name:…" ids (channel messages carry only the sender's name). */
    fun contact(id: String): MC.Contact? = _contacts.value[id]
        ?: id.takeIf { it.startsWith("name:") }?.removePrefix("name:")?.let { n -> _contacts.value.values.firstOrNull { it.name == n } }

    private fun airtime(bytes: Int) { presetForAirtime?.let { _events.tryEmit(RadioEvent.Airtime(protocol, LoRaAirtime.timeOnAirMs(bytes + 20, it).toLong())) } }

    override suspend fun sendText(channelIndex: Int, text: String, toNodeId: String?): Result<String> = runCatching {
        if (toNodeId == null) {
            val r = command(MC.sendChannelText(channelIndex, text))
            // Firmware answers OK or SENT depending on version.
            check(r[0].toInt() == MC.RESP_OK || r[0].toInt() == MC.RESP_SENT) { "Radio refused the channel message" }
            airtime(text.toByteArray().size + 16)
            "mc-out-${System.nanoTime()}"
        } else {
            val r = command(MC.sendText(prefixOf(toNodeId), text))
            check(r[0].toInt() == MC.RESP_SENT) { if (r[0].toInt() == MC.RESP_ERR) "Contact not found" else "Send failed" }
            val ack = ByteBuffer.wrap(r, 2, 4).order(ByteOrder.LITTLE_ENDIAN).int
            val id = "mc-out-${System.nanoTime()}"
            synchronized(ackToPacket) {
                ackToPacket[ack] = id
                while (ackToPacket.size > 200) ackToPacket.remove(ackToPacket.keys.first())
            }
            airtime(text.toByteArray().size + 16)
            id
        }
    }

    override suspend fun sendBinary(channelIndex: Int, portId: Int, data: ByteArray, toNodeId: String?): Result<String> = runCatching {
        // The companion protocol can send text to one contact but data only to a channel, so data meant
        // for one person must never go out on a channel where everyone can read it.
        require(toNodeId == null) { "MeshCore can't send photos or voice in a private chat yet. Send it on a channel instead" }
        val r = command(MC.sendChannelData(channelIndex, data))
        check(r[0].toInt() == MC.RESP_OK || r[0].toInt() == MC.RESP_SENT) { "Radio refused the data packet (needs MeshCore firmware with channel data)" }
        airtime(data.size)
        "mc-bin-${System.nanoTime()}"
    }

    override suspend fun sendPosition(lat: Double, lon: Double, altitudeM: Int?): Result<Unit> = runCatching {
        command(MC.setLatLon(lat, lon)); command(MC.selfAdvert(true))
    }

    override suspend fun requestTraceroute(nodeId: String): Result<Unit> = runCatching {
        val c = contact(nodeId) ?: error("${nodeId.removePrefix("name:")} isn't in this radio's contacts. Add them from Discover first.")
        val hops = c.pathHops() ?: error("No known path to ${c.name} yet. Send it a message first.")
        // A trace with 1-byte hashes: each repeater checks the first byte of its key, whatever the contact's hash size.
        val r = command(MC.tracePath((System.currentTimeMillis() and 0x7FFFFFFF).toInt(), hops.map { it[0] }.toByteArray() + c.publicKey[0]))
        check(r[0].toInt() == MC.RESP_SENT || r[0].toInt() == MC.RESP_OK) { MC.errorText(r, "Traceroute") }
    }

    override suspend fun applyChannel(channel: EncryptedChannel): Result<Unit> = runCatching {
        require(channel.protocol == ProtocolType.MESHCORE)
        require(channel.slotIndex in 0 until maxChannels) { "This radio has channel slots 0–${maxChannels - 1}" }
        val r = command(MC.setChannel(channel.slotIndex, channel.name, channel.rawKeyBytes()))
        check(r[0].toInt() == MC.RESP_OK) { "Radio refused the channel" }
        refreshChannels()
    }

    /** The app-wide display name, minus characters MeshCore names can't hold. */
    override suspend fun setOwnerName(longName: String, shortName: String): Result<Unit> = setName(longName.filter { it !in MC.NAME_FORBIDDEN })

    suspend fun applyPreset(p: MeshCoreRadioPreset, txPowerDbm: Int): Result<Unit> =
        setRadio(p.frequencyKhz, (p.bandwidthKhz * 1000).toInt(), p.spreadingFactor, p.codingRate, txPowerDbm).onSuccess { presetForAirtime = LoRaAirtime.forMeshCore(p) }

    // ------------------------------------------------------------------ settings

    /** Everything the companion firmware reports about its settings, besides [selfInfo]. Fields stay null until read. */
    data class Settings(
        val device: MC.DeviceInfo? = null, val tuning: MC.Tuning? = null, val autoAdd: MC.AutoAdd? = null,
        val customVars: Map<String, String> = emptyMap(), val defaultScope: String? = null, val repeatFreqs: List<IntRange> = emptyList(),
        val battery: MC.BattStorage? = null, val stats: MC.Stats? = null, val clockSec: Long? = null,
        val timezoneOffset: Int? = null, val wifi: Wifi? = null, val advanced: Advanced? = null,
    )
    /** Radio options only the command line reaches (firmware 1.14+); null where the radio didn't answer. */
    data class Advanced(val cad: Boolean? = null, val rxBoost: Boolean? = null, val interferenceThreshold: Int? = null, val agcResetSec: Int? = null,
                        val floodTxDelay: Float? = null, val directTxDelay: Float? = null)
    /** Wi-Fi settings on MeshCore's Wi-Fi companion builds (null on Bluetooth and USB builds). */
    data class Wifi(val ssid: String, val enabled: Boolean, val status: String, val ip: String)
    private val _settings = MutableStateFlow(Settings())
    val settings: StateFlow<Settings> = _settings

    private val firmware get() = _settings.value.device?.firmwareCode ?: 0

    private fun ok(r: ByteArray, what: String) = check(r.isNotEmpty() && r[0].toInt() == MC.RESP_OK) { MC.errorText(r, what) }

    /** Asks the radio for its name, position and other self settings again. */
    suspend fun refreshSelf() { runCatching { command(MC.appStart()) } }

    /** Reads every setting the firmware can report; ones this firmware lacks are skipped. Each value is stored as it arrives. */
    suspend fun loadSettings(): Settings {
        fun put(f: (Settings) -> Settings) = _settings.update(f)
        refreshSelf()
        runCatching { command(MC.deviceQuery()) }
        runCatching { MC.parseTuning(command(MC.getTuning())) }.getOrNull()?.let { v -> put { it.copy(tuning = v) } }
        runCatching { MC.parseAutoAdd(command(MC.getAutoAdd())) }.getOrNull()?.let { v -> put { it.copy(autoAdd = v) } }
        runCatching { MC.parseCustomVars(command(MC.getCustomVars())) }.getOrNull()?.let { v -> put { it.copy(customVars = v) } }
        runCatching { command(MC.getDefaultScope()) }.getOrNull()?.let { r ->
            if ((r[0].toInt() and 0xFF) == MC.RESP_DEFAULT_FLOOD_SCOPE) put { it.copy(defaultScope = MC.parseDefaultScope(r)) }
        }
        if (firmware >= 9) runCatching { MC.parseRepeatFreqs(command(MC.getAllowedRepeatFreqs())) }.getOrNull()?.let { v -> put { it.copy(repeatFreqs = v) } }
        runCatching { command(MC.battery()) } // stored by onFrame
        runCatching { command(MC.getDeviceTime()) }.getOrNull()?.let { r ->
            if (r.size >= 5 && r[0].toInt() == MC.RESP_CURR_TIME) put { it.copy(clockSec = ByteBuffer.wrap(r, 1, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL) }
        }
        var stats = MC.Stats(); var any = false
        for (t in listOf(MC.STATS_CORE, MC.STATS_RADIO, MC.STATS_PACKETS)) runCatching { MC.parseStats(command(MC.getStats(t), 3_000), stats) }.getOrNull()?.let { stats = it; any = true }
        if (any) put { it.copy(stats = stats) }
        if (firmware >= 14) {
            cliValue("get tz.offset")?.toIntOrNull()?.let { v -> put { it.copy(timezoneOffset = v) } }
            cliValue("get wifi.ssid")?.let { ssid ->
                val w = Wifi(if (ssid == "(not set)") "" else ssid, cliValue("get wifi.enabled") == "1", cliValue("get wifi.status").orEmpty(), cliValue("get wifi.ip").orEmpty())
                put { it.copy(wifi = w) }
            }
            val adv = Advanced(
                cad = cliValue("get cad")?.let { it == "on" }, rxBoost = cliValue("get radio.rxgain")?.let { it == "on" },
                interferenceThreshold = cliValue("get int.thresh")?.toIntOrNull(), agcResetSec = cliValue("get agc.reset.interval")?.toIntOrNull(),
                floodTxDelay = cliValue("get txdelay")?.toFloatOrNull(), directTxDelay = cliValue("get direct.txdelay")?.toFloatOrNull())
            if (adv != Advanced()) put { it.copy(advanced = adv) }
        }
        return _settings.value
    }

    /** A "> value" answer from the radio's command line, or null if this firmware doesn't know the command. */
    private suspend fun cliValue(cmd: String): String? = localCli(cmd).getOrNull()?.trim()?.takeIf { it.startsWith(">") }?.removePrefix(">")?.trim()

    /** Runs a "set" on the radio's command line and fails with the radio's own words if it refuses. */
    private suspend fun cliSet(cmd: String, what: String): String {
        val r = localCli(cmd).getOrThrow().trim()
        check(!r.startsWith("Unknown", true) && !r.startsWith("Not supported", true)) { "$what: this radio's firmware doesn't have that setting" }
        check(!r.startsWith("Error", true)) { "$what: " + r.substringAfter(',').substringAfter(':').trim().ifEmpty { r } }
        return r
    }

    /** Listen-before-talk (channel activity detection) before each transmission. Firmware 1.14+. */
    suspend fun setCad(on: Boolean): Result<Unit> = runCatching {
        cliSet("set cad ${if (on) "on" else "off"}", "Listen before talk")
        _settings.update { it.copy(advanced = (it.advanced ?: Advanced()).copy(cad = on)) }
    }
    /** Boosted receive gain on SX126x radios: hears weaker signals, uses a little more power. Firmware 1.14+. */
    suspend fun setRxBoost(on: Boolean): Result<Unit> = runCatching {
        cliSet("set radio.rxgain ${if (on) "on" else "off"}", "Boosted receive gain")
        _settings.update { it.copy(advanced = (it.advanced ?: Advanced()).copy(rxBoost = on)) }
    }
    /** dB above the noise floor that counts as "channel busy"; 0 turns the check off. Firmware 1.14+. */
    suspend fun setInterferenceThreshold(db: Int): Result<Unit> = runCatching {
        require(db in 0..255) { "Use 0 to 255 dB" }
        cliSet("set int.thresh $db", "Interference threshold")
        _settings.update { it.copy(advanced = (it.advanced ?: Advanced()).copy(interferenceThreshold = db)) }
    }
    /** How often the receiver's automatic gain control is reset, in seconds (rounded to 4); 0 = never. Firmware 1.14+. */
    suspend fun setAgcResetInterval(sec: Int): Result<Unit> = runCatching {
        require(sec in 0..1020) { "Use 0 to 1020 seconds" }
        cliSet("set agc.reset.interval $sec", "Gain reset interval")
        _settings.update { it.copy(advanced = (it.advanced ?: Advanced()).copy(agcResetSec = sec / 4 * 4)) }
    }
    /** Random delay factors (0–2) before relaying flood and direct packets. Firmware 1.14+. */
    suspend fun setTxDelays(flood: Float, direct: Float): Result<Unit> = runCatching {
        require(flood in 0f..2f && direct in 0f..2f) { "Send delays are 0 to 2" }
        cliSet("set txdelay ${fmt(flood)}", "Flood send delay")
        cliSet("set direct.txdelay ${fmt(direct)}", "Direct send delay")
        _settings.update { it.copy(advanced = (it.advanced ?: Advanced()).copy(floodTxDelay = flood, directTxDelay = direct)) }
    }
    private fun fmt(f: Float) = String.format(java.util.Locale.US, "%.3f", f).trimEnd('0').trimEnd('.')

    /** The name others see in adverts and on their contact lists (up to 31 bytes). */
    suspend fun setName(name: String): Result<Unit> = runCatching {
        val n = MC.capName(name)
        require(n.isNotBlank()) { "Type a name first" }
        require(n.none { it in MC.NAME_FORBIDDEN }) { "A MeshCore name can't contain ${MC.NAME_FORBIDDEN.toList().joinToString(" ")}" }
        ok(command(MC.setAdvertName(n)), "Name")
        refreshSelf()
    }

    /**
     * Frequency (kHz), bandwidth (Hz), spreading factor, coding rate and power. [repeat] (firmware 9+) lets this companion
     * relay other radios' packets on frequencies the firmware allows; null keeps the current choice.
     */
    suspend fun setRadio(freqKhz: Int, bwHz: Int, sf: Int, cr: Int, txPowerDbm: Int?, repeat: Boolean? = null): Result<Unit> = runCatching {
        // Keep client repeat as it is, unless the new frequency is one where the firmware won't allow it.
        val allowed = _settings.value.repeatFreqs
        val keepRepeat = repeat ?: ((_settings.value.device?.clientRepeat ?: false) && (allowed.isEmpty() || allowed.any { freqKhz in it }))
        val frame = if (firmware >= 9) MC.setRadio(freqKhz, bwHz, sf, cr, keepRepeat) else MC.setRadio(freqKhz, bwHz, sf, cr)
        ok(command(frame), "Radio settings")
        if (txPowerDbm != null) {
            val max = selfInfo.value?.maxTxPower?.takeIf { it > 0 } ?: 30
            ok(command(MC.setTxPower(txPowerDbm.coerceIn(-9, max))), "Transmit power")
        }
        presetForAirtime = LoRaAirtime.Params(sf, bwHz.toDouble(), cr, preambleSymbols = 8)
        refreshSelf(); runCatching { command(MC.deviceQuery()) }
    }

    suspend fun setTxPower(dbm: Int): Result<Unit> = runCatching { ok(command(MC.setTxPower(dbm)), "Transmit power"); refreshSelf() }

    /** Contact, telemetry, advert and acknowledgement options; null keeps the radio's current value. */
    suspend fun setOtherParams(manualAddContacts: Boolean? = null, telemetryBase: Int? = null, telemetryLoc: Int? = null, telemetryEnv: Int? = null,
                               advertLocShare: Boolean? = null, multiAcks: Int? = null): Result<Unit> = runCatching {
        val me = selfInfo.value ?: error("Not connected yet")
        ok(command(MC.setOtherParams(manualAddContacts ?: me.manualAddContacts, telemetryBase ?: me.telemetryBase, telemetryLoc ?: me.telemetryLoc,
            telemetryEnv ?: me.telemetryEnv, advertLocShare ?: me.advertLocShare, multiAcks ?: me.multiAcks)), "Settings")
        refreshSelf()
    }

    /** Where the radio says it is, used in adverts when location sharing is on. */
    suspend fun setAdvertPosition(lat: Double, lon: Double): Result<Unit> = runCatching {
        require(lat in -90.0..90.0 && lon in -180.0..180.0) { "That isn't a valid position" }
        ok(command(MC.setLatLon(lat, lon)), "Position")
        refreshSelf()
    }

    suspend fun setTuning(rxDelayBase: Float, airtimeFactor: Float): Result<Unit> = runCatching {
        require(rxDelayBase in 0f..20f && airtimeFactor in 0f..9f) { "RX delay is 0–20 and airtime factor 0–9" }
        ok(command(MC.setTuning(rxDelayBase, airtimeFactor)), "Tuning")
        _settings.update { it.copy(tuning = MC.Tuning(rxDelayBase, airtimeFactor)) }
    }

    /** 0 = the radio picks a PIN (shown on its screen, if it has one); otherwise 6 digits. Takes effect after a restart. */
    suspend fun setBluetoothPin(pin: Int): Result<Unit> = runCatching { ok(command(MC.setDevicePin(pin)), "Bluetooth PIN"); command(MC.deviceQuery()) }

    suspend fun setCustomVar(name: String, value: String): Result<Unit> = runCatching {
        ok(command(MC.setCustomVar(name, value)), name)
        runCatching { MC.parseCustomVars(command(MC.getCustomVars())) }.getOrNull()?.let { v -> _settings.update { it.copy(customVars = v) } }
    }

    /** Which kinds of contacts the radio adds by itself (MC.AUTOADD_* bits), and how far away they may be. */
    suspend fun setAutoAdd(config: Int, maxHops: Int): Result<Unit> = runCatching {
        ok(command(MC.setAutoAdd(config, maxHops)), "Auto-add")
        _settings.update { it.copy(autoAdd = MC.AutoAdd(config, maxHops.coerceIn(0, 64))) }
    }

    /** Bytes per repeater in paths you create: 0 = 1 byte (works everywhere), 1 = 2 bytes, 2 = 3 bytes (firmware 10+ on all repeaters). */
    suspend fun setPathHashMode(mode: Int): Result<Unit> = runCatching { ok(command(MC.setPathHashMode(mode)), "Path hash size"); command(MC.deviceQuery()) }

    /** The region saved on the radio as its default flood scope (newer firmware); blank clears it. */
    suspend fun setDefaultScope(region: String?): Result<Unit> = runCatching {
        ok(command(MC.setDefaultScope(region)), "Default region")
        _settings.update { it.copy(defaultScope = region?.trim()?.removePrefix("#")?.ifBlank { null }) }
    }

    /** Sets the radio's clock to this device's time. The firmware won't move its clock backwards. */
    suspend fun syncClock(): Result<Unit> = runCatching {
        val r = command(MC.setTime())
        check(r[0].toInt() == MC.RESP_OK || (r[0].toInt() == MC.RESP_ERR && r.getOrNull(1)?.toInt() == 6)) { MC.errorText(r, "Clock") }
        _settings.update { it.copy(clockSec = System.currentTimeMillis() / 1000) }
    }

    /** Hours from UTC for the clock on the radio's screen (firmware 1.14+ command line). */
    suspend fun setTimezone(hours: Int): Result<Unit> = runCatching {
        require(hours in -12..14) { "Time zones run from -12 to +14" }
        cliSet("set tz.offset $hours", "Time zone")
        _settings.update { it.copy(timezoneOffset = hours) }
    }

    /** Wi-Fi for MeshCore's Wi-Fi companion builds. Takes effect after a restart. */
    suspend fun setWifi(ssid: String, password: String?, enabled: Boolean): Result<Unit> = runCatching {
        require(ssid.trim().toByteArray().size <= 32) { "A network name is at most 32 bytes" }
        require((password?.toByteArray()?.size ?: 0) <= 63) { "A Wi-Fi password is at most 63 characters" }
        if (ssid.isBlank()) cliSet("set wifi.clear", "Wi-Fi") else {
            cliSet("set wifi.ssid ${ssid.trim()}", "Wi-Fi")
            if (!password.isNullOrEmpty()) cliSet("set wifi.pwd $password", "Wi-Fi password")
        }
        cliSet("set wifi.enabled ${if (enabled) 1 else 0}", "Wi-Fi")
        _settings.update { it.copy(wifi = Wifi(ssid.trim(), enabled, "restart to apply", it.wifi?.ip.orEmpty())) }
    }

    /** The radio's 64-byte private key, to move this identity to another radio. Keep it secret. */
    suspend fun exportPrivateKey(): Result<ByteArray> = runCatching {
        val r = command(MC.exportPrivateKey())
        check(r.size >= 65 && r[0].toInt() == MC.RESP_PRIVATE_KEY) { MC.errorText(r, "Key export") }
        r.copyOfRange(1, 65)
    }

    /** Replaces this radio's identity with [key64] from another radio. Contacts must re-learn paths afterwards. */
    suspend fun importPrivateKey(key64: ByteArray): Result<Unit> = runCatching {
        ok(command(MC.importPrivateKey(key64), 15_000), "Key import")
        refreshSelf(); refreshContacts()
    }

    /** Turns the radio off (firmware 1.14+). */
    suspend fun powerOff(): Result<Unit> = runCatching {
        withTimeoutOrNull(3_000) { localCli("poweroff") }
        Unit
    }

    /** Erases everything on the radio (identity, contacts, channels, settings) and restarts it. */
    suspend fun factoryReset(): Result<Unit> = runCatching {
        // The firmware drops the connection before it answers.
        withTimeoutOrNull(4_000) { runCatching { command(MC.factoryReset(), 3_500) } }?.getOrNull()?.let { r ->
            check(r[0].toInt() == MC.RESP_OK) { MC.errorText(r, "Factory reset") }
        }
        Unit
    }

    /** Announce yourself: [flood] = across the mesh; false = only to radios in direct range (zero-hop). */
    suspend fun advertise(flood: Boolean = true) = runCatching { command(MC.selfAdvert(flood)) }

    /** Asks a contact (repeater, sensor or companion that allows it) for its telemetry; replies arrive as Telemetry events. */
    suspend fun requestTelemetry(id: String): Result<Unit> = runCatching {
        val c = contact(id) ?: error("Unknown contact")
        val r = command(MC.telemetryRequest(c.publicKey))
        check(r[0].toInt() == MC.RESP_SENT || r[0].toInt() == MC.RESP_OK) { "Radio refused" }
    }

    /**
     * Region scope (firmware 1.10+): flood packets you send carry this region's transport code, so repeaters
     * configured with regions keep them inside it. The key is the first 16 bytes of SHA-256 of "#" + name.
     * Null or blank clears it (classic, unscoped flooding).
     */
    suspend fun setRegionScope(region: String?): Result<Unit> = runCatching {
        val bare = region?.trim()?.removePrefix("#").orEmpty()
        val frame = if (bare.isEmpty()) byteArrayOf(MC.CMD_SET_FLOOD_SCOPE.toByte(), 0)
            else byteArrayOf(MC.CMD_SET_FLOOD_SCOPE.toByte(), 0) + MC.regionKey(bare)
        val r = command(frame)
        check(r[0].toInt() == MC.RESP_OK) { "This radio's firmware doesn't support regions yet (needs 1.10 or newer)" }
        // Newer firmware can also keep it as the default across restarts.
        if (firmware >= 10) setDefaultScope(bare.ifEmpty { null })
    }

    // ------------------------------------------------------------------ discover

    /** An advert heard recently, whether or not the radio has saved it as a contact. */
    data class Discovered(val prefixHex: String, val contact: MC.Contact?, val heardMs: Long)
    private val _discovered = MutableStateFlow<Map<String, Discovered>>(emptyMap())
    /** Adverts heard since connecting, newest first when sorted by heardMs (the Discover screen). */
    val discovered: StateFlow<Map<String, Discovered>> = _discovered

    private fun noteAdvert(prefix: String, c: MC.Contact?) {
        val old = _discovered.value[prefix]
        _discovered.value = (_discovered.value + (prefix to Discovered(prefix, c ?: old?.contact ?: _contacts.value[prefix], System.currentTimeMillis())))
            .entries.sortedByDescending { it.value.heardMs }.take(200).associate { it.key to it.value }
    }

    /** True if the radio has this advert saved as a contact (from the last contact sync). */
    fun isSaved(prefix: String) = savedPrefixes.contains(prefix)
    @Volatile private var savedPrefixes: Set<String> = emptySet()

    /** Saves a discovered advert to the radio's contacts. */
    suspend fun addDiscovered(prefix: String): Result<String> = runCatching {
        val c = _discovered.value[prefix]?.contact ?: _contacts.value[prefix] ?: error("Wait for its next advert; only its key prefix is known so far")
        val r = command(MC.updateContactHops(c, c.pathHops()))
        check(r[0].toInt() == MC.RESP_OK) { "Radio refused the contact (its contact list may be full)" }
        refreshContacts()
        c.name
    }

    // ------------------------------------------------------------------ config backup

    /** Name, radio settings, power and channels as JSON, to back up or copy to another radio. [region] is the app's flood scope. */
    fun exportConfig(region: String?): String {
        val me = selfInfo.value ?: error("Not connected yet")
        val o = org.json.JSONObject().put("format", "highbridge-meshcore-config").put("v", 1)
            .put("name", me.name).put("freq_khz", me.freqKhz).put("bw_hz", me.bwHz).put("sf", me.sf).put("cr", me.cr).put("tx_power_dbm", me.txPower)
        if (me.lat != 0.0 || me.lon != 0.0) o.put("lat", me.lat).put("lon", me.lon)
        if (!region.isNullOrBlank()) o.put("region", region)
        val chans = org.json.JSONArray()
        synchronized(channelInfo) { channelInfo.values.filter { it.name.isNotBlank() } }.forEach { c ->
            chans.put(org.json.JSONObject().put("idx", c.idx).put("name", c.name).put("secret_hex", MC.hex(c.secret)))
        }
        return o.put("channels", chans).toString(2)
    }

    /** Applies a config made by [exportConfig]. Returns the region it named, if any, so the app can apply that too. */
    suspend fun importConfig(json: String, includePosition: Boolean = false): Result<String?> = runCatching {
        val o = org.json.JSONObject(json)
        require(o.optString("format") == "highbridge-meshcore-config") { "That isn't a Highbridge MeshCore config file" }
        o.optString("name").takeIf { it.isNotBlank() }?.let { ok(command(MC.setAdvertName(it)), "Name") }
        if (o.has("freq_khz")) setRadio(o.getInt("freq_khz"), o.getInt("bw_hz"), o.getInt("sf"), o.getInt("cr"), null).getOrThrow()
        if (o.has("tx_power_dbm")) ok(command(MC.setTxPower(o.getInt("tx_power_dbm").coerceIn(-9, selfInfo.value?.maxTxPower?.takeIf { it > 0 } ?: 22))), "Transmit power")
        if (includePosition && o.has("lat")) command(MC.setLatLon(o.getDouble("lat"), o.getDouble("lon")))
        val chans = o.optJSONArray("channels") ?: org.json.JSONArray()
        for (i in 0 until chans.length()) {
            val c = chans.getJSONObject(i)
            val idx = c.getInt("idx"); if (idx >= maxChannels) continue
            ok(command(MC.setChannel(idx, c.getString("name"), MC.unhex(c.getString("secret_hex")))), "Channel ${c.getString("name")}")
        }
        refreshChannels(); refreshSelf()
        o.optString("region").takeIf { it.isNotBlank() }
    }

    /** Your own contact as a link the MeshCore app and Highbridge can import. */
    fun myContactUri(): String? = selfInfo.value?.let { MC.contactUri(it.name, it.publicKey, 1) }

    /** Adds a contact from a meshcore://contact/add link (it floods until a path is learned). */
    suspend fun importContact(uri: String): Result<String> = runCatching {
        val c = MC.parseContactUri(uri) ?: error("That isn't a MeshCore contact code")
        val r = command(MC.updateContactPath(c, null))
        check(r[0].toInt() == MC.RESP_OK) { "Radio refused the contact" }
        refreshContacts()
        c.name
    }
    private fun sent(r: ByteArray, what: String) = check(r.isNotEmpty() && r[0].toInt() == MC.RESP_SENT) { MC.errorText(r, what) }
    suspend fun login(id: String, password: String) = runCatching { command(MC.login(prefixOf(id), password)).also { sent(it, "Login") } }
    suspend fun requestStatus(id: String) = runCatching { command(MC.statusRequest(prefixOf(id))).also { sent(it, "Status") } }
    suspend fun remoteCli(id: String, cmd: String) = runCatching { command(MC.remoteCli(prefixOf(id).copyOf(6), cmd)).also { sent(it, "Command") } }
    suspend fun localCli(cmd: String): Result<String> = runCatching {
        val r = command(MC.localCli(cmd))
        if (r[0].toInt() == MC.RESP_CLI_REPLY) String(r, 1, r.size - 1) else "Not supported by this firmware"
    }
    suspend fun resetPath(id: String) = runCatching { ok(command(MC.resetPath(prefixOf(id))), "Reset path"); refreshContacts() }
    suspend fun setPath(id: String, path: ByteArray?) = setPathHops(id, path?.map { byteArrayOf(it) })
    /** Sets a contact's direct path, one entry per repeater (1–3 bytes each, all the same size). Null = flood. */
    suspend fun setPathHops(id: String, hops: List<ByteArray>?) = runCatching {
        val c = contact(id) ?: error("Unknown contact")
        val r = command(MC.updateContactHops(c, hops))
        check(r[0].toInt() == MC.RESP_OK) { MC.errorText(r, "Path") }
        refreshContacts()
    }
    /** Contact flags: favorite and what telemetry the contact may read (see MC.CONTACT_*). */
    suspend fun setContactFlags(id: String, flags: Int) = runCatching {
        val c = contact(id) ?: error("Unknown contact")
        val r = command(MC.updateContactHops(c, c.pathHops(), flags and 0xFF))
        check(r[0].toInt() == MC.RESP_OK) { MC.errorText(r, "Contact") }
        refreshContacts()
    }
    suspend fun removeContact(id: String) = runCatching { ok(command(MC.removeContact(prefixOf(id))), "Remove contact"); refreshContacts() }
    suspend fun reboot() = runCatching { link.send(MC.reboot()) }
}
