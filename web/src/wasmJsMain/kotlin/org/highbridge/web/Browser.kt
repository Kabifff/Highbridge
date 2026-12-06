// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.web

import org.highbridge.web.link.WebBluetooth
import org.highbridge.web.link.WebSerial

private fun lsGet(k: String): String? = js("(() => { try { return localStorage.getItem(k); } catch (e) { return null; } })()")
private fun lsSet(k: String, v: String): Boolean = js("(() => { try { localStorage.setItem(k, v); return true; } catch (e) { return false; } })()")
private fun lsRemove(k: String): Unit = js("{ try { localStorage.removeItem(k); } catch (e) {} }")
private fun jsUserAgent(): String = js("navigator.userAgent || ''")
private fun jsSecure(): Boolean = js("!!window.isSecureContext")
private fun jsPrefersDark(): Boolean = js("!!(window.matchMedia && window.matchMedia('(prefers-color-scheme: dark)').matches)")
private fun jsNow(): Double = js("Date.now()")
private fun jsTime(ms: Double): String = js("new Date(ms).toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' })")
private fun jsDate(ms: Double): String = js("new Date(ms).toLocaleDateString([], { month: 'short', day: 'numeric' })")
private fun jsOpen(url: String): Unit = js("{ window.open(url, '_blank', 'noopener'); }")
private fun jsCopy(text: String): Unit = js("{ try { navigator.clipboard.writeText(text); } catch (e) {} }")
private fun jsLang(): String = js("(navigator.language || 'en').toLowerCase()")
private fun jsOnUnload(cb: () -> Unit): Unit = js("{ window.addEventListener('pagehide', () => cb()); }")

/** What this browser can do, and small helpers around browser APIs. */
object Browser {
    val userAgent: String by lazy { jsUserAgent() }
    val isFirefox: Boolean get() = userAgent.contains("Firefox/")
    val isSafari: Boolean get() = userAgent.contains("Safari/") && !userAgent.contains("Chrome/") && !userAgent.contains("Chromium/")
    val isIOS: Boolean get() = Regex("iPhone|iPad|iPod").containsMatchIn(userAgent)
    val isAndroid: Boolean get() = userAgent.contains("Android")
    val isSecure: Boolean get() = jsSecure()
    val usb: Boolean get() = WebSerial.isSupported
    val bluetooth: Boolean get() = WebBluetooth.isSupported
    val prefersDark: Boolean get() = jsPrefersDark()
    val language: String get() = jsLang()

    fun nowMs(): Long = jsNow().toLong()
    /** "3:07 PM" today, "Dec 4" before today. */
    fun shortTime(ms: Long): String {
        val now = nowMs()
        return if (now - ms < 20 * 3_600_000L && jsDate(ms.toDouble()) == jsDate(now.toDouble())) jsTime(ms.toDouble()) else jsDate(ms.toDouble())
    }
    fun ago(ms: Long): String {
        val s = (nowMs() - ms) / 1000
        return when {
            s < 60 -> "just now"
            s < 3600 -> "${s / 60} min ago"
            s < 86_400 -> "${s / 3600} h ago"
            else -> "${s / 86_400} d ago"
        }
    }
    fun open(url: String) = jsOpen(url)
    fun copy(text: String) = jsCopy(text)
    fun onLeave(cb: () -> Unit) = jsOnUnload(cb)

    object Storage {
        fun get(key: String): String? = lsGet(key)
        fun set(key: String, value: String): Boolean = lsSet(key, value)
        fun remove(key: String) = lsRemove(key)
    }
}
