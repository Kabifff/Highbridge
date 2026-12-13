// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.radio

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Finds Meshtastic radios on the phone's Wi-Fi: radios with Wi-Fi on (and meshtasticd) announce themselves as
 * `_meshtastic._tcp`, with their short name and node ID. Uses Android's own service finder, which handles the
 * multicast details and needs no extra permission.
 */
object WifiRadioFinder {
    data class Found(val name: String, val host: String, val port: Int, val shortName: String?, val nodeId: String?)

    private const val TYPE = "_meshtastic._tcp."

    suspend fun find(ctx: Context, lookMs: Long = 3500): List<Found> {
        val nsd = ctx.getSystemService(NsdManager::class.java) ?: return emptyList()
        val seen = java.util.Collections.synchronizedList(mutableListOf<NsdServiceInfo>())
        val listener = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(info: NsdServiceInfo) { if (seen.none { it.serviceName == info.serviceName }) seen += info }
            override fun onServiceLost(info: NsdServiceInfo) {}
            override fun onDiscoveryStarted(type: String) {}
            override fun onDiscoveryStopped(type: String) {}
            override fun onStartDiscoveryFailed(type: String, code: Int) {}
            override fun onStopDiscoveryFailed(type: String, code: Int) {}
        }
        runCatching { nsd.discoverServices(TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }.onFailure { return emptyList() }
        delay(lookMs)
        runCatching { nsd.stopServiceDiscovery(listener) }
        // Android resolves one service at a time.
        return seen.toList().mapNotNull { s -> withTimeoutOrNull(3000) { resolve(nsd, s) } }.distinctBy { it.host to it.port }
    }

    @Suppress("DEPRECATION")   // resolveService is the call that works back to Android 8
    private suspend fun resolve(nsd: NsdManager, s: NsdServiceInfo): Found? = suspendCancellableCoroutine { cont ->
        nsd.resolveService(s, object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, code: Int) { if (cont.isActive) cont.resume(null) }
            override fun onServiceResolved(info: NsdServiceInfo) {
                val host = info.host?.hostAddress
                val txt = runCatching { info.attributes.mapValues { (_, v) -> v?.decodeToString() } }.getOrDefault(emptyMap())
                if (cont.isActive) cont.resume(host?.let { Found(info.serviceName, it, info.port.takeIf { p -> p > 0 } ?: 4403, txt["shortname"]?.ifBlank { null }, txt["id"]?.ifBlank { null }) })
            }
        })
    }
}
