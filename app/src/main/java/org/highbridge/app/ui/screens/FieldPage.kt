// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.highbridge.app.LocalNav
import org.highbridge.app.ui.HbCard
import org.highbridge.app.ui.HbHeader

@Composable
internal fun FieldPage(title: String, content: @Composable ColumnScope.() -> Unit) {
    val nav = LocalNav.current
    Column(Modifier.fillMaxSize()) {
        HbHeader(title, onBack = { nav.popBackStack() })
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
internal fun FieldCard(title: String, note: String, content: @Composable () -> Unit) {
    HbCard {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        content()
    }
}

@Composable
internal fun <T> FieldPicker(label: String, options: List<Pair<T, String>>, selected: T, pick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }) {
            Text(label + " · " + options.firstOrNull { it.first == selected }?.second.orEmpty() + " ▾")
        }
        DropdownMenu(open, { open = false }) {
            options.forEach { (key, name) ->
                DropdownMenuItem(text = { Text(name) }, onClick = { open = false; pick(key) })
            }
        }
    }
}

@Composable
internal fun ExportButton(label: String, name: String, type: String, enabled: Boolean, data: () -> String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(CreateDocument(type)) { uri ->
        val snapshot = pending
        pending = null
        if (uri != null && snapshot != null) scope.launch {
            status = runCatching {
                withContext(Dispatchers.IO) {
                    checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use { it.write(snapshot) }
                }
                "Export saved"
            }.getOrElse { "Could not save export" }
        } else if (uri != null) status = "Export interrupted. Please try again."
    }
    OutlinedButton(enabled = enabled && pending == null, onClick = {
        status = ""
        runCatching { pending = data(); picker.launch(name) }.onFailure {
            pending = null
            status = "Could not open the file picker"
        }
    }) { Text(label) }
    if (status.isNotEmpty()) Text(status)
}
