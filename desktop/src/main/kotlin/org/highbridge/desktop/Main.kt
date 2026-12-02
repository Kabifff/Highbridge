// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import androidx.compose.runtime.LaunchedEffect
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
        val trayState = rememberTrayState()
        val icon = painterResource("highbridge.png")

        LaunchedEffect(Unit) {
            notes.collect { n ->
                lastNoteConv = n.conv
                trayState.sendNotification(Notification(n.title, n.text.take(240), Notification.Type.Info))
            }
        }

        fun show() {
            visible = true
            lastNoteConv?.let { nav.openChat(it) }
            lastNoteConv = null
        }

        fun quit() {
            runBlocking { withTimeoutOrNull(3_000) { hub.disconnectAll() } }
            store.flush()
            exitApplication()
        }

        if (isTraySupported) Tray(icon = icon, state = trayState, tooltip = "Highbridge", onAction = { show() }, menu = {
            Item("Open Highbridge", onClick = { show() })
            Separator()
            Item("Quit", onClick = { quit() })
        })

        Window(
            onCloseRequest = { if (store.settings.value.keepInTray && isTraySupported) { visible = false; hub.lock() } else quit() },
            visible = visible, title = "Highbridge", icon = icon,
            state = rememberWindowState(size = DpSize(1180.dp, 780.dp)),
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
