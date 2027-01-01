// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.radio

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.hoho.android.usbserial.driver.UsbSerialDriver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.highbridge.app.MainActivity
import org.highbridge.app.R
import org.highbridge.app.data.ChannelEntity
import org.highbridge.app.data.GeofenceEntity
import org.highbridge.app.data.MeshDao
import org.highbridge.app.data.MessageEntity
import org.highbridge.app.data.NodeEntity
import org.highbridge.app.data.Prefs
import org.highbridge.app.data.RangeTestEntity
import org.highbridge.app.data.RouteEntity
import org.highbridge.app.data.TelemetryEntity
import org.highbridge.app.data.TrackPointEntity
import org.highbridge.app.data.WaypointEntity
import org.highbridge.app.pro.AirtimeMonitor
import org.highbridge.app.pro.AtakCotBridge
import org.highbridge.app.pro.GeofenceRules
import org.highbridge.app.pro.Automations
import org.highbridge.app.data.NotifyKind
import org.highbridge.app.data.NotifySettings
import org.highbridge.app.pro.Geo
import org.highbridge.app.rns.ReticulumSupport
import org.highbridge.core.media.LoRaImageCompressor
import org.highbridge.core.media.isSupportedCodec2Mode
import org.highbridge.core.media.MediaTransferManager
import org.highbridge.core.media.MediaType
import org.highbridge.core.media.NativeCodec2
import org.highbridge.core.media.VoiceIO
import org.highbridge.core.protocol.ConnectionState
import org.highbridge.core.protocol.EncryptedChannel
import org.highbridge.core.protocol.MeshNode
import org.highbridge.core.protocol.MeshPacket
import org.highbridge.core.protocol.MeshPayload
import org.highbridge.core.protocol.MeshRadio
import org.highbridge.core.protocol.PowerProfile
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.core.protocol.StPaulQuickJoin
import org.highbridge.core.protocol.MeshtasticRegion
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import org.highbridge.core.protocol.RadioEvent
import org.highbridge.core.protocol.link.BleNusStream
import org.highbridge.core.protocol.link.StreamLink
import org.highbridge.core.protocol.link.UsbDevices
import org.highbridge.core.protocol.link.UsbSerialLink
import org.highbridge.feature.bridge.BridgePrefs
import org.highbridge.feature.bridge.MeshBridgeService
import org.highbridge.feature.bridge.TransportRegistry
import org.highbridge.protocol.meshcore.MeshCoreLink
import org.highbridge.protocol.meshcore.MeshCoreRadio
import org.highbridge.protocol.meshtastic.MeshtasticBleLink
import org.highbridge.protocol.meshtastic.MeshtasticRadio
import org.highbridge.protocol.meshtastic.MeshtasticSerialLink
import org.highbridge.protocol.reticulum.RNodeController
import org.highbridge.protocol.reticulum.RNodeParams
import org.highbridge.protocol.reticulum.ReticulumRadio
import org.highbridge.protocol.reticulum.RnsEngine
import java.io.File

/** Owns every connected radio, stores what they hear, and sends on the user's behalf. */
class RadioManager(private val ctx: Context, private val dao: MeshDao, private val prefs: Prefs) {
    /** Battery estimates for each connected radio, keyed "PROTOCOL:nodeId". */
    val battery = org.highbridge.app.pro.BatteryTracker(load = { prefs.batteryGet(it) }, save = { k, v -> prefs.batterySet(k, v) })
    private val powerGuard = org.highbridge.app.pro.PowerSaving.Guard()

    // An unexpected error in a background task becomes a problem report instead of closing the app.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + org.highbridge.app.ui.CrashReports.handler)
    private val _radios = MutableStateFlow<Map<ProtocolType, MeshRadio>>(emptyMap())
    val radios: StateFlow<Map<ProtocolType, MeshRadio>> = _radios
    private val jobs = java.util.concurrent.ConcurrentHashMap<ProtocolType, List<Job>>()
    private val usbLinks = java.util.concurrent.ConcurrentHashMap<ProtocolType, UsbSerialLink>()
    private val reconnectLock = kotlinx.coroutines.sync.Mutex()
    /** One connection attempt at a time per network, so a tap and an automatic reconnect can't both attach a radio. */
    private val linkLocks = ProtocolType.entries.associateWith { kotlinx.coroutines.sync.Mutex() }
    /** Working out what's on a USB port opens it, so only one connection may use USB at a time. Taken before [linkLocks]. */
    private val usbLock = kotlinx.coroutines.sync.Mutex()
    private val reconnectJobs = java.util.concurrent.ConcurrentHashMap<ProtocolType, Job>()

    private val _log = MutableSharedFlow<Pair<ProtocolType, String>>(replay = 200, extraBufferCapacity = 500)
    /** Debug log lines and admin replies from every radio, for the terminal screen. */
    val log = _log.asSharedFlow()
    private val _admin = MutableSharedFlow<RadioEvent.AdminReply>(extraBufferCapacity = 64)
    val adminReplies = _admin.asSharedFlow()
    private val _toast = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val toasts = _toast.asSharedFlow()

    val airtime = AirtimeMonitor(prefs.region.value) { SystemClock.elapsedRealtime() }
    private val _airtimePct = MutableStateFlow(0f)
    val airtimePercent: StateFlow<Float> = _airtimePct

    val myLocation = MutableStateFlow<Pair<Double, Double>?>(null)
    /** Your GPS altitude in metres, when the phone reports one. */
    val myAltitudeM = MutableStateFlow<Double?>(null)
    @Volatile var foreground = false
    @Volatile var openConversation: String? = null

    val media = MediaTransferManager({ _radios.value }, { if (prefs.powerProfile.value.allowBridgeMedia) 3_000L else 6_000L })

    init {
        // Low radio battery: switch that radio to its longest-life plan (if the owner turned this on).
        scope.launch {
            battery.states.collect { all ->
                all.forEach { (key, st) ->
                    val radio = _radios.value.values.firstOrNull { "${it.protocol.name}:${it.myNodeId.value}" == key } ?: return@forEach
                    powerGuard.check(key, st, radio, prefs.radioGuard.value, prefs.radioGuardPct.value)?.let { msg ->
                        notify(radio.protocol.name.lowercase().replaceFirstChar { it.uppercase() } + " radio battery", msg, key.hashCode(), NotifyKind.AUTOMATION)
                    }
                }
            }
        }
        // Slower battery checks on MeshCore radios in Ultra-Low Power.
        scope.launch { prefs.powerProfile.collect { p -> (_radios.value[ProtocolType.MESHCORE] as? org.highbridge.protocol.meshcore.MeshCoreRadio)?.batteryPollMs = pollFor(p) } }
        scope.launch { prefs.chatOptions.collect { o -> (_radios.value[ProtocolType.MESHCORE] as? org.highbridge.protocol.meshcore.MeshCoreRadio)?.let { o.applyTo(it) } } }
        // Remember every channel's name as radios list them, so its chat keeps the name when the radio is away.
        scope.launch {
            @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
            _radios.flatMapLatest { rs ->
                if (rs.isEmpty()) kotlinx.coroutines.flow.flowOf(emptyList())
                else kotlinx.coroutines.flow.combine(rs.values.map { it.channels }) { lists -> lists.flatMap { it.toList() } }
            }.collect { list -> prefs.learnChannelTitles(list.associate { "${it.protocol.name}:ch:${it.index}" to it.name }) }
        }
    }
    private fun pollFor(p: PowerProfile) = if (p == PowerProfile.ULTRA_LOW_POWER) 300_000L else 60_000L
    private val rnsEngine: RnsEngine by lazy { ReticulumSupport.engine(ctx) }

    @Volatile var recordingTrackId: Long? = null
        private set
    /** True while a GPS track is recording; GPS then checks every 10 s. */
    val trackRecording = MutableStateFlow(false)
    /** Points and meters in the track being recorded. */
    val trackStats = MutableStateFlow(0 to 0.0)
    private var lastTrackPoint: Pair<Double, Double>? = null

    /** Your position as you've chosen to share it (exact, or rounded for privacy). */
    fun sharedPosition(lat: Double, lon: Double): Pair<Double, Double> = Geo.fuzz(lat, lon, prefs.sharePrecisionM.value)

    init {
        // APRS is ham radio: never offered to the bridge, so unlicensed mesh traffic can't reach it that way.
        TransportRegistry.provider = { _radios.value - ProtocolType.APRS }
        TransportRegistry.hasConnectedRadios = { (_radios.value - ProtocolType.APRS).isNotEmpty() }
        TransportRegistry.reconnect = { reconnectRemembered() }
        // The bridge and the private-message relay never pass on blocked or ignored senders.
        TransportRegistry.blocked = { p, id -> isBlocked(p.name, id) || ignoredKeys.contains("${p.name}:$id") }
        scope.launch { dao.nodes().collect { list -> ignoredKeys = list.filter { it.ignored }.map { it.key }.toHashSet() } }
        // Android refused the location service type or took the permission away: stop location work, and say why.
        MeshBridgeService.translate = { org.highbridge.app.ui.tr(it) }
        MeshBridgeService.onLocationRefused = { why ->
            scope.launch {
                if (wardriver.state.value.running) wardriver.stop(org.highbridge.app.ui.tr(why))
                if (trackRecording.value) { recordingTrackId = null; trackRecording.value = false }
                _toast.emit(org.highbridge.app.ui.tr(why))
            }
        }
        TransportRegistry.licensed = { if ((_radios.value[ProtocolType.MESHTASTIC] as? org.highbridge.protocol.meshtastic.MeshtasticRadio)?.isLicensed == true) setOf(ProtocolType.MESHTASTIC) else emptySet() }
        createNotificationChannels()
        scope.launch {
            media.completed.collect { m -> runCatching { onMediaComplete(m) }.onFailure { e ->
                _log.emit(m.protocol to "Ignored malformed media: ${e.message ?: e.javaClass.simpleName}")
            } }
        }
        scope.launch { prefs.region.collect { airtime.region = it } }
        scope.launch { stationIdLoop() }
        scope.launch { automationClock() }
        scope.launch { while (true) { delay(20_000); try { trip.tick() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { org.highbridge.app.ui.CrashReports.problem("Trip and SOS", e) } } }
        scope.launch { pruneChannelsLoop() }
        scope.launch { prefs.chatOptions.collect { kotlinx.coroutines.delay(2_000); runCatching { pruneOnce() } } }
        // Keep the home-screen widget current.
        scope.launch {
            kotlinx.coroutines.flow.combine(_radios, dao.unreadCount()) { r, u -> r.keys.map { it.shortTag } to u }
                .collect { (names, unread) -> org.highbridge.app.widget.StatusWidget.update(ctx, names, unread) }
        }
    }

    fun radio(p: ProtocolType) = _radios.value[p]

    val speaker by lazy { Speaker(ctx) }
    /** Trips, check-ins and a repeating SOS. */
    val trip by lazy { org.highbridge.app.kit.TripKeeper(load = prefs::checkup, save = prefs::setCheckup,
        // An SOS and its answers go out even past the airtime allowance; check-ins respect it.
        send = { conv, text -> sendText(conv, text, urgent = org.highbridge.app.kit.SafetyText.isUrgent(text)).isSuccess },
        sosChats = { _radios.value.keys.filter { it == ProtocolType.MESHTASTIC || it == ProtocolType.MESHCORE }.map { "${it.name}:ch:0" } },
        ready = { conv -> _radios.value.keys.any { it.name == conv.substringBefore(':') } },
        position = { myLocation.value?.let { sharedPosition(it.first, it.second) } }, battery = { org.highbridge.app.HighbridgeApp.instance.power.batteryPct.value },
        notify = { t, x -> notify(t, x, t.hashCode(), NotifyKind.SOS) },
        myNames = { listOf(prefs.displayName.value) + _radios.value.values.map { r -> (r as? MeshCoreRadio)?.selfInfo?.value?.name ?: r.discoveredNodes.value.firstOrNull { it.id == r.myNodeId.value }?.longName.orEmpty() } }) }
    @Volatile private var ignoredKeys: Set<String> = emptySet()

    /** Coverage recording for the stpaulmesh.com wardriving maps. */
    val wardriver by lazy { Wardriver(ctx, dao, prefs, scope, { radio(it) }, { !airtime.mustHold() }) }

    /** Readings from repeaters, rooms and sensors over time, for the history charts. */
    val nodeHistory by lazy { org.highbridge.protocol.meshcore.NodeHistory(java.io.File(ctx.filesDir, "node-history")) }

    /** The last packets the MeshCore radio heard on air, newest first, while the packet log is switched on. */
    private val _packetLog = MutableStateFlow<List<RadioEvent.RxLog>>(emptyList())
    val packetLog: StateFlow<List<RadioEvent.RxLog>> = _packetLog
    val receiveMonitor = org.highbridge.app.pro.field.PacketMonitor()
    @Volatile var packetLogOn = false
    fun clearPacketLog() { _packetLog.value = emptyList() }

    /** Repeats heard before their message was saved (a received message's copies can beat the message itself). */
    private val earlyRepeats = object : LinkedHashMap<String, String>() { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, String>?) = size > 200 }
    private val repeatLock = kotlinx.coroutines.sync.Mutex()

    /** Stops showing messages from someone (by protocol and sender id); they're dropped from then on. */
    fun block(protocol: String, fromId: String) {
        prefs.setBlocked(prefs.blocked.value + org.highbridge.app.ui.BlockList.key(protocol, fromId))
        recentByConv.keys.toList().forEach(::clearNotification)
    }
    fun unblock(key: String) { prefs.setBlocked(prefs.blocked.value - key) }
    fun isBlocked(protocol: String, fromId: String) = org.highbridge.app.ui.BlockList.key(protocol, fromId) in prefs.blocked.value
    val meshtastic get() = radio(ProtocolType.MESHTASTIC) as? MeshtasticRadio
    val meshcore get() = radio(ProtocolType.MESHCORE) as? MeshCoreRadio
    val reticulum get() = radio(ProtocolType.RETICULUM) as? ReticulumRadio
    val aprs get() = radio(ProtocolType.APRS) as? org.highbridge.app.aprs.AprsRadio
    val aprsGateway = org.highbridge.app.aprs.AprsGateway({ prefs.aprsGatewayRegs.value }, { prefs.setAprsGatewayRegs(it); aprs?.refreshFilter() })

    // ------------------------------------------------------------------ connecting

    /** [onlyIfIdle] (automatic reconnects) leaves a radio that's already connected alone; the same goes for the others below. */
    @SuppressLint("MissingPermission")
    suspend fun connectBle(device: BluetoothDevice, protocol: ProtocolType, onlyIfIdle: Boolean = false): Result<Unit> {
        if (!onlyIfIdle) stopReconnecting(protocol)
        linkLocks.getValue(protocol).withLock { return attachBle(device, protocol, onlyIfIdle) }
    }

    @SuppressLint("MissingPermission")
    private suspend fun attachBle(device: BluetoothDevice, protocol: ProtocolType, onlyIfIdle: Boolean): Result<Unit> {
        if (onlyIfIdle && radio(protocol) != null) return Result.success(Unit)
        drop(protocol)
        val radio: MeshRadio = runCatching { when (protocol) {
            ProtocolType.MESHTASTIC -> MeshtasticRadio(MeshtasticBleLink(ctx, device))
            ProtocolType.MESHCORE -> MeshCoreRadio(MeshCoreLink(BleNusStream(ctx, device), isSerial = false))
            ProtocolType.RETICULUM -> reticulumRadio(BleNusStream(ctx, device))
            ProtocolType.APRS -> aprsRadio(org.highbridge.core.protocol.link.BleKissStream(ctx, device), device.name ?: device.address)
        } }.getOrElse { return Result.failure(it) }
        return attach(radio).onSuccess { prefs.rememberDevice("BLE|${protocol.name}|${device.address}") }
    }

    /** Opens a USB radio, works out which firmware it runs, and connects with the right protocol. */
    suspend fun connectUsb(driver: UsbSerialDriver, onlyIfIdle: ProtocolType? = null): Result<ProtocolType> = runCatching { usbLock.withLock {
        if (onlyIfIdle != null && radio(onlyIfIdle) != null) return Result.success(onlyIfIdle)
        val usb = ctx.getSystemService(UsbManager::class.java)
        val kind = UsbProbe.detect(usb, driver) ?: error("No Meshtastic, MeshCore or RNode firmware answered on ${UsbDevices.describe(driver.device)}")
        if (onlyIfIdle == null) stopReconnecting(kind)
        linkLocks.getValue(kind).withLock { attachUsb(usb, driver, kind) }
        kind
    } }

    private suspend fun attachUsb(usb: UsbManager, driver: UsbSerialDriver, kind: ProtocolType) {
        drop(kind)
        val link = UsbSerialLink(usb, driver)
        val radio: MeshRadio = when (kind) {
            ProtocolType.MESHTASTIC -> MeshtasticRadio(MeshtasticSerialLink(link))
            ProtocolType.MESHCORE -> MeshCoreRadio(MeshCoreLink(link, isSerial = true))
            ProtocolType.RETICULUM -> reticulumRadio(link)
            ProtocolType.APRS -> error("APRS TNCs are connected with Connect as APRS TNC")
        }
        attach(radio).getOrThrow()
        usbLinks[kind] = link
        prefs.rememberDevice("USB|${kind.name}|%04x:%04x".format(driver.device.vendorId, driver.device.productId))
    }

    // ------------------------------------------------------------------ APRS

    private fun aprsConfig() = org.highbridge.app.aprs.AprsRadio.Config(
        prefs.aprsCall.value.trim().uppercase(), prefs.aprsSymbol.value, prefs.aprsComment.value,
        prefs.aprsPath.value.split(',').map { it.trim().uppercase() }.filter { it.isNotEmpty() },
        prefs.aprsIs.value, prefs.aprsIsHost.value, prefs.aprsRadiusKm.value, { myLocation.value },
        { if (prefs.aprsGateway.value) aprsGateway.calls() else emptySet() }, org.highbridge.app.BuildConfig.VERSION_NAME)

    private fun aprsRadio(link: StreamLink?, name: String?): org.highbridge.app.aprs.AprsRadio {
        require(org.highbridge.app.aprs.AprsFormat.isCallsign(prefs.aprsCall.value.trim())) { "Set your amateur radio call sign in APRS settings first" }
        return org.highbridge.app.aprs.AprsRadio({ aprsConfig() }, link, name)
    }

    /** APRS over the internet only (APRS-IS): see and message stations without a TNC. */
    suspend fun connectAprsInternet(onlyIfIdle: Boolean = false): Result<Unit> = runCatching {
        if (!onlyIfIdle) stopReconnecting(ProtocolType.APRS)
        linkLocks.getValue(ProtocolType.APRS).withLock {
            if (onlyIfIdle && aprs != null) return Result.success(Unit)
            drop(ProtocolType.APRS)
            prefs.setAprsIs(true)
            attach(aprsRadio(null, null)).getOrThrow()
            prefs.rememberDevice("IS|APRS|-")
        }
    }

    /** A KISS TNC paired over classic Bluetooth (serial port profile). */
    @SuppressLint("MissingPermission")
    suspend fun connectAprsSpp(device: BluetoothDevice, onlyIfIdle: Boolean = false): Result<Unit> = runCatching {
        if (!onlyIfIdle) stopReconnecting(ProtocolType.APRS)
        linkLocks.getValue(ProtocolType.APRS).withLock {
            if (onlyIfIdle && aprs != null) return Result.success(Unit)
            drop(ProtocolType.APRS)
            attach(aprsRadio(org.highbridge.core.protocol.link.BluetoothSppStream(device), device.name ?: device.address)).getOrThrow()
            prefs.rememberDevice("SPP|APRS|${device.address}")
        }
    }

    /** A KISS TNC on USB (NinoTNC, Mobilinkd, a LoRa APRS iGate) at [baud]. */
    suspend fun connectAprsUsb(driver: UsbSerialDriver, baud: Int, onlyIfIdle: Boolean = false): Result<Unit> = runCatching {
        if (!onlyIfIdle) stopReconnecting(ProtocolType.APRS)
        usbLock.withLock { linkLocks.getValue(ProtocolType.APRS).withLock {
            if (onlyIfIdle && aprs != null) return Result.success(Unit)
            drop(ProtocolType.APRS)
            val link = UsbSerialLink(ctx.getSystemService(UsbManager::class.java), driver, baud)
            attach(aprsRadio(link, UsbDevices.describe(driver.device))).getOrThrow()
            usbLinks[ProtocolType.APRS] = link
            prefs.rememberDevice("USBK|APRS|%04x:%04x:%d".format(driver.device.vendorId, driver.device.productId, baud))
        } }
    }

    /** Reticulum without a radio: Wi-Fi (AutoInterface) and any TCP hosts from settings. */
    suspend fun startReticulumNetworkOnly(): Result<Unit> = linkLocks.getValue(ProtocolType.RETICULUM).withLock {
        drop(ProtocolType.RETICULUM)
        return attach(runCatching { reticulumRadio(null) }.getOrElse { return Result.failure(it) })
    }

    private var multicastLock: android.net.wifi.WifiManager.MulticastLock? = null

    private fun reticulumRadio(rnodeLink: StreamLink?): ReticulumRadio {
        check(ReticulumSupport.AVAILABLE) { "This edition of Highbridge doesn't include Reticulum." }
        check(ReticulumSupport.isInstalled(ctx)) {
            "Reticulum needs a one-time download first. Open Connect a radio › Reticulum."
        }
        if (prefs.rnsAuto.value && multicastLock == null) runCatching {
            // AutoInterface finds peers with IPv6 multicast; Android drops multicast without this lock.
            multicastLock = ctx.applicationContext.getSystemService(android.net.wifi.WifiManager::class.java)
                .createMulticastLock("highbridge-rns").apply { setReferenceCounted(false); acquire() }
        }
        val opts = RnsEngine.StartOptions(File(ctx.filesDir, "reticulum").absolutePath, prefs.rnsAuto.value,
            prefs.rnsTcpHosts.value.split(',').map { it.trim() }.filter { it.isNotEmpty() }, rnodeLink != null, 1200,
            prefs.displayName.value.ifBlank { "Highbridge user" })
        val params = rnodeLink?.let { rnodeParamsForRegion() }
        return ReticulumRadio(rnsEngine, opts, rnodeLink?.let { RNodeController(it) }, params)
    }

    /** Sensible RNode settings inside the chosen region's band (125 kHz, SF8, CR5, 17 dBm). */
    fun rnodeParamsForRegion(): RNodeParams {
        val r = prefs.region.value
        val centerMHz = ((r.startMHz + r.endMHz) / 2.0)
        return RNodeParams((centerMHz * 1_000_000).toLong(), 125_000, minOf(17, r.powerLimitDbm), 8, 5)
    }

    /** A Meshtastic radio or meshtasticd over its WebSocket API (firmware 2.8.3 and later), ws://… or wss://…. */
    suspend fun connectWebSocket(url: String, onlyIfIdle: Boolean = false): Result<Unit> = runCatching {
        if (!onlyIfIdle) stopReconnecting(ProtocolType.MESHTASTIC)
        linkLocks.getValue(ProtocolType.MESHTASTIC).withLock {
            if (onlyIfIdle && meshtastic != null) return Result.success(Unit)
            org.highbridge.protocol.meshtastic.MeshtasticWebSocketLink.parse(url)
            drop(ProtocolType.MESHTASTIC)
            attach(MeshtasticRadio(org.highbridge.protocol.meshtastic.MeshtasticWebSocketLink(url.trim()))).getOrThrow()
            prefs.rememberDevice("WS|MESHTASTIC|${url.trim()}")
        }
    }

    /** A radio on your Wi-Fi network (Meshtastic port 4403, MeshCore Wi-Fi companion port 5000). */
    suspend fun connectTcp(host: String, protocol: ProtocolType, onlyIfIdle: Boolean = false): Result<Unit> = runCatching {
        require(protocol != ProtocolType.RETICULUM) { "For Reticulum over the network, add a TCP host in Settings" }
        if (protocol == ProtocolType.MESHTASTIC && org.highbridge.protocol.meshtastic.MeshtasticWebSocketLink.isWebSocketAddress(host)) return connectWebSocket(host, onlyIfIdle)
        val (h, p) = host.trim().let { if (':' in it) it.substringBeforeLast(':') to (it.substringAfterLast(':').toIntOrNull()?.takeIf { p -> p in 1..65535 } ?: error("The port after \":\" must be a number from 1 to 65535"))
            else it to when (protocol) { ProtocolType.MESHCORE -> org.highbridge.core.protocol.link.TcpStreamLink.MESHCORE_PORT; ProtocolType.APRS -> 8001
                else -> org.highbridge.core.protocol.link.TcpStreamLink.MESHTASTIC_PORT } }
        if (!onlyIfIdle) stopReconnecting(protocol)
        linkLocks.getValue(protocol).withLock {
            if (onlyIfIdle && radio(protocol) != null) return Result.success(Unit)
            drop(protocol)
            val link = org.highbridge.core.protocol.link.TcpStreamLink(h, p)
            val radio: MeshRadio = when (protocol) {
                ProtocolType.MESHCORE -> MeshCoreRadio(MeshCoreLink(link, isSerial = true))
                ProtocolType.APRS -> aprsRadio(link, "$h:$p")   // Direwolf and other network KISS TNCs
                else -> MeshtasticRadio(MeshtasticSerialLink(link))
            }
            attach(radio).getOrThrow()
            tcpHosts[protocol] = h
            prefs.rememberDevice("TCP|${protocol.name}|$h:$p")
        }
    }

    /** Host of a radio connected over the network, for Wi-Fi firmware updates. */
    val tcpHosts = java.util.concurrent.ConcurrentHashMap<ProtocolType, String>()

    private suspend fun attach(radio: MeshRadio): Result<Unit> {
        jobs.remove(radio.protocol)?.forEach { it.cancel() } // collectors of a radio that dropped
        // Listen first: a MeshCore radio hands over its waiting messages while it connects.
        org.highbridge.app.ui.ActivityLog.add("radio", "${radio.protocol.shortTag}: connecting (${radio.javaClass.simpleName})")
        val attached = RadioAttach.connect(radio, scope, ::onPacket, ::onEvent)
        val r = attached.result
        if (r.isFailure) {
            org.highbridge.app.ui.ActivityLog.add("radio", "${radio.protocol.shortTag}: couldn't connect: ${r.exceptionOrNull()?.let { it.javaClass.simpleName + ": " + it.message.orEmpty().take(120) }}")
            return r
        }
        org.highbridge.app.ui.ActivityLog.add("radio", "${radio.protocol.shortTag}: connected, ${radio.deviceInfo.value ?: "device not identified yet"}")
        if (radio is MeshCoreRadio && prefs.mcRegion.value.isNotBlank()) scope.launch { radio.setRegionScope(prefs.mcRegion.value) }
        // "Join Saint Paul Mesh" tapped before this radio was connected: finish it now.
        if (radio.protocol.name in prefs.stPaulPending.value) scope.launch {
            kotlinx.coroutines.withTimeoutOrNull(45_000) { radio.channels.first { it.isNotEmpty() } }
            delay(1_500)
            val lines = joinSaintPaulOn(radio.protocol)
            if (lines.all { it.first }) prefs.setStPaulPending(prefs.stPaulPending.value - radio.protocol.name)
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                android.widget.Toast.makeText(ctx, "Saint Paul Mesh: " + lines.joinToString("; ") { it.second }, android.widget.Toast.LENGTH_LONG).show()
            }
        }
        _radios.update { it + (radio.protocol to radio) }
        (radio as? org.highbridge.protocol.meshcore.MeshCoreRadio)?.let { mc ->
            mc.batteryPollMs = pollFor(prefs.powerProfile.value); prefs.chatOptions.value.applyTo(mc)
            mc.history = nodeHistory
            scope.launch { runCatching {
                if (kotlinx.coroutines.withTimeoutOrNull(60_000) { mc.selfInfo.first { it != null } } != null) org.highbridge.app.kit.NetworkScan.finishLast(mc, prefs::checkup, prefs::setCheckup)
            } }
            // Reactions from other apps name messages by a hash, so hand back recent messages for them to find.
            scope.launch { runCatching { mc.rememberForReactions(dao.recentMeshCoreTexts(1500).asReversed().map { m ->
                val target = parse(m.conversation)
                org.highbridge.protocol.meshcore.MeshCoreRadio.Stored(m.packetId, if (target.toNodeId == null) target.channel else null, target.toNodeId,
                    m.fromName, m.text, m.outgoing)
            }) } }
        }
        jobs[radio.protocol] = attached.jobs + listOf(
            scope.launch {
                radio.connectionState.collect { s ->
                    if (s is ConnectionState.Error || s is ConnectionState.Disconnected) {
                        if (_radios.value[radio.protocol] === radio) {
                            org.highbridge.app.ui.ActivityLog.add("radio", "${radio.protocol.shortTag}: " + if (s is ConnectionState.Error) "connection lost: ${s.message.take(120)}" else "disconnected")
                            _radios.update { if (it[radio.protocol] === radio) it - radio.protocol else it }; usbLinks.remove(radio.protocol); refreshService()
                            // Stop the dropped radio's own timers (battery polls, heartbeats); a reconnect makes a new one.
                            scope.launch { runCatching { radio.disconnect() } }
                            if (s is ConnectionState.Error) {
                                _toast.emit("${radio.protocol.shortTag}: ${s.message}. Trying to reconnect…")
                                scheduleReconnect(radio.protocol)
                            }
                        }
                    }
                }
            },
        )
        if (radio is ReticulumRadio) rejoinGroups(radio)
        if (radio is org.highbridge.app.aprs.AprsRadio) jobs[radio.protocol] = jobs[radio.protocol].orEmpty() +
            scope.launch { radio.heardMessages.collect { runCatching { onAprsHeard(it) } } }
        refreshService()
        return r
    }

    /** The person chose what to do with this network, so a reconnect that's waiting or trying gives way. */
    private fun stopReconnecting(protocol: ProtocolType) { reconnectJobs.remove(protocol)?.cancel() }

    /** The person's own disconnect: also stops any automatic reconnecting. */
    suspend fun disconnect(protocol: ProtocolType) {
        stopReconnecting(protocol)
        linkLocks.getValue(protocol).withLock { drop(protocol) }
    }

    /** Lets go of the current radio, if there is one. Call with this protocol's [linkLocks] held. */
    private suspend fun drop(protocol: ProtocolType) {
        val r = _radios.value[protocol] ?: return
        jobs.remove(protocol)?.forEach { it.cancel() }
        _radios.update { it - protocol }
        runCatching { r.disconnect() }
        usbLinks.remove(protocol)
        refreshService()
    }

    suspend fun disconnectAll() { ProtocolType.entries.forEach { disconnect(it) } }

    /** Radios you connected before, for the Quick Settings tile. */
    fun hasRememberedRadios(): Boolean = prefs.lastDevices.value.any { it.split('|').size >= 3 }

    /** For the Quick Settings tile: connects the radios you used last, or disconnects them all when any is connected. */
    fun toggleFromTile(onDone: () -> Unit = {}) = scope.launch {
        try { if (_radios.value.isEmpty()) reconnectRemembered() else disconnectAll() } finally { onDone() }
    }

    private fun refreshService() {
        if (_radios.value.isNotEmpty() || BridgePrefs.isEnabled(ctx)) runCatching { MeshBridgeService.start(ctx) }
    }

    /**
     * Six tries, the first soon after the drop: settings changes restart a radio, which is back in
     * about 10 seconds. One loop per protocol however many times the link drops.
     */
    private fun scheduleReconnect(protocol: ProtocolType) {
        if (reconnectJobs[protocol]?.isActive == true) return
        reconnectJobs[protocol] = scope.launch {
            for (wait in listOf(8_000L, 12_000L, 20_000L, 20_000L, 30_000L, 30_000L)) {
                delay(wait)
                if (_radios.value.containsKey(protocol)) return@launch
                runCatching { reconnectRemembered() }
            }
        }
    }

    @SuppressLint("MissingPermission")
    suspend fun reconnectRemembered() = reconnectLock.withLock {
        val bt = ctx.getSystemService(BluetoothManager::class.java)?.adapter
        val usb = ctx.getSystemService(UsbManager::class.java)
        for (entry in prefs.lastDevices.value) {
            val parts = entry.split('|')
            if (parts.size < 3) continue
            val proto = runCatching { ProtocolType.valueOf(parts[1]) }.getOrNull() ?: continue
            if (_radios.value.containsKey(proto)) continue
            when (parts[0]) {
                "BLE" -> bt?.let { runCatching { connectBle(it.getRemoteDevice(parts[2]), proto, onlyIfIdle = true) } }
                "TCP" -> runCatching { connectTcp(parts[2], proto, onlyIfIdle = true) }
                "WS" -> runCatching { connectWebSocket(parts.drop(2).joinToString("|"), onlyIfIdle = true) }
                "USB" -> UsbDevices.drivers(usb).firstOrNull { "%04x:%04x".format(it.device.vendorId, it.device.productId) == parts[2] && usb.hasPermission(it.device) }
                    ?.let { runCatching { connectUsb(it, onlyIfIdle = proto) } }
                "USBK" -> UsbDevices.drivers(usb).firstOrNull { "%04x:%04x".format(it.device.vendorId, it.device.productId) == parts[2].substringBeforeLast(':') && usb.hasPermission(it.device) }
                    ?.let { runCatching { connectAprsUsb(it, parts[2].substringAfterLast(':').toIntOrNull() ?: 9600, onlyIfIdle = true) } }
                "SPP" -> bt?.let { runCatching { connectAprsSpp(it.getRemoteDevice(parts[2]), onlyIfIdle = true) } }
                "IS" -> runCatching { connectAprsInternet(onlyIfIdle = true) }
            }
        }
    }

    private fun conversationKey(protocol: ProtocolType, channel: Int, toNodeId: String?, fromId: String) =
        if (toNodeId == null) "${protocol.name}:ch:$channel" else "${protocol.name}:dm:$fromId"

    // ------------------------------------------------------------------ incoming

    private fun conversationOf(p: MeshPacket): String = conversationKey(p.protocol, p.channelIndex, p.toNodeId, p.fromNodeId)

    private suspend fun onPacket(p: MeshPacket) {
        // Blocked and ignored senders first, so nothing of theirs is stored, shown, notified, reassembled as a photo or voice
        // note, passed through the APRS gateway, fed to automations or mirrored to the watch.
        if (isBlocked(p.protocol.name, p.fromNodeId) || dao.node("${p.protocol.name}:${p.fromNodeId}")?.ignored == true) return
        receiveMonitor.observe(p)
        media.onPacket(p)
        // APRS gateway: direct messages to this node from Meshtastic or MeshCore.
        if (prefs.aprsGateway.value && p.toNodeId != null && p.protocol != ProtocolType.APRS && p.protocol != ProtocolType.RETICULUM) {
            (p.payload as? MeshPayload.Text)?.let { t -> handleGateway(p, t.body) }
        }
        val tp = p.payload as? MeshPayload.Text ?: return
        val text = tp.body
        if (dao.countPacket(p.packetId, p.protocol.name) > 0) return
        val conv = conversationOf(p)
        val bridged = Regex("^\\[(MT|MC|RNS)]").containsMatchIn(text)
        repeatLock.withLock {
            dao.insertMessage(MessageEntity(packetId = p.packetId, protocol = p.protocol.name, conversation = conv, fromId = p.fromNodeId,
                fromName = p.fromShortName, text = text, timeMs = p.timestampMs, outgoing = false, status = 4, viaBridge = bridged,
                read = tp.emoji || (conv == openConversation && foreground), replyTo = tp.replyTo, emoji = tp.emoji, hops = p.hops, pathBytes = p.pathHashBytes, relay = p.relayNode,
                repeats = if (p.protocol == ProtocolType.MESHCORE) synchronized(earlyRepeats) { earlyRepeats.remove(p.packetId) } else null))
        }
        if (!tp.emoji && !(foreground && conv == openConversation)) notifyMessage(conv, p.fromShortName, text)
        if (!tp.emoji && (p.protocol == ProtocolType.MESHTASTIC || p.protocol == ProtocolType.MESHCORE)) {
            val key = "${p.protocol.name}:${p.fromNodeId}"
            trip.onMessage(conv, key, dao.node(key)?.longName?.ifBlank { null } ?: p.fromShortName, text)
        }
        if (!tp.emoji) fireAutomations(Automations.matchMessage(automationRules(), conv, text, System.currentTimeMillis()),
            Automations.Event(p.fromShortName, text, p.protocol.shortTag, conv))
    }

    private suspend fun onEvent(e: RadioEvent) {
        if (e is RadioEvent.RxLog) receiveMonitor.observe(e)
        if (e is RadioEvent.Ack && e.protocol == ProtocolType.APRS) gatewayPending.remove(e.packetId)?.let { key ->
            val proto = runCatching { ProtocolType.valueOf(key.substringBefore(':')) }.getOrNull()
            if (proto != null) radio(proto)?.sendText(0, if (e.delivered) "APRS: delivered ✓" else "APRS: not acknowledged (${e.reason ?: "no reply"})", key.substringAfter(':'))
            return
        }
        val proto = e.protocol.name
        wardriver.onEvent(e)
        when (e) {
            is RadioEvent.Waypoint -> {
                if (isBlocked(proto, e.fromId)) return   // map pins from blocked senders are dropped like their messages
                val key = "$proto:${e.id}"
                if (e.deleted) dao.deleteWaypoint(key) else {
                    val isNew = dao.waypointNow(key) == null
                    dao.upsertWaypoint(WaypointEntity(key, proto, e.id, e.name, e.description, e.lat, e.lon, e.icon, e.expireMs, e.fromId, System.currentTimeMillis()))
                    if (isNew) notify("Waypoint: ${e.name.ifBlank { "pin" }}", "Shared by ${dao.node("$proto:${e.fromId}")?.shortName ?: e.fromId}", "wp$key".hashCode(), NotifyKind.WAYPOINT)
                }
            }
            is RadioEvent.RxLog -> if (packetLogOn) _packetLog.update { (listOf(e) + it).take(500) }
            is RadioEvent.Repeat -> repeatLock.withLock {
                val copy = org.highbridge.app.ui.HeardCopy(e.path, e.snr, e.rssi, e.timeMs)
                val now = dao.repeatsOf(e.packetId)
                if (dao.setRepeats(e.packetId, org.highbridge.app.ui.HeardCopy.add(now, copy)) == 0)
                    synchronized(earlyRepeats) { earlyRepeats[e.packetId] = org.highbridge.app.ui.HeardCopy.add(earlyRepeats[e.packetId], copy) }
            }
            is RadioEvent.NodeUpdated -> saveNode(e.node)
            is RadioEvent.Position -> {
                val key = "$proto:${e.nodeId}"
                val old = dao.node(key)
                dao.upsertNode((old ?: NodeEntity(key, proto, e.nodeId, e.nodeId.takeLast(4), e.nodeId)).copy(lat = e.lat, lon = e.lon, altM = e.altitudeM ?: old?.altM, lastHeardMs = System.currentTimeMillis()))
                checkGeofences(key, old?.shortName ?: e.nodeId, e.lat, e.lon)
                if (prefs.atakEnabled.value) dao.node(key)?.let { n -> AtakCotBridge.buildCotXml(n.toMeshNode())?.let { AtakCotBridge.sendUdp(it) } }
            }
            is RadioEvent.Telemetry -> {
                // The connected radio's own battery goes to the estimator.
                if (e.nodeId == _radios.value[e.protocol]?.myNodeId?.value && (e.voltage != null || e.batteryPct != null))
                    battery.add("$proto:${e.nodeId}", System.currentTimeMillis(), e.voltage, e.batteryPct)
                dao.insertTelemetry(TelemetryEntity(nodeKey = "$proto:${e.nodeId}", timeMs = e.timeMs, battery = e.batteryPct,
                voltage = e.voltage, channelUtil = e.channelUtil, airUtilTx = e.airUtilTx, temperatureC = e.temperatureC, humidityPct = e.humidityPct, pressureHpa = e.pressureHpa))
                if (e.readings.isNotEmpty()) _readings.update { m ->
                    val key = "$proto:${e.nodeId}"
                    m + (key to ((m[key].orEmpty().associateBy { it.name } + e.readings.associateBy { it.name }).values.toList()))
                }
            }
            is RadioEvent.Route -> dao.insertRoute(RouteEntity(protocol = proto, destId = e.destId, hops = e.hops.joinToString(","), snrs = e.snrTowards.joinToString(","),
                hopsBack = e.hopsBack.joinToString(","), snrsBack = e.snrBack.joinToString(","), timeMs = System.currentTimeMillis()))
            is RadioEvent.RangeTest -> dao.insertRange(RangeTestEntity(protocol = proto, fromId = e.fromId, text = e.text, snr = e.snr, rssi = e.rssi,
                lat = myLocation.value?.first, lon = myLocation.value?.second, timeMs = e.timeMs))
            is RadioEvent.Ack -> {
                dao.setStatus(e.packetId, if (e.delivered) 2 else 3)
                // Refusals and held-back sends get a sentence, not just a red mark.
                if (!e.delivered && e.protocol == ProtocolType.MESHTASTIC) org.highbridge.protocol.meshtastic.RoutingReasons.explain(e.reason)?.let { _toast.emit(org.highbridge.app.ui.tr(it)) }
            }
            is RadioEvent.Heard -> {
                if (e.fromId.startsWith("name:")) return
                val key = "$proto:${e.fromId}"
                dao.node(key)?.let { dao.upsertNode(it.copy(snr = e.snr ?: it.snr, rssi = e.rssi ?: it.rssi, hops = e.hops ?: it.hops, lastHeardMs = System.currentTimeMillis())) }
            }
            is RadioEvent.AdminReply -> { _admin.emit(e); _log.emit(e.protocol to "← ${e.fromId}: ${e.text}") }
            is RadioEvent.Notice -> when (e.kind) {
                org.highbridge.core.protocol.NoticeKind.NEW_CONTACT ->
                    notify(if (e.protocol == ProtocolType.MESHTASTIC) e.text else "New contact: ${e.text}", "Heard on ${e.protocol.shortTag}", "nc${e.nodeId}".hashCode(), NotifyKind.NEW_CONTACT)
                org.highbridge.core.protocol.NoticeKind.CONTACTS_FULL ->
                    notify("Radio contact list full", "Remove some contacts, or let the radio replace the oldest (MeshCore settings).", "full$proto".hashCode(), NotifyKind.RADIO)
                org.highbridge.core.protocol.NoticeKind.CONTACT_DROPPED ->
                    notify("Contact replaced", "${e.text} was removed to make room for a new contact.", "drop${e.nodeId}".hashCode(), NotifyKind.RADIO)
            }
            is RadioEvent.Log -> _log.emit(e.protocol to e.line)
            is RadioEvent.Airtime -> {
                if (e.protocol == ProtocolType.MESHTASTIC) lastMtTx = System.currentTimeMillis()
                airtime.recordTx(e.txMs)
                _airtimePct.value = airtime.dutyCyclePercent()
                if (airtime.shouldWarn()) _toast.emit("Airtime is at ${"%.1f".format(airtime.dutyCyclePercent())}% of the hour. ${prefs.region.value.label} allows ${prefs.region.value.dutyCyclePercent}%.")
            }
        }
    }

    private suspend fun saveNode(n: MeshNode) {
        val key = "${n.protocol.name}:${n.id}"
        val old = dao.node(key)
        // "Heard again after a quiet spell" automations.
        if (old != null && n.lastHeardMs > old.lastHeardMs) {
            val away = (n.lastHeardMs - old.lastHeardMs) / 60_000
            val due = automationRules().filter { r -> r.enabled && r.trigger == Automations.Trigger.NODE_BACK &&
                (r.triggerScope.isBlank() || r.triggerScope == key) && away >= (r.triggerValue.toLongOrNull() ?: 60) && System.currentTimeMillis() - r.lastRunMs >= 60_000 }
            if (due.isNotEmpty()) fireAutomations(due, Automations.Event(n.longName.ifBlank { n.shortName }, "back after $away min", n.protocol.shortTag, nodeKey = key))
        }
        // "A node's battery gets low" automations.
        if (old != null) {
            val low = Automations.lowNodeBattery(automationRules(), key, old.battery, n.batteryPct, System.currentTimeMillis())
            if (low.isNotEmpty()) fireAutomations(low, Automations.Event(old.longName.ifBlank { n.longName.ifBlank { n.shortName } }, "battery ${n.batteryPct}%", n.protocol.shortTag, nodeKey = key))
        }
        val nick = prefs.nicknames.value[key]
        if (nick != null && n.longName.isNotBlank() && n.longName != nick && prefs.nodeOwnNames.value[key] != n.longName)
            prefs.setNicknames(prefs.nicknames.value, prefs.nodeOwnNames.value + (key to n.longName))
        dao.upsertNode(NodeEntity(key, n.protocol.name, n.id, n.shortName, nick ?: n.longName, n.latitude ?: old?.lat, n.longitude ?: old?.lon,
            n.batteryPct ?: old?.battery, n.voltage ?: old?.voltage, n.snr ?: old?.snr, n.rssi ?: old?.rssi,
            n.hopsAway.takeIf { it >= 0 } ?: old?.hops, maxOf(n.lastHeardMs, old?.lastHeardMs ?: 0), old?.favorite ?: false,
            ignored = old?.ignored ?: false, altM = old?.altM))
    }

    /** The newest value of every sensor each node has reported since the app started, keyed "PROTOCOL:id". */
    private val _readings = MutableStateFlow<Map<String, List<org.highbridge.core.protocol.SensorReading>>>(emptyMap())
    val readings: StateFlow<Map<String, List<org.highbridge.core.protocol.SensorReading>>> = _readings

    /** Gives a node your own name on this device, or takes it away when [nickname] is blank. */
    fun setNickname(key: String, nickname: String) = scope.launch {
        val nicks = org.highbridge.app.ui.Nicknames.set(prefs.nicknames.value, key, nickname)
        val node = dao.node(key)
        var own = prefs.nodeOwnNames.value
        val newNick = nicks[key]
        if (newNick != null) {
            if (key !in own && node != null) own = own + (key to node.longName)
            node?.let { dao.upsertNode(it.copy(longName = newNick)) }
        } else {
            own[key]?.let { name -> node?.let { dao.upsertNode(it.copy(longName = name)) } }
            own = own - key
        }
        prefs.setNicknames(nicks, own)
    }

    /** Deletes channel messages older than the chat options allow, every hour (and when the option changes). */
    private suspend fun pruneChannelsLoop() {
        while (true) { kotlinx.coroutines.delay(3_600_000L); runCatching { pruneOnce() } }
    }

    private suspend fun pruneOnce() {
        val cutoff = org.highbridge.app.ui.ChannelRetention.cutoff(prefs.chatOptions.value.channelRetentionDays) ?: return
        val pinned = prefs.pinnedChats.value
        dao.channelConversationsBefore(cutoff).filterNot { it in pinned }.forEach { dao.deleteConversationBefore(it, cutoff) }
    }

    private val fenceState = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    private suspend fun checkGeofences(nodeKey: String, name: String, lat: Double, lon: Double) {
        for (g in dao.activeGeofences()) {
            if (g.nodeKey != null && g.nodeKey != nodeKey) continue
            val kind = runCatching { GeofenceRules.Kind.valueOf(g.kind) }.getOrNull() ?: continue
            val inside = GeofenceRules.isInside(kind, Geo.parsePoints(g.points), g.radiusM, lat, lon)
            val k = "${g.rowId}|$nodeKey"
            val was = fenceState.put(k, inside)
            if (was != null && was != inside && (inside || g.alertOnExit)) {
                val what = "$name ${if (inside) "entered" else if (kind == GeofenceRules.Kind.TRAIL) "drifted off" else "left"} ${g.name}"
                notify("Geofence: ${g.name}", what, "fence$k".hashCode(), NotifyKind.GEOFENCE)
                fireAutomations(automationRules().filter { it.enabled && it.trigger == Automations.Trigger.GEOFENCE && System.currentTimeMillis() - it.lastRunMs >= 60_000 },
                    Automations.Event(name, what, nodeKey.substringBefore(':'), nodeKey = nodeKey))
            }
        }
    }

    private val livePlayer by lazy { VoiceIO.LivePlayer() }
    /** Sound received so far in the latest live transmissions, oldest first. Only the one media collector uses it. */
    private val liveIn = LinkedHashMap<String, MutableList<Short>>()

    /** A live push-to-talk block: play it now, and keep the whole session as one voice message. */
    private suspend fun onLiveVoice(m: MediaTransferManager.Incoming) {
        if (m.data.size < 4) return
        val mode = m.data[0].toInt(); val session = m.data[1].toInt() and 0xFF
        if (!isSupportedCodec2Mode(mode)) {
            _log.emit(m.protocol to "Ignored live voice in unsupported Codec2 mode $mode")
            return
        }
        val pcm = NativeCodec2(mode).use { it.decodeToPcm8k(m.data.copyOfRange(3, m.data.size)) }
        val conv = conversationKey(m.protocol, m.channelIndex, m.toNodeId, m.senderId)
        if (!mutedOnRadio(conv) && prefs.notifyLevel(conv) != "NONE") livePlayer.enqueue(pcm)
        // The key names a file, so keep only characters that can't step outside the media folder.
        val key = "live-${m.senderId.replace(Regex("[^A-Za-z0-9_-]"), "_").take(64)}-$session"
        val all = liveIn.getOrPut(key) { mutableListOf() }
        val first = all.isEmpty()
        all.addAll(pcm.toList())
        val f = File(File(ctx.filesDir, "media").apply { mkdirs() }, "$key.wav").apply { writeBytes(VoiceIO.toWav(all.toShortArray())) }
        val label = "Live voice · ${all.size / VoiceIO.SAMPLE_RATE}s"
        if (first) {
            dao.insertMessage(MessageEntity(packetId = key, protocol = m.protocol.name, conversation = conv, fromId = m.senderId, fromName = m.senderName,
                text = label, timeMs = System.currentTimeMillis(), outgoing = false, mediaType = MediaType.VOICE_CODEC2.name, mediaPath = f.absolutePath))
            notifyMessage(conv, m.senderName, "Talking live…")
        } else dao.updateMedia(key, label, f.absolutePath, System.currentTimeMillis())
        if (liveIn.size > 20) liveIn.keys.filter { it != key }.take(liveIn.size - 20).forEach { liveIn.remove(it) }
    }

    /** Sends one second of push-to-talk audio. [session] groups the blocks of one transmission. */
    suspend fun sendLiveBlock(conversation: String, session: Int, seq: Int, pcm: ShortArray): Result<Unit> = runCatching {
        airtimeHold()?.let { throw it }
        val t = parse(conversation)
        val bits = NativeCodec2(NativeCodec2.MODE_700C).use { it.encodePcm8k(pcm) }
        media.send(t.protocol, t.channel, t.toNodeId, MediaType.VOICE_LIVE, byteArrayOf(NativeCodec2.MODE_700C.toByte(), session.toByte(), seq.toByte()) + bits)
    }

    /** Keeps your side of a live transmission in the chat once you let go. */
    suspend fun saveLiveSent(conversation: String, pcm: ShortArray) {
        if (pcm.isEmpty()) return
        val t = parse(conversation)
        val f = File(File(ctx.filesDir, "media").apply { mkdirs() }, "live_sent_${System.currentTimeMillis()}.wav").apply { writeBytes(VoiceIO.toWav(pcm)) }
        dao.insertMessage(MessageEntity(packetId = "media-live-${System.nanoTime()}", protocol = t.protocol.name, conversation = conversation, fromId = "me", fromName = "You",
            text = "Live voice · ${pcm.size / VoiceIO.SAMPLE_RATE}s", timeMs = System.currentTimeMillis(), outgoing = true, status = 1,
            mediaType = MediaType.VOICE_CODEC2.name, mediaPath = f.absolutePath))
    }

    private suspend fun onMediaComplete(m: MediaTransferManager.Incoming) {
        if (isBlocked(m.protocol.name, m.senderId)) return
        val dir = File(ctx.filesDir, "media").apply { mkdirs() }
        if (m.mediaType == MediaType.VOICE_LIVE) { onLiveVoice(m); return }
        val stamp = "${System.currentTimeMillis()}_${System.nanoTime().toString(36)}" // two can arrive in the same millisecond
        val (file, label) = when (m.mediaType) {
            MediaType.IMAGE_WEBP -> File(dir, "img_$stamp.webp").also { it.writeBytes(m.data) } to "Photo"
            MediaType.VOICE_CODEC2 -> {
                val (mode, bits) = VoiceIO.unpack(m.data)
                if (!isSupportedCodec2Mode(mode)) {
                    _log.emit(m.protocol to "Ignored voice message in unsupported Codec2 mode $mode")
                    return
                }
                val pcm = NativeCodec2(mode).use { it.decodeToPcm8k(bits) }
                File(dir, "voice_$stamp.wav").also { it.writeBytes(VoiceIO.toWav(pcm)) } to "Voice message · ${pcm.size / VoiceIO.SAMPLE_RATE}s"
            }
            MediaType.BINARY_FILE -> File(dir, "file_$stamp.bin").also { it.writeBytes(m.data) } to "File"
            MediaType.VOICE_LIVE -> return
        }
        val conv = conversationKey(m.protocol, m.channelIndex, m.toNodeId, m.senderId)
        dao.insertMessage(MessageEntity(packetId = "media-${file.name}", protocol = m.protocol.name, conversation = conv, fromId = m.senderId,
            fromName = m.senderName, text = label, timeMs = System.currentTimeMillis(), outgoing = false, mediaType = m.mediaType.name, mediaPath = file.absolutePath))
        notifyMessage(conv, m.senderName, label)
    }

    // ------------------------------------------------------------------ automations

    fun automationRules() = Automations.load(prefs.automations.value)
    /** The last results, newest first, for the Automations screen. */
    val automationLog = MutableStateFlow<List<String>>(emptyList())
    private val autoLock = kotlinx.coroutines.sync.Mutex()
    private var lastBattery: Int? = null

    private fun fireAutomations(rules: List<Automations.Rule>, e: Automations.Event) {
        if (rules.isEmpty()) return
        scope.launch { rules.forEach { runCatching { runAutomation(it, e) } } }
    }

    /** Runs one rule now (also used by the Test button) and records when it ran. */
    suspend fun runAutomation(r: Automations.Rule, e: Automations.Event = Automations.Event()) {
        autoLock.withLock {
            prefs.updateAutomations { Automations.save(Automations.load(it).map { rule -> if (rule.id == r.id) rule.copy(lastRunMs = System.currentTimeMillis()) else rule }) }
        }
        val battery = org.highbridge.app.HighbridgeApp.instance.power.batteryPct.value
        val grid = myLocation.value?.let { Geo.maidenhead(it.first, it.second) }
        val text = Automations.fill(r.text, e, battery, grid)
        val result: Result<String> = runCatching {
            when (r.action) {
                Automations.Action.SEND -> { require(r.target.isNotBlank() && text.isNotBlank()) { "Choose a chat and write the message" }
                    sendText(r.target, text).getOrThrow(); "sent to ${conversationTitle(r.target)}" }
                Automations.Action.POSITION -> { val p = myLocation.value?.let { sharedPosition(it.first, it.second) } ?: error("No location yet")
                    _radios.value.values.filter { it.protocol != ProtocolType.APRS || prefs.aprsBeacon.value }.forEach { it.sendPosition(p.first, p.second, myAltitudeM.value?.toInt()) }
                    "position sent" }
                Automations.Action.CHECKIN -> "checked in on " + broadcastStatus(false).joinToString().ifBlank { error("No radio connected") }
                Automations.Action.WEBHOOK -> withContext(Dispatchers.IO) { Automations.postWebhook(r.target.trim(), r, e.copy(text = e.text.ifBlank { text }), ifttt = false).getOrThrow() }.let { "web address answered $it" }
                Automations.Action.IFTTT -> withContext(Dispatchers.IO) { Automations.postWebhook(Automations.iftttUrl(r.target), r, e.copy(text = e.text.ifBlank { text }), ifttt = true).getOrThrow() }.let { "IFTTT answered $it" }
                Automations.Action.NOTIFY -> { notify(r.name, text.ifBlank { e.text }, "auto${r.id}".hashCode(), NotifyKind.AUTOMATION); "notification shown" }
            }
        }
        val line = "%tR %s: %s".format(java.util.Date(), r.name, result.fold({ it }, { "failed (${it.message})" }))
        automationLog.update { (listOf(line) + it).take(30) }
    }

    private fun conversationTitle(conv: String) = conv.substringAfterLast(':')

    private var lastQuietCheck = System.currentTimeMillis()

    /** "A node goes quiet" automations: one alert when a watched node's silence reaches the rule's minutes. */
    private suspend fun checkQuietNodes(rules: List<Automations.Rule>) {
        val now = System.currentTimeMillis()
        val since = lastQuietCheck; lastQuietCheck = now
        if (rules.none { it.enabled && it.trigger == Automations.Trigger.NODE_QUIET }) return
        val nodes = dao.nodesNow().filter { !it.ignored }
        val byKey = nodes.associateBy { it.key }
        Automations.quietNodes(rules, nodes.associate { it.key to it.lastHeardMs }, nodes.filter { it.favorite }.map { it.key }.toSet(), since, now)
            .forEach { (r, k) ->
                val n = byKey[k] ?: return@forEach
                fireAutomations(listOf(r), Automations.Event(n.longName.ifBlank { n.shortName }, "quiet for ${(now - n.lastHeardMs) / 60_000} min",
                    runCatching { ProtocolType.valueOf(n.protocol).shortTag }.getOrDefault(n.protocol), nodeKey = k))
            }
    }

    /** Checks scheduled and battery rules twice a minute. */
    private suspend fun automationClock() {
        while (true) {
            delay(20_000)
            val rules = automationRules()
            if (rules.none { it.enabled }) continue
            fireAutomations(Automations.dueOnSchedule(rules, java.time.LocalDateTime.now(), System.currentTimeMillis()), Automations.Event())
            val b = org.highbridge.app.HighbridgeApp.instance.power.batteryPct.value
            val prev = lastBattery; lastBattery = b
            if (b != null && prev != null) fireAutomations(rules.filter { r -> r.enabled && r.trigger == Automations.Trigger.BATTERY &&
                (r.triggerValue.toIntOrNull() ?: 20).let { lim -> b <= lim && prev > lim } }, Automations.Event(text = "battery $b%"))
            checkQuietNodes(rules)
        }
    }

    // ------------------------------------------------------------------ Join Saint Paul Mesh

    /**
     * Sets up for the local mesh: US band, Meshtastic Medium Fast with the West7th and StPaul channels, MeshCore USA/Canada
     * with the West Seventh and St Paul channels. Radios not connected yet are set up as soon as they connect.
     * Returns one line per step: (done, what happened).
     */
    suspend fun joinSaintPaul(): List<Pair<Boolean, String>> {
        prefs.setRegion(MeshtasticRegion.US)
        val out = mutableListOf(true to "Region set to United States (902–928 MHz)")
        val pending = mutableSetOf<String>()
        for (p in listOf(ProtocolType.MESHTASTIC, ProtocolType.MESHCORE)) {
            if (radio(p) == null) { pending += p.name; out += true to "${if (p == ProtocolType.MESHTASTIC) "Meshtastic" else "MeshCore"}: will be set up when you connect that radio" }
            else { val lines = joinSaintPaulOn(p); out += lines; if (!lines.all { it.first }) pending += p.name }
        }
        prefs.setStPaulPending(pending)
        return out
    }

    /** Channel first, then radio settings, because a settings change can restart the radio. */
    suspend fun joinSaintPaulOn(p: ProtocolType): List<Pair<Boolean, String>> {
        val out = mutableListOf<Pair<Boolean, String>>()
        when (p) {
            ProtocolType.MESHTASTIC -> {
                val mt = meshtastic ?: return listOf(false to "Meshtastic radio not connected")
                out += StPaulQuickJoin.meshtasticChannels().map { placeStPaulChannel(mt, it, "Meshtastic") }
                val q = StPaulQuickJoin.meshtastic
                out += if (mt.usesLoRa(q.region.code, q.preset.code)) true to "Meshtastic: already on US · Medium Fast"
                else mt.applyLoRa(q).fold({ true to "Meshtastic: set to US · Medium Fast (the radio restarts)" }, { false to "Meshtastic settings: ${it.message}" })
            }
            ProtocolType.MESHCORE -> {
                val mc = meshcore ?: return listOf(false to "MeshCore radio not connected")
                out += StPaulQuickJoin.meshCoreChannels().map { placeStPaulChannel(mc, it, "MeshCore") }
                out += mc.applyPreset(StPaulQuickJoin.meshCore, 22).fold({ true to "MeshCore: set to the USA preset" }, { false to "MeshCore settings: ${it.message}" })
            }
            else -> {}
        }
        return out
    }

    /** Adds one local channel unless the radio already has a channel by that name, so joining twice adds nothing twice. */
    private suspend fun placeStPaulChannel(radio: MeshRadio, c: EncryptedChannel, label: String): Pair<Boolean, String> {
        radio.channels.value.firstOrNull { it.name == c.name }?.let { return true to "$label: ${c.name} channel already on the radio (slot ${it.index})" }
        return applyChannel(c).fold({ true to "$label: ${c.name} channel added (slot ${it.slotIndex})" }, { false to "$label: ${c.name} channel: ${it.message}" })
    }

    // ------------------------------------------------------------------ APRS gateway and station ID

    private var aprsFilterAt: Pair<Double, Double>? = null

    private suspend fun handleGateway(p: MeshPacket, text: String) {
        val key = "${p.protocol.name}:${p.fromNodeId}"
        when (val a = aprsGateway.onMeshDirect(key, text)) {
            is org.highbridge.app.aprs.AprsGateway.Action.Reply -> radio(p.protocol)?.sendText(0, a.text, p.fromNodeId)
            is org.highbridge.app.aprs.AprsGateway.Action.SendAprs -> {
                val ap = aprs
                val r = when {
                    ap == null || !ap.canTransmit -> Result.failure(IllegalStateException("The APRS gateway is offline right now"))
                    else -> ap.sendMessageAs(a.fromCall, a.toCall, a.text)
                }
                r.onSuccess { id -> if (gatewayPending.size > 500) gatewayPending.clear(); gatewayPending[id] = key }
                radio(p.protocol)?.sendText(0, r.fold({ "Sent to ${a.toCall} on APRS as ${a.fromCall}" }, { "Not sent: ${it.message}" }), p.fromNodeId)
            }
            org.highbridge.app.aprs.AprsGateway.Action.None -> {}
        }
    }

    /** APRS message id -> mesh user it came from, to tell them when it's acknowledged. */
    private val gatewayPending = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** APRS messages for gateway users go back to them over the mesh, acknowledged on their behalf. */
    private suspend fun onAprsHeard(h: org.highbridge.app.aprs.AprsRadio.Heard) {
        if (!prefs.aprsGateway.value || isBlocked(ProtocolType.APRS.name, h.from)) return
        val key = aprsGateway.meshKeyFor(h.to) ?: return
        val proto = runCatching { ProtocolType.valueOf(key.substringBefore(':')) }.getOrNull() ?: return
        if (isBlocked(proto.name, key.substringAfter(':'))) return
        val r = radio(proto) ?: return
        r.sendText(0, "APRS ${h.from}: ${h.text}".take(r.maxPayloadBytes), key.substringAfter(':')).onSuccess {
            h.msgNo?.let { no -> aprs?.sendAck(h.to, h.from, no) }   // only once it's on its way over the mesh
        }
    }

    private var lastMtTx = 0L
    private var lastStationId = 0L

    /**
     * FCC 97.119: identify at least every 10 minutes while transmitting and at the end. In licensed mode the
     * node's user record carries the call sign, so re-broadcast it after a quiet spell or every 10 minutes of activity.
     */
    private suspend fun stationIdLoop() {
        while (true) {
            delay(30_000)
            val mt = meshtastic ?: continue
            if (!prefs.autoStationId.value || !mt.isLicensed) continue
            val now = System.currentTimeMillis()
            if (lastMtTx <= lastStationId + 5_000) continue        // nothing sent since the last ID
            if (now - lastStationId >= 10 * 60_000L || now - lastMtTx >= 3 * 60_000L) {
                lastStationId = now
                mt.sendStationId()
            }
        }
    }

    // ------------------------------------------------------------------ sending

    data class Target(val protocol: ProtocolType, val channel: Int, val toNodeId: String?)

    fun parse(conversation: String): Target {
        val parts = conversation.split(':', limit = 3)
        val proto = ProtocolType.valueOf(parts[0])
        return if (parts[1] == "ch") Target(proto, parts[2].toInt(), null) else Target(proto, 0, parts[2])
    }

    /** [replyTo] = packet id being answered; [emoji] = send [text] (one emoji) as a reaction to [replyTo]. */
    suspend fun sendText(conversation: String, text: String, replyTo: String? = null, emoji: Boolean = false, urgent: Boolean = false): Result<String> {
        val t = parse(conversation)
        val radio = radio(t.protocol) ?: return Result.failure(IllegalStateException("Connect a ${t.protocol.shortTag} radio first"))
        if (!urgent) airtimeHold()?.let { return Result.failure(it) }
        val row = dao.insertMessage(MessageEntity(packetId = "pending-${System.nanoTime()}", protocol = t.protocol.name, conversation = conversation,
            fromId = radio.myNodeId.value ?: "me", fromName = "You", text = text, timeMs = System.currentTimeMillis(), outgoing = true, status = 0,
            replyTo = replyTo, emoji = emoji))
        // MeshCore has no reply or reaction fields: send a reaction as "+1 to <name>" style text instead.
        val r = if (replyTo != null || emoji) radio.sendText(t.channel, text, t.toNodeId, replyTo, emoji) else radio.sendText(t.channel, text, t.toNodeId)
        r.onSuccess { dao.setSent(row, it, 1) }.onFailure { dao.setSent(row, "failed-$row", 3) }
        return r
    }

    /** Drops a map pin and shares it on the channel (Meshtastic). */
    suspend fun shareWaypoint(protocol: ProtocolType, name: String, description: String, lat: Double, lon: Double, icon: Int, expireHours: Int): Result<Unit> = runCatching {
        val r = radio(protocol) ?: error("Connect a ${protocol.shortTag} radio first")
        airtimeHold()?.let { throw it }
        val expire = if (expireHours <= 0) 0L else System.currentTimeMillis() + expireHours * 3_600_000L
        val id = r.sendWaypoint(0, 0, name, description, lat, lon, icon, expire).getOrThrow()
        dao.upsertWaypoint(WaypointEntity("${protocol.name}:$id", protocol.name, id, name, description, lat, lon, icon, expire, "me", System.currentTimeMillis()))
    }

    /** Removes a pin; if you made it, tells the mesh to remove it too. */
    suspend fun deleteWaypoint(w: WaypointEntity): Result<Unit> = runCatching {
        if (w.fromId == "me") radio(ProtocolType.valueOf(w.protocol))?.sendWaypoint(0, w.wid, w.name, w.description, w.lat, w.lon, w.icon, 1000L)
        dao.deleteWaypoint(w.key)
    }

    private fun airtimeHold(): Throwable? = if (airtime.mustHold())
        IllegalStateException("You've used this hour's airtime allowance for ${prefs.region.value.label}. Wait a few minutes.") else null

    suspend fun sendPhoto(conversation: String, bitmap: android.graphics.Bitmap): Result<Int> = runCatching {
        airtimeHold()?.let { throw it }
        val t = parse(conversation)
        val bytes = LoRaImageCompressor.compressForLoRa(bitmap)
        val id = media.send(t.protocol, t.channel, t.toNodeId, MediaType.IMAGE_WEBP, bytes)
        val f = File(File(ctx.filesDir, "media").apply { mkdirs() }, "sent_$id.webp").apply { writeBytes(bytes) }
        dao.insertMessage(MessageEntity(packetId = "media-out-$id", protocol = t.protocol.name, conversation = conversation, fromId = "me", fromName = "You",
            text = "Photo · %.1f KB".format(bytes.size / 1024.0), timeMs = System.currentTimeMillis(), outgoing = true, status = 1, mediaType = MediaType.IMAGE_WEBP.name, mediaPath = f.absolutePath))
        id
    }

    suspend fun sendVoice(conversation: String, pcm: ShortArray, mode: Int = NativeCodec2.MODE_1200): Result<Int> = runCatching {
        airtimeHold()?.let { throw it }
        val t = parse(conversation)
        val bits = NativeCodec2(mode).use { it.encodePcm8k(pcm) }
        val id = media.send(t.protocol, t.channel, t.toNodeId, MediaType.VOICE_CODEC2, VoiceIO.pack(mode, bits))
        val f = File(File(ctx.filesDir, "media").apply { mkdirs() }, "sent_$id.wav").apply { writeBytes(VoiceIO.toWav(NativeCodec2(mode).use { c -> c.decodeToPcm8k(bits) })) }
        dao.insertMessage(MessageEntity(packetId = "media-out-$id", protocol = t.protocol.name, conversation = conversation, fromId = "me", fromName = "You",
            text = "Voice message · ${pcm.size / VoiceIO.SAMPLE_RATE}s", timeMs = System.currentTimeMillis(), outgoing = true, status = 1,
            mediaType = MediaType.VOICE_CODEC2.name, mediaPath = f.absolutePath))
        id
    }

    /** One-tap check-in or SOS on channel 0 of every connected radio, with location if known. */
    suspend fun broadcastStatus(sos: Boolean): List<String> {
        val loc = myLocation.value
        val where = loc?.let { sharedPosition(it.first, it.second) }?.let { "%.5f,%.5f".format(java.util.Locale.US, it.first, it.second) } ?: "location unknown"
        val text = if (sos) "SOS! Need help at $where" else "Check-in: OK at $where"
        val sent = mutableListOf<String>()
        for ((p, r) in _radios.value) {
            if (p == ProtocolType.APRS) continue   // APRS has no group channel; use a beacon or status there
            // SOS goes out even past the airtime allowance; check-ins respect it.
            if (!sos && airtime.mustHold()) continue
            val ok = r.sendText(0, text, null).isSuccess
            if (ok) sent += p.shortTag
            if (loc != null) runCatching { sharedPosition(loc.first, loc.second).let { (la, lo) -> r.sendPosition(la, lo) } }
            dao.insertMessage(MessageEntity(packetId = "status-${System.nanoTime()}", protocol = p.name, conversation = "${p.name}:ch:0", fromId = "me",
                fromName = "You", text = text, timeMs = System.currentTimeMillis(), outgoing = true, status = if (ok) 1 else 3))
        }
        return sent
    }

    /**
     * Saves a channel and loads it on the radio. A channel with [EncryptedChannel.AUTO_SLOT] goes in the
     * next free slot. Returns the channel as loaded (with its real slot).
     */
    suspend fun applyChannel(c: EncryptedChannel): Result<EncryptedChannel> = runCatching {
        val radio = radio(c.protocol)
        val placed = if (c.slotIndex != EncryptedChannel.AUTO_SLOT) c else {
            radio ?: error("Connect a ${c.protocol.shortTag} radio first, so Highbridge can pick a free channel slot.")
            // Already on the radio (added by another app, say)? Use that slot, under the name it has there.
            val onRadio = (radio as? MeshCoreRadio)?.slotWithSecret(c.rawKeyBytes())
            val existing = dao.channelsNow().firstOrNull { it.protocol == c.protocol.name && it.name == c.name && it.keyB64 == c.keyBase64Url }
                ?.slot?.takeIf { s -> radio.channels.value.any { it.index == s && it.name == c.name } }
            if (onRadio != null) c.copy(slotIndex = onRadio, name = radio.channels.value.firstOrNull { it.index == onRadio }?.name ?: c.name)
            else c.copy(slotIndex = existing ?: nextFreeSlot(c.protocol) ?: error("All ${c.protocol.shortTag} channel slots are in use. Leave one first."))
        }
        // Joining the same channel again updates its saved entry instead of listing it twice.
        val savedId = dao.channelsNow().firstOrNull { it.protocol == placed.protocol.name && it.slot == placed.slotIndex && it.keyB64 == placed.keyBase64Url }?.id
        dao.upsertChannel(ChannelEntity(savedId ?: placed.id, placed.protocol.name, placed.slotIndex, placed.name, placed.keyBase64Url, System.currentTimeMillis()))
        (radio ?: error("Saved. Connect a ${placed.protocol.shortTag} radio to load it.")).applyChannel(placed).getOrThrow()
        placed
    }

    /** First empty channel slot on the connected radio (never slot 0, the primary/public channel). */
    suspend fun nextFreeSlot(p: ProtocolType): Int? {
        val r = radio(p) ?: return null
        val used = r.channels.value.map { it.index }.toSet()
        return when (p) {
            ProtocolType.MESHTASTIC -> (1..EncryptedChannel.maxSlot(p)).firstOrNull { it !in used }
            ProtocolType.MESHCORE -> (r as? MeshCoreRadio)?.freeChannelSlot()
            ProtocolType.RETICULUM -> maxOf(used.maxOrNull() ?: 0, dao.channelsNow().filter { it.protocol == p.name }.maxOfOrNull { it.slot } ?: 0) + 1
            ProtocolType.APRS -> null
        }
    }

    /** Takes a channel off the radio and forgets its saved key. Slot 0 stays. */
    suspend fun leaveChannel(p: ProtocolType, slot: Int): Result<Unit> = runCatching {
        require(slot > 0) { "The primary channel can't be removed" }
        when (p) {
            ProtocolType.MESHCORE -> (radio(p) as? MeshCoreRadio)?.removeChannel(slot)?.getOrThrow()
            ProtocolType.MESHTASTIC -> meshtastic?.removeChannel(slot)?.getOrThrow()
            ProtocolType.RETICULUM, ProtocolType.APRS -> {}
        }
        dao.channelsNow().filter { it.protocol == p.name && it.slot == slot }.forEach { dao.deleteChannel(it.id) }
    }

    /**
     * A choice from a chat's long-press menu (see [org.highbridge.app.ui.ChatRemoval]): delete it, leave it and keep its
     * messages, or delete only its messages. [onRadio] is true when the chat is a channel on a connected radio.
     */
    suspend fun removeChat(conv: String, choice: org.highbridge.app.ui.ChatRemoval.Choice, onRadio: Boolean): Result<Unit> = runCatching {
        val cr = org.highbridge.app.ui.ChatRemoval
        val leaves = cr.leavesRadio(conv, onRadio)
        if (leaves && choice != org.highbridge.app.ui.ChatRemoval.Choice.CLEAR) parse(conv).let { t -> leaveChannel(t.protocol, t.channel).getOrThrow() }
        when (choice) {
            org.highbridge.app.ui.ChatRemoval.Choice.DELETE, org.highbridge.app.ui.ChatRemoval.Choice.CLEAR -> {
                dao.deleteConversation(conv)
                clearNotification(conv)
            }
            org.highbridge.app.ui.ChatRemoval.Choice.LEAVE_KEEP -> if (!leaves) {
                dao.markRead(conv)
                clearNotification(conv)
                prefs.setLeftChats(cr.leave(prefs.leftChats.value, conv, dao.lastTime(conv) ?: 0L))
            }
        }
        if (choice == org.highbridge.app.ui.ChatRemoval.Choice.DELETE) {
            prefs.setDraft(conv, "")
            if (conv in prefs.leftChats.value) prefs.setLeftChats(prefs.leftChats.value - conv)
        }
        // A chat that's gone from the list, or a channel that's gone from the radio, doesn't stay pinned.
        if (choice != org.highbridge.app.ui.ChatRemoval.Choice.CLEAR && conv in prefs.pinnedChats.value) prefs.setPinnedChats(prefs.pinnedChats.value - conv)
    }

    private suspend fun rejoinGroups(r: ReticulumRadio) {
        for (c in dao.channelsNow().filter { it.protocol == ProtocolType.RETICULUM.name }) {
            runCatching { r.applyChannel(EncryptedChannel(c.id, ProtocolType.RETICULUM, c.slot, c.name, c.keyB64)) }
        }
    }

    // ------------------------------------------------------------------ location, tracks

    private var lastSharedAt = 0L
    private var lastShared: Pair<Double, Double>? = null

    /** Satellites and DOP from the phone's GPS, sent along with the positions shared on Meshtastic. */
    fun onGpsQuality(satsInView: Int?, pdop: Double?, hdop: Double?) {
        meshtastic?.gpsQuality = org.highbridge.protocol.meshtastic.MeshtasticRadio.GpsQuality(satsInView, pdop, hdop)
    }

    fun onLocation(lat: Double, lon: Double, alt: Double?) {
        myLocation.value = lat to lon
        if (alt != null) myAltitudeM.value = alt
        scope.launch {
            // A track point every fix (10 s while recording), but only once you've moved 10 m, so standing still doesn't fill it.
            recordingTrackId?.let { id ->
                val last = lastTrackPoint
                val moved = last?.let { Geo.distanceM(it.first, it.second, lat, lon) }
                if (last == null || moved!! >= TRACK_MIN_MOVE_M) {
                    dao.insertTrackPoint(TrackPointEntity(trackId = id, lat = lat, lon = lon, altM = alt, timeMs = System.currentTimeMillis()))
                    lastTrackPoint = lat to lon
                    trackStats.value = (trackStats.value.first + 1) to (trackStats.value.second + (moved ?: 0.0))
                }
            }
            if ((prefs.shareLocation.value || prefs.aprsBeacon.value) && shouldShare(lat, lon)) for (r in _radios.value.values) {
                // APRS beacons follow their own switch; the meshes follow "share my location".
                val wanted = if (r.protocol == ProtocolType.APRS) prefs.aprsBeacon.value else prefs.shareLocation.value
                if (wanted) runCatching { sharedPosition(lat, lon).let { (la, lo) -> r.sendPosition(la, lo, alt?.toInt()) } }
            }
            aprs?.let { a -> val last = aprsFilterAt; if (last == null || Geo.distanceM(last.first, last.second, lat, lon) > 5_000) { aprsFilterAt = lat to lon; a.refreshFilter() } }
        }
    }

    /**
     * GPS fixes arrive every 35 s, far too often to put on the air. Share at most every 15 minutes,
     * or every 2 minutes once you've moved 200 m, and never past the airtime allowance.
     */
    @Synchronized
    private fun shouldShare(lat: Double, lon: Double): Boolean {
        val now = SystemClock.elapsedRealtime()
        val since = now - lastSharedAt
        val moved = lastShared?.let { Geo.distanceM(it.first, it.second, lat, lon) } ?: Double.MAX_VALUE
        val due = lastSharedAt == 0L || since >= POSITION_EVERY_MS || (since >= POSITION_MIN_MS && moved >= POSITION_MOVE_M)
        if (!due || airtime.shouldWarn()) return false
        lastSharedAt = now; lastShared = lat to lon
        return true
    }

    fun startTrack(): Long {
        val id = System.currentTimeMillis(); recordingTrackId = id
        lastTrackPoint = null; trackStats.value = 0 to 0.0; trackRecording.value = true
        // A location foreground service keeps the track going with the screen off, and shows that it's running.
        MeshBridgeService.setTracking(ctx, true)
        return id
    }
    fun stopTrack() {
        val was = recordingTrackId != null
        recordingTrackId = null; trackRecording.value = false
        if (was || MeshBridgeService.tracking) MeshBridgeService.setTracking(ctx, false)
    }

    /** Periodic range-test pings on Meshtastic. */
    private var rangeJob: Job? = null
    val rangeTestRunning = MutableStateFlow(false)
    fun setRangeTest(on: Boolean, intervalSec: Int = 60) {
        rangeJob?.cancel(); rangeTestRunning.value = on
        if (!on) return
        rangeJob = scope.launch {
            var seq = 1
            while (isActive) { if (!airtime.mustHold()) meshtastic?.sendRangeTest(seq++); delay(intervalSec * 1000L) }
        }
    }

    fun addGeofence(g: GeofenceEntity) = scope.launch { dao.upsertGeofence(g) }

    // ------------------------------------------------------------------ notifications

    /** One Android channel per kind of notification, so each can have its own sound, vibration and pop-up in Android's settings. */
    private fun createNotificationChannels() {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        NotifyKind.entries.forEach { k ->
            // Names follow the app's language, so Android's settings show them the same way.
            nm.createNotificationChannel(NotificationChannel(k.channelId, org.highbridge.app.ui.tr(k.label),
                if (k.high) NotificationManager.IMPORTANCE_HIGH else NotificationManager.IMPORTANCE_DEFAULT).apply { description = org.highbridge.app.ui.tr(k.about) })
        }
    }

    private fun minuteNow() = java.time.LocalTime.now().let { it.hour * 60 + it.minute }

    /** True if [text] mentions you: "@[Your name]" (MeshCore style) or "@yourname". */
    fun mentionsMe(text: String): Boolean {
        val names = (listOf(prefs.displayName.value) + _radios.value.values.mapNotNull { r -> (r as? MeshCoreRadio)?.selfInfo?.value?.name })
            .filter { it.isNotBlank() }
        return names.any { n -> text.contains("@[$n]", true) || Regex("@" + Regex.escape(n) + "\\b", RegexOption.IGNORE_CASE).containsMatchIn(text) }
    }

    private val recentByConv = java.util.concurrent.ConcurrentHashMap<String, List<Pair<String, String>>>()

    /** A MeshCore room server conversation ("MESHCORE:dm:<key prefix>" of a room contact). */
    private fun isRoomChat(conv: String): Boolean = conv.startsWith("MESHCORE:dm:") &&
        meshcore?.contacts?.value?.get(conv.substringAfter("MESHCORE:dm:"))?.isRoom == true

    private fun mutedOnRadio(conv: String) =
        (radio(ProtocolType.MESHTASTIC) as? MeshtasticRadio)?.settings?.value?.mutedConversation(conv) == true

    private fun notifyMessage(conv: String, from: String, text: String) {
        val settings = prefs.notifySettings.value
        val isCh = NotifySettings.isChannel(conv)
        val kind = NotifySettings.kindForMessage(settings, isCh,
            if (mutedOnRadio(conv)) "NONE" else prefs.notifyLevel(conv),
            mentionsMe = isCh && mentionsMe(text), sos = org.highbridge.app.kit.SafetyText.isSos(text), isRoom = isRoomChat(conv)) ?: return
        val quiet = NotifySettings.quietFor(settings, kind, minuteNow())
        if (!quiet) readAloud(conv, from, text, settings.hideOnLockScreen)
        if (kind == NotifyKind.SOS) { notify("SOS from $from", text, conv.hashCode(), kind, conv); return }
        // This chat's sound, else the message sound. A ringtone plays instead of the system sound.
        val tune = prefs.notifyTune(conv) ?: prefs.messageTune.value
        // Messaging-style notification with Reply and Mark as read, which phones, watches and Android Auto all understand.
        val lines = recentByConv.compute(conv) { _, old -> (old.orEmpty() + (from to text)).takeLast(6) }.orEmpty()
        MessageNotifier.show(ctx, conv, lines, kind.channelId, silent = quiet || tune.isNotBlank(), hideOnLock = settings.hideOnLockScreen)
        if (!quiet && tune != NotifySettings.SILENT) playMessageTune(tune)
    }

    /** Only with the ringer on, and not from a locked phone when message text is hidden there. */
    private fun readAloud(conv: String, from: String, text: String, hideWhenLocked: Boolean) {
        val line = org.highbridge.app.kit.ReadAloud.text(prefs.checkup(org.highbridge.app.ui.ALOUD_KEY), conv, from, text) ?: return
        if (ctx.getSystemService(android.media.AudioManager::class.java).ringerMode != android.media.AudioManager.RINGER_MODE_NORMAL) return
        if (hideWhenLocked && ctx.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked) return
        speaker.speak(line)
    }

    /** Shows a sample of one kind of notification, from the Notifications screen. */
    fun testNotification(kind: NotifyKind) {
        if (kind == NotifyKind.DM || kind == NotifyKind.CHANNEL || kind == NotifyKind.MENTION) {
            val conv = if (kind == NotifyKind.DM) "TEST:dm" else "TEST:ch:0"
            val text = if (kind == NotifyKind.MENTION) "@${prefs.displayName.value.ifBlank { "you" }} this is a test" else "This is a test notification"
            MessageNotifier.show(ctx, conv, listOf("Highbridge" to text), kind.channelId, silent = false,
                hideOnLock = prefs.notifySettings.value.hideOnLockScreen)
        } else notify(kind.label, "This is a test notification", "test${kind.name}".hashCode(), kind, respectSettings = false)
    }

    /** A ringtone for a new message, only when the ringer is on (not silent or vibrate). */
    private fun playMessageTune(tune: String) {
        if (tune.isBlank() || tune == NotifySettings.SILENT) return
        val am = ctx.getSystemService(android.media.AudioManager::class.java)
        if (am.ringerMode != android.media.AudioManager.RINGER_MODE_NORMAL) return
        scope.launch { org.highbridge.app.pro.Rtttl.play(tune, android.media.AudioAttributes.USAGE_NOTIFICATION) }
    }

    /** Called when the person reads or answers a conversation. */
    fun clearNotification(conv: String) { recentByConv.remove(conv); NotificationManagerCompat.from(ctx).cancel(conv.hashCode()) }

    @SuppressLint("MissingPermission")
    private fun notify(title: String, text: String, id: Int, kind: NotifyKind, conversation: String? = null, respectSettings: Boolean = true) {
        val settings = prefs.notifySettings.value
        if (respectSettings && !settings.on(kind)) return
        val quiet = respectSettings && NotifySettings.quietFor(settings, kind, minuteNow())
        val channel = kind.channelId
        val intent = Intent(ctx, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            conversation?.let { putExtra("conversation", it) }
        }
        val pi = PendingIntent.getActivity(ctx, id, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(ctx, channel).setSmallIcon(R.drawable.ic_stat_highbridge).setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text)).setAutoCancel(true).setContentIntent(pi).setSilent(quiet)
            .apply { if (settings.hideOnLockScreen) setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(NotificationCompat.Builder(ctx, channel).setSmallIcon(R.drawable.ic_stat_highbridge).setContentTitle(kind.label).build()) }
            .build()
        runCatching { NotificationManagerCompat.from(ctx).notify(id, n) }
    }

    companion object {
        const val CH_MESSAGES = "messages"
        const val CH_ALERTS = "alerts"
        private const val POSITION_EVERY_MS = 15 * 60_000L
        const val TRACK_MIN_MOVE_M = 10.0
        private const val POSITION_MIN_MS = 2 * 60_000L
        private const val POSITION_MOVE_M = 200.0
    }
}

fun NodeEntity.toMeshNode() = MeshNode(id, shortName, longName, ProtocolType.valueOf(protocol), rssi, snr, hops ?: 0, lat, lon, battery, voltage, lastHeardMs = lastHeardMs)

fun EncryptedChannel.Companion.fromEntity(c: ChannelEntity) = EncryptedChannel(c.id, ProtocolType.valueOf(c.protocol), c.slot, c.name, c.keyB64)

