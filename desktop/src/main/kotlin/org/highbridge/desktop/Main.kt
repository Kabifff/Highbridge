// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Notification
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.isTraySupported
import androidx.compose.ui.window.rememberTrayState
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.awt.Dimension
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.io.File

object AppInfo {
    val version: String by lazy {
        AppInfo::class.java.getResourceAsStream("/highbridge-version.txt")?.bufferedReader()?.readText()?.trim() ?: "dev"
    }
    const val REPO = "https://github.com/Kabifff/Highbridge"
}

private data class Note(val title: String, val text: String, val conv: String)

/** "2 radios connected · 3 unread", for the tray icon's tooltip and menu. */
internal fun trayStatus(radios: Int, unread: Int): String = listOfNotNull(
    when (radios) { 0 -> tr("No radios connected"); 1 -> tr("1 radio connected"); else -> tr("%d radios connected").format(radios) },
    if (unread > 0) tr("%d unread").format(unread) else null,
).joinToString(" · ")

fun main() {
    Install.preparePortable()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val store = Store(scope)
    Tiles.cacheDir = File(store.cacheDir, "tiles")
    Tiles.userAgent = "Highbridge-desktop/${AppInfo.version} (+${AppInfo.REPO})"
    org.highbridge.app.flasher.UpdateChecker.userAgent = Tiles.userAgent
    // Tray notifications are transient: drop the oldest if the UI can't keep up, rather than
    // silently failing tryEmit when the buffer fills (with the default SUSPEND overflow policy).
    val notes = MutableSharedFlow<Note>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    applyLanguage(store.settings.value.language)
    val hub = Hub(store, scope) { title, text, conv -> notes.tryEmit(Note(title, text, conv)) }
    hub.updater.start()
    val nav = Nav()

    application {
        var visible by remember { mutableStateOf(true) }
        var lastNoteConv by remember { mutableStateOf<String?>(null) }
        // Pause notifications from the tray menu, until you turn them back on or quit.
        var notesPaused by remember { mutableStateOf(false) }
        val trayState = rememberTrayState()
        val icon = painterResource("highbridge.png")
        val windowState = rememberWindowState(size = DpSize(1180.dp, 780.dp))
        var awtWindow by remember { mutableStateOf<java.awt.Window?>(null) }
        val menuScope = rememberCoroutineScope()

        LaunchedEffect(Unit) {
            notes.collect { n ->
                if (notesPaused) return@collect
                lastNoteConv = n.conv
                trayState.sendNotification(Notification(n.title, n.text.take(240), Notification.Type.Info))
            }
        }

        /** Shows the window and brings it to the front, even if it was minimized or behind other windows. */
        fun show(screen: Screen? = null) {
            visible = true
            windowState.isMinimized = false
            if (screen != null) nav.screen = screen
            else lastNoteConv?.let { nav.openChat(it) }
            lastNoteConv = null
            javax.swing.SwingUtilities.invokeLater {
                awtWindow?.let { w ->
                    (w as? java.awt.Frame)?.let { f -> if (f.extendedState and java.awt.Frame.ICONIFIED != 0) f.extendedState = f.extendedState and java.awt.Frame.ICONIFIED.inv() }
                    // Windows won't let a background app take focus, so be on top for a moment, then let go.
                    w.isAlwaysOnTop = true; w.toFront(); w.requestFocus(); w.isAlwaysOnTop = false
                }
            }
        }

        fun quit() {
            runBlocking { withTimeoutOrNull(3_000) { hub.disconnectAll() } }
            store.flush()
            exitApplication()
        }

        // The tray icon's menu (right-click it). A left click or double-click opens Highbridge.
        val radios by hub.radios.collectAsState()
        val messages by store.messages.collectAsState()
        val settings by store.settings.collectAsState()
        val locked by hub.locked.collectAsState()
        val unread = if (locked) 0 else messages.keys.sumOf { hub.unread(it) }
        val connected = radios.keys.filter { it == org.highbridge.core.protocol.ProtocolType.MESHTASTIC || it == org.highbridge.core.protocol.ProtocolType.MESHCORE }
        val tooltip = "Highbridge · " + trayStatus(radios.size, unread)
        if (isTraySupported) Tray(icon = icon, state = trayState, tooltip = tooltip, onAction = { show() }, menu = {
            Item(tr("Open Highbridge"), onClick = { show() })
            Item(trayStatus(radios.size, unread), enabled = false, onClick = {})
            Separator()
            Item(if (unread > 0) "${tr("Chats")} ($unread)" else tr("Chats"), onClick = { show(Screen.CHATS) })
            Item(tr("Map"), onClick = { show(Screen.MAP) })
            Item(tr("Nodes"), onClick = { show(Screen.NODES) })
            Item(tr("Radios"), onClick = { show(Screen.RADIOS) })
            Separator()
            Item(tr("Send check-in"), enabled = connected.isNotEmpty() && !locked, onClick = {
                menuScope.launch {
                    val sent = hub.broadcastStatus(false)
                    trayState.sendNotification(Notification(tr("Check-in"), sent.joinToString("\n") { it.second }, Notification.Type.Info))
                }
            })
            CheckboxItem(tr("Pause notifications"), checked = notesPaused, onCheckedChange = { notesPaused = it })
            if (settings.pinRecord != null) Item(tr("Lock now"), enabled = !locked, onClick = { hub.lock() })
            Separator()
            Item(tr("Exit Highbridge"), onClick = { quit() })
        })

        Window(
            onCloseRequest = { if (store.settings.value.keepInTray && isTraySupported) { visible = false; hub.lock() } else quit() },
            visible = visible, title = "Highbridge", icon = icon,
            state = windowState,
            // Back and forward, like a browser: Alt+Left / Alt+Right on Windows, ⌘[ / ⌘] (or ⌘← / ⌘→) on a Mac.
            // Esc closes a page open inside a screen (node details, a radio's settings). These reach the window only
            // when a text box hasn't used them (on a Mac, Option+arrows move by word inside text boxes).
            onKeyEvent = { e ->
                if (e.type != androidx.compose.ui.input.key.KeyEventType.KeyDown || hub.locked.value) false
                else when {
                    e.isAltPressed && e.key == androidx.compose.ui.input.key.Key.DirectionLeft -> nav.back()
                    e.isAltPressed && e.key == androidx.compose.ui.input.key.Key.DirectionRight -> nav.forward()
                    e.isMetaPressed && (e.key == androidx.compose.ui.input.key.Key.LeftBracket || e.key == androidx.compose.ui.input.key.Key.DirectionLeft) -> nav.back()
                    e.isMetaPressed && (e.key == androidx.compose.ui.input.key.Key.RightBracket || e.key == androidx.compose.ui.input.key.Key.DirectionRight) -> nav.forward()
                    e.key == androidx.compose.ui.input.key.Key.Escape -> nav.closeSubPage()
                    e.key == androidx.compose.ui.input.key.Key.Back -> nav.back()
                    else -> false
                }
            },
        ) {
            LaunchedEffect(window) {
                awtWindow = window
                window.minimumSize = Dimension(880, 580)
                window.addWindowFocusListener(object : WindowAdapter() {
                    override fun windowGainedFocus(e: WindowEvent?) { hub.windowFocused = true }
                    override fun windowLostFocus(e: WindowEvent?) { hub.windowFocused = false }
                })
                // With a PIN set, minimizing locks the window, like leaving the app on a phone.
                window.addWindowStateListener { e -> if (e.newState and java.awt.Frame.ICONIFIED != 0) hub.lock() }
                // The mouse's side buttons (back is button 4, forward is 5) work too.
                java.awt.Toolkit.getDefaultToolkit().addAWTEventListener({ ev ->
                    val me = ev as? java.awt.event.MouseEvent ?: return@addAWTEventListener
                    if (me.id != java.awt.event.MouseEvent.MOUSE_RELEASED || hub.locked.value) return@addAWTEventListener
                    if (javax.swing.SwingUtilities.getWindowAncestor(me.component) != window && me.component != window) return@addAWTEventListener
                    when (me.button) { 4 -> nav.back(); 5 -> nav.forward() }
                }, java.awt.AWTEvent.MOUSE_EVENT_MASK)
            }
            App(hub, nav, onQuit = { quit() })
        }
    }
}
