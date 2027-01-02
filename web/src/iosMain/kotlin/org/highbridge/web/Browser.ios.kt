// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class, kotlin.experimental.ExperimentalNativeApi::class)

package org.highbridge.web

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.suspendCancellableCoroutine
import org.highbridge.web.link.IosBluetooth
import platform.Foundation.NSCalendar
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSDateFormatterNoStyle
import platform.Foundation.NSDateFormatterShortStyle
import platform.Foundation.NSFileManager
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSLocale
import platform.Foundation.NSMutableURLRequest
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSString
import platform.Foundation.NSURL
import platform.Foundation.NSURLSession
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.dataTaskWithRequest
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.preferredLanguages
import platform.Foundation.setHTTPBody
import platform.Foundation.setHTTPMethod
import platform.Foundation.setValue
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.timeIntervalSince1970
import platform.Foundation.writeToFile
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationWillTerminateNotification
import platform.UIKit.UIDevice
import platform.UIKit.UIPasteboard
import platform.UIKit.UITraitCollection
import platform.UIKit.UIUserInterfaceStyle
import platform.UIKit.currentTraitCollection
import kotlin.coroutines.resume

/** The iPhone's side of the shared app: storage, clipboard, links, time and problem reports. */
actual object Browser {
    actual val edition: String = "iPhone"
    actual val appName: String = "Highbridge for iPhone"
    actual val tagline: String = "for iPhone"
    actual val connectIntro: String =
        "Highbridge talks to Meshtastic and MeshCore radios, including WhisperOS, over Bluetooth or Wi-Fi. Your messages stay on this iPhone."
    actual val goodToKnow: String = "• The radio needs companion firmware (MeshCore) or any Meshtastic firmware.\n" +
        "• Keep Highbridge open while you chat; the radio stores messages that arrive while it's closed.\n" +
        "• iPhones can't use USB radios. Connect by Bluetooth, or by Wi-Fi if the radio has it.\n" +
        "• This is an early iPhone version. Maps, field tools, the bridge and more are on their way; until then they're in Highbridge for Android, Windows and Mac."

    actual val prefersDark: Boolean
        get() = UITraitCollection.currentTraitCollection.userInterfaceStyle == UIUserInterfaceStyle.UIUserInterfaceStyleDark
    actual val language: String
        get() = (NSLocale.preferredLanguages.firstOrNull() as? String)?.lowercase() ?: "en"

    actual fun nowMs(): Long = (NSDate().timeIntervalSince1970 * 1000.0).toLong()

    private val timeFormat = NSDateFormatter().apply { dateStyle = NSDateFormatterNoStyle; timeStyle = NSDateFormatterShortStyle }
    private val dayFormat = NSDateFormatter().apply { setLocalizedDateFormatFromTemplate("MMMd") }

    actual fun shortTime(ms: Long): String {
        val date = NSDate.dateWithTimeIntervalSince1970(ms / 1000.0)
        return if (NSCalendar.currentCalendar.isDateInToday(date)) timeFormat.stringFromDate(date) else dayFormat.stringFromDate(date)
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

    actual fun open(url: String) {
        val u = NSURL.URLWithString(url) ?: return
        UIApplication.sharedApplication.openURL(u, emptyMap<Any?, Any>(), null)
    }

    actual fun copy(text: String) { UIPasteboard.generalPasteboard.string = text }
    actual fun exportQr(link: String): String {
        val png = qrImage(link)
        check(png.size > 8 && png[0] == 0x89.toByte() && png[1] == 0x50.toByte())
        UIPasteboard.generalPasteboard.setData(png.toNSData(), forPasteboardType = "public.png")
        return "QR image copied. Paste it into a message or note."
    }

    actual fun onLeave(cb: () -> Unit) {
        listOf(UIApplicationDidEnterBackgroundNotification, UIApplicationWillTerminateNotification).forEach { name ->
            NSNotificationCenter.defaultCenter.addObserverForName(name, null, NSOperationQueue.mainQueue) { _ -> cb() }
        }
    }

    /** Compose draws the whole screen, status bar area included, so there's nothing around the app to colour. */
    actual fun setPageColors(dark: Boolean, oled: Boolean) {}

    private val device = UIDevice.currentDevice
    actual fun systemName(): String = "iOS ${device.systemVersion} · ${device.model}"
    actual fun reportPlatform(): String = "iPhone · ${systemName()}"
    actual fun aboutLine(): String = "${systemName()} · Bluetooth ${bluetoothWord()}"
    actual fun diagnostics(): String = "System: ${systemName()}\nBluetooth: ${bluetoothWord()}"

    private fun bluetoothWord() = when (IosBluetooth.power.value) {
        IosBluetooth.Power.ON -> "on"
        IosBluetooth.Power.OFF -> "off"
        IosBluetooth.Power.UNAUTHORIZED -> "not allowed"
        IosBluetooth.Power.UNSUPPORTED -> "none"
        IosBluetooth.Power.UNKNOWN -> "not asked yet"
    }

    actual suspend fun postJson(url: String, json: String): Pair<Int, String> = suspendCancellableCoroutine { cont ->
        val request = NSMutableURLRequest(NSURL.URLWithString(url) ?: error("Bad address")).apply {
            setHTTPMethod("POST")
            setValue("application/json; charset=utf-8", forHTTPHeaderField = "content-type")
            setHTTPBody(json.encodeToByteArray().toNSData())
        }
        val task = NSURLSession.sharedSession.dataTaskWithRequest(request) { data, response, error ->
            val code = (response as? NSHTTPURLResponse)?.statusCode?.toInt() ?: 0
            val text = data?.let { NSString.create(data = it, encoding = NSUTF8StringEncoding)?.toString() } ?: (error?.localizedDescription ?: "")
            cont.resume(code to text)
        }
        cont.invokeOnCancellation { task.cancel() }
        task.resume()
    }

    actual fun mail(subject: String, body: String) =
        open("mailto:bugs@stpaulmesh.com?subject=${percentEncode(subject)}&body=${percentEncode(body)}")

    /**
     * A crash ends the app before a report could be sent, so it's kept and handed to [cb] the next time Highbridge
     * starts (where the person's answer about reports decides what happens to it).
     */
    actual fun onErrors(cb: (String) -> Unit) {
        Storage.get(CRASH_KEY)?.let { Storage.remove(CRASH_KEY); cb(it) }
        val previous = kotlin.native.getUnhandledExceptionHook()
        kotlin.native.setUnhandledExceptionHook { e ->
            Storage.set(CRASH_KEY, "Crash: ${e::class.simpleName}: ${Reports.scrub(e.message.orEmpty())}\n" +
                e.stackTraceToString().lines().take(12).joinToString("\n") { Reports.scrub(it) })
            previous?.invoke(e)
        }
    }

    private const val CRASH_KEY = "highbridge.crash"

    /** Saved as files in the app's own Application Support folder. */
    actual object Storage {
        private val dir: String by lazy {
            val base = NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, true).firstOrNull() as? String ?: "."
            "$base/Highbridge".also { NSFileManager.defaultManager.createDirectoryAtPath(it, true, null, null) }
        }
        private fun path(key: String) = "$dir/${key.replace(Regex("[^A-Za-z0-9._-]"), "_")}.json"

        actual fun get(key: String): String? = NSString.stringWithContentsOfFile(path(key), NSUTF8StringEncoding, null)?.toString()

        actual fun set(key: String, value: String): Boolean =
            NSString.create(string = value).writeToFile(path(key), true, NSUTF8StringEncoding, null)

        actual fun remove(key: String) { NSFileManager.defaultManager.removeItemAtPath(path(key), null) }
    }

    private fun percentEncode(s: String): String = buildString {
        s.encodeToByteArray().forEach { b ->
            val c = b.toInt() and 0xFF
            if ((c in 'a'.code..'z'.code) || (c in 'A'.code..'Z'.code) || (c in '0'.code..'9'.code) || c == '-'.code || c == '.'.code || c == '_'.code || c == '~'.code) append(c.toChar())
            else append('%').append("0123456789ABCDEF"[c shr 4]).append("0123456789ABCDEF"[c and 15])
        }
    }
}

internal fun ByteArray.toNSData(): NSData =
    if (isEmpty()) NSData() else usePinned { NSData.create(bytes = it.addressOf(0), length = size.toULong()) }
