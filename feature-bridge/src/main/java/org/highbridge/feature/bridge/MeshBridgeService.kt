// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.feature.bridge

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.highbridge.core.protocol.MeshTransport
import org.highbridge.core.protocol.ProtocolType

object TransportRegistry {
    @Volatile var provider: (suspend () -> Map<ProtocolType, MeshTransport>)? = null
    @Volatile var hasConnectedRadios: () -> Boolean = { false }
    @Volatile var reconnect: (suspend () -> Unit)? = null
    @Volatile var licensed: () -> Set<ProtocolType> = { emptySet() }
    @Volatile var blocked: (ProtocolType, String) -> Boolean = { _, _ -> false }
}
object BridgeModeStore { @Volatile var mode: BridgeMode = BridgeMode.MESHTASTIC_MESHCORE }
object BridgePrefs {
    private const val FILE = "bridge"
    private fun sp(ctx: Context) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    fun isEnabled(ctx: Context) = sp(ctx).getBoolean("enabled", false)
    fun setEnabled(ctx: Context, on: Boolean) = sp(ctx).edit().putBoolean("enabled", on).apply()
    fun mode(ctx: Context): BridgeMode = runCatching {
        BridgeMode.valueOf(sp(ctx).getString("mode", null) ?: "")
    }.getOrNull() ?: BridgeModeStore.mode
    fun setMode(ctx: Context, m: BridgeMode) {
        BridgeModeStore.mode = m; sp(ctx).edit().putString("mode", m.name).apply()
    }
    fun rules(ctx: Context): List<BridgeRule> = BridgeRules.decode(sp(ctx).getString("rules", null)) ?: BridgeRules.defaults()
    fun setRules(ctx: Context, r: List<BridgeRule>) = sp(ctx).edit().putString("rules", BridgeRules.encode(r)).apply()
    fun relay(ctx: Context) = sp(ctx).getBoolean("relay", false)
    fun setRelay(ctx: Context, on: Boolean) = sp(ctx).edit().putBoolean("relay", on).apply()
}

class MeshBridgeService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    var engine: MeshBridgeEngine? = null
        private set
    @Volatile private var lastFailure: String? = null
    private var savedStats: BridgeStats? = null
    inner class LocalBinder : Binder() { fun getService() = this@MeshBridgeService }
    private val binder = LocalBinder()
    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Mesh bridge", NotificationManager.IMPORTANCE_LOW))
    }
    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        goForeground(statusText(if (BridgePrefs.isEnabled(this)) "Starting radio bridge…" else "Keeping your radios connected"))
        val bridgeOn = BridgePrefs.isEnabled(this)
        if (!bridgeOn && !TransportRegistry.hasConnectedRadios() && !needsLocation) {
            engine?.stop(); engine = null
            stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return START_NOT_STICKY
        }
        serviceScope.launch {
            var attempt = 0
            while (isActive) {
                try {
                    if (!TransportRegistry.hasConnectedRadios()) TransportRegistry.reconnect?.invoke()
                    val provider = TransportRegistry.provider
                    if (bridgeOn && provider != null) {
                        val radios = provider()
                        if (radios.isEmpty()) error("No connected radio transports available")
                        startBridge(radios)
                    } else {
                        engine?.stop(); engine = null; current = null
                        goForeground(statusText(if (provider == null) "Open the app to reconnect your radios" else "Connected to your radios"))
                    }
                    lastFailure = null
                    break
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Exception) {
                    attempt++
                    lastFailure = error.message ?: error.javaClass.simpleName
                    Log.e("MeshBridgeService", "Bridge initialization failed (attempt $attempt)", error)
                    goForeground(statusText("Bridge connection failed; retrying ($attempt)"))
                    // Bounded exponential backoff, capped at one minute. Never spin on a failed provider.
                    delay((5_000L * (1L shl (attempt - 1).coerceAtMost(4))).coerceAtMost(60_000L))
                }
            }
        }
        return START_STICKY
    }

    @Synchronized fun startBridge(transports: Map<ProtocolType, MeshTransport>) {
        val old = engine
        val mode = old?.mode?.value ?: BridgePrefs.mode(this)
        val rules = old?.rules?.value ?: BridgePrefs.rules(this)
        val relay = old?.relayDirect?.value ?: BridgePrefs.relay(this)
        val previous = old?.stats?.value ?: savedStats
        old?.stop()
        engine = MeshBridgeEngine(transports, serviceScope).also { e ->
            e.setBridgeMode(mode); e.updateRules(rules); e.setRelayDirect(relay)
            if (previous != null) e.restoreStats(previous)
            e.licensed = { TransportRegistry.licensed() }
            e.blocked = { p, id -> TransportRegistry.blocked(p, id) }
            e.start()
        }
        current = engine
        savedStats = null
        goForeground("Bridging ${transports.keys.joinToString(" ⇄ ") { it.shortTag }}")
        BridgePrefs.setEnabled(this, true)
    }
    @Synchronized fun stopBridge() {
        savedStats = null
        engine?.stop(); engine = null; current = null
        BridgePrefs.setEnabled(this, false)
        if (!TransportRegistry.hasConnectedRadios() && !needsLocation) {
            stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
        } else goForeground(statusText("Connected to your radios"))
    }

    private fun goForeground(text: String) {
        val open = packageManager.getLaunchIntentForPackage(packageName)?.apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (BridgePrefs.isEnabled(this@MeshBridgeService)) putExtra("route", "bridge")
        }?.let { android.app.PendingIntent.getActivity(this, NOTIF_ID, it,
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT) }
        val icon = resources.getIdentifier("ic_stat_highbridge", "drawable", packageName).takeIf { it != 0 }
            ?: android.R.drawable.stat_sys_data_bluetooth
        val notif: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(when {
                wardriving -> translate("Highbridge: wardriving (using location)")
                tracking -> translate("Highbridge: recording a track (using location)")
                lastFailure != null -> "Highbridge: bridge connection error"
                BridgePrefs.isEnabled(this) -> "Highbridge: bridge on"
                else -> "Highbridge"
            })
            .setContentText(text).setSmallIcon(icon).setContentIntent(open).setOngoing(true)
            .apply {
                fun action(label: String, what: String, code: Int) = addAction(0, label,
                    android.app.PendingIntent.getBroadcast(this@MeshBridgeService, code,
                        Intent(what).setClassName(packageName, "org.highbridge.app.radio.ServiceActionReceiver"),
                        android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT))
                if (TransportRegistry.hasConnectedRadios()) action("Check in", ACTION_CHECKIN, NOTIF_ID + 1)
                if (BridgePrefs.isEnabled(this@MeshBridgeService)) action("Turn bridge off", ACTION_BRIDGE_OFF, NOTIF_ID + 2)
                if (TransportRegistry.hasConnectedRadios()) action("Disconnect", ACTION_DISCONNECT, NOTIF_ID + 3)
                if (needsLocation) action(translate("Stop using location"), ACTION_STOP_LOCATION, NOTIF_ID + 4)
            }.build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val wantLocation = needsLocation && hasLocationPermission()
            val type = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or
                (if (wantLocation) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0)
            val result = runCatching { startForeground(NOTIF_ID, notif, type) }
            if (result.isFailure && wantLocation) {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
                locationRefused("Android didn't allow location in the background, so location recording stopped. Open Highbridge and start it again.")
            } else if (result.isFailure) throw result.exceptionOrNull()!!
            else if (needsLocation && !wantLocation) locationRefused("Location permission is off, so location recording stopped.")
        } else startForeground(NOTIF_ID, notif)
    }
    private fun hasLocationPermission() =
        checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED ||
        checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED
    private fun statusText(radio: String) = when {
        wardriving -> translate("Recording coverage with your location") + " · $radio"
        tracking -> translate("Recording a GPS track") + " · $radio"
        else -> radio
    }
    private fun locationRefused(why: String) {
        wardriving = false; tracking = false; onLocationRefused?.invoke(why)
    }
    override fun onDestroy() {
        savedStats = engine?.stats?.value
        engine?.stop(); current = null; serviceScope.cancel(); super.onDestroy()
    }
    companion object {
        @Volatile var translate: (String) -> String = { it }
        const val CHANNEL_ID = "highbridge_bridge"
        const val ACTION_CHECKIN = "org.highbridge.action.CHECKIN"
        const val ACTION_BRIDGE_OFF = "org.highbridge.action.BRIDGE_OFF"
        const val ACTION_DISCONNECT = "org.highbridge.action.DISCONNECT"
        @Volatile var current: MeshBridgeEngine? = null
            private set
        fun disable(ctx: Context) { BridgePrefs.setEnabled(ctx, false); current?.stop(); current = null; start(ctx) }
        const val NOTIF_ID = 4201
        fun enableAndStart(ctx: Context) { BridgePrefs.setEnabled(ctx, true); start(ctx) }
        fun start(ctx: Context) = ContextCompat.startForegroundService(ctx, Intent(ctx, MeshBridgeService::class.java))
        const val ACTION_STOP_LOCATION = "org.highbridge.action.STOP_LOCATION"
        @Volatile var wardriving = false
            private set
        @Volatile var tracking = false
            private set
        val needsLocation: Boolean get() = wardriving || tracking
        @Volatile var onLocationRefused: ((String) -> Unit)? = null
        fun setWardriving(ctx: Context, on: Boolean) { wardriving = on; start(ctx) }
        fun setTracking(ctx: Context, on: Boolean) { tracking = on; start(ctx) }
    }
}
class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED ->
                if (BridgePrefs.isEnabled(context)) MeshBridgeService.start(context)
        }
    }
}
