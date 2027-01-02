// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.web

/**
 * What this platform can do, and small helpers around its APIs: the browser for Highbridge for the web, the phone for
 * Highbridge for iPhone. The shared screens reach the platform only through here and ConnectSection.
 */
expect object Browser {
    /** "web" or "iPhone": in report titles and email subjects. */
    val edition: String
    /** "Highbridge for the web" or "Highbridge for iPhone". */
    val appName: String
    /** Under the Highbridge name in the top bar. */
    val tagline: String
    /** Under "Connect a radio". */
    val connectIntro: String
    /** The "Good to know" card on the Radios page. */
    val goodToKnow: String
    val prefersDark: Boolean
    val language: String

    fun nowMs(): Long
    /** "3:07 PM" today, "Dec 4" before today. */
    fun shortTime(ms: Long): String
    fun ago(ms: Long): String
    fun open(url: String)
    fun copy(text: String)
    fun exportQr(link: String): String
    /** Runs [cb] when the page closes or the app goes to the background, to save what's unsaved. */
    fun onLeave(cb: () -> Unit)
    /** The colours around the app (page background, toolbar or status bar), to match its theme. */
    fun setPageColors(dark: Boolean, oled: Boolean)

    /** The browser or phone, for reports: "Firefox 151 · Windows", "iOS 18.2 · iPhone". */
    fun systemName(): String
    /** A report's platform field. */
    fun reportPlatform(): String
    /** The About card's line about this platform. */
    fun aboutLine(): String
    /** The platform lines of a report's diagnostics. */
    fun diagnostics(): String
    /** Posts JSON; gives back the status code and the answer's text. */
    suspend fun postJson(url: String, json: String): Pair<Int, String>
    /** Opens an email to bugs@stpaulmesh.com. */
    fun mail(subject: String, body: String)
    /** Calls [cb] with errors nothing else caught. */
    fun onErrors(cb: (String) -> Unit)

    object Storage {
        fun get(key: String): String?
        fun set(key: String, value: String): Boolean
        fun remove(key: String)
    }
}
