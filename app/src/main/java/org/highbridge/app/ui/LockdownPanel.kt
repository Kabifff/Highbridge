// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.highbridge.protocol.meshtastic.MeshtasticRadio

/** Plain-language rules for lockdown mode, shared by both apps and tested. */
object LockdownRules {
    /** Restarts the radio may unlock itself for, offered as choices. The firmware's own default isn't offered: we always send a count. */
    val BOOT_CHOICES = listOf(1, 3, 10, 50)
    const val DEFAULT_BOOTS = 3

    fun passphraseProblem(pass: String, again: String): String? {
        val n = pass.toByteArray(Charsets.UTF_8).size
        return when {
            n == 0 -> tr("Choose a passphrase")
            n > 32 -> tr("The passphrase must be 1 to 32 bytes")
            n < 8 -> tr("Use at least 8 characters")
            pass != again -> tr("The two passphrases don't match")
            else -> null
        }
    }

    fun stateText(l: MeshtasticRadio.Lockdown): String = when (l.state) {
        "UNLOCKED" -> tr("On, and unlocked for this connection")
        "LOCKED" -> tr("On, and locked. Enter the passphrase to use this radio.")
        "UNLOCK_FAILED" -> if (l.backoffSeconds > 0) tr("Wrong passphrase. Wait %d seconds before trying again.").format(l.backoffSeconds) else tr("Wrong passphrase")
        "NEEDS_PROVISION" -> tr("Waiting for a passphrase")
        else -> tr("Off")
    }
}

/**
 * Meshtastic lockdown mode, for firmware built with it: the radio encrypts its settings, channels and node list
 * behind a passphrase. Turning it on asks twice, because on some radios it also locks the debug port for good.
 */
@Composable
fun LockdownPanel(mt: MeshtasticRadio, notify: (text: String, ok: Boolean) -> Unit) {
    val l by mt.lockdown.collectAsState()
    val lock = l ?: return
    val scope = rememberCoroutineScope()
    var enabling by remember { mutableStateOf(false) }
    var disabling by remember { mutableStateOf(false) }
    var pass by remember { mutableStateOf("") }
    fun run(done: String, block: suspend () -> Result<Unit>) {
        scope.launch { block().fold({ notify(done, true) }, { notify(it.message ?: tr("Didn't work"), false) }) }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(LockdownRules.stateText(lock), fontWeight = FontWeight.Medium)
        when (lock.state) {
            "UNLOCKED" -> {
                val bits = buildList {
                    if (lock.bootsRemaining > 0) add(tr("Unlocks by itself for %d more restarts").format(lock.bootsRemaining))
                    if (lock.validUntilEpoch > 0) add(tr("until %s").format(java.time.Instant.ofEpochSecond(lock.validUntilEpoch)
                        .atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()))
                }
                if (bits.isNotEmpty()) Text(bits.joinToString(", "), style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { run(tr("The radio is locking and restarting")) { mt.lockdownLockNow() } }) { Text(tr("Lock now")) }
                    TextButton(onClick = { disabling = true }) { Text(tr("Turn off lockdown mode…")) }
                }
            }
            "LOCKED", "UNLOCK_FAILED" -> {
                OutlinedTextField(pass, { pass = it.take(64) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("Passphrase")) },
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                Button(enabled = pass.isNotEmpty() && lock.backoffSeconds == 0, onClick = {
                    val p = pass; pass = ""
                    run(tr("Passphrase sent")) { mt.lockdownUnlock(p, LockdownRules.DEFAULT_BOOTS) }
                }) { Text(tr("Unlock")) }
            }
            else -> {
                Text(tr("Encrypts this radio's settings, channels and node list with a passphrase, so someone who takes the radio can't read them."),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(onClick = { enabling = true }) { Text(tr("Turn on lockdown mode…")) }
            }
        }
    }
    if (enabling) EnableLockdownDialog(onDismiss = { enabling = false }) { p, boots ->
        enabling = false
        run(tr("Lockdown mode is turning on. The radio may restart.")) { mt.lockdownUnlock(p, boots) }
    }
    if (disabling) {
        var p by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { disabling = false },
            title = { Text(tr("Turn off lockdown mode?")) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("The radio decrypts its stored data and restarts normally. If its debug port was locked when lockdown was turned on, that stays locked."))
                OutlinedTextField(p, { p = it.take(64) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("Passphrase")) },
                    visualTransformation = PasswordVisualTransformation())
            } },
            confirmButton = { TextButton(enabled = p.isNotEmpty(), onClick = { val x = p; disabling = false; run(tr("Lockdown mode is turning off. The radio restarts.")) { mt.lockdownDisable(x) } }) { Text(tr("Turn off")) } },
            dismissButton = { TextButton(onClick = { disabling = false }) { Text(tr("Cancel")) } })
    }
}

@Composable
private fun EnableLockdownDialog(onDismiss: () -> Unit, onConfirm: (passphrase: String, boots: Int) -> Unit) {
    var pass by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var boots by remember { mutableStateOf(LockdownRules.DEFAULT_BOOTS) }
    var understood by remember { mutableStateOf(false) }
    var sure by remember { mutableStateOf(false) }
    val problem = LockdownRules.passphraseProblem(pass, again)
    if (sure) {
        AlertDialog(onDismissRequest = { sure = false },
            title = { Text(tr("Last check")) },
            text = { Text(tr("Turn on lockdown mode now? Write the passphrase down somewhere safe first. Without it, the only way back is erasing the radio.")) },
            confirmButton = { Button(onClick = { onConfirm(pass, boots) }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text(tr("Turn on lockdown")) } },
            dismissButton = { TextButton(onClick = { sure = false }) { Text(tr("Go back")) } })
        return
    }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(tr("Turn on lockdown mode?")) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(tr("This can't be fully undone."), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error)
            Text(tr("On some radios, turning lockdown on also locks the chip's debug port for good. Turning lockdown off later decrypts your data, but the port stays locked for the life of the radio."))
            Text(tr("If you forget the passphrase, the only way back is erasing the radio completely, which loses its settings, channels and keys."))
            OutlinedTextField(pass, { pass = it.take(64) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("Passphrase")) },
                visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
            OutlinedTextField(again, { again = it.take(64) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("Passphrase again")) },
                visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
            if (pass.isNotEmpty() && again.isNotEmpty()) problem?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            Text(tr("Unlock by itself after a restart"), fontWeight = FontWeight.Medium)
            Text(tr("More restarts are handier, but while the radio can unlock itself, someone who reads its memory chip can get at the data."),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                LockdownRules.BOOT_CHOICES.forEach { b ->
                    androidx.compose.material3.FilterChip(boots == b, { boots = b }, { Text(if (b == 1) tr("1 restart") else tr("%d restarts").format(b)) })
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(understood, { understood = it })
                Text(tr("I understand this can't be fully undone, and I've saved the passphrase."))
            }
        } },
        confirmButton = { TextButton(enabled = problem == null && understood, onClick = { sure = true }) { Text(tr("Continue")) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel")) } })
}
