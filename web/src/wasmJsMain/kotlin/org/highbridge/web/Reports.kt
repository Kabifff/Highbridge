// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.web

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.highbridge.web.link.awaitJs
import kotlin.js.Promise

private fun jsPost(url: String, body: String): Promise<JsAny?> =
    js("fetch(url, { method: 'POST', headers: { 'content-type': 'application/json; charset=utf-8' }, body: body }).then(r => r.text().then(t => r.status + '\\n' + t))")
private fun jsResultText(v: JsAny): String = js("String(v)")
private fun jsOnErrors(cb: (String) -> Unit): Unit = js("""{
  window.addEventListener('error', e => cb(String((e && e.message) || 'Script error') + (e && e.filename ? ' (' + e.filename.split('/').pop() + ':' + e.lineno + ')' : '')));
  window.addEventListener('unhandledrejection', e => cb('Unhandled: ' + String((e && e.reason && (e.reason.stack || e.reason.message)) || (e && e.reason) || 'rejection')));
}""")
private fun jsMailto(subject: String, body: String): Unit = js("{ window.location.href = 'mailto:bugs@stpaulmesh.com?subject=' + encodeURIComponent(subject) + '&body=' + encodeURIComponent(body); }")

/**
 * Bug, crash and problem reports, sent the same way as from the other Highbridge apps: to stpaulmesh.com, which emails
 * them to bugs@stpaulmesh.com. Problems are asked about once; after a yes they're sent by themselves. Reports carry
 * the error, the app version and the browser's name, never messages, names, node IDs' traffic or keys.
 */
object Reports {
    const val ENDPOINT = "https://stpaulmesh.com/api/highbridge/bug"
    private val _pending = MutableStateFlow<List<String>>(emptyList())
    /** Problems waiting for the person's answer. */
    val pending: StateFlow<List<String>> = _pending
    private var store: Store? = null
    private var sentThisSession = 0

    fun install(store: Store) {
        this.store = store
        jsOnErrors { capture(it) }
    }

    fun capture(error: Throwable, where: String = "") = capture("${error::class.simpleName}: ${scrub(error.message.orEmpty())}" +
        (if (where.isNotEmpty()) " (in $where)" else "") + "\n" + error.stackTraceToString().lines().take(12).joinToString("\n") { scrub(it) })

    fun capture(text: String) {
        if (sentThisSession >= 5) return // never flood the inbox from one tab
        when (store?.settings?.value?.reports) {
            "never" -> {}
            "always" -> { sentThisSession++; sendLater(text) }
            else -> _pending.update { (it + text).takeLast(5) }
        }
    }

    /** The person's answer to the one-time question. */
    fun answer(always: Boolean) {
        val list = _pending.value
        _pending.value = emptyList()
        store?.updateSettings { it.copy(reports = if (always) "always" else "never") }
        if (always) list.forEach { sentThisSession++; sendLater(it) }
    }

    private val scope = kotlinx.coroutines.MainScope()
    private fun sendLater(text: String) {
        scope.launch { send("Problem report (web)", text, "") }
    }

    /** Posts a report. Returns the reference the server gives it (like HB-7Q2K), or a failure. */
    suspend fun send(title: String, details: String, steps: String, email: String = ""): Result<String> = runCatching {
        val diagnostics = "Highbridge for the web ${BuildInfo.VERSION}\nBrowser: ${browserName()}\nUSB: ${Browser.usb} · Bluetooth: ${Browser.bluetooth}"
        val json = org.json.JSONObject().put("v", 1).put("app", "Highbridge").put("version", BuildInfo.VERSION).put("platform", "Web · ${browserName()}")
            .put("title", title).put("details", details).put("steps", steps).put("email", email).put("diagnostics", diagnostics)
            .put("log", "").put("activity", "").toString()
        val r = jsResultText(jsPost(ENDPOINT, json).awaitJs() ?: error("No answer"))
        val code = r.substringBefore('\n').toIntOrNull() ?: 0
        val body = r.substringAfter('\n')
        fun field(k: String) = Regex("\"$k\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(body)?.groupValues?.get(1)
        if (code !in 200..299) error(field("error") ?: "The server answered $code")
        field("ref") ?: ""
    }

    fun email(title: String, details: String) = jsMailto("Highbridge (web): $title", "$details\n\nHighbridge for the web ${BuildInfo.VERSION} · ${browserName()}")

    /** Browser family and major version only ("Firefox 151", "Chrome 158"). */
    fun browserName(): String {
        val ua = Browser.userAgent
        fun v(tag: String) = Regex("$tag/(\\d+)").find(ua)?.groupValues?.get(1)
        return when {
            ua.contains("Edg/") -> "Edge ${v("Edg")}"
            ua.contains("OPR/") -> "Opera ${v("OPR")}"
            ua.contains("Firefox/") -> "Firefox ${v("Firefox")}"
            ua.contains("Chrome/") -> "Chrome ${v("Chrome")}"
            ua.contains("Safari/") -> "Safari ${v("Version")}"
            else -> "Other browser"
        } + when {
            ua.contains("Android") -> " · Android"
            ua.contains("Windows") -> " · Windows"
            ua.contains("Mac OS") -> " · macOS"
            ua.contains("CrOS") -> " · ChromeOS"
            ua.contains("Linux") -> " · Linux"
            else -> ""
        }
    }

    /** Takes out what a report shouldn't carry: long codes and keys, email addresses, positions. */
    fun scrub(s: String): String = s
        .replace(Regex("[A-Za-z0-9+/_=-]{24,}"), "[code]")
        .replace(Regex("[\\w.+-]+@[\\w-]+\\.[\\w.]+"), "[email]")
        .replace(Regex("-?\\d{1,3}\\.\\d{3,},\\s*-?\\d{1,3}\\.\\d{3,}"), "[position]")
}
