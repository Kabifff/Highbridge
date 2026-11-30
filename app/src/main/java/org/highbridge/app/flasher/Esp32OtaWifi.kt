// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.flasher

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest

/**
 * The parts of Meshtastic's ESP32 OTA update that need no phone: the protocol constants, the image check
 * and the Wi-Fi transfer. Shared by the Android and Windows apps (see [Esp32Ota] for the protocol).
 */
object Esp32OtaCore {
    const val TCP_PORT = 3232
    const val SERVICE = "4fafc201-1fb5-459e-8fcc-c5c9c331914b"
    const val WRITE = "62ec0272-3ec5-11eb-b378-0242ac130005"
    const val NOTIFY = "62ec0272-3ec5-11eb-b378-0242ac130003"

    fun sha256(b: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(b)
    fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    fun checkImage(name: String, image: ByteArray) {
        val n = name.lowercase()
        require(n.endsWith(".bin")) { "Choose the board's .bin app image" }
        require(!n.contains("factory") && !n.contains("-ota") && !n.contains("littlefs")) { "Use firmware-<board>-<version>.bin, not the factory, OTA-loader or filesystem image" }
        require(image.size > 100_000 && image[0] == 0xE9.toByte()) { "That file isn't an ESP32 app image" }
    }

    /** Over Wi-Fi: [host] is the radio's address on your network. */
    suspend fun updateWifi(host: String, image: ByteArray, log: (String) -> Unit, progress: (Float) -> Unit): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            log("Waiting for the OTA loader on $host…")
            val s = withTimeoutOrNull(60_000) {
                var sock: Socket? = null
                while (sock == null) { sock = runCatching { Socket().apply { connect(InetSocketAddress(host, TCP_PORT), 3_000) } }.getOrNull(); if (sock == null) delay(2_000) }
                sock
            } ?: error("The radio didn't open its update port. Is it on firmware 2.7.18 or newer with the OTA loader?")
            s.use { sock ->
                sock.soTimeout = 180_000
                val inp = BufferedReader(InputStreamReader(sock.getInputStream()))
                val out = sock.getOutputStream()
                fun send(line: String) { out.write((line + "\n").toByteArray()); out.flush() }
                send("VERSION"); log("Loader: " + (inp.readLine() ?: "no answer"))
                send("OTA ${image.size} ${hex(sha256(image))}")
                while (true) {
                    val l = inp.readLine() ?: error("Connection closed")
                    log(l)
                    if (l.startsWith("ERR")) error(l)
                    if (l.startsWith("OK")) break
                }
                var sent = 0
                while (sent < image.size) {
                    val n = minOf(1024, image.size - sent)
                    out.write(image, sent, n); out.flush(); sent += n
                    val ack = inp.readLine() ?: error("Connection closed at $sent bytes")
                    if (ack.startsWith("ERR")) error(ack)
                    progress(sent / image.size.toFloat())
                }
                val done = inp.readLine() ?: ""
                log(done)
                check(done.startsWith("OK")) { "The radio rejected the image: $done" }
                runCatching { send("REBOOT") }
            }
            log("Done. The radio restarts on the new firmware.")
        }
    }
}
