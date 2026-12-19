// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.radio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.highbridge.app.HighbridgeApp
import org.highbridge.app.ui.tr
import org.highbridge.feature.bridge.MeshBridgeService

/** The buttons on the ongoing "Highbridge" notification: Check in, Turn bridge off and Disconnect. */
class ServiceActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = HighbridgeApp.instance
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val message = when (intent.action) {
                    MeshBridgeService.ACTION_CHECKIN -> app.radios.broadcastStatus(false).let { sent ->
                        if (sent.isEmpty()) tr("Nothing sent") else tr("Check-in sent on") + " " + sent.joinToString()
                    }
                    MeshBridgeService.ACTION_BRIDGE_OFF -> { MeshBridgeService.disable(context); tr("Bridge is off") }
                    MeshBridgeService.ACTION_DISCONNECT -> { app.radios.disconnectAll(); tr("Disconnected") }
                    MeshBridgeService.ACTION_STOP_LOCATION -> {
                        if (app.radios.wardriver.state.value.running) app.radios.wardriver.stop()
                        app.radios.stopTrack()
                        MeshBridgeService.setWardriving(context, false)
                        tr("Stopped using location")
                    }
                    else -> null
                }
                message?.let { m -> Handler(Looper.getMainLooper()).post { Toast.makeText(context.applicationContext, m, Toast.LENGTH_SHORT).show() } }
            } finally { pending.finish() }
        }
    }
}
