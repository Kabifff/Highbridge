// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.protocol.meshtastic

/**
 * Plain words for the reasons a Meshtastic radio gives when it refuses or can't deliver something (Routing.Error).
 * Firmware 2.8.3 and later also answers refused settings changes and sends it holds back for being too fast with
 * one of these, instead of a quiet "delivered". English here; the screens translate.
 */
object RoutingReasons {
    /** A sentence for [reason] (the Routing.Error name), or null when it's an ordinary "nobody answered". */
    fun explain(reason: String?): String? = when (reason) {
        "RATE_LIMIT_EXCEEDED" -> "The radio held this back because you're sending faster than the mesh allows. Wait a moment and send it again."
        "NOT_AUTHORIZED" -> "The radio refused this. Remote changes need your public key in that node's admin keys."
        "ADMIN_PUBLIC_KEY_UNAUTHORIZED" -> "That node doesn't list your radio's public key as an admin key."
        "ADMIN_BAD_SESSION_KEY" -> "The admin session timed out. Read the node's settings again, then repeat the change."
        "PKI_UNKNOWN_PUBKEY", "PKI_SEND_FAIL_PUBLIC_KEY" -> "Your radio doesn't have this person's key yet, so the private message couldn't be encrypted. Wait until their radio announces itself, or ask them to."
        "PKI_FAILED" -> "The private message couldn't be decrypted on the other end. One of the two radios may have a new key."
        "DUTY_CYCLE_LIMIT" -> "The radio has used up its transmit time for this hour in your region. It sends again once some time frees up."
        "TOO_LARGE" -> "The message is too long for one radio packet."
        "NO_CHANNEL" -> "The radio doesn't have the channel this was sent on."
        "BAD_REQUEST" -> "The radio couldn't make sense of the request."
        else -> null
    }
}
