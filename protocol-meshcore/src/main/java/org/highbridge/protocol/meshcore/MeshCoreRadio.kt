// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.protocol.meshcore

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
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
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
import org.highbridge.core.protocol.NoticeKind
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.core.protocol.RadioEvent
import org.highbridge.core.protocol.link.StreamLink
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Frames to and from a MeshCore companion radio. BLE: one notification per frame. USB: '<' / '>' length-prefixed. */
class MeshCoreLink(private val stream: StreamLink, private val isSerial: Boolean) {
    val name get() = stream.name
    /** How the radio is attached: "USB", "Wi-Fi" or "Bluetooth". */
    val transport: String get() = when {
        stream is org.highbridge.core.protocol.link.TcpStreamLink -> "Wi-Fi" // uses the USB framing too, so ask first
        isSerial -> "USB"
        else -> "Bluetooth"
    }
    val connected get() = stream.isOpen
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _frames = MutableSharedFlow<ByteArray>(extraBufferCapacity = 512, onBufferOverflow = BufferOverflow.SUSPEND)
    val frames = _frames.asSharedFlow()
    /** Whole frames found in the bytes just read, waiting to be passed on in the order they came. */
    private val ready = ArrayList<ByteArray>()
    private val deframer = MC.SerialDeframer { ready.add(it) }

    suspend fun open() {
        if (!stream.isOpen.value) stream.open().getOrThrow()
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            stream.incoming.collect { chunk ->
                if (!isSerial) { _frames.emit(chunk); return@collect }
                chunk.forEach { deframer.feed(it) }
                ready.forEach { _frames.emit(it) }
                ready.clear()
            }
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
    /** Tries a direct message again when no delivery receipt comes back: up to [directAttempts] tries on a known path, [floodAttempts] when it floods. */
    @Volatile var autoRetry = true
    /** How many times a direct message is sent on a known path, and when flooding, before it's marked not delivered (1–10). */
    @Volatile var directAttempts = 5
    @Volatile var floodAttempts = 3
    /** Messages whose retries were stopped by hand. */
    private val stopped = mutableSetOf<String>()
    private fun isStopped(id: String) = synchronized(stopped) { id in stopped }

    /** Stops trying to deliver a direct message that's still waiting for its receipt. Returns false if it isn't waiting. */
    fun stopRetrying(id: String): Boolean {
        val waiting = synchronized(pendingRetries) { id in pendingRetries }
        if (waiting) synchronized(stopped) { stopped += id }
        return waiting
    }
    /** Direct messages still being tried (their ids). */
    private val pendingRetries = mutableSetOf<String>()
    /** On the last try, forgets the saved path so the message floods and can find a new route. */
    @Volatile var resetPathOnLastTry = true
    /** Stamps direct messages and commands with the radio's clock instead of this device's. */
    @Volatile var useRadioClock = false
    /** Radio clock minus this device's clock, in seconds (learned whenever the clock is read). */
    @Volatile private var clockOffsetSec = 0L
    /** Last timestamp sent to a repeater; each command needs a newer one or the repeater takes it as a repeat. */
    private var lastRemoteTs = 0
    private val remoteLock = Mutex()
    private val tsLock = Any()
    private val _cliReplies = MutableSharedFlow<Pair<String, String>>(extraBufferCapacity = 32)
    /** Recent binary answers, kept briefly so one that beats its RESP_SENT reply isn't missed. */
    private val _binaryReplies = MutableSharedFlow<Pair<Int, ByteArray>>(replay = 4, extraBufferCapacity = 16)
    private val delivered = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())

    /** The command waiting for its reply (opcode and where the reply goes). */
    @Volatile private var pending: Pair<Int, CompletableDeferred<ByteArray>>? = null
    private var contactBuffer = mutableMapOf<String, MC.Contact>()
    private val channelInfo = sortedMapOf<Int, MC.ChannelInfo>() // guarded by itself
    private val ackToPacket = LinkedHashMap<Int, String>()
    private val syncLock = Mutex()
    private var presetForAirtime: LoRaAirtime.Params? = null
    /** Messages reactions can point at, and reactions still waiting for theirs. */
    val reactions = ReactionIndex()
    /** Channel messages this app sent, by "slot|time|text", so their repeats can be told apart from others' messages. */
    private val sentOnChannel = object : LinkedHashMap<String, String>() { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, String>?) = size > 300 }
    /** Repeater and room status answers and sensor readings, kept for the history charts (when the app gives it a folder). */
    @Volatile var history: NodeHistory? = null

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
        // A radio whose clock runs ahead keeps its own time; remember the difference for "use the radio's clock".
        runCatching { command(MC.getDeviceTime()) }.getOrNull()?.let { r ->
            if (r.size >= 5 && r[0].toInt() == MC.RESP_CURR_TIME)
                clockOffsetSec = (ByteBuffer.wrap(r, 1, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL) - System.currentTimeMillis() / 1000
        }
        refreshContacts()
        refreshChannels()
        syncMessages()
        _state.value = ConnectionState.Connected(link.name, _myId.value ?: "?")
        val battery = scope.launch { while (isActive) { delay(batteryPollMs); runCatching { command(MC.battery()) } } }
        scope.launch {
            link.connected.first { !it }
            battery.cancel()
            _state.value = ConnectionState.Error("${link.name} disconnected")
            link.close()
        }
        Unit
    }.onFailure { _state.value = ConnectionState.Error(it.message ?: "Connection failed"); link.close(); scope.cancel() }

    override suspend fun disconnect() { scope.cancel(); link.close(); _state.value = ConnectionState.Disconnected }

    /** Sends one command and waits for its direct reply (codes below 0x80). Pushes are handled separately. */
    suspend fun command(frame: ByteArray, timeoutMs: Long = 8_000): ByteArray = cmdLock.withLock {
        val d = CompletableDeferred<ByteArray>()
        pending = (frame[0].toInt() and 0xFF) to d
        try {
            link.send(frame)
            // Not withTimeout: its exception counts as a cancellation, which would quietly stop the caller.
            withTimeoutOrNull(timeoutMs) { d.await() } ?: error("The radio didn't answer in time")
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
                _device.value = "${it.firmwareName} · ${it.manufacturer}".trim(); maxChannels = it.maxChannels.coerceIn(1, 64)
                _settings.update { st -> st.copy(device = it) }
            }
            MC.RESP_CONTACTS_START -> contactBuffer = mutableMapOf()
            MC.RESP_CONTACT, MC.PUSH_NEW_ADVERT -> MC.parseContact(f)?.let { c ->
                if (code == MC.RESP_CONTACT) contactBuffer[c.prefixHex] = c else {
                    noteAdvert(c.prefixHex, c); _contacts.update { it + (c.prefixHex to c) }; publishNodes()
                    _events.emit(RadioEvent.Notice(protocol, NoticeKind.NEW_CONTACT, c.name, c.prefixHex))
                }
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
                history?.record(id, NodeHistory.fromTelemetry(t))
                _events.emit(RadioEvent.Telemetry(protocol, id, System.currentTimeMillis(), voltage = t.voltage, temperatureC = t.temperatureC,
                    humidityPct = t.humidityPct, pressureHpa = t.pressureHpa, readings = t.readings))
                _events.emit(RadioEvent.AdminReply(protocol, id, "Telemetry: " + listOfNotNull(t.voltage?.let { "%.2f V".format(it) },
                    t.temperatureC?.let { "%.1f °C".format(it) }, t.humidityPct?.let { "%.0f%% RH".format(it) }, t.pressureHpa?.let { "%.1f hPa".format(it) }).plus(t.readings.map { "${it.name} ${it.valueText()}" }).joinToString(" · ").ifEmpty { "no sensors" }))
            }
            MC.PUSH_LOG_RX_DATA -> MC.parseRxLog(f)?.let {
                val opened = if (it.payloadType == MC.PAYLOAD_GRP_TXT) openChannelPacket(it) else null
                _events.emit(RadioEvent.RxLog(protocol, it.snr, it.rssi, it.payloadType, it.hops, it.lastHop, it.channelHash,
                    routeType = it.routeType, path = it.path, bytes = it.bytes, channelIdx = opened?.first))
                it.lastHop?.let { hop -> _events.emit(RadioEvent.Heard(protocol, "rpt:$hop", it.snr, it.rssi, 0)) }
                opened?.let { (idx, g) -> onChannelCopy(idx, g, it) }
            }
            MC.RESP_BATT_AND_STORAGE -> MC.parseBattStorage(f)?.let { b ->
                _settings.update { it.copy(battery = b) }
                _myId.value?.let { _events.emit(RadioEvent.Telemetry(protocol, it, System.currentTimeMillis(), voltage = b.battMv / 1000f)) }
            }
            MC.PUSH_MSG_WAITING -> scope.launch { syncMessages() }
            MC.PUSH_CONTACTS_FULL -> _events.emit(RadioEvent.Notice(protocol, NoticeKind.CONTACTS_FULL, "The radio's contact list is full"))
            MC.PUSH_CONTACT_DELETED -> if (f.size >= 7) {
                val gone = MC.hex(f.copyOfRange(1, 7))
                _events.emit(RadioEvent.Notice(protocol, NoticeKind.CONTACT_DROPPED, _contacts.value[gone]?.name ?: gone, gone))
                scope.launch { runCatching { refreshContacts() } }
            }
            MC.PUSH_BINARY_RESPONSE -> if (f.size >= 6) _binaryReplies.emit(ByteBuffer.wrap(f, 2, 4).order(ByteOrder.LITTLE_ENDIAN).int to f.copyOfRange(6, f.size))
            MC.PUSH_SEND_CONFIRMED -> if (f.size >= 5) {
                val ack = ByteBuffer.wrap(f, 1, 4).order(ByteOrder.LITTLE_ENDIAN).int
                synchronized(ackToPacket) { ackToPacket.remove(ack) }?.let {
                    if (delivered.size > 2_000) delivered.clear()
                    if (delivered.add(it)) _events.emit(RadioEvent.Ack(protocol, it, true))
                }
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
                    history?.record(_contacts.value.keys.firstOrNull { it.startsWith(who) } ?: who, NodeHistory.fromStatus(s))
                    _repeaterStatus.emit(who to s)
                    _events.emit(RadioEvent.AdminReply(protocol, who, "Battery ${s.battMv / 1000.0} V · noise ${s.noiseFloor} dBm · up ${s.upTimeSec / 3600} h · rx ${s.recv} / tx ${s.sent}"))
                    _events.emit(RadioEvent.Telemetry(protocol, who, System.currentTimeMillis(), voltage = s.battMv / 1000f))
                }
            }
            MC.PUSH_CONTROL_DATA -> MC.parseDiscoverReply(f)?.let { _discoverReplies.emit(it) }
            MC.PUSH_TRACE_DATA -> MC.parseTrace(f)?.let { t ->
                _traceReplies.emit(t)
                // Wardriving traces are measurements, not routes worth keeping in the route list.
                if (synchronized(quietTraces) { quietTraces.remove(t.tag) }) return@let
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
            val id = channelPacketId(m.channelIdx, m.timestamp, sender)
            val scope = "ch:${m.channelIdx}"
            val made: (String, String) -> MeshPacket = { emoji, target -> MeshPacket(id, protocol, "name:$sender", sender, null, m.channelIdx,
                MeshPayload.Text(emoji, replyTo = target, emoji = true), now, hops = m.hops, pathHashBytes = m.hashSize) }
            if (!onReaction(body, MeshReactions.Kind.CHANNEL, scope, sender, made))
                deliver(MeshPacket(id, protocol, "name:$sender", sender, null, m.channelIdx, MeshPayload.Text(body), now, hops = m.hops, pathHashBytes = m.hashSize),
                    ReactionIndex.Target(id, MeshReactions.Kind.CHANNEL, scope, sender, body, m.timestamp))
            if (m.pathLen != 0xFF || m.snr != null) _events.emit(RadioEvent.Heard(protocol, "name:$sender", m.snr, null, MC.hopCount(m.pathLen)))
        } else {
            val prefix = m.senderPrefixHex ?: return
            val contact = _contacts.value[prefix]
            when (m.txtType) {
                MC.TXT_CLI_DATA -> { _cliReplies.emit(prefix to m.text); _events.emit(RadioEvent.AdminReply(protocol, prefix, m.text)) }
                else -> {
                    // Room server posts are signed with the author's 4-byte key prefix: show who wrote them.
                    val author = m.authorPrefixHex?.let { a -> _contacts.value.values.firstOrNull { MC.hex(it.publicKey).startsWith(a) }?.name ?: "@$a" }
                    val name = if (author != null) "$author · ${contact?.name ?: "room"}" else contact?.name ?: prefix.take(4)
                    val id = "mc-$prefix-${m.timestamp}-${m.authorPrefixHex ?: ""}"
                    val room = m.authorPrefixHex != null || contact?.isRoom == true
                    val kind = if (room) MeshReactions.Kind.ROOM else MeshReactions.Kind.DIRECT
                    val scope = (if (room) "room:" else "dm:") + prefix
                    val made: (String, String) -> MeshPacket = { emoji, target -> MeshPacket(id, protocol, prefix, name, _myId.value ?: "me", 0,
                        MeshPayload.Text(emoji, replyTo = target, emoji = true), now, hops = m.hops, pathHashBytes = m.hashSize) }
                    if (!onReaction(m.text, kind, scope, m.authorPrefixHex ?: prefix, made))
                        deliver(MeshPacket(id, protocol, prefix, name, _myId.value ?: "me", 0, MeshPayload.Text(m.text), now, hops = m.hops, pathHashBytes = m.hashSize),
                            ReactionIndex.Target(id, kind, scope, m.authorPrefixHex, m.text, m.timestamp))
                }
            }
            _events.emit(RadioEvent.Heard(protocol, prefix, m.snr, null, MC.hopCount(m.pathLen)))
        }
    }

    /** The id a channel message gets, worked out the same way from its on-air copy (for repeats) as from the message itself. */
    private fun channelPacketId(idx: Int, ts: Int, sender: String) = "mc-$idx-$ts-${sender.hashCode()}"

    /** Passes an ordinary message on, remembers it for reactions, and delivers any reactions that were waiting for it. */
    private suspend fun deliver(p: MeshPacket, t: ReactionIndex.Target) {
        _incoming.emit(p)
        index(t)
    }

    /**
     * True if [text] is a reaction (then it's never shown as a message). It goes out as a reaction packet when its
     * message is known, or waits for the message. [reactor] is who reacted; [made] builds the packet from emoji and target id.
     */
    private suspend fun onReaction(text: String, kind: MeshReactions.Kind, scope: String, reactor: String, made: (String, String) -> MeshPacket): Boolean {
        val r = MeshReactions.parse(text, kind) ?: return false
        val target = reactions.find(scope, r)
        val key = when (r) { is MeshReactions.Parsed.Hashed -> reactions.hashedKey(r); else -> target?.packetId ?: text }
        if (!reactions.firstTime(scope, key, reactor, r.emoji)) return true
        when {
            target != null -> _incoming.emit(made(r.emoji, target.packetId))
            r is MeshReactions.Parsed.Hashed -> reactions.wait(ReactionIndex.Waiting(scope, r, made, reactions.clock()))
        }
        return true
    }

    /**
     * Messages the app already has, so reactions to them still find them after a restart. Ids carry the send
     * time ("mc-<slot or contact>-<time>-…", or "mc-out-<time>-…" for this app's own); others are skipped.
     * Reactions that arrived first (the radio hands over its waiting messages while connecting, often before the app
     * has read its history) are delivered here, once each, as soon as their message is known.
     */
    data class Stored(val packetId: String, val channel: Int?, val contactId: String?, val fromName: String, val text: String, val outgoing: Boolean)
    suspend fun rememberForReactions(messages: List<Stored>) {
        val me = _self.value
        for (m in messages) {
            val parts = m.packetId.split('-')
            if (parts.size < 4 || parts[0] != "mc") continue
            val ts = parts[2].toLongOrNull()?.toInt() ?: continue
            if (m.channel != null) {
                val sender = if (m.outgoing) me?.name ?: continue else m.fromName
                index(ReactionIndex.Target(m.packetId, MeshReactions.Kind.CHANNEL, "ch:${m.channel}", sender, m.text, ts))
            } else {
                val c = m.contactId ?: continue
                val room = _contacts.value[c]?.isRoom == true || (!m.outgoing && parts.size >= 4 && parts[3].length == 8)
                val author = if (!room) null else if (m.outgoing) me?.publicKey?.let { MC.hex(it, 4) } else parts.getOrNull(3)?.takeIf { it.length == 8 }
                index(ReactionIndex.Target(m.packetId, if (room) MeshReactions.Kind.ROOM else MeshReactions.Kind.DIRECT,
                    (if (room) "room:" else "dm:") + c, author, m.text, ts))
            }
        }
    }

    /** Remembers a message for reactions and hands over, once each, the reactions that were waiting for it. */
    private suspend fun index(t: ReactionIndex.Target) {
        reactions.add(t)
        for (w in reactions.claim(t)) @Suppress("UNCHECKED_CAST") (w.payload as? (String, String) -> MeshPacket)?.let { _incoming.emit(it(w.reaction.emoji, t.packetId)) }
    }

    /** Opens a group packet from the RX log with whichever channel key fits: the slot and the message. */
    private fun openChannelPacket(p: MC.RxPacket): Pair<Int, MC.GroupText>? {
        val ch = p.channelHash ?: return null
        val keys = synchronized(channelInfo) { channelInfo.values.filter { it.name.isNotBlank() }.map { it.idx to it.secret } }
        for ((idx, secret) in keys) {
            if (MC.channelHash(secret.copyOf(16)) != ch) continue
            MC.openGroupText(p.payload, secret)?.let { return idx to it }
        }
        return null
    }

    /** A copy of a channel message heard on air: a repeat of one this app sent, or another path for one received. */
    private suspend fun onChannelCopy(idx: Int, g: MC.GroupText, p: MC.RxPacket) {
        if (g.txtType != MC.TXT_PLAIN) return
        val sep = g.text.indexOf(": ")
        if (sep !in 1..32) return
        val sender = g.text.substring(0, sep)
        val body = g.text.substring(sep + 2)
        val mine = synchronized(sentOnChannel) { sentOnChannel["$idx|${g.timestamp}|$body"] }
            ?.takeIf { sender == _self.value?.name }
        if (mine != null) {
            // The radio never hears its own first send; every copy is a repeater passing it on.
            if (p.path.isNotEmpty()) _events.emit(RadioEvent.Repeat(protocol, mine, true, p.path, p.snr, p.rssi))
        } else if (MeshReactions.parse(body, MeshReactions.Kind.CHANNEL) == null) {
            _events.emit(RadioEvent.Repeat(protocol, channelPacketId(idx, g.timestamp, sender), false, p.path, p.snr, p.rssi))
        }
    }

    /** Seconds since 1970 by this device's clock, or by the radio's when [useRadioClock] is on. */
    private fun stamp(): Int = ((System.currentTimeMillis() / 1000) + if (useRadioClock) clockOffsetSec else 0L).toInt()

    /** Remembers which delivery receipt (ack code in a RESP_SENT reply) belongs to which message. */
    private fun expectAck(sent: ByteArray, id: String) {
        if (sent.size < 6) return
        val ack = ByteBuffer.wrap(sent, 2, 4).order(ByteOrder.LITTLE_ENDIAN).int
        synchronized(ackToPacket) {
            ackToPacket[ack] = id
            while (ackToPacket.size > 400) ackToPacket.remove(ackToPacket.keys.first())
        }
    }
    /** Waiting limits for receipts and answers (shortened in tests). */
    @Volatile var ackMarginMs = 1_500L
    @Volatile var minAckWaitMs = 4_000L
    /** How long the radio expects a delivery receipt to take (RESP_SENT bytes 6–9), plus a margin. */
    private fun waitFor(sent: ByteArray): Long {
        val est = if (sent.size >= 10) ByteBuffer.wrap(sent, 6, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL else 0L
        return (est + est / 5 + ackMarginMs).coerceIn(minAckWaitMs, 60_000)
    }
    private suspend fun waitDelivered(id: String, ms: Long): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { if (id in delivered) return true; if (isStopped(id)) return false; delay(250) }
        return id in delivered
    }

    /**
     * Waits for a direct message's receipt and tries again if none comes: up to 5 tries on a
     * known path, 3 when flooding, the last one after forgetting the path so it floods. Marks it failed if none get through.
     */
    private suspend fun followUp(id: String, nodeId: String, key: ByteArray, text: String, ts: Int, first: ByteArray) {
        var last = first
        val flood = first.size > 1 && first[1].toInt() != 0
        val tries = if (autoRetry) (if (flood) floodAttempts else directAttempts).coerceIn(1, 10) else 1
        synchronized(pendingRetries) { pendingRetries += id }
        // Off the waiting list before saying so, or a "stop" tapped at that moment is accepted with nothing left to stop.
        suspend fun gaveUp(why: String) {
            synchronized(pendingRetries) { pendingRetries -= id }
            _events.emit(RadioEvent.Ack(protocol, id, false, why))
        }
        try {
            for (n in 1 until tries) {
                if (waitDelivered(id, waitFor(last))) return
                if (isStopped(id)) break
                if (n == tries - 1 && resetPathOnLastTry && !flood) runCatching { command(MC.resetPath(key)) }
                val r = runCatching { command(MC.sendText(key, text, attempt = n, timestamp = ts)) }.getOrNull() ?: break
                if (r[0].toInt() != MC.RESP_SENT) break
                expectAck(r, id); last = r
                airtime(text.toByteArray().size + 16)
            }
            if (isStopped(id)) { if (id !in delivered) gaveUp("Stopped trying"); return }
            if (!waitDelivered(id, waitFor(last))) gaveUp(if (tries > 1) "No delivery receipt after $tries tries" else "No delivery receipt")
            if (resetPathOnLastTry && !flood && tries > 1) runCatching { refreshContacts() }
        } finally {
            synchronized(pendingRetries) { pendingRetries -= id }
            synchronized(stopped) { stopped -= id }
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

    /** How long one channel slot may take to answer before it's asked again. */
    @Volatile var channelReadTimeoutMs = 4_000L

    /**
     * Reads every channel slot. A busy radio (one sending a backlog of messages, say) can be slow to answer, so a
     * slot that doesn't answer is asked again, and one that still doesn't keeps what was known about it: the list
     * never ends early, which used to turn every later channel's chat into "Channel 3".
     */
    suspend fun refreshChannels() {
        val known = synchronized(channelInfo) { channelInfo.toMap() }
        val found = MC.readChannelSlots(maxChannels, known) { i ->
            runCatching { command(MC.getChannel(i), channelReadTimeoutMs) }.getOrNull()
        }
        synchronized(channelInfo) { channelInfo.clear(); channelInfo.putAll(found) }
        _channels.value = found.values.filter { it.name.isNotBlank() }.map { MeshChannel(it.idx, it.name, protocol, isEncrypted = it.idx != 0) }
            .ifEmpty { listOf(MeshChannel(0, "Public", protocol)) }
    }

    /**
     * Wardriving ping: "lat, lon" on the #wardriving hashtag channel (the convention MeshCore coverage
     * maps use), joining that channel in a free slot if needed. Repeats show up as [RadioEvent.Repeat]
     * events for the returned id, and as [RadioEvent.RxLog] events with [wardriveChannelHash].
     */
    override suspend fun sendWardrivePing(lat: Double, lon: Double): Result<String> =
        sendWardriveText("%.5f, %.5f".format(java.util.Locale.US, lat, lon))

    /** Any text on the #wardriving channel, such as an anonymous ping that carries no position. */
    suspend fun sendWardriveText(text: String): Result<String> = runCatching {
        val ch = EncryptedChannel.meshCoreHashtag(WARDRIVE_CHANNEL)
        val slot = synchronized(channelInfo) { channelInfo.values.firstOrNull { it.name.equals(WARDRIVE_CHANNEL, true) }?.idx }
            ?: (freeChannelSlot() ?: error("No free channel slot for $WARDRIVE_CHANNEL. Leave a channel first.")).also { s ->
                applyChannel(ch.copy(slotIndex = s)).getOrThrow()
            }
        sendText(slot, text, null).getOrThrow()
    }

    /** Takes the #wardriving channel off the radio again, freeing its slot. True if it was there. */
    suspend fun removeWardriveChannel(): Result<Boolean> = runCatching {
        val slot = synchronized(channelInfo) { channelInfo.values.firstOrNull { it.name.equals(WARDRIVE_CHANNEL, true) }?.idx } ?: return@runCatching false
        removeChannel(slot).getOrThrow(); true
    }

    private val _discoverReplies = MutableSharedFlow<MC.DiscoverReply>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /** Answers to [discoverNearby]: repeaters and room servers in direct range (firmware 1.10+ on both ends). */
    val discoverReplies: SharedFlow<MC.DiscoverReply> = _discoverReplies
    private val _traceReplies = MutableSharedFlow<MC.Trace>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /** Every trace answer, matched by [MC.Trace.tag]. */
    val traceReplies: SharedFlow<MC.Trace> = _traceReplies

    /** Asks repeaters in direct range to answer (zero hops, nothing flooded). Answers come on [discoverReplies]. */
    suspend fun discoverNearby(tag: Int): Result<Unit> = runCatching {
        val r = command(MC.discoverRequest(tag))
        check(r[0].toInt() == MC.RESP_OK) { "This radio can't send discovery requests. It needs MeshCore companion firmware 1.10 or later." }
        airtime(11)
    }

    private val quietTraces = HashSet<Int>()

    /**
     * A zero-hop trace to one repeater by its id ([idHex], 1, 2 or 4 bytes): it answers with how well it heard us,
     * and we note how well we heard it. Returns the tag the answer on [traceReplies] carries. The answer isn't
     * added to the route list.
     */
    suspend fun traceRepeater(idHex: String): Result<Int> = traceHops(listOf(idHex))

    /**
     * Sends a trace through [hops] (repeater ids in hex, all 1, 2 or all 4 bytes), in order. To hear it back, the last one has
     * to be in direct range. Returns the tag its answer on [traceReplies] carries; the answer isn't added to the route list.
     */
    suspend fun traceHops(hops: List<String>): Result<Int> = runCatching {
        val ids = hops.map { MC.unhex(it) }
        val flags = MC.traceFlags(ids.firstOrNull()?.size ?: 0)?.takeIf { ids.all { i -> i.size == ids[0].size } }
            ?: error("A repeater id for a trace is 1, 2 or 4 bytes (2, 4 or 8 hex digits)")
        val path = ids.fold(ByteArray(0)) { a, b -> a + b }
        require(path.size <= MC.MAX_PATH_SIZE) { "That path is too long" }
        val tag = (kotlin.random.Random.nextInt() and 0x7FFFFFFF).coerceAtLeast(1)
        synchronized(quietTraces) { if (quietTraces.size > 200) quietTraces.clear(); quietTraces.add(tag) }
        val r = command(MC.tracePath(tag, path, flags))
        check(r[0].toInt() == MC.RESP_SENT || r[0].toInt() == MC.RESP_OK) { MC.errorText(r, "Trace") }
        airtime(12 + path.size)
        tag
    }

    /** The 16-byte secret of the channel in [idx], for sharing; null if the slot is empty. */
    fun channelSecret(idx: Int): ByteArray? = synchronized(channelInfo) { channelInfo[idx]?.takeIf { it.name.isNotBlank() }?.secret?.copyOf() }

    /**
     * The slot that already holds the channel with this secret, or null. The secret alone decides which channel it is:
     * the radio hears a channel in the first slot with its secret, so a second copy would stay silent.
     */
    fun slotWithSecret(secret: ByteArray): Int? = synchronized(channelInfo) {
        channelInfo.values.firstOrNull { it.name.isNotBlank() && it.secret.copyOf(16).contentEquals(secret) }?.idx
    }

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

    override suspend fun sendText(channelIndex: Int, text: String, toNodeId: String?): Result<String> = send(channelIndex, text, toNodeId, true)

    /** A reaction goes out in the text form other MeshCore apps read; replies go as plain text. */
    override suspend fun sendText(channelIndex: Int, text: String, toNodeId: String?, replyTo: String?, emoji: Boolean): Result<String> {
        val target = if (emoji && replyTo != null) reactions.target(replyTo) else null
        return if (target != null) send(channelIndex, MeshReactions.wireText(target, text), toNodeId, false) else send(channelIndex, text, toNodeId, !emoji)
    }

    /** [remember]: index the message so replies' reactions find it (not for reactions themselves). */
    private suspend fun send(channelIndex: Int, text: String, toNodeId: String?, remember: Boolean): Result<String> = runCatching {
        val sent = String(MC.utf8Cap(text, MC.MAX_TEXT_LEN), Charsets.UTF_8)
        val ts = stamp()
        if (toNodeId == null) {
            val r = command(MC.sendChannelText(channelIndex, text, ts))
            // Firmware answers OK or SENT depending on version.
            check(r[0].toInt() == MC.RESP_OK || r[0].toInt() == MC.RESP_SENT) { "Radio refused the channel message" }
            airtime(text.toByteArray().size + 16)
            val id = "mc-out-$ts-${System.nanoTime()}"
            synchronized(sentOnChannel) { sentOnChannel["$channelIndex|$ts|$sent"] = id }
            if (remember) _self.value?.let { reactions.add(ReactionIndex.Target(id, MeshReactions.Kind.CHANNEL, "ch:$channelIndex", it.name, sent, ts)) }
            id
        } else {
            val key = prefixOf(toNodeId)
            val r = command(MC.sendText(key, text, timestamp = ts))
            check(r[0].toInt() == MC.RESP_SENT) { if (r[0].toInt() == MC.RESP_ERR) "Contact not found" else "Send failed" }
            val id = "mc-out-$ts-${System.nanoTime()}"
            expectAck(r, id)
            airtime(text.toByteArray().size + 16)
            if (remember) {
                val c = MC.hex(key, 6)
                val room = _contacts.value[c]?.isRoom == true
                reactions.add(ReactionIndex.Target(id, if (room) MeshReactions.Kind.ROOM else MeshReactions.Kind.DIRECT, (if (room) "room:" else "dm:") + c,
                    if (room) _self.value?.publicKey?.let { MC.hex(it, 4) } else null, sent, ts))
            }
            scope.launch { followUp(id, toNodeId, key, text, ts, r) }
            id
        }
    }

    /** The radio's own noise floor and last signal, read now (null on firmware without radio stats). */
    suspend fun radioStats(): MC.Stats? = runCatching { MC.parseStats(command(MC.getStats(MC.STATS_RADIO), 3_000)) }.getOrNull()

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

    /** Sets a preset's radio values, and its path hash size when it names one and the firmware has the setting. */
    suspend fun applyPreset(p: MeshCoreRadioPreset, txPowerDbm: Int): Result<Unit> =
        setRadio(p.frequencyKhz, (p.bandwidthKhz * 1000).toInt(), p.spreadingFactor, p.codingRate, txPowerDbm).mapCatching {
            presetForAirtime = LoRaAirtime.forMeshCore(p)
            p.pathHashBytes?.let { b -> if (firmware >= 10 && _settings.value.device?.pathHashMode != b - 1) setPathHashMode(b - 1).getOrThrow() }
        }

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
                        val floodTxDelay: Float? = null, val directTxDelay: Float? = null,
                        /** Boards with a front-end module (Heltec V4, Wio Tracker L1 1W…): its receive amplifier and transmit gain. */
                        val femRxGain: Boolean? = null, val femTxGain: Boolean? = null)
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
            if (r.size >= 5 && r[0].toInt() == MC.RESP_CURR_TIME) {
                val c = ByteBuffer.wrap(r, 1, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
                clockOffsetSec = c - System.currentTimeMillis() / 1000
                put { it.copy(clockSec = c) }
            }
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
                floodTxDelay = cliValue("get txdelay")?.toFloatOrNull(), directTxDelay = cliValue("get direct.txdelay")?.toFloatOrNull(),
                femRxGain = cliValue("get radio.fem.rxgain")?.let { it == "on" }, femTxGain = cliValue("get radio.fem.txgain")?.let { it == "on" })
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
    /** The receive amplifier (LNA) in the board's front-end module. */
    suspend fun setFemRxGain(on: Boolean): Result<Unit> = runCatching {
        cliSet("set radio.fem.rxgain ${if (on) "on" else "off"}", "Front-end receive gain")
        _settings.update { it.copy(advanced = (it.advanced ?: Advanced()).copy(femRxGain = on)) }
    }
    /** The transmit gain stage in the board's front-end module. */
    suspend fun setFemTxGain(on: Boolean): Result<Unit> = runCatching {
        cliSet("set radio.fem.txgain ${if (on) "on" else "off"}", "Front-end transmit gain")
        _settings.update { it.copy(advanced = (it.advanced ?: Advanced()).copy(femTxGain = on)) }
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
        clockOffsetSec = 0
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
    /** What a backup holds. The private key and contacts are off unless asked for: a file with the key can impersonate this radio. */
    enum class BackupPart(val label: String) {
        NAME("Name"), RADIO("Radio settings"), POSITION("Position"), OTHER("Sharing, receipts and path hash size"),
        AUTO_ADD("Automatic contact adding"), CHANNELS("Channels"), REGION("Region"), CONTACTS("Contacts"), PRIVATE_KEY("Identity (private key)");
        companion object { val DEFAULT = setOf(NAME, RADIO, OTHER, AUTO_ADD, CHANNELS, REGION) }
    }

    fun exportConfig(region: String?, parts: Set<BackupPart> = BackupPart.DEFAULT, privateKey: ByteArray? = null): String {
        val me = selfInfo.value ?: error("Not connected yet")
        val st = _settings.value
        val o = org.json.JSONObject().put("format", "highbridge-meshcore-config").put("v", 2)
        if (BackupPart.NAME in parts) o.put("name", me.name)
        if (BackupPart.RADIO in parts) o.put("freq_khz", me.freqKhz).put("bw_hz", me.bwHz).put("sf", me.sf).put("cr", me.cr).put("tx_power_dbm", me.txPower)
        if (BackupPart.POSITION in parts && (me.lat != 0.0 || me.lon != 0.0)) o.put("lat", me.lat).put("lon", me.lon).put("advert_loc", me.advertLocShare)
        if (BackupPart.OTHER in parts) {
            o.put("manual_add", me.manualAddContacts).put("telemetry_base", me.telemetryBase).put("telemetry_loc", me.telemetryLoc)
                .put("telemetry_env", me.telemetryEnv).put("multi_acks", me.multiAcks)
            st.device?.pathHashMode?.let { o.put("path_hash_mode", it) }
        }
        if (BackupPart.AUTO_ADD in parts) st.autoAdd?.let { o.put("autoadd_config", it.config).put("autoadd_max_hops", it.maxHops) }
        if (BackupPart.REGION in parts && !region.isNullOrBlank()) o.put("region", region)
        if (BackupPart.CHANNELS in parts) {
            val chans = org.json.JSONArray()
            synchronized(channelInfo) { channelInfo.values.filter { it.name.isNotBlank() } }.forEach { c ->
                chans.put(org.json.JSONObject().put("idx", c.idx).put("name", c.name).put("secret_hex", MC.hex(c.secret)))
            }
            o.put("channels", chans)
        }
        if (BackupPart.CONTACTS in parts) {
            val list = org.json.JSONArray()
            _contacts.value.values.forEach { c ->
                list.put(org.json.JSONObject().put("public_key", MC.hex(c.publicKey)).put("name", c.name).put("type", c.type).put("flags", c.flags)
                    .put("lat", c.lat).put("lon", c.lon).put("last_advert", c.lastAdvert))
            }
            o.put("contacts", list)
        }
        if (BackupPart.PRIVATE_KEY in parts && privateKey != null) o.put("private_key_hex", MC.hex(privateKey))
        return o.toString(2)
    }

    /** The parts a backup file holds, so the app can ask which to load. */
    fun backupParts(json: String): Set<BackupPart> = runCatching {
        val o = org.json.JSONObject(json)
        buildSet {
            if (o.has("name")) add(BackupPart.NAME); if (o.has("freq_khz")) add(BackupPart.RADIO); if (o.has("lat")) add(BackupPart.POSITION)
            if (o.has("manual_add") || o.has("path_hash_mode")) add(BackupPart.OTHER); if (o.has("autoadd_config")) add(BackupPart.AUTO_ADD)
            if (o.has("channels")) add(BackupPart.CHANNELS); if (o.has("region")) add(BackupPart.REGION)
            if (o.has("contacts")) add(BackupPart.CONTACTS); if (o.has("private_key_hex")) add(BackupPart.PRIVATE_KEY)
        }
    }.getOrDefault(emptySet())

    /**
     * Applies a config made by [exportConfig] (only the [parts] asked for). Returns the region it named, if any, so the app
     * can apply that too. Loading a private key restarts nothing, but the radio takes on that identity.
     */
    suspend fun importConfig(json: String, includePosition: Boolean = false, parts: Set<BackupPart>? = null): Result<String?> = runCatching {
        val o = org.json.JSONObject(json)
        require(o.optString("format") == "highbridge-meshcore-config") { "That isn't a Highbridge MeshCore config file" }
        fun want(p: BackupPart) = parts?.contains(p) ?: (p != BackupPart.PRIVATE_KEY && p != BackupPart.CONTACTS && (p != BackupPart.POSITION || includePosition))
        if (want(BackupPart.NAME)) o.optString("name").takeIf { it.isNotBlank() }?.let { ok(command(MC.setAdvertName(it)), "Name") }
        if (want(BackupPart.RADIO) && o.has("freq_khz")) {
            setRadio(o.getInt("freq_khz"), o.getInt("bw_hz"), o.getInt("sf"), o.getInt("cr"), null).getOrThrow()
            if (o.has("tx_power_dbm")) ok(command(MC.setTxPower(o.getInt("tx_power_dbm").coerceIn(-9, selfInfo.value?.maxTxPower?.takeIf { it > 0 } ?: 22))), "Transmit power")
        }
        if (want(BackupPart.POSITION) && o.has("lat")) {
            command(MC.setLatLon(o.getDouble("lat"), o.getDouble("lon")))
            if (o.has("advert_loc")) setOtherParams(advertLocShare = o.getBoolean("advert_loc")).getOrThrow()
        }
        if (want(BackupPart.OTHER) && o.has("manual_add")) {
            setOtherParams(manualAddContacts = o.getBoolean("manual_add"), telemetryBase = o.optInt("telemetry_base"), telemetryLoc = o.optInt("telemetry_loc"),
                telemetryEnv = o.optInt("telemetry_env"), multiAcks = o.optInt("multi_acks")).getOrThrow()
        }
        if (want(BackupPart.OTHER) && o.has("path_hash_mode") && firmware >= 10) setPathHashMode(o.getInt("path_hash_mode")).getOrThrow()
        if (want(BackupPart.AUTO_ADD) && o.has("autoadd_config")) setAutoAdd(o.getInt("autoadd_config"), o.optInt("autoadd_max_hops")).getOrThrow()
        if (want(BackupPart.CHANNELS)) {
            val chans = o.optJSONArray("channels") ?: org.json.JSONArray()
            for (i in 0 until chans.length()) {
                val c = chans.getJSONObject(i)
                val idx = c.getInt("idx"); if (idx >= maxChannels) continue
                ok(command(MC.setChannel(idx, c.getString("name"), MC.unhex(c.getString("secret_hex")))), "Channel ${c.getString("name")}")
            }
        }
        if (want(BackupPart.CONTACTS)) {
            val list = o.optJSONArray("contacts") ?: org.json.JSONArray()
            for (i in 0 until list.length()) {
                val c = list.getJSONObject(i)
                val key = MC.unhex(c.getString("public_key")).takeIf { it.size == MC.PUB_KEY_SIZE } ?: continue
                val contact = MC.Contact(key, c.optInt("type", MC.ADV_TYPE_CHAT), c.optInt("flags"), 0xFF, ByteArray(MC.MAX_PATH_SIZE),
                    c.optString("name").take(31), c.optInt("last_advert"), c.optDouble("lat", 0.0), c.optDouble("lon", 0.0))
                runCatching { command(MC.updateContactHops(contact, null)) }
            }
            refreshContacts()
        }
        if (want(BackupPart.PRIVATE_KEY) && o.has("private_key_hex")) importPrivateKey(MC.unhex(o.getString("private_key_hex"))).getOrThrow()
        refreshChannels(); refreshSelf(); runCatching { loadSettings() }
        o.optString("region").takeIf { it.isNotBlank() && want(BackupPart.REGION) }
    }

    /** Your own contact as a link the MeshCore app and Highbridge can import. */
    fun myContactUri(): String? = selfInfo.value?.let { MC.contactUri(it.name, it.publicKey, 1) }

    /** How the radio is attached ("USB", "Wi-Fi" or "Bluetooth") and the link's name. */
    val connectedBy: String get() = "${link.transport} · ${link.name}"
    /** Channels in use on the radio. */
    fun channelsUsed(): Int = synchronized(channelInfo) { channelInfo.values.count { it.name.isNotBlank() } }

    /** Adds a contact from a meshcore://contact/add link (it floods until a path is learned). */
    suspend fun importContact(uri: String): Result<String> = runCatching {
        val c = MC.parseContactUri(uri) ?: error("That isn't a MeshCore contact code")
        val r = command(MC.updateContactPath(c, null))
        check(r[0].toInt() == MC.RESP_OK) { "Radio refused the contact" }
        refreshContacts()
        c.name
    }
    /** Every contact on the radio as a JSON file ([MC.ContactsJson]). */
    fun exportContacts(): String = MC.ContactsJson.write(contacts.value.values)

    /**
     * Adds the contacts in a JSON file that the radio doesn't have yet. Returns how many were added and how many
     * it already had; stops early, keeping what it added, if the radio's contact list fills up.
     */
    suspend fun importContacts(json: String): Result<Pair<Int, Int>> = runCatching {
        val list = MC.ContactsJson.read(json)
        require(list.isNotEmpty()) { "No contacts found in that file" }
        val have = contacts.value.values.map { MC.hex(it.publicKey) }.toSet()
        var added = 0; var known = 0
        for (c in list) {
            if (MC.hex(c.publicKey) in have) { known++; continue }
            val r = command(MC.updateContactPath(c, null))
            if (r.isEmpty() || r[0].toInt() != MC.RESP_OK) { if (added == 0) error("Radio refused the contacts (its list may be full)") else break }
            added++
        }
        refreshContacts()
        added to known
    }

    private fun sent(r: ByteArray, what: String) = check(r.isNotEmpty() && r[0].toInt() == MC.RESP_SENT) { MC.errorText(r, what) }
    suspend fun login(id: String, password: String) = runCatching { command(MC.login(prefixOf(id), password)).also { sent(it, "Login") } }
    suspend fun requestStatus(id: String) = runCatching { command(MC.statusRequest(prefixOf(id))).also { sent(it, "Status") } }
    suspend fun remoteCli(id: String, cmd: String) = runCatching { command(MC.remoteCli(prefixOf(id).copyOf(6), cmd, remoteStamp())).also { sent(it, "Command") } }

    /** A timestamp newer than the last one sent to a repeater: one that isn't is taken as a repeat and ignored. */
    private fun remoteStamp(): Int = synchronized(tsLock) { maxOf(stamp(), lastRemoteTs + 1).also { lastRemoteTs = it } }

    /**
     * Runs one command on a repeater, room server or sensor you're logged in to and returns its answer, or null if none
     * came back in time. One at a time, so each answer is matched to its question.
     */
    suspend fun remoteAsk(id: String, cmd: String): String? = remoteLock.withLock {
        val key = prefixOf(id); val prefix = MC.hex(key, 6)
        coroutineScope {
            val answer = async(start = CoroutineStart.UNDISPATCHED) { _cliReplies.first { it.first == prefix }.second }
            val r = runCatching { command(MC.remoteCli(key.copyOf(6), cmd, remoteStamp())) }.getOrElse { answer.cancel(); throw it }
            if (r[0].toInt() != MC.RESP_SENT) { answer.cancel(); error(MC.errorText(r, "Command")) }
            val got = withTimeoutOrNull(waitFor(r) + minAckWaitMs) { answer.await() }
            if (got == null) answer.cancel()
            got
        }
    }

    /** "get x" on a repeater: the value after "> ", or null if it didn't answer or doesn't have that setting. */
    suspend fun remoteGet(id: String, name: String): String? = remoteAsk(id, "get $name")?.trim()
        ?.takeIf { it.startsWith(">") }?.removePrefix(">")?.trim()

    /** "set x y" on a repeater; fails with the repeater's own words when it refuses. */
    suspend fun remoteSet(id: String, command: String, what: String): Result<String> = runCatching {
        val r = remoteAsk(id, command)?.trim() ?: error("$what: no answer. Log in again, or try once more.")
        check(!r.startsWith("Err", true) && !r.startsWith("unknown", true) && !r.startsWith("Unknown", true)) { "$what: $r" }
        r
    }

    /** Sends a binary request (status, access list…) and waits for its answer. */
    private suspend fun binaryAsk(id: String, data: ByteArray): ByteArray? = remoteLock.withLock {
        val key = prefixOf(id)
        coroutineScope {
            val r = command(MC.binaryRequest(key, data))
            check(r[0].toInt() == MC.RESP_SENT && r.size >= 6) { MC.errorText(r, "Request") }
            val tag = ByteBuffer.wrap(r, 2, 4).order(ByteOrder.LITTLE_ENDIAN).int
            withTimeoutOrNull(waitFor(r) + minAckWaitMs) { _binaryReplies.first { it.first == tag }.second }
        }
    }

    /** Who may log in to a repeater or room server (admins only): key prefix and role (1 read only, 2 read and write, 3 admin). */
    suspend fun accessList(id: String): Result<List<Pair<String, Int>>> = runCatching {
        val rnd = ByteArray(4).also { java.util.Random().nextBytes(it) }
        val d = binaryAsk(id, byteArrayOf(MC.REQ_ACCESS_LIST.toByte(), 0, 0) + rnd) ?: error("No answer. Only admins can read the access list.")
        MC.parseAccessList(d)
    }

    /** Repeaters this repeater hears directly, newest first. */
    suspend fun neighbours(id: String): Result<List<MC.Neighbour>> = runCatching {
        MC.parseNeighbours(remoteAsk(id, "neighbors") ?: error("No answer from the repeater"))
    }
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

    /** Deletes contacts from the radio: every one, or all but favorites. Returns how many went. */
    suspend fun purgeContacts(keepFavorites: Boolean): Result<Int> = runCatching {
        var n = 0
        _contacts.value.values.filter { !keepFavorites || it.flags and MC.CONTACT_FAVORITE == 0 }.forEach { c ->
            if (runCatching { command(MC.removeContact(c.publicKey)) }.getOrNull()?.get(0)?.toInt() == MC.RESP_OK) n++
        }
        refreshContacts()
        n
    }
    suspend fun reboot() = runCatching { link.send(MC.reboot()) }
}
