// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.protocol.meshtastic

import org.highbridge.core.protocol.EncryptedChannel
import org.highbridge.core.protocol.ProtocolType
import org.meshtastic.proto.Config
import org.meshtastic.proto.MeshBeacon
import java.util.Base64

/**
 * A mesh beacon heard by the radio: a short message, and often an invitation to a mesh (a channel, and the region,
 * preset and frequency slot it runs on). Firmware 2.8 passes beacons to the app but never acts on them itself;
 * joining is always the person's choice.
 */
data class BeaconInvite(
    val fromId: String,
    val fromName: String,
    val message: String,
    val channelName: String?,
    val channelKey: ByteArray?,
    /** Firmware region and preset numbers, or null when the beacon doesn't offer them. */
    val region: Int?,
    val preset: Int?,
    val frequencySlot: Int?,
    val heardMs: Long,
) {
    /** Same sender and same offer, so a repeated beacon replaces the earlier one. */
    val key: String get() = "$fromId|$channelName|$region|$preset|$frequencySlot"

    val offersChannel: Boolean get() = channelName != null
    val offersRadio: Boolean get() = region != null || preset != null

    /** The offered channel, ready to add to a radio (slot picked when it's added). */
    fun channel(): EncryptedChannel? = channelName?.let { n ->
        EncryptedChannel(protocol = ProtocolType.MESHTASTIC, slotIndex = EncryptedChannel.AUTO_SLOT, name = n,
            keyBase64Url = Base64.getUrlEncoder().withoutPadding().encodeToString(channelKey ?: byteArrayOf(1)))
    }

    /** "Channel Mesh-Saint-Paul on United States · Medium Fast, slot 20", in English (the screens translate the words). */
    fun summary(): String = listOfNotNull(
        channelName?.let { "channel ${it.ifBlank { "Primary" }}" },
        region?.let { regionLabel(it) },
        preset?.let { presetLabel(it) },
        frequencySlot?.let { "slot $it" },
    ).joinToString(" · ")

    override fun equals(other: Any?) = other is BeaconInvite && other.key == key && other.message == message && other.heardMs == heardMs
    override fun hashCode() = key.hashCode()

    companion object {
        /** Reads a beacon packet; null when it carries neither a message nor an offer. */
        fun of(b: MeshBeacon, fromId: String, fromName: String, nowMs: Long): BeaconInvite? {
            val ch = b.offer_channel
            val region = b.offer_region.value.takeIf { it != 0 }
            val inv = BeaconInvite(fromId, fromName, b.message.trim().take(100), ch?.name, ch?.psk?.toByteArray()?.takeIf { it.isNotEmpty() },
                region, b.offer_preset?.value, b.offer_frequency_slot?.takeIf { it > 0 }, nowMs)
            return inv.takeIf { it.message.isNotEmpty() || it.offersChannel || it.offersRadio }
        }

        fun regionLabel(code: Int): String = Config.LoRaConfig.RegionCode.fromValue(code)?.name?.let { words(it) } ?: "region $code"
        fun presetLabel(code: Int): String = Config.LoRaConfig.ModemPreset.fromValue(code)?.name?.let { words(it) } ?: "preset $code"

        /** LONG_FAST → "Long Fast"; US → "US"; EU_868 → "EU 868". */
        private fun words(name: String) = name.split('_').joinToString(" ") { w ->
            if (w.length <= 3 || w.any(Char::isDigit)) w else w.lowercase().replaceFirstChar(Char::uppercase)
        }
    }
}
