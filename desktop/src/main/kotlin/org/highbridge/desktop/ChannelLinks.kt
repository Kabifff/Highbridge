// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import okio.ByteString.Companion.toByteString
import org.highbridge.core.protocol.EncryptedChannel
import org.highbridge.core.protocol.ProtocolType
import org.meshtastic.proto.ChannelSet
import org.meshtastic.proto.ChannelSettings
import org.meshtastic.proto.Config
import java.util.Base64

/** Channel links people paste or scan: Meshtastic's meshtastic.org/e/ links, MeshCore's meshcore:// links and Highbridge's own. */
object ChannelLinks {
    private val urlEncoder = Base64.getUrlEncoder().withoutPadding()
    private val urlDecoder = Base64.getUrlDecoder()

    /** Meshtastic's built-in public key, which the apps write as "AQ==" (one byte, 1). */
    val MESHTASTIC_DEFAULT_KEY = byteArrayOf(1)

    fun keyToB64(key: ByteArray): String = urlEncoder.encodeToString(key)

    /**
     * Every channel in [text], ready to load (slot chosen when it's added). Throws with a plain-language
     * message when the text isn't a channel link.
     */
    fun parse(text: String): List<EncryptedChannel> {
        val s = text.trim()
        require(s.isNotEmpty()) { "Paste a channel link first" }
        if (s.contains("meshtastic.org/e/", ignoreCase = true) || s.startsWith("meshtastic://", ignoreCase = true)) return parseMeshtastic(s)
        EncryptedChannel.fromShareUri(s)?.let { return listOf(it.copy(slotIndex = EncryptedChannel.AUTO_SLOT)) }
        throw IllegalArgumentException("That isn't a channel link Highbridge knows. It understands meshtastic.org/e/ links, meshcore://channel links and highbridge://channel links.")
    }

    private fun parseMeshtastic(s: String): List<EncryptedChannel> {
        val set = decodeSet(s)
        require(set.settings.isNotEmpty()) { "This Meshtastic link has no channels in it" }
        return set.settings.map { cs ->
            // Built directly (not through validate) because Meshtastic allows a blank primary name and short keys.
            EncryptedChannel(protocol = ProtocolType.MESHTASTIC, slotIndex = EncryptedChannel.AUTO_SLOT, name = cs.name, keyBase64Url = keyToB64(cs.psk.toByteArray()))
        }
    }

    /** The LoRa settings a Meshtastic link was made with, if it carries them. */
    fun meshtasticLora(text: String): Config.LoRaConfig? =
        if (text.contains("meshtastic.org/e/", ignoreCase = true) || text.trim().startsWith("meshtastic://", ignoreCase = true))
            runCatching { decodeSet(text.trim()).lora_config }.getOrNull() else null

    /** "LongFast", "MediumSlow" and so on, as the Meshtastic apps write the presets. */
    fun presetName(l: Config.LoRaConfig): String =
        if (!l.use_preset) "custom LoRa settings" else l.modem_preset.name.lowercase().split('_').joinToString("") { it.replaceFirstChar(Char::uppercase) }

    private fun decodeSet(s: String): ChannelSet {
        val data = s.substringAfter('#', "").trim()
        require(data.isNotEmpty()) { "This Meshtastic link has no channel data after the #" }
        val bytes = runCatching {
            urlDecoder.decode(data.replace('+', '-').replace('/', '_').trimEnd('='))
        }.getOrElse { throw IllegalArgumentException("This Meshtastic link is damaged (the part after # isn't valid). Copy it again.") }
        return runCatching { ChannelSet.ADAPTER.decode(bytes) }
            .getOrElse { throw IllegalArgumentException("This Meshtastic link is damaged (its channel data can't be read). Copy it again.") }
    }

    /** A meshtastic.org link that adds this channel in the official apps (and Highbridge). */
    fun meshtasticUrl(name: String, key: ByteArray, lora: Config.LoRaConfig?): String {
        val set = ChannelSet(settings = listOf(ChannelSettings(name = name, psk = key.toByteString())), lora_config = lora)
        return "https://meshtastic.org/e/?add=true#" + urlEncoder.encodeToString(set.encode())
    }

    fun meshCoreUri(name: String, secret: ByteArray): String = EncryptedChannel.toMeshCoreUri(
        EncryptedChannel(protocol = ProtocolType.MESHCORE, slotIndex = EncryptedChannel.AUTO_SLOT, name = name, keyBase64Url = keyToB64(secret)))

    /** A Meshtastic channel typed in by hand. A blank key means Meshtastic's default public key. */
    fun meshtasticByName(name: String, keyText: String): EncryptedChannel {
        val n = name.trim()
        EncryptedChannel.validate(ProtocolType.MESHTASTIC, EncryptedChannel.AUTO_SLOT, n)?.let { throw IllegalArgumentException(it) }
        val key = if (keyText.isBlank()) MESHTASTIC_DEFAULT_KEY else decodeKey(keyText)
        require(key.size in setOf(0, 1, 16, 32)) { "A Meshtastic key is 16 or 32 bytes (about 24 or 44 characters), or AQ== for the default key" }
        return EncryptedChannel(protocol = ProtocolType.MESHTASTIC, slotIndex = EncryptedChannel.AUTO_SLOT, name = n, keyBase64Url = keyToB64(key))
    }

    /**
     * A MeshCore channel typed in by hand: "#name" is a hashtag channel anyone can join by name;
     * any other name needs its 32-character secret.
     */
    fun meshCoreByName(name: String, secretText: String): EncryptedChannel {
        val n = name.trim()
        if (n.startsWith("#") && secretText.isBlank()) return EncryptedChannel.meshCoreHashtag(n)
        EncryptedChannel.validate(ProtocolType.MESHCORE, EncryptedChannel.AUTO_SLOT, n)?.let { throw IllegalArgumentException(it) }
        val hex = secretText.trim().replace(" ", "")
        require(hex.length == 32 && hex.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) {
            "A MeshCore secret is 32 characters of 0-9 and a-f. For a public hashtag channel, start the name with # and leave the secret empty."
        }
        val key = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        return EncryptedChannel(protocol = ProtocolType.MESHCORE, slotIndex = EncryptedChannel.AUTO_SLOT, name = n, keyBase64Url = keyToB64(key))
    }

    /** Accepts a key written in standard or URL-safe Base64, with or without padding. */
    fun decodeKey(text: String): ByteArray = runCatching {
        urlDecoder.decode(text.trim().replace('+', '-').replace('/', '_').trimEnd('='))
    }.getOrElse { throw IllegalArgumentException("That key isn't valid Base64. Copy it again from the app it came from.") }

    /** How a key is usually written: Base64 for Meshtastic, hex for MeshCore. */
    fun keyText(protocol: ProtocolType, key: ByteArray): String = when (protocol) {
        ProtocolType.MESHCORE -> key.joinToString("") { "%02x".format(it) }
        else -> Base64.getEncoder().encodeToString(key)
    }
}
