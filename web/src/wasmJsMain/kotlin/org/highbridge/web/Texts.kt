// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.web

/** Words that depend on the browser, in one place. */
object Texts {
    const val DOWNLOAD_URL = "https://stpaulmesh.com/highbridge"
    const val SOURCE_URL = "https://github.com/Kabifff/Highbridge"
    const val PRIVACY_URL = "https://stpaulmesh.com/highbridge-privacy"
    const val SITE_URL = "https://stpaulmesh.com"

    fun noUsb(): String = when {
        Browser.isIOS -> "iPhones and iPads can't connect to USB radios from a web page. Use a computer, or the Highbridge app."
        Browser.isFirefox && Browser.isAndroid -> "Firefox for Android can't connect to USB radios. Use Firefox or Chrome on a computer, or the Highbridge app for Android."
        Browser.isFirefox -> "This Firefox is too old for USB radios. Update to Firefox 151 or newer."
        Browser.isSafari -> "Safari can't connect to USB radios. Open this page in Firefox, Chrome or Edge."
        !Browser.isSecure -> "USB radios only work on a secure (https) page."
        else -> "This browser can't connect to USB radios. Use Firefox, Chrome, Edge or Opera on a computer."
    }

    fun noBluetooth(): String = when {
        Browser.isIOS -> "iPhones and iPads can't connect to Bluetooth radios from a web page. Use the Highbridge app, or a computer with Chrome or Edge."
        Browser.isFirefox -> "Firefox doesn't let web pages use Bluetooth. Connect the radio with a USB cable, or open this page in Chrome or Edge."
        Browser.isSafari -> "Safari doesn't let web pages use Bluetooth. Open this page in Chrome or Edge."
        !Browser.isSecure -> "Bluetooth radios only work on a secure (https) page."
        Browser.userAgent.contains("Linux") && !Browser.isAndroid ->
            "On Linux, Chrome keeps Bluetooth for web pages switched off. Turn on chrome://flags/#enable-experimental-web-platform-features and restart Chrome, or connect by USB."
        else -> "This browser can't connect to Bluetooth radios. Use Chrome, Edge or Opera."
    }
}
