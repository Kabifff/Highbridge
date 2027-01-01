// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.highbridge.app.update.AppUpdater
import org.highbridge.app.update.UpdateState

/**
 * "Check for updates" with the owner's choices: a check at startup, automatic checks and how often, which networks may be used,
 * install without asking (remembered consent), and cleaning up afterwards. Shared by both apps.
 */
@Composable
fun UpdatePanel(
    currentVersion: String,
    state: UpdateState,
    settings: AppUpdater.Settings,
    onSettings: (AppUpdater.Settings) -> Unit,
    onCheck: () -> Unit,
    onInstall: (remember: Boolean) -> Unit,
    onSkip: (String) -> Unit,
    anyNetworkLabel: String,
    installNote: String,
    manualInstall: Boolean = false,
    /** For [manualInstall]: opens the downloaded, verified installer again (the Mac's disk image). */
    onOpenDownloaded: (() -> Unit)? = null,
) {
    var confirm by remember { mutableStateOf<AppUpdater.Release?>(null) }
    var rememberChoice by remember { mutableStateOf(settings.installWithoutAsking) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(tr("This version") + ": $currentVersion")
        when (state) {
            is UpdateState.NotHere -> { Text(tr(state.message), fontSize = 13.sp); return@Column }
            UpdateState.Checking -> Text(tr("Checking GitHub…"))
            is UpdateState.UpToDate -> Text(tr("You have the newest version."), color = MaterialTheme.colorScheme.primary)
            is UpdateState.Available -> Text(tr("Version") + " ${state.release.version} " + tr("is available."), fontWeight = FontWeight.SemiBold)
            is UpdateState.Downloading -> { Text(tr("Downloading version") + " ${state.release.version}…"); LinearProgressIndicator(progress = { state.progress }, Modifier.fillMaxWidth()) }
            is UpdateState.Ready -> Text(tr("Version") + " ${state.release.version} " + tr("is downloaded and its checksum matches."), fontWeight = FontWeight.SemiBold)
            is UpdateState.Installing -> Text(tr("Installing version") + " ${state.release.version}…")
            is UpdateState.Failed -> Text(tr(state.message), color = MaterialTheme.colorScheme.error)
            UpdateState.Idle -> {}
        }
        WrapRow {
            OutlinedButton(onClick = onCheck, enabled = state !is UpdateState.Checking && state !is UpdateState.Downloading && state !is UpdateState.Installing) { Text(tr("Check for updates")) }
            val rel = (state as? UpdateState.Available)?.release ?: (state as? UpdateState.Ready)?.release
            if (rel != null && manualInstall && state is UpdateState.Ready && onOpenDownloaded != null) {
                // Already downloaded and checked: open it again rather than downloading it twice.
                Button(onClick = onOpenDownloaded) { Text(tr("Open disk image")) }
                TextButton(onClick = { onSkip(rel.version) }) { Text(tr("Skip this version")) }
            } else if (rel != null) {
                Button(onClick = { if (!manualInstall && settings.installWithoutAsking) onInstall(true) else confirm = rel }) { Text(tr(if (manualInstall) "Download" else "Download and install")) }
                TextButton(onClick = { onSkip(rel.version) }) { Text(tr("Skip this version")) }
            }
        }
        Text(tr("Updates come from Highbridge's GitHub releases page. Each download is checked against the SHA-256 checksum published with the release before it's installed."),
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

        Check(tr("Check for updates when Highbridge starts"), settings.onStart) { onSettings(settings.copy(onStart = it)) }
        Check(tr("Check for updates automatically"), settings.auto) { onSettings(settings.copy(auto = it)) }
        if (settings.auto) {
            Text(tr("Check every"), fontSize = 13.sp)
            WrapRow {
                AppUpdater.INTERVALS.forEach { h -> FilterChip(settings.intervalHours == h, { onSettings(settings.copy(intervalHours = h)) }, label = { Text(tr(AppUpdater.intervalLabel(h))) }) }
            }
        }
        if (!manualInstall) {
            Check(anyNetworkLabel, settings.anyNetwork) { onSettings(settings.copy(anyNetwork = it)) }
            Check(tr("Download and install updates without asking me each time"), settings.installWithoutAsking) { onSettings(settings.copy(installWithoutAsking = it)) }
            Check(tr("Delete the downloaded installer and the old version's leftovers after updating"), settings.cleanUp) { onSettings(settings.copy(cleanUp = it)) }
        }
        Text(installNote, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    confirm?.let { rel ->
        AlertDialog(onDismissRequest = { confirm = null },
            title = { Text(tr(if (manualInstall) "Download" else "Install version") + " ${rel.version}?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(rel.notes.lineSequence().filter { it.isNotBlank() }.take(12).joinToString("\n").ifBlank { tr("See the release notes on GitHub.") }, fontSize = 13.sp)
                    if (!manualInstall) Check(tr("Remember my choice: install future updates without asking"), rememberChoice) { rememberChoice = it }
                    Text(installNote, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = { TextButton(onClick = { confirm = null; onInstall(!manualInstall && rememberChoice) }) { Text(tr(if (manualInstall) "Download" else "Install")) } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(tr("Not now")) } })
    }
}

@Composable
private fun Check(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Checkbox(value, onChange)
        Text(label, fontSize = 13.sp, modifier = Modifier.weight(1f))
    }
}
