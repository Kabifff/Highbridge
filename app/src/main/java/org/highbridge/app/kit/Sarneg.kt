// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.kit

import org.json.JSONObject
import java.security.SecureRandom
import java.time.LocalDate

/**
 * SARNEG, the Search And Rescue Numerical Encryption Grid: a code word of ten different letters stands for the digits
 * 0 to 9. It hides numbers from a casual listener and is not encryption. The message and sharing formats are the ones
 * the NOTORYX apps use ("[SARNEG] LRs KSAC", "SARNEG1:BLACKHORSE;2026-11-21=CUMBERLAND"), so teams can mix apps.
 */
object Sarneg {
    const val MARKER = "[SARNEG]"
    const val SHARE = "SARNEG1:"
    const val MAX_DAYS = 62
    /** Words printed as examples in public guides, which anyone would try first. */
    private val WELL_KNOWN = setOf("BLACKHORSE", "AFTERSHOCK", "CORNFLAKES", "COMBATHELP", "BACKGROUND", "CUMBERLAND", "DUMBWAITER", "PATHFINDER")

    fun normalize(word: String) = word.filterNot { it.isWhitespace() }.uppercase()
    fun isWellKnown(word: String) = normalize(word) in WELL_KNOWN
    /** What's wrong with a code word, or null when it can be used. */
    fun problem(word: String): String? {
        val w = normalize(word)
        return when {
            w.any { it !in 'A'..'Z' } -> "Use only the letters A to Z."
            w.length != 10 -> "A code word has exactly 10 letters."
            w.toSet().size != 10 -> "Every letter must be different."
            else -> null
        }
    }
    fun random(): String { val r = SecureRandom(); val l = ('A'..'Z').toMutableList(); return buildString { repeat(10) { append(l.removeAt(r.nextInt(l.size))) } } }

    /** Digits become upper-case code letters; every other letter goes in lower case, so the two never mix. */
    fun encode(word: String, plain: String): String = buildString {
        for (c in plain.trim()) append(if (c in '0'..'9') word[c - '0'] else if (c in 'A'..'Z') c.lowercaseChar() else c.lowercase().singleOrNull() ?: c)
    }
    fun decode(word: String, coded: String): String = buildString { for (c in coded) { val i = word.indexOf(c); append(if (i >= 0) '0' + i else c) } }
    fun message(word: String, plain: String) = "$MARKER ${encode(word, plain)}"
    fun isCoded(text: String) = text.trimStart().startsWith(MARKER)
    fun body(text: String): String? = text.trimStart().takeIf { it.startsWith(MARKER) }?.substring(MARKER.length)?.trim()

    /** A team's code words: a default, and words that replace it on given days ("yyyy-mm-dd"). */
    data class Keys(val word: String, val daily: Map<String, String> = emptyMap()) {
        fun wordFor(day: LocalDate): String = daily[day.toString()] ?: word
        fun share(): String = (listOf(SHARE + word) + daily.toSortedMap().map { "${it.key}=${it.value}" }).joinToString(";")
        fun toJson(): String = JSONObject().put("word", word).put("daily", JSONObject(daily)).toString()
    }
    fun fromJson(s: String?): Keys? = runCatching {
        val o = JSONObject(s!!); val d = o.optJSONObject("daily") ?: JSONObject()
        Keys(o.getString("word"), d.keys().asSequence().associateWith { d.getString(it) }).takeIf { k -> problem(k.word) == null && k.daily.values.all { problem(it) == null } }
    }.getOrNull()

    /** Reads a shared code set, or a plain ten-letter word. Fails with a message to show. */
    fun parseShare(text: String): Keys {
        val t = text.trim()
        if (!t.startsWith(SHARE, ignoreCase = true)) { problem(t)?.let { throw IllegalArgumentException(it) }; return Keys(normalize(t)) }
        val parts = t.substring(SHARE.length).split(';')
        val word = normalize(parts.first()); problem(word)?.let { throw IllegalArgumentException(it) }
        val daily = LinkedHashMap<String, String>()
        for (p in parts.drop(1).filter { it.isNotBlank() }) {
            val day = p.substringBefore('=', "").trim(); val w = normalize(p.substringAfter('=', ""))
            require(day.length == 10 && runCatching { LocalDate.parse(day) }.isSuccess && problem(w) == null) { "One of the dated words is damaged. Copy the code words again." }
            daily[day] = w
        }
        require(daily.size <= MAX_DAYS) { "That has too many dated words." }
        return Keys(word, daily)
    }
}
