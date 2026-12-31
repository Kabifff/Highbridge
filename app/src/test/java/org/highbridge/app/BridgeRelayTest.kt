// SPDX-License-Identifier: GPL-3.0-or-later
package org.highbridge.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.highbridge.core.protocol.*
import org.highbridge.feature.bridge.*
import org.junit.Assert.*
import org.junit.Test

class BridgeRelayTest {
    class Fake(override val protocol: ProtocolType, chans: List<MeshChannel>, nodes: List<MeshNode>, override val maxPayloadBytes: Int = 200) : MeshTransport {
        override val connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Connected("fake", "me"))
        override val discoveredNodes = MutableStateFlow(nodes)
        override val channels = MutableStateFlow(chans)
        override val incomingPackets = MutableSharedFlow<MeshPacket>()
        val sent = mutableListOf<Triple<Int, String, String?>>()
        var refuse = false
        override suspend fun connect(address: String) = Result.success(Unit)
        override suspend fun disconnect() {}
        override suspend fun sendText(channelIndex: Int, text: String, toNodeId: String?): Result<String> {
            if (refuse) return Result.failure(IllegalStateException("busy"))
            sent += Triple(channelIndex, text, toNodeId)
            return Result.success("${protocol.shortTag}-${sent.size}")
        }
        override suspend fun sendBinary(channelIndex: Int, portId: Int, data: ByteArray, toNodeId: String?) = Result.success("b")
    }
    private val mtChannels = listOf(MeshChannel(0, "LongFast", ProtocolType.MESHTASTIC, isEncrypted = false), MeshChannel(1, "West7th", ProtocolType.MESHTASTIC), MeshChannel(2, "StPaul", ProtocolType.MESHTASTIC))
    private val mcChannels = listOf(MeshChannel(0, "Public", ProtocolType.MESHCORE, isEncrypted = false), MeshChannel(1, "West Seventh", ProtocolType.MESHCORE), MeshChannel(2, "St Paul", ProtocolType.MESHCORE), MeshChannel(3, "#wardriving", ProtocolType.MESHCORE))
    private val alice = MeshNode("!a11ce000", "ALIC", "Alice", ProtocolType.MESHTASTIC)
    private val bob = MeshNode("b0b0b0b0b0b0", "Bob", "Bob", ProtocolType.MESHCORE)
    private fun rig(): Triple<MeshBridgeEngine, Fake, Fake> {
        val mt = Fake(ProtocolType.MESHTASTIC, mtChannels, listOf(alice))
        val mc = Fake(ProtocolType.MESHCORE, mcChannels, listOf(bob, MeshNode("b0b1b1b1b1b1", "Bobby", "Bobby Tables", ProtocolType.MESHCORE)), 160)
        val e = MeshBridgeEngine(mapOf(ProtocolType.MESHTASTIC to mt, ProtocolType.MESHCORE to mc), CoroutineScope(Dispatchers.Unconfined))
        e.setBridgeMode(BridgeMode.MESHTASTIC_MESHCORE)
        return Triple(e, mt, mc)
    }
    private fun channelMsg(p: ProtocolType, ch: Int, from: String, text: String) = MeshPacket("$p-$ch-$text".hashCode().toString(), p, from, from, null, ch, MeshPayload.Text(text))
    private fun dm(p: ProtocolType, from: String, name: String, text: String) = MeshPacket("dm-${System.nanoTime()}", p, from, name, "me", 0, MeshPayload.Text(text))

    @Test fun missingChannelMetadataBlocksForwarding() = runBlocking {
        val (e, mt, mc) = rig()
        mt.channels.value = emptyList()
        e.handleIncoming(channelMsg(mt.protocol, 0, "Alice", "unknown source"), mt)
        mt.channels.value = mtChannels
        mc.channels.value = emptyList()
        e.handleIncoming(channelMsg(mt.protocol, 0, "Alice", "unknown target"), mt)
        assertTrue(mc.sent.isEmpty())
        mc.channels.value = mcChannels
        e.handleIncoming(channelMsg(mt.protocol, 0, "Alice", "public"), mt)
        assertEquals("[MT:Alice] public", mc.sent.single().second)
    }

    @Test fun aFailedMessageCanBeSentAgain() = runBlocking {
        val (e, mt, mc) = rig()
        val first = channelMsg(mt.protocol, 0, "Alice", "hello").copy(packetId = "1")
        mc.refuse = true
        e.handleIncoming(first, mt)
        mc.refuse = false
        e.handleIncoming(first, mt)
        assertEquals("[MT:Alice] hello", mc.sent.single().second)
        e.handleIncoming(first, mt)
        assertEquals("Same packet retransmission must be blocked", 1, mc.sent.size)
        e.handleIncoming(first.copy(packetId = "2"), mt)
        assertEquals("A separate transmission with the same text must be delivered", 2, mc.sent.size)
    }
    @Test fun pairsSaveAndNamesMatch() {
        val rules = listOf(BridgeRule("x", ProtocolType.MESHTASTIC, 1, ProtocolType.MESHCORE, 2, enabled = false, forwardMedia = false))
        val back = BridgeRules.decode(BridgeRules.encode(rules))!!.single()
        assertEquals(ProtocolType.MESHTASTIC to 1, back.protocolA to back.channelA)
        assertEquals(ProtocolType.MESHCORE to 2, back.protocolB to back.channelB)
        assertTrue(!back.enabled && !back.forwardMedia && back.bidirectional && back.prefixSenderTag)
        assertNull(BridgeRules.decode(""))
        assertEquals(BridgeRules.normalize("West7th"), BridgeRules.normalize("West Seventh"))
        assertEquals("stpaul", BridgeRules.normalize("Saint Paul"))
        assertEquals("stpaul", BridgeRules.normalize("St Paul"))
        assertEquals("stpaul", BridgeRules.normalize("#StPaul"))
        val s = BridgeRules.suggest(mapOf(ProtocolType.MESHTASTIC to mtChannels, ProtocolType.MESHCORE to mcChannels), setOf(ProtocolType.MESHTASTIC, ProtocolType.MESHCORE))
        assertEquals(listOf(0 to 0, 1 to 1, 2 to 2), s.map { it.channelA to it.channelB })
    }
    @Test fun privateStaysPrivate() {
        assertNotNull(BridgePrivacy.problem(mtChannels[1], mcChannels[0]))
        assertNotNull(BridgePrivacy.problem(mtChannels[1], mcChannels[3]))
        assertNull(BridgePrivacy.problem(mtChannels[0], mcChannels[0]))
        assertNull(BridgePrivacy.problem(mtChannels[1], mcChannels[1]))
        assertNotNull(BridgePrivacy.problem(mtChannels[1], mcChannels[1], setOf(ProtocolType.MESHTASTIC)))
        assertNull(BridgePrivacy.problem(mtChannels[0], mcChannels[0], setOf(ProtocolType.MESHTASTIC)))
    }
    @Test fun filterAppliesBeforeChannelAndDirectRelay() = runBlocking {
        val (engine, mt, mc) = rig()
        engine.setRelayDirect(true)
        engine.updateRules(BridgeRules.suggest(mapOf(ProtocolType.MESHTASTIC to mtChannels, ProtocolType.MESHCORE to mcChannels), engine.mode.value.activeProtocols))
        engine.blocked = { _, from -> from == alice.id }
        engine.handleIncoming(channelMsg(mt.protocol, 1, alice.id, "blocked"), mt)
        engine.handleIncoming(dm(mt.protocol, alice.id, "ALIC", "@Bob blocked"), mt)
        assertTrue(mc.sent.isEmpty()); assertTrue(mt.sent.isEmpty())
        engine.blocked = { _, _ -> false }
        engine.handleIncoming(channelMsg(mt.protocol, 1, alice.id, "allowed"), mt)
        assertEquals(1, mc.sent.size)
    }
    @Test fun everyPairedChannelIsBridged() = runBlocking {
        val (e, mt, mc) = rig()
        e.updateRules(BridgeRules.suggest(mapOf(ProtocolType.MESHTASTIC to mtChannels, ProtocolType.MESHCORE to mcChannels), e.mode.value.activeProtocols) + BridgeRule("bad", ProtocolType.MESHTASTIC, 1, ProtocolType.MESHCORE, 0))
        e.handleIncoming(channelMsg(ProtocolType.MESHTASTIC, 1, "!a11ce000", "West 7th check-in"), mt)
        assertEquals(listOf(1 to "[MT:!a11ce000] West 7th check-in"), mc.sent.map { it.first to it.second })
        e.handleIncoming(channelMsg(ProtocolType.MESHCORE, 2, "name:Bob", "St Paul here"), mc)
        assertEquals(2 to "[MC:name:Bob] St Paul here", mt.sent.single().let { it.first to it.second })
        assertTrue(mc.sent.none { it.first == 0 })
        assertTrue(e.stats.value.lastEvent.isNotBlank())
    }
    @Test fun relayCarriesPrivateMessagesBothWays() = runBlocking {
        val (e, mt, mc) = rig()
        e.handleIncoming(dm(ProtocolType.MESHTASTIC, alice.id, "ALIC", "@Bob see you at 7"), mt)
        assertTrue(mc.sent.isEmpty() && mt.sent.isEmpty())
        e.setRelayDirect(true)
        e.handleIncoming(dm(ProtocolType.MESHTASTIC, alice.id, "ALIC", "@Bob see you at 7"), mt)
        assertEquals(Triple(0, "[MT:Alice] see you at 7", bob.id), mc.sent[0])
        assertTrue(mc.sent[1].second.contains("@Alice") && mc.sent[1].third == bob.id)
        e.handleIncoming(dm(ProtocolType.MESHCORE, bob.id, "Bob", "@Alice: on my way"), mc)
        assertEquals(Triple(0, "[MC:Bob] on my way", alice.id), mt.sent[0])
        e.handleIncoming(dm(ProtocolType.MESHTASTIC, alice.id, "ALIC", "@[Bobby Tables] hello"), mt)
        assertEquals("[MT:Alice] hello" to "b0b1b1b1b1b1", mc.sent[2].second to mc.sent[2].third)
        val before = mt.sent.size + mc.sent.size
        e.handleIncoming(dm(ProtocolType.MESHTASTIC, alice.id, "ALIC", "Hi, are you coming tonight?"), mt)
        assertEquals(before, mt.sent.size + mc.sent.size)
        e.handleIncoming(dm(ProtocolType.MESHTASTIC, alice.id, "ALIC", "@Zed hello"), mt)
        assertTrue(mt.sent.last().second.startsWith("Relay: nobody called Zed") && mt.sent.last().third == alice.id)
        mc.discoveredNodes.value = mc.discoveredNodes.value + MeshNode("b0b2", "bob", "bob", ProtocolType.MESHCORE)
        e.handleIncoming(dm(ProtocolType.MESHTASTIC, alice.id, "ALIC", "@bob hi"), mt)
        assertTrue(mt.sent.last().second.contains("match bob"))
    }
    @Test fun relayHasALimit() = runBlocking {
        val (e, mt, mc) = rig()
        e.setRelayDirect(true)
        var t = 0L; e.nowMs = { t }
        repeat(MeshBridgeEngine.RELAY_LIMIT + 2) { e.handleIncoming(dm(ProtocolType.MESHTASTIC, alice.id, "ALIC", "@Bob msg $it"), mt) }
        assertEquals(MeshBridgeEngine.RELAY_LIMIT, mc.sent.count { it.second.startsWith("[MT:Alice] msg") })
        assertTrue(mt.sent.last().second.contains("wait"))
        t += MeshBridgeEngine.RELAY_WINDOW_MS + 1
        e.handleIncoming(dm(ProtocolType.MESHTASTIC, alice.id, "ALIC", "@Bob later"), mt)
        assertEquals("[MT:Alice] later", mc.sent.last().second)
    }
    @Test fun relayRequestsParse() {
        assertEquals(RelayRequest("Bob", "hi there"), RelayRequest.parse("@Bob hi there"))
        assertEquals(RelayRequest("Bob Smith", "hi"), RelayRequest.parse("@[Bob Smith]: hi"))
        assertEquals(RelayRequest("Bob", ""), RelayRequest.parse("@Bob"))
        assertNull(RelayRequest.parse("hello @Bob")); assertNull(RelayRequest.parse("@")); assertNull(RelayRequest.parse("@ hi"))
        assertEquals("@[Bob Smith]", RelayRequest.mention("Bob Smith")); assertEquals("@Bob", RelayRequest.mention("Bob"))
    }
}
