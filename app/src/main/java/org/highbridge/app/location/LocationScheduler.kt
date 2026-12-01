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
    data class GpsStatus(val satsInView: Int = 0, val satsUsed: Int = 0, val accuracyM: Float? = null, val lastFixMs: Long = 0, val provider: String = "")
    val status = MutableStateFlow(GpsStatus())

    private val listener = LocationListener { l: Location ->
        status.value = status.value.copy(accuracyM = if (l.hasAccuracy()) l.accuracy else null, lastFixMs = System.currentTimeMillis(), provider = l.provider ?: "")
        radios.onLocation(l.latitude, l.longitude, if (l.hasAltitude()) l.altitude else null)
    }
    private val gnss = object : android.location.GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(s: android.location.GnssStatus) {
            status.value = status.value.copy(satsInView = s.satelliteCount, satsUsed = (0 until s.satelliteCount).count { s.usedInFix(it) })
        }
    }

    private var started = false

    @SuppressLint("MissingPermission")
    fun start() {
        if (started) return
        started = true
        scope.launch {
            runCatching { lm.registerGnssStatusCallback(gnss, android.os.Handler(Looper.getMainLooper())) }
            combine(prefs.locationMode, prefs.powerProfile, radios.trackRecording) { m, p, rec -> Triple(m, p, rec) }.collect { (mode, profile, recording) ->
                stopUpdates()
                val provider = when {
                    Build.VERSION.SDK_INT >= 31 && lm.allProviders.contains(LocationManager.FUSED_PROVIDER) -> LocationManager.FUSED_PROVIDER
                    lm.allProviders.contains(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
                    else -> LocationManager.NETWORK_PROVIDER
                }
                val interval = when {
                    recording -> TRACK_INTERVAL_MS   // a recorded track needs frequent fixes; points are kept every 10 m moved
                    profile == PowerProfile.ULTRA_LOW_POWER -> maxOf(mode.intervalMs, profile.locationMode.intervalMs)
                    else -> mode.intervalMs
                }
                runCatching {
                    lm.requestLocationUpdates(provider, interval, if (recording) 0f else profile.minDistanceMeters, listener, Looper.getMainLooper())
                    lm.getLastKnownLocation(provider)?.let { listener.onLocationChanged(it) }
                    running = true
                }
            }
        }
    }

    companion object { const val TRACK_INTERVAL_MS = 10_000L }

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
