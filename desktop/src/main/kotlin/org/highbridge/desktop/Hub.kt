// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import org.highbridge.app.pro.field.*

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.highbridge.app.aprs.AprsFormat
import org.highbridge.app.aprs.AprsRadio
import org.highbridge.app.data.NotifySettings
import org.highbridge.app.pro.Geo
import org.highbridge.app.pro.Automations.Action as AutoAction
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
    /** A Meshtastic radio or meshtasticd over its WebSocket API (ws:// or wss://), firmware 2.8.3 and later. */
    data class WebSocket(val url: String, override val label: String = url.substringAfter("://").substringBefore('/')) : LinkSpec
    data class Ble(val id: String, val protocol: ProtocolType, override val label: String, val pin: String = "") : LinkSpec
    /** An explicitly started local external Reticulum service; credentials are never saved. */
    data class Reticulum(val port: Int, val token: String) : LinkSpec { override val label = "Reticulum (local service)" }
    /** APRS over the internet only (APRS-IS). */
    data object AprsInternet : LinkSpec { override val label = "APRS-IS (internet)" }
}

data class NodePosition(val lat: Double, val lon: Double, val timeMs: Long)

private val AGENT get() = "Highbridge-desktop/${AppInfo.version} (+https://github.com/Kabifff/Highbridge)"

/** Everything the window shows: connected radios, chats, nodes and the bridge. */
class Hub(val store: Store, private val scope: CoroutineScope, private val notify: (title: String, text: String, conv: String) -> Unit) {
    /** Battery estimates for each connected radio, keyed "PROTOCOL:nodeId". */
    val battery = org.highbridge.app.pro.BatteryTracker(load = { store.settings.value.battery[it] },
        save = { k, v -> store.updateSettings { s -> s.copy(battery = s.battery + (k to v)) } })
    private val powerGuard = org.highbridge.app.pro.PowerSaving.Guard()
    /** This PC's power status (null off Windows) and whether Highbridge is saving power now. */
    private val _pcPower = MutableStateFlow<WinPower.Status?>(null)
    val pcPower: StateFlow<WinPower.Status?> = _pcPower
    private val _saving = MutableStateFlow(false)
    val saving: StateFlow<Boolean> = _saving
    /** Checks for and installs new versions of Highbridge (with the owner's consent). */
    val updater by lazy { DesktopUpdater(store, scope, { _saving.value }, ::log) { t, x -> notify(t, x, "") } }

    private val _radios = MutableStateFlow<Map<ProtocolType, MeshRadio>>(emptyMap())
    val radios: StateFlow<Map<ProtocolType, MeshRadio>> = _radios.asStateFlow()
    private val radioJobs = mutableMapOf<ProtocolType, List<Job>>()
    private val radioLinks = mutableMapOf<ProtocolType, AutoCloseable>()
    /** The COM port each USB radio is on, so the firmware tools can free the port before flashing. */
    private val usbPorts = mutableMapOf<ProtocolType, String>()
    /** How each radio was connected, so the app can reconnect after the radio restarts (a settings change, a firmware update). */
    private val lastSpecs = java.util.concurrent.ConcurrentHashMap<ProtocolType, LinkSpec>()
    private val reconnectJobs = java.util.concurrent.ConcurrentHashMap<ProtocolType, Job>()
    private val _reconnecting = MutableStateFlow<Set<ProtocolType>>(emptySet())
    /** Radios the app is trying to reconnect to. */
    val reconnecting: StateFlow<Set<ProtocolType>> = _reconnecting.asStateFlow()

    private val _states = MutableStateFlow<Map<ProtocolType, ConnectionState>>(emptyMap())
    val states: StateFlow<Map<ProtocolType, ConnectionState>> = _states.asStateFlow()
    private val _nodes = MutableStateFlow<Map<String, MeshNode>>(emptyMap())
    /** Every node heard, keyed "PROTOCOL:id", with your own nicknames in place of their names. */
    val nodes: StateFlow<Map<String, MeshNode>> = combine(_nodes, store.settings) { m, s ->
        if (s.nicknames.isEmpty()) m else m.mapValues { (k, n) -> org.highbridge.app.ui.Nicknames.apply(n, s.nicknames[k]) }
    }.stateIn(scope, SharingStarted.Eagerly, emptyMap())

    /** The name a node gives itself on the mesh, whatever you call it here. */
    fun ownName(key: String): String? = _nodes.value[key]?.longName

    /** Gives a node your own name on this computer, or takes it away when [nickname] is blank. */
    fun setNickname(key: String, nickname: String) =
        store.updateSettings { it.copy(nicknames = org.highbridge.app.ui.Nicknames.set(it.nicknames, key, nickname)) }

    fun togglePinned(conv: String) = store.updateSettings { it.copy(pinned = org.highbridge.app.ui.PinnedChats.toggle(it.pinned, conv)) }

    /** The newest value of every sensor each node reported this session, keyed "PROTOCOL:id". */
    fun latestReadings(key: String): List<org.highbridge.core.protocol.SensorReading> =
        _telemetry.value[key].orEmpty().flatMap { it.readings }.associateBy { it.name }.values.toList()

    /** Deletes channel messages older than the chat options allow. Direct messages and pinned chats stay. */
    fun pruneChannels(nowMs: Long = System.currentTimeMillis()) {
        val s = store.settings.value
        if (org.highbridge.app.ui.ChannelRetention.cutoff(s.chat.channelRetentionDays, nowMs) == null) return
        val stale = store.messages.value.any { (conv, list) -> list.any { org.highbridge.app.ui.ChannelRetention.expired(conv, it.timeMs, s.chat.channelRetentionDays, s.pinned, nowMs) } }
        if (stale) store.updateMessages { all ->
            all.mapValues { (conv, list) -> list.filterNot { org.highbridge.app.ui.ChannelRetention.expired(conv, it.timeMs, s.chat.channelRetentionDays, s.pinned, nowMs) } }
                .filter { (conv, list) -> list.isNotEmpty() || !org.highbridge.app.ui.ChannelRetention.isChannel(conv) }
        }
    }
    private val _positions = MutableStateFlow<Map<String, NodePosition>>(emptyMap())
    val positions: StateFlow<Map<String, NodePosition>> = _positions.asStateFlow()
    private val _telemetry = MutableStateFlow<Map<String, List<RadioEvent.Telemetry>>>(emptyMap())
    /** Telemetry readings heard this session, keyed "PROTOCOL:id", oldest first. */
    val telemetry: StateFlow<Map<String, List<RadioEvent.Telemetry>>> = _telemetry.asStateFlow()
    private val _routes = MutableStateFlow<Map<String, RadioEvent.Route>>(emptyMap())
    /** The latest traceroute to each node, keyed "PROTOCOL:id". */
    val routes: StateFlow<Map<String, RadioEvent.Route>> = _routes.asStateFlow()
    private val _waypoints = MutableStateFlow<Map<String, RadioEvent.Waypoint>>(emptyMap())
    /** Map pins shared on the mesh, keyed "PROTOCOL:id". */
    val waypoints: StateFlow<Map<String, RadioEvent.Waypoint>> = _waypoints.asStateFlow()
    /** Shows a pin you shared yourself (the radio doesn't echo it back). */
    fun rememberWaypoint(w: RadioEvent.Waypoint) = _waypoints.update { it + ("${w.protocol.name}:${w.id}" to w) }
    private val _adminReplies = MutableSharedFlow<RadioEvent.AdminReply>(extraBufferCapacity = 64)
    /** Replies from repeaters and remote nodes (MeshCore CLI, status). */
    val adminReplies: SharedFlow<RadioEvent.AdminReply> = _adminReplies
    private val airtime = java.util.concurrent.ConcurrentLinkedDeque<Triple<ProtocolType, Long, Long>>()
    /** Percent of the last hour each radio spent transmitting, as reported by the radio. */
    fun airtimePercent(p: ProtocolType, now: Long = System.currentTimeMillis()): Double {
        while (airtime.peekFirst()?.let { now - it.second > 3_600_000 } == true) airtime.pollFirst()
        return airtime.filter { it.first == p }.sumOf { it.third } / 36_000.0
    }
    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> = _log.asStateFlow()
    val packetMonitor = PacketMonitor()
    private val _busy = MutableStateFlow<String?>(null)
    /** What the app is connecting to right now, if anything. */
    val busy: StateFlow<String?> = _busy.asStateFlow()
    private val connectLock = Mutex()
    private var connectToken = 0
    private val packetLock = Mutex()
    private val rnsChannelLock = Mutex()

    /** The chat currently open in the window, so it doesn't notify. */
    @Volatile var openChat: String? = null
    @Volatile var windowFocused: Boolean = true

    val predictor = WordPredictor.seeded()

    private var bridge: MeshBridgeEngine? = null
    private var activeBridgeMode = BridgeMode.MESHTASTIC_MESHCORE
    /** The bridge was running when a radio dropped, so it restarts when the radio is back. */
    @Volatile private var resumeBridge = false
    private var bridgeJob: Job? = null
    private val _bridgeStats = MutableStateFlow(BridgeStats())
    val bridgeStats: StateFlow<BridgeStats> = _bridgeStats.asStateFlow()

    /** Trips, check-ins and a repeating SOS. */
    val trip = org.highbridge.app.kit.TripKeeper(load = { store.settings.value.checkup[it] }, save = ::saveCheckup,
        send = { conv, text -> send(conv, text) == null },
        sosChats = { _radios.value.keys.filter { it == ProtocolType.MESHTASTIC || it == ProtocolType.MESHCORE }.map { "${it.name}:ch:0" } },
        ready = { conv -> _radios.value.keys.any { it.name == conv.substringBefore(':') } },
        position = ::home, battery = { null },
        notify = { t, x -> if (_locked.value) notify("Highbridge", org.highbridge.app.ui.tr("Something in your trip needs a look"), "") else notify(t, x, "") },
        myNames = { listOf(store.settings.value.longName) + _radios.value.map { (p, r) -> (r as? MeshCoreRadio)?.selfInfo?.value?.name ?: r.myNodeId.value?.let { ownName("${p.name}:$it") }.orEmpty() } })

    init {
        store.settings.value.checkup["my-places"]?.let { saved -> runCatching { addPlaces(org.highbridge.app.kit.MapFiles.read(saved).places) } }
        scope.launch { stationIdLoop() }
        scope.launch { while (true) { delay(20_000); try { trip.tick() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { log("Trip: ${e.message}") } } }
        scope.launch { while (true) { delay(3_600_000); runCatching { pruneChannels() } } }
        scope.launch {
            store.settings.map { it.chat.channelRetentionDays }.distinctUntilChanged().collect { delay(2_000); runCatching { pruneChannels() } }
        }
        // Power saving: follow this PC's power (battery, battery saver) every minute.
        scope.launch {
            while (true) {
                val pc = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { WinPower.read() }
                _pcPower.value = pc
                val mode = store.settings.value.powerSaving
                val now = mode == "always" || mode == "battery" && pc != null && (pc.onBattery || pc.saverOn)
                if (now != _saving.value) { _saving.value = now; log(if (now) "Saving power" else "Stopped saving power") }
                Tiles.keepOld = now
                (_radios.value[ProtocolType.MESHCORE] as? MeshCoreRadio)?.batteryPollMs = if (now) 300_000L else 60_000L
                delay(60_000)
            }
        }
        // Low radio battery: switch that radio to its longest-life plan (if the owner turned this on).
        scope.launch {
            battery.states.collect { all ->
                all.forEach { (key, st) ->
                    val radio = _radios.value.values.firstOrNull { "${it.protocol.name}:${it.myNodeId.value}" == key } ?: return@forEach
                    val s = store.settings.value
                    powerGuard.check(key, st, radio, s.radioGuard, s.radioGuardPct)?.let { msg -> log(msg); notify(label(radio.protocol) + " radio battery", msg, "") }
                }
            }
        }
        // Scheduled automations, checked every 20 seconds.
        scope.launch {
            var lastQuiet = System.currentTimeMillis()
            while (true) {
                delay(20_000)
                runCatching { fireAutomations(org.highbridge.app.pro.Automations.dueOnSchedule(automationRules(), java.time.LocalDateTime.now(), System.currentTimeMillis()), org.highbridge.app.pro.Automations.Event()) }
                // "A node goes quiet": one alert when a watched node's silence reaches the rule's minutes.
                val now = System.currentTimeMillis(); val since = lastQuiet; lastQuiet = now
                runCatching {
                    val nodes = _nodes.value
                    org.highbridge.app.pro.Automations.quietNodes(automationRules(), nodes.mapValues { it.value.lastHeardMs }, store.settings.value.favorites, since, now)
                        .forEach { (r, k) ->
                            val n = nodes[k] ?: return@forEach
                            fireAutomations(listOf(r), org.highbridge.app.pro.Automations.Event(n.longName.ifBlank { n.shortName }, "quiet for ${(now - n.lastHeardMs) / 60_000} min", n.protocol.shortTag, nodeKey = k))
                        }
                }
            }
        }
        // Watched repeaters: asks the mesh analyzer every half hour, while there are any.
        scope.launch {
            delay(60_000)
            while (true) {
                runCatching { meshHealth.checkWatched() }.getOrDefault(emptyList()).forEach { a ->
                    notify(org.highbridge.app.ui.MeshHealth.alertTitle(a), org.highbridge.app.ui.MeshHealth.alertText(a), "")
                }
                delay(30 * 60_000)
            }
        }
        // ATAK / WinTAK: node positions as Cursor-on-Target every 30 seconds while turned on.
        scope.launch {
            while (true) {
                delay(30_000)
                if (!store.settings.value.atak) continue
                _positions.value.forEach { (k, pos) ->
                    val n = _nodes.value[k] ?: return@forEach
                    org.highbridge.app.pro.AtakCotBridge.buildCotXml(n.copy(latitude = pos.lat, longitude = pos.lon))?.let { org.highbridge.app.pro.AtakCotBridge.sendUdp(it) }
                }
            }
        }
        store.messages.value.values.flatten().filter { it.mine }.takeLast(400).forEach { predictor.learn(it.text) }
    }

    fun log(line: String) {
        val t = LocalTime.now().withNano(0)
        _log.update { (it + "$t  $line").takeLast(500) }
    }

    fun radio(p: ProtocolType) = _radios.value[p]

    // ---------- Connecting ----------

    /** [stillWanted] is asked once it's this connection's turn; when it says no, nothing happens. */
    suspend fun connect(spec: LinkSpec, stillWanted: () -> Boolean = { true }): Result<Unit> = runCatching {
        connectLock.withLock {
            if (!stillWanted()) return@runCatching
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
                        lastSpecs[proto] = spec.copy(protocol = proto)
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
                        lastSpecs[spec.protocol] = spec
                        remember(SavedLink("tcp", spec.protocol.name, "${spec.host}:${spec.port}", spec.label))
                    }
                    is LinkSpec.WebSocket -> {
                        val link = org.highbridge.protocol.meshtastic.MeshtasticWebSocketLink(spec.url)
                        attachMeshtastic(link, AutoCloseable { })
                        lastSpecs[ProtocolType.MESHTASTIC] = spec
                        remember(SavedLink("ws", ProtocolType.MESHTASTIC.name, spec.url, spec.label))
                    }
                    is LinkSpec.Ble -> {
                        if (!BleHelper.isSupported) error("Bluetooth requires Windows or macOS")
                        when (spec.protocol) {
                            ProtocolType.MESHTASTIC -> { val l = MeshtasticWinBleLink(spec.id, spec.label, spec.pin); attachMeshtastic(l, AutoCloseable { l.close() }) }
                            ProtocolType.MESHCORE -> attachMeshCore(NusWinBleStream(spec.id, spec.label, spec.pin), isSerial = false)
                            else -> error("Not supported over Bluetooth")
                        }
                        lastSpecs[spec.protocol] = spec.copy(pin = "")
                        remember(SavedLink("ble", spec.protocol.name, spec.id, spec.label))
                    }
                    is LinkSpec.Reticulum -> {
                        val engine = LocalRnsEngine(spec.port, spec.token)
                        val options = org.highbridge.protocol.reticulum.RnsEngine.StartOptions("", false, emptyList(), false, 1200, store.settings.value.longName.ifBlank { "Highbridge" })
                        attach(org.highbridge.protocol.reticulum.ReticulumRadio(engine, options), engine)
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
    }.onFailure {
        log("Couldn't connect to ${spec.label}: ${it.message}")
        org.highbridge.app.ui.ActivityLog.add("radio", "Couldn't connect (${spec.javaClass.simpleName}): ${it.javaClass.simpleName}: ${it.message.orEmpty().take(120)}")
    }

    fun specFor(s: SavedLink): LinkSpec? {
        val p = runCatching { ProtocolType.valueOf(s.protocol) }.getOrNull() ?: return null
        return when (s.kind) {
            "usb" -> LinkSpec.Usb(s.address, p, s.label, s.baud ?: 115_200)
            "tcp" -> s.address.substringBeforeLast(':').let { h -> LinkSpec.Tcp(h, s.address.substringAfterLast(':').toIntOrNull() ?: return null, p, s.label) }
            "ws" -> LinkSpec.WebSocket(s.address, s.label)
            "ble" -> LinkSpec.Ble(s.address, p, s.label) // Pairing is managed by the operating system; do not store PINs.
            "aprs-is" -> LinkSpec.AprsInternet
            else -> null
        }
    }

    private fun remember(link: SavedLink) = store.updateSettings { s -> s.copy(recent = (listOf(link) + s.recent.filter { it.key != link.key }).take(8)) }

    fun forget(link: SavedLink) = store.updateSettings { s -> s.copy(recent = s.recent.filter { it.key != link.key }) }

    private suspend fun attachMeshtastic(link: MeshtasticLink, closer: AutoCloseable) {
        attach(MeshtasticRadio(link).apply { mqttProxy.tlsFactory = { BrokerTrust.factory } }, AutoCloseable { link.close(); runCatching { closer.close() } })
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
            internetOnly, s.aprsIsHost, s.aprsRadiusKm, { home() },
            { if (store.settings.value.aprsGateway) gateway.calls() else emptySet() }, AppInfo.version)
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
        disconnect(p, byUser = false)
        log("Connecting ${label(p)}…")
        org.highbridge.app.ui.ActivityLog.add("radio", "${p.shortTag}: connecting (${radio.javaClass.simpleName})")
        val jobs = mutableListOf<Job>()
        jobs += scope.launch {
            var wasConnected = false
            radio.connectionState.collect { st ->
                _states.update { it + (p to st) }
                if (st is ConnectionState.Connected) wasConnected = true
                else if (st is ConnectionState.Error && wasConnected) {
                    wasConnected = false
                    if (p == ProtocolType.RETICULUM && p in activeBridgeMode.activeProtocols) { resumeBridge = false; stopBridge() }
                    scheduleReconnect(p)
                }
            }
        }
        jobs += scope.launch(start = CoroutineStart.UNDISPATCHED) {
            radio.incomingPackets.collect { runCatching { onPacket(radio, it) }.onFailure { org.highbridge.app.ui.CrashReports.problem("Handling a received message", it) } }
        }
        jobs += scope.launch(start = CoroutineStart.UNDISPATCHED) {
            radio.events.collect { runCatching { onEvent(it) }.onFailure { org.highbridge.app.ui.CrashReports.problem("Handling a radio event", it) } }
        }
        if (radio is AprsRadio) jobs += scope.launch { radio.heardMessages.collect { runCatching { onAprsHeard(it) } } }
        // Remember each channel's name as the radio lists it, so its chat keeps the name when the radio is away.
        jobs += scope.launch {
            radio.channels.collect { list ->
                val live = list.associate { "${p.name}:ch:${it.index}" to it.name }
                if (org.highbridge.core.protocol.ChannelTitles.learn(store.settings.value.channelTitles, live) != null)
                    store.updateSettings { s -> s.copy(channelTitles = org.highbridge.core.protocol.ChannelTitles.learn(s.channelTitles, live) ?: s.channelTitles) }
            }
        }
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
        (radio as? MeshCoreRadio)?.let { store.settings.value.chat.applyTo(it); it.history = nodeHistory }
        val result = radio.connect("")
        if (result.isFailure) {
            disconnect(p, byUser = false)
            throw result.exceptionOrNull()!!
        }
        // Reactions from other MeshCore apps name messages by a hash, so hand back recent messages for them to find.
        (radio as? MeshCoreRadio)?.rememberForReactions(store.messages.value.filterKeys { it.startsWith("MESHCORE:") }.values.flatten()
            .filter { it.image == null && it.id.startsWith("mc-") }.sortedBy { it.timeMs }.takeLast(1500).map { m ->
                val ch = if (m.conv.contains(":ch:")) m.conv.substringAfterLast(':').toIntOrNull() else null
                MeshCoreRadio.Stored(m.id, ch, if (ch == null) m.conv.substringAfter("MESHCORE:dm:") else null, m.fromName, m.text, m.mine)
            })
        log("${label(p)} connected")
        org.highbridge.app.ui.ActivityLog.add("radio", "${p.shortTag}: connected, ${radio.deviceInfo.value ?: "device not identified yet"}")
        afterConnect(radio)
        if (resumeBridge && bridge == null && radio(ProtocolType.MESHTASTIC) != null && radio(ProtocolType.MESHCORE) != null) {
            resumeBridge = false
            startBridge()?.let { log("Bridge didn't restart: $it") }
        }
    }

    /** Pins you brought in from a file. Kept here only; nobody else sees them. */
    fun addPlaces(l: List<org.highbridge.app.kit.MapFiles.Place>) {
        l.forEach { p -> rememberWaypoint(RadioEvent.Waypoint(ProtocolType.MESHTASTIC, kotlin.random.Random.nextInt(1, Int.MAX_VALUE), p.name, p.about, p.lat, p.lon, 0, 0, org.highbridge.app.kit.MapFiles.FROM_FILE)) }
        savePlaces()
    }
    fun removePlace(key: String) { _waypoints.update { it - key }; savePlaces() }
    private fun savePlaces() = saveCheckup("my-places", _waypoints.value.values.filter { it.fromId == org.highbridge.app.kit.MapFiles.FROM_FILE }.map { org.highbridge.app.kit.MapFiles.Place(it.name, it.description, it.lat, it.lon) }
        .takeIf { it.isNotEmpty() }?.let { org.highbridge.app.kit.MapFiles.geoJson(it) })

    private suspend fun afterConnect(radio: MeshRadio) {
        (radio as? MeshCoreRadio)?.let { mc -> scope.launch {
            if (kotlinx.coroutines.withTimeoutOrNull(20_000) { mc.selfInfo.first { it != null } } != null &&
                org.highbridge.app.kit.NetworkScan.finishLast(mc, { store.settings.value.checkup[it] }, ::saveCheckup)) log("Put the radio's settings back after a network scan")
        } }
        val s = store.settings.value
        if (radio.protocol != ProtocolType.APRS && s.longName.isNotBlank()) {
            val current = _nodes.value["${radio.protocol.name}:${radio.myNodeId.value}"]?.longName
            if (current != null && current != s.longName) {
                radio.setOwnerName(s.longName, shortNameFor(s)).onSuccess { log("${label(radio.protocol)}: name set to ${s.longName}") }
            }
        }
    }

    /** [byUser] false when the app itself drops the old connection (reconnecting), so it doesn't stop trying. */
    suspend fun disconnect(p: ProtocolType, byUser: Boolean = true) {
        if (byUser) {
            lastSpecs.remove(p)
            reconnectJobs.remove(p)?.takeIf { it != kotlinx.coroutines.currentCoroutineContext()[Job] }?.cancel()
            _reconnecting.update { it - p }
        }
        if (p in activeBridgeMode.activeProtocols) {
            // Only the original MT/MC bridge may automatically resume. External groups are
            // session-scoped; reconnecting must never silently bridge a different group.
            if (byUser || activeBridgeMode != BridgeMode.MESHTASTIC_MESHCORE) resumeBridge = false
            else if (bridge != null) resumeBridge = true
            if (bridge != null) stopBridge()
        }
        val r = _radios.value[p]
        _radios.update { it - p }
        radioJobs.remove(p)?.forEach { it.cancel() }
        runCatching { r?.disconnect() }
        runCatching { radioLinks.remove(p)?.close() }
        usbPorts.remove(p)
        _states.update { it - p }
        _nodes.update { m -> m.filterKeys { !it.startsWith("${p.name}:") } }
        _positions.update { m -> m.filterKeys { !it.startsWith("${p.name}:") } }
        if (r != null) { log("${label(p)} disconnected"); org.highbridge.app.ui.ActivityLog.add("radio", "${p.shortTag}: disconnected" + if (byUser) " by the user" else "") }
    }

    /**
     * The radio dropped (often because it restarted after a settings change). Tries the same connection
     * every 5 seconds for 2 minutes.
     */
    private fun scheduleReconnect(p: ProtocolType) {
        val spec = lastSpecs[p] ?: return
        if (reconnectJobs[p]?.isActive == true) return
        _reconnecting.update { it + p }
        reconnectJobs[p] = scope.launch {
            log("${label(p)} dropped. Trying to reconnect…")
            org.highbridge.app.ui.ActivityLog.add("radio", "${p.shortTag}: connection lost, reconnecting")
            try {
                repeat(24) {
                    delay(5_000)
                    // Another radio may have been connected by hand meanwhile; leave that one alone.
                    val stillWanted = { lastSpecs[p] == spec && _states.value[p] !is ConnectionState.Connected }
                    if (!stillWanted()) return@launch
                    if (connect(spec, stillWanted).isSuccess) { log("${label(p)} reconnected"); org.highbridge.app.ui.ActivityLog.add("radio", "${p.shortTag}: reconnected"); return@launch }
                }
                log("Couldn't reconnect to ${label(p)}. Connect it again on the Radios screen.")
            } finally {
                // Only when no newer attempt took this one's place.
                if (reconnectJobs.remove(p, kotlinx.coroutines.currentCoroutineContext()[Job])) _reconnecting.update { it - p }
            }
        }
    }

    /** How a radio is connected (for the cable-free firmware updates: its Bluetooth ID or network address). */
    fun linkOf(p: ProtocolType): LinkSpec? = lastSpecs[p]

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

    /** Readings from repeaters, rooms and sensors over time, for the history charts. */
    /** Ground heights for the site planner and horizon view, kept for use offline. */
    val terrain by lazy { org.highbridge.app.pro.Terrain(java.io.File(store.dir, "terrain"), AGENT) }
    /** What the mesh analyzer says, and the repeaters being watched. */
    val meshHealth by lazy { org.highbridge.app.ui.MeshHealth(java.io.File(store.dir, "mesh-health.json"), AGENT, { store.settings.value.checkup[it] }, ::saveCheckup) }
    fun saveCheckup(key: String, value: String?) = store.updateSettings { it.copy(checkup = if (value == null) it.checkup - key else it.checkup + (key to value)) }
    val nodeHistory by lazy { org.highbridge.protocol.meshcore.NodeHistory(java.io.File(store.dir, "node-history")) }
    /** Repeats heard before their message was saved (a received message's copies can beat the message itself). */
    private val earlyRepeats = object : LinkedHashMap<String, String>() { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, String>?) = size > 200 }

    fun block(protocol: ProtocolType, fromId: String) = store.updateSettings { it.copy(blocked = it.blocked + org.highbridge.app.ui.BlockList.key(protocol.name, fromId)) }
    fun unblock(key: String) = store.updateSettings { it.copy(blocked = it.blocked - key) }

    private suspend fun onPacket(radio: MeshRadio, pk: MeshPacket) {
        if (!_locked.value) packetMonitor.observe(pk)
        if (org.highbridge.app.ui.BlockList.key(pk.protocol.name, pk.fromNodeId) in store.settings.value.blocked) return
        if (pk.payload is MeshPayload.Binary) { runCatching { media.onPacket(pk) }; return }
        val tp = pk.payload as? MeshPayload.Text ?: return
        val text = tp.body
        val p = pk.protocol
        val conv = if (pk.toNodeId == null) "${p.name}:ch:${pk.channelIndex}" else "${p.name}:dm:${pk.fromNodeId}"
        if (pk.fromNodeId == radio.myNodeId.value && !pk.isBridged) return
        val name = nodes.value["${p.name}:${pk.fromNodeId}"]?.longName?.takeIf { it.isNotBlank() } ?: pk.fromShortName.ifBlank { pk.fromNodeId }
        if (tp.emoji && tp.replyTo != null) { react(conv, tp.replyTo!!, text, name); return }
        if (store.settings.value.aprsGateway && pk.toNodeId != null && (p == ProtocolType.MESHTASTIC || p == ProtocolType.MESHCORE))
            scope.launch { runCatching { handleGateway(pk, text) } }
        val msg = ChatMsg(pk.packetId.ifBlank { "rx-${System.nanoTime()}" }, conv, pk.fromNodeId, name, text, pk.timestampMs, false, bridged = pk.isBridged, replyTo = tp.replyTo,
            hops = pk.hops, pathBytes = pk.pathHashBytes, relay = pk.relayNode,
            repeats = if (p == ProtocolType.MESHCORE) synchronized(earlyRepeats) { earlyRepeats.remove(pk.packetId) } else null)
        // Decide from the state after the update: a losing StateFlow CAS retry must not notify.
        packetLock.withLock {
            val wasStored = store.messages.value[conv].orEmpty().any { it.id == msg.id && it.fromId == msg.fromId }
            store.updateMessages { m ->
                val list = m[conv].orEmpty()
                if (list.any { it.id == msg.id && it.fromId == msg.fromId }) m else m + (conv to list + msg)
            }
            val isStored = store.messages.value[conv].orEmpty().any { it.id == msg.id && it.fromId == msg.fromId }
            if (isStored && !wasStored) {
                maybeNotify(conv, name, text)
                if (p == ProtocolType.MESHTASTIC || p == ProtocolType.MESHCORE) trip.onMessage(conv, "${p.name}:${pk.fromNodeId}", name, text)
                fireAutomations(org.highbridge.app.pro.Automations.matchMessage(automationRules(), conv, text, System.currentTimeMillis()),
                    org.highbridge.app.pro.Automations.Event(name, text, p.shortTag, conv))
            }
        }
    }

    private fun maybeNotify(conv: String, from: String, text: String) {
        if (conv == openChat && windowFocused && !_locked.value) return
        val s = store.settings.value
        val isCh = NotifySettings.isChannel(conv)
        val muted = (radio(ProtocolType.MESHTASTIC) as? MeshtasticRadio)?.settings?.value?.mutedConversation(conv) == true
        val level = if (muted) "NONE" else s.notifyLevels[conv] ?: if (isCh) s.notify.defaultChannel else s.notify.defaultDm
        val room = conv.startsWith("MESHCORE:dm:") && (_radios.value[ProtocolType.MESHCORE] as? MeshCoreRadio)?.contacts?.value?.get(conv.substringAfter("MESHCORE:dm:"))?.isRoom == true
        val kind = NotifySettings.kindForMessage(s.notify, isCh, level, isCh && mentionsMe(text), org.highbridge.app.kit.SafetyText.isSos(text), room) ?: return
        val now = LocalTime.now()
        if (NotifySettings.quietFor(s.notify, kind, now.hour * 60 + now.minute)) return
        // While locked, don't show who wrote or what.
        if (_locked.value) notify("Highbridge", if (kind == org.highbridge.app.data.NotifyKind.SOS) "SOS message received" else "New message", conv)
        else {
            notify(if (isCh) "$from · ${chatTitle(conv)}" else from, text, conv)
            org.highbridge.app.kit.ReadAloud.text(s.checkup[org.highbridge.app.ui.ALOUD_KEY], conv, from, text)?.let(Speaker::speak)
        }
    }

    private fun mentionsMe(text: String): Boolean {
        val names = listOf(store.settings.value.longName).filter { it.isNotBlank() }
        return names.any { n -> text.contains("@[$n]", true) || Regex("@" + Regex.escape(n) + "\\b", RegexOption.IGNORE_CASE).containsMatchIn(text) }
    }

    private fun onEvent(e: RadioEvent) {
        if (!_locked.value && e is RadioEvent.RxLog) packetMonitor.observe(e)
        if (e is RadioEvent.Ack && e.protocol == ProtocolType.APRS) gatewayPending.remove(e.packetId)?.let { key ->
            val proto = runCatching { ProtocolType.valueOf(key.substringBefore(':')) }.getOrNull()
            if (proto != null) scope.launch { radio(proto)?.sendText(0, if (e.delivered) "APRS: delivered ✓" else "APRS: not acknowledged (${e.reason ?: "no reply"})", key.substringAfter(':')) }
            return
        }
        when (e) {
            is RadioEvent.Ack -> store.updateMessages { m ->
                m.mapValues { (_, list) -> list.map { if (it.mine && it.id == e.packetId) it.copy(status = if (e.delivered) "delivered" else "failed",
                    failReason = if (e.delivered || e.protocol != ProtocolType.MESHTASTIC) null else org.highbridge.protocol.meshtastic.RoutingReasons.explain(e.reason)) else it } }
            }
            is RadioEvent.Position -> _positions.update { it + ("${e.protocol.name}:${e.nodeId}" to NodePosition(e.lat, e.lon, e.timeMs)) }
            is RadioEvent.Log -> if (e.line.isNotBlank()) log("${e.protocol.shortTag}: ${e.line.take(300)}")
            is RadioEvent.NodeUpdated -> {
                val k = "${e.protocol.name}:${e.node.id}"
                val before = _nodes.value[k]?.lastHeardMs
                val batteryBefore = _nodes.value[k]?.batteryPct
                _nodes.update { it + (k to e.node) }
                if (before != null) {
                    val low = org.highbridge.app.pro.Automations.lowNodeBattery(automationRules(), k, batteryBefore, e.node.batteryPct, System.currentTimeMillis())
                    if (low.isNotEmpty()) fireAutomations(low, org.highbridge.app.pro.Automations.Event(e.node.longName.ifBlank { e.node.shortName }, "battery ${e.node.batteryPct}%", e.protocol.shortTag, nodeKey = k))
                }
                if (before != null) {
                    val awayMin = (e.node.lastHeardMs - before) / 60_000
                    val due = automationRules().filter { r -> r.enabled && r.trigger == org.highbridge.app.pro.Automations.Trigger.NODE_BACK &&
                        awayMin >= (r.triggerValue.toLongOrNull() ?: 60) && (r.triggerScope.isBlank() || r.triggerScope == k) && System.currentTimeMillis() - r.lastRunMs >= 60_000 }
                    if (due.isNotEmpty()) fireAutomations(due, org.highbridge.app.pro.Automations.Event(e.node.longName.ifBlank { e.node.shortName }, "back after $awayMin min", e.protocol.shortTag, nodeKey = k))
                }
            }
            is RadioEvent.Telemetry -> {
                _telemetry.update { m -> val k = "${e.protocol.name}:${e.nodeId}"; m + (k to ((m[k] ?: emptyList()) + e).takeLast(300)) }
                // MeshCore radios keep their own history; this is the same for Meshtastic, for the battery watch.
                if (e.protocol == ProtocolType.MESHTASTIC) e.voltage?.let { nodeHistory.record("mt_${e.nodeId}", mapOf(org.highbridge.protocol.meshcore.NodeHistory.BATTERY to it.toDouble()), e.timeMs) }
                // The connected radio's own battery goes to the estimator.
                if (e.nodeId == _radios.value[e.protocol]?.myNodeId?.value && (e.voltage != null || e.batteryPct != null))
                    battery.add("${e.protocol.name}:${e.nodeId}", System.currentTimeMillis(), e.voltage, e.batteryPct)
            }
            is RadioEvent.Route -> { _routes.update { it + ("${e.protocol.name}:${e.destId}" to e) }; log("${e.protocol.shortTag}: route to ${e.destId}: ${e.hops.size} hop(s)") }
            is RadioEvent.Waypoint -> _waypoints.update { m ->
                val k = "${e.protocol.name}:${e.id}"
                if (e.deleted || (e.expireMs in 1 until System.currentTimeMillis())) m - k else m + (k to e)
            }
            is RadioEvent.AdminReply -> { _adminReplies.tryEmit(e); log("${e.protocol.shortTag}: ${e.fromId}: ${e.text.take(300)}") }
            is RadioEvent.Notice -> {
                val kind = if (e.kind == org.highbridge.core.protocol.NoticeKind.NEW_CONTACT) org.highbridge.app.data.NotifyKind.NEW_CONTACT else org.highbridge.app.data.NotifyKind.RADIO
                val title = when (e.kind) {
                    org.highbridge.core.protocol.NoticeKind.NEW_CONTACT -> if (e.protocol == ProtocolType.MESHTASTIC) e.text else "New contact: ${e.text}"
                    org.highbridge.core.protocol.NoticeKind.CONTACTS_FULL -> "Radio contact list full"
                    org.highbridge.core.protocol.NoticeKind.CONTACT_DROPPED -> "Contact replaced: ${e.text}"
                }
                log("${e.protocol.shortTag}: $title")
                val s = store.settings.value.notify
                val now = LocalTime.now()
                if (s.on(kind) && !NotifySettings.quietFor(s, kind, now.hour * 60 + now.minute) && !_locked.value) notify(title, e.protocol.shortTag, "")
            }
            is RadioEvent.Airtime -> airtime.addLast(Triple(e.protocol, System.currentTimeMillis(), e.txMs))
            is RadioEvent.Repeat -> {
                val copy = org.highbridge.app.ui.HeardCopy(e.path, e.snr, e.rssi, e.timeMs)
                var found = false
                store.updateMessages { m ->
                    found = false
                    m.mapValues { (k, list) -> if (!k.startsWith("MESHCORE:ch:")) list else list.map {
                        if (it.id == e.packetId) { found = true; it.copy(repeats = org.highbridge.app.ui.HeardCopy.add(it.repeats, copy)) } else it } }
                }
                if (!found) synchronized(earlyRepeats) { earlyRepeats[e.packetId] = org.highbridge.app.ui.HeardCopy.add(earlyRepeats[e.packetId], copy) }
            }
            else -> {}
        }
    }

    /** Adds [who]'s [emoji] to the message [targetId] in [conv] (or toggles it off when it's already there). */
    private fun react(conv: String, targetId: String, emoji: String, who: String) = store.updateMessages { m ->
        val list = m[conv] ?: return@updateMessages m
        m + (conv to list.map { msg ->
            if (msg.id != targetId) msg else {
                val names = msg.reactions[emoji].orEmpty()
                val now = if (who in names) names - who else names + who
                msg.copy(reactions = if (now.isEmpty()) msg.reactions - emoji else msg.reactions + (emoji to now))
            }
        })
    }

    private fun target(conv: String): Triple<MeshRadio, Int, String?>? {
        val p = runCatching { ProtocolType.valueOf(conv.substringBefore(':')) }.getOrNull() ?: return null
        val radio = radio(p) ?: return null
        val isCh = conv.contains(":ch:")
        return Triple(radio, if (isCh) conv.substringAfterLast(':').toIntOrNull() ?: 0 else 0, if (isCh) null else conv.substringAfter(":dm:"))
    }

    /** Sends an emoji reaction to a message. */
    suspend fun sendReaction(conv: String, targetId: String, emoji: String): String? {
        val (radio, channel, to) = target(conv) ?: return "Connect the radio first"
        react(conv, targetId, emoji, store.settings.value.longName.ifBlank { "Me" })
        return radio.sendText(channel, emoji, to, targetId, true).exceptionOrNull()?.message?.let { "Reaction not sent: $it" }
    }

    /** Sends a failed message again. */
    suspend fun resend(conv: String, id: String): String? {
        val msg = store.messages.value[conv]?.firstOrNull { it.id == id } ?: return null
        deleteMessage(conv, id)
        return send(conv, msg.text, msg.replyTo)
    }

    fun deleteMessage(conv: String, id: String) = store.updateMessages { m -> m + (conv to m[conv].orEmpty().filter { it.id != id }) }

    /** The chat as a spreadsheet-friendly CSV file. */
    fun exportCsv(conv: String): String = buildString {
        val q = { s: String -> org.highbridge.app.pro.csvCell(s) }
        appendLine("time,from,text,status")
        store.messages.value[conv].orEmpty().forEach { m ->
            appendLine(listOf(java.time.Instant.ofEpochMilli(m.timeMs).atZone(java.time.ZoneId.systemDefault()).toLocalDateTime().toString(),
                q(if (m.mine) "me" else m.fromName), q(m.text), m.status).joinToString(","))
        }
    }

    /** One-click check-in or SOS on channel 0 of every connected mesh radio, with your location from Settings. */
    suspend fun broadcastStatus(sos: Boolean): List<Pair<Boolean, String>> {
        val where = home()?.let { (la, lo) -> "%.5f,%.5f".format(java.util.Locale.US, la, lo) } ?: "location unknown"
        val text = if (sos) "SOS! Need help at $where" else "Check-in: OK at $where"
        return _radios.value.keys.filter { it == ProtocolType.MESHTASTIC || it == ProtocolType.MESHCORE }.map { p ->
            val err = send("${p.name}:ch:0", text)
            home()?.let { (la, lo) -> radio(p)?.sendPosition(la, lo, null) }
            (err == null) to (if (err == null) "${label(p)}: sent" else "${label(p)}: $err")
        }.ifEmpty { listOf(false to "Connect a Meshtastic or MeshCore radio first") }
    }

    // ---------- PIN lock ----------

    private val _locked = MutableStateFlow(store.settings.value.pinRecord != null)
    /** True while the window shows the PIN screen. */
    val locked: StateFlow<Boolean> = _locked.asStateFlow()
    private var security: org.highbridge.app.pro.AppSecurityManager? = null
    private var securityFor: Pair<String?, String?>? = null

    private fun record(s: String?) = org.highbridge.app.pro.AppSecurityManager.parse(s)
    fun encode(r: org.highbridge.app.pro.AppSecurityManager.PinRecord) = "${r.saltB64}|${r.hashB64}|${r.iterations}"

    /** Locks the window if a PIN is set. */
    fun lock() { if (store.settings.value.pinRecord != null) _locked.value = true }

    /** Checks a PIN. The duress PIN erases everything and opens a fresh, empty Highbridge. */
    suspend fun unlock(pin: String): org.highbridge.app.pro.PinResult = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
        val s = store.settings.value
        val unlockRec = record(s.pinRecord) ?: run { _locked.value = false; return@withContext org.highbridge.app.pro.PinResult.UNLOCKED }
        if (securityFor != s.pinRecord to s.duressRecord) {
            security = org.highbridge.app.pro.AppSecurityManager(unlockRec, record(s.duressRecord), failures = s.pinFailures, lockedUntilMs = s.pinLockedUntil,
                onState = { f, until -> store.updateSettings { it.copy(pinFailures = f, pinLockedUntil = until) } })
            securityFor = s.pinRecord to s.duressRecord
        }
        val r = security!!.verify(pin)
        when (r) {
            org.highbridge.app.pro.PinResult.UNLOCKED -> _locked.value = false
            org.highbridge.app.pro.PinResult.DURESS_WIPE -> {
                stopBridge(); disconnectAll()
                store.wipe(); trip.reset(); org.highbridge.app.flasher.UpdateChecker.setSources(null)
                packetMonitor.reset()
                _log.value = emptyList(); _nodes.value = emptyMap(); _positions.value = emptyMap(); _telemetry.value = emptyMap(); _waypoints.value = emptyMap(); _routes.value = emptyMap()
                _automationLog.value = emptyList(); _fenceLog.value = emptyList()
                gatewayPending.clear(); synchronized(earlyRepeats) { earlyRepeats.clear() }
                predictor.reset() // it knows words from your messages
                org.highbridge.app.ui.ActivityLog.clear()
                _locked.value = false
            }
            else -> {}
        }
        r
    }

    // ---------- APRS gateway and station ID ----------

    /** Licensed users on the mesh can send and receive APRS messages through this computer. */
    val gateway = org.highbridge.app.aprs.AprsGateway({ store.settings.value.aprsGatewayRegs }, { v -> store.updateSettings { it.copy(aprsGatewayRegs = v) } })
    private val gatewayPending = java.util.concurrent.ConcurrentHashMap<String, String>()

    private suspend fun handleGateway(p: MeshPacket, text: String) {
        val key = "${p.protocol.name}:${p.fromNodeId}"
        when (val a = gateway.onMeshDirect(key, text)) {
            is org.highbridge.app.aprs.AprsGateway.Action.Reply -> radio(p.protocol)?.sendText(0, a.text, p.fromNodeId)
            is org.highbridge.app.aprs.AprsGateway.Action.SendAprs -> {
                val ap = radio(ProtocolType.APRS) as? AprsRadio
                val r = if (ap == null || !ap.canTransmit) Result.failure(IllegalStateException("The APRS gateway is offline right now")) else ap.sendMessageAs(a.fromCall, a.toCall, a.text)
                r.onSuccess { id -> if (gatewayPending.size > 500) gatewayPending.clear(); gatewayPending[id] = key }
                log("APRS gateway: ${a.fromCall} → ${a.toCall}: " + r.fold({ "sent" }, { "not sent (${it.message})" }))
                radio(p.protocol)?.sendText(0, r.fold({ "Sent to ${a.toCall} on APRS as ${a.fromCall}" }, { "Not sent: ${it.message}" }), p.fromNodeId)
            }
            org.highbridge.app.aprs.AprsGateway.Action.None -> {}
        }
    }

    /** APRS messages for gateway users go back to them over the mesh, acknowledged on their behalf. */
    private suspend fun onAprsHeard(h: AprsRadio.Heard) {
        if (!store.settings.value.aprsGateway) return
        val key = gateway.meshKeyFor(h.to) ?: return
        val proto = runCatching { ProtocolType.valueOf(key.substringBefore(':')) }.getOrNull() ?: return
        val r = radio(proto) ?: return
        r.sendText(0, "APRS ${h.from}: ${h.text}".take(r.maxPayloadBytes), key.substringAfter(':')).onSuccess {
            h.msgNo?.let { no -> (radio(ProtocolType.APRS) as? AprsRadio)?.sendAck(h.to, h.from, no) }
        }
        log("APRS gateway: ${h.from} → ${h.to} passed to the mesh")
    }

    @Volatile private var lastMtActivity = 0L
    private var lastStationId = 0L

    /** FCC 97.119: in Meshtastic licensed mode, identify at least every 10 minutes while transmitting. */
    private suspend fun stationIdLoop() {
        while (true) {
            delay(30_000)
            val mt = radio(ProtocolType.MESHTASTIC) as? MeshtasticRadio ?: continue
            if (!store.settings.value.autoStationId || !mt.isLicensed) continue
            val now = System.currentTimeMillis()
            if (lastMtActivity <= lastStationId + 5_000) continue
            if (now - lastStationId >= 10 * 60_000L || now - lastMtActivity >= 3 * 60_000L) {
                lastStationId = now
                mt.sendStationId()
            }
        }
    }

    // ---------- Geofences ----------
    private val fenceMonitor = FenceMonitor()
    private val _fenceLog = MutableStateFlow<List<String>>(emptyList())
    val fenceLog = _fenceLog.asStateFlow()
    fun saveFences(rules: List<DesktopFence>) = store.updateSettings { it.copy(geofences = DesktopFence.save(rules)) }
    init {
        scope.launch {
            combine(store.settings, positions) { s, p -> s.geofences to p }.collect { (raw, p) ->
                fenceMonitor.update(DesktopFence.load(raw), p, System.currentTimeMillis()).forEach { alert ->
                    val node = nodes.value[alert.fence.nodeKey]
                    val name = node?.longName?.ifBlank { alert.fence.nodeKey } ?: alert.fence.nodeKey
                    val message = name + (if (alert.inside) " entered " else " left ") + alert.fence.name
                    _fenceLog.update { (listOf(message) + it).take(100) }
                    notify("Highbridge geofence", if (_locked.value) "Geofence crossing" else message, "")
                    val due = automationRules().filter { it.enabled && it.trigger == org.highbridge.app.pro.Automations.Trigger.GEOFENCE &&
                        (it.triggerScope.isBlank() || it.triggerScope == alert.fence.id) && System.currentTimeMillis() - it.lastRunMs >= 60_000 }
                    fireAutomations(due, org.highbridge.app.pro.Automations.Event(name, message, node?.protocol?.shortTag.orEmpty(), nodeKey = alert.fence.nodeKey))
                }
            }
        }
    }

    // ---------- Automations ----------

    private val _automationLog = MutableStateFlow<List<String>>(emptyList())
    val automationLog: StateFlow<List<String>> = _automationLog.asStateFlow()
    fun automationRules() = org.highbridge.app.pro.Automations.load(store.settings.value.automations)
    fun saveAutomations(rules: List<org.highbridge.app.pro.Automations.Rule>) =
        store.updateSettings { it.copy(automations = org.highbridge.app.pro.Automations.save(rules)) }

    private fun fireAutomations(rules: List<org.highbridge.app.pro.Automations.Rule>, e: org.highbridge.app.pro.Automations.Event) {
        rules.forEach { r -> scope.launch { runAutomation(r, e) } }
    }

    /** Runs one rule now. Returns what happened, in plain words. */
    suspend fun runAutomation(r: org.highbridge.app.pro.Automations.Rule, e: org.highbridge.app.pro.Automations.Event = org.highbridge.app.pro.Automations.Event()): String {
        val A = org.highbridge.app.pro.Automations
        // Inside the update, so an edit saved at the same moment isn't undone.
        store.updateSettings { s -> s.copy(automations = A.save(A.load(s.automations).map { if (it.id == r.id) it.copy(lastRunMs = System.currentTimeMillis()) else it })) }
        val grid = home()?.let { (la, lo) -> Geo.maidenhead(la, lo) }
        val text = A.fill(r.text, e, null, grid)
        val outcome = runCatching {
            when (r.action) {
                AutoAction.SEND -> { require(r.target.isNotBlank() && text.isNotBlank()) { "Choose a chat and write the message" }; send(r.target, text)?.let { error(it) }; "sent to ${chatTitle(r.target)}" }
                AutoAction.POSITION -> sendPosition().joinToString { it.second }
                AutoAction.CHECKIN -> broadcastStatus(false).joinToString { it.second }
                AutoAction.WEBHOOK -> kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { A.postWebhook(r.target.trim(), r, e.copy(text = e.text.ifBlank { text }), ifttt = false).getOrThrow() }.let { "web address answered $it" }
                AutoAction.IFTTT -> kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { A.postWebhook(A.iftttUrl(r.target), r, e.copy(text = e.text.ifBlank { text }), ifttt = true).getOrThrow() }.let { "IFTTT answered $it" }
                AutoAction.NOTIFY -> { notify("Highbridge: ${r.name}", text.ifBlank { r.name }, ""); "notification shown" }
            }
        }.fold({ it }, { "failed: ${it.message}" })
        val line = "${LocalTime.now().withNano(0)}  ${r.name}: $outcome"
        _automationLog.update { (listOf(line) + it).take(100) }
        log("Automation $line")
        return outcome
    }

    // ---------- Photos over LoRa ----------

    val media = org.highbridge.core.media.MediaTransferManager({ _radios.value }, { 3_000L })
    // Here, not in the first init block: that one runs before [media] exists.
    init { scope.launch { media.completed.collect { runCatching { onMedia(it) }.onFailure { e -> log("Ignored a damaged photo: ${e.message}") } } } }
    private val mediaDir get() = java.io.File(store.dir, "media").apply { mkdirs() }

    /** Shrinks a photo to a few KB (WebP) and sends it in small pieces. Takes a minute or two on LoRa. */
    suspend fun sendPhoto(conv: String, file: java.io.File): String? {
        val (radio, channel, to) = target(conv) ?: return "Connect the radio first"
        val bytes = runCatching { Photos.compressForLoRa(file.readBytes()) }.getOrElse { return "Couldn't read that picture: ${it.message}" }
        if (bytes.size > 6_000) return "That picture is still too big to send after shrinking it"
        val id = runCatching { media.send(radio.protocol, channel, to, org.highbridge.core.media.MediaType.IMAGE_WEBP, bytes) }.getOrElse { return "Not sent: ${it.message}" }
        val f = java.io.File(mediaDir, "sent_$id.webp").apply { writeBytes(bytes) }
        store.updateMessages { m -> m + (conv to m[conv].orEmpty() + ChatMsg("media-out-$id", conv, "me", store.settings.value.longName.ifBlank { "Me" },
            "Photo · %.1f KB".format(bytes.size / 1024.0), System.currentTimeMillis(), true, "sent", image = f.absolutePath)) }
        return null
    }

    private fun onMedia(m: org.highbridge.core.media.MediaTransferManager.Incoming) {
        val conv = if (m.toNodeId == null) "${m.protocol.name}:ch:${m.channelIndex}" else "${m.protocol.name}:dm:${m.senderId}"
        val name = nodes.value["${m.protocol.name}:${m.senderId}"]?.longName?.ifBlank { null } ?: m.senderName.ifBlank { m.senderId }
        val (text, path) = when (m.mediaType) {
            org.highbridge.core.media.MediaType.IMAGE_WEBP -> {
                val f = java.io.File(mediaDir, "rx_${System.currentTimeMillis()}_${System.nanoTime().toString(36)}.webp").apply { writeBytes(m.data) }
                "Photo · %.1f KB".format(m.data.size / 1024.0) to f.absolutePath
            }
            org.highbridge.core.media.MediaType.VOICE_CODEC2, org.highbridge.core.media.MediaType.VOICE_LIVE ->
                "Voice message (play voice messages in Highbridge for Android)" to null
            else -> "File · ${m.data.size} bytes" to null
        }
        if (m.mediaType == org.highbridge.core.media.MediaType.VOICE_LIVE) return
        store.updateMessages { all -> all + (conv to all[conv].orEmpty() + ChatMsg("media-in-${System.nanoTime()}", conv, m.senderId, name, text, System.currentTimeMillis(), false, image = path)) }
        maybeNotify(conv, name, text)
    }

    /** Sends [text] to a chat. Returns the error message, or null when it went out. */
    suspend fun send(conv: String, text: String, replyTo: String? = null): String? {
        val body = text.trim()
        if (body.isEmpty()) return null
        val p = runCatching { ProtocolType.valueOf(conv.substringBefore(':')) }.getOrNull() ?: return "Unknown chat"
        val radio = radio(p) ?: return "Connect a ${label(p)} radio first"
        val isCh = conv.contains(":ch:")
        val channel = if (isCh) conv.substringAfterLast(':').toIntOrNull() ?: 0 else 0
        val to = if (isCh) null else conv.substringAfter(":dm:")
        val tmpId = "tx-${System.nanoTime()}"
        val me = store.settings.value.longName.ifBlank { "Me" }
        store.updateMessages { m -> m + (conv to m[conv].orEmpty() + ChatMsg(tmpId, conv, "me", me, body, System.currentTimeMillis(), true, "sending", replyTo = replyTo)) }
        predictor.learn(body)
        val r = radio.sendText(channel, body, to, replyTo, false)
        if (p == ProtocolType.MESHTASTIC) lastMtActivity = System.currentTimeMillis()
        store.updateMessages { m ->
            m.mapValues { (_, list) -> list.map { msg -> if (msg.id == tmpId) r.fold({ id -> msg.copy(id = id.ifBlank { tmpId }, status = "sent") }, { msg.copy(status = "failed") }) else msg } }
        }
        return r.exceptionOrNull()?.message?.let { "Not sent: $it" }
    }

    fun markRead(conv: String) {
        val last = store.messages.value[conv]?.lastOrNull()?.timeMs ?: return
        if ((store.settings.value.lastRead[conv] ?: 0) < last) store.updateSettings { it.copy(lastRead = it.lastRead + (conv to last)) }
    }

    /** Shows a chat as unread again, from the newest message someone else sent in it. */
    fun markUnread(conv: String) {
        val lastIn = store.messages.value[conv]?.lastOrNull { !it.mine }?.timeMs ?: return
        store.updateSettings { it.copy(lastRead = it.lastRead + (conv to lastIn - 1)) }
    }

    fun unread(conv: String): Int {
        val since = store.settings.value.lastRead[conv] ?: 0
        return store.messages.value[conv].orEmpty().count { !it.mine && it.timeMs > since }
    }

    fun deleteChat(conv: String) = store.updateMessages { it - conv }

    /**
     * A choice from a chat's right-click menu (see [org.highbridge.app.ui.ChatRemoval]): delete it, leave it and keep its
     * messages, or delete only its messages. [onRadio] is true when the chat is a channel on a connected radio.
     */
    suspend fun removeChat(conv: String, choice: org.highbridge.app.ui.ChatRemoval.Choice, onRadio: Boolean): Result<Unit> = runCatching {
        val cr = org.highbridge.app.ui.ChatRemoval
        val leaves = cr.leavesRadio(conv, onRadio)
        if (leaves && choice != org.highbridge.app.ui.ChatRemoval.Choice.CLEAR) {
            val p = ProtocolType.valueOf(conv.substringBefore(':'))
            removeChannel(p, conv.substringAfterLast(':').toInt()).getOrThrow()
        }
        if (choice != org.highbridge.app.ui.ChatRemoval.Choice.LEAVE_KEEP) deleteChat(conv)
        else if (!leaves) {
            markRead(conv)
            val last = store.messages.value[conv]?.lastOrNull()?.timeMs ?: 0L
            store.updateSettings { it.copy(leftChats = cr.leave(it.leftChats, conv, last)) }
        }
        store.updateSettings { s ->
            s.copy(
                // A chat that's gone from the list, or a channel that's gone from the radio, doesn't stay pinned.
                pinned = if (choice != org.highbridge.app.ui.ChatRemoval.Choice.CLEAR) s.pinned - conv else s.pinned,
                leftChats = if (choice == org.highbridge.app.ui.ChatRemoval.Choice.DELETE) s.leftChats - conv else s.leftChats,
                drafts = if (choice == org.highbridge.app.ui.ChatRemoval.Choice.DELETE) s.drafts - conv else s.drafts,
            )
        }
    }

    fun chatTitle(conv: String): String {
        val p = runCatching { ProtocolType.valueOf(conv.substringBefore(':')) }.getOrNull()
        return if (conv.contains(":ch:")) {
            val idx = conv.substringAfterLast(':').toIntOrNull() ?: 0
            val live = p?.let { radio(it)?.channels?.value?.firstOrNull { c -> c.index == idx }?.name }?.let { mapOf(conv to it) }.orEmpty()
            val name = org.highbridge.core.protocol.ChannelTitles.title(conv, live, store.settings.value.channelTitles)
            name ?: if (idx == 0) (if (p == ProtocolType.MESHCORE) "Public" else if (p == ProtocolType.APRS) "APRS" else "Primary") else "Channel $idx"
        } else {
            val id = conv.substringAfter(":dm:")
            nodes.value["${p?.name}:$id"]?.longName?.takeIf { it.isNotBlank() }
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

    /** Adds the Saint Paul channels and the local radio settings, channels first (a settings change can restart the radio). */
    suspend fun joinSaintPaul(): List<Pair<Boolean, String>> {
        val out = mutableListOf<Pair<Boolean, String>>()
        val mt = radio(ProtocolType.MESHTASTIC) as? MeshtasticRadio
        val mc = radio(ProtocolType.MESHCORE) as? MeshCoreRadio
        if (mt == null && mc == null) return listOf(false to "Connect a Meshtastic or MeshCore radio first")
        if (mt != null) {
            out += StPaulQuickJoin.meshtasticChannels().map { placeChannel(mt, it, "Meshtastic", it.name) }
            val q = StPaulQuickJoin.meshtastic
            out += if (mt.usesLoRa(q.region.code, q.preset.code)) true to "Meshtastic: already on US · Medium Fast"
            else mt.applyLoRa(q).fold({ true to "Meshtastic: set to US · Medium Fast (the radio restarts)" }, { false to "Meshtastic settings: ${it.message}" })
        }
        if (mc != null) {
            out += StPaulQuickJoin.meshCoreChannels().map { placeChannel(mc, it, "MeshCore", it.name) }
            out += mc.applyPreset(StPaulQuickJoin.meshCore, 22).fold({ true to "MeshCore: set to the USA preset" }, { false to "MeshCore settings: ${it.message}" })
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
        if (p == ProtocolType.RETICULUM) return@runCatching rnsChannelLock.withLock {
            require(key.size == EncryptedChannel.keyLengthBytes(p)) { "Invalid Reticulum group key" }
            val fingerprint = RnsGroupSlots.fingerprint(c.name, key)
            val known = store.settings.value.rnsGroupSlots
            val slot = RnsGroupSlots.choose(fingerprint, known, radio.channels.value.map { it.index }.toSet())
            if (radio.channels.value.any { it.index == slot }) {
                return@withLock "Reticulum: $shown is already joined"
            }
            require(radio.channels.value.none { it.name == c.name }) { "A group with this name is already joined. Disconnect before changing its key." }
            // Reserve the identity before opening it; incoming packets may arrive immediately.
            store.updateSettings { it.copy(rnsGroupSlots = it.rnsGroupSlots + (fingerprint to slot.toLong())) }
            radio.applyChannel(c.copy(slotIndex = slot)).getOrThrow()
            "Reticulum: $shown joined in slot $slot"
        }
        radio.channels.value.firstOrNull { it.name == c.name && channelKey(p, it.index)?.contentEquals(key) == true }?.let {
            return@runCatching "${label(p)}: $shown is already on the radio (slot ${it.index})"
        }
        if (c.slotIndex == EncryptedChannel.AUTO_SLOT) (radio as? MeshCoreRadio)?.slotWithSecret(key)?.let { s ->
            val name = radio.channels.value.firstOrNull { it.index == s }?.name ?: shown
            return@runCatching "${label(p)}: $shown is already on the radio as $name (slot $s)"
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

    /**
     * Puts a Meshtastic link's channels in slots 0, 1, 2… in order (the first becomes the primary channel) and empties
     * the slots after them, as "replace" does in the official apps.
     */
    suspend fun replaceMeshtasticChannels(list: List<EncryptedChannel>): List<Pair<Boolean, String>> {
        val radio = radio(ProtocolType.MESHTASTIC) as? MeshtasticRadio ?: return listOf(false to tr("Connect a Meshtastic radio first."))
        val out = mutableListOf<Pair<Boolean, String>>()
        list.take(8).forEachIndexed { i, c ->
            val shown = c.name.ifBlank { "Default" }
            out += radio.applyChannel(c.copy(slotIndex = i)).fold({ true to "Meshtastic: $shown in slot $i" }, { false to "$shown: ${it.message}" })
        }
        radio.channels.value.map { it.index }.filter { it in list.size..7 }.forEach { idx ->
            out += removeChannel(ProtocolType.MESHTASTIC, idx).fold({ true to "Meshtastic: emptied slot $idx" }, { false to (it.message ?: "Couldn't empty slot $idx") })
        }
        log("Meshtastic: replaced channels with ${list.size} from a link")
        return out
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

    /** The bridge's channel pairs as saved, or the old single pair (the two chosen channels) for settings from before pairs. */
    fun bridgeRules(): List<BridgeRule> = org.highbridge.feature.bridge.BridgeRules.decode(store.settings.value.bridgeRules)
        ?: store.settings.value.let { s -> listOf(BridgeRule(org.highbridge.feature.bridge.BridgeRules.id(ProtocolType.MESHTASTIC, s.bridgeChannelMt, ProtocolType.MESHCORE, s.bridgeChannelMc),
            ProtocolType.MESHTASTIC, s.bridgeChannelMt, ProtocolType.MESHCORE, s.bridgeChannelMc)) }

    /** Saves the pairs and, while the bridge runs, uses them straight away. */
    fun setBridgeRules(rules: List<BridgeRule>) {
        store.updateSettings { it.copy(bridgeRules = org.highbridge.feature.bridge.BridgeRules.encode(rules)) }
        bridge?.updateRules(engineRules(rules))
    }

    fun setBridgeRelay(on: Boolean) { store.updateSettings { it.copy(bridgeRelay = on) }; bridge?.setRelayDirect(on) }

    /** Networks whose radio is in licensed (ham) mode, where private channels are never bridged. */
    fun licensedNetworks(): Set<ProtocolType> =
        if ((radio(ProtocolType.MESHTASTIC) as? org.highbridge.protocol.meshtastic.MeshtasticRadio)?.isLicensed == true) setOf(ProtocolType.MESHTASTIC) else emptySet()

    /** Photos and voice go only between Meshtastic and MeshCore. */
    private fun engineRules(rules: List<BridgeRule>) = rules.map { r -> if (r.protocolA == ProtocolType.RETICULUM || r.protocolB == ProtocolType.RETICULUM) r.copy(forwardMedia = false) else r }

    fun startBridge(mode: BridgeMode = BridgeMode.MESHTASTIC_MESHCORE): String? {
        if (mode == BridgeMode.ALL_THREE) return "Choose two networks for this preview"
        val selected = mode.activeProtocols.associateWith { radio(it) ?: return "Connect a ${label(it)} radio first" }
        if (selected.values.any { it.connectionState.value !is ConnectionState.Connected }) return "Connect both networks first"
        val rules = bridgeRules()
        val usable = rules.filter { r -> r.enabled && r.protocolA in mode.activeProtocols && r.protocolB in mode.activeProtocols &&
            selected.getValue(r.protocolA).channels.value.any { it.index == r.channelA } && selected.getValue(r.protocolB).channels.value.any { it.index == r.channelB } }
        if (usable.isEmpty() && !store.settings.value.bridgeRelay) return "Pair at least one channel on each network, or turn on passing on private messages"
        stopBridge()
        resumeBridge = false
        activeBridgeMode = mode
        val engine = MeshBridgeEngine(selected, scope)
        engine.setBridgeMode(mode)
        engine.updateRules(engineRules(rules))
        engine.setRelayDirect(store.settings.value.bridgeRelay)
        engine.licensed = { licensedNetworks() }
        engine.start()
        bridge = engine
        bridgeJob = scope.launch { engine.stats.collect { _bridgeStats.value = it } }
        log("Bridge on: " + mode.label)
        org.highbridge.app.ui.ActivityLog.add("bridge", "Bridge on: ${mode.name}")
        return null
    }

    fun stopBridge() {
        val b = bridge ?: return
        b.stop()
        bridgeJob?.cancel()
        bridge = null
        _bridgeStats.update { it.copy(isRunning = false, lastEvent = "Bridge stopped") }
        log("Bridge off")
        org.highbridge.app.ui.ActivityLog.add("bridge", "Bridge off")
    }

    companion object {
        fun label(p: ProtocolType) = when (p) {
            ProtocolType.MESHTASTIC -> "Meshtastic"
            ProtocolType.MESHCORE -> "MeshCore"
            ProtocolType.RETICULUM -> "Reticulum"
            ProtocolType.APRS -> "APRS"
        }
    }
}
