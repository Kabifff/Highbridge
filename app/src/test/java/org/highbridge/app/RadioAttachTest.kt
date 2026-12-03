// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.highbridge.app.radio.RadioAttach
import org.highbridge.core.protocol.MeshPacket
import org.highbridge.core.protocol.MeshPayload
import org.highbridge.protocol.meshcore.MeshCoreLink
import org.highbridge.protocol.meshcore.MeshCoreRadio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/** Messages a MeshCore radio kept while nobody was connected must reach the app when it connects. */
class RadioAttachTest {
    private val bob = ByteArray(32) { 0x55 }

    /** A radio holding one channel message and one private message, as after a night with the phone away. */
    private fun withQueue(fw: MessagingCompanion = MessagingCompanion()) = fw.apply {
        queue.addLast(channelMessage(0, 1_764_000_000, "Ann: Anyone up?"))
        queue.addLast(directMessage(bob, 1_764_000_060, "Call me when you see this"))
    }

    private fun texts(got: List<MeshPacket>) = got.map { (it.payload as MeshPayload.Text).body }.sorted()

    private suspend fun settleAt(n: Int, got: List<*>) {
        withTimeout(10_000) { while (got.size < n) delay(20) }
        delay(300) // nothing more should follow
    }

    @Test fun queuedMessagesArriveExactlyOnce() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val got = CopyOnWriteArrayList<MeshPacket>()
        val fw = withQueue()
        val radio = MeshCoreRadio(MeshCoreLink(fw, false))
        val a = RadioAttach.connect(radio, scope, { got += it }, {})
        assertTrue(a.result.isSuccess)
        settleAt(2, got)
        assertEquals(listOf("Anyone up?", "Call me when you see this"), texts(got))
        assertTrue("the radio's queue was emptied", fw.queue.isEmpty())
        radio.disconnect(); scope.cancel()
    }

    @Test fun listeningAfterConnectingWouldMissThem() = runBlocking {
        // Why the order matters: the radio empties its queue inside connect(), and its flows don't replay.
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val got = CopyOnWriteArrayList<MeshPacket>()
        val radio = MeshCoreRadio(MeshCoreLink(withQueue(), false))
        assertTrue(radio.connect("").isSuccess)
        scope.launch(start = CoroutineStart.UNDISPATCHED) { radio.incomingPackets.collect { got += it } }
        delay(500)
        assertEquals(0, got.size)
        radio.disconnect(); scope.cancel()
    }

    @Test fun aFailedTryLeavesNoListenersAndLosesNothing() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val got = CopyOnWriteArrayList<MeshPacket>()
        val fw = withQueue(object : MessagingCompanion() {
            var fails = 1
            override suspend fun open(): Result<Unit> = if (fails-- > 0) Result.failure(IllegalStateException("radio busy")) else super.open()
        })
        val first = RadioAttach.connect(MeshCoreRadio(MeshCoreLink(fw, false)), scope, { got += it }, {})
        assertTrue(first.result.isFailure)
        assertTrue("listeners of the failed try are stopped", first.jobs.all { it.isCancelled })
        assertEquals("nothing was taken from the radio", 2, fw.queue.size)

        val radio = MeshCoreRadio(MeshCoreLink(fw, false))
        val second = RadioAttach.connect(radio, scope, { got += it }, {})
        assertTrue(second.result.isSuccess)
        settleAt(2, got)
        assertEquals(listOf("Anyone up?", "Call me when you see this"), texts(got))
        assertEquals("one set of listeners", 2, (first.jobs + second.jobs).count { it.isActive })
        radio.disconnect(); scope.cancel()
    }
}
