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
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.draw.clip
import kotlinx.coroutines.launch
import org.highbridge.app.ui.theme.protocolColor
import org.highbridge.core.protocol.ProtocolType
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val TIME = DateTimeFormatter.ofPattern("h:mm a")
private val DAY_TIME = DateTimeFormatter.ofPattern("MMM d, h:mm a")

private val FULL = DateTimeFormatter.ofPattern("EEE MMM d yyyy, h:mm:ss a")

/** A message's time: just the time today, the day and time before; or always the full date with [full] (a chat option). */
private fun stamp(ms: Long, full: Boolean = false): String {
    val t = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
    return if (full) FULL.format(t) else if (t.toLocalDate() == LocalDate.now()) TIME.format(t) else DAY_TIME.format(t)
}

private fun protoOf(conv: String) = runCatching { ProtocolType.valueOf(conv.substringBefore(':')) }.getOrNull()

@Composable
fun ChatsScreen(hub: Hub, nav: Nav) {
    val messages by hub.store.messages.collectAsState()
    val radios by hub.radios.collectAsState()
    val settings by hub.store.settings.collectAsState()
    // Channel chats for every connected radio, plus every chat with messages.
    val channelKeys = radios.values.flatMap { r -> r.channels.collectAsState().value.map { "${r.protocol.name}:ch:${it.index}" } }
    // Chats left with their messages kept stay off the list until a new message comes in.
    val convs = remember(messages, channelKeys, settings.pinned, settings.leftChats) {
        org.highbridge.app.ui.PinnedChats.order((messages.keys + channelKeys).distinct()
            .filter { org.highbridge.app.ui.ChatRemoval.shown(settings.leftChats, it, messages[it]?.lastOrNull()?.timeMs ?: 0L) }
            .sortedByDescending { messages[it]?.lastOrNull()?.timeMs ?: 0L }, settings.pinned)
    }
    LaunchedEffect(convs) { if (nav.chat == null && convs.isNotEmpty()) nav.chat = convs.first() }
    val scope = rememberCoroutineScope()
    val removal = org.highbridge.app.ui.ChatRemoval
    // A delete or leave waiting for "Are you sure?", and a line saying how the last one went.
    var pending by remember { mutableStateOf<Pair<String, org.highbridge.app.ui.ChatRemoval.Choice>?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(notice) { if (notice != null) { kotlinx.coroutines.delay(8000); notice = null } }
    fun carryOut(conv: String, choice: org.highbridge.app.ui.ChatRemoval.Choice) {
        val onRadio = conv in channelKeys
        val title = hub.chatTitle(conv)
        scope.launch {
            notice = hub.removeChat(conv, choice, onRadio).fold({
                if (nav.chat == conv && choice != org.highbridge.app.ui.ChatRemoval.Choice.CLEAR) nav.chat = null
                removal.doneText(choice, conv, onRadio, title)
            }, { it.message ?: it.toString() })
        }
    }

    Row(Modifier.fillMaxSize()) {
        Column(Modifier.width(300.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surfaceContainerLowest)) {
            ScreenTitle("Chats")
            val night = org.highbridge.app.ui.theme.LocalHbDark.current
            val print = remember {
                val bytes = requireNotNull(Hub::class.java.getResourceAsStream("/west_seventh.png")).use { it.readBytes() }
                org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap()
            }
            if (settings.skyline) androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(108.dp)) {
                val half = print.height / 2
                drawImage(print, srcOffset = androidx.compose.ui.unit.IntOffset(0, if (night) 1 else half + 1),
                    srcSize = androidx.compose.ui.unit.IntSize(print.width, half - 2),
                    dstSize = androidx.compose.ui.unit.IntSize(size.width.toInt(), size.height.toInt()))
            }
            StatusButtons(hub)
            if (convs.isEmpty()) {
                Text("No chats yet. Connect a radio on the Radios screen and its channels show up here.",
                    Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            // All chats, only unread ones, only channels or only private chats. The chips wrap onto a second line when they
            // don't fit the 300 dp list (an unread count, longer words in other languages) instead of squeezing the last one.
            var filter by remember { mutableStateOf("ALL") }
            @OptIn(ExperimentalLayoutApi::class)
            if (convs.isNotEmpty()) FlowRow(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val unreadTotal = remember(messages, settings.lastRead) { convs.sumOf { hub.unread(it) } }
                listOf("ALL" to tr("All"), "UNREAD" to tr("Unread") + (if (unreadTotal > 0) " ($unreadTotal)" else ""), "CHANNELS" to tr("Channels"), "DIRECT" to tr("Direct")).forEach { (k, label) ->
                    FilterChip(filter == k, { filter = k }, { RawText(label, fontSize = 12.sp) })
                }
            }
            val shown = remember(convs, filter, messages, settings.lastRead) { convs.filter { org.highbridge.app.ui.ChatFilter.keep(filter, it, hub.unread(it)) } }
            if (convs.isNotEmpty() && shown.isEmpty()) Text(if (filter == "UNREAD") "Nothing unread." else "No chats here yet.", Modifier.padding(20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            notice?.let { RawText(it, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            LazyColumn(Modifier.fillMaxSize()) {
                items(shown, key = { it }) { conv ->
                    val last = messages[conv]?.lastOrNull()
                    val unread = remember(messages, settings.lastRead) { hub.unread(conv) }
                    // Right-click for the same choices as a long press on a phone.
                    androidx.compose.foundation.ContextMenuArea(items = {
                        listOfNotNull(
                            androidx.compose.foundation.ContextMenuItem(tr(if (conv in settings.pinned) "Unpin" else "Pin to top")) {
                                hub.store.updateSettings { it.copy(pinned = org.highbridge.app.ui.PinnedChats.toggle(it.pinned, conv)) }
                            },
                            if (last != null) androidx.compose.foundation.ContextMenuItem(tr(if (unread > 0) "Mark as read" else "Mark as unread")) {
                                if (unread > 0) hub.markRead(conv) else { hub.markUnread(conv); if (nav.chat == conv) nav.chat = null }
                            } else null,
                        ) + removal.choices(conv, conv in channelKeys, last != null).map { c ->
                            // Delete chat or channel, leave it and keep its messages, or delete only its messages.
                            androidx.compose.foundation.ContextMenuItem(removal.label(c, conv, conv in channelKeys)) {
                                if (removal.confirmTitle(c, conv, conv in channelKeys, "") != null) pending = conv to c else carryOut(conv, c)
                            }
                        }
                    }) {
                        ChatRow(hub.chatTitle(conv), protoOf(conv), conv.contains(":ch:"), last, unread, conv == nav.chat, conv in settings.pinned) { nav.chat = conv }
                    }
                }
            }
        }
        VerticalDivider()
        val open = nav.chat
        if (open == null) EmptyState(Icons.Default.Forum, "Pick a chat", "Channel chats appear when a radio is connected. Start a private chat from the Nodes screen.")
        else ConversationPane(hub, open, onDeleted = { nav.chat = null }, onShowOnMap = { la, lo, label -> nav.showPoint(la, lo, label) }, onOpenChat = { nav.chat = it })
    }
    pending?.let { (conv, c) ->
        val onRadio = conv in channelKeys
        val danger = c != org.highbridge.app.ui.ChatRemoval.Choice.LEAVE_KEEP
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { RawText(removal.confirmTitle(c, conv, onRadio, hub.chatTitle(conv)).orEmpty()) },
            text = { RawText(removal.confirmText(c, conv, onRadio)) },
            confirmButton = { TextButton(onClick = { pending = null; carryOut(conv, c) }) {
                RawText(removal.confirmButton(c), color = if (danger) MaterialTheme.colorScheme.error else androidx.compose.ui.graphics.Color.Unspecified)
            } },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("Cancel") } },
        )
    }
}

/** One-click check-in and SOS on channel 0 of every connected radio. */
@Composable
private fun StatusButtons(hub: Hub) {
    val scope = rememberCoroutineScope()
    var confirmSos by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<List<Pair<Boolean, String>>>(emptyList()) }
    Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { scope.launch { result = hub.broadcastStatus(false) } }) { Icon(Icons.Default.CheckCircle, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Check in") }
        OutlinedButton(onClick = { confirmSos = true }, colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("SOS") }
    }
    if (result.isNotEmpty()) Box(Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) { ResultLines(result) }
    if (confirmSos) AlertDialog(onDismissRequest = { confirmSos = false }, title = { Text("Send an SOS?") },
        text = { Text("Sends \"SOS! Need help\" with your location from Settings to the main channel of every connected radio. Everyone on those channels sees it. Call 911 if you can.") },
        confirmButton = { TextButton(onClick = { confirmSos = false; scope.launch { result = hub.broadcastStatus(true) } }) { Text("Send SOS", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { confirmSos = false }) { Text("Cancel") } })
}

@Composable
private fun ChatRow(title: String, p: ProtocolType?, isChannel: Boolean, last: ChatMsg?, unread: Int, selected: Boolean, pinned: Boolean, onClick: () -> Unit) {
    val bg = if (selected) MaterialTheme.colorScheme.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).background(bg).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (isChannel) Icons.Default.Tag else Icons.Default.Person, null, tint = p?.let { protocolColor(it) } ?: MaterialTheme.colorScheme.outline)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RawText(title, fontWeight = if (unread > 0) FontWeight.Bold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, false))
                Spacer(Modifier.width(6.dp))
                p?.let { ProtocolTag(it) }
            }
            RawText(last?.let { (if (it.mine) tr("You") + ": " else if (isChannel) "${it.fromName}: " else "") + it.text } ?: tr("No messages yet"),
                maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (pinned) { Spacer(Modifier.width(6.dp)); Icon(Icons.Default.PushPin, tr("Pinned"), Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (unread > 0) { Spacer(Modifier.width(8.dp)); Badge { Text("$unread") } }
    }
}

@Composable
private fun ConversationPane(hub: Hub, conv: String, onDeleted: () -> Unit, onShowOnMap: (Double, Double, String) -> Unit = { _, _, _ -> }, onOpenChat: (String) -> Unit = {}) {
    val messages by hub.store.messages.collectAsState()
    val settings by hub.store.settings.collectAsState()
    val radios by hub.radios.collectAsState()
    val nodes by hub.nodes.collectAsState()
    val list = messages[conv].orEmpty()
    val p = protoOf(conv)
    val radio = p?.let { radios[it] }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val opts = settings.chat
    var draft by remember(conv) { mutableStateOf((if (opts.drafts) hub.store.settings.value.drafts[conv].orEmpty() else "").let { TextFieldValue(it, TextRange(it.length)) }) }
    val latestDraft by androidx.compose.runtime.rememberUpdatedState(draft.text)
    DisposableEffect(conv) {
        onDispose {
            if (hub.store.settings.value.chat.drafts && hub.store.settings.value.drafts[conv].orEmpty() != latestDraft)
                hub.store.updateSettings { it.copy(drafts = if (latestDraft.isBlank()) it.drafts - conv else it.drafts + (conv to latestDraft)) }
        }
    }
    val composerFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    var error by remember(conv) { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var members by remember(conv) { mutableStateOf(false) }
    var replyTo by remember(conv) { mutableStateOf<ChatMsg?>(null) }
    var searching by remember(conv) { mutableStateOf(false) }
    var search by remember(conv) { mutableStateOf("") }
    var quick by remember { mutableStateOf(false) }
    val blocked = settings.blocked
    val mtNames = remember(nodes) {
        nodes.filterKeys { it.startsWith("MESHTASTIC:") }.map { (k, n) -> k.substringAfter("MESHTASTIC:").lowercase() to n.longName.ifBlank { n.shortName } }.toMap()
    }
    val repeaterNames = remember(nodes) {
        nodes.filterKeys { it.startsWith("MESHCORE:") && !it.startsWith("MESHCORE:name:") }.map { (k, n) -> k.substringAfter("MESHCORE:").lowercase() to n.longName.ifBlank { n.shortName } }.toMap()
    }
    val nameOfHop: (String) -> String? = { h -> repeaterNames.entries.firstOrNull { it.key.startsWith(h.lowercase()) }?.value }
    // A reply to a blocked sender's message shows "Reply to an earlier message", never their name or words.
    val quotable = remember(list, blocked) {
        org.highbridge.app.ui.BlockList.quotable(list, blocked, { it.id }) { if (it.mine) null else org.highbridge.app.ui.BlockList.key(conv.substringBefore(':'), it.fromId) }
    }
    val shownList = remember(list, search, blocked) {
        val visible = list.filter { it.mine || org.highbridge.app.ui.BlockList.key(conv.substringBefore(':'), it.fromId) !in blocked }
        if (search.isBlank()) visible else visible.filter { m -> search.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }.all { w -> m.text.lowercase().contains(w) || m.fromName.lowercase().contains(w) } }
    }

    DisposableEffect(conv) { hub.openChat = conv; onDispose { if (hub.openChat == conv) hub.openChat = null } }
    var opened by remember(conv) { mutableStateOf(false) }
    val readBefore = remember(conv) { settings.lastRead[conv] ?: 0L }
    LaunchedEffect(conv, list.size) {
        if (list.isNotEmpty()) {
            // First look: the oldest unread message when asked for, otherwise the newest.
            val first = if (!opened && opts.firstUnread) list.indexOfFirst { !it.mine && it.timeMs > readBefore } else -1
            listState.scrollToItem(if (first >= 0) first else list.size - 1)
            opened = true
        }
        hub.markRead(conv)
    }
    LaunchedEffect(conv) { if (opts.focusComposer) { kotlinx.coroutines.delay(150); runCatching { composerFocus.requestFocus() } } }

    var pickEmojiFor by remember { mutableStateOf<ChatMsg?>(null) }
    fun react(m: ChatMsg, e: String) {
        hub.store.updateSettings { it.copy(recentEmoji = org.highbridge.app.ui.pushRecentEmoji(it.recentEmoji, e)) }
        scope.launch { error = hub.sendReaction(conv, m.id, e) }
    }
    pickEmojiFor?.let { m ->
        org.highbridge.app.ui.EmojiPickerDialog(settings.recentEmoji, onPick = { e -> pickEmojiFor = null; react(m, e) }, onDismiss = { pickEmojiFor = null },
            supported = { e -> e.version <= DesktopEmoji.maxVersion })
    }

    fun send(textOverride: String? = null) {
        val text = textOverride ?: draft.text
        if (text.isBlank()) return
        if (textOverride == null) draft = TextFieldValue("")
        val r = replyTo?.id
        replyTo = null
        scope.launch { error = hub.send(conv, text, r) }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RawText(hub.chatTitle(conv), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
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
                    DropdownMenuItem(text = { Text(if (conv in settings.pinned) "Unpin" else "Pin to top") }, leadingIcon = { Icon(Icons.Default.PushPin, null) },
                        onClick = { menu = false; hub.togglePinned(conv) })
                    DropdownMenuItem(text = { Text("Search messages") }, leadingIcon = { Icon(Icons.Default.Search, null) },
                        onClick = { menu = false; searching = true })
                    if (conv.contains(":ch:")) DropdownMenuItem(text = { Text("Who's in this channel") }, leadingIcon = { Icon(Icons.Default.Groups, null) },
                        onClick = { menu = false; members = true })
                    DropdownMenuItem(text = { Text("Send a photo…") }, leadingIcon = { Icon(Icons.Default.Image, null) }, enabled = radio != null,
                        onClick = { menu = false; openFile("Choose a photo", "*.jpg;*.jpeg;*.png;*.webp")?.let { f -> scope.launch { error = hub.sendPhoto(conv, f) } } })
                    DropdownMenuItem(text = { Text("Export as CSV…") }, leadingIcon = { Icon(Icons.Default.Download, null) },
                        onClick = { menu = false; saveFile("Save chat", hub.chatTitle(conv).replace(Regex("[^A-Za-z0-9 _-]"), "") + ".csv")?.let { f -> error = runCatching { f.writeText(hub.exportCsv(conv)) }.exceptionOrNull()?.message } })
                    DropdownMenuItem(text = { Text("Delete this chat's messages") }, leadingIcon = { Icon(Icons.Default.Delete, null) },
                        onClick = { menu = false; confirmDelete = true })
                }
            }
        }
        HorizontalDivider()
        if (searching) Row(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(search, { search = it }, Modifier.width(360.dp), singleLine = true, placeholder = { Text("Search this chat") },
                leadingIcon = { Icon(Icons.Default.Search, null) })
            Spacer(Modifier.width(10.dp))
            Text(if (search.isBlank()) "" else "${shownList.size} found", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { searching = false; search = "" }) { Text("Close") }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (list.isEmpty()) EmptyState(Icons.Default.ChatBubbleOutline, "No messages yet", "Say hello. Messages you send and receive here are saved on this computer.")
            SelectionContainer {
                LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp), state = listState, verticalArrangement = Arrangement.spacedBy(6.dp),
                    contentPadding = PaddingValues(vertical = 12.dp)) {
                    items(shownList, key = { it.id + it.timeMs }) { m ->
                        val canTrace = !m.mine && m.fromId.isNotBlank() && (p == ProtocolType.MESHTASTIC || p == ProtocolType.MESHCORE)
                        Bubble(m, conv.contains(":ch:"), m.replyTo?.let { quotable[it] }, canSend = radio != null,
                            route = if (m.mine) null else opts.routeNote(m.hops, m.pathBytes, org.highbridge.app.ui.RelayName.label(m.relay, mtNames)),
                            quickEmoji = (settings.recentEmoji + REACTIONS).distinct().take(6),
                            onReply = { replyTo = m },
                            onReact = { e -> react(m, e) },
                            onMoreEmoji = { pickEmojiFor = m },
                            onMention = if (!m.mine && conv.contains(":ch:") && radio != null) ({
                                val t = org.highbridge.app.ui.Mentions.tag(m.fromName.substringBefore(" · ")) + draft.text
                                draft = TextFieldValue(t, TextRange(t.length))
                            }) else null,
                            onTraceroute = if (canTrace && radio != null) ({
                                scope.launch { error = radio.requestTraceroute(m.fromId).exceptionOrNull()?.message ?: tr("Traceroute sent. The route shows in the sender's details when it comes back.") }
                            }) else null,
                            onResend = { scope.launch { error = hub.resend(conv, m.id) } },
                            onDelete = { hub.deleteMessage(conv, m.id) },
                            onBlock = if (!m.mine && m.fromId.isNotBlank() && p != null) ({ hub.block(p, m.fromId); error = tr("Blocked. Unblock in Settings › Blocked senders.") }) else null,
                            // MeshCore keeps trying a direct message until a receipt comes back; this stops it early.
                            onStopTrying = if (m.mine && m.status in setOf("sending", "sent") && p == ProtocolType.MESHCORE && !conv.contains(":ch:")) ({
                                val ok = (hub.radio(ProtocolType.MESHCORE) as? org.highbridge.protocol.meshcore.MeshCoreRadio)?.stopRetrying(m.id) == true
                                error = tr(if (ok) "Stopped trying to deliver it" else "It isn't being tried any more")
                            }) else null,
                            fullTime = opts.fullTimestamps,
                            inside = { if (m.image == null) org.highbridge.app.ui.CodeWordLine(m.text) { settings.checkup[it] }
                                if (m.image == null) org.highbridge.app.ui.MessagePreviews(m.text, settings.linkPreviews,
                                settings.homeLat?.let { la -> settings.homeLon?.let { lo -> la to lo } }, java.util.Locale.getDefault().country !in setOf("US", "LR", "MM"),
                                onShowOnMap = { la, lo -> onShowOnMap(la, lo, m.fromName.substringBefore(" · ")) },
                                onOpen = { u -> runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(u)) } },
                                image = { b, mod -> PreviewImage(b, mod) }) },
                            below = { org.highbridge.app.ui.HeardRepeatsChip(m.repeats, m.mine, nameOfHop) })
                    }
                }
            }
            androidx.compose.foundation.VerticalScrollbar(rememberScrollbarAdapter(listState), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 20.dp)) }
        replyTo?.let { r ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Reply, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(6.dp))
                RawText(tr("Replying to") + " ${if (r.mine) tr("yourself") else r.fromName}: ${r.text}", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall)
                IconButton(onClick = { replyTo = null }) { Icon(Icons.Default.Close, "Cancel reply") }
            }
        }
        if (quick && radio != null) Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            settings.quickReplies.forEach { q -> AssistChip(onClick = { send(q) }, label = { RawText(q) }) }
        }
        if (radio != null) {
            val mentionNames = remember(nodes, p) { nodes.values.filter { it.protocol == p }.map { it.longName } }
            org.highbridge.app.ui.MentionChips(draft.text, mentionNames, Modifier.padding(horizontal = 20.dp)) { t -> draft = TextFieldValue(t, TextRange(t.length)) }
        }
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
                draft, { draft = it }, Modifier.weight(1f).focusRequester(composerFocus).onPreviewKeyEvent { e ->
                    val fmt = if (e.type == KeyEventType.KeyDown && (e.isCtrlPressed || e.isMetaPressed)) when (e.key) {
                        Key.B -> org.highbridge.app.ui.MessageFormat.Style.BOLD; Key.I -> org.highbridge.app.ui.MessageFormat.Style.ITALIC
                        else -> null } else null
                    if (fmt != null) { org.highbridge.app.ui.MessageFormat.toggle(draft, fmt).let { if (it.text.toByteArray().size <= max) draft = it }; true }
                    else if (e.key == Key.Enter && e.type == KeyEventType.KeyDown && !e.isShiftPressed) { send(); true } else false
                },
                enabled = radio != null, placeholder = { Text(if (radio != null) "Message (Enter sends, Shift+Enter for a new line)" else "Connect the radio to send") },
                maxLines = 5, shape = RoundedCornerShape(12.dp),
                supportingText = { Text("$used / $max bytes", color = if (used > max) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant) },
            )
            Spacer(Modifier.width(6.dp))
            Box {
                var fmtMenu by remember { mutableStateOf(false) }
                IconButton(onClick = { fmtMenu = true }, enabled = radio != null) { Icon(Icons.Default.FormatBold, "Bold, italic and more") }
                DropdownMenu(fmtMenu, { fmtMenu = false }) {
                    listOf(org.highbridge.app.ui.MessageFormat.Style.BOLD to "Bold (Ctrl+B)", org.highbridge.app.ui.MessageFormat.Style.ITALIC to "Italic (Ctrl+I)",
                        org.highbridge.app.ui.MessageFormat.Style.STRIKE to "Strikethrough", org.highbridge.app.ui.MessageFormat.Style.CODE to "Code").forEach { (st, label) ->
                        DropdownMenuItem(text = { Text(label) }, onClick = {
                            fmtMenu = false
                            org.highbridge.app.ui.MessageFormat.toggle(draft, st).let { if (it.text.toByteArray().size <= max) draft = it }
                            runCatching { composerFocus.requestFocus() }
                        })
                    }
                }
            }
            IconButton(onClick = { quick = !quick }, enabled = radio != null) { Icon(Icons.Default.Bolt, "Quick replies", tint = if (quick) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) }
            Spacer(Modifier.width(4.dp))
            FilledIconButton(onClick = { send() }, enabled = radio != null && draft.text.isNotBlank() && used <= max, modifier = Modifier.size(48.dp)) {
                Icon(Icons.AutoMirrored.Filled.Send, "Send")
            }
        }
    }

    if (members) ChannelMembersDialog(hub, conv, hub.chatTitle(conv), onOpen = { dm -> members = false; onOpenChat(dm) }) { members = false }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Delete messages?") },
        text = { Text("This removes the saved messages of \"${hub.chatTitle(conv)}\" from this computer. It can't be undone. Radios and other people keep their copies.") },
        confirmButton = { TextButton(onClick = { confirmDelete = false; hub.deleteChat(conv); onDeleted() }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
    )
}

private val REACTIONS = listOf("👍", "❤️", "😂", "😮", "😢", "🙏")

@Composable
private fun Bubble(m: ChatMsg, showName: Boolean, quoted: ChatMsg?, canSend: Boolean, route: String? = null, quickEmoji: List<String>, onReply: () -> Unit, onReact: (String) -> Unit,
                   onMoreEmoji: () -> Unit, onMention: (() -> Unit)?, onTraceroute: (() -> Unit)?, onResend: () -> Unit, onDelete: () -> Unit,
                   onBlock: (() -> Unit)? = null, onStopTrying: (() -> Unit)? = null, fullTime: Boolean = false,
                   inside: @Composable () -> Unit = {}, below: @Composable () -> Unit = {}) {
    val mine = m.mine
    var menu by remember { mutableStateOf(false) }
    val clip = androidx.compose.ui.platform.LocalClipboardManager.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
        Column(horizontalAlignment = if (mine) Alignment.End else Alignment.Start, modifier = Modifier.widthIn(max = 560.dp)) {
            if (!mine && showName) RawText(m.fromName + if (m.bridged) "  ⇄" else "", fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 10.dp, bottom = 2.dp))
            Surface(
                color = if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = RoundedCornerShape(14.dp, 14.dp, if (mine) 4.dp else 14.dp, if (mine) 14.dp else 4.dp),
            ) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    if (m.replyTo != null) Surface(color = MaterialTheme.colorScheme.surface.copy(alpha = 0.6f), shape = RoundedCornerShape(8.dp), modifier = Modifier.padding(bottom = 4.dp)) {
                        RawText(quoted?.let { "${if (it.mine) tr("You") else it.fromName}: ${it.text}" } ?: tr("Reply to an earlier message"),
                            Modifier.padding(horizontal = 8.dp, vertical = 4.dp), maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    m.image?.let { path ->
                        val bmp = remember(path) { runCatching { org.jetbrains.skia.Image.makeFromEncoded(java.io.File(path).readBytes()).toComposeImageBitmap() }.getOrNull() }
                        if (bmp != null) androidx.compose.foundation.Image(bmp, "Photo", Modifier.width(240.dp).padding(bottom = 4.dp), contentScale = androidx.compose.ui.layout.ContentScale.FillWidth)
                    }
                    androidx.compose.material3.Text(remember(m.text) { org.highbridge.app.ui.MessageFormat.format(m.text) })
                    inside()
                }
            }
            below()
            if (m.reactions.isNotEmpty()) Row(Modifier.padding(horizontal = 6.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                m.reactions.forEach { (e, who) ->
                    Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest, modifier = Modifier.clickable(enabled = canSend) { onReact(e) }) {
                        Text("$e ${who.size}", Modifier.padding(horizontal = 6.dp, vertical = 2.dp), fontSize = 12.sp)
                    }
                }
            }
            Row(Modifier.padding(horizontal = 8.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                RawText(stamp(m.timeMs, fullTime), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                route?.let { RawText("  ·  $it", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (mine) {
                    Spacer(Modifier.width(4.dp))
                    val (icon, label) = when (m.status) {
                        "sending" -> Icons.Default.Schedule to "Sending"
                        "delivered" -> Icons.Default.DoneAll to "Delivered"
                        "failed" -> Icons.Default.ErrorOutline to "Not delivered"
                        else -> Icons.Default.Done to "Sent"
                    }
                    Icon(icon, label, Modifier.size(14.dp), tint = if (m.status == "failed") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                    if (m.status == "failed" && canSend) TextButton(onClick = onResend, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("Resend", fontSize = 11.sp) }
                }
                Box {
                    IconButton(onClick = { menu = true }, Modifier.size(22.dp)) { Icon(Icons.Default.MoreHoriz, "Message options", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                    DropdownMenu(menu, onDismissRequest = { menu = false }) {
                        if (canSend) {
                            Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                quickEmoji.forEach { e -> TextButton(onClick = { menu = false; onReact(e) }, contentPadding = PaddingValues(4.dp)) { RawText(e, fontSize = 18.sp) } }
                                TextButton(onClick = { menu = false; onMoreEmoji() }, contentPadding = PaddingValues(6.dp)) { Text("More…") }
                            }
                            DropdownMenuItem(text = { Text("Reply") }, leadingIcon = { Icon(Icons.Default.Reply, null) }, onClick = { menu = false; onReply() })
                            onMention?.let { f -> DropdownMenuItem(text = { RawText(tr("Mention") + " " + m.fromName.substringBefore(" · ")) }, leadingIcon = { Icon(Icons.Default.AlternateEmail, null) }, onClick = { menu = false; f() }) }
                        }
                        onTraceroute?.let { f -> DropdownMenuItem(text = { RawText(tr("Traceroute to") + " " + m.fromName.substringBefore(" · ")) }, leadingIcon = { Icon(Icons.Default.Route, null) }, onClick = { menu = false; f() }) }
                        DropdownMenuItem(text = { Text("Copy text") }, leadingIcon = { Icon(Icons.Default.ContentCopy, null) },
                            onClick = { menu = false; clip.setText(androidx.compose.ui.text.AnnotatedString(m.text)) })
                        onStopTrying?.let { f -> DropdownMenuItem(text = { Text("Stop trying") }, leadingIcon = { Icon(Icons.Default.Cancel, null) }, onClick = { menu = false; f() }) }
                        DropdownMenuItem(text = { Text("Delete from this computer") }, leadingIcon = { Icon(Icons.Default.Delete, null) }, onClick = { menu = false; onDelete() })
                        onBlock?.let { f -> DropdownMenuItem(text = { RawText(tr("Block") + " " + m.fromName.substringBefore(" · "), color = MaterialTheme.colorScheme.error) },
                            leadingIcon = { Icon(Icons.Default.Block, null) }, onClick = { menu = false; f() }) }
                    }
                }
            }
            // Why the radio didn't deliver it, when it said.
            if (mine && m.status == "failed") m.failReason?.let { why ->
                Text(why, Modifier.padding(start = 8.dp, end = 8.dp, bottom = 4.dp).widthIn(max = 420.dp), fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

/**
 * A picture from a link preview. Moving GIFs play (up to a memory budget); everything else is drawn once.
 */
@Composable
private fun PreviewImage(bytes: ByteArray, modifier: Modifier) {
    val decoded = remember(bytes) {
        runCatching {
            val codec = org.jetbrains.skia.Codec.makeFromData(org.jetbrains.skia.Data.makeFromBytes(bytes))
            val info = codec.imageInfo
            val budget = (48_000_000L / maxOf(1L, info.width.toLong() * info.height * 4)).toInt().coerceIn(1, 150)
            if (codec.frameCount > 1 && budget > 1) (0 until minOf(codec.frameCount, budget)).map { i ->
                val bmp = org.jetbrains.skia.Bitmap(); bmp.allocPixels(info); codec.readPixels(bmp, i)
                bmp.asComposeImageBitmap() to codec.getFrameInfo(i).duration.coerceAtLeast(20)
            } else listOf(org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap() to 0)
        }.getOrNull()
    } ?: return
    var frame by remember(bytes) { mutableStateOf(0) }
    if (decoded.size > 1) LaunchedEffect(bytes) { while (true) { kotlinx.coroutines.delay(decoded[frame].second.toLong()); frame = (frame + 1) % decoded.size } }
    androidx.compose.foundation.Image(decoded[frame.coerceIn(0, decoded.lastIndex)].first, null, modifier.clip(RoundedCornerShape(8.dp)),
        contentScale = androidx.compose.ui.layout.ContentScale.FillWidth)
}

/** Which emoji this PC's emoji font can draw: found by probing Segoe UI Emoji for one emoji from each Unicode emoji version. */
object DesktopEmoji {
    val maxVersion: Float by lazy {
        runCatching {
            val face = org.jetbrains.skia.FontMgr.default.matchFamilyStyle("Segoe UI Emoji", org.jetbrains.skia.FontStyle.NORMAL) ?: return@runCatching 99f
            val singles = org.highbridge.app.ui.EmojiCatalog.all.filter { e -> e.emoji.codePoints().filter { it != 0xFE0F }.count() == 1L }
            val versions = singles.map { it.version }.distinct().sortedDescending()
            versions.firstOrNull { v -> singles.filter { it.version == v }.take(3).all { e -> face.getUTF32Glyph(e.emoji.codePointAt(0)) != 0.toShort() } } ?: 12f
        }.getOrDefault(99f)
    }
}
