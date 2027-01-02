// SPDX-License-Identifier: GPL-3.0-or-later
package org.highbridge.desktop

import org.highbridge.app.pro.field.*

import kotlin.test.*
import java.time.Instant
import java.nio.file.Files
import org.highbridge.app.pro.Geo
import org.highbridge.core.protocol.MeshNode
import org.highbridge.core.protocol.ProtocolType

class RadioMathTest {
    @Test fun reflectorDirectorySkipsMalformedAndEncryptedEntries() {
        val rows = M17Directory.parse("""{"reflectors":[
            {"designator":"M17-ABC","modules":["A","B","C","C","!"],"encrypted":["B"]},
            {"designator":"M17-XYZ","modules":["D"],"encrypted":["D"]},
            {"designator":"bad","modules":["A"]}
        ]}""")
        assertEquals("M17-ABC", rows.single().code)
        assertEquals(listOf("A","C"), rows.single().modules)
    }
    @Test fun brokerTrustIsIsolatedAndHandlesEmptyStores() {
        val default = javax.net.ssl.SSLContext.getDefault()
        assertNull(BrokerTrust.combined(emptyList()))
        assertTrue(BrokerTrust.factory.supportedCipherSuites.isNotEmpty())
        assertSame(default, javax.net.ssl.SSLContext.getDefault())
    }

    @Test fun favoriteNetsRoundTripWithoutChangingRoster() {
        val dir = Files.createTempDirectory("net-test").toFile()
        try {
            val file = dir.resolve("favorite-nets.json")
            val net = FavoriteNet("Local", "DMR", "TG9", java.time.DayOfWeek.FRIDAY, java.time.LocalTime.NOON)
            assertTrue(FavoriteNet.read(file).isEmpty())
            FavoriteNet.write(file, listOf(net))
            assertEquals(listOf(net), FavoriteNet.read(file))
            FavoriteNet.write(file, emptyList())
            assertTrue(FavoriteNet.read(file).isEmpty())
            file.writeText("corrupt")
            assertFails { FavoriteNet.read(file) }
            assertEquals("corrupt", file.readText())
        } finally { dir.deleteRecursively() }
    }

    @Test fun powerAndAntenna() {
        assertEquals(30.0,RadioMath.wattsToDbm(1.0),1e-9)
        assertEquals(5.0,RadioMath.dbmToWatts(RadioMath.wattsToDbm(5.0)),1e-9)
        assertEquals(31.0,RadioMath.eirpDbm(1.0,3.0,2.0),1e-9)
        assertEquals(0.5,RadioMath.antennaM(149.896229,.25,1.0),1e-9)
        assertFailsWith<IllegalArgumentException>{RadioMath.wattsToDbm(0.0)}
    }
    @Test fun pathsAndBattery() {
        assertEquals(91.67,RadioMath.fsplDb(915.0,1.0),.05)
        assertEquals(25.0,RadioMath.reflectedPercent(3.0),1e-9)
        assertEquals(0.0,RadioMath.mismatchLossDb(1.0),1e-9)
        assertEquals(20.0,RadioMath.runtimeHours(10.0,1.0,.5,.5,0.0,100.0,100.0),1e-9)
        assertTrue(RadioMath.horizonKm(10.0,10.0)>25)
        assertTrue(RadioMath.fresnelM(915.0,5.0,5.0)>28)
        assertFailsWith<IllegalArgumentException>{RadioMath.runtimeHours(10.0,1.0,.5,.1,70.0,50.0,80.0)}
    }
    @Test fun gridRoundTrip() {
        listOf("EN34","FN31pr","AA00aa00","RR99xx99").forEach { grid ->
            val (lat,lon)=RadioMath.gridCenter(grid)
            assertEquals(grid.lowercase(),Geo.maidenhead(lat,lon,grid.length).lowercase())
        }
        assertFailsWith<IllegalArgumentException>{RadioMath.gridCenter("ZZ00")}
    }
    @Test fun localLogAndAdif() {
        val dir=Files.createTempDirectory("highbridge-qso").toFile()
        try {
            val log=LocalQsoLog(dir.resolve("qso.json"))
            val q=Qso("N0CALL",14.074,"FT8","-10","-09",Instant.parse("2026-01-02T03:04:05Z"))
            assertTrue(log.load().isEmpty())
            log.save(listOf(q)); assertEquals(listOf(q),log.load())
            val adif=QsoExport.adif(listOf(q))
            assertTrue(adif.contains("<MODE:4>MFSK <SUBMODE:3>FT8"))
            assertTrue(adif.contains("<QSO_DATE:8>20260102 <TIME_ON:6>030405"))
            assertFailsWith<IllegalArgumentException>{log.save(listOf(q.copy(call="bad")))}
            assertEquals(listOf(q),log.load())
        } finally { dir.deleteRecursively() }
    }
    @Test fun nodeExportPrivacyAndSpreadsheetSafety() {
        val n=MeshNode("id","N","=SUM(1,2)",ProtocolType.MESHCORE,latitude=44.9,longitude=-93.1)
        val csv=NodeReport.csv(listOf(n))
        assertFalse(csv.contains("latitude"))
        assertFalse(csv.contains("44.9"))
        assertTrue(csv.contains("\"'=SUM(1,2)\""))
        assertTrue(NodeReport.csv(listOf(n),true).contains("44.9,-93.1"))
    }
}
