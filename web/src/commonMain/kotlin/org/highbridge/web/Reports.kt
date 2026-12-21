// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.web

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Bug, crash and problem reports, sent the same way as from the other Highbridge apps: to stpaulmesh.com, which emails
 * them to bugs@stpaulmesh.com. Problems are asked about once; after a yes they're sent by themselves. Reports carry
 * the error, the app version and the browser's or phone's name, never messages, names, node IDs' traffic or keys.
 */
object Reports {
    const val ENDPOINT = "https://stpaulmesh.com/api/highbridge/bug"
    private val _pending = MutableStateFlow<List<String>>(emptyList())
    /** Problems waiting for the person's answer. */
    val pending: StateFlow<List<String>> = _pending
    private var store: Store? = null
    private var sentThisSession = 0
    private var logger: ((String) -> Unit)? = null
    /** How often each problem (by its first line) has happened since the page was opened. */
    private val seen = mutableMapOf<String, Int>()

    /** Problems are also written to the activity log in Settings, so they can be read and copied. */
    fun logTo(log: (String) -> Unit) { logger = log }

    fun install(store: Store) {
        this.store = store
        Browser.onErrors { capture(it) }
    }

    fun capture(error: Throwable, where: String = "") = capture("${error::class.simpleName}: ${scrub(error.message.orEmpty())}" +
        (if (where.isNotEmpty()) " (in $where)" else "") + "\n" + error.stackTraceToString().lines().take(12).joinToString("\n") { scrub(it) })

    fun capture(text: String) {
        val first = text.lineSequence().firstOrNull().orEmpty().take(300)
        val n = (seen[first] ?: 0) + 1
        seen[first] = n
        // The same problem again is only counted, so an error that keeps happening can't loop through the prompt,
        // the log or the inbox.
        if (n > 1) {
            if (n == 2 || n % 25 == 0) logger?.invoke("Problem happened again ($n times since the page opened): $first")
            return
        }
        logger?.invoke("Problem: $first")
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
        // A report that can't be sent is only logged: capturing it would report the failed report, and so on.
        scope.launch { send("Problem report (${Browser.edition})", text, "").onFailure { logger?.invoke("Couldn't send a problem report: ${it.message}") } }
    }

    /** Posts a report. Returns the reference the server gives it (like HB-7Q2K), or a failure. */
    suspend fun send(title: String, details: String, steps: String, email: String = "", log: String = ""): Result<String> = runCatching {
        val diagnostics = "${Browser.appName} ${BuildInfo.VERSION}\n${Browser.diagnostics()}"
        val json = org.json.JSONObject().put("v", 1).put("app", "Highbridge").put("version", BuildInfo.VERSION).put("platform", Browser.reportPlatform())
            .put("title", title).put("details", details).put("steps", steps).put("email", email).put("diagnostics", diagnostics)
            .put("log", log).put("activity", "").toString()
        val (code, body) = Browser.postJson(ENDPOINT, json)
        fun field(k: String) = Regex("\"$k\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(body)?.groupValues?.get(1)
        if (code !in 200..299) error(field("error") ?: "The server answered $code")
        field("ref") ?: ""
    }

    fun email(title: String, details: String, log: String = "") = Browser.mail("Highbridge (${Browser.edition}): $title",
        "$details\n\n${Browser.appName} ${BuildInfo.VERSION} · ${Browser.systemName()}" +
            // Mail links get cut off when they're long, so only the end of the log goes in the email.
            if (log.isNotBlank()) "\n\nActivity log (end):\n" + log.lines().takeLast(30).joinToString("\n").takeLast(1800) else "")

    /** Takes out what a report shouldn't carry: long codes and keys, email addresses, positions. */
    fun scrub(s: String): String = s
        .replace(Regex("[A-Za-z0-9+/_=-]{24,}"), "[code]")
        .replace(Regex("[\\w.+-]+@[\\w-]+\\.[\\w.]+"), "[email]")
        .replace(Regex("-?\\d{1,3}\\.\\d{3,},\\s*-?\\d{1,3}\\.\\d{3,}"), "[position]")
}
