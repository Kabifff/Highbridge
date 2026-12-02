// SPDX-License-Identifier: GPL-3.0-or-later
package org.highbridge.desktop

import kotlin.test.*
import java.nio.file.Files
import java.sql.DriverManager

class OfflineTilesTest {
    @Test fun xyzToTms() {
        assertEquals(0, OfflineTiles.tmsRow(0, 0))
        assertEquals(7, OfflineTiles.tmsRow(3, 0))
        assertEquals(0, OfflineTiles.tmsRow(3, 7))
        assertFailsWith<IllegalArgumentException> { OfflineTiles.tmsRow(3, 8) }
    }

    @Test fun readsLocalRasterAndRejectsVector() {
        val file = Files.createTempFile("highbridge offline ", ".mbtiles").toFile()
        try {
            DriverManager.getConnection("jdbc:sqlite:" + file.absolutePath).use { db ->
                db.createStatement().use { s ->
                    s.execute("CREATE TABLE metadata(name TEXT,value TEXT)")
                    s.execute("INSERT INTO metadata VALUES ('format','png'),('name','Test map')")
                    s.execute("CREATE TABLE tiles(zoom_level INTEGER,tile_column INTEGER,tile_row INTEGER,tile_data BLOB)")
                    s.execute("INSERT INTO tiles VALUES (3,2,6,X'010203')")
                }
            }
            val map = OfflineTiles.open(file)
            assertEquals("Test map", map.label)
            assertEquals(3, map.maxZoom)
            assertContentEquals(byteArrayOf(1,2,3), map.tile(3,2,1))
            assertNull(map.tile(3,2,2))
            assertNull(map.tile(23,0,0))
            DriverManager.getConnection("jdbc:sqlite:" + file.absolutePath).use { db ->
                db.createStatement().use { it.execute("UPDATE metadata SET value='pbf' WHERE name='format'") }
            }
            assertFailsWith<IllegalArgumentException> { OfflineTiles.open(file) }
        } finally { file.delete() }
    }
}
