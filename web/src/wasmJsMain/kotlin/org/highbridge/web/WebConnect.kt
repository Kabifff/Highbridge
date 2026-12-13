// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.web

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.withLock
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.protocol.meshcore.MeshCoreLink
import org.highbridge.protocol.meshcore.MeshCoreRadio
import org.highbridge.protocol.meshtastic.MeshtasticRadio
import org.highbridge.protocol.meshtastic.MeshtasticSerialLink
import org.highbridge.web.link.BleRadio
import org.highbridge.web.link.NusStream
import org.highbridge.web.link.WebApiException
import org.highbridge.web.link.WebBluetooth
import org.highbridge.web.link.WebMeshtasticBleLink
import org.highbridge.web.link.WebSerial
import org.highbridge.web.link.WebSerialStream

// Connecting radios from a web page: the browser's own USB and Bluetooth pickers, and Meshtastic's WebSocket API.

/** Why this browser can't use USB or Bluetooth radios, in words that say what to do instead. */
object BrowserTexts {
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

/** Asks for a USB port, works out which firmware the radio runs and connects to it. Call from a click. */
suspend fun WebHub.connectUsb(): Result<Unit> = runCatching {
    if (!WebSerial.isSupported) error(BrowserTexts.noUsb())
    val port = try { WebSerial.requestPort() } catch (e: WebApiException) { if (e.cancelled) return@runCatching; throw e }
    connectLock.withLock {
        val label = WebSerial.describe(port)
        _busy.value = label
        try {
            val stream = WebSerialStream(port, label)
            stream.open().getOrThrow()
            log("Checking which radio is on $label…")
            val proto = WebSerialStream.detect(stream) ?: run {
                stream.closeAndWait()
                error("No Meshtastic or MeshCore radio answered. Check that it runs companion (not repeater) firmware, then unplug it, plug it back in and try again.")
            }
            when (proto) {
                ProtocolType.MESHTASTIC -> {
                    delay(1500) // let the radio finish the answer it was sending
                    val link = MeshtasticSerialLink(stream)
                    attach(MeshtasticRadio(link), RadioInfo(proto, "USB", label, false)) { link.close() }
                }
                else -> attach(MeshCoreRadio(MeshCoreLink(stream, isSerial = true)), RadioInfo(ProtocolType.MESHCORE, "USB", label, false)) { stream.close() }
            }
        } finally { _busy.value = null }
    }
}.onFailure { log("Couldn't connect by USB: ${it.message}") }

/** Asks for a Bluetooth radio and connects to it. Call from a click. */
suspend fun WebHub.connectBluetooth(): Result<Unit> = runCatching {
    if (!WebBluetooth.isSupported) error(BrowserTexts.noBluetooth())
    val ble: BleRadio = try { WebBluetooth.requestDevice() } catch (e: WebApiException) { if (e.cancelled) return@runCatching; throw e }
    connectLock.withLock {
        _busy.value = ble.name
        try {
            ble.connect()
            when (ble.detect()) {
                ProtocolType.MESHTASTIC -> {
                    val link = WebMeshtasticBleLink(ble)
                    attach(MeshtasticRadio(link), RadioInfo(ProtocolType.MESHTASTIC, "Bluetooth", ble.name, false)) { link.close() }
                }
                ProtocolType.MESHCORE -> {
                    val stream = NusStream(ble)
                    attach(MeshCoreRadio(MeshCoreLink(stream, isSerial = false)), RadioInfo(ProtocolType.MESHCORE, "Bluetooth", ble.name, ble.isWhisperOS)) { stream.close() }
                }
                else -> { ble.disconnect(); error("${ble.name} isn't a Meshtastic or MeshCore radio (it doesn't offer their Bluetooth service).") }
            }
        } finally { _busy.value = null }
    }
}.onFailure { log("Couldn't connect by Bluetooth: ${it::class.simpleName}: ${it.message}\n" + it.stackTraceToString().lines().take(8).joinToString("\n")) }

/** A Meshtastic radio with Wi-Fi, over its WebSocket API (firmware 2.8.3 and later). [address] is its name, IP or wss:// address. */
suspend fun WebHub.connectWebSocket(address: String): Result<Unit> = runCatching {
    val url = org.highbridge.web.link.WebSocketMeshtasticLink.normalize(address)
    connectLock.withLock {
        _busy.value = url
        try {
            val link = org.highbridge.web.link.WebSocketMeshtasticLink(url)
            link.open()
            attach(MeshtasticRadio(link), RadioInfo(ProtocolType.MESHTASTIC, "Wi-Fi", link.name, false)) { link.close() }
        } finally { _busy.value = null }
    }
}.onFailure { log("Couldn't connect over Wi-Fi: ${it.message}") }
