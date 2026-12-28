// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.pro

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.Inflater
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.tan

/** Ground height in metres anywhere in an area that was loaded beforehand. */
fun interface Ground { fun at(lat: Double, lon: Double): Double }

/**
 * Ground heights for whole areas, from the open Terrain Tiles dataset on AWS (Terrarium PNGs, one height per pixel, about
 * 55 m apart at the latitude of Saint Paul). Tiles are kept in [dir], so a place looked at once works without internet.
 */
class Terrain(private val dir: File, private val userAgent: String, private val fetch: (suspend (String) -> ByteArray)? = null) {
    private val limit = Semaphore(4)
    private val mem = object : LinkedHashMap<Long, FloatArray>(64, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<Long, FloatArray>?) = size > MAX_TILES + 20
    }

    /** Loads every tile within [radiusM] of a point and returns the ground there. Fails with a plain reason when one can't be had. */
    suspend fun around(lat: Double, lon: Double, radiusM: Double): Result<Ground> {
        val dLat = radiusM / 111_320.0; val dLon = radiusM / (111_320.0 * cos(Math.toRadians(lat)).coerceAtLeast(0.05))
        return box(lat - dLat, lon - dLon, lat + dLat, lon + dLon)
    }

    suspend fun box(south: Double, west: Double, north: Double, east: Double): Result<Ground> = withContext(Dispatchers.IO) {
        runCatching {
            // The finest level that keeps the area to a sensible number of tiles.
            var z = ZOOM; var keys = tiles(z, south, west, north, east)
            while (keys.size > MAX_TILES && z > 6) { z--; keys = tiles(z, south, west, north, east) }
            val got = coroutineScope { keys.map { (x, y) -> async { limit.withPermit { key(z, x, y) to load(z, x, y) } } }.awaitAll() }.toMap()
            grid(z, got)
        }
    }

    private suspend fun load(z: Int, x: Int, y: Int, tries: Int = 2): FloatArray {
        val k = key(z, x, y)
        synchronized(mem) { mem[k] }?.let { return it }
        val f = File(dir, "$z-$x-$y.png")
        val saved = if (f.isFile) runCatching { decode(f.readBytes()) }.getOrNull() else null
        val h = saved ?: run {
            var last: Throwable? = null
            for (i in 0 until tries) {
                val b = runCatching { get("$BASE/$z/$x/$y.png") }.onFailure { last = it }.getOrNull() ?: continue
                val d = decode(b)
                runCatching { dir.mkdirs(); val t = File(dir, f.name + ".part"); t.writeBytes(b); if (!t.renameTo(f)) { f.delete(); t.renameTo(f) } }
                return@run d
            }
            throw java.io.IOException("Couldn't get ground heights. They need the internet the first time you look at a place.", last)
        }
        synchronized(mem) { mem[k] = h }
        return h
    }

    private suspend fun get(url: String): ByteArray {
        fetch?.let { f -> return f(url) }
        val c = (URL(url).openConnection() as HttpURLConnection).apply { connectTimeout = 15_000; readTimeout = 20_000; setRequestProperty("User-Agent", userAgent) }
        try {
            check(c.responseCode == 200) { "HTTP ${c.responseCode}" }
            return c.inputStream.use { it.readBytes() }
        } finally { c.disconnect() }
    }

    companion object {
        const val BASE = "https://s3.amazonaws.com/elevation-tiles-prod/terrarium"
        const val ZOOM = 11; const val MAX_TILES = 80; private const val SIZE = 256

        private fun key(z: Int, x: Int, y: Int) = (z.toLong() shl 56) or (x.toLong() shl 28) or y.toLong()
        private fun px(lon: Double, z: Int) = (lon + 180) / 360 * 2.0.pow(z) * SIZE
        private fun py(lat: Double, z: Int): Double { val r = Math.toRadians(lat.coerceIn(-85.0, 85.0)); return (1 - ln(tan(r) + 1 / cos(r)) / PI) / 2 * 2.0.pow(z) * SIZE }

        fun tiles(z: Int, south: Double, west: Double, north: Double, east: Double): List<Pair<Int, Int>> {
            val n = 1 shl z
            // One pixel more all round, for the smoothing between pixels.
            val x0 = floor((px(west, z) - 1) / SIZE).toInt(); val x1 = floor((px(east, z) + 1) / SIZE).toInt()
            val y0 = floor((py(north, z) - 1) / SIZE).toInt().coerceIn(0, n - 1); val y1 = floor((py(south, z) + 1) / SIZE).toInt().coerceIn(0, n - 1)
            return (y0..y1).flatMap { y -> (x0..x1).map { x -> ((x % n) + n) % n to y } }.distinct()
        }

        private fun grid(z: Int, tiles: Map<Long, FloatArray>): Ground {
            val n = 1 shl z
            fun h(x: Int, y: Int): Double {
                val yy = y.coerceIn(0, n * SIZE - 1); val xx = ((x % (n * SIZE)) + n * SIZE) % (n * SIZE)
                val t = tiles[key(z, xx / SIZE, yy / SIZE)] ?: return Double.NaN
                return t[(yy % SIZE) * SIZE + xx % SIZE].toDouble()
            }
            return Ground { lat, lon ->
                val x = px(lon, z) - 0.5; val y = py(lat, z) - 0.5
                val x0 = floor(x).toInt(); val y0 = floor(y).toInt(); val fx = x - x0; val fy = y - y0
                val v = (h(x0, y0) * (1 - fx) + h(x0 + 1, y0) * fx) * (1 - fy) + (h(x0, y0 + 1) * (1 - fx) + h(x0 + 1, y0 + 1) * fx) * fy
                // Below the lowest land on Earth it's seabed, and radio paths cross the water's surface.
                if (v.isNaN() || v < -430) 0.0 else v
            }
        }

        /** Terrarium colours to metres: red × 256 + green + blue / 256 − 32768. Reads 8-bit RGB or RGBA PNGs without interlacing. */
        fun decode(png: ByteArray): FloatArray {
            fun i32(o: Int) = ((png[o].toInt() and 0xFF) shl 24) or ((png[o + 1].toInt() and 0xFF) shl 16) or ((png[o + 2].toInt() and 0xFF) shl 8) or (png[o + 3].toInt() and 0xFF)
            require(png.size > 45 && png[1].toInt() == 'P'.code && png[2].toInt() == 'N'.code) { "Not a height tile" }
            val w = i32(16); val hgt = i32(20); val type = png[25].toInt()
            val bpp = when (type) { 2 -> 3; 6 -> 4; else -> error("Unknown height tile format") }
            require(w == SIZE && hgt == SIZE && png[24].toInt() == 8 && png[28].toInt() == 0) { "Unknown height tile format" }
            val packed = ByteArrayOutputStream(png.size)
            var o = 8
            while (o + 12 <= png.size) {
                val len = i32(o)
                require(len >= 0 && o + 12 + len <= png.size) { "Damaged height tile" }
                if (String(png, o + 4, 4, Charsets.US_ASCII) == "IDAT") packed.write(png, o + 8, len)
                o += 12 + len
            }
            val row = w * bpp; val raw = ByteArray((row + 1) * hgt)
            val inf = Inflater()
            try {
                inf.setInput(packed.toByteArray())
                var n = 0
                while (n < raw.size) { val k = inf.inflate(raw, n, raw.size - n); if (k <= 0) error("Damaged height tile"); n += k }
            } finally { inf.end() }
            val cur = IntArray(row); val prev = IntArray(row); val out = FloatArray(w * hgt)
            for (y in 0 until hgt) {
                val base = y * (row + 1); val filter = raw[base].toInt()
                for (i in 0 until row) {
                    val v = raw[base + 1 + i].toInt() and 0xFF
                    val a = if (i >= bpp) cur[i - bpp] else 0; val b = prev[i]; val c = if (i >= bpp) prev[i - bpp] else 0
                    cur[i] = (v + when (filter) {
                        0 -> 0; 1 -> a; 2 -> b; 3 -> (a + b) / 2
                        4 -> { val p = a + b - c; val pa = kotlin.math.abs(p - a); val pb = kotlin.math.abs(p - b); val pc = kotlin.math.abs(p - c); if (pa <= pb && pa <= pc) a else if (pb <= pc) b else c }
                        else -> error("Damaged height tile")
                    }) and 0xFF
                }
                for (x in 0 until w) out[y * w + x] = cur[x * bpp] * 256f + cur[x * bpp + 1] + cur[x * bpp + 2] / 256f - 32768f
                cur.copyInto(prev)
            }
            return out
        }
    }
}
