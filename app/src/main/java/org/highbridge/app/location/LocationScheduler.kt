// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.location

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.BatteryManager
import android.os.Build
import android.os.Looper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import org.highbridge.app.data.Prefs
import org.highbridge.app.radio.RadioManager
import org.highbridge.core.protocol.PowerProfile

/**
 * GPS without Google Play Services: Fast (35 s, recommended) through Ultra Eco (15 min), with the
 * distance filter from the power profile. Uses Android's own fused provider on Android 12+.
 */
class LocationScheduler(private val ctx: Context, private val prefs: Prefs, private val radios: RadioManager) {
    private val lm = ctx.getSystemService(LocationManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var running = false

    /** What the GPS is doing: satellites seen and used, accuracy, and when the last fix came in. */
    data class GpsStatus(val satsInView: Int = 0, val satsUsed: Int = 0, val accuracyM: Float? = null, val lastFixMs: Long = 0, val provider: String = "",
                         val pdop: Double? = null, val hdop: Double? = null)
    val status = MutableStateFlow(GpsStatus())

    private val listener = LocationListener { l: Location ->
        status.value = status.value.copy(accuracyM = if (l.hasAccuracy()) l.accuracy else null, lastFixMs = System.currentTimeMillis(), provider = l.provider ?: "")
        radios.onLocation(l.latitude, l.longitude, if (l.hasAltitude()) l.altitude else null)
        status.value.let { st -> radios.onGpsQuality(st.satsInView.takeIf { it > 0 }, st.pdop, st.hdop) }
        stillCheck(l)
    }

    /** Still for a few minutes: the GPS rests (one check every 5 minutes) until the phone moves again. */
    val resting = MutableStateFlow(false)
    private var anchor: Location? = null
    private var anchorSince = 0L
    private val sensors = ctx.getSystemService(android.hardware.SensorManager::class.java)
    private val motion = object : android.hardware.TriggerEventListener() {
        override fun onTrigger(e: android.hardware.TriggerEvent?) { anchor = null; resting.value = false }
    }

    private fun stillCheck(l: Location) {
        if (!prefs.gpsRestWhenStill.value || radios.trackRecording.value) { anchor = null; if (resting.value) resting.value = false; return }
        val a = anchor
        // Fixes wander a little even when nothing moves, more so when they're rough.
        val slack = maxOf(30f, if (l.hasAccuracy()) l.accuracy * 1.5f else 30f)
        if (a == null || a.distanceTo(l) > slack) {
            anchor = l; anchorSince = System.currentTimeMillis()
            if (resting.value) resting.value = false
        } else if (!resting.value && System.currentTimeMillis() - anchorSince >= StillDetector.STILL_AFTER_MS) {
            resting.value = true
            // The motion sensor wakes the GPS as soon as the phone is carried off, without waiting for the next check.
            runCatching { sensors?.getDefaultSensor(android.hardware.Sensor.TYPE_SIGNIFICANT_MOTION)?.let { sensors.requestTriggerSensor(motion, it) } }
        }
    }
    private val gnss = object : android.location.GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(s: android.location.GnssStatus) {
            status.value = status.value.copy(satsInView = s.satelliteCount, satsUsed = (0 until s.satelliteCount).count { s.usedInFix(it) })
        }
    }

    /** Dilution of precision from the GPS's own GSA sentences (Android doesn't give it any other way). */
    private val nmea = android.location.OnNmeaMessageListener { msg, _ ->
        NmeaDop.parse(msg)?.let { (p, h) -> status.value = status.value.copy(pdop = p, hdop = h) }
    }

    private var started = false

    @SuppressLint("MissingPermission")
    fun start() {
        if (started) return
        // Only for a person who turned location on, and only while Android still allows it (it can be revoked or
        // auto-reset at any time; then nothing starts and features show "no fix").
        if (prefs.useLocation.value != true || !org.highbridge.app.ui.Perms.hasAnyLocation(ctx)) return
        started = true
        scope.launch {
            runCatching { lm.registerGnssStatusCallback(gnss, android.os.Handler(Looper.getMainLooper())) }
            runCatching { lm.addNmeaListener(nmea, android.os.Handler(Looper.getMainLooper())) }
            launch { prefs.gpsRestWhenStill.collect { on -> if (!on) { anchor = null; resting.value = false } } }
            combine(prefs.locationMode, prefs.powerProfile, radios.trackRecording, resting) { m, p, rec, rest -> StillDetector.Plan(m, p, rec, rest) }.collect { (mode, profile, recording, rest) ->
                stopUpdates()
                val provider = when {
                    Build.VERSION.SDK_INT >= 31 && lm.allProviders.contains(LocationManager.FUSED_PROVIDER) -> LocationManager.FUSED_PROVIDER
                    // The GPS itself needs precise location; with only approximate allowed, the network provider answers.
                    lm.allProviders.contains(LocationManager.GPS_PROVIDER) && org.highbridge.app.ui.Perms.hasPrecise(ctx) -> LocationManager.GPS_PROVIDER
                    else -> LocationManager.NETWORK_PROVIDER
                }
                val interval = StillDetector.intervalMs(mode, profile, recording, rest)
                runCatching {
                    lm.requestLocationUpdates(provider, interval, if (recording) 0f else profile.minDistanceMeters, listener, Looper.getMainLooper())
                    lm.getLastKnownLocation(provider)?.let { listener.onLocationChanged(it) }
                    running = true
                }
            }
        }
    }

    /**
     * Stops the GPS completely: the person turned "Use this phone's location" off, or Android took the permission away.
     * Nothing restarts it until [start] is called again for a feature that needs it.
     */
    fun stop() {
        if (!started) return
        started = false
        scope.coroutineContext[kotlinx.coroutines.Job]?.children?.forEach { it.cancel() }
        stopUpdates()
        runCatching { lm.unregisterGnssStatusCallback(gnss) }
        runCatching { lm.removeNmeaListener(nmea) }
        resting.value = false; anchor = null
    }

    companion object { const val TRACK_INTERVAL_MS = StillDetector.TRACK_INTERVAL_MS }

    private fun stopUpdates() { if (running) runCatching { lm.removeUpdates(listener) }; running = false }
}

/** Switches to Ultra-Low Power below 20% battery (if allowed) and back once charging or above 30%. */
class PowerProfileManager(private val ctx: Context, private val prefs: Prefs) {
    val batteryPct = MutableStateFlow<Int?>(null)
    private var previous: PowerProfile? = null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1); val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            val charging = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1).let { it == BatteryManager.BATTERY_STATUS_CHARGING || it == BatteryManager.BATTERY_STATUS_FULL }
            if (level < 0) return
            val pct = level * 100 / scale
            batteryPct.value = pct
            if (!prefs.autoLowBattery.value) return
            if (pct < 20 && !charging && prefs.powerProfile.value != PowerProfile.ULTRA_LOW_POWER) {
                previous = prefs.powerProfile.value; prefs.setPowerProfile(PowerProfile.ULTRA_LOW_POWER)
            } else if ((charging || pct > 30) && previous != null) {
                prefs.setPowerProfile(previous!!); previous = null
            }
        }
    }

    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
    private var started = false
    private var beforeSaver: PowerProfile? = null

    /** Android's battery saver on: Ultra-Low Power until it's turned off again (if the owner wants that). */
    private val saverReceiver = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) = saverChanged() }
    private fun saverChanged() {
        val saver = ctx.getSystemService(android.os.PowerManager::class.java)?.isPowerSaveMode == true
        if (saver && prefs.followBatterySaver.value && prefs.powerProfile.value != PowerProfile.ULTRA_LOW_POWER) {
            beforeSaver = prefs.powerProfile.value; prefs.setPowerProfile(PowerProfile.ULTRA_LOW_POWER)
        } else if (!saver && beforeSaver != null) {
            prefs.setPowerProfile(beforeSaver!!); beforeSaver = null
        }
    }

    fun start() {
        if (started) return
        started = true
        ctx.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        ctx.registerReceiver(saverReceiver, IntentFilter(android.os.PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        saverChanged()
        // Bluetooth link speed follows the power profile.
        scope.launch { prefs.powerProfile.collect { org.highbridge.core.protocol.link.GattClient.setPriorityForAll(it.blePriority.gattValue) } }
    }
}

/** How often the GPS checks, from the GPS mode, the power plan, track recording and whether the phone is resting. */
object StillDetector {
    const val TRACK_INTERVAL_MS = 10_000L
    /** Still this long (within a fix's wander) before the GPS rests. */
    const val STILL_AFTER_MS = 3 * 60_000L
    const val REST_INTERVAL_MS = 5 * 60_000L
    data class Plan(val mode: org.highbridge.core.protocol.LocationUpdateMode, val profile: PowerProfile, val recording: Boolean, val resting: Boolean)

    fun intervalMs(mode: org.highbridge.core.protocol.LocationUpdateMode, profile: PowerProfile, recording: Boolean, resting: Boolean): Long {
        val base = when {
            recording -> TRACK_INTERVAL_MS   // a recorded track needs frequent fixes; points are kept every 10 m moved
            profile == PowerProfile.ULTRA_LOW_POWER -> maxOf(mode.intervalMs, profile.locationMode.intervalMs)
            else -> mode.intervalMs
        }
        return if (resting && !recording) maxOf(base, REST_INTERVAL_MS) else base
    }
}

/** PDOP and HDOP from an NMEA GSA sentence ("$GNGSA,A,3,…,PDOP,HDOP,VDOP*cs"), or null if it isn't one or has none. */
object NmeaDop {
    fun parse(sentence: String): Pair<Double?, Double?>? {
        val body = sentence.trim().substringBefore('*')
        if (body.length < 6 || !body.startsWith("$") || body.substring(3, 6) != "GSA") return null
        val f = body.split(',')
        if (f.size < 17) return null
        val pdop = f[15].toDoubleOrNull()?.takeIf { it > 0 && it < 99.9 }
        val hdop = f[16].toDoubleOrNull()?.takeIf { it > 0 && it < 99.9 }
        return if (pdop == null && hdop == null) null else pdop to hdop
    }
}
