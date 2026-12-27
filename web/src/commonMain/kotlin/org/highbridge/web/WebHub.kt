// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.web

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import org.highbridge.app.pro.BatteryTracker
import org.highbridge.app.pro.PowerSaving
import org.highbridge.app.ui.ChatRemoval
import org.highbridge.app.ui.Nicknames
import org.highbridge.core.protocol.SensorReading
import org.highbridge.web.compat.RadioThread
import org.highbridge.core.protocol.ChannelTitles
import org.highbridge.core.protocol.ConnectionState
import org.highbridge.core.protocol.EncryptedChannel
import org.highbridge.core.protocol.MeshChannel
import org.highbridge.core.protocol.MeshNode
import org.highbridge.core.protocol.MeshPacket
import org.highbridge.core.protocol.MeshPayload
import org.highbridge.core.protocol.MeshRadio
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.core.protocol.RadioEvent
import org.highbridge.core.protocol.StPaulQuickJoin
import org.highbridge.desktop.ChannelLinks
import org.highbridge.protocol.meshcore.MeshCoreRadio
import org.highbridge.protocol.meshtastic.MeshtasticRadio

/** How a connected radio is attached, for the radio cards. */
data class RadioInfo(val protocol: ProtocolType, val transport: String, val label: String, val whisperOS: Boolean)

/** Where a node last said it was, and when. */
data class NodePosition(val lat: Double, val lon: Double, val timeMs: Long)

/** A chat in the list: a radio channel or a private conversation. */
data class ChatSummary(val conv: String, val title: String, val protocol: ProtocolType, val isChannel: Boolean,
                       val last: ChatMsg?, val unread: Int, val onRadio: Boolean = false)

/** Everything the app shows: connected radios, chats, nodes. The browser and iPhone twin of the desktop app's Hub. */
class WebHub(val store: Store, private val scope: CoroutineScope) {
    private val _radios = MutableStateFlow<Map<ProtocolType, MeshRadio>>(emptyMap())
    val radios: StateFlow<Map<ProtocolType, MeshRadio>> = _radios.asStateFlow()
    private val _infos = MutableStateFlow<Map<ProtocolType, RadioInfo>>(emptyMap())
    val infos: StateFlow<Map<ProtocolType, RadioInfo>> = _infos.asStateFlow()
    private val _states = MutableStateFlow<Map<ProtocolType, ConnectionState>>(emptyMap())
    val states: StateFlow<Map<ProtocolType, ConnectionState>> = _states.asStateFlow()
    private val _nodes = MutableStateFlow<Map<String, MeshNode>>(emptyMap())
    /** Every node heard, keyed "PROTOCOL:id", with your own names for them in place of theirs. */
    val nodes: StateFlow<Map<String, MeshNode>> = combine(_nodes, store.settings.map { it.nicknames }.distinctUntilChanged()) { m, nicks ->
        if (nicks.isEmpty()) m else m.mapValues { (k, n) -> Nicknames.apply(n, nicks[k]) }
    }.stateIn(scope, SharingStarted.Eagerly, emptyMap())
    private val _positions = MutableStateFlow<Map<String, NodePosition>>(emptyMap())
    val positions: StateFlow<Map<String, NodePosition>> = _positions.asStateFlow()
    private val _telemetry = MutableStateFlow<Map<String, List<RadioEvent.Telemetry>>>(emptyMap())
    /** Each node's telemetry reports since the app opened, oldest first (the last 300). */
    val telemetry: StateFlow<Map<String, List<RadioEvent.Telemetry>>> = _telemetry.asStateFlow()
    private val _routes = MutableStateFlow<Map<String, RadioEvent.Route>>(emptyMap())
    /** The latest traceroute answer for each node. */
    val routes: StateFlow<Map<String, RadioEvent.Route>> = _routes.asStateFlow()
    /** The connected radios' own batteries, for the automatic power plan. */
    private val battery = BatteryTracker({ Browser.Storage.get("highbridge.battery.$it") }, { k, v -> Browser.Storage.set("highbridge.battery.$k", v) })
    private val powerGuard = PowerSaving.Guard()
    private val _channels = MutableStateFlow<Map<ProtocolType, List<MeshChannel>>>(emptyMap())
    val channels: StateFlow<Map<ProtocolType, List<MeshChannel>>> = _channels.asStateFlow()
    internal val _busy = MutableStateFlow<String?>(null)
    /** What the page is connecting to right now, if anything. */
    val busy: StateFlow<String?> = _busy.asStateFlow()
    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> = _log.asStateFlow()
    private val _toasts = MutableSharedFlow<String>(extraBufferCapacity = 16)
    /** Short messages for the snackbar. */
    val toasts: SharedFlow<String> = _toasts

    private val jobs = mutableMapOf<ProtocolType, List<Job>>()
    private val closers = mutableMapOf<ProtocolType, () -> Unit>()
    internal val connectLock = Mutex()
    /** The chat open on screen, so it counts as read. */
    var openChat: String? = null

    init {
        Reports.logTo { log(it) }
        // Low radio battery: switch that radio to its longest battery life plan, if you turned that on.
        scope.launch {
            battery.states.collect { all ->
                all.forEach { (key, st) ->
                    val radio = _radios.value.values.firstOrNull { "${it.protocol.name}:${it.myNodeId.value}" == key } ?: return@forEach
                    val s = store.settings.value
                    powerGuard.check(key, st, radio, s.radioGuard, s.radioGuardPct)?.let { msg -> log(msg); toast(msg) }
                }
            }
        }
    }

    /** Shows a short message. It goes in the activity log too, so a message that keeps coming back can be traced. */
    fun toast(text: String) { log("Shown: $text"); _toasts.tryEmit(text) }
    /** The activity log as text, with keys, email addresses and positions taken out, for copying or a bug report. */
    fun logText(last: Int = 300): String = _log.value.takeLast(last).joinToString("\n") { Reports.scrub(it) }
    fun clearLog() { _log.value = emptyList() }
    internal fun log(line: String) {
        println("Highbridge: $line")
        _log.update { (it + "${Browser.shortTime(Browser.nowMs())}  $line").takeLast(300) }
    }

    fun radio(p: ProtocolType): MeshRadio? = _radios.value[p]

    // ---------- Connecting ----------

    /** Takes over a radio the platform just connected (see WebConnect in the browser, IosConnect on iPhone). */
    internal suspend fun attach(radio: MeshRadio, info: RadioInfo, close: () -> Unit) {
        val p = radio.protocol
        if (_radios.value[p] != null) disconnect(p)
        _states.update { it + (p to ConnectionState.Connecting(info.label)) }
        // Listen first: a MeshCore radio hands over its waiting messages while it connects, and they aren't repeated.
        val listeners = listOf(
            scope.launch(start = CoroutineStart.UNDISPATCHED) { radio.incomingPackets.collect { pk -> runCatching { onPacket(radio, pk) } } },
            scope.launch(start = CoroutineStart.UNDISPATCHED) { radio.events.collect { e -> runCatching { onEvent(e) } } },
        )
        val r = radio.connect(info.label)
        if (r.isFailure) {
            listeners.forEach { it.cancel() }
            runCatching { radio.disconnect() }
            runCatching { close() }
            _states.update { it + (p to ConnectionState.Error(r.exceptionOrNull()?.message ?: "Connection failed")) }
            throw IllegalStateException(r.exceptionOrNull()?.message ?: "Connection failed")
        }
        closers[p] = close
        _radios.update { it + (p to radio) }
        _infos.update { it + (p to info.copy(whisperOS = info.whisperOS || isWhisperOS(radio))) }
        log("${label(p)} connected by ${info.transport}: ${info.label}")
        jobs[p] = listeners + listOf(
            scope.launch(start = CoroutineStart.UNDISPATCHED) { radio.connectionState.collect { s -> _states.update { it + (p to s) }; if (s is ConnectionState.Disconnected || s is ConnectionState.Error) onDropped(p, radio) } },
            scope.launch(start = CoroutineStart.UNDISPATCHED) { radio.discoveredNodes.collect { list -> mergeNodes(p, list) } },
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                radio.channels.collect { list ->
                    _channels.update { it + (p to list) }
                    // Remember each channel's name, so its chat keeps it when the radio is away.
                    val live = list.associate { "${p.name}:ch:${it.index}" to it.name }
                    if (ChannelTitles.learn(store.settings.value.channelTitles, live) != null)
                        store.updateSettings { s -> s.copy(channelTitles = ChannelTitles.learn(s.channelTitles, live) ?: s.channelTitles) }
                }
            },
        )
        val name = store.settings.value.name.trim()
        if (name.isNotEmpty()) scope.launch { delay(1_500); radio.setOwnerName(name, shortName(name)) }
    }

    private fun isWhisperOS(radio: MeshRadio): Boolean = radio.deviceInfo.value?.startsWith("WhisperOS", ignoreCase = true) == true

    private fun onDropped(p: ProtocolType, radio: MeshRadio) {
        if (_radios.value[p] !== radio) return
        log("${label(p)} disconnected")
        toast("${label(p)} radio disconnected")
        cleanup(p)
    }

    private suspend fun disconnectHere(p: ProtocolType) {
        val radio = _radios.value[p] ?: return
        cleanup(p)
        runCatching { radio.disconnect() }
        _states.update { it + (p to ConnectionState.Disconnected) }
        log("${label(p)} disconnected")
    }

    private fun cleanup(p: ProtocolType) {
        _radios.value[p]?.myNodeId?.value?.let { battery.drop("${p.name}:$it") }
        jobs.remove(p)?.forEach { it.cancel() }
        closers.remove(p)?.let { runCatching { it() } }
        _radios.update { it - p }
        _infos.update { it - p }
        _channels.update { it - p }
    }

    internal fun mergeNodes(p: ProtocolType, list: List<MeshNode>) {
        val me = _radios.value[p]?.myNodeId?.value
        _nodes.update { m -> m + list.filter { it.id != me }.associateBy { "${p.name}:${it.id}" } }
        val placed = list.filter { it.id != me && it.latitude != null && it.longitude != null }
        if (placed.isNotEmpty()) _positions.update { m ->
            m + placed.mapNotNull { n ->
                val k = "${p.name}:${n.id}"
                if (m[k]?.let { it.timeMs >= n.lastHeardMs } == true) null else k to NodePosition(n.latitude!!, n.longitude!!, n.lastHeardMs)
            }
        }
    }

    /** The node's own name, whatever you call it. */
    fun ownName(key: String): String? = _nodes.value[key]?.longName

    fun setNickname(key: String, nickname: String) = store.updateSettings { it.copy(nicknames = Nicknames.set(it.nicknames, key, nickname)) }

    /** The latest value of each sensor this node has reported. */
    fun latestReadings(key: String): List<SensorReading> =
        _telemetry.value[key].orEmpty().flatMap { it.readings }.associateBy { it.name }.values.toList()

    /** Stars or unstars a node; on Meshtastic the radio keeps the star too. */
    fun toggleFavorite(key: String) {
        val fav = key in store.settings.value.favorites
        store.updateSettings { it.copy(favorites = if (fav) it.favorites - key else it.favorites + key) }
        val p = protocolOf(key) ?: return
        (radio(p) as? MeshtasticRadio)?.let { mt -> scope.launch { mt.setFavoriteOnRadio(key.substringAfter(':'), !fav) } }
    }

    // ---------- Messages ----------

    private suspend fun onPacket(radio: MeshRadio, pk: MeshPacket) {
        val tp = pk.payload as? MeshPayload.Text ?: return
        val p = pk.protocol
        if (pk.fromNodeId == radio.myNodeId.value && !pk.isBridged) return
        val conv = if (pk.toNodeId == null) "${p.name}:ch:${pk.channelIndex}" else "${p.name}:dm:${pk.fromNodeId}"
        val name = _nodes.value["${p.name}:${pk.fromNodeId}"]?.longName?.takeIf { it.isNotBlank() } ?: pk.fromShortName.ifBlank { pk.fromNodeId }
        if (tp.emoji && tp.replyTo != null) { react(conv, tp.replyTo!!, tp.body, name); return }
        val id = pk.packetId.ifBlank { "rx-${Browser.nowMs()}-${(0..9999).random()}" }
        val msg = ChatMsg(id, conv, pk.fromNodeId, name, tp.body, pk.timestampMs, false, replyTo = tp.replyTo, hops = pk.hops)
        store.updateMessages { m ->
            val list = m[conv].orEmpty()
            if (list.any { it.id == msg.id && it.fromId == msg.fromId }) m else m + (conv to list + msg)
        }
        if (conv == openChat) markRead(conv)
    }

    private fun react(conv: String, targetId: String, emoji: String, who: String) = store.updateMessages { m ->
        m.mapValues { (k, list) -> if (k != conv) list else list.map { msg ->
            if (msg.id != targetId) msg else msg.copy(reactions = msg.reactions + (emoji to (msg.reactions[emoji].orEmpty() - who + who)))
        } }
    }

    internal fun onEvent(e: RadioEvent) {
        when (e) {
            is RadioEvent.Ack -> store.updateMessages { m ->
                m.mapValues { (_, list) -> list.map { if (it.mine && it.id == e.packetId) it.copy(status = if (e.delivered) "delivered" else "failed") else it } }
            }
            is RadioEvent.NodeUpdated -> _nodes.update { it + ("${e.protocol.name}:${e.node.id}" to e.node) }
            is RadioEvent.Position -> {
                val k = "${e.protocol.name}:${e.nodeId}"
                _positions.update { it + (k to NodePosition(e.lat, e.lon, e.timeMs)) }
                _nodes.update { m -> m[k]?.let { m + (k to it.copy(latitude = e.lat, longitude = e.lon)) } ?: m }
            }
            is RadioEvent.Telemetry -> {
                val k = "${e.protocol.name}:${e.nodeId}"
                _telemetry.update { m -> m + (k to (m[k].orEmpty() + e).takeLast(300)) }
                _nodes.update { m -> m[k]?.let { n -> m + (k to n.copy(batteryPct = e.batteryPct ?: n.batteryPct, voltage = e.voltage ?: n.voltage)) } ?: m }
                // The connected radio's own battery goes to the estimator.
                if (e.nodeId == _radios.value[e.protocol]?.myNodeId?.value && (e.voltage != null || e.batteryPct != null))
                    battery.add(k, Browser.nowMs(), e.voltage, e.batteryPct)
            }
            is RadioEvent.Route -> {
                _routes.update { it + ("${e.protocol.name}:${e.destId}" to e) }
                log("${e.protocol.shortTag}: route to ${e.destId}: ${e.hops.size} hop(s)")
            }
            is RadioEvent.Notice -> toast(e.text)
            is RadioEvent.Log -> if (e.line.isNotBlank()) log("${e.protocol.shortTag}: ${e.line.take(300)}")
            else -> {}
        }
    }

    /** Sends [text] to a chat. Returns a message for the person when it couldn't be sent. */
    private suspend fun sendHere(conv: String, text: String, replyTo: String? = null): String? {
        val body = text.trim()
        if (body.isEmpty()) return null
        val p = protocolOf(conv) ?: return "Unknown chat"
        val radio = radio(p) ?: return "Connect a ${label(p)} radio first"
        val isCh = conv.contains(":ch:")
        val channel = if (isCh) conv.substringAfterLast(':').toIntOrNull() ?: 0 else 0
        val to = if (isCh) null else conv.substringAfter(":dm:")
        val tmpId = "tx-${Browser.nowMs()}-${(0..9999).random()}"
        val me = store.settings.value.name.ifBlank { radio.myNodeId.value?.let { _nodes.value["${p.name}:$it"]?.longName } ?: "Me" }
        store.updateMessages { m -> m + (conv to m[conv].orEmpty() + ChatMsg(tmpId, conv, "me", me, body, Browser.nowMs(), true, "sending", replyTo = replyTo)) }
        val r = radio.sendText(channel, body, to, replyTo, false)
        store.updateMessages { m ->
            m.mapValues { (_, list) -> list.map { msg -> if (msg.id == tmpId) r.fold({ id -> msg.copy(id = id.ifBlank { tmpId }, status = "sent") }, { msg.copy(status = "failed") }) else msg } }
        }
        markRead(conv)
        return r.exceptionOrNull()?.message?.let { "Not sent: $it" }
    }

    /** Most bytes one message can carry on this chat's radio. */
    fun maxBytes(conv: String): Int = protocolOf(conv)?.let { radio(it)?.maxPayloadBytes } ?: 200

    fun markRead(conv: String) {
        val last = store.messages.value[conv]?.lastOrNull()?.timeMs ?: return
        if ((store.settings.value.lastRead[conv] ?: 0) < last) store.updateSettings { it.copy(lastRead = it.lastRead + (conv to last)) }
    }

    fun unread(conv: String, messages: Map<String, List<ChatMsg>> = store.messages.value, settings: Settings = store.settings.value): Int {
        val since = settings.lastRead[conv] ?: 0
        return messages[conv].orEmpty().count { !it.mine && it.timeMs > since }
    }

    fun deleteChat(conv: String) = store.updateMessages { it - conv }

    private suspend fun removeChatHere(conv: String, choice: ChatRemoval.Choice, onRadio: Boolean): Result<Unit> = runCatching {
        val leaves = ChatRemoval.leavesRadio(conv, onRadio)
        if (leaves && choice != ChatRemoval.Choice.CLEAR) {
            val p = protocolOf(conv) ?: error("Unknown chat")
            removeChannelHere(p, conv.substringAfterLast(':').toInt()).getOrThrow()
        }
        if (choice != ChatRemoval.Choice.LEAVE_KEEP) deleteChat(conv)
        else if (!leaves) {
            markRead(conv)
            val last = store.messages.value[conv]?.lastOrNull()?.timeMs ?: 0L
            store.updateSettings { it.copy(leftChats = ChatRemoval.leave(it.leftChats, conv, last)) }
        }
        if (choice == ChatRemoval.Choice.DELETE && conv in store.settings.value.leftChats) store.updateSettings { it.copy(leftChats = it.leftChats - conv) }
    }

    /** Channels of connected radios, then every chat with messages, newest first. */
    fun chatList(messages: Map<String, List<ChatMsg>>, settings: Settings, channels: Map<ProtocolType, List<MeshChannel>>): List<ChatSummary> {
        val convs = LinkedHashSet<String>()
        channels.forEach { (p, list) -> list.filter { it.name.isNotBlank() || it.index == 0 }.forEach { convs += "${p.name}:ch:${it.index}" } }
        val onRadio = convs.toSet()
        convs += messages.filterValues { it.isNotEmpty() }.keys
        return convs.mapNotNull { conv ->
            val p = protocolOf(conv) ?: return@mapNotNull null
            val last = messages[conv]?.lastOrNull()
            // A chat left with its messages kept stays off the list until a new message comes in.
            if (!ChatRemoval.shown(settings.leftChats, conv, last?.timeMs ?: 0L)) return@mapNotNull null
            ChatSummary(conv, chatTitle(conv), p, conv.contains(":ch:"), last, unread(conv, messages, settings), conv in onRadio)
        }.sortedWith(compareByDescending<ChatSummary> { it.last?.timeMs ?: 0L }.thenBy { it.title })
    }

    fun chatTitle(conv: String): String {
        val p = protocolOf(conv)
        return if (conv.contains(":ch:")) {
            val idx = conv.substringAfterLast(':').toIntOrNull() ?: 0
            val live = p?.let { _channels.value[it]?.firstOrNull { c -> c.index == idx }?.name }?.let { mapOf(conv to it) }.orEmpty()
            ChannelTitles.title(conv, live, store.settings.value.channelTitles)
                ?: if (idx == 0) (if (p == ProtocolType.MESHCORE) "Public" else "Primary") else "Channel $idx"
        } else {
            val id = conv.substringAfter(":dm:")
            nodes.value["${p?.name}:$id"]?.longName?.takeIf { it.isNotBlank() }
                ?: store.messages.value[conv]?.lastOrNull { !it.mine }?.fromName ?: id
        }
    }

    fun dmKey(p: ProtocolType, nodeId: String) = "${p.name}:dm:$nodeId"

    // ---------- Channels ----------

    /** Puts [c] on [radio]: in the slot that already has it, or the next free one. Slot 0 stays the primary or Public channel. */
    private suspend fun load(radio: MeshRadio, c: EncryptedChannel): Result<Unit> = runCatching {
        if (c.slotIndex != EncryptedChannel.AUTO_SLOT) return@runCatching radio.applyChannel(c).getOrThrow()
        val key = c.rawKeyBytes()
        val there = when (radio) {
            is MeshCoreRadio -> radio.slotWithSecret(key)
            is MeshtasticRadio -> radio.channels.value.firstOrNull { it.name == c.name && radio.channelKey(it.index)?.contentEquals(key) == true }?.index
            else -> null
        }
        if (there != null) return@runCatching
        val used = radio.channels.value.map { it.index }.toSet()
        val slot = (if (radio is MeshCoreRadio) radio.freeChannelSlot() else (1..EncryptedChannel.maxSlot(c.protocol)).firstOrNull { it !in used })
            ?: error("All of the radio's channel slots are in use. Remove one first.")
        radio.applyChannel(c.copy(slotIndex = slot)).getOrThrow()
    }

    /** Adds the Saint Paul Mesh channels (Meshtastic "West7th" and "StPaul", MeshCore "West Seventh" and "St Paul"). */
    private suspend fun joinStPaulHere(p: ProtocolType): List<Pair<Boolean, String>> {
        val radio = radio(p) ?: return listOf(false to "Connect a ${label(p)} radio first")
        val have = _channels.value[p].orEmpty().map { it.name.lowercase() }.toSet()
        return StPaulQuickJoin.channels(p).map { c ->
            if (c.name.lowercase() in have) true to "${c.name}: already on the radio"
            else load(radio, c).fold({ true to "${c.name}: added" }, { false to "${c.name}: ${it.message}" })
        }.also { refreshChannels(p) }
    }

    /** Joins every channel in a meshtastic.org/e/, meshcore:// or highbridge:// link. */
    private suspend fun joinLinkHere(text: String): List<Pair<Boolean, String>> {
        val list = ChannelLinks.parse(text)
        return list.map { c ->
            val radio = radio(c.protocol) ?: return@map false to "${c.name.ifBlank { "Channel" }}: connect a ${label(c.protocol)} radio first"
            load(radio, c).fold({ true to "${c.name.ifBlank { "Primary" }}: added to ${label(c.protocol)}" }, { false to "${c.name}: ${it.message}" })
        }.also { list.map { it.protocol }.distinct().forEach { refreshChannels(it) } }
    }

    /** Joins by name: a MeshCore #hashtag channel, or a channel with its key. */
    private suspend fun joinByNameHere(p: ProtocolType, name: String, key: String): Result<String> = runCatching {
        val c = if (p == ProtocolType.MESHCORE) ChannelLinks.meshCoreByName(name, key) else ChannelLinks.meshtasticByName(name, key)
        val radio = radio(p) ?: error("Connect a ${label(p)} radio first")
        load(radio, c).getOrThrow()
        refreshChannels(p)
        "${c.name} added"
    }

    /** Makes a private channel with a new random key and adds it to the radio. */
    private suspend fun createPrivateHere(p: ProtocolType, name: String): Result<EncryptedChannel> = runCatching {
        val radio = radio(p) ?: error("Connect a ${label(p)} radio first")
        val c = EncryptedChannel.createRandom(p, EncryptedChannel.AUTO_SLOT, name)
        load(radio, c).getOrThrow()
        refreshChannels(p)
        c
    }

    private suspend fun removeChannelHere(p: ProtocolType, index: Int): Result<Unit> = runCatching {
        when (val r = radio(p)) {
            is MeshCoreRadio -> r.removeChannel(index).getOrThrow()
            is MeshtasticRadio -> r.removeChannel(index).getOrThrow()
            else -> error("Not connected")
        }
        refreshChannels(p)
    }

    /** A link that adds channel [index] in other apps, or null when the radio doesn't tell its key. */
    fun shareLink(p: ProtocolType, index: Int): String? {
        val name = _channels.value[p]?.firstOrNull { it.index == index }?.name ?: return null
        return when (val r = radio(p)) {
            is MeshCoreRadio -> r.channelSecret(index)?.let { ChannelLinks.meshCoreUri(name, it) }
            is MeshtasticRadio -> r.channelKey(index)?.let { ChannelLinks.meshtasticUrl(name, it, null) }
            else -> null
        }
    }

    private suspend fun refreshChannels(p: ProtocolType) {
        (radio(p) as? MeshCoreRadio)?.let { runCatching { it.refreshChannels() } }
    }

    // ---------- Settings that touch radios ----------

    private suspend fun applyNameHere(): List<Pair<Boolean, String>> {
        val n = store.settings.value.name.trim()
        if (n.isEmpty()) return listOf(false to "Type a name first")
        return _radios.value.values.map { r ->
            r.setOwnerName(n, shortName(n)).fold({ true to "${label(r.protocol)}: name set" }, { false to "${label(r.protocol)}: ${it.message}" })
        }.ifEmpty { listOf(true to "Saved. It will be set on each radio when it connects.") }
    }

    private fun shortName(n: String) = n.filter { it.isLetterOrDigit() }.take(4).ifBlank { "HB" }

    // ---------- Called from the screens ----------
    // The radio code runs on its own thread (RadioThread: the browser's only thread, a background one on iPhone),
    // so whatever the screens ask for is done there too.

    suspend fun disconnect(p: ProtocolType) = onRadio { disconnectHere(p) }
    suspend fun send(conv: String, text: String, replyTo: String? = null): String? = onRadio { sendHere(conv, text, replyTo) }
    suspend fun joinStPaul(p: ProtocolType): List<Pair<Boolean, String>> = onRadio { joinStPaulHere(p) }
    suspend fun joinLink(text: String): List<Pair<Boolean, String>> = onRadio { joinLinkHere(text) }
    suspend fun joinByName(p: ProtocolType, name: String, key: String): Result<String> = onRadio { joinByNameHere(p, name, key) }
    suspend fun createPrivate(p: ProtocolType, name: String): Result<EncryptedChannel> = onRadio { createPrivateHere(p, name) }
    suspend fun removeChannel(p: ProtocolType, index: Int): Result<Unit> = onRadio { removeChannelHere(p, index) }
    /** A choice from a chat's long-press menu (see [ChatRemoval]). [channelOnRadio] is true when the chat is a channel on a connected radio. */
    suspend fun removeChat(conv: String, choice: ChatRemoval.Choice, channelOnRadio: Boolean): Result<Unit> = onRadio { removeChatHere(conv, choice, channelOnRadio) }
    suspend fun applyName(): List<Pair<Boolean, String>> = onRadio { applyNameHere() }
    suspend fun traceroute(p: ProtocolType, nodeId: String): Result<Unit> =
        onRadio { radio(p)?.requestTraceroute(nodeId) ?: Result.failure(IllegalStateException("Connect a ${label(p)} radio first")) }

    internal suspend fun <T> onRadio(block: suspend () -> T): T = withContext(RadioThread.dispatcher) { block() }

    companion object {
        fun label(p: ProtocolType) = when (p) {
            ProtocolType.MESHTASTIC -> "Meshtastic"
            ProtocolType.MESHCORE -> "MeshCore"
            ProtocolType.RETICULUM -> "Reticulum"
            ProtocolType.APRS -> "APRS"
        }
        fun protocolOf(conv: String): ProtocolType? = runCatching { ProtocolType.valueOf(conv.substringBefore(':')) }.getOrNull()
    }
}
