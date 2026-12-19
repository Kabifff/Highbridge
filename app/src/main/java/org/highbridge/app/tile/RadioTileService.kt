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

/**
 * A Quick Settings tile that connects the radios you used last, or disconnects them. With no radio remembered yet,
 * or without Bluetooth permission, it opens Highbridge on the Connect screen instead.
 */
class RadioTileService : TileService() {
    override fun onStartListening() { super.onStartListening(); refresh() }

    override fun onClick() {
        super.onClick()
        val radios = runCatching { HighbridgeApp.instance.radios }.getOrNull() ?: return openConnectScreen()
        if (radios.radios.value.isEmpty() && (!radios.hasRememberedRadios() || !bluetoothAllowed())) return openConnectScreen()
        qsTile?.let { it.state = Tile.STATE_UNAVAILABLE; if (Build.VERSION.SDK_INT >= 29) it.subtitle = tr(if (radios.radios.value.isEmpty()) "Connecting…" else "Disconnecting…"); it.updateTile() }
        radios.toggleFromTile { android.os.Handler(mainLooper).post { refresh() } }
    }

    private fun bluetoothAllowed(): Boolean = Build.VERSION.SDK_INT < 31 ||
        checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) == android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun openConnectScreen() {
        val intent = Intent(this, MainActivity::class.java).putExtra("route", "connect")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val launch = PendingIntentActivityWrapper(this, 9202, intent, PendingIntent.FLAG_UPDATE_CURRENT, false)
        TileServiceCompat.startActivityAndCollapse(this, launch)
    }

    private fun refresh() {
        val tile = qsTile ?: return
        val connected = runCatching { HighbridgeApp.instance.radios.radios.value.keys.map { it.shortTag } }.getOrDefault(emptyList())
        tile.state = if (connected.isNotEmpty()) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = tr("Mesh radio")
        val detail = if (connected.isEmpty()) tr("Not connected") else connected.joinToString(" · ")
        if (Build.VERSION.SDK_INT >= 29) tile.subtitle = detail
        tile.contentDescription = tr("Mesh radio") + ": " + detail
        tile.updateTile()
    }
}
