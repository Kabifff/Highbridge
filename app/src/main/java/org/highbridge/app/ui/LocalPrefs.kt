// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui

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
    private val numbered = Regex("^(.*?) (\\d+)$")
    private val channelPart = Regex("^Channel (\\d+) (voltage|current)$")

    fun label(name: String): String {
        channelPart.find(name)?.let { m -> return tr("Channel %d ${m.groupValues[2]}").format(m.groupValues[1].toInt()) }
        val direct = tr(name)
        if (direct != name) return direct
        numbered.find(name)?.let { m -> return tr(m.groupValues[1] + " %d").format(m.groupValues[2].toInt()) }
        return direct
    }

    fun line(r: SensorReading): String = "${label(r.name)}: ${r.valueText()}"
}
