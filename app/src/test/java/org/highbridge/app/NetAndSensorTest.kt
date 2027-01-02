// SPDX-License-Identifier: GPL-3.0-or-later
package org.highbridge.app

import org.highbridge.app.pro.field.NetRoster
import org.highbridge.app.ui.Readings
import org.highbridge.core.protocol.SensorReading
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class NetAndSensorTest {
    @Test fun markerCellsRemainStableAndSplitAtHigherZoom() {
        fun cell(lat: Double, lon: Double, zoom: Int) = org.highbridge.app.ui.screens.markerCell(lat,lon,zoom)
        assertEquals(cell(44.946,-93.109,7),cell(44.947,-93.108,7))
        assertNotEquals(cell(44.946,-93.109,16),cell(44.947,-93.108,16))
        assertEquals(0, cell(90.0,-180.0,3).second)
        assertEquals(63, cell(-90.0,180.0,3).second)
    }

    @Test fun weeklyNetUsesUtcAndEscapesCalendarFields() {
        val now = Instant.parse("2026-03-02T04:05:06Z")
        val net = org.highbridge.app.pro.field.FavoriteNet("É".repeat(40) + ", A", "M17", "REF;B",
            java.time.DayOfWeek.MONDAY, java.time.LocalTime.of(4, 5))
        assertEquals(Instant.parse("2026-03-09T04:05:00Z"), net.next(now))
        assertEquals(Instant.parse("2026-03-02T04:05:00Z"), net.windowStart(now))
        assertEquals(net.next(now), net.windowStart(Instant.parse("2026-03-02T05:05:00Z")))
        assertEquals("https://qso1.net/nets/m17", net.directory())
        val data = net.calendar(now)
        assertTrue(data.contains("DTSTART:20260309T040500Z"))
        assertTrue(data.contains("RRULE:FREQ=WEEKLY"))
        assertTrue(data.contains("TRIGGER:-PT10M"))
        assertTrue(data.contains("REF\\;B"))
        assertTrue(data.lines().all { it.toByteArray().size <= 75 })
        assertThrows(IllegalArgumentException::class.java) { net.copy(name = "a\nEND:VEVENT") }
    }

    @Test fun voiceContactsExportDigitalVoiceSubmodes() {
        for (mode in listOf("DMR","M17","DSTAR","C4FM","FREEDV")) {
            val q = org.highbridge.app.pro.field.Qso("K0ABC", 440.0, mode, "", "")
            assertTrue(org.highbridge.app.pro.field.QsoExport.adif(listOf(q))
                .contains("<MODE:12>DIGITALVOICE <SUBMODE:${mode.length}>$mode"))
        }
    }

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
