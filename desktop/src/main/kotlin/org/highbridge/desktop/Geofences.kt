// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import org.highbridge.app.pro.GeofenceRules
import org.highbridge.app.pro.GeofenceRules.Kind
import org.json.JSONArray
import org.json.JSONObject

data class DesktopFence(val id: String, val name: String, val nodeKey: String,
    val kind: Kind, val points: List<Pair<Double, Double>>, val radiusM: Double,
    val enabled: Boolean = true, val enter: Boolean = true, val exit: Boolean = true) {
    init {
        require(id.isNotBlank() && name.isNotBlank() && nodeKey.isNotBlank())
        require(points.size <= 100 && points.all { (a,b) -> a in -90.0..90.0 && b in -180.0..180.0 })
        require(when (kind) { Kind.CIRCLE -> points.size == 1; Kind.POLYGON -> points.size >= 3; Kind.TRAIL -> points.size >= 2 })
        require(radiusM.isFinite() && radiusM in 10.0..100_000.0)
        require(enter || exit)
    }
    fun json() = JSONObject().put("id", id).put("name", name).put("node", nodeKey)
        .put("kind", kind.name).put("points", JSONArray(points.map { JSONArray(listOf(it.first,it.second)) }))
        .put("radius", radiusM).put("enabled", enabled).put("enter", enter).put("exit", exit)
    companion object {
        fun load(raw: String): List<DesktopFence> = runCatching {
            val a = JSONArray(raw)
            (0 until minOf(a.length(), 100)).mapNotNull { i -> runCatching {
                val o = a.getJSONObject(i); val p = o.getJSONArray("points")
                require(p.length() <= 100)
                DesktopFence(o.getString("id"), o.getString("name"), o.getString("node"), Kind.valueOf(o.getString("kind")),
                    (0 until p.length()).map { j -> p.getJSONArray(j).let { it.getDouble(0) to it.getDouble(1) } },
                    o.getDouble("radius"), o.optBoolean("enabled", true), o.optBoolean("enter", true), o.optBoolean("exit", true))
            }.getOrNull() }
        }.getOrDefault(emptyList())
        fun save(rules: List<DesktopFence>) = JSONArray(rules.take(100).map { it.json() }).toString()
        fun parsePoints(text: String): List<Pair<Double, Double>> = text.trim().split(';', '\n').filter { it.isNotBlank() }.map {
            val a = it.split(','); require(a.size == 2) { "Use latitude, longitude on each line" }
            a[0].trim().toDouble() to a[1].trim().toDouble()
        }
    }
}

data class FenceAlert(val fence: DesktopFence, val inside: Boolean, val timeMs: Long)

/** First fix establishes a baseline; stale, duplicate and out-of-order fixes cannot trigger alerts.
 * Circle/trail hysteresis suppresses boundary jitter. Polygon crossing requires two consecutive
 * observations on the other side. Nothing is sent from this pure engine. */
class FenceMonitor {
    private data class Seen(val fence: DesktopFence, val inside: Boolean, val time: Long, val candidate: Boolean? = null)
    private val seen = mutableMapOf<String, Seen>()
    @Synchronized fun update(fences: List<DesktopFence>, positions: Map<String, NodePosition>, now: Long): List<FenceAlert> {
        val active = fences.filter { it.enabled }
        seen.keys.retainAll(active.filter { it.nodeKey in positions }.map { it.id }.toSet())
        return active.mapNotNull { fence ->
            val p = positions[fence.nodeKey] ?: return@mapNotNull null
            if (p.lat !in -90.0..90.0 || p.lon !in -180.0..180.0 ||
                (p.lat == 0.0 && p.lon == 0.0) || p.timeMs <= 0 || p.timeMs < now - 300_000 || p.timeMs > now + 60_000) return@mapNotNull null
            val old = seen[fence.id]?.takeIf { it.fence == fence }
            if (old != null && p.timeMs <= old.time) return@mapNotNull null
            val margin = minOf(10.0, fence.radiusM * .1)
            val radius = if (old == null || fence.kind == Kind.POLYGON) fence.radiusM
                else if (old.inside) fence.radiusM + margin else fence.radiusM - margin
            val inside = GeofenceRules.isInside(fence.kind, fence.points, radius, p.lat, p.lon)
            if (old == null || p.timeMs - old.time > 300_000) {
                seen[fence.id] = Seen(fence, inside, p.timeMs)
                return@mapNotNull null
            }
            if (inside == old.inside) {
                seen[fence.id] = Seen(fence, inside, p.timeMs)
                return@mapNotNull null
            }
            if (fence.kind == Kind.POLYGON && old.candidate != inside) {
                seen[fence.id] = old.copy(time = p.timeMs, candidate = inside)
                return@mapNotNull null
            }
            seen[fence.id] = Seen(fence, inside, p.timeMs)
            if ((inside && fence.enter) || (!inside && fence.exit)) FenceAlert(fence, inside, p.timeMs) else null
        }
    }
}
