// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.protocol.meshtastic

import org.highbridge.core.protocol.EncryptedChannel
import org.highbridge.core.protocol.ProtocolType
import org.meshtastic.proto.ChannelSet
import java.util.Base64

/**
 * The official Meshtastic apps' channel links and QR codes ("https://meshtastic.org/e/#…"): a ChannelSet with every
 * channel and the LoRa settings, base64url after the #. "?add=true" before the # asks to add the channels to yours;
 * without it the link means "replace my channels with these".
 */
object MeshtasticChannelLink {
    fun isLink(text: String): Boolean = text.contains("meshtastic.org/e/", ignoreCase = true) || text.trim().startsWith("meshtastic://", ignoreCase = true)

    fun wantsAdd(text: String): Boolean = text.substringBefore('#').contains("add=true", ignoreCase = true)

    fun decode(text: String): ChannelSet {
        val data = text.trim().substringAfter('#', "").trim()
        require(data.isNotEmpty()) { "This Meshtastic link has no channel data after the #" }
        val bytes = runCatching { Base64.getUrlDecoder().decode(data.replace('+', '-').replace('/', '_').trimEnd('=')) }
            .getOrElse { throw IllegalArgumentException("This Meshtastic link is damaged (the part after # isn't valid). Copy it again.") }
        return runCatching { ChannelSet.ADAPTER.decode(bytes) }
            .getOrElse { throw IllegalArgumentException("This Meshtastic link is damaged (its channel data can't be read). Copy it again.") }
    }

    /** The link's channels in order (the first is the primary when replacing), with the slot left for the app to choose. */
    fun channels(text: String): List<EncryptedChannel> {
        val set = decode(text)
        require(set.settings.isNotEmpty()) { "This Meshtastic link has no channels in it" }
        return set.settings.take(8).map { cs ->
            EncryptedChannel(protocol = ProtocolType.MESHTASTIC, slotIndex = EncryptedChannel.AUTO_SLOT, name = cs.name,
                keyBase64Url = Base64.getUrlEncoder().withoutPadding().encodeToString(cs.psk.toByteArray()))
        }
    }
}
