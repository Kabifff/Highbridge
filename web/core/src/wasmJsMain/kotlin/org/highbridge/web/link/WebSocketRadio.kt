// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.web.link

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.highbridge.protocol.meshtastic.MeshtasticLink

private fun wsOpen(url: String): JsAny = js("(() => { const w = new WebSocket(url); w.binaryType = 'arraybuffer'; return w; })()")
private fun wsOn(w: JsAny, event: String, cb: (JsAny?) -> Unit): Unit = js("{ w.addEventListener(event, e => cb(event === 'message' ? e.data : (e && e.code !== undefined ? ('' + e.code) : null))); }")
private fun wsSend(w: JsAny, data: JsAny): Unit = js("{ w.send(data); }")
private fun wsClose(w: JsAny): Unit = js("{ try { w.close(); } catch (e) {} }")
private fun wsIsOpen(w: JsAny): Boolean = js("w.readyState === 1")
private fun isBinary(d: JsAny): Boolean = js("d instanceof ArrayBuffer")
private fun asText(d: JsAny): String = js("String(d)")

/**
 * A Meshtastic radio over its WebSocket API from the browser (firmware 2.8.3 and later): one protobuf per binary
 * message at `wss://radio/api/v1/ws`. Pages served over https may only open secure (wss) sockets, so a radio's own
 * certificate has to be accepted once by opening https://its-address in another tab.
 */
class WebSocketMeshtasticLink(private val url: String) : MeshtasticLink {
    override val name: String get() = url.substringAfter("://").substringBefore('/')
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _frames = MutableSharedFlow<ByteArray>(extraBufferCapacity = 1024, onBufferOverflow = BufferOverflow.SUSPEND)
    override val frames: SharedFlow<ByteArray> = _frames
    private val _logs = MutableSharedFlow<String>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val logs: SharedFlow<String> = _logs
    private val _connected = MutableStateFlow(false)
    override val connected: StateFlow<Boolean> = _connected
    private var socket: JsAny? = null

    override suspend fun open() {
        val opened = CompletableDeferred<Boolean>()
        val w = wsOpen(url)
        socket = w
        wsOn(w, "open") { _connected.value = true; opened.complete(true) }
        wsOn(w, "error") { if (!opened.isCompleted) opened.complete(false) }
        wsOn(w, "close") { _connected.value = false; if (!opened.isCompleted) opened.complete(false) }
        wsOn(w, "message") { d ->
            if (d == null) return@wsOn
            if (isBinary(d)) { val b = d.toByteArray(); scope.launch { _frames.emit(b) } } else _logs.tryEmit(asText(d))
        }
        val ok = withTimeoutOrNull(10_000) { opened.await() } ?: false
        if (!ok) { wsClose(w); throw WebApiException("NetworkError", "The radio didn't answer at $url. It needs Meshtastic firmware 2.8.3 or later with Wi-Fi on; for wss://, open https://$name once and accept its certificate.") }
    }

    override suspend fun send(toRadio: ByteArray) {
        val w = socket?.takeIf { wsIsOpen(it) } ?: error("Not connected")
        wsSend(w, toRadio.toUint8Array())
    }

    override fun close() { socket?.let { wsClose(it) }; _connected.value = false; scope.cancel() }

    companion object {
        /** wss://host → wss://host/api/v1/ws; a bare host gets wss:// (the only kind an https page may open). */
        fun normalize(text: String): String {
            val t = text.trim()
            val withScheme = if (t.startsWith("ws://", true) || t.startsWith("wss://", true)) t else "wss://$t"
            val afterHost = withScheme.substringAfter("://").substringAfter('/', "")
            return if (afterHost.isEmpty()) withScheme.trimEnd('/') + "/api/v1/ws" else withScheme
        }
    }
}
