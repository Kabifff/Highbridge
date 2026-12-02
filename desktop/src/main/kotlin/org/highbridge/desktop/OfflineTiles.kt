// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import java.io.File
import java.sql.DriverManager

/** Read-only raster MBTiles. The standard stores rows in TMS order, not XYZ. */
class OfflineTiles private constructor(val file: File, val label: String, val credit: String, val maxZoom: Int, val minZoom: Int) {
    companion object {
        fun tmsRow(z: Int, y: Int): Int {
            require(z in 0..22 && y in 0 until (1 shl z))
            return (1 shl z) - 1 - y
        }

        private fun connect(file: File): java.sql.Connection =
            DriverManager.getConnection("jdbc:sqlite:" + file.toURI().toASCIIString() + "?mode=ro")

        fun open(file: File): OfflineTiles {
            require(file.isFile && file.extension.equals("mbtiles", true)) { "Choose a readable .mbtiles file." }
            val canonical = file.canonicalFile
            return connect(canonical).use { db ->
                val metadata = db.createStatement().use { s ->
                    s.executeQuery("SELECT name, value FROM metadata").use { r ->
                        buildMap<String, String> { while (r.next()) put(r.getString(1), r.getString(2)) }
                    }
                }
                require(metadata["format"]?.lowercase() in setOf("png", "jpg", "jpeg", "webp")) {
                    "Only raster PNG, JPEG and WebP MBTiles are supported (not vector tiles)."
                }
                require(metadata["scheme"]?.lowercase() in setOf(null, "tms")) { "Only standard TMS MBTiles are supported." }
                val zoom = db.createStatement().use { s ->
                    s.executeQuery("SELECT min(zoom_level), max(zoom_level) FROM tiles").use { r ->
                        check(r.next() && r.getObject(1) != null) { "The MBTiles file has no tiles." }
                        r.getInt(1) to r.getInt(2)
                    }
                }
                require(zoom.first in 0..22 && zoom.second in zoom.first..22) { "Invalid tile zoom range." }
                OfflineTiles(canonical, metadata["name"]?.take(100) ?: canonical.nameWithoutExtension,
                    metadata["attribution"]?.take(250) ?: "Local MBTiles · attribution not supplied", zoom.second, zoom.first)
            }
        }
    }

    fun tile(z: Int, x: Int, y: Int): ByteArray? {
        if (z !in minZoom..maxZoom || x !in 0 until (1 shl z) || y !in 0 until (1 shl z)) return null
        return connect(file).use { db ->
            db.prepareStatement("SELECT tile_data FROM tiles WHERE zoom_level=? AND tile_column=? AND tile_row=? AND length(tile_data)<=4194304 LIMIT 1").use { s ->
                s.setInt(1, z); s.setInt(2, x); s.setInt(3, tmsRow(z, y))
                s.executeQuery().use { r -> if (r.next()) r.getBytes(1) else null }
            }
        }
    }
}
