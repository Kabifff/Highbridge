// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.highbridge.app.ui.screens.conversationTitle
import org.highbridge.core.protocol.ChannelTitles
import org.highbridge.protocol.meshcore.MC
import org.highbridge.protocol.meshcore.MeshCoreLink
import org.highbridge.protocol.meshcore.MeshCoreRadio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A companion radio with named channels that can stay silent for chosen slots, as a busy radio does. */
class BusyChannelsCompanion : FakeCompanion() {
    val names = sortedMapOf(0 to "Public", 3 to "#bots", 4 to "#stpaul", 5 to "#west7th", 6 to "#hiking", 8 to "Test")
    /** Slot to how many more times it gives no answer (Int.MAX_VALUE: never answers). */
    val silent = mutableMapOf<Int, Int>()
    var channelReads = 0

    override fun handle(f: ByteArray): List<ByteArray> = when (f[0].toInt() and 0xFF) {
        MC.CMD_GET_CHANNEL -> {
            channelReads++
            val idx = f[1].toInt() and 0xFF
            val left = silent[idx] ?: 0
            when {
                left > 0 -> { if (left != Int.MAX_VALUE) silent[idx] = left - 1; emptyList() }
                idx >= 40 -> listOf(err(2))
                else -> listOf(le(50).put(18).put(idx.toByte()).put((names[idx] ?: "").toByteArray().copyOf(32)).put(ByteArray(16)).array())
            }
        }
        MC.CMD_SET_CHANNEL -> {
            val idx = f[1].toInt() and 0xFF
            val name = String(f, 2, 32).trimEnd('\u0000')
            if (name.isEmpty()) names.remove(idx) else names[idx] = name
            listOf(ok())
        }
        else -> super.handle(f)
    }
}

class ChannelNamesTest {
    private fun info(idx: Int, name: String) =
        byteArrayOf(MC.RESP_CHANNEL_INFO.toByte(), idx.toByte()) + name.toByteArray().copyOf(32) + ByteArray(16)

    private fun names(m: Map<Int, MC.ChannelInfo>) = m.mapValues { it.value.name }

    @Test
    fun slotsThatDontAnswerKeepTheirNames() = runBlocking {
        val known = mapOf(0 to "Public", 3 to "#bots", 5 to "#west7th").mapValues { (i, n) -> MC.ChannelInfo(i, n, ByteArray(16)) }
        // Slot 1 answers on the second try, slot 3 never answers, slot 9 is past the end.
        val tries = mutableMapOf<Int, Int>()
        val read: suspend (Int) -> ByteArray? = { i ->
            val n = (tries[i] ?: 0) + 1; tries[i] = n
            when {
                i == 1 && n == 1 -> null
                i == 3 -> null
                i >= 9 -> byteArrayOf(MC.RESP_ERR.toByte(), 2)
                else -> info(i, mapOf(0 to "Public", 1 to "#new", 5 to "#west7th", 8 to "Test")[i] ?: "")
            }
        }
        val got = MC.readChannelSlots(40, known, read = read)
        assertEquals("#new", got[1]?.name)
        assertEquals("a silent slot keeps its name", "#bots", got[3]?.name)
        assertEquals("the slots after a silent one are still read", "#west7th", got[5]?.name)
        assertEquals("Test", got[8]?.name)
        assertEquals("the list ends where the radio says it does", 9, got.size)
        assertEquals(3, tries[3])
    }

    @Test
    fun aRadioThatStopsAnsweringKeepsEverythingKnown() = runBlocking {
        val known = mapOf(0 to "Public", 3 to "#bots", 6 to "#hiking").mapValues { (i, n) -> MC.ChannelInfo(i, n, ByteArray(16)) }
        var reads = 0
        val got = MC.readChannelSlots(40, known) { reads++; null }
        assertEquals(mapOf(0 to "Public", 3 to "#bots", 6 to "#hiking"), names(got))
        assertEquals("gives up after three silent slots, three tries each", 9, reads)
    }

    @Test
    fun aBusyMeshCoreRadioKeepsItsChannelNames() = runBlocking {
        withTimeout(60_000) {
            val fw = BusyChannelsCompanion()
            val mc = MeshCoreRadio(MeshCoreLink(fw, false))
            mc.channelReadTimeoutMs = 300
            check(mc.connect("fake").isSuccess)
            val all = mapOf(0 to "Public", 3 to "#bots", 4 to "#stpaul", 5 to "#west7th", 6 to "#hiking", 8 to "Test")
            assertEquals(all, mc.channels.value.associate { it.index to it.name })

            // Slot 3 misses two answers, then answers: nothing is lost.
            fw.silent[3] = 2
            mc.refreshChannels()
            assertEquals(all, mc.channels.value.associate { it.index to it.name })

            // Slot 3 stops answering altogether: it keeps its name and every later channel is still listed.
            fw.silent[3] = Int.MAX_VALUE
            mc.refreshChannels()
            assertEquals(all, mc.channels.value.associate { it.index to it.name })

            // A channel really removed from the radio does go away.
            fw.silent.clear()
            check(mc.removeChannel(6).isSuccess)
            assertEquals(all - 6, mc.channels.value.associate { it.index to it.name })
            mc.disconnect()
        }
    }

    @Test
    fun chatsKeepTheNameTheirRadioLastGave() {
        val known = ChannelTitles.learn(emptyMap(), mapOf("MESHCORE:ch:3" to "#bots", "MESHCORE:ch:7" to "", "MESHTASTIC:ch:2" to "Channel 2"))!!
        assertEquals("blank and placeholder names aren't kept", mapOf("MESHCORE:ch:3" to "#bots"), known)
        assertNull("nothing new, nothing to save", ChannelTitles.learn(known, mapOf("MESHCORE:ch:3" to "#bots")))
        assertEquals("#bots", ChannelTitles.title("MESHCORE:ch:3", emptyMap(), known))
        assertEquals("the radio's current name wins", "#robots", ChannelTitles.title("MESHCORE:ch:3", mapOf("MESHCORE:ch:3" to "#robots"), known))

        assertEquals("#bots", conversationTitle("MESHCORE:ch:3", emptyMap(), emptyMap(), known))
        assertEquals("Channel 4", conversationTitle("MESHCORE:ch:4", emptyMap(), emptyMap(), known))
        assertEquals("Public", conversationTitle("MESHCORE:ch:0", emptyMap(), emptyMap(), emptyMap()))
        assertEquals("Primary channel", conversationTitle("MESHTASTIC:ch:0", emptyMap(), emptyMap(), emptyMap()))

        val odd = mapOf("MESHCORE:ch:3" to "tab\there", "MESHCORE:ch:4" to "back\\slash\nline", "MESHCORE:ch:5" to "Sankt Paul 🛰️")
        assertEquals(odd, ChannelTitles.decode(ChannelTitles.encode(odd)))
        assertEquals(emptyMap<String, String>(), ChannelTitles.decode(null))
    }
}
