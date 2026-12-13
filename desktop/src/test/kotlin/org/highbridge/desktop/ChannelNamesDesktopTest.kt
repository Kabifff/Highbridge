// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import org.highbridge.core.protocol.ChannelTitles
import org.highbridge.protocol.meshcore.MC
import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals

/** Channel chats keep their names on Windows and Mac too: the names are saved, and a busy radio's list isn't cut short. */
class ChannelNamesDesktopTest {
    @Test
    fun rememberedNamesAreSaved() {
        val titles = mapOf("MESHCORE:ch:3" to "#bots", "MESHTASTIC:ch:1" to "Sankt Paul 🛰️")
        val back = Settings.fromJson(JSONObject(Settings(channelTitles = titles).toJson().toString()))
        assertEquals(titles, back.channelTitles)
        assertEquals(emptyMap(), Settings.fromJson(JSONObject("{}")).channelTitles, "older settings files load without them")
        assertEquals("#bots", ChannelTitles.title("MESHCORE:ch:3", emptyMap(), back.channelTitles))
    }

    @Test
    fun aSilentSlotDoesNotEndTheList() = kotlinx.coroutines.runBlocking {
        val known = mapOf(3 to MC.ChannelInfo(3, "#bots", ByteArray(16)))
        val got = MC.readChannelSlots(8, known) { i ->
            if (i == 3) null
            else byteArrayOf(MC.RESP_CHANNEL_INFO.toByte(), i.toByte()) + (if (i == 5) "#west7th" else "").toByteArray().copyOf(32) + ByteArray(16)
        }
        assertEquals("#bots", got[3]?.name)
        assertEquals("#west7th", got[5]?.name)
    }
}
