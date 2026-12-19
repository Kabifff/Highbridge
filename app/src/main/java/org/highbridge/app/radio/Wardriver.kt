// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.radio

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Looper
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.highbridge.app.data.MeshDao
import org.highbridge.app.data.Prefs
import org.highbridge.app.data.WardriveSampleEntity
import org.highbridge.app.pro.Geo
import org.highbridge.app.pro.WardriveRules
import org.highbridge.app.pro.WardriveRules.Heard
import org.highbridge.app.pro.WardriveRules.Mode
import org.highbridge.app.pro.WardriveRules.Step
import org.highbridge.app.ui.tr
import org.highbridge.core.protocol.MeshRadio
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.core.protocol.RadioEvent
import org.highbridge.feature.bridge.MeshBridgeService
import org.highbridge.protocol.meshcore.MC
import org.highbridge.protocol.meshcore.MeshCoreRadio
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Wardriving: records where your radio hears the mesh and where the mesh hears you, then shares the coverage with the
 * stpaulmesh.com map (and, if you set one up, an endpoint of your own).
 *
 * How it measures depends on the mode ([Mode]): pings to the #wardriving channel whose repeats are counted, requests
 * for repeaters in direct range to answer, or traces to one repeater; every mode also records what the radio
 * overhears. Sample kinds are listed in [WardriveRules].
 */
class Wardriver(
    private val ctx: Context,
    private val dao: MeshDao,
    private val prefs: Prefs,
    private val scope: CoroutineScope,
    private val radio: (ProtocolType) -> MeshRadio?,
    private val airtimeOk: () -> Boolean,
) {
    data class State(
        val running: Boolean = false, val protocol: ProtocolType? = null, val session: Long = 0,
        val samples: Int = 0, val pings: Int = 0, val pingsHeard: Int = 0, val bestSnr: Float? = null,
        val fix: Pair<Double, Double>? = null, val accuracyM: Float? = null, val note: String = "",
        val uploaded: Int = 0, val uploadError: String? = null,
        val mode: Mode? = null, val rx: Int = 0, val disc: Int = 0, val traces: Int = 0, val held: Int = 0,
        /**
         * The radio's background noise in dBm (MeshCore) and the quietest tenth of this session's readings, height above
         * the ellipsoid, metres since the last ping or request.
         */
        val noise: Int? = null, val noiseBase: Int? = null, val altitudeM: Double? = null, val sinceLastM: Float? = null, val bearing: Float? = null,
        /** The best few repeaters from the latest ping, discovery or trace. */
        val top: List<Heard> = emptyList(),
        /** What it's waiting for right now ("Listening for repeats…"), or null. */
        val listening: String? = null,
        val forwarded: Int = 0, val forwardError: String? = null,
    )

    /** One line in the session log. [type] is TX, RX, DISC, TRACE, HELD or INFO; [error] lines also show under Errors. */
    data class LogEntry(val timeMs: Long, val type: String, val text: String, val snr: Float? = null, val repeater: String? = null, val error: Boolean = false)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private val _log = MutableStateFlow<List<LogEntry>>(emptyList())
    /** Newest first, the last 500 events of this session. Kept in memory only. */
    val log: StateFlow<List<LogEntry>> = _log

    private var job: Job? = null
    private var listenJob: Job? = null
    private var listeningTo: MeshCoreRadio? = null
    @Volatile private var fix: Location? = null
    @Volatile private var fixAt = 0L
    private var lastHeardAt = 0L
    private var lastDeadPos: Location? = null

    private var mode = Mode.ACTIVE
    private var car = WardriveRules.CarFilter("", true)
    private var stepN = 0L
    private var lastStepAt = 0L
    private var lastStepPos: Location? = null
    private var lastManualAt = 0L
    private var banked = false
    private var bankedCell = 0L
    private val covered = HashSet<Long>()
    private var gridM = 300
    private var discOk = true
    private var lastNoiseAt = 0L
    @Volatile private var lastNoise: Int? = null
    private val noiseSeen = ArrayList<Int>()
    private var lastMovePos: Location? = null
    private var lastMoveAt = 0L
    private var hadRadio = true
    /** How many bytes repeater ids take in this mesh's paths, as last seen. */
    @Volatile var idBytes = 1; private set

    private class PendingPing(val id: String, val at: Long, val pos: Location) {
        @Volatile var row = 0L
        val heard = LinkedHashMap<String, Heard>()
    }
    private class PendingDisc(val tag: Int, val at: Long, val pos: Location) { val keys = HashSet<String>(); val got = ArrayList<Heard>() }
    private class PendingTrace(val tag: Int, val at: Long, val pos: Location, val id: String)
    @Volatile private var ping: PendingPing? = null
    @Volatile private var disc: PendingDisc? = null
    @Volatile private var trace: PendingTrace? = null

    /** What the radio overheard since the last flush: the best copy from each sender, where it was heard. */
    private class RxBest(var snr: Float, var rssi: Int?, var lat: Double, var lon: Double)
    private val rxBatch = LinkedHashMap<String, RxBest>()
    private var rxBatchAt = 0L
    private var rxBatchPos: Location? = null

    private val lm = ctx.getSystemService(LocationManager::class.java)
    private val listener = LocationListener { onFix(it) }

    val coverageUrl: (ProtocolType) -> String = { "https://stpaulmesh.com/${if (it == ProtocolType.MESHCORE) "meshcore" else "meshtastic"}#wardriving" }

    /** The mode a session on [protocol] would use, from your settings. */
    fun modeFor(protocol: ProtocolType): Mode =
        Mode.of(prefs.wdMode.value.ifBlank { if (!prefs.wardrivePing.value) Mode.MANUAL.name else "" }, protocol == ProtocolType.MESHCORE)

    @SuppressLint("MissingPermission")
    fun start(protocol: ProtocolType) {
        if (_state.value.running) stop()
        require(protocol == ProtocolType.MESHTASTIC || protocol == ProtocolType.MESHCORE) { "Wardriving works with Meshtastic and MeshCore" }
        val m = modeFor(protocol)
        if (m == Mode.TRACE) {
            val id = prefs.wdTraceId.value.trim()
            require(id.all { it in "0123456789abcdefABCDEF" } && MC.traceFlags(id.length / 2) != null && id.length % 2 == 0) {
                tr("Trace mode needs a repeater: enter its id (2, 4 or 8 hex digits) under Settings.")
            }
        }
        val session = System.currentTimeMillis()
        prefs.setWardriveProto(protocol.name)
        mode = m
        car = WardriveRules.CarFilter(prefs.wdCarId.value, prefs.wdDropStrong.value)
        gridM = prefs.wdGrid.value
        stepN = 0; lastStepAt = 0; lastStepPos = null; lastManualAt = 0; banked = false; discOk = true; lastNoiseAt = 0; lastNoise = null; noiseSeen.clear()
        lastHeardAt = SystemClock.elapsedRealtime(); lastDeadPos = null; fix = null; lastMovePos = null; lastMoveAt = SystemClock.elapsedRealtime()
        ping = null; disc = null; trace = null; hadRadio = true
        synchronized(rxBatch) { rxBatch.clear(); rxBatchPos = null }
        synchronized(covered) { covered.clear() }
        _log.value = emptyList()
        _state.value = State(running = true, protocol = protocol, session = session, note = tr("Waiting for GPS…"), mode = m)
        addLog("INFO", tr("Started: %s on %s").format(tr(m.label), networkName(protocol)))
        runCatching {
            lm?.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2_000L, 3f, listener, Looper.getMainLooper())
        }.onFailure { _state.update { s -> s.copy(note = tr("Location is off or not allowed: %s").format(it.message)) } }
        runCatching { lm?.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 10_000L, 10f, listener, Looper.getMainLooper()) }
        MeshBridgeService.setWardriving(ctx, true)
        job = scope.launch {
            launch { loadCovered(protocol) }
            var lastUpload = SystemClock.elapsedRealtime()
            while (isActive) {
                delay(1_000)
                try { tick(protocol, session) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { addLog("INFO", e.message ?: e.javaClass.simpleName, error = true) }
                if (SystemClock.elapsedRealtime() - lastUpload > 120_000) {
                    lastUpload = SystemClock.elapsedRealtime()
                    if (shareOn()) upload(protocol)
                    if (forwardOn()) forward()
                }
            }
        }
    }

    /** Stops recording. [why] shows as the status line. */
    fun stop(why: String = tr("Stopped")) {
        val s = _state.value
        job?.cancel(); job = null
        listenJob?.cancel(); listenJob = null; listeningTo = null
        runCatching { lm?.removeUpdates(listener) }
        MeshBridgeService.setWardriving(ctx, false)
        _state.update { it.copy(running = false, note = why, listening = null) }
        if (s.running) addLog("INFO", why)
        val p = ping; ping = null
        val d = disc; disc = null
        trace = null
        val rx = takeRx(null, force = true)   // now, before a new session can start filling it
        val proto = s.protocol ?: return
        scope.launch {
            p?.let { finishPing(it) }
            d?.let { finishDisc(it, proto, s.session) }
            writeRx(rx, proto, s.session)
            if (proto == ProtocolType.MESHCORE && prefs.wdRemoveCh.value)
                (radio(proto) as? MeshCoreRadio)?.removeWardriveChannel()?.onSuccess { if (it) addLog("INFO", tr("Took #wardriving off the radio")) }
            if (shareOn()) upload(proto)
            if (forwardOn()) forward()
            delay(2_000)
            if (!_state.value.running) { tones?.release(); tones = null }
        }
    }

    fun clearLog() { _log.value = emptyList() }

    private fun onFix(l: Location) {
        if (l.hasAccuracy() && l.accuracy > 60f) return // too rough to map
        fix = l; fixAt = SystemClock.elapsedRealtime()
        _state.update { s ->
            s.copy(fix = l.latitude to l.longitude, accuracyM = if (l.hasAccuracy()) l.accuracy else null,
                altitudeM = if (l.hasAltitude()) l.altitude else null, bearing = if (l.hasBearing()) l.bearing else s.bearing,
                sinceLastM = lastStepPos?.distanceTo(l),
                note = if (s.note == tr("Waiting for GPS…")) tr("Recording") else s.note)
        }
    }

    private fun freshFix(): Location? = fix?.takeIf { SystemClock.elapsedRealtime() - fixAt < 15_000 }

    /** True inside the "hide around home" circle, where nothing is recorded. */
    private fun hidden(lat: Double, lon: Double): Boolean = insideCircle(prefs.wardriveHome.value, prefs.wardriveHideM.value, lat, lon)

    /** Sharing with stpaulmesh.com: switched on, and agreed to under the current disclosure. Checked before every batch. */
    private fun shareOn() = shareAllowed(prefs.wardriveUpload.value, prefs.wardriveConsentVersion.value)
    /** Your own endpoint: only the address you confirmed in the dialog that names it. */
    private fun forwardOn() = prefs.wdFwdUrl.value.isNotBlank() && prefs.wdFwdUrl.value.trim() == prefs.wdFwdConfirmed.value.trim()

    /** Squares that already heard the mesh within the smart-pinging window, from what this phone recorded. */
    private suspend fun loadCovered(protocol: ProtocolType) {
        val since = System.currentTimeMillis() - prefs.wdSmartDays.value.coerceIn(1, 365) * 86_400_000L
        val cells = dao.wardriveCovered(protocol.name, since).map { WardriveRules.cellKey(it.lat, it.lon, gridM) }
        synchronized(covered) { covered.addAll(cells) }
    }

    private fun cover(lat: Double, lon: Double) { synchronized(covered) { covered.add(WardriveRules.cellKey(lat, lon, gridM)) } }

    /** Listens for answers to discovery requests and traces on this radio (again after a reconnect). */
    private fun listen(mc: MeshCoreRadio) {
        listenJob?.cancel()
        listeningTo = mc
        listenJob = scope.launch {
            launch { mc.discoverReplies.collect { onDiscover(it) } }
            launch { mc.traceReplies.collect { onTrace(it) } }
        }
    }

    private suspend fun tick(protocol: ProtocolType, session: Long) {
        val now = SystemClock.elapsedRealtime()
        val r = radio(protocol)
        if (r == null && hadRadio) {
            hadRadio = false
            addLog("INFO", tr("Lost the %s radio").format(networkName(protocol)), error = true); sound(LOST)
            _state.update { it.copy(note = tr("Radio disconnected: reconnect to keep measuring")) }
        } else if (r != null && !hadRadio) {
            hadRadio = true; addLog("INFO", tr("Radio back")); _state.update { it.copy(note = tr("Recording")) }
        }
        if (r is MeshCoreRadio && r !== listeningTo) listen(r)

        // Close out whatever has had time to answer.
        ping?.let { p -> if (now - p.at > WardriveRules.ECHO_WINDOW_MS) { ping = null; finishPing(p) } }
        disc?.let { d -> if (now - d.at > WardriveRules.DISCOVER_WINDOW_MS) { disc = null; finishDisc(d, protocol, session) } }
        trace?.let { t -> if (now - t.at > WardriveRules.TRACE_WINDOW_MS) { trace = null; traceTimedOut(t, protocol, session) } }
        if (ping == null && disc == null && trace == null && _state.value.listening != null) _state.update { it.copy(listening = null) }

        val l = freshFix() ?: return
        if (lastMovePos == null || lastMovePos!!.distanceTo(l) > 25f) { lastMovePos = l; lastMoveAt = now }
        if (prefs.wdAutoStop.value && now - lastMoveAt > WardriveRules.IDLE_STOP_MS) { stop(tr("Stopped by itself after 30 minutes without moving")); return }
        val inside = tr("Inside your home privacy circle: not recording")
        if (hidden(l.latitude, l.longitude)) { _state.update { it.copy(note = inside) }; return }
        if (_state.value.note == inside) _state.update { it.copy(note = tr("Recording")) }

        // The radio's noise floor, every 5 seconds: kept with every sample and drawn as a graph for the session.
        if (r is MeshCoreRadio && now - lastNoiseAt >= 5_000) {
            lastNoiseAt = now
            r.radioStats()?.noiseFloor?.let { n ->
                lastNoise = n
                noiseSeen += n
                val base = noiseSeen.sorted()[noiseSeen.size / 10]
                _state.update { it.copy(noise = n, noiseBase = base) }
                dao.insertWardrive(row(WardriveRules.NOISE, l.latitude, l.longitude, protocol, session))
            }
        }
        flushRx(protocol, session, l)

        // Dead spot: a minute of silence after moving 150 m.
        if (now - lastHeardAt > 60_000 && (lastDeadPos == null || lastDeadPos!!.distanceTo(l) > 150f)) {
            lastDeadPos = l
            record(row(WardriveRules.DEAD, l.latitude, l.longitude, protocol, session))
        }

        // The mode's next step: once the interval has passed and you've moved far enough.
        if (r == null || ping != null || disc != null || trace != null) return
        val meshCore = protocol == ProtocolType.MESHCORE
        val interval = WardriveRules.intervalSec(mode, prefs.wdInterval.value, meshCore) * 1000L
        val moved = lastStepPos == null || lastStepPos!!.distanceTo(l) >= prefs.wdMinDist.value.coerceAtLeast(WardriveRules.MIN_DISTANCE_M)
        if (!moved) return
        val cell = WardriveRules.cellKey(l.latitude, l.longitude, gridM)
        // One held-back ping is kept and sent as soon as you reach a square that hasn't heard the mesh yet.
        val bankedNow = banked && cell != bankedCell && synchronized(covered) { cell !in covered } && mode.let { it == Mode.ACTIVE || it == Mode.HYBRID }
        if (!bankedNow && now - lastStepAt < interval) return
        var step = (if (bankedNow) Step.PING else WardriveRules.step(mode, stepN)) ?: return
        if (step == Step.DISCOVER && (!meshCore || !discOk)) { if (mode == Mode.HYBRID && meshCore) step = Step.PING else { lastStepAt = now; return } }
        if (!airtimeOk()) { _state.update { it.copy(note = tr("Holding: near your region's airtime limit")) }; return }
        stepN++
        lastStepAt = now; lastStepPos = l
        if (step == Step.PING && !bankedNow && prefs.wdSmart.value && WardriveRules.shouldDefer(step, synchronized(covered) { HashSet(covered) }, l.latitude, l.longitude, gridM)) {
            banked = true; bankedCell = cell
            dao.insertWardrive(row(WardriveRules.DEFER, l.latitude, l.longitude, protocol, session))
            _state.update { it.copy(held = it.held + 1) }
            addLog("HELD", tr("Ping held back: this square heard the mesh in the last %d days").format(prefs.wdSmartDays.value))
            return
        }
        if (step == Step.PING) banked = false
        when (step) {
            Step.PING -> sendPing(r, l, protocol, session)
            Step.DISCOVER -> discover(r as MeshCoreRadio, l)
            Step.TRACE -> (r as? MeshCoreRadio)?.let { traceStep(it, l) }
        }
    }

    /**
     * Sends a ping now, outside the schedule (at most every 15 seconds). Returns why it can't, or null when it went out.
     */
    fun pingNow(): String? {
        val s = _state.value
        val protocol = s.protocol
        if (!s.running || protocol == null) return tr("Start wardriving first")
        val now = SystemClock.elapsedRealtime()
        val wait = WardriveRules.MANUAL_COOLDOWN_MS - (now - lastManualAt)
        if (wait > 0) return tr("Wait %d s before the next ping").format((wait + 999) / 1000)
        val l = freshFix() ?: return tr("Waiting for GPS…")
        if (l.hasAccuracy() && l.accuracy > 100f) return tr("GPS isn't accurate enough yet")
        if (hidden(l.latitude, l.longitude)) return tr("Inside your home privacy circle")
        if (ping != null || disc != null || trace != null) return tr("Still listening for the last answers")
        val r = radio(protocol) ?: return tr("Connect your %s radio first").format(networkName(protocol))
        lastManualAt = now; lastStepAt = now; lastStepPos = l
        scope.launch { sendPing(r, l, protocol, s.session) }
        return null
    }

    private suspend fun sendPing(r: MeshRadio, l: Location, protocol: ProtocolType, session: Long) {
        val res = if (r is MeshCoreRadio) r.sendWardriveText(WardriveRules.pingText(WardriveRules.newTag(), l.latitude, l.longitude, prefs.wdWithPos.value))
                  else r.sendWardrivePing(l.latitude, l.longitude)
        res.onSuccess { id ->
            val p = PendingPing(id, SystemClock.elapsedRealtime(), l)
            ping = p
            p.row = dao.insertWardrive(row(WardriveRules.PING, l.latitude, l.longitude, protocol, session))
            _state.update { it.copy(pings = it.pings + 1, samples = it.samples + 1, note = tr("Ping sent"), listening = tr("Listening for repeats…"), sinceLastM = 0f) }
            addLog("TX", tr(if (prefs.wdWithPos.value || r !is MeshCoreRadio) "Ping sent with your position" else "Ping sent"))
            sound(SENT)
        }.onFailure {
            addLog("TX", tr("Ping failed: %s").format(it.message), error = true)
            _state.update { s -> s.copy(note = it.message ?: tr("Ping failed")) }
        }
    }

    private suspend fun finishPing(p: PendingPing) {
        val heard = synchronized(p.heard) { p.heard.values.toList() }
        val repeaters = heard.filter { it.id != "ack" }   // "ack": Meshtastic only says that someone rebroadcast it
        val best = heard.mapNotNull { it.snr }.maxOrNull()
        if (p.row != 0L) dao.markPingHeard(p.row, heard.size, best, if (repeaters.isEmpty()) null else WardriveRules.heardRepeatsText(repeaters))
        if (heard.isNotEmpty()) {
            cover(p.pos.latitude, p.pos.longitude)
            _state.update { it.copy(pingsHeard = it.pingsHeard + 1, top = WardriveRules.topHeard(repeaters), note = tr("Ping heard by %d").format(heard.size),
                bestSnr = best?.let { b -> maxOf(it.bestSnr ?: b, b) } ?: it.bestSnr) }
            if (repeaters.isEmpty()) addLog("TX", tr("A nearby node passed the ping on"))
            else addLog("TX", tr("Repeated by %d:").format(repeaters.size) + " " + repeaters.joinToString(", ") { name(it.id) + (it.snr?.let { s -> " (%.1f)".format(s) } ?: "") })
        } else {
            _state.update { it.copy(note = tr("Ping not heard here")) }
            addLog("TX", tr("Nobody repeated this ping"))
        }
    }

    private suspend fun discover(mc: MeshCoreRadio, l: Location) {
        val tag = (java.security.SecureRandom().nextInt() and 0x7FFFFFFF).coerceAtLeast(1)
        val d = PendingDisc(tag, SystemClock.elapsedRealtime(), l)
        disc = d
        mc.discoverNearby(tag).onSuccess {
            _state.update { it.copy(listening = tr("Listening for repeaters…")) }
            addLog("DISC", tr("Asked repeaters in range to answer")); sound(SENT)
        }.onFailure {
            disc = null; discOk = false
            addLog("DISC", tr(it.message ?: "Discovery failed") + if (mode == Mode.HYBRID) " " + tr("Sending pings only.") else "", error = true)
        }
    }

    private fun onDiscover(r: MC.DiscoverReply) {
        val d = disc ?: return
        if (r.tag != d.tag) return
        val key = MC.hex(r.publicKey)
        if (car.isCar(key) || car.tooStrong(r.rssi)) return
        synchronized(d.keys) { if (!d.keys.add(key)) return; d.got += Heard(key.take(idBytes * 2), r.snr, r.rssi) }
        val s = _state.value
        val proto = s.protocol ?: return
        lastHeardAt = SystemClock.elapsedRealtime()
        cover(d.pos.latitude, d.pos.longitude)
        addLog("DISC", tr("%s answered: heard us at %.1f dB").format(name(key), r.remoteSnr), r.snr, key); sound(REPLY)
        scope.launch {
            record(row(WardriveRules.DISC, d.pos.latitude, d.pos.longitude, proto, s.session, snr = r.snr, rssi = r.rssi, heard = 1,
                source = key, remoteSnr = r.remoteSnr, detail = WardriveRules.nodeTypeName(r.nodeType)))
            _state.update { it.copy(disc = it.disc + 1) }
        }
    }

    private suspend fun finishDisc(d: PendingDisc, protocol: ProtocolType, session: Long) {
        val got = synchronized(d.keys) { d.got.toList() }
        if (got.isEmpty()) {
            addLog("DISC", tr("No repeater answered"))
            if (prefs.wdDiscDrop.value) record(row(WardriveRules.DROP, d.pos.latitude, d.pos.longitude, protocol, session, detail = "disc"))
        } else _state.update { it.copy(top = WardriveRules.topHeard(got)) }
    }

    private suspend fun traceStep(mc: MeshCoreRadio, l: Location) {
        val id = prefs.wdTraceId.value.trim().lowercase()
        mc.traceRepeater(id).onSuccess { tag ->
            trace = PendingTrace(tag, SystemClock.elapsedRealtime(), l, id)
            _state.update { it.copy(listening = tr("Waiting for %s…").format(name(id))) }
            addLog("TRACE", tr("Trace sent to %s").format(name(id))); sound(SENT)
        }.onFailure { addLog("TRACE", it.message ?: tr("Trace failed"), error = true) }
    }

    private fun onTrace(t: MC.Trace) {
        val p = trace ?: return
        if (t.tag != p.tag) return
        trace = null
        val s = _state.value
        val proto = s.protocol ?: return
        val remote = t.snrs.firstOrNull()
        lastHeardAt = SystemClock.elapsedRealtime()
        cover(p.pos.latitude, p.pos.longitude)
        addLog("TRACE", tr("%s answered: we heard it at %.1f dB, it heard us at %s").format(name(p.id), t.finalSnr, remote?.let { "%.1f dB".format(it) } ?: "?"), t.finalSnr, p.id)
        sound(REPLY)
        scope.launch {
            record(row(WardriveRules.TRACE, p.pos.latitude, p.pos.longitude, proto, s.session, snr = t.finalSnr, heard = 1, source = p.id, remoteSnr = remote))
            _state.update { it.copy(traces = it.traces + 1, top = listOf(Heard(p.id, t.finalSnr, null)), listening = null) }
        }
    }

    private suspend fun traceTimedOut(t: PendingTrace, protocol: ProtocolType, session: Long) {
        addLog("TRACE", tr("No answer from %s").format(name(t.id)))
        // Kept on this phone only, as a grey mark: one missed trace doesn't prove the area has no coverage.
        record(row(WardriveRules.DROP, t.pos.latitude, t.pos.longitude, protocol, session, source = t.id, detail = "trace"))
    }

    /** Called for every radio event while connected. */
    fun onEvent(e: RadioEvent) {
        val s = _state.value
        if (!s.running || e.protocol != s.protocol) return
        when (e) {
            is RadioEvent.Ack -> ping?.let { p ->
                // Meshtastic: a neighbour rebroadcast our position (an implicit ack).
                if (e.packetId == p.id && e.delivered) {
                    synchronized(p.heard) { p.heard["ack"] = Heard("ack", null, null) }
                    ping = null; sound(REPLY); scope.launch { finishPing(p) }
                }
            }
            is RadioEvent.Repeat -> {
                // A repeater passing our own #wardriving ping on: checked against what we sent, so other traffic on the channel doesn't count.
                val p = ping ?: return
                if (!e.outgoing || e.packetId != p.id) return
                e.path.lastOrNull()?.let { idBytes = (it.length / 2).coerceIn(1, 4) }
                val h = car.credit(e.path, e.snr, e.rssi) ?: return
                val added = synchronized(p.heard) {
                    val prev = p.heard[h.id.lowercase()]
                    if (prev == null || (h.snr ?: -99f) > (prev.snr ?: -99f)) p.heard[h.id.lowercase()] = h
                    prev == null
                }
                if (added) { lastHeardAt = SystemClock.elapsedRealtime(); sound(REPLY) }
            }
            is RadioEvent.Heard -> {
                val snr = e.snr ?: return
                val l = freshFix() ?: return
                if (hidden(l.latitude, l.longitude)) return
                val id = e.fromId
                if (car.tooStrong(e.rssi) || (id.startsWith("rpt:") && car.isCar(id.removePrefix("rpt:")))) return
                lastHeardAt = SystemClock.elapsedRealtime()
                synchronized(rxBatch) {
                    if (rxBatch.isEmpty()) { rxBatchAt = SystemClock.elapsedRealtime(); rxBatchPos = l }
                    val b = rxBatch[id]
                    if (b == null) rxBatch[id] = RxBest(snr, e.rssi, l.latitude, l.longitude)
                    else if (snr > b.snr) { b.snr = snr; b.rssi = e.rssi; b.lat = l.latitude; b.lon = l.longitude }
                }
            }
            else -> {}
        }
    }

    /** Writes what was overheard, the best copy from each sender, after moving 25 m or 30 seconds. */
    private suspend fun flushRx(protocol: ProtocolType, session: Long, here: Location?) = writeRx(takeRx(here, force = false), protocol, session)

    private fun takeRx(here: Location?, force: Boolean): List<Pair<String, RxBest>> = synchronized(rxBatch) {
        if (rxBatch.isEmpty()) return emptyList()
        val pos = rxBatchPos
        val due = force || SystemClock.elapsedRealtime() - rxBatchAt >= 30_000 || (here != null && pos != null && pos.distanceTo(here) >= 25f)
        if (!due) return emptyList()
        rxBatch.entries.map { it.key to it.value }.also { rxBatch.clear(); rxBatchPos = null }
    }

    private suspend fun writeRx(batch: List<Pair<String, RxBest>>, protocol: ProtocolType, session: Long) {
        if (batch.isEmpty()) return
        for ((id, b) in batch) {
            record(row(WardriveRules.HEARD, b.lat, b.lon, protocol, session, snr = b.snr, rssi = b.rssi, heard = 1, source = id))
        }
        _state.update { it.copy(rx = it.rx + batch.size) }
        addLog("RX", tr("Heard") + " " + batch.joinToString(", ") { (id, b) -> name(id) + " (%.1f)".format(b.snr) })
    }

    private fun row(kind: Int, lat: Double, lon: Double, protocol: ProtocolType, session: Long, snr: Float? = null, rssi: Int? = null,
                    heard: Int = 0, source: String? = null, remoteSnr: Float? = null, detail: String? = null) =
        WardriveSampleEntity(session = session, protocol = protocol.name, lat = lat, lon = lon, timeMs = System.currentTimeMillis(), kind = kind,
            snr = snr, rssi = rssi, heard = heard, source = source, noise = lastNoise, remoteSnr = remoteSnr, detail = detail, mode = mode.name,
            uploaded = !shareOn(), forwarded = !forwardOn())

    private suspend fun record(sample: WardriveSampleEntity) {
        dao.insertWardrive(sample)
        _state.update { st -> st.copy(samples = st.samples + 1, bestSnr = sample.snr?.let { maxOf(st.bestSnr ?: it, it) } ?: st.bestSnr) }
    }

    /** A repeater as the screen shows it: your nickname for it, or its id. */
    fun name(id: String): String = WardriveRules.repeaterName(id, WardriveRules.nicknames(prefs.wdNicknames.value), idBytes)

    private fun addLog(type: String, text: String, snr: Float? = null, repeater: String? = null, error: Boolean = false) {
        _log.update { (listOf(LogEntry(System.currentTimeMillis(), type, text, snr, repeater, error)) + it).take(500) }
    }

    // ---------------------------------------------------------------- sounds

    private var tones: ToneGenerator? = null

    private fun sound(kind: Int) {
        if (!prefs.wdSounds.value) return
        val want = when (kind) { SENT -> prefs.wdSoundPing.value; REPLY -> prefs.wdSoundReply.value; else -> prefs.wdSoundLost.value }
        if (!want) return
        val t = tones ?: runCatching { ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80) }.getOrNull()?.also { tones = it } ?: return
        when (kind) {
            SENT -> t.startTone(ToneGenerator.TONE_PROP_BEEP, 120)
            REPLY -> t.startTone(ToneGenerator.TONE_PROP_ACK, 160)
            else -> scope.launch { repeat(3) { runCatching { t.startTone(ToneGenerator.TONE_PROP_BEEP, 150) }; delay(300) } }
        }
    }

    // ---------------------------------------------------------------- sharing

    /**
     * Sends samples not yet shared to stpaulmesh.com. Only position (rounded to about 10 m), time,
     * signal and counts go out; never node names, IDs or anything about you.
     */
    suspend fun upload(protocol: ProtocolType): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            var total = 0
            while (true) {
                // Withdrawn while a backlog was going out: stop here, and what's left stays on the phone.
                if (!shareOn()) break
                val batch = dao.wardrivePending(protocol.name, 400)
                if (batch.isEmpty()) break
                val arr = JSONArray()
                batch.forEach { s ->
                    val k = WardriveRules.mapKind(s.kind, s.detail) ?: return@forEach   // held pings, noise readings, missed traces stay here
                    if (hidden(s.lat, s.lon)) return@forEach   // inside a home circle set after it was recorded: never leaves the phone
                    arr.put(JSONObject().put("t", s.timeMs).put("la", Math.round(s.lat * 1e4) / 1e4).put("lo", Math.round(s.lon * 1e4) / 1e4)
                        .put("k", k).put("h", s.heard).apply { s.snr?.let { put("s", it.toDouble()) }; s.rssi?.let { put("r", it) } })
                }
                if (arr.length() > 0) {
                    val body = JSONObject().put("v", 1).put("app", "Highbridge").put("samples", arr).toString().toByteArray()
                    val c = URL("$API/${if (protocol == ProtocolType.MESHCORE) "meshcore" else "meshtastic"}").openConnection() as HttpURLConnection
                    c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 15_000; c.readTimeout = 20_000
                    c.setRequestProperty("Content-Type", "application/json"); c.setRequestProperty("User-Agent", "Highbridge-Android")
                    c.instanceFollowRedirects = false
                    if (!shareOn()) break
                    c.outputStream.use { it.write(body) }
                    val code = c.responseCode
                    val reply = runCatching { (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.readText() }.getOrNull().orEmpty()
                    when {
                        code in 200..299 -> {}
                        // Outside the map area or rejected as implausible: keep them local, don't retry forever.
                        code == 422 -> { dao.markUploaded(batch.map { it.rowId }); error(runCatching { JSONObject(reply).optString("error") }.getOrNull() ?: "Not accepted") }
                        else -> error("stpaulmesh.com answered HTTP $code")
                    }
                }
                dao.markUploaded(batch.map { it.rowId })
                total += arr.length()
                if (batch.size < 400) break
            }
            total
        }.onSuccess { n -> if (protocol == _state.value.protocol) _state.update { it.copy(uploaded = it.uploaded + n, uploadError = null) } }
         .onFailure { e -> if (protocol == _state.value.protocol) _state.update { it.copy(uploadError = e.message) } }
    }

    /**
     * Also sends MeshCore samples to the endpoint you set under Settings, in the JSON other wardriving maps accept,
     * 50 at a time. Only samples recorded after you set the address go there.
     */
    suspend fun forward(): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val url = prefs.wdFwdUrl.value.trim()
            if (url.isEmpty() || !forwardOn()) return@runCatching 0
            require(url.startsWith("https://", true)) { tr("The address must start with https://") }
            val self = (radio(ProtocolType.MESHCORE) as? MeshCoreRadio)?.selfInfo?.value
            val apiKey = prefs.wdFwdKey.value.trim()
            val station = WardriveRules.Station(
                contact = if (prefs.wdFwdContact.value) self?.publicKey?.let { MC.hex(it, 4) } else null,
                radioFreq = self?.let { WardriveRules.radioFreq(it.freqKhz, it.bwHz, it.sf, it.cr) },
                power = self?.let { WardriveRules.powerText(it.txPower) },
                externalAntenna = prefs.wdExtAntenna.value)
            var total = 0
            while (true) {
                val batch = dao.wardriveToForward(50)
                if (batch.isEmpty()) break
                val items = batch.filter { WardriveRules.forwardable(it.kind, it.detail) && !hidden(it.lat, it.lon) }.map { WardriveRules.forwardItem(rowOf(it), station, idBytes) }
                if (items.isNotEmpty()) {
                    val body = JSONObject().put("data", JSONArray(items.map { JSONObject(it.filterValues { v -> v != null }) })).toString().toByteArray()
                    val c = URL(url).openConnection() as HttpURLConnection
                    c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 10_000; c.readTimeout = 10_000; c.instanceFollowRedirects = false
                    c.setRequestProperty("Content-Type", "application/json"); c.setRequestProperty("User-Agent", "Highbridge-Android")
                    if (!forwardOn() || url != prefs.wdFwdUrl.value.trim() || apiKey != prefs.wdFwdKey.value.trim()) break
                    apiKey.takeIf { it.isNotEmpty() }?.let { c.setRequestProperty("X-API-Key", it) }
                    c.outputStream.use { it.write(body) }
                    val code = c.responseCode
                    if (code !in 200..299) error("${URL(url).host} answered HTTP $code")
                }
                dao.markForwarded(batch.map { it.rowId })
                total += items.size
                if (batch.size < 50) break
            }
            total
        }.onSuccess { n -> _state.update { it.copy(forwarded = it.forwarded + n, forwardError = null) } }
         .onFailure { e -> _state.update { it.copy(forwardError = e.message) }; addLog("INFO", tr("Couldn't send to your endpoint: %s").format(e.message), error = true) }
    }

    /**
     * Sends whatever hasn't been shared yet for every network, not just the one picked on screen, so
     * "Share now" never misses a session recorded on the other network. [ShareResult.sent] says how many
     * went to each map; nothing sent and no error means everything was already shared (the app also
     * shares every 2 minutes while recording and again when you stop).
     */
    suspend fun uploadAll(): ShareResult {
        val sent = LinkedHashMap<ProtocolType, Int>()
        val errors = ArrayList<String>()
        val mapOn = shareOn()
        if (mapOn) for (p in PROTOCOLS) {
            val r = upload(p)
            r.getOrNull()?.let { if (it > 0) sent[p] = it }
            r.exceptionOrNull()?.let { errors += "${networkName(p)}: ${it.message ?: "upload failed"}" }
        }
        val fwd = if (forwardOn()) forward() else null
        return ShareResult(sent, errors.joinToString("; ").ifBlank { null }, fwd?.getOrNull(), fwd?.exceptionOrNull()?.let { it.message ?: "failed" }, mapOn)
    }

    /** What sharing did: samples sent to each stpaulmesh.com map, and to your own endpoint if you set one. */
    data class ShareResult(val sent: Map<ProtocolType, Int>, val error: String?, val forwarded: Int? = null, val forwardError: String? = null, val mapOn: Boolean = true)

    companion object {
        const val API = "https://stpaulmesh.com/api/coverage"
        /**
         * The coverage-sharing disclosure people agree to. 2 (0.22.3): names the recipient and the public map, explains that
         * positions with times can reveal journeys, and how withdrawing and deleting work. Raise it when the recipient, the
         * purpose or what is sent changes, so earlier consent doesn't carry over.
         */
        const val CONSENT_VERSION = 2
        fun shareAllowed(upload: Boolean, consentVersion: Int) = upload && consentVersion >= CONSENT_VERSION
        /** True inside the home privacy circle ("lat,lon" and metres), where nothing is recorded or sent. */
        fun insideCircle(home: String, hideM: Int, lat: Double, lon: Double): Boolean {
            val h = home.split(',').mapNotNull { it.trim().toDoubleOrNull() }
            return h.size == 2 && Geo.distanceM(h[0], h[1], lat, lon) < hideM
        }
        val PROTOCOLS = listOf(ProtocolType.MESHTASTIC, ProtocolType.MESHCORE)
        fun networkName(p: ProtocolType?) = if (p == ProtocolType.MESHCORE) "MeshCore" else "Meshtastic"
        private const val SENT = 0; private const val REPLY = 1; private const val LOST = 2

        fun rowOf(s: WardriveSampleEntity) = WardriveRules.Row(s.timeMs, s.kind, s.lat, s.lon, s.snr, s.rssi, s.remoteSnr, s.heard, s.source, s.noise, s.detail, s.mode)
    }
}
