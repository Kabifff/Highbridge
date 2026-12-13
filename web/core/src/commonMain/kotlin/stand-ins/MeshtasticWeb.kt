// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.protocol.meshtastic

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Meshtastic's MQTT client proxy needs a plain TCP or TLS connection to the broker, which a web page can't open.
 * In the browser (and, for now, on iPhone) it stays off and says why; the radio's own MQTT settings are untouched.
 */
class MqttProxy(
    @Suppress("unused") private val scope: CoroutineScope,
    @Suppress("unused") private val toRadio: suspend (topic: String, payload: ByteArray, retained: Boolean) -> Unit,
    private val log: (String) -> Unit,
) {
    data class Config(val host: String, val port: Int, val tls: Boolean, val user: String, val pass: String, val clientId: String, val topics: List<String>)
    private val _status = MutableStateFlow("Off")
    val status: StateFlow<String> = _status
    fun start(c: Config) {
        _status.value = "Not available in this version"
        log("MQTT client proxy isn't available in this version yet; use the Android, Windows or Mac app for it")
    }
    fun stop() { _status.value = "Off" }
    suspend fun publish(topic: String, payload: ByteArray, retained: Boolean) {}
    companion object {
        const val DEFAULT_HOST = "mqtt.meshtastic.org"
        const val DEFAULT_USER = "meshdev"
        const val DEFAULT_PASS = "large4cats"
    }
}
