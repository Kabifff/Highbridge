// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.core.protocol

/**
 * The names channel chats were last given by their radios, keyed by chat id ("MESHCORE:ch:3").
 *
 * A radio's channel list is only known while it's connected and after it has been read, so without these a radio
 * that's away, still connecting, or slow to list its channels would leave its chats showing "Channel 3".
 * The live name always wins; a remembered one fills in until the radio says otherwise.
 */
object ChannelTitles {
    /** What [known] becomes with the names the radios report now, or null when nothing changed. */
    fun learn(known: Map<String, String>, live: Map<String, String>): Map<String, String>? {
        val useful = live.filter { (key, name) -> name.isNotBlank() && !isPlaceholder(key, name) }
        val next = known + useful
        return if (next == known) null else next
    }

    /** The chat's name: what its radio lists now, else the one remembered. */
    fun title(key: String, live: Map<String, String>, known: Map<String, String>): String? =
        live[key]?.takeIf { it.isNotBlank() } ?: known[key]

    /** "Channel 3" in slot 3 is only what an unnamed slot is called, not a name worth keeping. */
    fun isPlaceholder(key: String, name: String): Boolean = name == "Channel ${key.substringAfterLast(':')}"

    /** One "key<TAB>name" line per chat, with backslashes, tabs and line breaks escaped. */
    fun encode(titles: Map<String, String>): String =
        titles.entries.joinToString("\n") { (k, v) -> esc(k) + "\t" + esc(v) }

    fun decode(text: String?): Map<String, String> {
        if (text.isNullOrEmpty()) return emptyMap()
        return text.split('\n').mapNotNull { line ->
            val tab = line.indexOf('\t')
            if (tab <= 0) null else unesc(line.substring(0, tab)) to unesc(line.substring(tab + 1))
        }.toMap()
    }

    private fun esc(s: String) = s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n")

    private fun unesc(s: String): String {
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                out.append(when (s[i + 1]) { 't' -> '\t'; 'n' -> '\n'; else -> s[i + 1] })
                i += 2
            } else { out.append(c); i++ }
        }
        return out.toString()
    }
}
