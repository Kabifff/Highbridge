// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.pro

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant

/**
 * Asks a community mesh analyzer what its listening stations hear: which repeaters are up, who passes traffic to whom, and
 * who heard a message. Works with CoreScope servers (open source, GPL-3.0). There's no built-in server: people type in their area's.
 */
class MeshObservers(address: String, private val userAgent: String, private val get: (suspend (String) -> String)? = null) {
    val base = normalize(address) ?: error("That isn't a web address")

    enum class State(val label: String) { UP("Online"), QUIET("Quiet"), DOWN("Offline"), UNKNOWN("Unknown") }
    data class Node(val keyHex: String, val name: String, val lat: Double?, val lon: Double?, val lastHeardMs: Long, val relayed24h: Int?, val room: Boolean) {
        fun known() = KnownRepeater(keyHex, name, lat, lon, lastHeardMs)
    }
    data class Edge(val a: String, val b: String, val count: Int, val snr: Double?)
    data class Mesh(val nodes: List<Node>, val edges: List<Edge>, val fetchedMs: Long)
    data class Day(val label: String, val packets: Int)
    data class Station(val name: String, val snr: Double?, val packets: Int)
    data class Detail(val days: List<Day>, val heardBy: List<Station>, val availablePct: Double?, val longestSilenceMs: Long?)
    data class HeardBy(val station: String, val hops: Int, val snr: Double?, val lat: Double?, val lon: Double?)

    /** Every repeater and room server it knows, and the links between them (up to 6,000 nodes). */
    suspend fun mesh(): Result<Mesh> = runCatching {
        val nodes = ArrayList<Node>()
        for (role in listOf("repeater", "room")) {
            var offset = 0
            do {
                val o = JSONObject(fetch("/api/nodes?role=$role&limit=1000&offset=$offset"))
                nodes += parseNodes(o); offset += 1000
            } while (o.optBoolean("has_more") && offset < 3000)
        }
        // Links are a bonus: an older server without them still shows its repeaters.
        val edges = runCatching { parseEdges(JSONObject(fetch("/api/analytics/neighbor-graph"))) }.getOrDefault(emptyList())
        Mesh(nodes.distinctBy { it.keyHex }, edges, System.currentTimeMillis())
    }

    suspend fun detail(keyHex: String): Result<Detail> = runCatching { parseDetail(JSONObject(fetch("/api/nodes/${hex(keyHex)}/analytics?days=14"))) }

    /** What it knows about one repeater, such as when it was last heard; null when it doesn't know it. */
    suspend fun node(keyHex: String): Result<Node?> = runCatching {
        val body = try { fetch("/api/nodes/${hex(keyHex)}") } catch (e: NotFound) { return@runCatching null }
        val o = JSONObject(body)
        parseNodes(JSONObject().put("nodes", JSONArray().put(o.optJSONObject("node") ?: o))).firstOrNull()
    }

    /** The stations that heard the packet filed under [contentHash]; empty when none did (or none yet). */
    suspend fun whoHeard(contentHash: String): Result<List<HeardBy>> = runCatching {
        val body = try { fetch("/api/packets/${hex(contentHash)}") } catch (e: NotFound) { return@runCatching emptyList() }
        val places = runCatching { parseStations(JSONObject(fetch("/api/observers"))) }.getOrDefault(emptyMap())
        parseHeard(JSONObject(body), places)
    }

    class NotFound : java.io.IOException("Not found")

    private fun hex(s: String): String { require(s.isNotEmpty() && s.length <= 64 && s.all { it in "0123456789abcdefABCDEF" }) { "Bad id" }; return s.lowercase() }

    private suspend fun fetch(path: String): String = get?.invoke(base + path) ?: withContext(Dispatchers.IO) {
        val c = (URL(base + path).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000; readTimeout = 25_000; setRequestProperty("User-Agent", userAgent); setRequestProperty("Accept", "application/json")
        }
        try {
            when (c.responseCode) { 200 -> {}; 404 -> throw NotFound(); else -> error("The analyzer answered with an error (${c.responseCode})") }
            val b = c.inputStream.use { s -> val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(16_384)
                while (true) { val n = s.read(buf); if (n < 0) break; out.write(buf, 0, n); check(out.size() <= MAX_BYTES) { "The analyzer sent too much data" } }; out.toByteArray() }
            String(b, Charsets.UTF_8).also { check(it.trimStart().startsWith("{")) { "That address isn't a CoreScope analyzer" } }
        } finally { c.disconnect() }
    }

    companion object {
        private const val MAX_BYTES = 24 * 1024 * 1024
        const val HOUR = 3_600_000L

        /** "analyzer.example.org/#/map" to "https://analyzer.example.org". Secure addresses only, except on your own network. Null if it isn't one. */
        fun normalize(address: String): String? {
            val a = address.trim().substringBefore('#').substringBefore('?').trimEnd('/')
            if (a.isEmpty() || a.any { it.isWhitespace() }) return null
            val u = if ("://" in a) a else "https://$a"
            return u.takeIf { Automations.allowedWebhookUrl(it) && runCatching { URL(it).host.isNotBlank() }.getOrDefault(false) }
        }

        /** Up when heard within a day, quiet within three, then down: repeaters may only announce themselves once a day. */
        fun state(lastHeardMs: Long, nowMs: Long): State = when {
            lastHeardMs <= 0 -> State.UNKNOWN; nowMs - lastHeardMs < 24 * HOUR -> State.UP; nowMs - lastHeardMs < 72 * HOUR -> State.QUIET; else -> State.DOWN }

        fun time(v: Any?): Long = when (v) {
            is Number -> v.toLong().let { if (it in 1..99_999_999_999L) it * 1000 else it }
            is String -> runCatching { Instant.parse(v).toEpochMilli() }.recoverCatching { java.time.OffsetDateTime.parse(v).toInstant().toEpochMilli() }
                .recoverCatching { Instant.parse(v.trim().replace(' ', 'T') + "Z").toEpochMilli() }.getOrDefault(0L)
            else -> 0L
        }
        private fun JSONObject.dbl(k: String): Double? = if (isNull(k)) null else optDouble(k).takeIf { !it.isNaN() }
        private fun JSONObject.str(k: String): String = if (isNull(k)) "" else optString(k)
        private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

        fun parseNodes(o: JSONObject): List<Node> = o.optJSONArray("nodes").objects().mapNotNull { n ->
            val key = n.str("public_key").lowercase()
            val role = n.str("role")
            if (key.length < 12 || role !in listOf("repeater", "room")) return@mapNotNull null
            val lat = n.dbl("lat"); val lon = n.dbl("lon"); val placed = lat != null && lon != null && (lat != 0.0 || lon != 0.0) && abs(lat) <= 90 && abs(lon) <= 180
            Node(key, n.str("name").ifBlank { key.take(8).uppercase() }, lat.takeIf { placed }, lon.takeIf { placed },
                listOf("last_heard", "last_seen", "last_certain_relay").maxOf { time(n.opt(it)) }, if (n.has("relay_count_24h")) n.optInt("relay_count_24h") else null, role == "room")
        }
        private fun abs(v: Double) = kotlin.math.abs(v)

        fun parseEdges(o: JSONObject): List<Edge> = o.optJSONArray("edges").objects().filter { !it.optBoolean("ambiguous") }
            .map { Edge(it.str("source").lowercase(), it.str("target").lowercase(), it.optInt("weight"), it.dbl("avg_snr")) }.filter { it.a.isNotEmpty() && it.b.isNotEmpty() }

        fun parseDetail(o: JSONObject): Detail {
            // The timeline comes in buckets of an hour or more; add them up by day.
            val days = LinkedHashMap<String, Int>()
            o.optJSONArray("activityTimeline").objects().forEach { b -> val d = b.str("bucket").ifBlank { b.str("label") }.take(10); if (d.isNotBlank()) days[d] = (days[d] ?: 0) + b.optInt("count") }
            val heard = o.optJSONArray("heardBy").objects().map { Station(it.str("observer_name").ifBlank { it.str("observer_id").take(8) }, it.dbl("medianSnr"), it.optInt("count")) }
            val c = o.optJSONObject("computedStats")
            return Detail(days.map { Day(it.key, it.value) }.takeLast(14), heard.sortedByDescending { it.packets }, c?.dbl("availabilityPct"), c?.optLong("longestSilenceMs")?.takeIf { it > 0 })
        }

        fun parseStations(o: JSONObject): Map<String, Pair<Double, Double>> = o.optJSONArray("observers").objects().mapNotNull { s ->
            val la = s.dbl("lat"); val lo = s.dbl("lon"); if (la == null || lo == null || la == 0.0 && lo == 0.0) null else s.str("id").lowercase() to (la to lo) }.toMap()

        fun parseHeard(o: JSONObject, places: Map<String, Pair<Double, Double>>): List<HeardBy> = o.optJSONArray("observations").objects().map { b ->
            val id = b.str("observer_id"); val p = places[id.lowercase()]
            val hops = when (val h = b.opt("path_json")) { is JSONArray -> h.length(); is String -> runCatching { JSONArray(h).length() }.getOrDefault(0); else -> 0 }
            HeardBy(b.str("observer_name").ifBlank { id.take(8) }, hops, b.dbl("snr"), p?.first, p?.second)
        }.groupBy { it.station }.map { (_, l) -> l.minByOrNull { it.hops }!! }.sortedBy { it.hops }
    }
}

/** Repeaters you asked to be told about: one alert when a repeater has been silent for its limit, one when it's back. */
object RepeaterWatch {
    data class Item(val keyHex: String, val name: String, val limitHours: Int = 24, val lastHeardMs: Long = 0, val downSinceMs: Long = 0,
                    /** Past outages, newest first: when it was last heard and when it came back. */
                    val outages: List<Pair<Long, Long>> = emptyList())
    data class Alert(val item: Item, val back: Boolean, val silentMs: Long)
    val LIMITS = listOf(6, 12, 24, 48)

    /** What changed now that [item] was last heard at [heardMs]. Pass 0 when the analyzer doesn't know it; nothing changes then. */
    fun step(item: Item, heardMs: Long, nowMs: Long): Pair<Item, Alert?> {
        if (heardMs <= 0) return item to null
        val last = maxOf(item.lastHeardMs, heardMs)
        val silent = nowMs - last
        val limit = item.limitHours * MeshObservers.HOUR
        return when {
            item.downSinceMs == 0L && silent >= limit -> item.copy(lastHeardMs = last, downSinceMs = last).let { it to Alert(it, false, silent) }
            item.downSinceMs > 0 && silent < limit -> item.copy(lastHeardMs = last, downSinceMs = 0, outages = (listOf(item.downSinceMs to last) + item.outages).take(20)).let { it to Alert(it, true, last - item.downSinceMs) }
            else -> item.copy(lastHeardMs = last) to null
        }
    }

    fun decode(s: String?): List<Item> = runCatching {
        val a = JSONArray(s ?: "[]")
        (0 until a.length()).map { a.getJSONObject(it) }.map { o ->
            val out = o.optJSONArray("out") ?: JSONArray()
            Item(o.getString("k"), o.getString("n"), o.optInt("h", 24), o.optLong("last"), o.optLong("down"), (0 until out.length() / 2).map { out.getLong(it * 2) to out.getLong(it * 2 + 1) })
        }
    }.getOrDefault(emptyList())
    fun encode(l: List<Item>): String = JSONArray().also { a -> l.forEach { i -> a.put(JSONObject().put("k", i.keyHex).put("n", i.name).put("h", i.limitHours).put("last", i.lastHeardMs).put("down", i.downSinceMs)
        .put("out", JSONArray().also { o -> i.outages.forEach { (x, y) -> o.put(x); o.put(y) } })) } }.toString()

    /** Checks every watched repeater. Returns the updated list and what to tell the person; a server that can't be reached changes nothing. */
    suspend fun check(items: List<Item>, api: MeshObservers, nowMs: Long = System.currentTimeMillis()): Pair<List<Item>, List<Alert>> {
        val alerts = ArrayList<Alert>()
        val now = items.map { i ->
            val n = api.node(i.keyHex).getOrNull() ?: return@map i
            val (next, a) = step(i, n.lastHeardMs, nowMs); a?.let { alerts += it }; next
        }
        return now to alerts
    }
}
