// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.cancel
import kotlinx.coroutines.withTimeout
import org.highbridge.core.protocol.MeshPayload
import org.highbridge.core.protocol.RadioEvent
import org.highbridge.protocol.meshcore.MC
import org.highbridge.protocol.meshcore.MeshCoreLink
import org.highbridge.protocol.meshcore.MeshCoreRadio
import org.highbridge.protocol.meshcore.MeshReactions
import org.highbridge.protocol.meshcore.MeshReactions.Kind
import org.highbridge.protocol.meshcore.MeshReactions.Parsed
import org.highbridge.protocol.meshcore.NodeHistory
import org.highbridge.protocol.meshcore.ReactionIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** A companion that also takes sends, hands out queued messages, and has a keyed channel in slot 1. */
open class MessagingCompanion : FakeCompanion() {
    val secret = ByteArray(16) { (0x30 + it).toByte() }
    val queue = ArrayDeque<ByteArray>()
    val sentChannel = mutableListOf<Pair<Int, String>>()
    val sentTimes = mutableListOf<Int>()
    val sentDirect = mutableListOf<String>()
    override fun handle(f: ByteArray): List<ByteArray> = when (f[0].toInt() and 0xFF) {
        31 -> when (f[1].toInt()) {
            1 -> listOf(le(50).put(18).put(1).put("#test".toByteArray().copyOf(32)).put(secret).array())
            else -> super.handle(f)
        }
        3 -> { sentChannel += (f[2].toInt() to String(f, 7, f.size - 7)); sentTimes += u32(f, 3); listOf(ok()) }
        2 -> { sentDirect += String(f, 13, f.size - 13); listOf(le(10).put(6).put(0).putInt(1234).putInt(3000).array()) }
        10 -> listOf(queue.removeFirstOrNull() ?: byteArrayOf(10))
        else -> super.handle(f)
    }

    fun channelMessage(ch: Int, ts: Int, text: String) =
        le(11 + text.toByteArray().size).put(17).put(20).put(0).put(0).put(ch.toByte()).put(1).put(0).putInt(ts).put(text.toByteArray()).array()
    fun directMessage(prefix: ByteArray, ts: Int, text: String, author: ByteArray? = null) =
        le(16 + (author?.size ?: 0) + text.toByteArray().size).put(16).put(20).put(0).put(0).put(prefix, 0, 6).put(0xFF.toByte())
            .put(if (author != null) 2 else 0).putInt(ts).apply { author?.let { put(it) } }.put(text.toByteArray()).array()
    /** Hands [frame] to the radio the way firmware does: a "messages waiting" nudge, then the message on sync. */
    suspend fun arrive(frame: ByteArray) { queue.addLast(frame); incoming.emit(byteArrayOf(0x83.toByte())) }
}

class McReactionsTest {
    @Test fun hashesMatchOtherApps() {
        // Worked out independently (Python hashlib) for the same inputs.
        assertEquals("kkqqvesy", MeshReactions.hash("Hello mesh", 1_764_000_000))
        assertEquals("9rzx17v5", MeshReactions.untimedHash("Room hello"))
        assertEquals("5a03", MeshReactions.shortHash(1_764_000_000, "Alice", "Hello mesh"))
        assertEquals(210078619L, MeshReactions.dartHash("Alice"))
        assertEquals(1L, MeshReactions.dartHash(""))
        assertEquals("0011abcd", MeshReactions.normalize("OOIlABCD"))
        assertNull(MeshReactions.normalize("abcdefgu"))
    }

    @Test fun readsEveryForm() {
        assertEquals(Parsed.Hashed("👍", "b45pc4ek", "AlphaNode"), MeshReactions.parse("@[AlphaNode]👍\nb45pc4ek", Kind.CHANNEL))
        assertEquals(Parsed.Hashed("👍", "b45pc4ek", "AlphaNode"), MeshReactions.parse("👍@[AlphaNode]\nB45PC4EK", Kind.CHANNEL))
        assertEquals(Parsed.Hashed("❤️", "b45pc4ek", null), MeshReactions.parse("❤️\nb45pc4ek", Kind.DIRECT))
        assertEquals(Parsed.Hashed("👍🏽", "b45pc4ek", "a1b2c3d4"), MeshReactions.parse("@[a1b2c3d4]👍🏽\nb45pc4ek", Kind.ROOM))
        assertEquals("👨‍👩‍👧", (MeshReactions.parse("👨‍👩‍👧\nb45pc4ek", Kind.DIRECT) as Parsed.Hashed).emoji)
        assertEquals("🇳🇴", (MeshReactions.parse("🇳🇴\nb45pc4ek", Kind.DIRECT) as Parsed.Hashed).emoji)
        assertEquals("🚀", (MeshReactions.parse("r:abcd:b7", Kind.CHANNEL) as Parsed.Short).emoji)
        assertEquals("💪", MeshReactions.EMOJI_TABLE[0x66]); assertEquals("😶", MeshReactions.EMOJI_TABLE[0x45]); assertEquals("🎉", MeshReactions.EMOJI_TABLE[0x87])
        assertEquals(Parsed.Stamped("🔥", 1_764_000_000, 5, 6), MeshReactions.parse("r:1764000000123_5_6:🔥", Kind.DIRECT))
        // Ordinary messages that only look a little like reactions stay messages.
        assertEquals(184, MeshReactions.EMOJI_TABLE.size)
        for (k in Kind.entries) listOf("👍 nice\nb45pc4ek", "@[AlphaNode]great\nb45pc4ek", "👍\nhello", "hello\nb45pc4ek", "r:A1B2:00", "r:a1b2:b8",
            "👍👍\nb45pc4ek", "@[]👍\nb45pc4ek", "Meet at 5\nsee you").forEach { assertNull("$k: $it", MeshReactions.parse(it, k)) }
        assertNull("a private chat reaction never names anyone", MeshReactions.parse("@[x]👍\nb45pc4ek", Kind.DIRECT))
        assertNull("rooms have no emoji-first form", MeshReactions.parse("👍@[a1b2c3d4]\nb45pc4ek", Kind.ROOM))
    }

    @Test fun indexWaitsForLateMessages() {
        val ix = ReactionIndex(clock = { 1_000L })
        val r = Parsed.Hashed("👍", MeshReactions.hash("hi", 5), "Bob")
        assertNull(ix.find("ch:0", r))
        ix.wait(ReactionIndex.Waiting("ch:0", r, "payload", 0))
        val t = ReactionIndex.Target("p1", Kind.CHANNEL, "ch:0", "Bob", "hi", 5)
        ix.add(t)
        assertEquals("payload", ix.claim(t).single().payload)
        assertEquals(0, ix.waitingCount())
        assertEquals(t, ix.find("ch:0", r))
        assertNull("other channels don't match", ix.find("ch:1", r))
        assertTrue(ix.firstTime("ch:0", r.hash, "Ann", "👍")); assertTrue(!ix.firstTime("ch:0", r.hash, "Ann", "👍"))
    }

    @Test fun radioTranslatesReactionsBothWays() = runBlocking {
        withTimeout(30_000) {
            val fw = MessagingCompanion()
            val bob = ByteArray(32) { 0x55 }
            fw.contacts += FakeCompanion.C(bob, 1, 0, 0xFF, ByteArray(64), "Bob")
            val mc = MeshCoreRadio(MeshCoreLink(fw, false))
            assertTrue(mc.connect("fake").isSuccess)
            mc.refreshChannels()
            val me = mc.selfInfo.value!!.name

            // A channel message, then someone's reaction to it, arrives as a reaction packet for that message.
            val got = async(start = CoroutineStart.UNDISPATCHED) { mc.incomingPackets.take(2).toList() }
            fw.arrive(fw.channelMessage(0, 1_764_000_000, "Ann: Hello mesh"))
            fw.arrive(fw.channelMessage(0, 1_764_000_090, "Cy: @[Ann]👍\n" + MeshReactions.hash("Hello mesh", 1_764_000_000)))
            val (msg, react) = got.await()
            assertEquals("Hello mesh", (msg.payload as MeshPayload.Text).body)
            val rt = react.payload as MeshPayload.Text
            assertTrue(rt.emoji); assertEquals("👍", rt.body); assertEquals(msg.packetId, rt.replyTo); assertEquals("Cy", react.fromShortName)

            // A reaction that beats its message waits, then attaches when the message comes.
            val late = async(start = CoroutineStart.UNDISPATCHED) { mc.incomingPackets.take(2).toList() }
            fw.arrive(fw.channelMessage(0, 1_764_000_200, "Dee: 🎉@[Eve]\n" + MeshReactions.hash("Party at 8", 1_764_000_100)))
            fw.arrive(fw.channelMessage(0, 1_764_000_100, "Eve: Party at 8"))
            val (party, cheer) = late.await()
            assertEquals("Party at 8", (party.payload as MeshPayload.Text).body)
            assertEquals(party.packetId, (cheer.payload as MeshPayload.Text).replyTo)

            // Reacting sends the form other apps read, naming the sender and the message's hash.
            assertTrue(mc.sendText(0, "❤️", null, msg.packetId, true).isSuccess)
            assertEquals("@[Ann]❤️\n" + MeshReactions.hash("Hello mesh", 1_764_000_000), fw.sentChannel.last().second)

            // Our own channel message can be reacted to by others, and its hash uses the time we sent with.
            val id = mc.sendText(0, "Net check-in", null).getOrThrow()
            val ts = fw.sentTimes.last()
            val back = async(start = CoroutineStart.UNDISPATCHED) { mc.incomingPackets.first() }
            fw.arrive(fw.channelMessage(0, ts + 30, "Ann: @[$me]👋\n" + MeshReactions.hash("Net check-in", ts)))
            assertEquals(id, (back.await().payload as MeshPayload.Text).replyTo)

            // Private chats: no sender in the reaction.
            val dm = async(start = CoroutineStart.UNDISPATCHED) { mc.incomingPackets.take(2).toList() }
            fw.arrive(fw.directMessage(bob, 1_764_000_300, "Coffee?"))
            fw.arrive(fw.directMessage(bob, 1_764_000_330, "☕\n" + MeshReactions.hash("Coffee?", 1_764_000_300)))
            val (coffee, cup) = dm.await()
            assertEquals(coffee.packetId, (cup.payload as MeshPayload.Text).replyTo)
            assertTrue(mc.sendText(0, "👍", MC.hex(bob, 6), coffee.packetId, true).isSuccess)
            assertEquals("👍\n" + MeshReactions.hash("Coffee?", 1_764_000_300), fw.sentDirect.last())

            // After a restart the app hands back what it stored, and reactions to those still land.
            mc.disconnect()
            val mc2 = MeshCoreRadio(MeshCoreLink(fw, false))
            assertTrue(mc2.connect("fake").isSuccess)
            mc2.rememberForReactions(listOf(MeshCoreRadio.Stored(msg.packetId, 0, null, "Ann", "Hello mesh", false)))
            val again = async(start = CoroutineStart.UNDISPATCHED) { mc2.incomingPackets.first() }
            fw.arrive(fw.channelMessage(0, 1_764_000_400, "Fay: @[Ann]😂\n" + MeshReactions.hash("Hello mesh", 1_764_000_000)))
            assertEquals(msg.packetId, (again.await().payload as MeshPayload.Text).replyTo)
            mc2.disconnect()
        }
    }

    @Test fun waitingReactionsLastSixHours() {
        val hour = 3_600_000L
        var now = 0L
        val ix = ReactionIndex(clock = { now })
        fun target(text: String) = ReactionIndex.Target(text, Kind.CHANNEL, "ch:0", "Bob", text, 5)
        fun waitFor(t: ReactionIndex.Target, payload: String) = ix.wait(ReactionIndex.Waiting("ch:0", Parsed.Hashed("👍", t.hash, "Bob"), payload, now))

        val a = target("a"); waitFor(a, "pa")
        now = 5 * hour
        assertEquals("after five hours it still lands", listOf("pa"), ix.claim(a).map { it.payload })
        val b = target("b"); waitFor(b, "pb")
        now += 6 * hour
        assertEquals("exactly six hours is still in time", listOf("pb"), ix.claim(b).map { it.payload })
        val c = target("c"); waitFor(c, "pc")
        now += 6 * hour + 1
        // Nothing else has waited since, and the reaction is still too old to show.
        assertTrue(ix.claim(c).isEmpty())
        assertEquals(0, ix.waitingCount())

        // At most 300 wait: the oldest go first. A repeat is still a repeat.
        val many = (0 until 301).map { target("m$it") }
        many.forEach { waitFor(it, it.text) }
        assertEquals(300, ix.waitingCount())
        assertTrue(ix.claim(many.first()).isEmpty())
        assertEquals(listOf("m300"), ix.claim(many.last()).map { it.payload })
        assertTrue(ix.firstTime("ch:0", "k", "Ann", "👍")); assertTrue(!ix.firstTime("ch:0", "k", "Ann", "👍"))
    }

    @Test fun historyKeepsExactlyTheNewest() {
        val dir = kotlin.io.path.createTempDirectory("hist").toFile()
        val h = NodeHistory(dir)
        // 5,001 very short readings (well under 40 bytes a line) still stop at 5,000.
        for (i in 1..5_001) h.record("short", mapOf(NodeHistory.QUEUE to 1.0), timeMs = i.toLong())
        var s = h.samples("short")
        assertEquals(5_000, s.size)
        assertEquals("the oldest went", 2L, s.first().timeMs); assertEquals("the newest stayed", 5_001L, s.last().timeMs)
        // The file is trimmed in batches, never past 5,500 lines, and back to exactly 5,000 when it is.
        val file = dir.listFiles()!!.single { it.name.startsWith("short") }
        for (i in 5_002..5_500) h.record("short", mapOf(NodeHistory.QUEUE to 1.0), timeMs = i.toLong())
        assertEquals(5_500, file.readLines().size)
        h.record("short", mapOf(NodeHistory.QUEUE to 1.0), timeMs = 5_501L)
        assertEquals(5_000, file.readLines().size)
        // After a restart the same 5,000 are there, and the CSV export has them all.
        val again = NodeHistory(dir)
        s = again.samples("short")
        assertEquals(5_000, s.size); assertEquals(502L, s.first().timeMs); assertEquals(5_501L, s.last().timeMs)
        assertEquals(5_001, again.csv("short").trimEnd().lines().size)
        // Longer readings with many values, written by an earlier session (a file the old trimming left long).
        val status = NodeHistory.fromStatus(MC.RepeaterStatus(4100, 0, -110, -90, 10L, 5L, 3L, 60L, 4.5f))
        dir.resolve("long.csv").writeText((1..6_000).joinToString("\n", postfix = "\n") { "$it," + status.entries.joinToString(";") { e -> "${e.key}=${e.value}" } })
        val third = NodeHistory(dir)
        assertEquals(5_000, third.samples("long").size)
        third.record("long", status, timeMs = 6_001L)
        assertEquals(5_000, dir.resolve("long.csv").readLines().size)
        assertEquals(6_001L, third.samples("long").last().timeMs)
        // Clearing still works, and counting starts over.
        third.clear("short")
        assertTrue(third.samples("short").isEmpty())
        third.record("short", mapOf(NodeHistory.QUEUE to 2.0), timeMs = 9L)
        assertEquals(1, third.samples("short").size)
        dir.deleteRecursively()
    }

    @Test fun indexKeepsIdenticalRoomPostsApart() {
        val ix = ReactionIndex()
        val alice = ReactionIndex.Target("a", Kind.ROOM, "room:r", "a1a1a1a1", "OK", 0)
        val bob = ReactionIndex.Target("b", Kind.ROOM, "room:r", "b2b2b2b2", "OK", 0)
        val toAlice = Parsed.Hashed("👍", alice.hash, "a1a1a1a1")
        val toBob = Parsed.Hashed("👍", bob.hash, "b2b2b2b2")
        assertEquals("same text, same room hash", alice.hash, bob.hash)
        ix.add(bob)
        assertNull("Alice's post hasn't come yet: don't settle for Bob's", ix.find("room:r", toAlice))
        ix.add(alice)
        assertEquals(alice, ix.find("room:r", toAlice)); assertEquals(bob, ix.find("room:r", toBob))
        assertTrue(ix.firstTime("room:r", ix.hashedKey(toAlice), "c3c3c3c3", "👍"))
        assertTrue("the same emoji to the other author's post is a different reaction", ix.firstTime("room:r", ix.hashedKey(toBob), "c3c3c3c3", "👍"))
        assertTrue("a relayed copy is still a repeat", !ix.firstTime("room:r", ix.hashedKey(toBob), "c3c3c3c3", "👍"))
    }

    @Test fun reactionsThatBeatTheRestoreStillLandOnce() = runBlocking {
        withTimeout(30_000) {
            val fw = MessagingCompanion()
            val bob = ByteArray(32) { 0x55 }
            val room = ByteArray(32) { 0x66 }
            fw.contacts += FakeCompanion.C(bob, 1, 0, 0xFF, ByteArray(64), "Bob")
            fw.contacts += FakeCompanion.C(room, 3, 0, 0xFF, ByteArray(64), "Club")
            val chHash = MeshReactions.hash("Hello mesh", 1_764_000_000)
            val dmHash = MeshReactions.hash("Coffee?", 1_764_000_300)
            val roomHash = MeshReactions.untimedHash("Meeting moved")
            // A channel, a private and a room reaction wait in the radio, to messages the app stored before a restart.
            fw.queue.addLast(fw.channelMessage(0, 1_764_000_090, "Cy: @[Ann]👍\n$chHash"))
            fw.queue.addLast(fw.directMessage(bob, 1_764_000_330, "☕\n$dmHash"))
            fw.queue.addLast(fw.directMessage(room, 1_764_000_500, "@[1a1a1a1a]🎉\n$roomHash", author = byteArrayOf(0x2b, 0x2b, 0x2b, 0x2b)))
            val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
            val got = java.util.concurrent.CopyOnWriteArrayList<org.highbridge.core.protocol.MeshPacket>()
            val mc = MeshCoreRadio(MeshCoreLink(fw, false))
            // Listening from the start, as the app does: the three come in while connecting and wait for their messages.
            assertTrue(org.highbridge.app.radio.RadioAttach.connect(mc, scope, { got += it }, {}).result.isSuccess)
            delay(300)
            assertEquals("nothing shows before its message is known", 0, got.size)
            assertEquals(3, mc.reactions.waitingCount())

            val stored = listOf(
                MeshCoreRadio.Stored("mc-0-1764000000-${"Ann".hashCode()}", 0, null, "Ann", "Hello mesh", false),
                MeshCoreRadio.Stored("mc-${MC.hex(bob, 6)}-1764000300-", null, MC.hex(bob, 6), "Bob", "Coffee?", false),
                MeshCoreRadio.Stored("mc-${MC.hex(room, 6)}-1764000400-1a1a1a1a", null, MC.hex(room, 6), "Ann · Club", "Meeting moved", false))
            mc.rememberForReactions(stored)
            withTimeout(5_000) { while (got.size < 3) delay(20) }
            val byTarget = got.associate { (it.payload as MeshPayload.Text).replyTo to (it.payload as MeshPayload.Text).body }
            assertEquals(mapOf(stored[0].packetId to "👍", stored[1].packetId to "☕", stored[2].packetId to "🎉"), byTarget)
            assertTrue("reactions never show as messages", got.all { (it.payload as MeshPayload.Text).emoji })
            assertEquals(0, mc.reactions.waitingCount())

            // Restoring again, or a relay repeating a reaction, adds nothing.
            mc.rememberForReactions(stored)
            fw.arrive(fw.channelMessage(0, 1_764_000_090, "Cy: @[Ann]👍\n$chHash"))
            delay(400)
            assertEquals(3, got.size)

            // The other order still works: stored first, then a new reaction.
            fw.arrive(fw.channelMessage(0, 1_764_000_600, "Dee: @[Ann]❤️\n$chHash"))
            withTimeout(5_000) { while (got.size < 4) delay(20) }
            assertEquals(stored[0].packetId, (got.last().payload as MeshPayload.Text).replyTo)
            mc.disconnect(); scope.cancel()
        }
    }

    @Test fun roomReactionsFindTheRightAuthor() = runBlocking {
        withTimeout(30_000) {
            val fw = MessagingCompanion()
            val room = ByteArray(32) { 0x66 }
            val alice = byteArrayOf(0xa1.toByte(), 0xa1.toByte(), 0xa1.toByte(), 0xa1.toByte())
            val bob = byteArrayOf(0xb2.toByte(), 0xb2.toByte(), 0xb2.toByte(), 0xb2.toByte())
            val charlie = byteArrayOf(0x3c, 0x3c, 0x3c, 0x3c)
            fw.contacts += FakeCompanion.C(room, 3, 0, 0xFF, ByteArray(64), "Club")
            val mc = MeshCoreRadio(MeshCoreLink(fw, false))
            assertTrue(mc.connect("fake").isSuccess)
            val got = java.util.concurrent.CopyOnWriteArrayList<org.highbridge.core.protocol.MeshPacket>()
            val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
            scope.launch(start = CoroutineStart.UNDISPATCHED) { mc.incomingPackets.collect { got += it } }
            val ok = MeshReactions.untimedHash("OK")
            suspend fun until(n: Int) { withTimeout(5_000) { while (got.size < n) delay(20) } }

            // Bob's "OK" is here; Charlie's 👍 to Alice's "OK" beats Alice's post, so it waits instead of landing on Bob's.
            fw.arrive(fw.directMessage(room, 1_764_000_010, "OK", author = bob)); until(1)
            fw.arrive(fw.directMessage(room, 1_764_000_020, "@[a1a1a1a1]👍\n$ok", author = charlie))
            delay(300)
            assertEquals(1, got.size)
            fw.arrive(fw.directMessage(room, 1_764_000_005, "OK", author = alice)); until(3)
            val aliceOk = got.first { it.packetId.endsWith("a1a1a1a1") && !(it.payload as MeshPayload.Text).emoji }
            val bobOk = got.first { it.packetId.endsWith("b2b2b2b2") && !(it.payload as MeshPayload.Text).emoji }
            assertEquals(aliceOk.packetId, (got[2].payload as MeshPayload.Text).replyTo)

            // The same 👍 from Charlie to Bob's "OK" is its own reaction, and a relayed copy of it is dropped.
            fw.arrive(fw.directMessage(room, 1_764_000_030, "@[b2b2b2b2]👍\n$ok", author = charlie)); until(4)
            assertEquals(bobOk.packetId, (got[3].payload as MeshPayload.Text).replyTo)
            fw.arrive(fw.directMessage(room, 1_764_000_030, "@[b2b2b2b2]👍\n$ok", author = charlie))
            delay(400)
            assertEquals(4, got.size)
            assertEquals(2, got.count { (it.payload as MeshPayload.Text).emoji })
            mc.disconnect(); scope.cancel()
        }
    }

    @Test fun repeatsOfOurMessagesAreHeard() = runBlocking {
        withTimeout(30_000) {
            val fw = MessagingCompanion()
            val mc = MeshCoreRadio(MeshCoreLink(fw, false))
            assertTrue(mc.connect("fake").isSuccess)
            mc.refreshChannels()
            val id = mc.sendText(1, "Testing 1 2 3", null).getOrThrow()
            val ts = fw.sentTimes.last()
            val payload = MC.sealGroupText(fw.secret, ts, mc.selfInfo.value!!.name + ": Testing 1 2 3")
            assertEquals(ts, MC.openGroupText(payload, fw.secret)?.timestamp)
            assertNull("a wrong key doesn't open it", MC.openGroupText(payload, ByteArray(16)))
            val heard = async(start = CoroutineStart.UNDISPATCHED) { mc.events.filterIsInstance<RadioEvent.Repeat>().first() }
            // Flood, two-hop path (1-byte hashes), as the RX log push carries it.
            val raw = byteArrayOf((MC.PAYLOAD_GRP_TXT shl 2 or 1).toByte(), 2, 0x1a, 0x2b) + payload
            fw.incoming.emit(byteArrayOf(0x88.toByte(), 26, (-97).toByte()) + raw)
            val r = heard.await()
            assertEquals(id, r.packetId); assertTrue(r.outgoing); assertEquals(listOf("1a", "2b"), r.path); assertEquals(6.5f, r.snr)
            mc.disconnect()
        }
    }

    @Test fun historyKeepsReadingsAndRates() {
        val dir = kotlin.io.path.createTempDirectory("hist").toFile()
        val h = NodeHistory(dir, maxLines = 5)
        repeat(8) { i -> h.record("a1b2c3d4e5f6", mapOf(NodeHistory.RECEIVED to i * 100.0, NodeHistory.BATTERY to 4.0 - i * 0.01), timeMs = i * 3_600_000L) }
        val s = h.samples("a1b2c3d4e5f6")
        assertEquals(5, s.size)
        assertEquals(listOf(100.0, 100.0, 100.0, 100.0), NodeHistory.ratePerHour(s, NodeHistory.RECEIVED).map { it.second })
        assertTrue(h.csv("a1b2c3d4e5f6").startsWith("time_utc,rx_packets,battery_v"))
        assertNotNull(NodeHistory.fromStatus(MC.RepeaterStatus(4100, 0, -110, -90, 10L, 5L, 3L, 60L, 4.5f))[NodeHistory.NOISE])
        dir.deleteRecursively()
    }
}

@Suppress("unused") private fun le32(v: Int) = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array()
@Suppress("unused") private suspend fun settle() = delay(50)
