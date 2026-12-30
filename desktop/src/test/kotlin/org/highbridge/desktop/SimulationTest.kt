// SPDX-License-Identifier: GPL-3.0-or-later
package org.highbridge.desktop

import org.highbridge.app.pro.field.*

import kotlin.test.*
import kotlinx.coroutines.runBlocking
import org.highbridge.core.protocol.ProtocolType

class SimulationTest {
    @Test fun publicTrafficUsesRealBridgeAndDeduplicates() = runBlocking {
        val sim = MeshSimulation(this) { 99 }
        sim.send("sim-0-1", "hello")
        assertEquals(1, sim.state.value.stats.forwardedCount)
        assertEquals("[MT:MT1] hello", sim.state.value.messages.last().body)
        assertEquals(ProtocolType.MESHCORE, sim.state.value.messages.last().protocol)
        sim.send("sim-0-1", "hello")
        assertEquals(1, sim.state.value.stats.forwardedCount)
        assertEquals(1, sim.state.value.stats.loopsBlocked)
        sim.send("sim-1-1", "hello back")
        assertEquals(2, sim.state.value.stats.forwardedCount)
    }
    @Test fun privateAndDisabledTrafficNeverForward() = runBlocking {
        val sim = MeshSimulation(this) { 99 }
        sim.send("sim-0-1", "private", true)
        assertEquals(0, sim.state.value.stats.forwardedCount)
        sim.setBridge(false)
        sim.send("sim-0-1", "disabled")
        assertEquals(0, sim.state.value.stats.forwardedCount)
        sim.setBridge(true, false)
        sim.send("sim-1-1", "wrong direction")
        assertEquals(0, sim.state.value.stats.forwardedCount)
        sim.send("sim-0-1", "right direction")
        assertEquals(1, sim.state.value.stats.forwardedCount)
    }
    @Test fun lossDisconnectAndReset() = runBlocking {
        val sim = MeshSimulation(this) { 99 }
        sim.setConnected(ProtocolType.MESHCORE, false)
        sim.send("sim-0-1", "no destination")
        assertEquals(1, sim.state.value.stats.failedCount)
        assertEquals(1, sim.state.value.dropped)
        sim.setConnected(ProtocolType.MESHCORE, true)
        sim.setLoss(100)
        sim.send("sim-0-1", "lost")
        assertEquals(2, sim.state.value.dropped)
        sim.reset()
        assertEquals(0, sim.state.value.dropped)
        assertEquals(0, sim.state.value.stats.forwardedCount)
        assertTrue(sim.state.value.messages.isEmpty())
        assertEquals(6, sim.state.value.nodes.size)
        sim.send("sim-0-1", "no destination")
        assertEquals(1, sim.state.value.stats.forwardedCount)
    }
    @Test fun telemetryOnlyMovesConnectedNodes() = runBlocking {
        val sim = MeshSimulation(this) { 99 }
        val before = sim.state.value.nodes
        sim.setConnected(ProtocolType.MESHCORE, false)
        sim.tick()
        val after = sim.state.value.nodes
        assertNotEquals(before.first().latitude, after.first().latitude)
        assertEquals(before.first().batteryPct!! - 1, after.first().batteryPct)
        assertEquals(before.last(), after.last())
    }
}
