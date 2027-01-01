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
        }
        Text("After the radio restarts, reconnect and verify the firmware version and region.",
            style = MaterialTheme.typography.bodySmall)
    }
}
