// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package org.highbridge.app.ui.screens

import android.app.NotificationManager
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.highbridge.app.HighbridgeApp
import org.highbridge.app.LocalNav
import org.highbridge.app.data.NotifyKind
import org.highbridge.app.data.NotifySettings
import org.highbridge.app.pro.Rtttl
import org.highbridge.app.ui.HbCard
import org.highbridge.app.ui.HbDropdownMenu
import org.highbridge.app.ui.HbHeader
import org.highbridge.app.ui.SectionLabel
import org.highbridge.app.ui.tr
import org.highbridge.feature.bridge.MeshBridgeService

private fun Context.openChannelSettings(channelId: String) = runCatching {
    startActivity(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, packageName).putExtra(Settings.EXTRA_CHANNEL_ID, channelId)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

private fun Context.openAppNotificationSettings() = runCatching {
    startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

private fun hhmm(m: Int) = "%d:%02d".format(m / 60, m % 60)

private fun levelLabel(level: String, isChannel: Boolean) = when (level) {
    "NONE" -> "Off"
    "MENTIONS" -> if (isChannel) "Mentions only" else "Every message"
    else -> "Every message"
}

/** Everything about notifications in one place: each kind, defaults, quiet hours, privacy, and every chat. */
@Composable
fun NotificationsScreen() {
    val app = HighbridgeApp.instance
    val p = app.prefs
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val s by p.notifySettings.collectAsState()
    val levels by p.notifyLevels.collectAsState()
    val tunes by p.notifyTunes.collectAsState()
    val messageTune by p.messageTune.collectAsState()
    val convRows by app.db.dao().conversations().collectAsState(emptyList())
    val nodes by app.db.dao().nodes().collectAsState(emptyList())
    val radios by app.radios.radios.collectAsState()

    // Re-check Android's own switches when coming back from its settings.
    var resumed by remember { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) resumed++ }
        owner.lifecycle.addObserver(o)
        onDispose { owner.lifecycle.removeObserver(o) }
    }
    val nm = remember { ctx.getSystemService(NotificationManager::class.java) }
    val appOn = remember(resumed) { NotificationManagerCompat.from(ctx).areNotificationsEnabled() }
    val blocked = remember(resumed) {
        NotifyKind.entries.filter { nm.getNotificationChannel(it.channelId)?.importance == NotificationManager.IMPORTANCE_NONE }.toSet()
    }

    // Every chat that has messages, plus every channel on a connected radio.
    val nodeNames = remember(nodes) { nodes.associate { it.key to it.longName } }
    val channelNames = remember(radios) {
        radios.values.flatMap { it.channels.value.toList() }.associate { "${it.protocol.name}:ch:${it.index}" to it.name }
    }
    val chats = remember(convRows, channelNames) {
        (channelNames.keys + convRows.map { it.conversation }).distinct()
            .sortedWith(compareBy({ !NotifySettings.isChannel(it) }, { conversationTitle(it, nodeNames, channelNames).lowercase() }))
    }

    LazyColumn {
        item { HbHeader(tr("Notifications"), tr("Choose what alerts you, and how"), onBack = { nav.popBackStack() }) }

        if (!appOn) item {
            HbCard(Modifier.padding(16.dp, 8.dp)) {
                Text(tr("Notifications are turned off for Highbridge in Android's settings, so none of these will show."), fontWeight = FontWeight.Bold)
                Button(onClick = { ctx.openAppNotificationSettings() }, Modifier.padding(top = 8.dp)) { Text(tr("Turn them on")) }
            }
        }

        item { SectionLabel(tr("What notifies you")) }
        item {
            Text(tr("Turn each kind on or off here. “Sound & vibration” opens Android's settings for that kind, where you can pick its sound, vibration, pop-up and whether it can override Do Not Disturb."),
                Modifier.padding(horizontal = 16.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(NotifyKind.entries) { k ->
            HbCard(Modifier.padding(16.dp, 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(tr(k.label), fontWeight = FontWeight.Bold)
                        Text(tr(k.about), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (k in blocked) Text(tr("Blocked in Android's settings"), fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
                    }
                    Switch(s.on(k), { p.setNotifySettings(s.with(k, it)) })
                }
                if (k == NotifyKind.SOS && !s.on(k))
                    Text(tr("You won't be alerted when someone on the mesh sends SOS."), fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
                if (k == NotifyKind.MENTION)
                    Text(tr("Mentions still notify you when channel messages are off."), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row {
                    TextButton(onClick = { ctx.openChannelSettings(k.channelId) }) { Text(tr("Sound & vibration")) }
                    TextButton(onClick = { app.radios.testNotification(k) }) { Text(tr("Test")) }
                }
            }
        }

        item { SectionLabel(tr("Defaults for chats")) }
        item {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(tr("Channels you haven't set yourself"), fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("ALL" to "Every message", "MENTIONS" to "Mentions only", "NONE" to "Off").forEach { (v, l) ->
                        FilterChip(s.defaultChannel == v, { p.setNotifySettings(s.copy(defaultChannel = v)) }, { Text(tr(l)) })
                    }
                }
                Text(tr("Direct messages you haven't set yourself"), fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("ALL" to "Every message", "NONE" to "Off").forEach { (v, l) ->
                        FilterChip(s.defaultDm == v, { p.setNotifySettings(s.copy(defaultDm = v)) }, { Text(tr(l)) })
                    }
                }
                Text(tr("SOS messages always alert you unless SOS notifications are off."), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        item { SectionLabel(tr("Message sound")) }
        item {
            Column(Modifier.padding(horizontal = 16.dp)) {
                Text(if (messageTune.isBlank()) tr("Android's notification sound") else tr("Ringtone") + ": " + tuneName(messageTune))
                Row {
                    TextButton(onClick = { nav.navigate("ringtones") }) { Text(tr("Choose a ringtone")) }
                    if (messageTune.isNotBlank()) TextButton(onClick = { p.setMessageTune("") }) { Text(tr("Use Android's sound")) }
                }
            }
        }

        item { SectionLabel(tr("Quiet hours")) }
        item {
            HbCard(Modifier.padding(16.dp, 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(tr("Quiet hours"), fontWeight = FontWeight.Bold)
                        Text(tr("Notifications still arrive, without sound or vibration."), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(s.quietOn, { p.setNotifySettings(s.copy(quietOn = it)) })
                }
                if (s.quietOn) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(tr("From"))
                        OutlinedButton(onClick = {
                            TimePickerDialog(ctx, { _, h, m -> p.setNotifySettings(p.notifySettings.value.copy(quietFrom = h * 60 + m)) },
                                s.quietFrom / 60, s.quietFrom % 60, android.text.format.DateFormat.is24HourFormat(ctx)).show()
                        }) { Text(hhmm(s.quietFrom)) }
                        Text(tr("to"))
                        OutlinedButton(onClick = {
                            TimePickerDialog(ctx, { _, h, m -> p.setNotifySettings(p.notifySettings.value.copy(quietTo = h * 60 + m)) },
                                s.quietTo / 60, s.quietTo % 60, android.text.format.DateFormat.is24HourFormat(ctx)).show()
                        }) { Text(hhmm(s.quietTo)) }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(tr("Let SOS through with sound"), Modifier.weight(1f))
                        Switch(s.quietLetSos, { p.setNotifySettings(s.copy(quietLetSos = it)) })
                    }
                }
            }
        }

        item { SectionLabel(tr("Privacy")) }
        item {
            HbCard(Modifier.padding(16.dp, 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(tr("Hide message text on the lock screen"), fontWeight = FontWeight.Bold)
                        Text(tr("A locked phone shows only that a message came in."), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(s.hideOnLockScreen, { p.setNotifySettings(s.copy(hideOnLockScreen = it)) })
                }
            }
        }

        item { SectionLabel(tr("Each chat")) }
        item {
            Text(tr("Set notifications and a sound for any channel or direct message. You can also change a chat's notifications from the bell in that chat."),
                Modifier.padding(horizontal = 16.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (chats.isEmpty()) item {
            Text(tr("Chats appear here once you connect a radio or get a message."), Modifier.padding(16.dp), fontSize = 13.sp)
        }
        items(chats, key = { it }) { conv ->
            // Read these so the row updates when a choice changes.
            levels; tunes
            ChatNotifyRow(conv, conversationTitle(conv, nodeNames, channelNames), s)
        }

        item { SectionLabel(tr("Background")) }
        item {
            Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
                Text(tr("While a radio is connected, Android requires a small “Mesh bridge” notification so Highbridge can keep running. You can make it silent or minimized in Android's settings."),
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { ctx.openChannelSettings(MeshBridgeService.CHANNEL_ID) }) { Text(tr("Mesh bridge notification")) }
                TextButton(onClick = { ctx.openAppNotificationSettings() }) { Text(tr("All of Highbridge's notification settings in Android")) }
            }
        }
    }
}

private val SmallButton = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 4.dp)

private fun networkOf(conv: String) = when (conv.substringBefore(':')) {
    "MESHTASTIC" -> "Meshtastic"; "MESHCORE" -> "MeshCore"; "RETICULUM" -> "Reticulum"; "APRS" -> "APRS"
    else -> conv.substringBefore(':').lowercase().replaceFirstChar { it.uppercase() }
}

private fun tuneName(rtttl: String) = Rtttl.LIBRARY.firstOrNull { it.second == rtttl }?.first ?: "Custom"

@Composable
private fun ChatNotifyRow(conv: String, title: String, s: NotifySettings) {
    val p = HighbridgeApp.instance.prefs
    val isCh = NotifySettings.isChannel(conv)
    val explicit = p.notifyLevelSet(conv)
    val level = p.notifyLevel(conv)
    val tune = p.notifyTune(conv)
    var levelMenu by remember { mutableStateOf(false) }
    var soundMenu by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(title, Modifier.weight(1f, fill = false), fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("  " + networkOf(conv) + " · " + tr(if (isCh) "channel" else "direct"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box {
                OutlinedButton(onClick = { levelMenu = true }, contentPadding = SmallButton) {
                    Text(tr(levelLabel(level, isCh)) + if (explicit == null) " · " + tr("default") else "", fontSize = 13.sp)
                }
                HbDropdownMenu(levelMenu, { levelMenu = false }) {
                    (listOf("ALL" to "Every message") + (if (isCh) listOf("MENTIONS" to "Mentions only") else emptyList()) +
                        listOf("NONE" to "Off", "DEFAULT" to "Use my default")).forEach { (k, l) ->
                        val chosen = if (k == "DEFAULT") explicit == null else explicit == k
                        DropdownMenuItem({ Text((if (chosen) "✓ " else "") + tr(l)) }, { p.setNotifyLevel(conv, k); levelMenu = false })
                    }
                }
            }
            Box {
                OutlinedButton(onClick = { soundMenu = true }, contentPadding = SmallButton) {
                    Text("♪ " + when (tune) { null -> tr("Message sound"); NotifySettings.SILENT -> tr("Silent"); else -> tuneName(tune) }, fontSize = 13.sp)
                }
                HbDropdownMenu(soundMenu, { soundMenu = false }) {
                    DropdownMenuItem({ Text((if (tune == null) "✓ " else "") + tr("Message sound")) }, { p.setNotifyTune(conv, ""); soundMenu = false })
                    DropdownMenuItem({ Text((if (tune == NotifySettings.SILENT) "✓ " else "") + tr("Silent")) }, { p.setNotifyTune(conv, NotifySettings.SILENT); soundMenu = false })
                    HorizontalDivider()
                    Rtttl.LIBRARY.forEach { (name, rtttl) ->
                        DropdownMenuItem({ Text((if (tune == rtttl) "✓ " else "") + name) }, { p.setNotifyTune(conv, rtttl); soundMenu = false })
                    }
                }
            }
        }
        if (!s.on(if (isCh) NotifyKind.CHANNEL else NotifyKind.DM) && level != "NONE")
            Text(tr(if (isCh) "Channel messages are off above" else "Direct messages are off above"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
