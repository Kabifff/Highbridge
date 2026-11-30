// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.highbridge.app.aprs.AprsFormat
import org.highbridge.app.aprs.AprsRadio
import org.highbridge.app.data.NotifySettings
import org.highbridge.app.pro.Geo
import org.highbridge.app.pro.WordPredictor
import org.highbridge.feature.bridge.BridgeMode
import org.highbridge.feature.bridge.BridgeRule
import org.highbridge.feature.bridge.BridgeStats
import org.highbridge.feature.bridge.MeshBridgeEngine
import org.highbridge.core.protocol.ConnectionState
import org.highbridge.core.protocol.EncryptedChannel
import org.highbridge.core.protocol.MeshNode
import org.highbridge.core.protocol.MeshPacket
import org.highbridge.core.protocol.MeshPayload
import org.highbridge.core.protocol.MeshRadio
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.core.protocol.RadioEvent
import org.highbridge.core.protocol.StPaulQuickJoin
import org.highbridge.core.protocol.link.StreamLink
import org.highbridge.core.protocol.link.TcpStreamLink
import org.highbridge.protocol.meshcore.MeshCoreLink
import org.highbridge.protocol.meshcore.MeshCoreRadio
import org.highbridge.protocol.meshtastic.MeshtasticLink
import org.highbridge.protocol.meshtastic.MeshtasticRadio
import org.highbridge.protocol.meshtastic.MeshtasticSerialLink
import java.time.LocalTime

/** How to reach a radio. */
sealed interface LinkSpec {
    val label: String
    data class Usb(val port: String, val protocol: ProtocolType?, override val label: String, val baud: Int = 115_200) : LinkSpec
    data class Tcp(val host: String, val port: Int, val protocol: ProtocolType, override val label: String = "$host:$port") : LinkSpec
    data class Ble(val id: String, val protocol: ProtocolType, override val label: String, val pin: String = "") : LinkSpec
    /** APRS over the internet only (APRS-IS). */
    data object AprsInternet : LinkSpec { override val label = "APRS-IS (internet)" }
}

data class NodePosition(val lat: Double, val lon: Double, val timeMs: Long)

/** Everything the window shows: connected radios, chats, nodes and the bridge. */
class Hub(val store: Store, private val scope: CoroutineScope, private val notify: (title: String, text: String, conv: String) -> Unit) {
    private val _radios = MutableStateFlow<Map<ProtocolType, MeshRadio>>(emptyMap())
    val radios: StateFlow<Map<ProtocolType, MeshRadio>> = _radios.asStateFlow()
    private val radioJobs = mutableMapOf<ProtocolType, List<Job>>()
    private val radioLinks = mutableMapOf<ProtocolType, AutoCloseable>()
    /** The COM port each USB radio is on, so the firmware tools can free the port before flashing. */
    private val usbPorts = mutableMapOf<ProtocolType, String>()

    private val _states = MutableStateFlow<Map<ProtocolType, ConnectionState>>(emptyMap())
    val states: StateFlow<Map<ProtocolType, ConnectionState>> = _states.asStateFlow()
    private val _nodes = MutableStateFlow<Map<String, MeshNode>>(emptyMap())
    /** Every node heard, keyed "PROTOCOL:id". */
    val nodes: StateFlow<Map<String, MeshNode>> = _nodes.asStateFlow()
    private val _positions = MutableStateFlow<Map<String, NodePosition>>(emptyMap())
    val positions: StateFlow<Map<String, NodePosition>> = _positions.asStateFlow()
    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> = _log.asStateFlow()
    private val _busy = MutableStateFlow<String?>(null)
    /** What the app is connecting to right now, if anything. */
    val busy: StateFlow<String?> = _busy.asStateFlow()
    private val connectLock = Mutex()
    private var connectToken = 0
    private val packetLock = Mutex()

    /** The chat currently open in the window, so it doesn't notify. */
    @Volatile var openChat: String? = null
    @Volatile var windowFocused: Boolean = true

    val predictor = WordPredictor.seeded()

    private var bridge: MeshBridgeEngine? = null
    private var bridgeJob: Job? = null
    private val _bridgeStats = MutableStateFlow(BridgeStats())
    val bridgeStats: StateFlow<BridgeStats> = _bridgeStats.asStateFlow()

    init {
        store.messages.value.values.flatten().filter { it.mine }.takeLast(400).forEach { predictor.learn(it.text) }
    }

    fun log(line: String) {
        val t = LocalTime.now().withNano(0)
        _log.update { (it + "$t  $line").takeLast(500) }
    }

    fun radio(p: ProtocolType) = _radios.value[p]

    // ---------- Connecting ----------

    suspend fun connect(spec: LinkSpec): Result<Unit> = runCatching {
        connectLock.withLock {
            val token = ++connectToken
            _busy.value = spec.label
            try {
                when (spec) {
                    is LinkSpec.Usb -> {
                        val proto = spec.protocol ?: run {
                            log("Checking which radio is on ${spec.port}…")
                            SerialPorts.detect(spec.port, spec.baud)
                                ?: error("No Meshtastic or MeshCore radio answered on ${spec.port}. Pick the type by hand, or check that a companion (not repeater) firmware is installed.")
                        }
                        val stream = SerialStream(spec.port, spec.baud, spec.label)
                        when (proto) {
                            ProtocolType.MESHTASTIC -> attachMeshtastic(MeshtasticSerialLink(stream), stream)
                            ProtocolType.MESHCORE -> attachMeshCore(stream, isSerial = true)
                            ProtocolType.APRS -> attach(aprsRadio(stream, spec.label), stream)
                            else -> error("Not supported over USB")
                        }
                        usbPorts[proto] = spec.port
                        remember(SavedLink("usb", proto.name, spec.port, spec.label, baud = spec.baud))
                    }
                    is LinkSpec.Tcp -> {
                        val stream = TcpStreamLink(spec.host, spec.port)
                        when (spec.protocol) {
                            ProtocolType.MESHTASTIC -> attachMeshtastic(MeshtasticSerialLink(stream), stream)
                            ProtocolType.MESHCORE -> attachMeshCore(stream, isSerial = true)
                            ProtocolType.APRS -> attach(aprsRadio(stream, spec.label), stream)
                            else -> error("Not supported over the network")
                        }
                        remember(SavedLink("tcp", spec.protocol.name, "${spec.host}:${spec.port}", spec.label))
                    }
                    is LinkSpec.Ble -> {
                        if (!BleHelper.isWindows) error("Bluetooth needs Windows 10 or 11")
                        when (spec.protocol) {
                            ProtocolType.MESHTASTIC -> { val l = MeshtasticWinBleLink(spec.id, spec.label, spec.pin); attachMeshtastic(l, AutoCloseable { l.close() }) }
                            ProtocolType.MESHCORE -> attachMeshCore(NusWinBleStream(spec.id, spec.label, spec.pin), isSerial = false)
                            else -> error("Not supported over Bluetooth")
                        }
                        remember(SavedLink("ble", spec.protocol.name, spec.id, spec.label))
                    }
                    LinkSpec.AprsInternet -> {
                        attach(aprsRadio(null, null), null)
                        remember(SavedLink("aprs-is", ProtocolType.APRS.name, "-", spec.label))
                    }
                }
            } finally {
                if (connectToken == token) _busy.value = null
            }
        }
    }.onFailure { log("Couldn't connect to ${spec.label}: ${it.message}") }

    fun specFor(s: SavedLink): LinkSpec? {
        val p = runCatching { ProtocolType.valueOf(s.protocol) }.getOrNull() ?: return null
        return when (s.kind) {
            "usb" -> LinkSpec.Usb(s.address, p, s.label, s.baud ?: 115_200)
            "tcp" -> s.address.substringBeforeLast(':').let { h -> LinkSpec.Tcp(h, s.address.substringAfterLast(':').toIntOrNull() ?: return null, p, s.label) }
            "ble" -> LinkSpec.Ble(s.address, p, s.label) // Windows keeps the pairing, so no PIN is needed again
            "aprs-is" -> LinkSpec.AprsInternet
            else -> null
        }
    }

    private fun remember(link: SavedLink) = store.updateSettings { s -> s.copy(recent = (listOf(link) + s.recent.filter { it.key != link.key }).take(8)) }

    fun forget(link: SavedLink) = store.updateSettings { s -> s.copy(recent = s.recent.filter { it.key != link.key }) }

    private suspend fun attachMeshtastic(link: MeshtasticLink, closer: AutoCloseable) {
        attach(MeshtasticRadio(link), AutoCloseable { link.close(); runCatching { closer.close() } })
    }

    private suspend fun attachMeshCore(stream: StreamLink, isSerial: Boolean) {
        attach(MeshCoreRadio(MeshCoreLink(stream, isSerial)), stream)
    }

    private fun aprsRadio(tnc: StreamLink?, name: String?): AprsRadio {
        val call = store.settings.value.aprsCall.trim()
        require(AprsFormat.isCallsign(call)) { "Set your amateur radio call sign in Settings → APRS first" }
        return AprsRadio({ aprsConfig(tnc == null) }, tnc, name)
    }

    private fun aprsConfig(internetOnly: Boolean): AprsRadio.Config {
        val s = store.settings.value
        return AprsRadio.Config(s.aprsCall.trim().uppercase(), s.aprsSymbol, s.aprsComment,
            s.aprsPath.split(',').map { it.trim().uppercase() }.filter { it.isNotEmpty() },
            internetOnly, s.aprsIsHost, s.aprsRadiusKm, { home() })
    }

    /** Your fixed position from Settings (a desktop has no GPS), rounded if you asked for that. */
    fun home(): Pair<Double, Double>? {
        val s = store.settings.value
        val lat = s.homeLat ?: return null
        val lon = s.homeLon ?: return null
        return Geo.fuzz(lat, lon, s.sharePrecisionM)
    }

    private suspend fun attach(radio: MeshRadio, closer: AutoCloseable?) {
        val p = radio.protocol
        disconnect(p)
        log("Connecting ${label(p)}…")
        val jobs = mutableListOf<Job>()
        jobs += scope.launch { radio.connectionState.collect { st -> _states.update { it + (p to st) } } }
        jobs += scope.launch { radio.incomingPackets.collect { runCatching { onPacket(radio, it) } } }
        jobs += scope.launch { radio.events.collect { runCatching { onEvent(it) } } }
        jobs += scope.launch {
            radio.discoveredNodes.collect { list ->
                _nodes.update { m -> m.filterKeys { !it.startsWith("${p.name}:") } + list.associateBy { "${p.name}:${it.id}" } }
                list.forEach { n ->
                    if (n.latitude != null && n.longitude != null && (n.latitude != 0.0 || n.longitude != 0.0))
                        _positions.update { it + ("${p.name}:${n.id}" to NodePosition(n.latitude!!, n.longitude!!, n.lastHeardMs)) }
                }
            }
        }
        radioJobs[p] = jobs
        closer?.let { radioLinks[p] = it }
        _radios.update { it + (p to radio) }
        val result = radio.connect("")
        if (result.isFailure) {
            disconnect(p)
            throw result.exceptionOrNull()!!
        }
        log("${label(p)} connected")
        afterConnect(radio)
    }

    private suspend fun afterConnect(radio: MeshRadio) {
        val s = store.settings.value
        if (radio.protocol != ProtocolType.APRS && s.longName.isNotBlank()) {
            val current = _nodes.value["${radio.protocol.name}:${radio.myNodeId.value}"]?.longName
            if (current != null && current != s.longName) {
                radio.setOwnerName(s.longName, shortNameFor(s)).onSuccess { log("${label(radio.protocol)}: name set to ${s.longName}") }
            }
        }
    }

    suspend fun disconnect(p: ProtocolType) {
        if (bridge != null && p in setOf(ProtocolType.MESHTASTIC, ProtocolType.MESHCORE)) stopBridge()
        val r = _radios.value[p]
        _radios.update { it - p }
        radioJobs.remove(p)?.forEach { it.cancel() }
        runCatching { r?.disconnect() }
        runCatching { radioLinks.remove(p)?.close() }
        usbPorts.remove(p)
        _states.update { it - p }
        _nodes.update { m -> m.filterKeys { !it.startsWith("${p.name}:") } }
        _positions.update { m -> m.filterKeys { !it.startsWith("${p.name}:") } }
        if (r != null) log("${label(p)} disconnected")
    }

    /** Which connected radio, if any, is on [port]. */
    fun radioOnPort(port: String): ProtocolType? = usbPorts.entries.firstOrNull { it.value.equals(port, ignoreCase = true) }?.key

    /** Disconnects the radio using [port] so the firmware tools can open it. Returns that radio's name, or null if none was. */
    suspend fun releasePort(port: String): String? {
        val p = radioOnPort(port) ?: return null
        disconnect(p)
        kotlinx.coroutines.delay(600)
        return label(p)
    }

    suspend fun disconnectAll() { _radios.value.keys.toList().forEach { disconnect(it) } }

    // ---------- Messages ----------

    private suspend fun onPacket(radio: MeshRadio, pk: MeshPacket) {
        val text = (pk.payload as? MeshPayload.Text)?.body ?: return
        val p = pk.protocol
        val conv = if (pk.toNodeId == null) "${p.name}:ch:${pk.channelIndex}" else "${p.name}:dm:${pk.fromNodeId}"
        if (pk.fromNodeId == radio.myNodeId.value && !pk.isBridged) return
        val name = _nodes.value["${p.name}:${pk.fromNodeId}"]?.longName?.takeIf { it.isNotBlank() } ?: pk.fromShortName.ifBlank { pk.fromNodeId }
        val msg = ChatMsg(pk.packetId.ifBlank { "rx-${System.nanoTime()}" }, conv, pk.fromNodeId, name, text, pk.timestampMs, false, bridged = pk.isBridged)
        // Decide from the state after the update: a losing StateFlow CAS retry must not notify.
        packetLock.withLock {
            val wasStored = store.messages.value[conv].orEmpty().any { it.id == msg.id && it.fromId == msg.fromId }
            store.updateMessages { m ->
                val list = m[conv].orEmpty()
                if (list.any { it.id == msg.id && it.fromId == msg.fromId }) m else m + (conv to list + msg)
            }
            val isStored = store.messages.value[conv].orEmpty().any { it.id == msg.id && it.fromId == msg.fromId }
            if (isStored && !wasStored) maybeNotify(conv, name, text)
        }
    }

    private fun maybeNotify(conv: String, from: String, text: String) {
        if (conv == openChat && windowFocused) return
        val s = store.settings.value
        val isCh = NotifySettings.isChannel(conv)
        val level = s.notifyLevels[conv] ?: if (isCh) s.notify.defaultChannel else s.notify.defaultDm
        val kind = NotifySettings.kindForMessage(s.notify, isCh, level, isCh && mentionsMe(text), SOS.containsMatchIn(text)) ?: return
        val now = LocalTime.now()
        if (NotifySettings.quietFor(s.notify, kind, now.hour * 60 + now.minute)) return
        notify(if (isCh) "$from · ${chatTitle(conv)}" else from, text, conv)
    }

    private fun mentionsMe(text: String): Boolean {
        val names = listOf(store.settings.value.longName).filter { it.isNotBlank() }
        return names.any { n -> text.contains("@[$n]", true) || Regex("@" + Regex.escape(n) + "\\b", RegexOption.IGNORE_CASE).containsMatchIn(text) }
    }

    private fun onEvent(e: RadioEvent) {
        when (e) {
            is RadioEvent.Ack -> store.updateMessages { m ->
                m.mapValues { (_, list) -> list.map { if (it.mine && it.id == e.packetId) it.copy(status = if (e.delivered) "delivered" else "failed") else it } }
            }
            is RadioEvent.Position -> _positions.update { it + ("${e.protocol.name}:${e.nodeId}" to NodePosition(e.lat, e.lon, e.timeMs)) }
            is RadioEvent.Log -> if (e.line.isNotBlank()) log("${e.protocol.shortTag}: ${e.line.take(300)}")
            is RadioEvent.NodeUpdated -> _nodes.update { it + ("${e.protocol.name}:${e.node.id}" to e.node) }
            else -> {}
        }
    }

    /** Sends [text] to a chat. Returns the error message, or null when it went out. */
    suspend fun send(conv: String, text: String): String? {
        val body = text.trim()
        if (body.isEmpty()) return null
        val p = runCatching { ProtocolType.valueOf(conv.substringBefore(':')) }.getOrNull() ?: return "Unknown chat"
        val radio = radio(p) ?: return "Connect a ${label(p)} radio first"
        val isCh = conv.contains(":ch:")
        val channel = if (isCh) conv.substringAfterLast(':').toIntOrNull() ?: 0 else 0
        val to = if (isCh) null else conv.substringAfter(":dm:")
        val tmpId = "tx-${System.nanoTime()}"
        val me = store.settings.value.longName.ifBlank { "Me" }
        store.updateMessages { m -> m + (conv to m[conv].orEmpty() + ChatMsg(tmpId, conv, "me", me, body, System.currentTimeMillis(), true, "sending")) }
        predictor.learn(body)
        val r = radio.sendText(channel, body, to)
        store.updateMessages { m ->
            m.mapValues { (_, list) -> list.map { msg -> if (msg.id == tmpId) r.fold({ id -> msg.copy(id = id.ifBlank { tmpId }, status = "sent") }, { msg.copy(status = "failed") }) else msg } }
        }
        return r.exceptionOrNull()?.message?.let { "Not sent: $it" }
    }

    fun markRead(conv: String) {
        val last = store.messages.value[conv]?.lastOrNull()?.timeMs ?: return
        if ((store.settings.value.lastRead[conv] ?: 0) < last) store.updateSettings { it.copy(lastRead = it.lastRead + (conv to last)) }
    }

    fun unread(conv: String): Int {
        val since = store.settings.value.lastRead[conv] ?: 0
        return store.messages.value[conv].orEmpty().count { !it.mine && it.timeMs > since }
    }

    fun deleteChat(conv: String) = store.updateMessages { it - conv }

    fun chatTitle(conv: String): String {
        val p = runCatching { ProtocolType.valueOf(conv.substringBefore(':')) }.getOrNull()
        return if (conv.contains(":ch:")) {
            val idx = conv.substringAfterLast(':').toIntOrNull() ?: 0
            val name = p?.let { radio(it)?.channels?.value?.firstOrNull { c -> c.index == idx }?.name }?.takeIf { it.isNotBlank() }
            name ?: if (idx == 0) (if (p == ProtocolType.MESHCORE) "Public" else if (p == ProtocolType.APRS) "APRS" else "Primary") else "Channel $idx"
        } else {
            val id = conv.substringAfter(":dm:")
            _nodes.value["${p?.name}:$id"]?.longName?.takeIf { it.isNotBlank() }
                ?: store.messages.value[conv]?.lastOrNull { !it.mine }?.fromName ?: id
        }
    }

    fun dmKey(p: ProtocolType, nodeId: String) = "${p.name}:dm:$nodeId"

    // ---------- Settings that touch radios ----------

    private fun shortNameFor(s: Settings) = s.shortName.ifBlank { s.longName.filter { it.isLetterOrDigit() }.take(4) }.ifBlank { "HB" }

    suspend fun applyName(): List<Pair<Boolean, String>> {
        val s = store.settings.value
        if (s.longName.isBlank()) return listOf(false to "Type a name first")
        return _radios.value.values.filter { it.protocol != ProtocolType.APRS }.map { r ->
            r.setOwnerName(s.longName, shortNameFor(s)).fold({ true to "${label(r.protocol)}: name set" }, { false to "${label(r.protocol)}: ${it.message}" })
        }.ifEmpty { listOf(true to "Saved. It will be set on each radio when it connects.") }
    }

    suspend fun sendPosition(): List<Pair<Boolean, String>> {
        val (lat, lon) = home() ?: return listOf(false to "Set your location in Settings first")
        return _radios.value.values.map { r -> r.sendPosition(lat, lon).fold({ true to "${label(r.protocol)}: position sent" }, { false to "${label(r.protocol)}: ${it.message}" }) }
            .ifEmpty { listOf(false to "Connect a radio first") }
    }

    /** Adds the Saint Paul channel and the local radio settings, channel first (a settings change can restart the radio). */
    suspend fun joinSaintPaul(): List<Pair<Boolean, String>> {
        val out = mutableListOf<Pair<Boolean, String>>()
        val mt = radio(ProtocolType.MESHTASTIC) as? MeshtasticRadio
        val mc = radio(ProtocolType.MESHCORE) as? MeshCoreRadio
        if (mt == null && mc == null) return listOf(false to "Connect a Meshtastic or MeshCore radio first")
        if (mt != null) {
            out += placeChannel(mt, StPaulQuickJoin.meshtasticChannel(), "Meshtastic", "West7th")
            val q = StPaulQuickJoin.meshtastic
            out += if (mt.usesLoRa(q.region.code, q.preset.code)) true to "Meshtastic: already on US · Medium Fast"
            else mt.applyLoRa(q).fold({ true to "Meshtastic: set to US · Medium Fast (the radio restarts)" }, { false to "Meshtastic settings: ${it.message}" })
        }
        if (mc != null) {
            out += placeChannel(mc, StPaulQuickJoin.meshCoreChannel(), "MeshCore", "West Seventh")
            out += mc.applyPreset(StPaulQuickJoin.meshCore, 22).fold({ true to "MeshCore: set to USA / Canada" }, { false to "MeshCore settings: ${it.message}" })
        }
        return out
    }

    private suspend fun placeChannel(radio: MeshRadio, c: EncryptedChannel, label: String, name: String): Pair<Boolean, String> {
        val existing = radio.channels.value.firstOrNull { it.name == c.name }
        if (existing != null) return true to "$label: $name channel already on the radio (slot ${existing.index})"
        return addChannel(c.copy(slotIndex = EncryptedChannel.AUTO_SLOT)).fold({ true to it }, { false to "$label channel: ${it.message}" })
    }

    // ---------- Channels ----------

    /** The key of the channel in [index] on the connected radio, for sharing. */
    fun channelKey(p: ProtocolType, index: Int): ByteArray? = when (val r = radio(p)) {
        is MeshtasticRadio -> r.channelKey(index)
        is MeshCoreRadio -> r.channelSecret(index)
        else -> null
    }

    /** A link that adds the channel in [index] in the official apps (and Highbridge). */
    fun channelLink(p: ProtocolType, index: Int): String? {
        val name = radio(p)?.channels?.value?.firstOrNull { it.index == index }?.name ?: return null
        val key = channelKey(p, index) ?: return null
        return when (val r = radio(p)) {
            is MeshtasticRadio -> ChannelLinks.meshtasticUrl(name, key, r.currentLora)
            is MeshCoreRadio -> ChannelLinks.meshCoreUri(name, key)
            else -> null
        }
    }

    /**
     * Adds [c] in the next free slot (or the slot it names) on the connected radio of its kind. Returns what
     * happened in plain words. A channel with the same name and key that's already there isn't added twice.
     */
    suspend fun addChannel(c: EncryptedChannel): Result<String> = runCatching {
        val p = c.protocol
        val radio = radio(p) ?: error("Connect a ${label(p)} radio first")
        val shown = c.name.ifBlank { if (p == ProtocolType.MESHTASTIC) "Default" else "Channel" }
        val key = c.rawKeyBytes()
        radio.channels.value.firstOrNull { it.name == c.name && channelKey(p, it.index)?.contentEquals(key) == true }?.let {
            return@runCatching "${label(p)}: $shown is already on the radio (slot ${it.index})"
        }
        val used = radio.channels.value.map { it.index }.toSet()
        val slot = when {
            c.slotIndex != EncryptedChannel.AUTO_SLOT -> c.slotIndex
            radio is MeshCoreRadio -> radio.freeChannelSlot()
            else -> (1..EncryptedChannel.maxSlot(p)).firstOrNull { it !in used }
        } ?: error("All of the radio's channel slots are in use. Remove one first.")
        radio.applyChannel(c.copy(slotIndex = slot)).getOrThrow()
        log("${label(p)}: added channel $shown in slot $slot")
        "${label(p)}: $shown added in slot $slot"
    }

    suspend fun removeChannel(p: ProtocolType, index: Int): Result<Unit> {
        val r = when (val radio = radio(p)) {
            is MeshtasticRadio -> radio.removeChannel(index)
            is MeshCoreRadio -> radio.removeChannel(index)
            else -> Result.failure(IllegalStateException("Connect a ${label(p)} radio first"))
        }
        r.onSuccess { log("${label(p)}: removed channel in slot $index") }
        return r
    }

    // ---------- Bridge ----------

    fun startBridge(): String? {
        val mt = radio(ProtocolType.MESHTASTIC) ?: return "Connect a Meshtastic radio first"
        val mc = radio(ProtocolType.MESHCORE) ?: return "Connect a MeshCore radio first"
        stopBridge()
        val s = store.settings.value
        val engine = MeshBridgeEngine(mapOf(ProtocolType.MESHTASTIC to mt, ProtocolType.MESHCORE to mc), scope)
        engine.setBridgeMode(BridgeMode.MESHTASTIC_MESHCORE)
        engine.updateRules(listOf(BridgeRule("mt-mc", ProtocolType.MESHTASTIC, s.bridgeChannelMt, ProtocolType.MESHCORE, s.bridgeChannelMc)))
        engine.start()
        bridge = engine
        bridgeJob = scope.launch { engine.stats.collect { _bridgeStats.value = it } }
        log("Bridge on: Meshtastic ${chatTitle("MESHTASTIC:ch:${s.bridgeChannelMt}")} ↔ MeshCore ${chatTitle("MESHCORE:ch:${s.bridgeChannelMc}")}")
        return null
    }

    fun stopBridge() {
        val b = bridge ?: return
        b.stop()
        bridgeJob?.cancel()
        bridge = null
        _bridgeStats.update { it.copy(isRunning = false, lastEvent = "Bridge stopped") }
        log("Bridge off")
    }

    companion object {
        private val SOS = Regex("""^(\[(MT|MC|RNS):[^\]]*]\s*)*SOS\b""")
        fun label(p: ProtocolType) = when (p) {
            ProtocolType.MESHTASTIC -> "Meshtastic"
            ProtocolType.MESHCORE -> "MeshCore"
            ProtocolType.RETICULUM -> "Reticulum"
            ProtocolType.APRS -> "APRS"
        }
    }
}
