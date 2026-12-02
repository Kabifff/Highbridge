// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import kotlin.test.*
import org.highbridge.app.pro.GeofenceRules.Kind

class GeofenceTest {
    private val f = DesktopFence("one","Test","MESHTASTIC:node",Kind.CIRCLE,listOf(44.0 to -93.0),100.0)
    @Test fun transitionsAndStaleFixes() {
        val m = FenceMonitor()
        fun at(lat: Double, time: Long, now: Long = time) = m.update(listOf(f), mapOf(f.nodeKey to NodePosition(lat,-93.0,time)),now)
        assertTrue(at(44.002,1000).isEmpty())
        assertTrue(at(44.0,2000).single().inside)
        assertTrue(at(44.002,2000).isEmpty())
        assertTrue(at(44.002,1500).isEmpty())
        assertTrue(at(44.002,3000,400000).isEmpty())
        assertFalse(at(44.002,4000).single().inside)
    }
    @Test fun polygonRequiresTwoFixesAndRoundTrips() {
        val p = f.copy(kind=Kind.POLYGON,points=listOf(44.0 to -93.0,44.01 to -93.0,44.01 to -93.01,44.0 to -93.01))
        assertEquals(listOf(p),DesktopFence.load(DesktopFence.save(listOf(p))))
        val m = FenceMonitor()
        fun at(lat: Double,time: Long) = m.update(listOf(p),mapOf(p.nodeKey to NodePosition(lat,-93.005,time)),time)
        assertTrue(at(44.02,1000).isEmpty())
        assertTrue(at(44.005,2000).isEmpty())
        assertTrue(at(44.005,3000).single().inside)
    }
    @Test fun disconnectAndDisableRebaseline() {
        val m = FenceMonitor()
        assertTrue(m.update(listOf(f),mapOf(f.nodeKey to NodePosition(44.0,-93.0,1000)),1000).isEmpty())
        m.update(listOf(f),emptyMap(),2000)
        assertTrue(m.update(listOf(f),mapOf(f.nodeKey to NodePosition(44.002,-93.0,3000)),3000).isEmpty())
        m.update(listOf(f.copy(enabled=false)),emptyMap(),4000)
        assertTrue(m.update(listOf(f),mapOf(f.nodeKey to NodePosition(44.0,-93.0,5000)),5000).isEmpty())
    }
}
