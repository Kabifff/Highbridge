// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.tile

import android.app.PendingIntent
import androidx.core.service.quicksettings.PendingIntentActivityWrapper
import androidx.core.service.quicksettings.TileServiceCompat
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import org.highbridge.app.HighbridgeApp
import org.highbridge.app.MainActivity
import org.highbridge.app.ui.tr
import org.highbridge.feature.bridge.BridgePrefs
import org.highbridge.feature.bridge.MeshBridgeService

/** A Quick Settings tile (swipe down from the top) that shows the mesh bridge and turns it on or off. */
class BridgeTileService : TileService() {
    override fun onStartListening() { super.onStartListening(); refresh() }

    override fun onClick() {
        super.onClick()
        val turnOn = !BridgePrefs.isEnabled(this)
        val started = runCatching { if (turnOn) MeshBridgeService.enableAndStart(this) else MeshBridgeService.disable(this) }.isSuccess
        // Android may not let a tile start the bridge while Highbridge isn't running: open it on the Bridge screen instead.
        if (!started) openBridgeScreen()
        refresh()
    }

    private fun openBridgeScreen() {
        val intent = Intent(this, MainActivity::class.java).putExtra("route", "bridge")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val launch = PendingIntentActivityWrapper(this, 9201, intent, PendingIntent.FLAG_UPDATE_CURRENT, false)
        TileServiceCompat.startActivityAndCollapse(this, launch)
    }

    private fun refresh() {
        val tile = qsTile ?: return
        val on = BridgePrefs.isEnabled(this)
        val radios = runCatching { HighbridgeApp.instance.radios.radios.value.size }.getOrDefault(0)
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = tr("Mesh bridge")
        val detail = when {
            on -> tr("On")
            radios == 0 -> tr("No radios connected")
            else -> tr("Off")
        }
        if (Build.VERSION.SDK_INT >= 29) tile.subtitle = detail
        tile.contentDescription = tr("Mesh bridge") + ": " + detail
        tile.updateTile()
    }
}
