// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui.screens

import org.highbridge.app.ui.tr

import org.highbridge.app.ui.toast
import androidx.compose.ui.input.key.*
import android.Manifest
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.FormatBold
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material3.LocalContentColor
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.foundation.border
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Badge
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import org.highbridge.app.HighbridgeApp
import org.highbridge.app.LocalNav
import org.highbridge.app.data.MessageEntity
import org.highbridge.app.ui.Dot
import org.highbridge.app.ui.EmptyState
import org.highbridge.app.ui.HbHeader
import org.highbridge.app.ui.ProtocolBadge
import org.highbridge.app.ui.SectionLabel
import org.highbridge.app.ui.theme.DisplayFont
import org.highbridge.app.ui.theme.StPaulMeshPalette
import org.highbridge.app.ui.theme.protocolColor
import org.highbridge.app.ui.timeAgo
import org.highbridge.core.media.VoiceIO
import org.highbridge.core.protocol.ConnectionState
import org.highbridge.core.protocol.ProtocolType
import java.io.File
import java.text.DateFormat
import java.util.Date

/**
 * A chat's title. A channel chat uses the name its radio lists now, else the one it last had ([remembered]), so a
 * radio that's away or still listing its channels doesn't turn it into "Channel 3".
 */
fun conversationTitle(conv: String, nodeNames: Map<String, String>, channelNames: Map<String, String>,
                      remembered: Map<String, String> = rememberedChannelTitles()): String {
    val parts = conv.split(':', limit = 3)
    return if (parts.getOrNull(1) == "ch") org.highbridge.core.protocol.ChannelTitles.title(conv, channelNames, remembered)
        ?: if (parts[2] == "0") (if (parts[0] == "MESHCORE") "Public" else "Primary channel") else "Channel ${parts[2]}"
    else nodeNames["${parts[0]}:${parts.getOrElse(2) { "" }}"] ?: parts.getOrElse(2) { "?" }
}

private fun rememberedChannelTitles(): Map<String, String> =
    runCatching { HighbridgeApp.instance.prefs.channelTitles.value }.getOrDefault(emptyMap())

@Composable
fun ChatsScreen(openDrawer: () -> Unit) {
    val app = HighbridgeApp.instance
    val nav = LocalNav.current
    val rows by app.db.dao().conversations().collectAsState(emptyList())
    val blockedSenders by app.prefs.blocked.collectAsState()
    val convs = rows.map { row ->
        if (!row.sentByMe && org.highbridge.app.ui.BlockList.key(row.protocol, row.lastSenderId) in blockedSenders)
            row.copy(lastText = "", lastFrom = "", unread = 0) else row
    }
    val nodes by app.db.dao().nodes().collectAsState(emptyList())
    val radios by app.radios.radios.collectAsState()
    val bridge = org.highbridge.feature.bridge.MeshBridgeService.current
    val names = nodes.associate { it.key to it.longName }
    val radioChannels by remember(radios) {
        if (radios.isEmpty()) kotlinx.coroutines.flow.flowOf(emptyList())
        else kotlinx.coroutines.flow.combine(radios.values.map { it.channels }) { lists -> lists.flatMap { it.toList() } }
    }.collectAsState(emptyList())
    val channelNames = radioChannels.associate { "${it.protocol.name}:ch:${it.index}" to it.name }
    val rememberedTitles by app.prefs.channelTitles.collectAsState()
    var newChat by remember { mutableStateOf(false) }
    val pinned by app.prefs.pinnedChats.collectAsState()
    val togglePin: (String) -> Unit = { k -> app.prefs.setPinnedChats(org.highbridge.app.ui.PinnedChats.toggle(app.prefs.pinnedChats.value, k)) }
    // Chats left with their messages kept stay off the list until a new message comes in.
    val left by app.prefs.leftChats.collectAsState()
    // Deleting or leaving runs here, not in the row, which goes away as soon as its chat does.
    val listScope = rememberCoroutineScope()

    Column(Modifier.fillMaxSize()) {
        // Your Maidenhead grid square (e.g. EN34kw), from the phone's location; it follows you as you move.
        val here by app.radios.myLocation.collectAsState()
        val grid = here?.let { org.highbridge.app.pro.Geo.maidenhead(it.first, it.second) }
        val noLocation = org.highbridge.app.ui.rememberLocationFix()
        HbHeader("Highbridge", (noLocation?.text ?: grid?.let { tr("Grid") + " $it" } ?: tr("Finding your grid square…")) +
            " · ${radios.size} radio${if (radios.size == 1) "" else "s"} connected", skyline = true, onSubtitle = noLocation?.fix, actions = {
            IconButton(onClick = { nav.navigate("search") }) { Icon(Icons.Filled.Search, "Search messages") }
        })
        Row(Modifier.fillMaxWidth().padding(end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (radios.isEmpty()) TextButton(onClick = { nav.navigate("connect") }) { Text(tr("Connect a radio")) }
                radios.values.forEach { r ->
                    val dev by r.deviceInfo.collectAsState()
                    Row(Modifier.border(1.dp, if (org.highbridge.app.ui.isDarkUi) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary, RoundedCornerShape(50)).clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surface).padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Dot(protocolColor(r.protocol)); Text("${r.protocol.shortTag} · ${dev?.substringAfter("· ")?.take(14) ?: "connected"}", fontSize = 12.sp)
                    }
                }
            }
            if (radios.isNotEmpty()) SmallFloatingActionButton(onClick = { newChat = true },
                containerColor = if (org.highbridge.app.ui.isDarkUi) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary) {
                Icon(Icons.Filled.Add, "New chat")
            }
        }
        if (bridge != null) {
            val st by bridge.stats.collectAsState()
            if (st.isRunning) Row(Modifier.padding(horizontal = 20.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primaryContainer)
                .clickable { nav.navigate("bridge") }.padding(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(tr("Bridge is on"), fontWeight = FontWeight.Bold)
                    Text("${st.activeMode.label} · ${st.forwardedCount} relayed", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (convs.isEmpty()) {
            EmptyState("No messages yet", if (radios.isEmpty()) "Connect a Meshtastic, MeshCore or RNode radio to start." else "Messages from your mesh will show up here.") {
                if (radios.isNotEmpty()) TextButton(onClick = { radios.keys.first().let { nav.navigate("chat/${Uri.encode("${it.name}:ch:0")}") } }) { Text(tr("Open the primary channel")) }
            }
        }
        // Which chats to list: all, only unread ones, only channels or only direct messages.
        val filter by app.prefs.chatFilter.collectAsState()
        val unreadTotal = convs.sumOf { it.unread }
        if (convs.isNotEmpty()) androidx.compose.foundation.lazy.LazyRow(contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(listOf("ALL" to tr("All"), "UNREAD" to (tr("Unread") + if (unreadTotal > 0) " ($unreadTotal)" else ""), "CHANNELS" to tr("Channels"), "DIRECT" to tr("Direct"))) { (k, label) ->
                androidx.compose.material3.FilterChip(filter == k, { app.prefs.setChatFilter(k) }, { Text(label, fontWeight = FontWeight.Bold) },
                    shape = RoundedCornerShape(5.dp),
                    colors = androidx.compose.material3.FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.secondary,
                        selectedLabelColor = MaterialTheme.colorScheme.onSecondary))
            }
        }
        Box(Modifier.weight(1f)) {
            LazyColumn {
                fun keep(conv: String, unread: Int) = org.highbridge.app.ui.ChatFilter.keep(filter, conv, unread)
                val shown = convs.filter { keep(it.conversation, it.unread) && org.highbridge.app.ui.ChatRemoval.shown(left, it.conversation, it.lastTime) }
                val byConv = convs.associateBy { it.conversation }
                val pinnedHere = org.highbridge.app.ui.PinnedChats.order(convs.map { it.conversation } + channelNames.keys, pinned)
                    .filter { it in pinned && keep(it, byConv[it]?.unread ?: 0) && org.highbridge.app.ui.ChatRemoval.shown(left, it, byConv[it]?.lastTime ?: 0L) }
                val (channels, dms) = shown.filterNot { it.conversation in pinned }.partition { it.conversation.split(':')[1] == "ch" }
                // Every channel on a connected radio shows here, even before its first message.
                val quiet = channelNames.keys.filter { k -> k !in pinned && channels.none { it.conversation == k } && keep(k, 0) }.sorted()
                if (filter != "ALL" && pinnedHere.isEmpty() && channels.isEmpty() && dms.isEmpty() && quiet.isEmpty()) item {
                    Text(tr(if (filter == "UNREAD") "Nothing unread." else "No chats here yet."), Modifier.padding(20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (pinnedHere.isNotEmpty()) item { SectionLabel(tr("Pinned")) }
                items(pinnedHere) { k ->
                    val c = byConv[k]
                    val isCh = k.split(':')[1] == "ch"
                    ConversationRow(k, conversationTitle(k, names, channelNames, rememberedTitles),
                        c?.let { if (isCh) "${it.lastFrom}: ${it.lastText}" else it.lastText } ?: "No messages yet", c?.lastTime ?: 0L, c?.unread ?: 0, true, k in channelNames, listScope) { togglePin(k) }
                }
                if (channels.isNotEmpty() || quiet.isNotEmpty()) item { SectionLabel(tr("Channels")) }
                items(channels) { c -> ConversationRow(c.conversation, conversationTitle(c.conversation, names, channelNames, rememberedTitles), "${c.lastFrom}: ${c.lastText}", c.lastTime, c.unread, false, c.conversation in channelNames, listScope) { togglePin(c.conversation) } }
                items(quiet) { k -> ConversationRow(k, conversationTitle(k, names, channelNames, rememberedTitles), "No messages yet", 0L, 0, false, true, listScope) { togglePin(k) } }
                if (dms.isNotEmpty()) item { SectionLabel(tr("Direct messages")) }
                items(dms) { c -> ConversationRow(c.conversation, conversationTitle(c.conversation, names, channelNames, rememberedTitles), c.lastText, c.lastTime, c.unread, false, false, listScope) { togglePin(c.conversation) } }
            }
        }
    }
    if (newChat) NewChatDialog(onDismiss = { newChat = false })
}

/**
 * One chat in the list. Press and hold to pin it, mark it read or unread, delete it or leave it (with or without its
 * messages). [onRadio] is true for a channel on a connected radio.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ConversationRow(conv: String, title: String, preview: String, time: Long, unread: Int, isPinned: Boolean, onRadio: Boolean,
                            listScope: kotlinx.coroutines.CoroutineScope, onTogglePin: () -> Unit) {
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val rowScope = rememberCoroutineScope()
    val proto = runCatching { ProtocolType.valueOf(conv.substringBefore(':')) }.getOrDefault(ProtocolType.MESHTASTIC)
    val isChannel = conv.split(':')[1] == "ch"
    var menu by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<org.highbridge.app.ui.ChatRemoval.Choice?>(null) }
    val removal = org.highbridge.app.ui.ChatRemoval
    fun carryOut(choice: org.highbridge.app.ui.ChatRemoval.Choice) {
        listScope.launch {
            HighbridgeApp.instance.radios.removeChat(conv, choice, onRadio)
                .onSuccess { ctx.toast(removal.doneText(choice, conv, onRadio, title), long = choice == org.highbridge.app.ui.ChatRemoval.Choice.LEAVE_KEEP && !removal.leavesRadio(conv, onRadio)) }
                .onFailure { ctx.toast(it.message, long = true) }
        }
    }
    Box {
        androidx.compose.material3.DropdownMenu(menu, { menu = false }) {
            androidx.compose.material3.DropdownMenuItem(text = { Text(if (isPinned) tr("Unpin") else tr("Pin to top")) }, onClick = { menu = false; onTogglePin() })
            if (time > 0) androidx.compose.material3.DropdownMenuItem(text = { Text(tr(if (unread > 0) "Mark as read" else "Mark as unread")) }, onClick = {
                menu = false
                rowScope.launch { HighbridgeApp.instance.db.dao().let { d -> if (unread > 0) d.markRead(conv) else d.markUnread(conv) } }
            })
            val choices = removal.choices(conv, onRadio, time > 0)
            if (choices.isNotEmpty()) HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            choices.forEach { c ->
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text(removal.label(c, conv, onRadio), color = if (c == org.highbridge.app.ui.ChatRemoval.Choice.LEAVE_KEEP) androidx.compose.ui.graphics.Color.Unspecified else MaterialTheme.colorScheme.error) },
                    onClick = { menu = false; if (removal.confirmTitle(c, conv, onRadio, title) != null) confirm = c else carryOut(c) })
            }
        }
        confirm?.let { c ->
            org.highbridge.app.ui.HbAlertDialog(onDismissRequest = { confirm = null },
                title = { Text(removal.confirmTitle(c, conv, onRadio, title).orEmpty()) },
                text = { Text(removal.confirmText(c, conv, onRadio)) },
                confirmButton = { TextButton(onClick = { confirm = null; carryOut(c) }) {
                    Text(removal.confirmButton(c), color = if (c == org.highbridge.app.ui.ChatRemoval.Choice.LEAVE_KEEP) androidx.compose.ui.graphics.Color.Unspecified else MaterialTheme.colorScheme.error)
                } },
                dismissButton = { TextButton(onClick = { confirm = null }) { Text(tr("Cancel")) } })
        }
    Row(Modifier.fillMaxWidth().combinedClickable(onLongClick = { menu = true }, onLongClickLabel = tr("Chat options")) { nav.navigate("chat/${Uri.encode(conv)}") }
        .padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).clip(if (isChannel) RoundedCornerShape(12.dp) else CircleShape).background(if (isChannel) protocolColor(proto) else MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center) {
            if (isChannel) {
                val symbol = when (proto.name) {
                    "MESHTASTIC" -> Icons.Filled.CellTower
                    "MESHCORE" -> Icons.Filled.Hub
                    "APRS" -> Icons.Filled.Radio
                    else -> Icons.Filled.Sensors
                }
                Icon(symbol, null, tint = MaterialTheme.colorScheme.background)
            } else Text(title.split(' ').mapNotNull { it.firstOrNull()?.uppercase() }.take(2).joinToString(""), fontFamily = DisplayFont,
                fontWeight = FontWeight.Bold, color = protocolColor(proto))
        }
        Column(Modifier.weight(1f)) {
            Row { Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(if (time > 0) timeAgo(time) else "", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ProtocolBadge(proto)
                Text(preview, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (isPinned) Icon(Icons.Filled.PushPin, tr("Pinned"), Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        if (unread > 0) Badge(containerColor = StPaulMeshPalette.Gold, contentColor = StPaulMeshPalette.Ink) { Text("$unread") }
    }
    }
    HorizontalDivider(Modifier.padding(start = 76.dp), color = MaterialTheme.colorScheme.outline)
}

@Composable
fun ChatScreen(conversation: String) {
    val app = HighbridgeApp.instance
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val msgs by app.db.dao().messages(conversation).collectAsState(emptyList())
    val nodes by app.db.dao().nodes().collectAsState(emptyList())
    val radios by app.radios.radios.collectAsState()
    val target = remember(conversation) { app.radios.parse(conversation) }
    val radio = radios[target.protocol]
    val chName = radio?.channels?.collectAsState()?.value?.firstOrNull { it.index == target.channel }?.name
    val title = conversationTitle(conversation, nodes.associate { it.key to it.longName }, if (chName != null) mapOf(conversation to chName) else emptyMap())
    val opts by app.prefs.chatOptions.collectAsState()
    var fmtBar by remember { mutableStateOf(false) }
    var text by remember(conversation) { mutableStateOf(if (app.prefs.chatOptions.value.drafts) app.prefs.draft(conversation) else "") }
    val latestText by androidx.compose.runtime.rememberUpdatedState(text)
    DisposableEffect(conversation) { onDispose { if (app.prefs.chatOptions.value.drafts) app.prefs.setDraft(conversation, latestText) } }
    val composerFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    val view = androidx.compose.ui.platform.LocalView.current
    DisposableEffect(opts.keepScreenOn) { view.keepScreenOn = opts.keepScreenOn; onDispose { view.keepScreenOn = false } }
    var replyTo by remember { mutableStateOf<MessageEntity?>(null) }
    var actionsFor by remember { mutableStateOf<MessageEntity?>(null) }
    var quick by remember { mutableStateOf(false) }
    val blocked by app.prefs.blocked.collectAsState()
    val shown = remember(msgs, blocked) { msgs.filter { !it.emoji && (it.outgoing || org.highbridge.app.ui.BlockList.key(it.protocol, it.fromId) !in blocked) } }
    val linkPreviews by app.prefs.linkPreviews.collectAsState()
    val metric by app.prefs.metric.collectAsState()
    val here by app.radios.myLocation.collectAsState()
    val repeaterNames = remember(nodes, target.protocol) {
        nodes.filter { it.protocol == ProtocolType.MESHCORE.name && it.id.length >= 2 && !it.id.startsWith("name:") }.associate { it.id.lowercase() to it.longName.ifBlank { it.shortName } }
    }
    val mtNames = remember(nodes) { nodes.filter { it.protocol == ProtocolType.MESHTASTIC.name }.associate { it.id.lowercase() to it.longName.ifBlank { it.shortName } } }
    val nameOfHop: (String) -> String? = { h -> repeaterNames.entries.firstOrNull { it.key.startsWith(h.lowercase()) }?.value }
    // Quotes and reactions come only from people who aren't blocked.
    val byPacket = remember(msgs, blocked) {
        org.highbridge.app.ui.BlockList.quotable(msgs, blocked, { it.packetId }) { if (it.outgoing) null else org.highbridge.app.ui.BlockList.key(it.protocol, it.fromId) }
    }
    val reactions = remember(byPacket) { byPacket.values.filter { it.emoji && it.replyTo != null }.groupBy { it.replyTo!! } }
    var recording by remember { mutableStateOf(false) }
    var morseOn by remember { mutableStateOf(false) }
    // Morse from the phone's buttons (Settings › Phone buttons) opens the Morse key and types into this chat.
    val buttonMorse = remember { kotlinx.coroutines.channels.Channel<org.highbridge.app.ui.MorseElement>(kotlinx.coroutines.channels.Channel.UNLIMITED) }
    androidx.compose.runtime.DisposableEffect(Unit) {
        org.highbridge.app.ui.PhoneButtons.listeners.incrementAndGet()
        onDispose { org.highbridge.app.ui.PhoneButtons.listeners.decrementAndGet() }
    }
    LaunchedEffect(Unit) { for (e in org.highbridge.app.ui.PhoneButtons.elements) { morseOn = true; buttonMorse.send(e) } }
    androidx.activity.compose.BackHandler(enabled = morseOn) { morseOn = false }
    val suggestOn by app.prefs.suggestWords.collectAsState()
    var predictor by remember { mutableStateOf<org.highbridge.app.pro.WordPredictor?>(null) }
    var learned by remember { mutableStateOf(0) }
    var names by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(suggestOn) {
        if (suggestOn && predictor == null) {
            predictor = ChatPredictor.get(app)
            names = app.db.dao().nodesNow().flatMap { listOf(it.longName, it.shortName) }.filter { it.isNotBlank() && !it.contains(' ') }
        }
    }
    var live by remember { mutableStateOf(false) }
    var level by remember { mutableStateOf(0f) }
    // Sending what people write needs the Terms of Use once (receiving and SOS never do).
    val termsGate = org.highbridge.app.ui.rememberTermsGate()
    // The microphone only records while this chat is on screen: leaving it, locking the phone or switching apps stops
    // a voice note or live talk at once (and leaving the screen cancels it outright).
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) { recording = false }
    var photoToSend by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var reportFor by remember { mutableStateOf<MessageEntity?>(null) }
    val progress = remember { mutableStateMapOf<Int, Pair<Int, Int>>() }
    val list = rememberLazyListState()

    DisposableEffect(conversation) { app.radios.openConversation = conversation; app.radios.clearNotification(conversation); onDispose { app.radios.openConversation = null } }
    var bell by remember { mutableStateOf(false) }
    var notifyLevel by remember(conversation) { mutableStateOf(app.prefs.notifyLevel(conversation)) }
    var opened by remember(conversation) { mutableStateOf(false) }
    LaunchedEffect(shown.size) {
        if (!opened && shown.isNotEmpty()) {
            // First look: the oldest unread message when asked for, otherwise the newest (item 0 is a spacer).
            val first = if (opts.firstUnread) shown.indexOfFirst { !it.read && !it.outgoing } else -1
            list.scrollToItem(if (first >= 0) first + 1 else shown.size)
            opened = true
        } else if (shown.isNotEmpty()) list.animateScrollToItem(shown.size)
        app.db.dao().markRead(conversation)
    }
    LaunchedEffect(conversation) { if (opts.focusComposer) { kotlinx.coroutines.delay(150); runCatching { composerFocus.requestFocus() } } }
    LaunchedEffect(Unit) { app.radios.media.progress.collect { progress[it.transferId] = it.done to it.total } }

    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            // Decoded only; nothing is sent until the preview below is confirmed. The photo is re-encoded small for LoRa,
            // which leaves its EXIF data (camera, time, GPS position) behind.
            runCatching {
                if (Build.VERSION.SDK_INT >= 28) ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { d, _, _ -> d.isMutableRequired = true }
                else ctx.contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it) }
            }.onSuccess { photoToSend = it }.onFailure { ctx.toast(it.message, long = true) }
        }
    }
    val micPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        app.prefs.setPermRefused("mic", !ok)
        if (!ok) ctx.toast(tr("Voice messages and live talk need the microphone. Everything else works without it; you can allow it in Android's settings."), long = true)
    }

    val maxBytes = radio?.maxPayloadBytes ?: 200
    fun sendDraft() {
        if (radio == null || recording || text.isBlank()) return
        termsGate {
            val t = text.trim(); text = ""
            predictor?.learn(t, 2.0); learned++
            val rt = replyTo?.packetId; replyTo = null
            scope.launch { app.radios.sendText(conversation, t, replyTo = rt).onFailure { ctx.toast(it.message, long = true) } }
        }
    }
    val left = maxBytes - text.toByteArray().size
    val stateLabel = when (val s = radio?.connectionState?.collectAsState()?.value) {
        is ConnectionState.Connected -> "${target.protocol.shortTag} · ${if (target.toNodeId == null) "channel ${target.channel}" else "direct message"}"
        null -> "Not connected"
        else -> s.toString()
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        HbHeader(title, stateLabel, onBack = { nav.popBackStack() }, skyline = true, actions = {
            Box {
                IconButton(onClick = { bell = true }) {
                    Icon(when (notifyLevel) { "NONE" -> Icons.Filled.NotificationsOff; "MENTIONS" -> Icons.Filled.AlternateEmail; else -> Icons.Filled.Notifications },
                        tr("Notifications for this chat"))
                }
                org.highbridge.app.ui.HbDropdownMenu(bell, { bell = false }) {
                    val isCh = org.highbridge.app.data.NotifySettings.isChannel(conversation)
                    val explicit = app.prefs.notifyLevelSet(conversation)
                    (listOf("ALL" to "Every message") + (if (isCh) listOf("MENTIONS" to "Only when someone @mentions me") else emptyList()) +
                        listOf("NONE" to "Off (SOS still alerts)", "DEFAULT" to "Use my default")).forEach { (k, label) ->
                        val chosen = if (k == "DEFAULT") explicit == null else explicit == k
                        androidx.compose.material3.DropdownMenuItem({ Text((if (chosen) "✓ " else "") + tr(label)) },
                            { app.prefs.setNotifyLevel(conversation, k); notifyLevel = app.prefs.notifyLevel(conversation); bell = false })
                    }
                    androidx.compose.material3.HorizontalDivider()
                    androidx.compose.material3.DropdownMenuItem({ Text(tr("Sound and more…")) },
                        { bell = false; nav.navigate("notifications") })
                }
            }
            if (target.toNodeId == null) ChannelActions(target.protocol, target.channel, title)
        })
        LazyColumn(Modifier.weight(1f).padding(horizontal = 12.dp), state = list, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { org.highbridge.app.ui.Gap(8) }
            items(shown, key = { it.rowId }) { m ->
                org.highbridge.app.ui.SwipeToReply(!m.emoji, onReply = { replyTo = m; runCatching { composerFocus.requestFocus() } }) {
                MessageBubble(m, progress, reactions[m.packetId].orEmpty(), m.replyTo?.let { byPacket[it] }, !m.outgoing && app.radios.mentionsMe(m.text),
                    if (m.outgoing) null else opts.routeNote(m.hops, m.pathBytes, org.highbridge.app.ui.RelayName.label(m.relay, mtNames)),
                    inside = { if (m.mediaType == null) org.highbridge.app.ui.CodeWordLine(m.text, app.prefs::checkup)
                        if (m.mediaType == null) org.highbridge.app.ui.MessagePreviews(m.text, linkPreviews, here, metric,
                        onShowOnMap = { la, lo -> org.highbridge.app.ui.MapFocus.show(la, lo, m.fromName.substringBefore(" · ")); nav.navigate("map") },
                        onOpen = { u -> runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(u))) } },
                        image = { b, mod -> PreviewImage(b, mod) }) },
                    below = { org.highbridge.app.ui.HeardRepeatsChip(m.repeats, m.outgoing, nameOfHop) }) { actionsFor = m }
                }
            }
        }
        replyTo?.let { q ->
            Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(12.dp, 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Replying to ${q.fromName}: ${q.text}", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
                TextButton(onClick = { replyTo = null }) { Text(tr("Cancel")) }
            }
        }
        if (quick) Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(QUICK_REPLIES) { q -> androidx.compose.material3.AssistChip({ quick = false; termsGate { scope.launch { app.radios.sendText(conversation, q).onFailure { ctx.toast(it.message, long = true) } } } }, { Text(q) }) }
            }
        }
        val suggestions = remember(text, predictor, learned, names) {
            if (!suggestOn || recording) emptyList() else predictor?.suggest(text, names).orEmpty()
        }
        if (suggestions.isNotEmpty()) Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            suggestions.forEach { w ->
                androidx.compose.material3.SuggestionChip({ predictor?.apply(text, w)?.let { if (it.toByteArray().size <= maxBytes) text = it } }, { Text(w, maxLines = 1) })
            }
        }
        val mentionNames = remember(nodes, target.protocol) { nodes.filter { it.protocol == target.protocol.name }.map { it.longName } }
        org.highbridge.app.ui.MentionChips(text, mentionNames, Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 8.dp)) { t ->
            if (t.toByteArray().size <= maxBytes) text = t
        }
        if (morseOn) org.highbridge.app.ui.MorseKeyPanel(
            onText = { add -> val next = if (add == " " && (text.isEmpty() || text.endsWith(" "))) text else text + add; if (next.toByteArray().size <= maxBytes) text = next },
            onBackspace = { text = text.dropLast(1) },
            onClose = { morseOn = false }, incoming = buttonMorse)
        Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            var more by remember { mutableStateOf(false) }
            var field by remember(conversation) { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(text, androidx.compose.ui.text.TextRange(text.length))) }
            if (field.text != text) field = androidx.compose.ui.text.input.TextFieldValue(text, androidx.compose.ui.text.TextRange(text.length))
            Box {
                IconButton(onClick = { more = true }, enabled = radio != null && !recording) {
                    Icon(if (live) Icons.Filled.RecordVoiceOver else Icons.Filled.Add, "More: quick replies, photo, live talk",
                        tint = if (live) MaterialTheme.colorScheme.tertiary else LocalContentColor.current)
                }
                org.highbridge.app.ui.HbDropdownMenu(more, { more = false }) {
                    androidx.compose.material3.DropdownMenuItem({ Text(tr("Quick replies")) }, { more = false; quick = !quick }, leadingIcon = { Icon(Icons.Filled.Bolt, null) })
                    androidx.compose.material3.DropdownMenuItem({ Text((if (morseOn) "✓ " else "") + tr("Morse key")) }, { more = false; morseOn = !morseOn },
                        leadingIcon = { Icon(Icons.Filled.Keyboard, null) })
                    androidx.compose.material3.DropdownMenuItem({ Text((if (fmtBar) "✓ " else "") + tr("Bold, italic and more")) }, { more = false; fmtBar = !fmtBar },
                        leadingIcon = { Icon(Icons.Filled.FormatBold, null) })
                    if (target.protocol != ProtocolType.RETICULUM && target.protocol != ProtocolType.APRS) {
                        androidx.compose.material3.DropdownMenuItem({ Text(tr("Photo")) }, { more = false; termsGate { pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) } },
                            leadingIcon = { Icon(Icons.Filled.Image, null) })
                        androidx.compose.material3.DropdownMenuItem({ Text((if (live) "✓ " else "") + tr("Live talk")) }, {
                            more = false; live = !live
                            ctx.toast(tr(if (live) "Live talk on: the mic button now streams as you speak. Best on fast presets." else "Live talk off: the mic button records a voice message."), long = true)
                        }, leadingIcon = { Icon(Icons.Filled.RecordVoiceOver, null) })
                    }
                }
            }
            Column(Modifier.weight(1f)) {
                if (fmtBar) Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    listOf(org.highbridge.app.ui.MessageFormat.Style.BOLD to "Bold", org.highbridge.app.ui.MessageFormat.Style.ITALIC to "Italic",
                        org.highbridge.app.ui.MessageFormat.Style.STRIKE to "Strikethrough", org.highbridge.app.ui.MessageFormat.Style.CODE to "Code").forEach { (st, label) ->
                        TextButton(onClick = {
                            val v = org.highbridge.app.ui.MessageFormat.toggle(field, st)
                            if (v.text.toByteArray().size <= maxBytes) { field = v; text = v.text }
                            runCatching { composerFocus.requestFocus() }
                        }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp)) {
                            Text(when (st) { org.highbridge.app.ui.MessageFormat.Style.BOLD -> "B"; org.highbridge.app.ui.MessageFormat.Style.ITALIC -> "I"
                                org.highbridge.app.ui.MessageFormat.Style.STRIKE -> "S"; else -> "</>" },
                                Modifier.semantics { contentDescription = tr(label) },
                                fontWeight = if (st == org.highbridge.app.ui.MessageFormat.Style.BOLD) FontWeight.Bold else null,
                                fontStyle = if (st == org.highbridge.app.ui.MessageFormat.Style.ITALIC) androidx.compose.ui.text.font.FontStyle.Italic else null,
                                textDecoration = if (st == org.highbridge.app.ui.MessageFormat.Style.STRIKE) androidx.compose.ui.text.style.TextDecoration.LineThrough else null,
                                fontFamily = if (st == org.highbridge.app.ui.MessageFormat.Style.CODE) androidx.compose.ui.text.font.FontFamily.Monospace else null)
                        }
                    }
                }
                OutlinedTextField(field, { v -> if (v.text.toByteArray().size <= maxBytes) { field = v; text = v.text } }, Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRequester(composerFocus)
                    .onPreviewKeyEvent { e ->
                        if (e.type != KeyEventType.KeyDown || recording) return@onPreviewKeyEvent false
                        val command = e.isCtrlPressed || e.isMetaPressed
                        if (command && (e.key == Key.B || e.key == Key.I)) {
                            val style = if (e.key == Key.B) org.highbridge.app.ui.MessageFormat.Style.BOLD else org.highbridge.app.ui.MessageFormat.Style.ITALIC
                            val v = org.highbridge.app.ui.MessageFormat.toggle(field, style)
                            if (v.text.toByteArray().size <= maxBytes) { field = v; text = v.text }
                            true
                        } else if (command && e.key == Key.Enter && !e.isShiftPressed && radio != null && text.isNotBlank()) {
                            if (e.nativeKeyEvent.repeatCount == 0) sendDraft()
                            true
                        } else false
                    },
                    placeholder = { Text(if (recording && live) tr("Live — talking… tap stop to end") else if (recording) tr("Recording… tap stop to send") else "Message $title") }, enabled = !recording, maxLines = 4)
                Text("$left bytes left", Modifier.align(Alignment.End), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (text.isBlank()) {
                IconButton(onClick = {
                    if (recording) { recording = false; return@IconButton }
                    if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                        if ("mic" in app.prefs.permsRefused.value) { ctx.toast(tr("Voice messages and live talk need the microphone. Everything else works without it; you can allow it in Android's settings."), long = true); org.highbridge.app.ui.Perms.openAppSettings(ctx) }
                        else micPerm.launch(Manifest.permission.RECORD_AUDIO)
                        return@IconButton
                    }
                    if (!org.highbridge.app.ui.Terms.accepted(app.prefs)) { termsGate { ctx.toast(tr("Thanks. Tap the microphone again to record.")) }; return@IconButton }
                    recording = true
                    if (live) scope.launch {
                        // Live push-to-talk: one second at a time, played on the other end as it arrives.
                        val session = (1..255).random(); var seq = 0
                        val mine = ArrayList<Short>()
                        runCatching {
                            VoiceIO.stream({ !recording }, onLevel = { level = it }) { block ->
                                mine.addAll(block.toList())
                                app.radios.sendLiveBlock(conversation, session, seq++ and 0xFF, block).onFailure { recording = false; ctx.toast(it.message, long = true) }
                            }
                        }.onFailure { ctx.toast(it.message, long = true) }
                        recording = false
                        app.radios.saveLiveSent(conversation, mine.toShortArray())
                    } else scope.launch {
                        val pcm = VoiceIO.record({ !recording }) { level = it }
                        recording = false
                        if (pcm.size > VoiceIO.SAMPLE_RATE / 2) app.radios.sendVoice(conversation, pcm).onFailure { ctx.toast(it.message, long = true) }
                    }
                }, enabled = radio != null && target.protocol != ProtocolType.RETICULUM && target.protocol != ProtocolType.APRS) { Icon(if (recording) Icons.Filled.Stop else Icons.Filled.Mic,
                    tr(when { recording && live -> "Stop live talk"; recording -> "Stop and send"; live -> "Tap to start live talk"; else -> "Tap to record a voice message" })) }
            } else {
                IconButton(onClick = {
                    sendDraft()
                }, enabled = radio != null) { Icon(Icons.AutoMirrored.Filled.Send, "Send") }
            }
        }
        if (recording) {
            // Unmistakable while the microphone is on: what's happening, where it goes, and a big Stop.
            Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.errorContainer).padding(12.dp, 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Mic, null, tint = MaterialTheme.colorScheme.error)
                Text(if (live) tr("LIVE: your voice is being broadcast to %s as you speak").format(title) else tr("Recording a voice message for %s (up to 20 s). Nothing is sent until you stop.").format(title),
                    Modifier.weight(1f).padding(horizontal = 8.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onErrorContainer)
                androidx.compose.material3.Button(onClick = { recording = false }, colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text(tr("Stop")) }
            }
            LinearProgressIndicator(progress = { level }, Modifier.fillMaxWidth())
        }
    }
    val recentEmoji by app.prefs.recentEmoji.collectAsState()
    var pickEmojiFor by remember { mutableStateOf<MessageEntity?>(null) }
    fun react(m: MessageEntity, e: String) {
        termsGate {
            app.prefs.useEmoji(e)
            scope.launch { app.radios.sendText(conversation, e, replyTo = m.packetId, emoji = true).onFailure { ctx.toast(it.message, long = true) } }
        }
    }
    pickEmojiFor?.let { m ->
        val paint = remember { android.graphics.Paint() }
        org.highbridge.app.ui.EmojiPickerDialog(recentEmoji, onPick = { e -> pickEmojiFor = null; react(m, e) }, onDismiss = { pickEmojiFor = null },
            supported = { e -> paint.hasGlyph(e.emoji) })
    }
    photoToSend?.let { bmp ->
        // Preview and confirm: shows where it goes before anything is sent.
        val public = target.toNodeId == null
        org.highbridge.app.ui.HbAlertDialog(onDismissRequest = { photoToSend = null },
            title = { Text(tr("Send this photo to %s?").format(title)) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.foundation.Image(bmp.asImageBitmap(), null, Modifier.fillMaxWidth().heightIn(max = 240.dp))
                Text(tr(if (public) "This is a channel: everyone on it can see the photo, and a bridge may pass it to other networks." else "Only this person receives it, but radio traffic can be overheard."),
                    fontSize = 13.sp)
                Text(tr("It is shrunk to a small picture for LoRa, and its hidden details (camera, time, location) are removed."), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } },
            confirmButton = { androidx.compose.material3.Button(onClick = {
                photoToSend = null
                scope.launch { app.radios.sendPhoto(conversation, bmp).onFailure { ctx.toast(it.message, long = true) } }
            }) { Text(tr("Send")) } },
            dismissButton = { TextButton(onClick = { photoToSend = null }) { Text(tr("Cancel")) } })
    }
    reportFor?.let { m ->
        org.highbridge.app.ui.ReportDialog(m.protocol, m.fromId, m.fromName, messageText = if (m.mediaType == null) m.text else null, messageTimeMs = m.timeMs,
            onBlock = if (m.fromId.isNotBlank()) ({ app.radios.block(m.protocol, m.fromId) }) else null, onDismiss = { reportFor = null })
    }
    actionsFor?.let { m ->
        val clip = androidx.compose.ui.platform.LocalClipboardManager.current
        val canReact = radio != null && !m.packetId.startsWith("pending") && target.protocol != ProtocolType.APRS
        org.highbridge.app.ui.HbAlertDialog(onDismissRequest = { actionsFor = null },
            title = { Text(m.text, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 15.sp) },
            text = { Column {
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                    (recentEmoji + REACTIONS).distinct().take(5).forEach { e -> TextButton(onClick = { actionsFor = null; react(m, e) }, enabled = canReact,
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(4.dp)) { Text(e, fontSize = 20.sp) } }
                    TextButton(onClick = { actionsFor = null; pickEmojiFor = m }, enabled = canReact) { Text("+ " + tr("More"), fontSize = 14.sp) }
                }
                if (!m.outgoing && target.protocol != ProtocolType.APRS && target.protocol != ProtocolType.RETICULUM && m.fromId.isNotBlank()) TextButton(onClick = {
                    actionsFor = null
                    scope.launch {
                        val r = app.radios.radio(target.protocol)?.requestTraceroute(m.fromId) ?: Result.failure(IllegalStateException(tr("Connect the radio first")))
                        ctx.toast(r.exceptionOrNull()?.message ?: tr("Traceroute sent. The route shows in the sender's details when it comes back."), long = true)
                    }
                }, enabled = radio != null) { Text(tr("Traceroute to") + " " + m.fromName.substringBefore(" · ")) }
                TextButton(onClick = { replyTo = m; actionsFor = null }) { Text(tr("Reply")) }
                if (!m.outgoing && target.toNodeId == null) TextButton(onClick = {
                    val tag = "@[${m.fromName.substringBefore(" · ")}] "
                    if (text.toByteArray().size + tag.toByteArray().size <= maxBytes) text = tag + text
                    actionsFor = null
                }) { Text(tr("Mention") + " " + m.fromName.substringBefore(" · ")) }
                TextButton(onClick = { clip.setText(androidx.compose.ui.text.AnnotatedString(m.text)); actionsFor = null }) { Text(tr("Copy text")) }
                if (!m.outgoing && m.fromId.isNotBlank() && m.fromId != "me") TextButton(onClick = {
                    actionsFor = null
                    app.radios.block(m.protocol, m.fromId)
                    ctx.toast(tr("Blocked. Unblock in Settings › Blocked senders."), long = true)
                }) { Text(tr("Block") + " " + m.fromName.substringBefore(" · "), color = MaterialTheme.colorScheme.error) }
                if (!m.outgoing && m.fromId != "me") TextButton(onClick = { actionsFor = null; reportFor = m }) {
                    Text(tr("Report"), color = MaterialTheme.colorScheme.error) }
                if (m.status == 3) TextButton(onClick = { actionsFor = null; scope.launch {
                    app.db.dao().deleteMessage(m.rowId); app.radios.sendText(conversation, m.text, m.replyTo).onFailure { ctx.toast(it.message, long = true) } } }) { Text(tr("Send again")) }
                // MeshCore keeps trying a direct message until a receipt comes back; this stops it early.
                if (m.outgoing && (m.status == 0 || m.status == 1) && target.protocol == ProtocolType.MESHCORE && target.toNodeId != null) TextButton(onClick = {
                    actionsFor = null
                    val ok = app.radios.meshcore?.stopRetrying(m.packetId) == true
                    ctx.toast(tr(if (ok) "Stopped trying to deliver it" else "It isn't being tried any more"))
                }) { Text(tr("Stop trying")) }
                TextButton(onClick = { actionsFor = null; scope.launch { app.db.dao().deleteMessage(m.rowId) } }) { Text(tr(if (m.outgoing) "Delete from this phone" else "Hide (delete from this phone)")) }
            } },
            confirmButton = { TextButton(onClick = { actionsFor = null }) { Text(tr("Close")) } })
    }
}

private val REACTIONS = listOf("👍", "❤️", "😂", "😮", "🙏", "✅")
private val QUICK_REPLIES = listOf("OK", "Copy that", "On my way", "Where are you?", "Running late", "Need help", "All good here", "Signing off")

@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun MessageBubble(m: MessageEntity, progress: Map<Int, Pair<Int, Int>>, reactions: List<MessageEntity>, quoted: MessageEntity?, mentionsMe: Boolean,
                          route: String? = null, inside: @Composable () -> Unit = {}, below: @Composable () -> Unit = {}, onLongPress: () -> Unit) {
    val mine = m.outgoing
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
        if (!mine) Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(m.fromName, fontWeight = FontWeight.Bold, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
            if (m.viaBridge) Text(tr("via bridge"), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            m.snr?.let { Text("SNR %.1f".format(it), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            route?.let { Text(it, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Column(Modifier.widthIn(max = 300.dp).clip(RoundedCornerShape(if (mine) 12.dp else 4.dp, if (mine) 4.dp else 12.dp, 12.dp, 12.dp))
            .background(if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
            .then(if (mentionsMe) Modifier.border(2.dp, MaterialTheme.colorScheme.tertiary, RoundedCornerShape(4.dp, 12.dp, 12.dp, 12.dp)) else Modifier)
            .combinedClickable(onClick = {}, onLongClick = onLongPress).padding(10.dp)) {
            quoted?.let { q ->
                Text("↪ ${q.fromName}: ${q.text}", Modifier.padding(bottom = 4.dp), fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            when (m.mediaType) {
                "IMAGE_WEBP" -> m.mediaPath?.let { path ->
                    val bmp = remember(path) { BitmapFactory.decodeFile(path) }
                    if (bmp != null) Image(bmp.asImageBitmap(), "Photo", Modifier.size(220.dp, 165.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop)
                    Text(m.text, fontSize = 12.sp)
                }
                "VOICE_CODEC2" -> Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { m.mediaPath?.let { p -> scope.launch { VoiceIO.play(wavToPcm(File(p).readBytes())) } } }) { Icon(Icons.Filled.PlayArrow, "Play voice message") }
                    Text(m.text)
                }
                else -> Text(remember(m.text) { org.highbridge.app.ui.MessageFormat.format(m.text) }, style = MaterialTheme.typography.bodyLarge)
            }
            inside()
            if (mine && m.packetId.startsWith("media-out-")) m.packetId.removePrefix("media-out-").toIntOrNull()?.let { id ->
                progress[id]?.let { (d, t) -> if (d < t) { LinearProgressIndicator(progress = { d / t.toFloat() }, Modifier.fillMaxWidth().padding(top = 6.dp)); Text("Sending $d of $t chunks", fontSize = 11.sp) } }
            }
        }
        if (reactions.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            reactions.groupBy { it.text }.forEach { (e, who) ->
                Text("$e ${if (who.size > 1) who.size else ""}".trim(), Modifier.clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(6.dp, 2.dp), fontSize = 13.sp)
            }
        }
        below()
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            val full = HighbridgeApp.instance.prefs.chatOptions.collectAsState().value.fullTimestamps
            Text((if (full) DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) else DateFormat.getTimeInstance(DateFormat.SHORT)).format(Date(m.timeMs)),
                fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (mine) Icon(when (m.status) { 0 -> Icons.Filled.Schedule; 2 -> Icons.Filled.DoneAll; 3 -> Icons.Filled.ErrorOutline; else -> Icons.Filled.Done },
                when (m.status) { 0 -> "Sending"; 2 -> "Delivered"; 3 -> "Failed"; else -> "Sent" }, Modifier.size(14.dp),
                tint = if (m.status == 3) StPaulMeshPalette.Danger else MaterialTheme.colorScheme.primary)
        }
    }
}

/**
 * A picture from a link preview: moving GIFs play (Android 9 and newer), others are scaled down to fit before
 * decoding so a large photo can't use up memory.
 */
@Composable
private fun PreviewImage(bytes: ByteArray, modifier: Modifier) {
    val gif = bytes.size > 3 && bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() && bytes[2] == 'F'.code.toByte()
    if (gif && Build.VERSION.SDK_INT >= 28) {
        val drawable = remember(bytes) { runCatching { ImageDecoder.decodeDrawable(ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes))) }.getOrNull() }
        if (drawable != null) {
            androidx.compose.ui.viewinterop.AndroidView({ c -> android.widget.ImageView(c).apply { adjustViewBounds = true; scaleType = android.widget.ImageView.ScaleType.FIT_CENTER } },
                modifier.clip(RoundedCornerShape(8.dp)), update = { v -> v.setImageDrawable(drawable); (drawable as? android.graphics.drawable.AnimatedImageDrawable)?.start() })
            return
        }
    }
    val bmp = remember(bytes) {
        runCatching {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
            var sample = 1
            while (o.outWidth / (sample * 2) >= 640 && o.outHeight / (sample * 2) >= 360) sample *= 2
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
        }.getOrNull()
    }
    if (bmp != null) Image(bmp, null, modifier.clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.FillWidth)
}

/** Reads the 16-bit PCM back out of a .wav written by VoiceIO.toWav. */
fun wavToPcm(wav: ByteArray): ShortArray {
    if (wav.size <= 44) return ShortArray(0)
    val n = (wav.size - 44) / 2
    return ShortArray(n) { i -> ((wav[44 + 2 * i].toInt() and 0xFF) or (wav[45 + 2 * i].toInt() shl 8)).toShort() }
}


/** One word predictor for all chats, learned from the messages stored on this phone. */
private object ChatPredictor {
    private var cached: org.highbridge.app.pro.WordPredictor? = null
    private val lock = kotlinx.coroutines.sync.Mutex()
    suspend fun get(app: HighbridgeApp): org.highbridge.app.pro.WordPredictor = lock.withLock {
        cached ?: org.highbridge.app.pro.WordPredictor.seeded().also { p ->
            val blocked = app.prefs.blocked.value
            app.db.dao().recentMessages(3000).asReversed().forEach { m ->
                if (!m.emoji && (m.outgoing || org.highbridge.app.ui.BlockList.key(m.protocol, m.fromId) !in blocked)) p.learn(m.text, if (m.outgoing) 2.0 else 1.0)
            }
            cached = p
        }
    }
}
