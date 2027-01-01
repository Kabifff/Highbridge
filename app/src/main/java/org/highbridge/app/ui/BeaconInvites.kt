// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.highbridge.core.protocol.EncryptedChannel
import org.highbridge.protocol.meshtastic.BeaconInvite
import org.highbridge.protocol.meshtastic.MeshtasticRadio

/**
 * Mesh beacons the Meshtastic radio heard: their message, and the mesh they invite you to. Joining adds the channel;
 * moving the radio to the beacon's region, preset and slot is a separate, confirmed step because the radio restarts
 * and stops hearing its old mesh. Shows nothing until a beacon arrives. Shared by the Android, Windows and Mac apps.
 */
@Composable
fun BeaconInvitesCard(mt: MeshtasticRadio, addChannel: suspend (EncryptedChannel) -> Result<*>, notify: (String, Boolean) -> Unit) {
    val settings by mt.settings.collectAsState()
    val connection by mt.connectionState.collectAsState()
    if (connection is org.highbridge.core.protocol.ConnectionState.Connected && settings.lora?.transparent_mode == true) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp)) {
                Text(tr("Transparent modem is on"), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                Text(tr("The radio is not providing mesh routing or encryption. Turn off Transparent modem in advanced LoRa settings before sending mesh messages."))
            }
        }
    }
    val beacons by mt.beacons.collectAsState()
    if (beacons.isEmpty()) return
    val scope = rememberCoroutineScope()
    var moving by remember { mutableStateOf<BeaconInvite?>(null) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(tr("Mesh beacons heard"), fontWeight = FontWeight.Bold)
            beacons.forEach { b ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(tr("From %s").format(b.fromName), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    if (b.message.isNotBlank()) Text("“${b.message}”", fontSize = 14.sp)
                    if (b.offersChannel || b.offersRadio) Text(tr("Invites you to: %s").format(inviteWords(b)), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val sameRadio = mt.matchesBeacon(b)
                    if (b.offersRadio && !sameRadio)
                        Text(tr("Your radio uses different settings, so it won't hear that mesh until it moves to them."), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        b.channel()?.let { c ->
                            Button(onClick = {
                                scope.launch { addChannel(c).fold({ notify(tr("Added the %s channel").format(c.name.ifBlank { tr("Primary") }), true) }, { notify(it.message ?: tr("Didn't work"), false) }) }
                            }) { Text(tr("Join the channel")) }
                        }
                        if (b.offersRadio && !sameRadio) OutlinedButton(onClick = { moving = b }) { Text(tr("Move the radio there")) }
                        TextButton(onClick = { mt.dismissBeacon(b.key) }) { Text(tr("Dismiss")) }
                    }
                }
            }
            Text(tr("Beacons are only suggestions. Your radio never changes its settings unless you ask."), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    moving?.let { b ->
        AlertDialog(onDismissRequest = { moving = null },
            title = { Text(tr("Move the radio to this mesh?")) },
            text = { Text(tr("The radio switches to %s and restarts. It stops hearing nodes on its current settings.").format(radioWords(b))) },
            confirmButton = { TextButton(onClick = {
                moving = null
                scope.launch { mt.applyBeaconRadio(b).fold({ notify(tr("Radio moved. It restarts now."), true) }, { notify(it.message ?: tr("Didn't work"), false) }) }
            }) { Text(tr("Move it")) } },
            dismissButton = { TextButton(onClick = { moving = null }) { Text(tr("Cancel")) } })
    }
}

private fun radioWords(b: BeaconInvite) = listOfNotNull(
    b.region?.let { BeaconInvite.regionLabel(it) }, b.preset?.let { BeaconInvite.presetLabel(it) }, b.frequencySlot?.let { tr("slot %d").format(it) },
).joinToString(" · ")

private fun inviteWords(b: BeaconInvite) = listOfNotNull(
    b.channelName?.let { tr("the %s channel").format(it.ifBlank { tr("Primary") }) }, radioWords(b).ifBlank { null },
).joinToString(", ")
