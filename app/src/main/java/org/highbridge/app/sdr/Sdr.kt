// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.sdr

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.usb.UsbManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.highbridge.app.HighbridgeApp
import org.highbridge.app.MainActivity
import org.highbridge.app.R
import org.highbridge.app.aprs.AprsData
import org.highbridge.app.aprs.AprsPacket
import org.highbridge.app.aprs.AprsParser
import org.highbridge.app.aprs.Ax25
import org.highbridge.app.ui.screens.requestUsbPermission
import org.highbridge.app.ui.tr
import org.highbridge.sdr.AudioSink
import org.highbridge.sdr.Decode
import org.highbridge.sdr.Demod
import org.highbridge.sdr.Job
import org.highbridge.sdr.Receiver
import org.highbridge.sdr.RtlTcp
import org.highbridge.sdr.SameAlert
import org.highbridge.sdr.SdrEngine
import org.highbridge.sdr.SdrKind
import org.highbridge.sdr.SdrSource
import java.io.File
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The app's one software radio. It outlives the screens, so listening goes on while you look at the map. */
@SuppressLint("StaticFieldLeak")    // holds the application context only
object Sdr {
    val engine = SdrEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var ctx: Context
    private val sp get() = ctx.getSharedPreferences("sdr", Context.MODE_PRIVATE)

    data class Bookmark(val name: String, val hz: Long, val demod: Demod, val width: Int)
    /** An APRS station heard off the air by the dongle. */
    data class Station(val call: String, val text: String, val lat: Double?, val lon: Double?, val path: String, val at: Long)

    private val _bookmarks = MutableStateFlow<List<Bookmark>>(emptyList()); val bookmarks: StateFlow<List<Bookmark>> = _bookmarks
    private val _stations = MutableStateFlow<List<Station>>(emptyList()); val stations: StateFlow<List<Station>> = _stations

    /** Called once from the application; costs nothing until a receiver is started. */
    fun install(app: HighbridgeApp) {
        ctx = app
        _bookmarks.value = sp.getString("bookmarks", null).orEmpty().lines().mapNotNull(::readBookmark)
        engine.openAudio = ::PhoneSpeaker
        engine.setPpm(sp.getInt("ppm", 0)); engine.setGain(sp.getInt("gain", -1).takeIf { it >= 0 })
        engine.listenRate = sp.getInt("rate", 960_000)
        // De-emphasis differs: 75 µs in the Americas and South Korea, 50 µs nearly everywhere else.
        engine.europeanFm = Locale.getDefault().country.let { it.isNotEmpty() && it !in setOf("US", "CA", "MX", "BR", "KR", "PR", "CO", "PE", "CL", "AR") }
        scope.launch { app.radios.myLocation.collect { engine.here = it } }
        scope.launch { engine.packets.collect { f -> Ax25.decode(f)?.let(::heard) } }
        scope.launch { engine.newAlerts.collect(::alert) }
        scope.launch { engine.state.map { it.running || it.starting }.distinctUntilChanged().collect { on -> if (on) SdrService.start(ctx) } }
        scope.launch { engine.state.map { s -> s.error?.takeIf { (s.job as? Job.Listen)?.decode == Decode.ALERTS } }.distinctUntilChanged().collect { it?.let(::watchEnded) } }
    }

    // ---- choices kept between uses ----
    var tcpAddress: String get() = sp.getString("tcp", "").orEmpty(); set(v) = sp.edit().putString("tcp", v.trim()).apply()
    var lastHz: Long get() = sp.getLong("hz", 162_400_000L); set(v) = sp.edit().putLong("hz", v).apply()
    var lastDemod: Demod get() = runCatching { Demod.valueOf(sp.getString("demod", null)!!) }.getOrDefault(Demod.NFM); set(v) = sp.edit().putString("demod", v.name).apply()
    /** Five-digit county codes to be notified about; empty means every alert heard. */
    var counties: String get() = sp.getString("counties", "").orEmpty(); set(v) = sp.edit().putString("counties", v).apply()
    var testAlerts: Boolean get() = sp.getBoolean("tests", false); set(v) = sp.edit().putBoolean("tests", v).apply()
    fun setGain(g: Int?) { sp.edit().putInt("gain", g ?: -1).apply(); engine.setGain(g) }
    fun setPpm(p: Int) { sp.edit().putInt("ppm", p).apply(); engine.setPpm(p) }
    fun setRate(r: Int) { sp.edit().putInt("rate", r).apply(); engine.listenRate = r; (engine.state.value.job as? Job.Listen)?.let(engine::switchTo) }

    private fun readBookmark(line: String): Bookmark? = line.split('\t').takeIf { it.size == 4 }?.let { (hz, d, w, name) -> runCatching { Bookmark(name, hz.toLong(), Demod.valueOf(d), w.toInt()) }.getOrNull() }
    private fun saveBookmarks() = sp.edit().putString("bookmarks", _bookmarks.value.joinToString("\n") { "${it.hz}\t${it.demod.name}\t${it.width}\t${it.name}" }).apply()
    fun bookmark(b: Bookmark) { _bookmarks.update { l -> (l.filter { it.hz != b.hz } + b.copy(name = b.name.replace(Regex("\\s+"), " ").trim())).sortedBy { it.hz } }; saveBookmarks() }
    fun forget(b: Bookmark) { _bookmarks.update { it - b }; saveBookmarks() }

    fun wipe() { engine.stop(); ctx.getSharedPreferences("sdr", Context.MODE_PRIVATE).edit().clear().commit() }

    // ---- starting ----
    private val usb get() = ctx.getSystemService(UsbManager::class.java)
    fun dongle() = AndroidUsbLink.find(usb)
    private val _preparing = MutableStateFlow(false)
    /** True while a PortaPack is being put in HackRF mode. */
    val preparing: StateFlow<Boolean> = _preparing

    /**
     * Starts [job] on the plugged-in receiver, asking for USB permission if Android hasn't given it yet. [say] gets
     * what went wrong. This doesn't belong to a screen, because a PortaPack that comes back as a HackRF can reopen the page.
     */
    fun startOnUsb(job: Job, say: (String) -> Unit) {
        if (_preparing.value) return
        scope.launch(Dispatchers.Main) {
            var d = dongle() ?: return@launch say(tr("Plug in a receiver first."))
            if (!requestUsbPermission(ctx, d)) return@launch say(tr("Highbridge needs your OK to use the dongle."))
            if (AndroidUsbLink.kind(d) == SdrKind.PORTAPACK) {
                _preparing.value = true
                val back = try {
                    val old = d
                    kotlinx.coroutines.withContext(Dispatchers.IO) { AndroidUsbLink.switchToHackRf(usb, old) }
                    kotlinx.coroutines.withTimeoutOrNull(12_000) { var f = dongle(); while (f == null || AndroidUsbLink.kind(f) == SdrKind.PORTAPACK) { delay(300); f = dongle() }; f }
                } catch (e: java.io.IOException) { _preparing.value = false; return@launch say(e.message.orEmpty()) }
                if (back != null) delay(1_000)      // it needs a moment to start
                _preparing.value = false
                d = back ?: return@launch say(tr("The PortaPack didn't switch to HackRF mode. Choose HackRF on its own menu, then try again."))
                if (!requestUsbPermission(ctx, d)) return@launch say(tr("Highbridge needs your OK to use the dongle."))
            }
            start(job)
        }
    }

    /** Starts [job] on the plugged-in dongle, or on [address] ("host:port") when given. Ask for USB permission first. */
    fun start(job: Job, address: String? = null) {
        val s = engine.state.value
        if (s.running) { engine.switchTo(job); return }
        engine.start(job) { open(address) }
    }
    private fun open(address: String?): SdrSource {
        if (!address.isNullOrBlank()) {
            val (host, port) = parseAddress(address) ?: throw IllegalArgumentException(tr("That address doesn't look right. Use a name or number, like 192.168.1.20."))
            return RtlTcp(host, port)
        }
        val d = dongle() ?: throw IllegalStateException(tr("No receiver found."))
        val link = AndroidUsbLink(usb, d)
        return try { AndroidUsbLink.kind(d)!!.open(link) } catch (e: Exception) { link.close(); throw e }
    }
    internal fun parseAddress(s: String): Pair<String, Int>? {
        val t = s.trim().removePrefix("rtl_tcp://").trimEnd('/')
        if (t.startsWith("[")) { val host = t.substringAfter('[').substringBefore(']'); val port = t.substringAfter("]:", "1234").toIntOrNull(); return if (host.isEmpty() || port !in 1..65535) null else host to port!! }
        val host = if (t.count { it == ':' } == 1) t.substringBefore(':') else t
        val port = if (t.count { it == ':' } == 1) t.substringAfter(':').toIntOrNull() else 1234
        return if (host.isBlank() || host.any { it.isWhitespace() || it == '/' } || port !in 1..65535) null else host to port!!
    }

    // ---- what comes in ----
    private fun heard(raw: AprsPacket) {
        val p = AprsParser.unwrap(raw)
        val d = AprsParser.parse(p); val now = System.currentTimeMillis()
        val s = when (d) {
            is AprsData.Position -> Station((d.objectName ?: p.source).trim(), d.comment, d.lat, d.lon, p.path.joinToString(","), now)
            is AprsData.Status -> Station(p.source, d.text, null, null, p.path.joinToString(","), now)
            is AprsData.Message -> Station(p.source, "→ ${d.addressee.trim()}: ${d.text}", null, null, p.path.joinToString(","), now)
            else -> Station(p.source, p.info.take(120), null, null, p.path.joinToString(","), now)
        }
        _stations.update { l -> val old = l.firstOrNull { it.call == s.call }; (listOf(if (s.lat == null && old != null) s.copy(lat = old.lat, lon = old.lon) else s) + l.filter { it.call != s.call }).take(200) }
    }

    internal fun wanted(a: SameAlert, counties: String, tests: Boolean): Boolean {
        if (a.isTest && !tests) return false
        val list = Regex("\\d{5}").findAll(counties).map { it.value }.toList()
        return list.isEmpty() || list.any(a::covers)
    }
    private fun alert(a: SameAlert) {
        if (!wanted(a, counties, testAlerts)) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_ALERTS, tr("Weather radio alerts"), NotificationManager.IMPORTANCE_HIGH))
        val until = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(a.expiresAt()))
        val text = listOf(a.states().joinToString(", "), tr("Until %s").format(until), a.station).filter { it.isNotBlank() }.joinToString(" · ")
        val n = NotificationCompat.Builder(ctx, CH_ALERTS).setSmallIcon(R.drawable.ic_stat_highbridge).setContentTitle(a.eventName).setContentText(text)
            .setCategory(NotificationCompat.CATEGORY_ALARM).setPriority(NotificationCompat.PRIORITY_HIGH).setAutoCancel(true).setContentIntent(open(ctx, "sdr?tab=ALERTS", 7101)).build()
        runCatching { NotificationManagerCompat.from(ctx).notify(a.header.hashCode(), n) }
    }
    /** Someone counting on alerts should know when the dongle was unplugged. */
    private fun watchEnded(why: String) {
        ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CH_ALERTS, tr("Weather radio alerts"), NotificationManager.IMPORTANCE_HIGH))
        val n = NotificationCompat.Builder(ctx, CH_ALERTS).setSmallIcon(R.drawable.ic_stat_highbridge).setContentTitle(tr("No longer watching for weather alerts")).setContentText(tr(why))
            .setAutoCancel(true).setContentIntent(open(ctx, "sdr?tab=ALERTS", 7101)).build()
        runCatching { NotificationManagerCompat.from(ctx).notify(7103, n) }
    }
    internal fun open(ctx: Context, route: String, id: Int): PendingIntent = PendingIntent.getActivity(ctx, id,
        Intent(ctx, MainActivity::class.java).putExtra("route", route).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    // ---- recordings ----
    private val dir get() = File(ctx.filesDir, "media/sdr").apply { mkdirs() }
    fun recordings(): List<File> = dir.listFiles { f -> f.extension == "wav" }.orEmpty().sortedByDescending { it.lastModified() }
    fun record() {
        val hz = engine.state.value.hz
        engine.startRecording(WavFile(File(dir, "%s_%.4fMHz.wav".format(Locale.ROOT, SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date()), hz / 1e6))))
    }

    private const val CH_ALERTS = "sdr_alerts"

    /** What the notification says about the current job. */
    internal fun describe(): String {
        val s = engine.state.value; val mhz = "%.3f MHz".format(s.hz / 1e6)
        return when (val j = s.job) {
            is Job.Listen -> when (j.decode) { Decode.ALERTS -> tr("Watching for weather alerts") + " · $mhz"; Decode.APRS -> "APRS · $mhz"; else -> tr("Listening") + " · $mhz" }
            is Job.Scan -> if (s.holding) tr("Listening") + " · $mhz" else tr("Scanning")
            Job.Aircraft -> tr("Aircraft"); Job.Ships -> tr("Ships"); is Job.Sensors -> tr("Sensors"); is Job.Survey -> tr("Checking the mesh band"); null -> ""
        }
    }
}

/** 48 kHz sound to the phone's speaker or headphones. Sound that doesn't fit is dropped, so the radio never waits. */
private class PhoneSpeaker : AudioSink {
    private val track = AudioTrack.Builder()
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        .setAudioFormat(AudioFormat.Builder().setSampleRate(Receiver.AUDIO).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
        .setBufferSizeInBytes(maxOf(AudioTrack.getMinBufferSize(Receiver.AUDIO, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT) * 2, Receiver.AUDIO / 2)).build()
    private var pcm = ShortArray(0)
    private var primed = false
    override fun write(samples: FloatArray, length: Int) {
        if (pcm.size < length) pcm = ShortArray(length)
        for (i in 0 until length) pcm[i] = (samples[i] * 32_000f).toInt().toShort()
        // Start with a little in hand, so small delays aren't heard.
        if (!primed) { track.write(ShortArray(Receiver.AUDIO / 10), 0, Receiver.AUDIO / 10, AudioTrack.WRITE_NON_BLOCKING); track.play(); primed = true }
        track.write(pcm, 0, length, AudioTrack.WRITE_NON_BLOCKING)
    }
    override fun close() { runCatching { track.pause(); track.flush() }; track.release() }
}

/** A 16-bit mono WAV file. The header is brought up to date as it grows, so a recording cut short still plays. */
internal class WavFile(file: File, private val rate: Int = Receiver.AUDIO) : AudioSink {
    private val out = RandomAccessFile(file, "rw").apply { setLength(0) }
    private var bytes = 0L; private var headerAt = 0L; private var closed = false
    init { header() }
    private fun header() {
        fun le(v: Long, n: Int) = ByteArray(n) { (v shr (8 * it)).toByte() }
        out.seek(0)
        out.write("RIFF".toByteArray() + le(36 + bytes, 4) + "WAVEfmt ".toByteArray() + le(16, 4) + le(1, 2) + le(1, 2) + le(rate.toLong(), 4) + le(rate * 2L, 4) + le(2, 2) + le(16, 2) + "data".toByteArray() + le(bytes, 4))
        out.seek(44 + bytes); headerAt = bytes
    }
    @Synchronized override fun write(samples: FloatArray, length: Int) {
        if (closed || bytes > 1_900_000_000L) return
        val b = ByteArray(2 * length)
        for (i in 0 until length) { val v = (samples[i] * 32_000f).toInt(); b[2 * i] = v.toByte(); b[2 * i + 1] = (v shr 8).toByte() }
        runCatching { out.write(b); bytes += b.size; if (bytes - headerAt > rate * 20L) header() }
    }
    @Synchronized override fun close() { if (closed) return; closed = true; runCatching { header() }; runCatching { out.close() } }
}

/** Keeps the receiver going with the screen off or another app open, and says so in a notification with a Stop button. */
class SdrService : Service() {
    private var wake: PowerManager.WakeLock? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var latest = 0
    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latest = startId
        show()                      // always first: Android ends an app whose service was started and doesn't say so in time
        if (intent?.action == STOP) Sdr.engine.stop()
        if (!going(Sdr.engine.state.value)) { finish(); return START_NOT_STICKY }
        if (wake == null) {
            @SuppressLint("WakelockTimeout")    // released in onDestroy, when the receiver stops
            wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "highbridge:sdr").apply { acquire() }
            scope.launch { Sdr.engine.state.map { if (going(it)) Sdr.describe() else null }.distinctUntilChanged().collectLatest { if (it == null) finish() else { kotlinx.coroutines.delay(500); show() } } }
        }
        return START_NOT_STICKY
    }
    private fun going(s: org.highbridge.sdr.SdrState) = s.running || s.starting
    /** Ends the service, unless it was asked to start again in the meantime. */
    private fun finish() { if (stopSelfResult(latest)) stopForeground(STOP_FOREGROUND_REMOVE) }
    private fun show() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL, tr("Software radio"), NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 7102, Intent(this, SdrService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_stat_highbridge).setContentTitle(tr("Software radio")).setContentText(Sdr.describe())
            .setOngoing(true).setSilent(true).setContentIntent(Sdr.open(this, "sdr", 7100)).addAction(0, tr("Stop"), stop).build()
        runCatching { if (Build.VERSION.SDK_INT >= 29) startForeground(7100, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE) else startForeground(7100, n) }
    }
    override fun onDestroy() { scope.coroutineContext[kotlinx.coroutines.Job]?.cancel(); wake?.let { if (it.isHeld) it.release() }; super.onDestroy() }

    companion object {
        private const val CHANNEL = "sdr"; private const val STOP = "org.highbridge.SDR_STOP"
        fun start(ctx: Context) { runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, SdrService::class.java)) } }
    }
}
