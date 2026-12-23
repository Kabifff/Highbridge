// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.sdr

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** What the receiver is being used for. It can do one of these at a time. */
sealed interface Job {
    data class Listen(val hz: Long, val demod: Demod = Demod.NFM, val width: Int = demod.width, val squelch: Float? = null, val decode: Decode = Decode.NONE) : Job
    /** Goes through [channels], stopping on ones in use. */
    data class Scan(val channels: List<Long>, val demod: Demod, val width: Int = demod.width, val aboveDb: Float = 15f, val name: String = "") : Job
    data object Aircraft : Job
    data object Ships : Job
    data class Sensors(val hz: Long) : Job
    data class Survey(val band: MeshBand, val slotWidth: Int = 250_000) : Job
}
enum class Decode { NONE, APRS, ALERTS }

/** Where the sound goes: 48 kHz mono, between -1 and 1. Must not wait. */
interface AudioSink { fun write(samples: FloatArray, length: Int); fun close() }

data class SpectrumRow(val center: Long, val rate: Int, val db: FloatArray)
data class SdrState(
    val running: Boolean = false, val starting: Boolean = false, val info: SdrInfo? = null, val error: String? = null, val job: Job? = null,
    val hz: Long = 0, val center: Long = 0, val rate: Int = 0, val levelDb: Float = -140f, val open: Boolean = false,
    /** While scanning: true when stopped on a signal. */ val holding: Boolean = false,
    /** Blocks thrown away because the phone couldn't keep up. */ val dropped: Long = 0, val muted: Boolean = false,
    val gain: Int? = null, val ppm: Int = 0, val biasTee: Boolean = false, val recording: Boolean = false,
)

/** Runs one receiver: moves samples off USB on one thread, works on them on another, and publishes what comes out. */
class SdrEngine(private val clock: () -> Long = System::currentTimeMillis) {
    private val _state = MutableStateFlow(SdrState()); val state: StateFlow<SdrState> = _state.asStateFlow()
    private val _spectrum = MutableStateFlow<SpectrumRow?>(null); val spectrum: StateFlow<SpectrumRow?> = _spectrum.asStateFlow()
    private val _aircraft = MutableStateFlow<List<Aircraft>>(emptyList()); val aircraft = _aircraft.asStateFlow()
    private val _ships = MutableStateFlow<List<Ship>>(emptyList()); val ships = _ships.asStateFlow()
    private val _sensors = MutableStateFlow<List<SensorReading>>(emptyList()); val sensors = _sensors.asStateFlow()
    private val _survey = MutableStateFlow<SurveyResult?>(null); val survey = _survey.asStateFlow()
    private val _alerts = MutableStateFlow<List<SameAlert>>(emptyList()); val alerts = _alerts.asStateFlow()
    private val _packets = MutableSharedFlow<ByteArray>(extraBufferCapacity = 64); val packets: SharedFlow<ByteArray> = _packets.asSharedFlow()
    private val _newAlerts = MutableSharedFlow<SameAlert>(extraBufferCapacity = 16); val newAlerts: SharedFlow<SameAlert> = _newAlerts.asSharedFlow()

    /** Where to send sound. Called when listening starts. */
    var openAudio: () -> AudioSink? = { null }
    @Volatile var recorder: AudioSink? = null
        private set
    @Volatile var here: Pair<Double, Double>? = null
    @Volatile var europeanFm = false
    /** Sample rate for listening: wider shows more of the band and uses more battery. */
    @Volatile var listenRate = 960_000

    private class Block(val data: FloatArray) { var len = 0 }
    private inner class Session(val source: SdrSource) {
        val full = ArrayBlockingQueue<Block>(24); val free = ConcurrentLinkedQueue<Block>()
        val commands = ConcurrentLinkedQueue<() -> Unit>()
        @Volatile var alive = true
        var worker: Work? = null
        var skip = 0
        var rate = 0; var center = 0L
    }
    @Volatile private var session: Session? = null
    private var attempt = 0
    /** The thread that has the receiver open. The next one waits for it, as a dongle can only be opened once. */
    private var holder: Thread? = null

    /** Opens a receiver and starts [job]. Returns at once; [state] tells how it went. */
    @Synchronized fun start(job: Job, open: () -> SdrSource) {
        stop()
        val old = _state.value; val before = holder; val mine = ++attempt
        _state.value = SdrState(starting = true, job = job, gain = old.gain, ppm = old.ppm, muted = old.muted)
        holder = Thread({
            before?.join(5_000)
            if (attempt != mine) return@Thread
            val source = try { open() } catch (e: Exception) {
                synchronized(this) { if (attempt == mine) _state.update { it.copy(starting = false, error = e.message ?: e.javaClass.simpleName) } }
                return@Thread
            }
            val s = Session(source)
            synchronized(this) {
                if (attempt != mine) { source.close(); return@Thread }       // stopped while it was opening
                session = s
            }
            val work = Thread({ workLoop(s, job) }, "sdr-work").apply { priority = Thread.MAX_PRIORITY - 1 }
            var problem: String? = null
            try {
                val st = _state.value
                if (st.ppm != 0) source.setPpm(st.ppm)
                begin(s, job)
                source.setGain(st.gain)
                _state.update { it.copy(running = true, starting = false, info = source.info, error = null) }
                work.start()
                source.run { iq, len ->
                    val b = s.free.poll()?.takeIf { it.data.size >= len } ?: Block(FloatArray(len))
                    System.arraycopy(iq, 0, b.data, 0, len); b.len = len
                    if (!s.full.offer(b)) { s.free.offer(b); _state.update { it.copy(dropped = it.dropped + 1) } }
                }
                if (s.alive) problem = "The receiver stopped sending. Check the cable and adapter."
            } catch (e: Exception) { if (s.alive) problem = e.message ?: e.javaClass.simpleName }
            s.alive = false
            if (work.state == Thread.State.NEW) s.worker?.close() else runCatching { work.join(2_000) }
            runCatching { source.close() }
            synchronized(this) { if (session === s) { session = null; stopRecording(); _state.update { it.copy(running = false, starting = false, holding = false, open = false, error = problem) } } }
        }, "sdr-usb").apply { priority = Thread.MAX_PRIORITY; isDaemon = true; start() }
    }

    @Synchronized fun stop() {
        attempt++
        val s = session
        session = null
        stopRecording()
        if (s != null) { s.alive = false; s.source.stop() }
        _state.update { it.copy(running = false, starting = false, holding = false, open = false) }
    }

    /** Runs [block] between two pieces of signal, so settings never change in the middle of one. */
    private fun command(block: Session.() -> Unit) { val s = session ?: return; s.commands.add { s.block() } }

    /** Changes what the open receiver is doing. */
    fun switchTo(job: Job) = command { begin(this, job) }

    fun setGain(g: Int?) { _state.update { it.copy(gain = g) }; command { source.setGain(g) } }
    fun setPpm(p: Int) { _state.update { it.copy(ppm = p) }; command { source.setPpm(p) } }
    fun setBiasTee(on: Boolean) { command { source.setBiasTee(on); _state.update { it.copy(biasTee = on) } } }
    /** Silences the speaker; decoding and recording go on. */
    fun setMuted(on: Boolean) { _state.update { it.copy(muted = on) } }
    /** Tunes while listening. */
    fun tune(hz: Long) { (_state.value.job as? Job.Listen)?.let { switchTo(it.copy(hz = hz)) } }
    fun skipChannel() = command { (worker as? ScanWork)?.skipCurrent() }
    fun clearAlerts() { _alerts.value = emptyList() }
    fun clearSensors() { _sensors.value = emptyList() }

    fun startRecording(sink: AudioSink) { recorder?.close(); recorder = sink; _state.update { it.copy(recording = true) } }
    fun stopRecording() { recorder?.close(); recorder = null; _state.update { it.copy(recording = false) } }

    private fun begin(s: Session, job: Job) {
        val old = s.worker
        val next: Work = when (job) {
            is Job.Listen -> (old as? ListenWork)?.takeIf { it.canBecome(job) }?.also { it.change(job) } ?: ListenWork(s, job)
            is Job.Scan -> ScanWork(s, job)
            Job.Aircraft -> AircraftWork(s)
            Job.Ships -> ShipWork(s)
            is Job.Sensors -> SensorWork(s, job)
            is Job.Survey -> SurveyWork(s, job)
        }
        if (next !== old) old?.close()
        s.worker = next
        _state.update { it.copy(job = job, holding = false) }
    }

    private fun workLoop(s: Session, @Suppress("UNUSED_PARAMETER") job: Job) {
        try {
            while (s.alive) {
                while (true) (s.commands.poll() ?: break).invoke()
                val b = s.full.poll(100, TimeUnit.MILLISECONDS) ?: continue
                if (s.skip > 0) s.skip -= b.len / 2 else s.worker?.feed(b.data, b.len)
                s.free.offer(b)
            }
        } catch (e: Exception) {
            s.alive = false; s.source.stop()
            synchronized(this) { if (session === s) { session = null; stopRecording(); _state.update { it.copy(running = false, open = false, holding = false, error = e.message ?: e.javaClass.simpleName) } } }
        } finally { s.worker?.close() }
    }

    private fun Session.retune(hz: Long, newRate: Int = rate) {
        if (newRate != rate) { rate = source.setSampleRate(newRate).let { if (abs(it - newRate) < 5) newRate else it } }
        source.setFrequency(hz); center = hz
        // What's already on its way was heard on the old frequency.
        while (true) free.offer(full.poll() ?: break)
        skip = rate / 40
        _state.update { it.copy(center = hz, rate = rate) }
    }

    private abstract inner class Work(val s: Session) { abstract fun feed(iq: FloatArray, len: Int); open fun close() {} }

    private fun meter(rate: Int) = SpectrumMeter(2048, 6).apply { skipBetweenRows = maxOf(0, rate / 15 - 6 * 2048) }
    private fun rateFor(s: Session, want: Int) = s.source.info.rates.filter { it <= want }.maxOrNull() ?: s.source.info.rates.first()

    private inner class ListenWork(s: Session, private var job: Job.Listen) : Work(s) {
        private val rate = rateFor(s, listenRate)
        private var rx = make(job)
        private val spectrum = meter(rate)
        private var levelAt = 0
        private var afsk: AfskDecoder? = null; private var same: SameDecoder? = null
        private val sink: AudioSink?
        init { place(job, true); decoders(); sink = openAudio() }
        private fun make(j: Job.Listen) = Receiver(rate, j.demod, j.width, europeanFm).also { it.squelch = j.squelch }
        private fun decoders() {
            afsk = if (job.decode == Decode.APRS) AfskDecoder { _packets.tryEmit(it) } else null
            same = if (job.decode == Decode.ALERTS) SameDecoder { a -> _alerts.update { l -> (listOf(a) + l.filter { it.header != a.header }).take(50) }; _newAlerts.tryEmit(a) } else null
            rx.onRaw = when { afsk != null -> afsk!!::feed; same != null -> same!!::feed; else -> null }
        }
        private fun place(j: Job.Listen, force: Boolean = false) {
            val hz = j.hz.coerceIn(s.source.info.range)
            val edge = rate * 0.42 - j.width / 2
            // Stay put while the signal is on screen, so the waterfall doesn't jump; and off the exact center, where some receivers have a spike.
            if (force || abs(hz - s.center) > edge) s.retune(hz, rate)
            rx.offset = (hz - s.center).toDouble()
            _state.update { it.copy(hz = hz) }
        }
        fun canBecome(j: Job.Listen) = rateFor(s, listenRate) == rate
        fun change(j: Job.Listen) {
            val old = job; job = j
            if (j.demod != old.demod || j.width != old.width) rx = make(j)
            rx.squelch = j.squelch
            if (j.decode != old.decode || j.demod != old.demod || j.width != old.width) decoders()
            place(j)
        }
        override fun feed(iq: FloatArray, len: Int) {
            spectrum.feed(iq, len) { _spectrum.value = SpectrumRow(s.center, rate, it) }
            rx.process(iq, len) { a, n -> if (!_state.value.muted) sink?.write(a, n); if (rx.isOpen) recorder?.write(a, n) }
            levelAt += len / 2
            if (levelAt > rate / 10) { levelAt = 0; _state.update { it.copy(levelDb = rx.level, open = rx.isOpen) } }
        }
        override fun close() { sink?.close() }
    }

    private inner class ScanWork(s: Session, private val job: Job.Scan) : Work(s) {
        private val rate = rateFor(s, 1_920_000)
        private val scanner = Scanner(job.channels, rate, job.width)
        private val spectrum = meter(rate); private val sink: AudioSink?
        private var rx: Receiver? = null; private var found = 0L; private var silent = 0; private var levelAt = 0
        init { s.retune(scanner.current, rate); sink = openAudio() }
        fun skipCurrent() { if (rx != null) { scanner.skipped += found; release() } }
        private fun release() { rx = null; _state.update { it.copy(holding = false, open = false) }; s.retune(scanner.current) }
        override fun feed(iq: FloatArray, len: Int) {
            spectrum.feed(iq, len) { _spectrum.value = SpectrumRow(s.center, rate, it) }
            val r = rx
            if (r == null) {
                when (val step = scanner.feed(iq, len, job.aboveDb)) {
                    Scanner.Step.More -> {}
                    Scanner.Step.Next -> s.retune(scanner.current)
                    is Scanner.Step.Found -> {
                        found = step.hz; silent = 0
                        val floor = _spectrum.value?.db?.sortedArray()?.let { it[it.size * 3 / 10] } ?: -90f
                        // Spectrum bins are narrower than the channel, so scale the background up to what fills it.
                        val background = floor + db((job.width / (rate / 2048f)))
                        rx = Receiver(rate, job.demod, job.width, europeanFm).also { it.offset = (found - s.center).toDouble(); it.squelch = background + 6 }
                        _state.update { it.copy(hz = found, holding = true) }
                    }
                }
                return
            }
            r.process(iq, len) { a, n -> if (!_state.value.muted) sink?.write(a, n); if (r.isOpen) recorder?.write(a, n) }
            silent = if (r.isOpen) 0 else silent + len / 2
            levelAt += len / 2
            if (levelAt > rate / 10) { levelAt = 0; _state.update { it.copy(levelDb = r.level, open = r.isOpen) } }
            if (silent > rate * 2L) release()                          // two seconds for a reply before moving on
        }
        override fun close() { sink?.close() }
    }

    private inner class AircraftWork(s: Session) : Work(s) {
        private val tracker = AircraftTracker(); private var since = 0
        private val rate = s.source.info.adsbRate
        private val decoder = ModeSDecoder { tracker.accept(it, clock()) }
        init { s.retune(1_090_000_000L, rate); _state.update { it.copy(hz = 1_090_000_000L) } }
        override fun feed(iq: FloatArray, len: Int) {
            tracker.here = here
            decoder.feed(iq, len); since += len / 2
            if (since > rate) { since = 0; _aircraft.value = tracker.aircraft(clock()) }
        }
        override fun close() { _aircraft.value = emptyList() }
    }

    private inner class ShipWork(s: Session) : Work(s) {
        private val tracker = ShipTracker(); private var changed = false; private var since = 0
        private val rate = s.source.info.rates.first()
        private val decoder = AisDecoder(rate) { if (tracker.accept(it, clock()) != null) changed = true }
        private val spectrum = meter(rate)
        init { s.retune(AisDecoder.CENTER, rate); _state.update { it.copy(hz = AisDecoder.CENTER) } }
        override fun feed(iq: FloatArray, len: Int) {
            decoder.feed(iq, len); spectrum.feed(iq, len) { _spectrum.value = SpectrumRow(s.center, rate, it) }
            since += len / 2
            if (changed || since > rate * 30) { changed = false; since = 0; _ships.value = tracker.ships(clock()) }
        }
        override fun close() { _ships.value = emptyList() }
    }

    private inner class SensorWork(s: Session, job: Job.Sensors) : Work(s) {
        // Sensors above 800 MHz wander further from their frequency, so listen wider there.
        private val rate = rateFor(s, if (job.hz > 800_000_000) 960_000 else 240_000)
        private val spectrum = meter(rate)
        private val decoder = SensorDecoder(rate) { r -> val x = r.copy(at = clock()); _sensors.update { l -> (listOf(x) + l.filter { it.key != x.key }).take(100) } }
        init { s.retune(job.hz, rate); _state.update { it.copy(hz = job.hz) } }
        override fun feed(iq: FloatArray, len: Int) { decoder.feed(iq, len); spectrum.feed(iq, len) { _spectrum.value = SpectrumRow(s.center, rate, it) } }
    }

    private inner class SurveyWork(s: Session, job: Job.Survey) : Work(s) {
        private val rate = rateFor(s, 1_920_000)
        private val survey = BandSurvey(job.band, rate, job.slotWidth); private var at = 0L
        init { _survey.value = null; s.retune(survey.current, rate) }
        override fun feed(iq: FloatArray, len: Int) {
            if (!survey.feed(iq, len)) return
            s.retune(survey.current)
            if (clock() - at > 1_000) { at = clock(); _survey.value = survey.result() }
        }
    }
}
