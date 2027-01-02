// SPDX-License-Identifier: GPL-3.0-or-later
package org.highbridge.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import java.io.File

/** User confirmations only. Never infer a successful flash from bytes transferred. */
@Composable
fun InstallChecklist(source: File?, image: String?, busy: String?, progress: Float) {
    var checked by remember(source, image) { mutableStateOf(emptySet<Int>()) }
    var help by remember(source, image) { mutableStateOf(false) }
    val steps = listOf(
        "Match the board model and hardware revision to the file.",
        "Back up the radio configuration and keys.",
        "Check power and keep the connection stable."
    )
    Column(Modifier.fillMaxWidth()) {
        if (busy == null) {
            Text("Before installing · ${checked.size} of ${steps.size} checked", style = MaterialTheme.typography.titleMedium)
            steps.forEachIndexed { i, label ->
                Row(Modifier.fillMaxWidth().toggleable(i in checked, role = Role.Checkbox) {
                    checked = if (it) checked + i else checked - i
                }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(i in checked, onCheckedChange = null)
                    Text(label, style = MaterialTheme.typography.bodyMedium)
                }
            }
        } else {
            val percent = if (progress in 0.001f..1f) " · ${(progress * 100).toInt()}%" else ""
            Text(busy + percent, style = MaterialTheme.typography.titleMedium)
            if (progress in 0.001f..1f) {
                val animated by androidx.compose.animation.core.animateFloatAsState(progress, label = "Transfer progress")
                androidx.compose.material3.LinearProgressIndicator(progress = { animated }, modifier = Modifier.fillMaxWidth())
            } else androidx.compose.material3.LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        if (busy == null) {
            androidx.compose.material3.TextButton(onClick = { help = !help }) {
                Text(if (help) "Hide troubleshooting" else "Radio won’t enter update mode?")
            }
            if (help) {
                val guide = when {
                    image?.endsWith(".uf2", true) == true -> listOf(
                        "Connect with a USB data cable. Close any program using the serial port.",
                        "On boards with a double-reset bootloader, press Reset twice quickly and wait for the removable drive.",
                        "Check the board ID in INFO_UF2.TXT against the selected file. Stop if they differ.")
                    image?.endsWith(".zip", true) == true -> listOf(
                        "Confirm that this is the Bluetooth update package for your exact board.",
                        "Close other Bluetooth clients. On nRF52, disconnect USB if it starts in drive mode instead of Bluetooth DFU.",
                        "Use the board’s documented DFU procedure, then scan again for the update device.")
                    else -> listOf(
                        "Close serial monitors and check the selected USB port and data cable.",
                        "On ESP32 boards with BOOT or PRG, hold that button while connecting USB, then release it.",
                        "Refresh the port list. Check the chip and flash layout before retrying. A factory image may erase settings.")
                }
                guide.forEachIndexed { i, text -> Text("${i + 1}. $text", style = MaterialTheme.typography.bodyMedium) }
            }
        }
        Text("After the radio restarts, reconnect and verify the firmware version and region.",
            style = MaterialTheme.typography.bodySmall)
    }
}
