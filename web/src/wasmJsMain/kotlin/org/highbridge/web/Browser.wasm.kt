// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.web

import org.highbridge.web.link.WebBluetooth
import org.highbridge.web.link.WebSerial
import org.highbridge.web.link.awaitJs
import kotlin.js.Promise

private fun jsPost(url: String, body: String): Promise<JsAny?> =
    js("fetch(url, { method: 'POST', headers: { 'content-type': 'application/json; charset=utf-8' }, body: body }).then(r => r.text().then(t => r.status + '\\n' + t))")
private fun jsResultText(v: JsAny): String = js("String(v)")
private fun downloadQr(dataUrl: String): Unit = js("""{
    const a = document.createElement('a');
    a.href = dataUrl;
    a.download = 'Highbridge-QR.png';
    document.body.appendChild(a);
    a.click();
    a.remove();
}""")
private fun jsOnErrors(cb: (String) -> Unit): Unit = js("""{
  window.addEventListener('error', e => cb(String((e && e.message) || 'Script error') + (e && e.filename ? ' (' + e.filename.split('/').pop() + ':' + e.lineno + ')' : '')));
  window.addEventListener('unhandledrejection', e => cb('Unhandled: ' + String((e && e.reason && (e.reason.stack || e.reason.message)) || (e && e.reason) || 'rejection')));
}""")
private fun jsMailto(subject: String, body: String): Unit = js("{ window.location.href = 'mailto:bugs@stpaulmesh.com?subject=' + encodeURIComponent(subject) + '&body=' + encodeURIComponent(body); }")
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
private fun jsPageColors(bg: String, fg: String, bar: String): Unit = js("""{
    try {
        document.documentElement.style.setProperty('--bg', bg); document.documentElement.style.setProperty('--fg', fg);
        document.querySelectorAll('meta[name=theme-color]').forEach(m => m.setAttribute('content', bar));
    } catch (e) {}
}""")

/** What this browser can do, and small helpers around browser APIs. */
actual object Browser {
    actual val edition: String = "web"
    actual val appName: String = "Highbridge for the web"
    actual val tagline: String = "for the web"
    actual val connectIntro: String =
        "Highbridge talks to Meshtastic and MeshCore radios, including WhisperOS, right from this page. Nothing to install, and your messages stay on this computer."
    actual val goodToKnow: String = "• The radio needs companion firmware (MeshCore) or any Meshtastic firmware.\n" +
        "• Keep this tab open while you chat; the radio stores messages that arrive while it's closed.\n" +
        "• Firefox connects by USB only. Phones work best with the Highbridge app.\n" +
        "• For maps, the bridge, firmware updates and more, get Highbridge for Android, Windows or Mac."
    val userAgent: String by lazy { jsUserAgent() }
    val isFirefox: Boolean get() = userAgent.contains("Firefox/")
    val isSafari: Boolean get() = userAgent.contains("Safari/") && !userAgent.contains("Chrome/") && !userAgent.contains("Chromium/")
    val isIOS: Boolean get() = Regex("iPhone|iPad|iPod").containsMatchIn(userAgent)
    val isAndroid: Boolean get() = userAgent.contains("Android")
    val isSecure: Boolean get() = jsSecure()
    val usb: Boolean get() = WebSerial.isSupported
    val bluetooth: Boolean get() = WebBluetooth.isSupported
    actual val prefersDark: Boolean get() = jsPrefersDark()
    actual val language: String get() = jsLang()

    actual fun nowMs(): Long = jsNow().toLong()
    /** "3:07 PM" today, "Dec 4" before today. */
    actual fun shortTime(ms: Long): String {
        val now = nowMs()
        return if (now - ms < 20 * 3_600_000L && jsDate(ms.toDouble()) == jsDate(now.toDouble())) jsTime(ms.toDouble()) else jsDate(ms.toDouble())
    }
    actual fun ago(ms: Long): String {
        val s = (nowMs() - ms) / 1000
        return when {
            s < 60 -> "just now"
            s < 3600 -> "${s / 60} min ago"
            s < 86_400 -> "${s / 3600} h ago"
            else -> "${s / 86_400} d ago"
        }
    }
    actual fun open(url: String) = jsOpen(url)
    actual fun copy(text: String) = jsCopy(text)
    actual fun exportQr(link: String): String {
        val png = qrImage(link).decodeToString()
        check(png.startsWith("data:image/png;base64,"))
        downloadQr(png)
        return "QR image download requested"
    }
    actual fun onLeave(cb: () -> Unit) = jsOnUnload(cb)
    /** The page's own background and the browser's toolbar colour, to match the app's theme. */
    actual fun setPageColors(dark: Boolean, oled: Boolean) = when {
        dark && oled -> jsPageColors("#000000", "#F1EAD8", "#000000")
        dark -> jsPageColors("#111912", "#F1EAD8", "#111912")
        else -> jsPageColors("#FDF6EC", "#243320", "#2D6A2E")
    }

    actual fun systemName(): String = browserName()
    actual fun reportPlatform(): String = "Web · ${browserName()}"
    actual fun aboutLine(): String = "Browser: ${browserName()} · USB ${if (usb) "yes" else "no"} · Bluetooth ${if (bluetooth) "yes" else "no"}"
    actual fun diagnostics(): String = "Browser: ${browserName()}\nUSB: $usb · Bluetooth: $bluetooth"

    actual suspend fun postJson(url: String, json: String): Pair<Int, String> {
        val r = jsResultText(jsPost(url, json).awaitJs() ?: error("No answer"))
        return (r.substringBefore('\n').toIntOrNull() ?: 0) to r.substringAfter('\n')
    }

    actual fun mail(subject: String, body: String) = jsMailto(subject, body)
    actual fun onErrors(cb: (String) -> Unit) = jsOnErrors(cb)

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

    actual object Storage {
        actual fun get(key: String): String? = lsGet(key)
        actual fun set(key: String, value: String): Boolean = lsSet(key, value)
        actual fun remove(key: String) = lsRemove(key)
    }
}
