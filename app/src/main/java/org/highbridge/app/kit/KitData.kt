// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.kit

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

/** A reusable list of things to check, and the record of working through it. */
data class Checklist(val name: String, val items: List<String>)
data class ChecklistRun(val name: String, val startedMs: Long, val items: List<Pair<String, Long?>>, val finishedMs: Long? = null) {
    val done get() = items.count { it.second != null }
    fun toggle(i: Int, now: Long) = copy(items = items.mapIndexed { n, it -> if (n == i) it.first to (if (it.second == null) now else null) else it })
    fun export(): String = "$name\n${Instant.ofEpochMilli(startedMs)}" + (finishedMs?.let { " – ${Instant.ofEpochMilli(it)}" } ?: "") + "\n$done/${items.size}\n" +
        items.joinToString("\n") { (t, at) -> (if (at != null) "[x] " else "[ ] ") + t + (at?.let { "  " + Instant.ofEpochMilli(it).toString().take(19) + "Z" } ?: "") }
}
object Checklists {
    data class Saved(val lists: List<Checklist>, val running: ChecklistRun? = null, val past: List<ChecklistRun> = emptyList())
    fun starters(tr: (String) -> String) = listOf(
        Checklist(tr("Before a trip"), listOf("Radio charged", "Spare battery or power bank packed", "Antenna attached and tight", "Offline map downloaded", "Trip contacts chosen and tested", "Someone at home knows the plan").map(tr)),
        Checklist(tr("Putting up a repeater"), listOf("Permission from the owner", "Antenna attached before power on", "Name, location and radio settings checked", "Admin password changed", "Cable connections sealed", "Test message through the repeater", "Photo and notes saved").map(tr)))
    fun items(text: String) = text.lines().map { it.trim() }.filter { it.isNotEmpty() }.take(100)

    private fun run(r: ChecklistRun) = JSONObject().put("n", r.name).put("s", r.startedMs).put("e", r.finishedMs ?: 0).put("i", JSONArray(r.items.map { JSONObject().put("t", it.first).put("at", it.second ?: 0) }))
    private fun run(o: JSONObject): ChecklistRun { val a = o.getJSONArray("i"); return ChecklistRun(o.getString("n"), o.getLong("s"), (0 until a.length()).map { a.getJSONObject(it).let { x -> x.getString("t") to x.getLong("at").takeIf { t -> t > 0 } } }, o.optLong("e").takeIf { it > 0 }) }
    fun encode(s: Saved): String = JSONObject().put("lists", JSONArray(s.lists.map { JSONObject().put("n", it.name).put("i", JSONArray(it.items)) })).put("past", JSONArray(s.past.take(50).map { run(it) }))
        .apply { s.running?.let { put("run", run(it)) } }.toString()
    fun decode(text: String?): Saved? = runCatching {
        val o = JSONObject(text!!); val l = o.getJSONArray("lists"); val p = o.getJSONArray("past")
        Saved((0 until l.length()).map { l.getJSONObject(it).let { x -> val i = x.getJSONArray("i"); Checklist(x.getString("n"), (0 until i.length()).map { n -> i.getString(n) }) } }, o.optJSONObject("run")?.let { run(it) }, (0 until p.length()).map { run(p.getJSONObject(it)) })
    }.getOrNull()
}

/** Your own notes and tags on nodes, kept on this device. */
data class NodeNote(val name: String, val note: String, val tags: List<String>, val changedMs: Long)
object NodeNotes {
    fun tags(s: String) = s.split(',', ' ', '#').map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct().take(12)
    fun encode(m: Map<String, NodeNote>): String = JSONObject().apply { m.forEach { (k, n) -> put(k, JSONObject().put("n", n.name).put("x", n.note).put("g", JSONArray(n.tags)).put("t", n.changedMs)) } }.toString()
    fun decode(s: String?): Map<String, NodeNote> = runCatching { val o = JSONObject(s!!); o.keys().asSequence().associateWith { k -> val x = o.getJSONObject(k); val g = x.getJSONArray("g")
        NodeNote(x.getString("n"), x.getString("x"), (0 until g.length()).map { g.getString(it) }, x.getLong("t")) } }.getOrDefault(emptyMap())
    fun matches(n: NodeNote, q: String) = q.isBlank() || q.trim().lowercase().let { w -> n.name.lowercase().contains(w) || n.note.lowercase().contains(w) || n.tags.any { it.contains(w.removePrefix("#")) } }
}

/** Where a node's battery is heading, from its voltage over the last week. */
data class BatteryTrend(val status: Status, val volts: Double, val perDay: Double?, val daysLeft: Double?, val sure: Boolean, val readings: Int, val lastMs: Long) {
    enum class Status { LOW, FALLING, QUIET, OK }
    companion object {
        private const val DAY = 86_400_000.0
        /** The voltage at which common single-cell lithium radios shut down, and the one that counts as low (about 20%). */
        const val EMPTY = 3.3; const val LOW = 3.6

        /** [samples] are (time, volts). A trend is trusted with 5 readings over a day that line up; a solar radio's daily swing doesn't. */
        fun of(samples: List<Pair<Long, Double>>, now: Long): BatteryTrend? {
            val all = samples.filter { it.second in 2.0..20.0 }.sortedBy { it.first }
            val last = all.lastOrNull() ?: return null
            val week = all.filter { last.first - it.first <= 7 * DAY }; val span = (last.first - week.first().first) / DAY
            var slope: Double? = null; var fit = 0.0
            if (week.size >= 3 && span >= 0.5) {
                val xs = week.map { (it.first - week.first().first) / DAY }; val ys = week.map { it.second }; val mx = xs.average(); val my = ys.average()
                val den = xs.sumOf { (it - mx) * (it - mx) }; val total = ys.sumOf { (it - my) * (it - my) }
                val k = xs.indices.sumOf { (xs[it] - mx) * (ys[it] - my) } / den; slope = k
                fit = if (total < 1e-12) 1.0 else 1 - xs.indices.sumOf { val e = ys[it] - (my + k * (xs[it] - mx)); e * e } / total
            }
            // Packs of two or more cells have other limits, so only the single-cell range gets a forecast.
            val single = last.second <= 4.6
            val sure = slope != null && week.size >= 5 && span >= 1 && fit >= 0.5
            val left = if (single && slope != null && slope < -0.001) ((last.second - EMPTY) / -slope).coerceAtLeast(0.0) else null
            val status = when { now - last.first >= 3 * DAY -> Status.QUIET; single && last.second <= LOW -> Status.LOW; sure && left != null && left <= 7 -> Status.FALLING; else -> Status.OK }
            return BatteryTrend(status, last.second, slope, left, sure, week.size, last.first)
        }
    }
}

/** What a radio is called and where it says it is, for carrying over to new firmware or another radio. */
data class RadioIdentity(val name: String, val lat: Double?, val lon: Double?, val from: String, val board: String, val savedMs: Long) {
    fun toJson(): String = JSONObject().put("n", name).put("la", lat ?: JSONObject.NULL).put("lo", lon ?: JSONObject.NULL).put("f", from).put("b", board).put("t", savedMs).toString()
    companion object {
        /** 0, 0 is how firmware says "no position". */
        fun of(name: String, lat: Double?, lon: Double?, from: String, board: String, now: Long) =
            if (lat == null || lon == null || lat == 0.0 && lon == 0.0) RadioIdentity(name, null, null, from, board, now) else RadioIdentity(name, lat, lon, from, board, now)
        fun fromJson(s: String?) = runCatching { val o = JSONObject(s!!); RadioIdentity(o.getString("n"), o.optDouble("la").takeIf { !it.isNaN() }, o.optDouble("lo").takeIf { !it.isNaN() }, o.getString("f"), o.getString("b"), o.getLong("t")) }.getOrNull()

        /** Meshtastic's four-byte short name, from the initials of the words or the first letters. */
        fun shortName(name: String): String {
            val w = name.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
            val s = when { w.size >= 2 -> w.take(4).joinToString("") { it.take(1) }.uppercase(); w.isNotEmpty() -> w[0]; else -> name }
            return FieldReport.take(s, 4)
        }
        /** A name [bytes] long at most for the firmware it goes to; MeshCore repeaters also refuse some characters. */
        fun fit(name: String, meshCore: Boolean): String =
            FieldReport.take(if (meshCore) name.map { if (it in "[]\\:,?*") ' ' else it }.joinToString("").split(' ').filter { it.isNotEmpty() }.joinToString(" ") else name.trim(), if (meshCore) 31 else 39).trim()

        /** The same board's name in MeshCore's and in Meshtastic's firmware lists. */
        val BOARDS = listOf("wiotrackerl1" to "seeed_wio_tracker_L1", "wiotrackerl1eink" to "seeed_wio_tracker_L1_eink", "heltec_t114" to "heltec-mesh-node-t114", "heltec_t096" to "heltec-mesh-node-t096",
            "heltec_t1" to "heltec-mesh-node-t1", "lilygo_t-echo" to "t-echo", "rak_4631" to "rak4631", "rak_3401" to "rak3401-1watt", "rak_wismesh_tag" to "rak_wismeshtag", "thinknode_m1" to "thinknode_m1",
            "thinknode_m3" to "thinknode_m3", "thinknode_m6" to "thinknode_m6", "t1000e" to "tracker-t1000-e", "sensecap_solar" to "seeed_solar_node", "xiao_nrf52" to "seeed_xiao_nrf52840_kit",
            "promicro" to "nrf52_promicro_diy_tcxo", "Heltec_v3" to "heltec-v3", "heltec_v4" to "heltec-v4", "heltec_v4_tft" to "heltec-v4-tft", "heltec_v4_r8_tft" to "heltec-v4-r8-tft",
            "Heltec_Wireless_Paper" to "heltec-wireless-paper", "Heltec_Wireless_Tracker" to "heltec-wireless-tracker", "Station_G2" to "station-g2", "M5Stack_Unit_C6L" to "m5stack-unitc6l",
            "ThinkNode_M2" to "thinknode_m2", "ThinkNode_M5" to "thinknode_m5", "ThinkNode_M7" to "thinknode_m7")
        private fun squash(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
        /** (MeshCore name, Meshtastic name) for a board a radio reported, or null when it isn't known to run both. */
        fun board(reported: String): Pair<String, String>? { val q = squash(reported); return if (q.isEmpty()) null else BOARDS.firstOrNull { squash(it.first) == q || squash(it.second) == q } }
    }
}

/** What Read aloud says for a message, or null when it stays quiet. */
object ReadAloud {
    val MODES = listOf("OFF" to "Off", "SAFETY" to "SOS and check-ins", "DIRECT" to "Those and direct messages", "ALL" to "Every message")
    fun text(mode: String?, conv: String, from: String, text: String): String? {
        val said = SafetyText.read(text)
        val on = when (mode) { "SAFETY" -> said != null; "DIRECT" -> said != null || conv.contains(":dm:"); "ALL" -> true; else -> false }
        if (!on || Sarneg.isCoded(text)) return null
        val body = when (said?.kind) {
            SafetyText.Kind.SOS -> "S O S. " + (if (said.lat != null) "Their location is in the message." else "No location.")
            SafetyText.Kind.DRILL -> "SOS practice"; SafetyText.Kind.ALL_CLEAR -> "All clear"; SafetyText.Kind.ARE_YOU_OK -> SafetyText.ARE_YOU_OK
            SafetyText.Kind.CHECK_IN -> said.status.orEmpty()
            null -> text.replace(Regex("https?://\\S+"), "a link").replace(Regex("[\\p{So}\\p{Cntrl}]"), " ").take(300)
        }
        return "$from: $body"
    }
}
