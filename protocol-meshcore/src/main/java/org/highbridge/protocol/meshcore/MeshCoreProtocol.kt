// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.protocol.meshcore

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** MeshCore companion-radio protocol (firmware MyMesh.cpp). All integers are little-endian. */
object MC {
    const val CMD_APP_START = 1; const val CMD_SEND_TXT_MSG = 2; const val CMD_SEND_CHANNEL_TXT_MSG = 3
    const val CMD_GET_CONTACTS = 4; const val CMD_SET_DEVICE_TIME = 6; const val CMD_SEND_SELF_ADVERT = 7
    const val CMD_SET_ADVERT_NAME = 8; const val CMD_ADD_UPDATE_CONTACT = 9; const val CMD_SYNC_NEXT_MESSAGE = 10
    const val CMD_SET_RADIO_PARAMS = 11; const val CMD_SET_RADIO_TX_POWER = 12; const val CMD_RESET_PATH = 13
    const val CMD_SET_ADVERT_LATLON = 14; const val CMD_REMOVE_CONTACT = 15; const val CMD_REBOOT = 19
    const val CMD_GET_BATT_AND_STORAGE = 20; const val CMD_DEVICE_QUERY = 22; const val CMD_SEND_LOGIN = 26
    const val CMD_SEND_STATUS_REQ = 27; const val CMD_GET_CHANNEL = 31; const val CMD_SET_CHANNEL = 32
    const val CMD_SEND_TRACE_PATH = 36; const val CMD_SEND_TELEMETRY_REQ = 39; const val CMD_SEND_CHANNEL_DATA = 62
    const val CMD_RUN_CLI_COMMAND = 66
    /** Firmware 1.10+: sends a zero-hop control packet, such as a request for nearby repeaters to answer. */
    const val CMD_SEND_CONTROL_DATA = 55
    // Settings commands (MeshCore companion firmware, examples/companion_radio/MyMesh.cpp).
    const val CMD_GET_DEVICE_TIME = 5; const val CMD_SET_TUNING_PARAMS = 21; const val CMD_EXPORT_PRIVATE_KEY = 23
    const val CMD_IMPORT_PRIVATE_KEY = 24; const val CMD_SET_DEVICE_PIN = 37; const val CMD_SET_OTHER_PARAMS = 38
    const val CMD_GET_CUSTOM_VARS = 40; const val CMD_SET_CUSTOM_VAR = 41; const val CMD_GET_TUNING_PARAMS = 43
    const val CMD_FACTORY_RESET = 51; const val CMD_GET_STATS = 56; const val CMD_SET_AUTOADD_CONFIG = 58
    const val CMD_GET_AUTOADD_CONFIG = 59; const val CMD_GET_ALLOWED_REPEAT_FREQ = 60; const val CMD_SET_PATH_HASH_MODE = 61
    const val CMD_SET_DEFAULT_FLOOD_SCOPE = 63; const val CMD_GET_DEFAULT_FLOOD_SCOPE = 64
    const val CMD_SEND_BINARY_REQ = 50

    const val RESP_OK = 0; const val RESP_ERR = 1; const val RESP_CONTACTS_START = 2; const val RESP_CONTACT = 3
    const val RESP_END_OF_CONTACTS = 4; const val RESP_SELF_INFO = 5; const val RESP_SENT = 6
    const val RESP_CONTACT_MSG_RECV = 7; const val RESP_CHANNEL_MSG_RECV = 8; const val RESP_CURR_TIME = 9
    const val RESP_NO_MORE_MESSAGES = 10; const val RESP_BATT_AND_STORAGE = 12; const val RESP_DEVICE_INFO = 13
    const val RESP_CONTACT_MSG_RECV_V3 = 16; const val RESP_CHANNEL_MSG_RECV_V3 = 17; const val RESP_CHANNEL_INFO = 18
    const val RESP_CHANNEL_DATA_RECV = 27; const val RESP_CLI_REPLY = 29
    const val RESP_PRIVATE_KEY = 14; const val RESP_DISABLED = 15; const val RESP_CUSTOM_VARS = 21; const val RESP_TUNING_PARAMS = 23
    const val RESP_STATS = 24; const val RESP_AUTOADD_CONFIG = 25; const val RESP_ALLOWED_REPEAT_FREQ = 26; const val RESP_DEFAULT_FLOOD_SCOPE = 28

    private val OK_ONLY = setOf(CMD_SET_DEVICE_TIME, CMD_SEND_SELF_ADVERT, CMD_SET_ADVERT_NAME, CMD_ADD_UPDATE_CONTACT,
        CMD_SET_RADIO_PARAMS, CMD_SET_RADIO_TX_POWER, CMD_RESET_PATH, CMD_SET_ADVERT_LATLON, CMD_REMOVE_CONTACT, CMD_SET_TUNING_PARAMS,
        CMD_IMPORT_PRIVATE_KEY, CMD_SET_CHANNEL, CMD_SET_DEVICE_PIN, CMD_SET_OTHER_PARAMS, CMD_SET_CUSTOM_VAR, CMD_FACTORY_RESET, CMD_SET_FLOOD_SCOPE,
        CMD_SET_AUTOADD_CONFIG, CMD_SET_PATH_HASH_MODE, CMD_SET_DEFAULT_FLOOD_SCOPE)
    private val SYNC_REPLIES = setOf(RESP_CONTACT_MSG_RECV, RESP_CHANNEL_MSG_RECV, RESP_CONTACT_MSG_RECV_V3, RESP_CHANNEL_MSG_RECV_V3,
        RESP_CHANNEL_DATA_RECV, RESP_NO_MORE_MESSAGES)

    /**
     * Whether a reply with code [reply] answers command [cmd] (per the firmware's handlers). Keeps a reply that arrives
     * after its command timed out from being taken as the answer to the next one. Errors answer anything.
     */
    fun answers(cmd: Int, reply: Int): Boolean {
        if (reply == RESP_ERR || reply == RESP_DISABLED) return true
        return when (cmd) {
            CMD_APP_START -> reply == RESP_SELF_INFO
            CMD_DEVICE_QUERY -> reply == RESP_DEVICE_INFO
            CMD_GET_CONTACTS -> reply == RESP_END_OF_CONTACTS
            CMD_GET_DEVICE_TIME -> reply == RESP_CURR_TIME
            CMD_SYNC_NEXT_MESSAGE -> reply in SYNC_REPLIES
            CMD_GET_BATT_AND_STORAGE -> reply == RESP_BATT_AND_STORAGE
            CMD_EXPORT_PRIVATE_KEY -> reply == RESP_PRIVATE_KEY
            CMD_GET_CHANNEL -> reply == RESP_CHANNEL_INFO
            CMD_GET_CUSTOM_VARS -> reply == RESP_CUSTOM_VARS
            CMD_GET_TUNING_PARAMS -> reply == RESP_TUNING_PARAMS
            CMD_GET_STATS -> reply == RESP_STATS
            CMD_GET_AUTOADD_CONFIG -> reply == RESP_AUTOADD_CONFIG
            CMD_GET_ALLOWED_REPEAT_FREQ -> reply == RESP_ALLOWED_REPEAT_FREQ
            CMD_GET_DEFAULT_FLOOD_SCOPE -> reply == RESP_DEFAULT_FLOOD_SCOPE
            CMD_RUN_CLI_COMMAND -> reply == RESP_CLI_REPLY
            CMD_SEND_TXT_MSG, CMD_SEND_LOGIN, CMD_SEND_STATUS_REQ, CMD_SEND_TRACE_PATH, CMD_SEND_TELEMETRY_REQ, CMD_SEND_BINARY_REQ -> reply == RESP_SENT
            CMD_SEND_CHANNEL_TXT_MSG, CMD_SEND_CHANNEL_DATA -> reply == RESP_OK || reply == RESP_SENT // differs between firmware versions
            CMD_SEND_CONTROL_DATA -> reply == RESP_OK || reply == RESP_ERR
            in OK_ONLY -> reply == RESP_OK
            else -> true
        }
    }

    /** What an RESP_ERR or RESP_DISABLED reply means, in plain words. */
    fun errorText(f: ByteArray, what: String): String = when {
        f.isEmpty() -> "$what: no answer"
        (f[0].toInt() and 0xFF) == RESP_DISABLED -> "$what: turned off in this radio's firmware build"
        (f[0].toInt() and 0xFF) != RESP_ERR -> "$what: unexpected answer from the radio"
        else -> what + ": " + when (f.getOrNull(1)?.toInt()) {
            1 -> "this radio's firmware doesn't support it (update MeshCore)"
            2 -> "not found"
            3 -> "the radio's table is full"
            4 -> "the radio isn't ready for that"
            5 -> "the radio couldn't save it"
            6 -> "the radio says that value isn't allowed"
            else -> "the radio refused"
        }
    }

    const val PUSH_ADVERT = 0x80; const val PUSH_PATH_UPDATED = 0x81; const val PUSH_SEND_CONFIRMED = 0x82
    const val PUSH_MSG_WAITING = 0x83; const val PUSH_LOGIN_SUCCESS = 0x85; const val PUSH_LOGIN_FAIL = 0x86
    const val PUSH_STATUS_RESPONSE = 0x87; const val PUSH_TRACE_DATA = 0x89; const val PUSH_NEW_ADVERT = 0x8A
    const val PUSH_TELEMETRY_RESPONSE = 0x8B; const val PUSH_BINARY_RESPONSE = 0x8C
    const val PUSH_CONTACT_DELETED = 0x8F; const val PUSH_CONTACTS_FULL = 0x90
    const val PUSH_LOG_RX_DATA = 0x88
    /** A control packet heard on air: [0x8E][snr×4][rssi][path length][payload]. */
    const val PUSH_CONTROL_DATA = 0x8E
    /** Control packet types (upper four bits of the first payload byte). */
    const val CTL_DISCOVER_REQ = 0x80; const val CTL_DISCOVER_RESP = 0x90
    const val CMD_SET_FLOOD_SCOPE = 54
    /** Region transport key: first 16 bytes of SHA-256("#" + name), name case kept as typed. */
    fun regionKey(bareName: String): ByteArray = java.security.MessageDigest.getInstance("SHA-256").digest(("#" + bareName).toByteArray()).copyOf(16)
    const val PAYLOAD_GRP_TXT = 0x05

    /** One on-air packet from the RX log push: SNR/RSSI plus the parts of the raw packet we need. */
    data class RxPacket(val snr: Float, val rssi: Int, val routeType: Int, val payloadType: Int, val hops: Int, val lastHop: String?, val channelHash: Int?,
                        val path: List<String> = emptyList(), val payload: ByteArray = ByteArray(0), val bytes: Int = 0)

    /**
     * PUSH_LOG_RX_DATA: [0x88][snr×4 int8][rssi int8][raw packet]. Raw packet: header (route type bits 0–1,
     * payload type bits 2–5), 4 transport-code bytes for transport routes, a path-length byte (low 6 bits =
     * hops, top 2 bits = hash size − 1), the path, then the payload. Group text payloads start with the channel hash.
     */
    fun parseRxLog(f: ByteArray): RxPacket? {
        if (f.size < 5 || (f[0].toInt() and 0xFF) != PUSH_LOG_RX_DATA) return null
        val snr = f[1] / 4f
        val rssi = f[2].toInt()
        var i = 3
        val header = f[i++].toInt() and 0xFF
        val route = header and 0x03
        val ptype = (header shr 2) and 0x0F
        if (route == 0 || route == 3) i += 4
        if (i >= f.size) return null
        val pl = f[i++].toInt() and 0xFF
        val hops = pl and 0x3F
        val hashSize = (pl shr 6) + 1
        val pathBytes = hops * hashSize
        if (i + pathBytes > f.size) return null
        val path = (0 until hops).map { h -> hex(f.copyOfRange(i + h * hashSize, i + (h + 1) * hashSize)) }
        i += pathBytes
        val ch = if (ptype == PAYLOAD_GRP_TXT && i < f.size) f[i].toInt() and 0xFF else null
        return RxPacket(snr, rssi, route, ptype, hops, path.lastOrNull(), ch, path, f.copyOfRange(i, f.size), f.size - 3)
    }

    /** What the payload type bits of a packet header mean, for the packet log. */
    fun payloadTypeName(t: Int): String = when (t) {
        0x00 -> "Request"; 0x01 -> "Response"; 0x02 -> "Direct message"; 0x03 -> "Ack"; 0x04 -> "Advert"; 0x05 -> "Channel message"
        0x06 -> "Channel data"; 0x07 -> "Anonymous request"; 0x08 -> "Path"; 0x09 -> "Trace"; 0x0A -> "Multipart"; 0x0B -> "Control"
        0x0F -> "Raw"; else -> "Type $t"
    }
    fun routeTypeName(r: Int): String = when (r) { 0 -> "Flood (region)"; 1 -> "Flood"; 2 -> "Direct"; 3 -> "Direct (region)"; else -> "?" }

    /** A channel message opened from its on-air bytes: the sender's time, the text type and "Name: text". */
    data class GroupText(val timestamp: Int, val txtType: Int, val text: String)

    /**
     * Opens a group text payload ([channel hash][2-byte MAC][AES-128 blocks]) with a channel's 16-byte [secret]:
     * the MAC is the first two bytes of HMAC-SHA256 over the blocks, and the blocks hold
     * [time, 4 LE][flags][text], padded with zeros. Null when the key doesn't fit.
     */
    fun openGroupText(payload: ByteArray, secret: ByteArray): GroupText? {
        if (payload.size < 3 + 16 || (payload.size - 3) % 16 != 0 || secret.size < 16) return null
        val key = secret.copyOf(16)
        if ((payload[0].toInt() and 0xFF) != channelHash(key)) return null
        val blocks = payload.copyOfRange(3, payload.size)
        val mac = javax.crypto.Mac.getInstance("HmacSHA256").apply { init(javax.crypto.spec.SecretKeySpec(key.copyOf(32), "HmacSHA256")) }.doFinal(blocks)
        if (mac[0] != payload[1] || mac[1] != payload[2]) return null
        val plain = runCatching {
            javax.crypto.Cipher.getInstance("AES/ECB/NoPadding").apply { init(javax.crypto.Cipher.DECRYPT_MODE, javax.crypto.spec.SecretKeySpec(key, "AES")) }.doFinal(blocks)
        }.getOrNull() ?: return null
        if (plain.size < 5) return null
        val ts = ByteBuffer.wrap(plain, 0, 4).order(ByteOrder.LITTLE_ENDIAN).int
        var end = plain.size
        while (end > 5 && plain[end - 1].toInt() == 0) end--
        return GroupText(ts, (plain[4].toInt() and 0xFF) shr 2, String(plain, 5, end - 5, Charsets.UTF_8))
    }

    /** Builds the on-air payload [openGroupText] reads (used by tests and the radio simulator). */
    fun sealGroupText(secret: ByteArray, timestamp: Int, text: String, txtType: Int = TXT_PLAIN): ByteArray {
        val key = secret.copyOf(16)
        val body = ByteBuffer.allocate(5).order(ByteOrder.LITTLE_ENDIAN).putInt(timestamp).put((txtType shl 2).toByte()).array() + text.toByteArray()
        val padded = body.copyOf((body.size + 15) / 16 * 16)
        val blocks = javax.crypto.Cipher.getInstance("AES/ECB/NoPadding").apply { init(javax.crypto.Cipher.ENCRYPT_MODE, javax.crypto.spec.SecretKeySpec(key, "AES")) }.doFinal(padded)
        val mac = javax.crypto.Mac.getInstance("HmacSHA256").apply { init(javax.crypto.spec.SecretKeySpec(key.copyOf(32), "HmacSHA256")) }.doFinal(blocks)
        return byteArrayOf(channelHash(key).toByte(), mac[0], mac[1]) + blocks
    }

    /** Hop count from a packed path-length byte (low 6 bits; the top 2 are the hash size). 0xFF = sent direct, not flooded: null. */
    /** Characters the firmware's name check refuses (":" would also break "Name: text" channel messages). */
    const val NAME_FORBIDDEN = "[]\\:,?*"

    fun hopCount(pathLen: Int): Int? = if (pathLen == 0xFF) null else pathLen and 0x3F

    /** The 1-byte channel hash MeshCore puts on group packets: first byte of SHA-256 of the 16-byte secret. */
    fun channelHash(secret: ByteArray): Int = java.security.MessageDigest.getInstance("SHA-256").digest(secret)[0].toInt() and 0xFF

    /**
     * The id MeshCore analyzers file a packet under: the first 8 bytes of SHA-256 over the payload type and the payload, in
     * hex. The route it took isn't part of it, so every copy of a packet has the same one. (Not for trace packets.)
     */
    fun contentHash(payloadType: Int, payload: ByteArray): String =
        hex(java.security.MessageDigest.getInstance("SHA-256").digest(byteArrayOf(payloadType.toByte()) + payload), 8)

    const val TXT_PLAIN = 0; const val TXT_CLI_DATA = 1; const val TXT_SIGNED_PLAIN = 2
    const val PUB_KEY_SIZE = 32; const val MAX_PATH_SIZE = 64; const val MAX_TEXT_LEN = 160
    const val APP_PROTOCOL_VER = 3
    const val ADV_TYPE_CHAT = 1; const val ADV_TYPE_REPEATER = 2; const val ADV_TYPE_ROOM = 3; const val ADV_TYPE_SENSOR = 4

    private fun buf(n: Int): ByteBuffer = ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN)
    private fun now() = (System.currentTimeMillis() / 1000).toInt()

    fun appStart(appName: String = "Highbridge"): ByteArray =
        byteArrayOf(CMD_APP_START.toByte(), APP_PROTOCOL_VER.toByte(), 0, 0, 0, 0, 0, 0) + appName.toByteArray()
    fun deviceQuery() = byteArrayOf(CMD_DEVICE_QUERY.toByte(), APP_PROTOCOL_VER.toByte())
    fun getContacts() = byteArrayOf(CMD_GET_CONTACTS.toByte())
    fun syncNext() = byteArrayOf(CMD_SYNC_NEXT_MESSAGE.toByte())
    fun selfAdvert(flood: Boolean = true) = byteArrayOf(CMD_SEND_SELF_ADVERT.toByte(), if (flood) 1 else 0)
    fun battery() = byteArrayOf(CMD_GET_BATT_AND_STORAGE.toByte())
    fun getChannel(idx: Int) = byteArrayOf(CMD_GET_CHANNEL.toByte(), idx.toByte())
    fun setTime(epochSec: Int = now()) = buf(5).put(CMD_SET_DEVICE_TIME.toByte()).putInt(epochSec).array()
    /** Cut at 31 bytes without splitting a multi-byte character (an emoji or "ø" at the end). */
    fun setAdvertName(name: String) = byteArrayOf(CMD_SET_ADVERT_NAME.toByte()) + utf8Cap(name.trim(), 31)
    fun setLatLon(lat: Double, lon: Double) = buf(9).put(CMD_SET_ADVERT_LATLON.toByte()).putInt((lat * 1e6).toInt()).putInt((lon * 1e6).toInt()).array()
    fun reboot() = byteArrayOf(CMD_REBOOT.toByte()) + "reboot".toByteArray()

    /** A direct message. Retries keep the first try's [timestamp] and count up [attempt], so the receiver drops duplicates. */
    fun sendText(recipientPrefix6: ByteArray, text: String, attempt: Int = 0, txtType: Int = TXT_PLAIN, timestamp: Int = now()): ByteArray {
        require(recipientPrefix6.size >= 6)
        val t = utf8Cap(text, MAX_TEXT_LEN)
        return buf(13 + t.size).put(CMD_SEND_TXT_MSG.toByte()).put(txtType.toByte()).put(attempt.coerceIn(0, 3).toByte()).putInt(timestamp)
            .put(recipientPrefix6, 0, 6).put(t).array()
    }

    fun sendChannelText(channelIdx: Int, text: String, timestamp: Int = now()): ByteArray {
        val t = utf8Cap(text, MAX_TEXT_LEN)
        return buf(7 + t.size).put(CMD_SEND_CHANNEL_TXT_MSG.toByte()).put(TXT_PLAIN.toByte()).put(channelIdx.toByte()).putInt(timestamp).put(t).array()
    }

    /** Binary datagram on a group channel, flooded (path 0xFF). Used for photo / voice chunks. */
    fun sendChannelData(channelIdx: Int, data: ByteArray, dataType: Int = DATA_TYPE_HIGHBRIDGE): ByteArray =
        byteArrayOf(CMD_SEND_CHANNEL_DATA.toByte(), channelIdx.toByte(), 0xFF.toByte(), dataType.toByte(), (dataType shr 8).toByte()) + data
    const val DATA_TYPE_HIGHBRIDGE = 0x4248

    data class ChannelData(val channelIdx: Int, val dataType: Int, val data: ByteArray, val snr: Float)
    fun parseChannelData(f: ByteArray): ChannelData? {
        if (f.size < 9) return null
        val len = f[8].toInt() and 0xFF
        if (f.size < 9 + len) return null
        return ChannelData(f[4].toInt() and 0xFF, (f[6].toInt() and 0xFF) or ((f[7].toInt() and 0xFF) shl 8), f.copyOfRange(9, 9 + len), f[1] / 4f)
    }

    /** 128-bit secret only; the firmware rejects 256-bit channel keys. */
    fun setChannel(idx: Int, name: String, secret16: ByteArray): ByteArray {
        require(secret16.size == 16) { "MeshCore channel secrets are 16 bytes" }
        val n = ByteArray(32); utf8Cap(name, 31).copyInto(n)
        return byteArrayOf(CMD_SET_CHANNEL.toByte(), idx.toByte()) + n + secret16
    }

    fun setRadio(freqKhz: Int, bwHz: Int, sf: Int, cr: Int): ByteArray {
        require(freqKhz in 150_000..2_500_000 && bwHz in 7_000..500_000 && sf in 5..12 && cr in 5..8) { "Radio settings out of range" }
        return buf(11).put(CMD_SET_RADIO_PARAMS.toByte()).putInt(freqKhz).putInt(bwHz).put(sf.toByte()).put(cr.toByte()).array()
    }

    /**
     * Radio parameters with the client-repeat flag (firmware 9+). Firmware 9+ reads a missing flag as "off", so always
     * send it to keep the radio's current choice.
     */
    fun setRadio(freqKhz: Int, bwHz: Int, sf: Int, cr: Int, repeat: Boolean): ByteArray = setRadio(freqKhz, bwHz, sf, cr) + byteArrayOf(if (repeat) 1 else 0)

    fun setTxPower(dbm: Int) = byteArrayOf(CMD_SET_RADIO_TX_POWER.toByte(), dbm.coerceIn(-9, 30).toByte())
    fun getDeviceTime() = byteArrayOf(CMD_GET_DEVICE_TIME.toByte())
    fun getTuning() = byteArrayOf(CMD_GET_TUNING_PARAMS.toByte())
    /** RX delay base and airtime factor are sent ×1000 as integers. */
    fun setTuning(rxDelayBase: Float, airtimeFactor: Float): ByteArray =
        buf(9).put(CMD_SET_TUNING_PARAMS.toByte()).putInt((rxDelayBase * 1000).toInt().coerceAtLeast(0)).putInt((airtimeFactor * 1000).toInt().coerceAtLeast(0)).array()
    /** Telemetry modes: 0 deny, 1 only contacts given permission (contact flags bits 1-3; bit 0 is favorite), 2 everyone. */
    fun setOtherParams(manualAddContacts: Boolean, telemetryBase: Int, telemetryLoc: Int, telemetryEnv: Int, advertLocShare: Boolean, multiAcks: Int): ByteArray =
        byteArrayOf(CMD_SET_OTHER_PARAMS.toByte(), if (manualAddContacts) 1 else 0,
            ((telemetryEnv.coerceIn(0, 2) shl 4) or (telemetryLoc.coerceIn(0, 2) shl 2) or telemetryBase.coerceIn(0, 2)).toByte(),
            if (advertLocShare) 1 else 0, multiAcks.coerceIn(0, 255).toByte())
    /** 0 lets the firmware pick (shown on the radio's screen); otherwise a 6-digit PIN. */
    fun setDevicePin(pin: Int): ByteArray {
        require(pin == 0 || pin in 100_000..999_999) { "A Bluetooth PIN is 6 digits (or 0 to let the radio choose)" }
        return buf(5).put(CMD_SET_DEVICE_PIN.toByte()).putInt(pin).array()
    }
    fun getCustomVars() = byteArrayOf(CMD_GET_CUSTOM_VARS.toByte())
    fun setCustomVar(name: String, value: String): ByteArray {
        require(name.isNotBlank() && ':' !in name && ',' !in value) { "Bad setting name or value" }
        return byteArrayOf(CMD_SET_CUSTOM_VAR.toByte()) + "$name:$value".toByteArray()
    }
    fun factoryReset() = byteArrayOf(CMD_FACTORY_RESET.toByte()) + "reset".toByteArray()
    fun getStats(type: Int) = byteArrayOf(CMD_GET_STATS.toByte(), type.toByte())
    const val STATS_CORE = 0; const val STATS_RADIO = 1; const val STATS_PACKETS = 2
    const val AUTOADD_OVERWRITE_OLDEST = 0x01; const val AUTOADD_CHAT = 0x02; const val AUTOADD_REPEATER = 0x04
    const val AUTOADD_ROOM = 0x08; const val AUTOADD_SENSOR = 0x10
    fun getAutoAdd() = byteArrayOf(CMD_GET_AUTOADD_CONFIG.toByte())
    /** [maxHops]: 0 = any distance, 1 = direct only, N = up to N-1 hops (max 64). */
    fun setAutoAdd(config: Int, maxHops: Int) = byteArrayOf(CMD_SET_AUTOADD_CONFIG.toByte(), config.toByte(), maxHops.coerceIn(0, 64).toByte())
    fun getAllowedRepeatFreqs() = byteArrayOf(CMD_GET_ALLOWED_REPEAT_FREQ.toByte())
    /** Path hash size: 0 = 1 byte per hop, 1 = 2 bytes, 2 = 3 bytes (firmware 10+). */
    fun setPathHashMode(mode: Int): ByteArray {
        require(mode in 0..2) { "Path hash mode is 0, 1 or 2" }
        return byteArrayOf(CMD_SET_PATH_HASH_MODE.toByte(), 0, mode.toByte())
    }
    fun getDefaultScope() = byteArrayOf(CMD_GET_DEFAULT_FLOOD_SCOPE.toByte())
    /** The region the radio scopes flood packets to by default, saved on the radio; null clears it. */
    fun setDefaultScope(region: String?): ByteArray {
        val bare = region?.trim()?.removePrefix("#")?.takeIf { it.isNotEmpty() } ?: return byteArrayOf(CMD_SET_DEFAULT_FLOOD_SCOPE.toByte())
        val name = bare.toByteArray()
        require(name.size in 1..30) { "Region names are up to 30 characters" }
        val n = ByteArray(31); name.copyInto(n)
        return byteArrayOf(CMD_SET_DEFAULT_FLOOD_SCOPE.toByte()) + n + regionKey(bare)
    }
    fun exportPrivateKey() = byteArrayOf(CMD_EXPORT_PRIVATE_KEY.toByte())
    fun importPrivateKey(key64: ByteArray): ByteArray {
        require(key64.size == 64) { "A MeshCore private key is 64 bytes (128 hex characters)" }
        return byteArrayOf(CMD_IMPORT_PRIVATE_KEY.toByte()) + key64
    }
    fun resetPath(pubKey: ByteArray) = byteArrayOf(CMD_RESET_PATH.toByte()) + pubKey.also { require(it.size == PUB_KEY_SIZE) }
    fun removeContact(pubKey: ByteArray) = byteArrayOf(CMD_REMOVE_CONTACT.toByte()) + pubKey
    fun login(pubKey: ByteArray, password: String) = byteArrayOf(CMD_SEND_LOGIN.toByte()) + pubKey + password.toByteArray().take(15).toByteArray()
    fun statusRequest(pubKey: ByteArray) = byteArrayOf(CMD_SEND_STATUS_REQ.toByte()) + pubKey
    fun telemetryRequest(pubKey: ByteArray) = byteArrayOf(CMD_SEND_TELEMETRY_REQ.toByte(), 0, 0, 0) + pubKey
    /** Runs a command on the companion radio itself (firmware v14+). */
    fun localCli(command: String) = byteArrayOf(CMD_RUN_CLI_COMMAND.toByte()) + command.toByteArray()
    /** Remote repeater CLI: a text message of type CLI_DATA to a logged-in repeater. */
    fun remoteCli(prefix6: ByteArray, command: String, timestamp: Int = now()) = sendText(prefix6, command, txtType = TXT_CLI_DATA, timestamp = timestamp)

    /** [flags] bits 0–1 give each hop's hash size: 0 = 1 byte, 1 = 2 bytes, 2 = 4 bytes. */
    fun tracePath(tag: Int, path: ByteArray, flags: Int = 0): ByteArray =
        buf(10 + path.size).put(CMD_SEND_TRACE_PATH.toByte()).putInt(tag).putInt(0).put(flags.toByte()).put(path).array()

    /** Trace flags for a hop id of [bytes] bytes (1, 2 or 4; traces can't use 3), or null. */
    fun traceFlags(bytes: Int): Int? = when (bytes) { 1 -> 0; 2 -> 1; 4 -> 2; else -> null }

    /**
     * Asks every repeater (and room server) in direct range to answer with its key and how well it heard us: a zero-hop
     * control packet [0x80][node types wanted][tag 4 LE][since 4 LE]. Answers arrive as [PUSH_CONTROL_DATA].
     */
    fun discoverRequest(tag: Int, types: Int = (1 shl ADV_TYPE_REPEATER) or (1 shl ADV_TYPE_ROOM), since: Int = 0): ByteArray =
        buf(11).put(CMD_SEND_CONTROL_DATA.toByte()).put(CTL_DISCOVER_REQ.toByte()).put(types.toByte()).putInt(tag).putInt(since).array()

    /**
     * One answer to a discovery request: how we heard it ([snr], [rssi]), and in it the node's type, how well it heard
     * us ([remoteSnr]), the request's [tag] and its public key (8 bytes or all 32).
     */
    data class DiscoverReply(val snr: Float, val rssi: Int, val pathLen: Int, val nodeType: Int, val remoteSnr: Float, val tag: Int, val publicKey: ByteArray) {
        /** The first [bytes] bytes of the key in hex: the id repeaters use in paths. */
        fun id(bytes: Int = 1): String = hex(publicKey.copyOf(minOf(publicKey.size, bytes.coerceIn(1, 4))))
        override fun equals(other: Any?) = other is DiscoverReply && other.tag == tag && other.publicKey.contentEquals(publicKey) && other.snr == snr
        override fun hashCode() = tag * 31 + publicKey.contentHashCode()
    }

    fun parseDiscoverReply(f: ByteArray): DiscoverReply? {
        if (f.size < 4 + 6 + 8 || (f[0].toInt() and 0xFF) != PUSH_CONTROL_DATA) return null
        val p = 4
        if ((f[p].toInt() and 0xF0) != CTL_DISCOVER_RESP) return null
        val tag = ByteBuffer.wrap(f, p + 2, 4).order(ByteOrder.LITTLE_ENDIAN).int
        return DiscoverReply(f[1] / 4f, f[2].toInt(), f[3].toInt() and 0xFF, f[p].toInt() and 0x0F, f[p + 1] / 4f, tag, f.copyOfRange(p + 6, f.size))
    }

    /**
     * Contact flags: bit 0 marks a favorite; bits 1–3 let that contact read this radio's battery, position and
     * sensor telemetry when the matching telemetry setting is "only contacts I allow".
     */
    const val CONTACT_FAVORITE = 0x01; const val CONTACT_TELEM_BASE = 0x02; const val CONTACT_TELEM_LOC = 0x04; const val CONTACT_TELEM_ENV = 0x08
    /** Bit 4 (firmware 1.18+): this contact may run command-line commands on this radio over the mesh. */
    const val CONTACT_REMOTE_CLI = 0x10

    /** A request to a repeater, room server or sensor (status, access list, neighbours…); the answer comes back as PUSH_BINARY_RESPONSE. */
    fun binaryRequest(pubKey: ByteArray, data: ByteArray): ByteArray {
        require(pubKey.size == PUB_KEY_SIZE)
        return byteArrayOf(CMD_SEND_BINARY_REQ.toByte()) + pubKey + data
    }
    const val REQ_ACCESS_LIST = 0x05

    /** Path hash size in bytes (1–3) for firmware path hash mode 0–2, and the most hops a path that size can hold. */
    fun hashBytes(mode: Int) = mode.coerceIn(0, 2) + 1
    fun maxHops(hashBytes: Int) = minOf(63, MAX_PATH_SIZE / hashBytes.coerceIn(1, 3))

    /** One line of a repeater's "neighbors" answer: "<8 hex>:<seconds ago>:<SNR × 4>". */
    data class Neighbour(val prefixHex: String, val secondsAgo: Long, val snr: Float)
    fun parseNeighbours(text: String): List<Neighbour> = text.lines().mapNotNull { l ->
        val p = l.trim().removePrefix(">").trim().split(':')
        if (p.size < 3 || p[0].length < 2 || !p[0].all { it in "0123456789abcdefABCDEF" }) null
        else Neighbour(p[0].lowercase(), p[1].trim().toLongOrNull() ?: return@mapNotNull null, (p[2].trim().toIntOrNull() ?: 0) / 4f)
    }

    /** A repeater's access list answer: 6-byte key prefix and a role (0 guest, 1 read only, 2 read and write, 3 admin) per entry. */
    fun parseAccessList(data: ByteArray): List<Pair<String, Int>> = (0 until data.size / 7).map { i -> hex(data.copyOfRange(i * 7, i * 7 + 6)) to (data[i * 7 + 6].toInt() and 3) }

    /** "region list allowed/denied" answers: names joined by commas ("-none-" when empty). */
    fun parseRegionNames(text: String): List<String> = text.trim().removePrefix(">").trim().takeUnless { it == "-none-" }
        ?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList()

    /** Rewrites a contact with a hand-edited path (the visual path editor). [path] holds 1-byte repeater hashes. */
    fun updateContactPath(c: Contact, path: ByteArray?): ByteArray = updateContactHops(c, path?.map { byteArrayOf(it) })

    /** Same, with one entry per hop; every hop must be the same size (1, 2 or 3 bytes). Null = flood. */
    fun updateContactHops(c: Contact, hops: List<ByteArray>?, flags: Int = c.flags): ByteArray {
        val b = buf(1 + 32 + 3 + 64 + 32 + 4 + 8)
        b.put(CMD_ADD_UPDATE_CONTACT.toByte()).put(c.publicKey).put(c.type.toByte()).put(flags.toByte())
        val bytes = hops?.let { h ->
            val size = h.firstOrNull()?.size ?: 1
            require(size in 1..3 && h.all { it.size == size }) { "Every hop on a path must be the same size (1, 2 or 3 bytes)" }
            require(h.size <= 63 && h.size * size <= MAX_PATH_SIZE) { "That path is too long" }
            b.put((((size - 1) shl 6) or h.size).toByte())
            h.fold(ByteArray(0)) { acc, x -> acc + x }
        }
        if (bytes == null) b.put(0xFF.toByte())
        val p = ByteArray(MAX_PATH_SIZE); bytes?.copyInto(p); b.put(p)
        val n = ByteArray(32); utf8Cap(c.name, 31).copyInto(n); b.put(n)
        b.putInt(c.lastAdvert).putInt((c.lat * 1e6).toInt()).putInt((c.lon * 1e6).toInt())
        return b.array()
    }

    /** MeshCore app contact link: meshcore://contact/add?name=…&public_key=<64 hex>&type=<1 chat, 2 repeater, 3 room, 4 sensor>. */
    fun contactUri(name: String, publicKey: ByteArray, type: Int): String =
        "meshcore://contact/add?name=" + java.net.URLEncoder.encode(name, "UTF-8").replace("+", "%20") + "&public_key=" + hex(publicKey) + "&type=$type"

    /**
     * Contacts as a JSON file to back up or move to another radio: {"format":"meshcore-contacts","contacts":[{name,
     * public_key, type, latitude, longitude, out_path}]}. [ContactsJson.read] also takes a plain array, and entries
     * that use "publicKey"/"adv_name" or a meshcore://contact/add link.
     */
    object ContactsJson {
        fun write(contacts: Collection<Contact>): String {
            val a = org.json.JSONArray()
            contacts.sortedBy { it.name.lowercase() }.forEach { c ->
                val o = org.json.JSONObject().put("name", c.name).put("public_key", hex(c.publicKey)).put("type", c.type)
                if (c.lat != 0.0 || c.lon != 0.0) o.put("latitude", c.lat).put("longitude", c.lon)
                c.hops?.let { h -> o.put("out_path", hex(c.path, h * c.hashSize)).put("out_path_hash_size", c.hashSize) }
                a.put(o)
            }
            return org.json.JSONObject().put("format", "meshcore-contacts").put("v", 1).put("contacts", a).toString(2)
        }

        /** Every contact in [json] that has a name and a 32-byte public key; paths aren't kept, so each one floods first. */
        fun read(json: String): List<Contact> {
            val t = json.trim()
            val arr = if (t.startsWith("[")) org.json.JSONArray(t) else org.json.JSONObject(t).optJSONArray("contacts") ?: org.json.JSONArray()
            val now = (System.currentTimeMillis() / 1000).toInt()
            return (0 until arr.length()).mapNotNull { i ->
                val any = arr.opt(i)
                if (any is String) return@mapNotNull parseContactUri(any)
                val o = any as? org.json.JSONObject ?: return@mapNotNull null
                o.optString("uri").takeIf { it.isNotBlank() }?.let { return@mapNotNull parseContactUri(it) }
                val keyHex = o.optString("public_key").ifBlank { o.optString("publicKey") }.trim()
                val key = runCatching { unhex(keyHex) }.getOrNull()?.takeIf { it.size == 32 && keyHex.length == 64 } ?: return@mapNotNull null
                val name = o.optString("name").ifBlank { o.optString("adv_name") }.trim().take(31).ifBlank { return@mapNotNull null }
                Contact(key, o.optInt("type", 1).coerceIn(1, 4), 0, 0xFF, ByteArray(MAX_PATH_SIZE), name, now,
                    o.optDouble("latitude", 0.0).takeIf { !it.isNaN() } ?: 0.0, o.optDouble("longitude", 0.0).takeIf { !it.isNaN() } ?: 0.0)
            }.distinctBy { hex(it.publicKey) }
        }
    }

    fun parseContactUri(uri: String): Contact? = runCatching {
        if (!uri.startsWith("meshcore://contact/add", true)) return null
        val q = uri.substringAfter('?', "").split('&').mapNotNull { kv -> kv.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to java.net.URLDecoder.decode(it[1], "UTF-8") } }.toMap()
        val key = unhex(q["public_key"] ?: return null).takeIf { it.size == 32 } ?: return null
        val name = q["name"]?.take(31) ?: return null
        Contact(key, q["type"]?.toIntOrNull()?.coerceIn(1, 4) ?: 1, 0, 0xFF, ByteArray(MAX_PATH_SIZE), name, (System.currentTimeMillis() / 1000).toInt(), 0.0, 0.0)
    }.getOrNull()

    /**
     * Cayenne LPP from a telemetry reply: [0x8B][reserved][6-byte key prefix][channel, type, value]…
     * Returns battery volts (channel 1), temperature °C, humidity %, pressure hPa, and every other sensor
     * value in [Lpp.readings] (light, current, power, energy, distance, gas, analog inputs and so on).
     */
    data class Lpp(val voltage: Float? = null, val temperatureC: Float? = null, val humidityPct: Float? = null, val pressureHpa: Float? = null,
                   val readings: List<org.highbridge.core.protocol.SensorReading> = emptyList())
    fun parseTelemetry(f: ByteArray): Pair<String, Lpp>? {
        if (f.size < 8) return null
        val prefix = hex(f.copyOfRange(2, 8))
        var out = Lpp(); var i = 8
        val extra = ArrayList<org.highbridge.core.protocol.SensorReading>()
        fun u8(o: Int) = f[o].toInt() and 0xFF
        fun u16(o: Int) = (u8(o) shl 8) or u8(o + 1)
        fun s16(o: Int) = u16(o).toShort().toInt()
        fun u32(o: Int) = (u8(o).toLong() shl 24) or (u8(o + 1).toLong() shl 16) or (u8(o + 2).toLong() shl 8) or u8(o + 3).toLong()
        fun read(name: String, ch: Int, v: Double, unit: String) {
            extra += org.highbridge.core.protocol.SensorReading(if (ch > 1) "$name $ch" else name, v, unit)
        }
        while (i + 2 <= f.size) {
            val ch = u8(i); val type = u8(i + 1); val d = i + 2
            val len = LPP_SIZES[type] ?: break
            if (d + len > f.size) break
            when (type) {
                // Channel 1 is the node's own battery; other channels are sensors.
                0x74 -> if (ch <= 1 || out.voltage == null) out = out.copy(voltage = u16(d) / 100f) else read("Voltage", ch, u16(d) / 100.0, "V")
                0x67 -> if (out.temperatureC == null) out = out.copy(temperatureC = s16(d) / 10f) else read("Temperature", ch, s16(d) / 10.0, "°C")
                0x68 -> if (out.humidityPct == null) out = out.copy(humidityPct = u8(d) / 2f) else read("Humidity", ch, u8(d) / 2.0, "%")
                0x73 -> if (out.pressureHpa == null) out = out.copy(pressureHpa = u16(d) / 10f) else read("Air pressure", ch, u16(d) / 10.0, "hPa")
                0x00 -> read("Digital input", ch, u8(d).toDouble(), "")
                0x01 -> read("Digital output", ch, u8(d).toDouble(), "")
                0x02 -> read("Analog input", ch, s16(d) / 100.0, "")
                0x03 -> read("Analog output", ch, s16(d) / 100.0, "")
                0x64 -> read("Sensor", ch, u32(d).toDouble(), "")
                0x65 -> read("Light", ch, u16(d).toDouble(), "lx")
                0x66 -> read("Presence", ch, u8(d).toDouble(), "")
                0x75 -> read("Current", ch, u16(d) / 1000.0, "A")
                0x76 -> read("Frequency", ch, u32(d).toDouble(), "Hz")
                0x78 -> read("Percentage", ch, u8(d).toDouble(), "%")
                0x79 -> read("Altitude", ch, s16(d).toDouble(), "m")
                0x7D -> read("Concentration", ch, u16(d).toDouble(), "ppm")
                0x80 -> read("Power", ch, u16(d).toDouble(), "W")
                0x82 -> read("Distance", ch, u32(d) / 1000.0, "m")
                0x83 -> read("Energy", ch, u32(d) / 1000.0, "kWh")
                0x84 -> read("Direction", ch, u16(d).toDouble(), "°")
                0x8E -> read("Switch", ch, u8(d).toDouble(), "")
                else -> {} // accelerometer, gyro, GPS, colour, time: skipped
            }
            i = d + len
        }
        return prefix to out.copy(readings = extra)
    }

    /** Value sizes in bytes of the Cayenne LPP types MeshCore sensors send (ElectronicCats CayenneLPP). */
    private val LPP_SIZES = mapOf(0x00 to 1, 0x01 to 1, 0x02 to 2, 0x03 to 2, 0x64 to 4, 0x65 to 2, 0x66 to 1, 0x67 to 2, 0x68 to 1,
        0x71 to 6, 0x73 to 2, 0x74 to 2, 0x75 to 2, 0x76 to 4, 0x78 to 1, 0x79 to 2, 0x7D to 2, 0x80 to 2, 0x82 to 4, 0x83 to 4,
        0x84 to 2, 0x85 to 4, 0x86 to 6, 0x87 to 3, 0x88 to 9, 0x8E to 1)

    fun utf8Cap(s: String, max: Int): ByteArray {
        var bytes = s.toByteArray()
        if (bytes.size <= max) return bytes
        var end = s.length
        while (end > 0 && s.substring(0, end).toByteArray().size > max) end--
        bytes = s.substring(0, end).toByteArray()
        return bytes
    }

    fun hex(b: ByteArray, n: Int = b.size) = b.take(n).joinToString("") { "%02x".format(it) }
    fun unhex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    // ---------- parsing ----------

    data class Contact(
        val publicKey: ByteArray, val type: Int, val flags: Int, val pathLen: Int, val path: ByteArray,
        val name: String, val lastAdvert: Int, val lat: Double, val lon: Double,
    ) {
        val prefixHex get() = hex(publicKey, 6)
        val isRepeater get() = type == ADV_TYPE_REPEATER
        val isRoom get() = type == ADV_TYPE_ROOM
        /**
         * [pathLen] packs the hop count (low 6 bits) and the bytes per hop minus one (top 2 bits; firmware 1.11+ with
         * path hash mode 1 or 2). 0xFF = no known path, messages flood.
         */
        val hashSize: Int get() = if (pathLen == 0xFF) 1 else (pathLen shr 6) + 1
        val hops: Int? get() = if (pathLen == 0xFF) null else pathLen and 0x3F
        /** The path's raw bytes (hops × [hashSize]), or null when unknown. */
        val directPath: ByteArray? get() = hops?.let { n -> (n * hashSize).takeIf { it <= MAX_PATH_SIZE }?.let { path.copyOf(it) } }
        /** One entry per repeater on the path, each [hashSize] bytes. */
        fun pathHops(): List<ByteArray>? = directPath?.toList()?.chunked(hashSize)?.map { it.toByteArray() }
    }

    private fun cstr(b: ByteArray, off: Int, len: Int): String {
        val end = (off until minOf(b.size, off + len)).firstOrNull { b[it] == 0.toByte() } ?: minOf(b.size, off + len)
        return String(b, off, end - off)
    }

    fun parseContact(f: ByteArray): Contact? {
        if (f.size < 1 + 32 + 3 + 64 + 32 + 4) return null
        val bb = ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN)
        var i = 1
        val key = f.copyOfRange(i, i + 32); i += 32
        val type = f[i++].toInt() and 0xFF; val flags = f[i++].toInt() and 0xFF; val pathLen = f[i++].toInt() and 0xFF
        val path = f.copyOfRange(i, i + 64); i += 64
        val name = cstr(f, i, 32); i += 32
        val last = bb.getInt(i); i += 4
        val lat = if (f.size >= i + 8) bb.getInt(i) / 1e6 else 0.0
        val lon = if (f.size >= i + 8) bb.getInt(i + 4) / 1e6 else 0.0
        return Contact(key, type, flags, pathLen, path, name, last, lat, lon)
    }

    /**
     * Reply to APP_START. Telemetry modes: 0 deny, 1 only contacts given permission, 2 everyone. [advertLocShare]: put the position
     * in adverts. [multiAcks]: extra acknowledgement copies. [manualAddContacts]: only add contacts by hand.
     */
    data class SelfInfo(val txPower: Int, val maxTxPower: Int, val publicKey: ByteArray, val lat: Double, val lon: Double,
                        val freqKhz: Int, val bwHz: Int, val sf: Int, val cr: Int, val name: String,
                        val multiAcks: Int = 0, val advertLocShare: Boolean = false, val telemetryBase: Int = 0, val telemetryLoc: Int = 0,
                        val telemetryEnv: Int = 0, val manualAddContacts: Boolean = false)

    fun parseSelfInfo(f: ByteArray): SelfInfo? {
        if (f.size < 58) return null
        val bb = ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN)
        val key = f.copyOfRange(4, 36)
        val lat = bb.getInt(36) / 1e6; val lon = bb.getInt(40) / 1e6
        val freq = bb.getInt(48); val bw = bb.getInt(52)
        val tm = f[46].toInt() and 0xFF
        return SelfInfo(f[2].toInt(), f[3].toInt(), key, lat, lon, freq, bw, f[56].toInt(), f[57].toInt(), cstr(f, 58, f.size - 58),
            multiAcks = f[44].toInt() and 0xFF, advertLocShare = f[45].toInt() != 0, telemetryBase = tm and 0x03, telemetryLoc = (tm shr 2) and 0x03,
            telemetryEnv = (tm shr 4) and 0x03, manualAddContacts = f[47].toInt() != 0)
    }

    /**
     * [maxChannels] comes from firmware protocol 3 and later; older firmware has 8 channel slots. [blePin] 0 means the radio
     * picks one. [clientRepeat] (firmware 9+) and [pathHashMode] (10+) are null on older firmware.
     */
    data class DeviceInfo(val firmwareCode: Int, val buildDate: String, val manufacturer: String, val version: String, val maxChannels: Int = 8,
                          val maxContacts: Int = 0, val blePin: Int = 0, val clientRepeat: Boolean? = null, val pathHashMode: Int? = null) {
        /** True for WhisperOS, a firmware built on MeshCore that speaks the same companion protocol. */
        val isWhisperOS: Boolean get() = isWhisperOS(this)
        /** "MeshCore v1.11.0" or "WhisperOS 1.5.1". */
        val firmwareName: String get() = (if (isWhisperOS) "WhisperOS " + version.removePrefix("WhisperOS").trim().removePrefix("v") else "MeshCore $version").trim()
    }

    /** WhisperOS radios advertise as "Whisper-…" over Bluetooth until their owner renames them. */
    fun isWhisperOSName(bleName: String?): Boolean = bleName?.trim()?.startsWith("Whisper", ignoreCase = true) == true

    /**
     * WhisperOS reports a bare version ("1.5.1") and a build date like "08-Nov-2026"; stock MeshCore reports "v1.11.0"
     * and "13 Apr 2026". Either firmware naming itself settles it.
     */
    fun isWhisperOS(d: DeviceInfo): Boolean {
        if (listOf(d.version, d.manufacturer, d.buildDate).any { it.contains("whisper", ignoreCase = true) }) return true
        return Regex("""\d+\.\d+(\.\d+)?(-[0-9a-f]+)?""").matches(d.version.trim()) &&
            Regex("""\d{2}-[A-Za-z]{3}-\d{4}""").matches(d.buildDate.trim())
    }

    fun parseDeviceInfo(f: ByteArray): DeviceInfo? {
        val code = f.getOrNull(1)?.toInt()?.and(0xFF) ?: 0
        val maxCh = if (code >= 3 && f.size > 3) (f[3].toInt() and 0xFF).takeIf { it > 0 } ?: 8 else 8
        val maxContacts = if (code >= 3 && f.size > 2) (f[2].toInt() and 0xFF) * 2 else 0
        if (f.size < 80) return DeviceInfo(code, "", "", "", maxCh, maxContacts)
        val pin = ByteBuffer.wrap(f, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
        return DeviceInfo(code, cstr(f, 8, 12), cstr(f, 20, 40), cstr(f, 60, 20), maxCh, maxContacts, pin,
            clientRepeat = f.getOrNull(80)?.let { it.toInt() != 0 }, pathHashMode = f.getOrNull(81)?.toInt()?.and(0xFF))
    }

    data class Tuning(val rxDelayBase: Float, val airtimeFactor: Float)
    fun parseTuning(f: ByteArray): Tuning? = if (f.size < 9 || (f[0].toInt() and 0xFF) != RESP_TUNING_PARAMS) null else {
        val bb = ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN)
        Tuning((bb.getInt(1).toLong() and 0xFFFFFFFFL) / 1000f, (bb.getInt(5).toLong() and 0xFFFFFFFFL) / 1000f)
    }

    data class AutoAdd(val config: Int, val maxHops: Int)
    fun parseAutoAdd(f: ByteArray): AutoAdd? = if (f.size < 3 || (f[0].toInt() and 0xFF) != RESP_AUTOADD_CONFIG) null else AutoAdd(f[1].toInt() and 0xFF, f[2].toInt() and 0xFF)

    /** Custom variables such as "gps:1,gps_interval:60" (what's there depends on the board's sensors). */
    fun parseCustomVars(f: ByteArray): Map<String, String>? = if (f.isEmpty() || (f[0].toInt() and 0xFF) != RESP_CUSTOM_VARS) null else
        String(f, 1, f.size - 1).split(',').mapNotNull { kv -> kv.split(':', limit = 2).takeIf { it.size == 2 && it[0].isNotBlank() }?.let { it[0] to it[1] } }.toMap()

    /** Frequency ranges (kHz) where this firmware lets a companion repeat. */
    fun parseRepeatFreqs(f: ByteArray): List<IntRange>? = if (f.isEmpty() || (f[0].toInt() and 0xFF) != RESP_ALLOWED_REPEAT_FREQ) null else {
        val bb = ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN)
        (0 until (f.size - 1) / 8).map { k -> bb.getInt(1 + k * 8)..bb.getInt(5 + k * 8) }
    }

    fun parseDefaultScope(f: ByteArray): String? = if (f.size < 2 || (f[0].toInt() and 0xFF) != RESP_DEFAULT_FLOOD_SCOPE) null else cstr(f, 1, 31).ifBlank { null }

    data class BattStorage(val battMv: Int, val usedKb: Long?, val totalKb: Long?)
    fun parseBattStorage(f: ByteArray): BattStorage? {
        if (f.size < 3 || (f[0].toInt() and 0xFF) != RESP_BATT_AND_STORAGE) return null
        val bb = ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN)
        val mv = bb.getShort(1).toInt() and 0xFFFF
        return if (f.size >= 11) BattStorage(mv, bb.getInt(3).toLong() and 0xFFFFFFFFL, bb.getInt(7).toLong() and 0xFFFFFFFFL) else BattStorage(mv, null, null)
    }

    data class Stats(val uptimeSec: Long? = null, val queueLen: Int? = null, val noiseFloor: Int? = null, val lastRssi: Int? = null,
                     val lastSnr: Float? = null, val txAirSec: Long? = null, val rxAirSec: Long? = null, val recv: Long? = null,
                     val sent: Long? = null, val recvErrors: Long? = null)
    /** Merges one RESP_STATS reply (core, radio or packets) into [into]. */
    fun parseStats(f: ByteArray, into: Stats = Stats()): Stats? {
        if (f.size < 2 || (f[0].toInt() and 0xFF) != RESP_STATS) return null
        val bb = ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN)
        fun u32(o: Int) = bb.getInt(o).toLong() and 0xFFFFFFFFL
        return when (f[1].toInt()) {
            STATS_CORE -> if (f.size >= 11) into.copy(uptimeSec = u32(4), queueLen = f[10].toInt() and 0xFF) else into
            STATS_RADIO -> if (f.size >= 14) into.copy(noiseFloor = bb.getShort(2).toInt(), lastRssi = f[4].toInt(), lastSnr = f[5] / 4f, txAirSec = u32(6), rxAirSec = u32(10)) else into
            STATS_PACKETS -> if (f.size >= 30) into.copy(recv = u32(2), sent = u32(6), recvErrors = u32(26)) else into
            else -> into
        }
    }

    /** UTF-8 that fits the radio's 31-byte name field without cutting a character in half. */
    fun capName(name: String) = String(utf8Cap(name.trim(), 31))

    data class Message(val isChannel: Boolean, val channelIdx: Int, val senderPrefixHex: String?, val pathLen: Int, val txtType: Int,
                       val timestamp: Int, val text: String, val snr: Float?, val authorPrefixHex: String? = null) {
        /** Hops the message took (null = sent direct) and the bytes per hop its sender chose. */
        val hops: Int? get() = if (pathLen == 0xFF) null else pathLen and 0x3F
        val hashSize: Int? get() = if (pathLen == 0xFF) null else (pathLen shr 6) + 1
    }

    fun parseMessage(f: ByteArray): Message? {
        val code = f[0].toInt() and 0xFF
        val v3 = code == RESP_CONTACT_MSG_RECV_V3 || code == RESP_CHANNEL_MSG_RECV_V3
        var i = 1
        val snr = if (v3) { val s = f[1] / 4f; i = 4; s } else null
        val bb = ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN)
        return when (code) {
            RESP_CONTACT_MSG_RECV, RESP_CONTACT_MSG_RECV_V3 -> {
                if (f.size < i + 12) return null
                val prefix = hex(f.copyOfRange(i, i + 6)); i += 6
                val path = f[i++].toInt() and 0xFF; val type = f[i++].toInt() and 0xFF
                val ts = bb.getInt(i); i += 4
                var author: String? = null
                if (type == TXT_SIGNED_PLAIN && f.size >= i + 4) { author = hex(f.copyOfRange(i, i + 4)); i += 4 }
                Message(false, 0, prefix, path, type, ts, String(f, i, f.size - i), snr, author)
            }
            RESP_CHANNEL_MSG_RECV, RESP_CHANNEL_MSG_RECV_V3 -> {
                if (f.size < i + 7) return null
                val ch = f[i++].toInt() and 0xFF; val path = f[i++].toInt() and 0xFF; val type = f[i++].toInt() and 0xFF
                val ts = bb.getInt(i); i += 4
                Message(true, ch, null, path, type, ts, String(f, i, f.size - i), snr)
            }
            else -> null
        }
    }

    data class ChannelInfo(val idx: Int, val name: String, val secret: ByteArray)
    fun parseChannelInfo(f: ByteArray): ChannelInfo? = if (f.size < 50) null else ChannelInfo(f[1].toInt() and 0xFF, cstr(f, 2, 32), f.copyOfRange(34, 50))

    /**
     * Reads channel slots 0 until [slots] with [read], which gives the radio's reply or null when none came in time.
     * Each slot is asked up to [tries] times, and one that never answers keeps its entry from [known]. An error
     * reply twice for the same slot means the firmware has no more slots. After [giveUpAfter] slots in a row with
     * no answer at all the radio isn't answering, so the remaining slots keep what was known.
     */
    suspend fun readChannelSlots(slots: Int, known: Map<Int, ChannelInfo>, tries: Int = 3, giveUpAfter: Int = 3,
                                 read: suspend (Int) -> ByteArray?): Map<Int, ChannelInfo> {
        val found = sortedMapOf<Int, ChannelInfo>()
        var silentInARow = 0
        var i = 0
        while (i < slots) {
            var got: ChannelInfo? = null
            var errors = 0
            var answered = false
            for (attempt in 0 until tries) {
                val r = read(i)
                if (r == null || r.isEmpty()) continue
                answered = true
                when (r[0].toInt() and 0xFF) {
                    // A late answer for another slot is still a fresh reading of that slot.
                    RESP_CHANNEL_INFO -> parseChannelInfo(r)?.let { c -> found[c.idx] = c; if (c.idx == i) got = c }
                    RESP_ERR, RESP_DISABLED -> errors++
                }
                if (got != null || errors >= 2) break
            }
            if (got == null && errors >= 2) break // past the last slot this firmware has
            if (got == null && i !in found) known[i]?.let { found[i] = it }
            silentInARow = if (answered) 0 else silentInARow + 1
            if (silentInARow >= giveUpAfter) {
                known.forEach { (k, v) -> if (k in (i + 1) until slots && k !in found) found[k] = v }
                break
            }
            i++
        }
        return found
    }

    /** Repeater status reply (PUSH_STATUS_RESPONSE payload after the 8-byte header). */
    data class RepeaterStatus(val battMv: Int, val queueLen: Int, val noiseFloor: Int, val lastRssi: Int, val recv: Long, val sent: Long,
                              val airTimeSec: Long, val upTimeSec: Long, val lastSnr: Float?)
    fun parseStatus(f: ByteArray): RepeaterStatus? {
        val o = 8
        if (f.size < o + 24) return null
        val bb = ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN)
        val snr = if (f.size >= o + 44) bb.getShort(o + 42) / 4f else null
        return RepeaterStatus(bb.getShort(o).toInt() and 0xFFFF, bb.getShort(o + 2).toInt() and 0xFFFF, bb.getShort(o + 4).toInt(), bb.getShort(o + 6).toInt(),
            bb.getInt(o + 8).toLong() and 0xFFFFFFFFL, bb.getInt(o + 12).toLong() and 0xFFFFFFFFL, bb.getInt(o + 16).toLong() and 0xFFFFFFFFL,
            bb.getInt(o + 20).toLong() and 0xFFFFFFFFL, snr)
    }

    data class Trace(val tag: Int, val pathHashes: ByteArray, val snrs: List<Float>, val finalSnr: Float)
    fun parseTrace(f: ByteArray): Trace? {
        if (f.size < 12) return null
        val len = f[2].toInt() and 0xFF; val flags = f[3].toInt() and 0x03
        val bb = ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN)
        val hashes = f.copyOfRange(12, minOf(f.size, 12 + len))
        val nSnr = len shr flags
        val snrs = (0 until nSnr).mapNotNull { f.getOrNull(12 + len + it)?.let { s -> s / 4f } }
        return Trace(bb.getInt(4), hashes, snrs, (f.lastOrNull() ?: 0) / 4f)
    }

    // ---------- USB serial framing: app->radio '<' len16 frame, radio->app '>' len16 frame ----------
    fun serialFrame(payload: ByteArray): ByteArray = byteArrayOf('<'.code.toByte(), payload.size.toByte(), (payload.size shr 8).toByte()) + payload

    class SerialDeframer(private val onFrame: (ByteArray) -> Unit) {
        private var state = 0; private var len = 0; private var got = 0
        private var buf = ByteArray(0)
        fun feed(b: Byte) {
            val v = b.toInt() and 0xFF
            when (state) {
                0 -> if (v == '>'.code) state = 1
                1 -> { len = v; state = 2 }
                2 -> { len = len or (v shl 8); if (len == 0 || len > 300) state = 0 else { buf = ByteArray(len); got = 0; state = 3 } }
                3 -> { buf[got++] = b; if (got == len) { onFrame(buf); state = 0 } }
            }
        }
    }
}
