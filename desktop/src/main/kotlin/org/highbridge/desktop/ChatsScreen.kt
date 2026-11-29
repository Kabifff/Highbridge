// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.highbridge.app.ui.theme.protocolColor
import org.highbridge.core.protocol.ProtocolType
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val TIME = DateTimeFormatter.ofPattern("h:mm a")
private val DAY_TIME = DateTimeFormatter.ofPattern("MMM d, h:mm a")

private fun stamp(ms: Long): String {
    val t = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
    return if (t.toLocalDate() == LocalDate.now()) TIME.format(t) else DAY_TIME.format(t)
}

private fun protoOf(conv: String) = runCatching { ProtocolType.valueOf(conv.substringBefore(':')) }.getOrNull()

@Composable
fun ChatsScreen(hub: Hub, nav: Nav) {
    val messages by hub.store.messages.collectAsState()
    val radios by hub.radios.collectAsState()
    val settings by hub.store.settings.collectAsState()
    // Channel chats for every connected radio, plus every chat with messages.
    val channelKeys = radios.values.flatMap { r -> r.channels.collectAsState().value.map { "${r.protocol.name}:ch:${it.index}" } }
    val convs = remember(messages, channelKeys) {
        (messages.keys + channelKeys).distinct().sortedByDescending { messages[it]?.lastOrNull()?.timeMs ?: 0L }
    }
    LaunchedEffect(convs) { if (nav.chat == null && convs.isNotEmpty() && messages.isNotEmpty()) nav.chat = convs.first() }

    Row(Modifier.fillMaxSize()) {
        Column(Modifier.width(300.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surfaceContainerLowest)) {
            ScreenTitle("Chats")
            if (convs.isEmpty()) {
                Text("No chats yet. Connect a radio on the Radios screen and its channels show up here.",
                    Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            LazyColumn(Modifier.fillMaxSize()) {
                items(convs, key = { it }) { conv ->
                    val last = messages[conv]?.lastOrNull()
                    val unread = remember(messages, settings.lastRead) { hub.unread(conv) }
                    ChatRow(hub.chatTitle(conv), protoOf(conv), conv.contains(":ch:"), last, unread, conv == nav.chat) { nav.chat = conv }
                }
            }
        }
        VerticalDivider()
        val open = nav.chat
        if (open == null) EmptyState(Icons.Default.Forum, "Pick a chat", "Channel chats appear when a radio is connected. Start a private chat from the Nodes screen.")
        else ConversationPane(hub, open, onDeleted = { nav.chat = null })
    }
}

@Composable
private fun ChatRow(title: String, p: ProtocolType?, isChannel: Boolean, last: ChatMsg?, unread: Int, selected: Boolean, onClick: () -> Unit) {
    val bg = if (selected) MaterialTheme.colorScheme.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).background(bg).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (isChannel) Icons.Default.Tag else Icons.Default.Person, null, tint = p?.let { protocolColor(it) } ?: MaterialTheme.colorScheme.outline)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontWeight = if (unread > 0) FontWeight.Bold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, false))
                Spacer(Modifier.width(6.dp))
                p?.let { ProtocolTag(it) }
            }
            Text(last?.let { (if (it.mine) "You: " else if (isChannel) "${it.fromName}: " else "") + it.text } ?: "No messages yet",
                maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (unread > 0) { Spacer(Modifier.width(8.dp)); Badge { Text("$unread") } }
    }
}

@Composable
private fun ConversationPane(hub: Hub, conv: String, onDeleted: () -> Unit) {
    val messages by hub.store.messages.collectAsState()
    val settings by hub.store.settings.collectAsState()
    val radios by hub.radios.collectAsState()
    val nodes by hub.nodes.collectAsState()
    val list = messages[conv].orEmpty()
    val p = protoOf(conv)
    val radio = p?.let { radios[it] }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var draft by remember(conv) { mutableStateOf(TextFieldValue("")) }
    var error by remember(conv) { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    DisposableEffect(conv) { hub.openChat = conv; onDispose { if (hub.openChat == conv) hub.openChat = null } }
    LaunchedEffect(conv, list.size) {
        if (list.isNotEmpty()) listState.scrollToItem(list.size - 1)
        hub.markRead(conv)
    }

    fun send() {
        val text = draft.text
        if (text.isBlank()) return
        draft = TextFieldValue("")
        scope.launch { error = hub.send(conv, text) }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(hub.chatTitle(conv), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.width(8.dp)); p?.let { ProtocolTag(it) }
                }
                Text(
                    when {
                        radio == null -> "${p?.let { Hub.label(it) } ?: "This"} radio isn't connected. You can read, but not send."
                        conv.contains(":ch:") -> "Channel · everyone on it can read this"
                        else -> "Private message"
                    },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val level = settings.notifyLevels[conv]
            Picker("Notify", listOf(null to "Default", "ALL" to "Every message", "MENTIONS" to "Mentions only", "NONE" to "Off"), level) { v ->
                hub.store.updateSettings { s -> s.copy(notifyLevels = if (v == null) s.notifyLevels - conv else s.notifyLevels + (conv to v)) }
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "More") }
                DropdownMenu(menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Delete this chat's messages") }, leadingIcon = { Icon(Icons.Default.Delete, null) },
                        onClick = { menu = false; confirmDelete = true })
                }
            }
        }
        HorizontalDivider()
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (list.isEmpty()) EmptyState(Icons.Default.ChatBubbleOutline, "No messages yet", "Say hello. Messages you send and receive here are saved on this computer.")
            SelectionContainer {
                LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp), state = listState, verticalArrangement = Arrangement.spacedBy(6.dp),
                    contentPadding = PaddingValues(vertical = 12.dp)) {
                    items(list, key = { it.id + it.timeMs }) { m -> Bubble(m, conv.contains(":ch:")) }
                }
            }
            androidx.compose.foundation.VerticalScrollbar(rememberScrollbarAdapter(listState), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 20.dp)) }
        if (settings.suggestions && radio != null) {
            val names = remember(nodes) { nodes.values.map { it.longName }.filter { it.isNotBlank() } }
            val words = remember(draft.text) { hub.predictor.suggest(draft.text, names) }
            if (words.isNotEmpty()) Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                words.forEach { w ->
                    SuggestionChip(onClick = {
                        val t = hub.predictor.apply(draft.text, w)
                        draft = TextFieldValue(t, TextRange(t.length))
                    }, label = { Text(w) })
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            val max = radio?.maxPayloadBytes ?: 200
            val used = draft.text.toByteArray().size
            OutlinedTextField(
                draft, { draft = it }, Modifier.weight(1f).onPreviewKeyEvent { e ->
                    if (e.key == Key.Enter && e.type == KeyEventType.KeyDown && !e.isShiftPressed) { send(); true } else false
                },
                enabled = radio != null, placeholder = { Text(if (radio != null) "Message (Enter sends, Shift+Enter for a new line)" else "Connect the radio to send") },
                maxLines = 5, shape = RoundedCornerShape(12.dp),
                supportingText = { Text("$used / $max bytes", color = if (used > max) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant) },
            )
            Spacer(Modifier.width(10.dp))
            FilledIconButton(onClick = { send() }, enabled = radio != null && draft.text.isNotBlank() && used <= max, modifier = Modifier.size(48.dp)) {
                Icon(Icons.AutoMirrored.Filled.Send, "Send")
            }
        }
    }

    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Delete messages?") },
        text = { Text("This removes the saved messages of \"${hub.chatTitle(conv)}\" from this computer. It can't be undone. Radios and other people keep their copies.") },
        confirmButton = { TextButton(onClick = { confirmDelete = false; hub.deleteChat(conv); onDeleted() }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
    )
}

@Composable
private fun Bubble(m: ChatMsg, showName: Boolean) {
    val mine = m.mine
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
        Column(horizontalAlignment = if (mine) Alignment.End else Alignment.Start, modifier = Modifier.widthIn(max = 560.dp)) {
            if (!mine && showName) Text(m.fromName + if (m.bridged) "  ⇄" else "", fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 10.dp, bottom = 2.dp))
            Surface(
                color = if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = RoundedCornerShape(14.dp, 14.dp, if (mine) 4.dp else 14.dp, if (mine) 14.dp else 4.dp),
            ) { Text(m.text, Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) }
            Row(Modifier.padding(horizontal = 8.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stamp(m.timeMs), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (mine) {
                    Spacer(Modifier.width(4.dp))
                    val (icon, label) = when (m.status) {
                        "sending" -> Icons.Default.Schedule to "Sending"
                        "delivered" -> Icons.Default.DoneAll to "Delivered"
                        "failed" -> Icons.Default.ErrorOutline to "Not delivered"
                        else -> Icons.Default.Done to "Sent"
                    }
                    Icon(icon, label, Modifier.size(14.dp), tint = if (m.status == "failed") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
