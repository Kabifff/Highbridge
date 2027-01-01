// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.web.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import org.highbridge.app.ui.theme.LocalHbDark
import org.highbridge.web.resources.Res
import org.highbridge.web.resources.west_seventh
import org.jetbrains.compose.resources.imageResource
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Badge
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.highbridge.app.ui.ChatRemoval
import org.highbridge.app.ui.theme.protocolColor
import org.highbridge.web.Browser
import org.highbridge.web.ChatMsg
import org.highbridge.web.ChatSummary
import org.highbridge.web.WebHub

@Composable
fun ChatsScreen(hub: WebHub, open: String?, onOpen: (String?) -> Unit, wide: Boolean) {
    val messages by hub.store.messages.collectAsState()
    val settings by hub.store.settings.collectAsState()
    val channels by hub.channels.collectAsState()
    val nodes by hub.nodes.collectAsState()
    val list = remember(messages, settings, channels, nodes) { hub.chatList(messages, settings, channels) }

    if (wide) {
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.width(340.dp).fillMaxHeight()) { BridgePanel(settings.skyline) { ChatList(hub, list, open, onOpen) } }
            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Box(Modifier.weight(1f).fillMaxHeight()) {
                if (open != null) Thread(hub, open, null) else EmptyHint("Pick a chat on the left.")
            }
        }
    } else {
        BridgePanel(settings.skyline, compact = open != null) {
            if (open != null) Thread(hub, open) { onOpen(null) } else ChatList(hub, list, null, onOpen)
        }
    }
}

// In split view the list owns the panorama. Keep all the space for messages on short screens.
@Composable
private fun BridgePanel(picture: Boolean, compact: Boolean = false, content: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val showPrint = picture && maxHeight >= 360.dp
        val height = minOf(maxWidth * .32f, if (compact) 64.dp else 114.dp)
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            if (showPrint) {
                val art = imageResource(Res.drawable.west_seventh)
                val night = LocalHbDark.current
                val edge = if (night) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary
                val frame = RoundedCornerShape(12.dp)
                Canvas(Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(horizontal = 5.dp, vertical = 4.dp)
                    .height(height).clip(frame).border(1.dp, edge, frame)) {
                    // The browser initially supplies a placeholder while the sheet loads.
                    val half = art.height / 2
                    if (half > 2) drawImage(art,
                        srcOffset = IntOffset(0, if (night) 1 else half + 1),
                        srcSize = IntSize(art.width, half - 2),
                        dstSize = IntSize(size.width.toInt(), size.height.toInt()))
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) { content() }
        }
    }
}

@Composable
private fun EmptyHint(text: String) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** All chats, only unread ones, only channels or only private chats. */
private val chatFilter = androidx.compose.runtime.mutableStateOf("ALL")

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ChatList(hub: WebHub, all: List<ChatSummary>, open: String?, onOpen: (String?) -> Unit) {
    val scope = rememberCoroutineScope()
    // Press and hold a chat: delete it, leave it and keep its messages, or delete only a channel's messages.
    var menuFor by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<Pair<ChatSummary, ChatRemoval.Choice>?>(null) }
    fun carryOut(c: ChatSummary, choice: ChatRemoval.Choice) {
        scope.launch {
            hub.removeChat(c.conv, choice, c.onRadio).fold({
                if (open == c.conv && choice != ChatRemoval.Choice.CLEAR) onOpen(null)
                hub.toast(ChatRemoval.doneText(choice, c.conv, c.onRadio, c.title))
            }, { hub.toast(it.message ?: it.toString()) })
        }
    }
    pending?.let { (c, choice) ->
        val danger = choice != ChatRemoval.Choice.LEAVE_KEEP
        androidx.compose.material3.AlertDialog(onDismissRequest = { pending = null },
            title = { Text(ChatRemoval.confirmTitle(choice, c.conv, c.onRadio, c.title).orEmpty()) },
            text = { Text(ChatRemoval.confirmText(choice, c.conv, c.onRadio)) },
            confirmButton = { androidx.compose.material3.TextButton(onClick = { pending = null; carryOut(c, choice) }) {
                Text(ChatRemoval.confirmButton(choice), color = if (danger) MaterialTheme.colorScheme.error else androidx.compose.ui.graphics.Color.Unspecified)
            } },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { pending = null }) { Text("Cancel") } })
    }
    if (all.isEmpty()) {
        EmptyHint("No chats yet. Connect a radio on the Radios page; its channels show up here.")
        return
    }
    var filter by chatFilter
    val list = all.filter { c -> when (filter) { "UNREAD" -> c.unread > 0; "CHANNELS" -> c.isChannel; "DIRECT" -> !c.isChannel; else -> true } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp)) {
        item(key = "filters") {
            val unread = all.sumOf { it.unread }
            // The chips wrap onto a second line when they don't fit (the narrow list beside an open chat, an unread count)
            // instead of squeezing the last one.
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("ALL" to "All", "UNREAD" to "Unread" + if (unread > 0) " ($unread)" else "", "CHANNELS" to "Channels", "DIRECT" to "Direct").forEach { (k, label) ->
                    androidx.compose.material3.FilterChip(filter == k, { filter = k }, { Text(label) })
                }
            }
        }
        if (list.isEmpty()) item(key = "none") {
            Text(if (filter == "UNREAD") "Nothing unread." else "No chats here yet.", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(list, key = { it.conv }) { c ->
            val selected = c.conv == open
            val choices = ChatRemoval.choices(c.conv, c.onRadio, c.last != null)
            Box {
                androidx.compose.material3.DropdownMenu(menuFor == c.conv, { menuFor = null }) {
                    if (c.unread > 0) androidx.compose.material3.DropdownMenuItem(text = { Text("Mark as read") }, onClick = { menuFor = null; hub.markRead(c.conv) })
                    choices.forEach { choice ->
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text(ChatRemoval.label(choice, c.conv, c.onRadio),
                                color = if (choice == ChatRemoval.Choice.LEAVE_KEEP) androidx.compose.ui.graphics.Color.Unspecified else MaterialTheme.colorScheme.error) },
                            onClick = { menuFor = null; if (ChatRemoval.confirmTitle(choice, c.conv, c.onRadio, c.title) != null) pending = c to choice else carryOut(c, choice) })
                    }
                }
                Row(Modifier.fillMaxWidth().combinedClickable(onLongClick = { if (choices.isNotEmpty() || c.unread > 0) menuFor = c.conv }, onLongClickLabel = "Chat options") { onOpen(c.conv) }
                    .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.background)
                    .padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(38.dp).clip(CircleShape).background(protocolColor(c.protocol)), contentAlignment = Alignment.Center) {
                        Text(if (c.isChannel) "#" else c.title.take(1).uppercase(), color = MaterialTheme.colorScheme.surface, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(c.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                            Spacer(Modifier.width(6.dp))
                            Text(WebHub.label(c.protocol), style = MaterialTheme.typography.labelSmall, color = protocolColor(c.protocol))
                        }
                        Text(c.last?.let { (if (it.mine) "You: " else if (c.isChannel) "${it.fromName}: " else "") + it.text } ?: if (c.isChannel) "Channel" else "",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        c.last?.let { Text(Browser.shortTime(it.timeMs), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        if (c.unread > 0) { Spacer(Modifier.height(4.dp)); Badge { Text("${c.unread}") } }
                    }
                }
            }
        }
    }
}

@Composable
private fun Thread(hub: WebHub, conv: String, onBack: (() -> Unit)?) {
    val messages by hub.store.messages.collectAsState()
    val nodes by hub.nodes.collectAsState()
    val channels by hub.channels.collectAsState()
    val radios by hub.radios.collectAsState()
    val list = messages[conv].orEmpty()
    val protocol = WebHub.protocolOf(conv)
    val title = remember(conv, nodes, channels, list.size) { hub.chatTitle(conv) }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    // TextFieldState keeps fast typing in order even when the screen redraws slowly (plain String fields can drop keys).
    val draftState = remember(conv) { TextFieldState() }
    val draft = draftState.text.toString()
    val max = hub.maxBytes(conv)
    val bytes = draft.encodeToByteArray().size
    val connected = protocol != null && radios[protocol] != null

    DisposableEffect(conv) { hub.openChat = conv; hub.markRead(conv); onDispose { if (hub.openChat == conv) hub.openChat = null } }
    LaunchedEffect(list.size) { if (list.isNotEmpty()) { listState.animateScrollToItem(list.size - 1); hub.markRead(conv) } }

    fun send() {
        val text = draft.trim()
        if (text.isEmpty() || bytes > max) return
        draftState.clearText()
        scope.launch { hub.send(conv, text)?.let { hub.toast(it) } }
    }

    Column(Modifier.fillMaxSize()) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to chats") } else Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull(protocol?.let { WebHub.label(it) }, if (conv.contains(":ch:")) "channel" else "private chat",
                        if (!connected) "radio not connected" else null).joinToString(" · "),
                        style = MaterialTheme.typography.labelMedium, color = protocol?.let { protocolColor(it) } ?: MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (list.isNotEmpty()) IconButton(onClick = { hub.deleteChat(conv) }) { Icon(Icons.Filled.Delete, "Delete messages on this computer") }
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (list.isEmpty()) item { Text("No messages yet. Say hello!", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(list, key = { it.id + "|" + it.fromId + "|" + it.timeMs }) { m -> Bubble(m, conv.contains(":ch:")) }
        }
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(draftState, Modifier.weight(1f).onPreviewKeyEvent { e ->
                if (e.key == Key.Enter && !e.isShiftPressed) { if (e.type == KeyEventType.KeyDown) send(); true } else false
            }, enabled = connected, placeholder = { Text(if (connected) "Message" else "Connect the radio to send") },
                supportingText = { Text("$bytes / $max bytes", color = if (bytes > max) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant) },
                lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 5), shape = RoundedCornerShape(20.dp))
            Spacer(Modifier.width(8.dp))
            FilledIconButton(onClick = { send() }, enabled = connected && draft.isNotBlank() && bytes <= max) {
                Icon(Icons.AutoMirrored.Filled.Send, "Send")
            }
        }
    }
}

@Composable
private fun Bubble(m: ChatMsg, channel: Boolean) {
    val mine = m.mine
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
        Column(Modifier.widthIn(max = 520.dp)
            .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = if (mine) 16.dp else 4.dp, bottomEnd = if (mine) 4.dp else 16.dp))
            .background(if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(horizontal = 12.dp, vertical = 8.dp)) {
            if (!mine && channel) Text(m.fromName, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.SemiBold)
            Text(m.text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            if (m.reactions.isNotEmpty()) Text(m.reactions.entries.joinToString("  ") { (e, who) -> "$e ${who.size}" }, style = MaterialTheme.typography.labelMedium)
            Row(Modifier.align(Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                Text(listOfNotNull(Browser.shortTime(m.timeMs), m.hops?.let { if (it == 0) "direct" else "$it ${if (it == 1) "hop" else "hops"}" }).joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (mine) {
                    Spacer(Modifier.width(4.dp))
                    val (icon, label) = when (m.status) {
                        "delivered" -> Icons.Filled.DoneAll to "Delivered"
                        "sent" -> Icons.Filled.Done to "Sent"
                        "failed" -> Icons.Filled.ErrorOutline to "Not delivered"
                        else -> Icons.Filled.Schedule to "Sending"
                    }
                    Icon(icon, label, Modifier.size(14.dp), tint = if (m.status == "failed") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
