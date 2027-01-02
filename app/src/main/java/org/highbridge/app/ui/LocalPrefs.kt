// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui

import kotlinx.coroutines.launch
import org.highbridge.core.protocol.MeshNode
import org.highbridge.core.protocol.SensorReading

/**
 * Names you give nodes on this device only, keyed "PROTOCOL:id". The node keeps its own name on the mesh;
 * Highbridge shows yours everywhere instead and keeps the node's own name for its page. Shared with the desktop app.
 */
object Nicknames {
    const val MAX = 40

    /** Stored as "key=nickname" lines. */
    fun decode(s: String?): Map<String, String> = s.orEmpty().lineSequence().mapNotNull { line ->
        val k = line.substringBefore('=', ""); val v = line.substringAfter('=', "").trim()
        if (k.isBlank() || v.isBlank()) null else k to v
    }.toMap()

    fun encode(m: Map<String, String>): String = m.entries.sortedBy { it.key }.joinToString("\n") { "${it.key}=${clean(it.value)}" }

    /** One line, no "=" confusion in the key, [MAX] characters at most. Blank removes the nickname. */
    fun clean(s: String): String = s.replace('\n', ' ').replace('\r', ' ').trim().take(MAX)

    fun set(m: Map<String, String>, key: String, nickname: String): Map<String, String> =
        clean(nickname).let { if (it.isBlank()) m - key else m + (key to it) }

    /** The node as the app shows it: your nickname as its long name, if you gave one. */
    fun apply(node: MeshNode, nick: String?): MeshNode = if (nick.isNullOrBlank()) node else node.copy(longName = nick)
}

/** Chats pinned to the top of the chat list, in the order you pinned them. Shared with the desktop app. */
object PinnedChats {
    fun decode(s: String?): List<String> = s.orEmpty().lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.distinct().toList()
    fun encode(l: List<String>): String = l.distinct().joinToString("\n")
    fun toggle(l: List<String>, conv: String): List<String> = if (conv in l) l - conv else l + conv
    /** [convs] with the pinned ones first (in pin order), then the rest in their own order. */
    fun order(convs: List<String>, pinned: List<String>): List<String> =
        pinned.filter { it in convs } + convs.filterNot { it in pinned }
}

/**
 * Deleting and leaving chats from the chat list: a long press on a phone, a right-click on a computer. Shared with the
 * desktop and web apps.
 *
 * - Delete: a channel on your radio comes off it (its key forgotten) and its messages go. Any other chat's messages go.
 * - Leave, keep messages: a channel on your radio comes off it and its messages stay, so its history is still there to
 *   read. Any other chat leaves the list with its messages kept, and comes back when a new message arrives in it.
 * - Delete messages only: a channel stays on your radio and its messages go.
 *
 * Only Meshtastic and MeshCore channels after the first one can be taken off a radio; the primary (Public) channel
 * always stays, so it only offers deleting its messages.
 */
object ChatRemoval {
    enum class Choice { DELETE, LEAVE_KEEP, CLEAR }

    fun isChannel(conv: String) = conv.split(':').getOrNull(1) == "ch"

    private fun slot(conv: String): Int? = if (isChannel(conv)) conv.substringAfterLast(':').toIntOrNull() else null

    /** True when [conv] is a channel that leaving takes off a radio: a Meshtastic or MeshCore one after slot 0, on a connected radio. */
    fun leavesRadio(conv: String, onRadio: Boolean): Boolean =
        onRadio && (slot(conv) ?: 0) > 0 && conv.substringBefore(':') in setOf("MESHTASTIC", "MESHCORE")

    /** What the menu offers for [conv]: [onRadio] when it's a channel on a connected radio, [hasMessages] when any are kept here. */
    fun choices(conv: String, onRadio: Boolean, hasMessages: Boolean): List<Choice> = when {
        leavesRadio(conv, onRadio) -> listOfNotNull(Choice.DELETE, Choice.LEAVE_KEEP, Choice.CLEAR.takeIf { hasMessages })
        isChannel(conv) && onRadio -> listOfNotNull(Choice.CLEAR.takeIf { hasMessages })
        hasMessages -> listOf(Choice.DELETE, Choice.LEAVE_KEEP)
        else -> emptyList()
    }

    fun label(choice: Choice, conv: String, onRadio: Boolean): String {
        val ch = leavesRadio(conv, onRadio)
        return when (choice) {
            Choice.DELETE -> tr(if (ch) "Delete channel" else "Delete chat")
            Choice.LEAVE_KEEP -> tr(if (ch) "Leave channel, keep messages" else "Leave chat, keep messages")
            Choice.CLEAR -> tr("Delete messages only")
        }
    }

    /** The question asked before [choice], or null when it needs none (leaving a chat only takes it off the list). */
    fun confirmTitle(choice: Choice, conv: String, onRadio: Boolean, title: String): String? = when (choice) {
        Choice.DELETE -> tr("Delete %s?").format(title)
        Choice.LEAVE_KEEP -> if (leavesRadio(conv, onRadio)) tr("Leave %s?").format(title) else null
        Choice.CLEAR -> tr("Delete the messages in %s?").format(title)
    }

    fun confirmText(choice: Choice, conv: String, onRadio: Boolean): String = when (choice) {
        Choice.DELETE -> tr(if (leavesRadio(conv, onRadio)) "This takes the channel off your radio, forgets its key and deletes its messages on this device. You can rejoin later with its code."
            else "This deletes the chat and its messages on this device. It can't be undone. The other people keep their copies.")
        Choice.LEAVE_KEEP -> tr("This removes the channel from your radio and forgets its key. Your message history stays. You can rejoin later with its code.")
        Choice.CLEAR -> tr("This deletes the channel's messages on this device. You stay in the channel, and new messages keep arriving.")
    }

    /** The button that carries out [choice] in its dialog. */
    fun confirmButton(choice: Choice): String = tr(if (choice == Choice.LEAVE_KEEP) "Leave" else "Delete")

    /** What to say once [choice] is done. */
    fun doneText(choice: Choice, conv: String, onRadio: Boolean, title: String): String = when (choice) {
        Choice.DELETE -> tr("Deleted %s").format(title)
        Choice.LEAVE_KEEP -> if (leavesRadio(conv, onRadio)) tr("Left %s").format(title)
            else tr("Left %s. Its messages are kept, and it comes back when a new message arrives.").format(title)
        Choice.CLEAR -> tr("Messages deleted")
    }

    // Chats you left with their messages kept: conversation to the time of its newest message when you left.

    fun decode(s: String?): Map<String, Long> = s.orEmpty().lineSequence().mapNotNull { line ->
        val k = line.substringBefore('=', "").trim(); val t = line.substringAfter('=', "").trim().toLongOrNull()
        if (k.isEmpty() || t == null) null else k to t
    }.toMap()

    fun encode(m: Map<String, Long>): String = m.entries.sortedBy { it.key }.joinToString("\n") { "${it.key}=${it.value}" }

    /** [left] with [conv] left now, its newest message being at [lastTimeMs]. */
    fun leave(left: Map<String, Long>, conv: String, lastTimeMs: Long): Map<String, Long> = left + (conv to lastTimeMs)

    /** False while [conv] is left and nothing newer than [lastTimeMs] has come in since. */
    fun shown(left: Map<String, Long>, conv: String, lastTimeMs: Long): Boolean = left[conv]?.let { lastTimeMs > it } ?: true
}

/**
 * Deleting old channel messages after a while, like the MeshCore app's channel retention. Direct messages are
 * never deleted this way, and neither are pinned chats.
 */
object ChannelRetention {
    /** Days to keep channel messages; 0 keeps them forever. */
    val CHOICES = listOf(0, 1, 3, 7, 14, 30, 90, 365)

    fun label(days: Int): String = when (days) {
        0 -> tr("Forever")
        1 -> tr("1 day")
        else -> tr("%d days").format(days)
    }

    /** Messages older than this are deleted, or null to keep everything. */
    fun cutoff(days: Int, nowMs: Long = System.currentTimeMillis()): Long? = if (days <= 0) null else nowMs - days * 86_400_000L

    fun isChannel(conv: String) = conv.split(':').getOrNull(1) == "ch"

    /** True when a message in [conv] at [timeMs] should go. */
    fun expired(conv: String, timeMs: Long, days: Int, pinned: List<String>, nowMs: Long = System.currentTimeMillis()): Boolean {
        val c = cutoff(days, nowMs) ?: return false
        return isChannel(conv) && conv !in pinned && timeMs < c
    }
}

/** Sensor readings, translated: "PM2.5", "Wind speed", "Temperature probe 2". Shared with the desktop app. */
object Readings {
    // Meshtastic design #53, rules 12–13. These are relative gas indexes, not AQI.
    fun gasLimits(name: String): List<Int>? = when (name) {
        "VOC index" -> listOf(100, 250, 400)
        "NOx index" -> listOf(20, 150, 300)
        else -> null
    }

    fun gasBand(r: SensorReading): String? {
        val v = r.value
        if (!v.isFinite() || v <= 0 || v > 500) return null
        val limits = gasLimits(r.name) ?: return null
        return when {
            v <= limits[0] -> "Normal"
            v <= limits[1] -> "Moderate"
            v <= limits[2] -> "High"
            else -> "Very high"
        }
    }

    private val numbered = Regex("^(.*?) (\\d+)$")
    private val channelPart = Regex("^Channel (\\d+) (voltage|current)$")

    fun label(name: String): String {
        channelPart.find(name)?.let { m -> return tr("Channel %d ${m.groupValues[2]}").format(m.groupValues[1].toInt()) }
        val direct = tr(name)
        if (direct != name) return direct
        numbered.find(name)?.let { m -> return tr(m.groupValues[1] + " %d").format(m.groupValues[2].toInt()) }
        return direct
    }

    fun line(r: SensorReading): String = "${label(r.name)}: ${r.valueText()}" + (gasBand(r)?.let { " · " + tr(it) } ?: "")
}

/** The repeater that passed a Meshtastic message on, as a name. Shared with the desktop app. */
object RelayName {
    /**
     * [relay] is a node id ("!a1b2c3d4") or the last byte of one ("c3"); [names] maps Meshtastic node ids to names.
     * A byte names a node when exactly one known node ends in it, and otherwise shows as "…c3".
     */
    fun label(relay: String?, names: Map<String, String>): String? {
        val r = relay?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
        if (r.startsWith("!")) return names[r] ?: names.entries.firstOrNull { it.key.equals(r, true) }?.value ?: r
        val hits = names.filterKeys { it.lowercase().endsWith(r) && it.startsWith("!") }
        return if (hits.size == 1) hits.values.first() else "…$r"
    }
}

/** Groups you sort nodes into on this device ("Family", "Repeaters"…), each a set of "PROTOCOL:id" keys. Shared with the desktop app. */
object ContactGroups {
    const val MAX_NAME = 30

    /** Stored as one "name<TAB>key,key,…" line per group, in the order made. */
    fun decode(s: String?): Map<String, List<String>> = LinkedHashMap<String, List<String>>().also { m ->
        s.orEmpty().lineSequence().forEach { line ->
            val name = clean(line.substringBefore('\t'))
            if (name.isNotEmpty() && name !in m) m[name] = line.substringAfter('\t', "").split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        }
    }

    fun encode(m: Map<String, List<String>>): String = m.entries.joinToString("\n") { (k, v) -> clean(k) + "\t" + v.distinct().joinToString(",") }

    fun clean(name: String): String = name.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim().take(MAX_NAME)

    /** Adds an empty group (or leaves an existing one alone). */
    fun create(m: Map<String, List<String>>, name: String): Map<String, List<String>> =
        clean(name).let { n -> if (n.isEmpty() || m.keys.any { it.equals(n, true) }) m else m + (n to emptyList()) }

    fun remove(m: Map<String, List<String>>, name: String): Map<String, List<String>> = m - name

    fun rename(m: Map<String, List<String>>, from: String, to: String): Map<String, List<String>> {
        val n = clean(to)
        if (n.isEmpty() || from !in m || (n != from && m.keys.any { it.equals(n, true) && it != from })) return m
        return LinkedHashMap<String, List<String>>().also { out -> m.forEach { (k, v) -> out[if (k == from) n else k] = v } }
    }

    /** Puts [key] in the group, or takes it out if it's already there. */
    fun toggle(m: Map<String, List<String>>, name: String, key: String): Map<String, List<String>> {
        val cur = m[name] ?: return m
        return LinkedHashMap(m).also { it[name] = if (key in cur) cur - key else cur + key }
    }

    fun groupsOf(m: Map<String, List<String>>, key: String): List<String> = m.filterValues { key in it }.keys.toList()
}

/** Who has been heard on a channel, from its stored messages, newest first. Shared with the desktop app. */
object ChannelMembers {
    data class Msg(val fromId: String, val fromName: String, val timeMs: Long, val outgoing: Boolean)
    data class Member(val fromId: String, val name: String, val lastMs: Long, val messages: Int)

    /** One entry per sender (by id, or by name where there's no id), leaving out your own messages and anything before [sinceMs]. */
    fun of(messages: List<Msg>, sinceMs: Long = 0): List<Member> =
        messages.filter { !it.outgoing && it.timeMs >= sinceMs && (it.fromId.isNotBlank() || it.fromName.isNotBlank()) }
            .groupBy { it.fromId.ifBlank { "name:" + it.fromName } }
            .map { (id, l) -> val last = l.maxBy { it.timeMs }; Member(id, last.fromName.substringBefore(" · ").ifBlank { id }, last.timeMs, l.size) }
            .sortedByDescending { it.lastMs }

    /** Choices for how far back to look, in days (0 = every message kept). */
    val WINDOWS = listOf(1, 7, 30, 0)
    fun windowLabel(days: Int): String = when (days) { 0 -> tr("All messages"); 1 -> tr("Last day"); else -> tr("Last %d days").format(days) }
}

/** The node list as a JSON file, for a backup or another program. Shared with the desktop app. */
object NodeExport {
    data class Row(val protocol: String, val id: String, val shortName: String, val longName: String, val lastHeardMs: Long,
                   val hops: Int? = null, val snr: Float? = null, val rssi: Int? = null, val batteryPct: Int? = null, val voltage: Float? = null,
                   val lat: Double? = null, val lon: Double? = null, val altitudeM: Int? = null, val favorite: Boolean = false,
                   val nickname: String? = null, val groups: List<String> = emptyList())

    fun json(rows: List<Row>, appVersion: String): String {
        val a = org.json.JSONArray()
        rows.forEach { r ->
            val o = org.json.JSONObject().put("protocol", r.protocol).put("id", r.id).put("short_name", r.shortName).put("long_name", r.longName)
                .put("last_heard", java.time.Instant.ofEpochMilli(r.lastHeardMs).toString()).put("favorite", r.favorite)
            r.hops?.let { o.put("hops", it) }; r.snr?.let { o.put("snr_db", it.toDouble()) }; r.rssi?.let { o.put("rssi_dbm", it) }
            r.batteryPct?.let { o.put("battery_percent", it) }; r.voltage?.let { o.put("voltage", it.toDouble()) }
            if (r.lat != null && r.lon != null) { o.put("latitude", r.lat).put("longitude", r.lon); r.altitudeM?.let { o.put("altitude_m", it) } }
            r.nickname?.let { o.put("your_name", it) }
            if (r.groups.isNotEmpty()) o.put("groups", org.json.JSONArray(r.groups))
            a.put(o)
        }
        return org.json.JSONObject().put("format", "highbridge-nodes").put("v", 1).put("app", "Highbridge $appVersion")
            .put("exported", java.time.Instant.now().toString()).put("nodes", a).toString(2)
    }
}

/** Ping sizes to choose from, in bytes of filler text: a bigger ping tests whether longer messages get through. */
object PingSizes {
    val CHOICES = listOf(0, 16, 32, 64, 100, 150)
    fun label(n: Int): String = if (n == 0) tr("Smallest") else tr("%d bytes").format(n)
    /** "ping" plus filler to make [extra] more bytes, capped at [maxBytes]. */
    fun text(extra: Int, maxBytes: Int, base: String = "ping"): String {
        if (extra <= 0) return base
        val room = (maxBytes - base.length - 1).coerceAtLeast(0)
        val n = extra.coerceAtMost(room)
        val filler = "0123456789abcdefghijklmnopqrstuvwxyz"
        return base + " " + buildString { repeat(n) { append(filler[it % filler.length]) } }.trimEnd()
    }
}

/** A ping to one node: a short direct message, timed until its delivery receipt comes back. Shared with the desktop app. */
object NodePing {
    /** Milliseconds until the node confirmed it; fails when it says no or nothing comes back within [timeoutMs]. */
    suspend fun ping(radio: org.highbridge.core.protocol.MeshRadio, nodeId: String, extra: Int, timeoutMs: Long = 90_000): Result<Long> = runCatching {
        kotlinx.coroutines.coroutineScope {
            val acks = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
            val listen = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                radio.events.collect { e -> if (e is org.highbridge.core.protocol.RadioEvent.Ack) acks[e.packetId] = e.delivered }
            }
            try {
                val t0 = System.currentTimeMillis()
                val id = radio.sendText(0, PingSizes.text(extra, radio.maxPayloadBytes), nodeId).getOrThrow()
                val ok = kotlinx.coroutines.withTimeoutOrNull(timeoutMs) { while (!acks.containsKey(id)) kotlinx.coroutines.delay(100); acks[id] }
                    ?: error(tr("No answer"))
                check(ok) { tr("Not delivered") }
                System.currentTimeMillis() - t0
            } finally { listen.cancel() }
        }
    }

    fun resultText(r: Result<Long>): String = r.fold({ tr("Answered in %.1f s").format(it / 1000.0) }, { it.message ?: tr("No answer") })
}

/** Settings search: a card shows when every word of the query appears in its title or keywords, ignoring case and accents. */
object SettingsSearch {
    fun norm(s: String): String =
        java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase()

    fun matches(query: String, vararg texts: String): Boolean {
        val words = norm(query).split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty()) return true
        val hay = norm(texts.joinToString(" "))
        return words.all { it in hay }
    }
}
