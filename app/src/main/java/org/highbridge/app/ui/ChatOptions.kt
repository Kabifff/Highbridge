// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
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
import org.highbridge.protocol.meshcore.MeshCoreRadio
import org.json.JSONObject

/**
 * How chats behave, the same on Android and Windows. Delivery options go to the MeshCore radio ([applyTo]); the rest
 * change how conversations open and what a message shows.
 */
data class ChatOptions(
    /** Try a direct message again when no receipt comes back (MeshCore: 5 tries on a path, 3 flooding). */
    val autoRetry: Boolean = true,
    /** On the last try, forget the saved path so the message floods and finds a new route. */
    val resetPathOnLastTry: Boolean = true,
    /** Stamp messages and commands with the radio's clock rather than this device's. */
    val radioClock: Boolean = false,
    /** Under each received message: how many repeaters it passed through. */
    val showHops: Boolean = false,
    /** Under each received MeshCore message: the path hash size its sender used. */
    val showPathSize: Boolean = false,
    /** Show each node's key in the node list. */
    val showKeys: Boolean = false,
    /** Keep the screen awake while a conversation is open (phones). */
    val keepScreenOn: Boolean = false,
    /** Put the cursor in the message box when a conversation opens. */
    val focusComposer: Boolean = false,
    /** Open a conversation at the first message you haven't read, instead of the newest. */
    val firstUnread: Boolean = false,
    /** Keep what you typed in a conversation when you leave it. */
    val drafts: Boolean = true,
    /** Delete channel messages older than this many days; 0 keeps them. Direct messages and pinned chats stay. */
    val channelRetentionDays: Int = 0,
    /** MeshCore: how many times a direct message is sent on a known path, and when it floods (each 1–10). */
    val directAttempts: Int = 5,
    val floodAttempts: Int = 3,
    /** Under each message: its full date and time instead of a short time. */
    val fullTimestamps: Boolean = false,
) {
    fun applyTo(mc: MeshCoreRadio) {
        mc.autoRetry = autoRetry; mc.resetPathOnLastTry = resetPathOnLastTry; mc.useRadioClock = radioClock
        mc.directAttempts = directAttempts.coerceIn(1, 10); mc.floodAttempts = floodAttempts.coerceIn(1, 10)
    }

    fun toJson(): String = JSONObject().put("retry", autoRetry).put("resetPath", resetPathOnLastTry).put("radioClock", radioClock)
        .put("hops", showHops).put("pathSize", showPathSize).put("keys", showKeys).put("awake", keepScreenOn)
        .put("focus", focusComposer).put("firstUnread", firstUnread).put("drafts", drafts)
        .put("retentionDays", channelRetentionDays).put("directTries", directAttempts).put("floodTries", floodAttempts)
        .put("fullTime", fullTimestamps).toString()

    /** "2 hops · 2-byte path" style text for a received message, or null when the options hide both. */
    /** [relay] is the repeater's display name, already looked up. */
    fun routeNote(hops: Int?, pathBytes: Int?, relay: String? = null): String? = listOfNotNull(
        hops?.takeIf { showHops }?.let { if (it == 0) tr("direct") else if (it == 1) tr("1 hop") else tr("%d hops").format(it) },
        relay?.takeIf { showHops && hops != 0 }?.let { tr("via %s").format(it) },
        pathBytes?.takeIf { showPathSize && hops != null }?.let { tr("%d-byte path").format(it) },
    ).joinToString(" · ").ifEmpty { null }

    companion object {
        fun fromJson(s: String?): ChatOptions = runCatching {
            if (s.isNullOrBlank()) return ChatOptions()
            val o = JSONObject(s); val d = ChatOptions()
            ChatOptions(o.optBoolean("retry", d.autoRetry), o.optBoolean("resetPath", d.resetPathOnLastTry), o.optBoolean("radioClock", d.radioClock),
                o.optBoolean("hops", d.showHops), o.optBoolean("pathSize", d.showPathSize), o.optBoolean("keys", d.showKeys),
                o.optBoolean("awake", d.keepScreenOn), o.optBoolean("focus", d.focusComposer), o.optBoolean("firstUnread", d.firstUnread),
                o.optBoolean("drafts", d.drafts), o.optInt("retentionDays", d.channelRetentionDays).coerceAtLeast(0),
                o.optInt("directTries", d.directAttempts).coerceIn(1, 10), o.optInt("floodTries", d.floodAttempts).coerceIn(1, 10),
                o.optBoolean("fullTime", d.fullTimestamps))
        }.getOrDefault(ChatOptions())
    }
}

/** The chat options as two groups of switches: what you see in conversations, and how MeshCore messages are delivered. */
@Composable
fun ChatOptionsPanel(o: ChatOptions, onChange: (ChatOptions) -> Unit, phone: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(tr("In a conversation"), fontWeight = FontWeight.SemiBold)
        OptionSwitch(tr("Keep unsent text"), tr("What you typed is still there when you come back to a conversation."), o.drafts) { onChange(o.copy(drafts = it)) }
        OptionSwitch(tr("Start at the first unread message"), tr("Otherwise a conversation opens at the newest message."), o.firstUnread) { onChange(o.copy(firstUnread = it)) }
        OptionSwitch(tr("Cursor in the message box"), tr("Ready to type as soon as a conversation opens."), o.focusComposer) { onChange(o.copy(focusComposer = it)) }
        if (phone) OptionSwitch(tr("Keep the screen on"), tr("While a conversation is open."), o.keepScreenOn) { onChange(o.copy(keepScreenOn = it)) }
        OptionSwitch(tr("Show hops"), tr("How many repeaters each received message passed through."), o.showHops) { onChange(o.copy(showHops = it)) }
        OptionSwitch(tr("Show path hash size"), tr("The bytes per hop a MeshCore sender used: 1, 2 or 3."), o.showPathSize) { onChange(o.copy(showPathSize = it)) }
        OptionSwitch(tr("Show keys in the node list"), tr("Each node's key (its ID), under its name."), o.showKeys) { onChange(o.copy(showKeys = it)) }
        OptionSwitch(tr("Full date and time on messages"), tr("Instead of just the time, or how long ago."), o.fullTimestamps) { onChange(o.copy(fullTimestamps = it)) }
        RetentionPicker(o.channelRetentionDays) { onChange(o.copy(channelRetentionDays = it)) }
        Text(tr("MeshCore delivery"), fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
        OptionSwitch(tr("Try again when there's no receipt"), tr("Up to %1\$d tries on a known path, or %2\$d when the message floods.").format(o.directAttempts, o.floodAttempts), o.autoRetry) { onChange(o.copy(autoRetry = it)) }
        if (o.autoRetry) {
            CountPicker(tr("Tries on a known path"), o.directAttempts) { onChange(o.copy(directAttempts = it)) }
            CountPicker(tr("Tries when flooding"), o.floodAttempts) { onChange(o.copy(floodAttempts = it)) }
        }
        if (o.autoRetry) OptionSwitch(tr("Flood the last try"), tr("Forgets the saved path before the last try, so the message can find a new route."), o.resetPathOnLastTry) { onChange(o.copy(resetPathOnLastTry = it)) }
        OptionSwitch(tr("Use the radio's clock"), tr("Stamps messages and repeater commands with the radio's time instead of this device's. For a device whose clock is wrong."), o.radioClock) { onChange(o.copy(radioClock = it)) }
    }
}

/** How long channel messages are kept, from [ChannelRetention.CHOICES]. */
@Composable
private fun RetentionPicker(days: Int, onChange: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(tr("Keep channel messages"))
            Text(tr("Older channel messages are deleted from this device. Direct messages and pinned chats are kept."),
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Box {
            TextButton(onClick = { open = true }) { Text(ChannelRetention.label(days)) }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                ChannelRetention.CHOICES.forEach { d ->
                    DropdownMenuItem(text = { Text(ChannelRetention.label(d)) }, onClick = { open = false; onChange(d) })
                }
            }
        }
    }
}

/** A number of tries, 1 to 10. */
@Composable
private fun CountPicker(label: String, value: Int, onChange: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Box {
            TextButton(onClick = { open = true }) { Text("$value") }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                (1..10).forEach { n -> DropdownMenuItem(text = { Text("$n") }, onClick = { open = false; onChange(n) }) }
            }
        }
    }
}

@Composable
private fun OptionSwitch(label: String, help: String?, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label)
            help?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Switch(value, onChange)
    }
}
