// SPDX-License-Identifier: GPL-3.0-or-later
package org.highbridge.desktop

import org.highbridge.app.pro.field.*

import kotlin.test.*
import org.highbridge.core.protocol.*

class PacketMonitorTest {
    private fun packet(privateMessage: Boolean=false) = MeshPacket("secret-id",ProtocolType.MESHTASTIC,"secret-sender","secret-name",
        if(privateMessage) "secret-receiver" else null,0,MeshPayload.Text("private body"),timestampMs=1000)
    @Test fun captureOptInBoundedAndRedacted() {
        val m=PacketMonitor(2)
        m.observe(packet()); assertTrue(m.rows.value.isEmpty())
        m.start(); m.observe(packet(true)); assertTrue(m.rows.value.isEmpty())
        m.observe(packet()); assertEquals(12,m.rows.value.single().bytes)
        val json=m.rows.value.single().json().toString()
        assertFalse(json.contains("secret")); assertFalse(json.contains("private body"))
        repeat(3){m.observe(packet())}; assertEquals(2,m.rows.value.size)
        m.stop(); m.clear(); m.observe(packet()); assertTrue(m.rows.value.isEmpty())
        m.start(); m.observe(packet()); m.reset(); assertFalse(m.active.value); assertTrue(m.rows.value.isEmpty())
    }
    @Test fun rfMetricsWithoutIdentifiers() {
        val m=PacketMonitor(); m.start()
        m.observe(RadioEvent.RxLog(ProtocolType.MESHCORE,8f,-90,1,2,"secret-hop",5,1000))
        val r=m.rows.value.single()
        assertEquals(-90,r.rssi); assertEquals(8f,r.snr)
        assertFalse(r.json().toString().contains("secret"))
    }
}
