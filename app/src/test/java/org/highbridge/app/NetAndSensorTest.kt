// SPDX-License-Identifier: GPL-3.0-or-later
package org.highbridge.app

import org.highbridge.app.pro.field.NetRoster
import org.highbridge.app.ui.Readings
import org.highbridge.core.protocol.SensorReading
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class NetAndSensorTest {
    @Test fun rosterOrderAndExport() {
        val time = Instant.parse("2026-03-02T04:05:06Z")
        val first = NetRoster.add(emptyList(), " n0abc/p ", true, time)
        val rows = NetRoster.add(first, "K0XYZ", false, time.plusSeconds(30))
        assertEquals(listOf("N0ABC/P", "K0XYZ"), rows.map { it.call })
        for (invalid in listOf("N0ABC/P", "=K0ABC", "ABC", "123", "K0/X/")) {
            assertThrows(IllegalArgumentException::class.java) { NetRoster.add(rows, invalid, false) }
        }
        assertTrue(NetRoster.csv(rows).contains("2026-03-02T04:05:06Z,true"))
    }

    @Test fun gasBandsDoNotChangeParticleReadings() {
        for ((name, limits) in mapOf("VOC index" to listOf(100,250,400), "NOx index" to listOf(20,150,300))) {
            val bands = listOf("Normal","Moderate","High","Very high")
            limits.forEachIndexed { i, v ->
                assertEquals(bands[i], Readings.gasBand(SensorReading(name,v.toDouble())))
                assertEquals(bands[i+1], Readings.gasBand(SensorReading(name,v+1.0)))
            }
            for (bad in listOf(0.0,501.0,Double.NaN)) assertNull(Readings.gasBand(SensorReading(name,bad)))
        }
        assertNull(Readings.gasBand(SensorReading("PM2.5", 70.0)))
    }
}
