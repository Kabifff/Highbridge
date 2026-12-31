// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.kit

/** Standard field reports as short messages. The words on air stay in English, so whoever receives one reads the same form. */
object FieldReport {
    data class Field(val code: String, val label: String, val hint: String)
    enum class Kind(val tag: String, val title: String, val place: String, val time: String?, val fields: List<Field>) {
        SALUTE("SALUTE", "SALUTE", "L", "T", listOf(Field("S", "Size", "How many"), Field("A", "Activity", "What they are doing"), Field("L", "Location", "Where"),
            Field("U", "Unit", "Who, markings, clothing"), Field("T", "Time", "When seen"), Field("E", "Equipment", "What they have"))),
        NINE_LINE("9LINE", "9-Line", "1", null, listOf(Field("1", "Line 1: Location", "Pickup site location"), Field("2", "Line 2: Radio", "Frequency and call sign"),
            Field("3", "Line 3: Patients by precedence", "e.g. 1 urgent"), Field("4", "Line 4: Special equipment", "e.g. none, hoist"), Field("5", "Line 5: Patients by type", "e.g. 1 litter, 2 walking"),
            Field("6", "Line 6: Site security", "e.g. no danger"), Field("7", "Line 7: Site marking", "e.g. smoke, panels"), Field("8", "Line 8: Patient status", "e.g. civilian"),
            Field("9", "Line 9: Terrain and obstacles", "e.g. flat, wires"))),
        HAZARD("HAZARD", "Hazard", "L", "T", listOf(Field("H", "Hazard", "e.g. fire, flood, road blocked"), Field("L", "Location", "Where"), Field("T", "Time", "When seen"), Field("N", "Notes", "What others should know"))),
    }

    private fun size(s: String) = s.toByteArray().size
    /** The longest start of [text] within [bytes] of UTF-8, never cutting a character. */
    fun take(text: String, bytes: Int): String {
        var used = 0; val out = StringBuilder(); var i = 0
        while (i < text.length) {
            val n = Character.charCount(text.codePointAt(i)); val c = text.substring(i, i + n)
            used += size(c); if (used > bytes) break
            out.append(c); i += n
        }
        return out.toString()
    }

    /** The filled-in fields as messages of at most [maxBytes] each, numbered when there is more than one. */
    fun encode(kind: Kind, values: Map<String, String>, maxBytes: Int): List<String> {
        val limit = maxBytes - 8 // room for " (10/10)"
        val parts = mutableListOf<String>(); var cur = kind.tag
        for (f in kind.fields) {
            var piece = values[f.code]?.trim()?.replace(Regex("\\s+"), " ")?.takeIf { it.isNotEmpty() }?.let { "${f.code}:$it" } ?: continue
            while (piece.isNotEmpty()) {
                if (size(cur) + 1 + size(piece) <= limit) { cur = "$cur $piece"; break }
                if (cur != kind.tag && size(kind.tag) + 1 + size(piece) <= limit) { parts += cur; cur = kind.tag; continue }
                val head = take(piece, limit - size(cur) - 1)
                if (head.isEmpty()) { check(cur != kind.tag) { "The message limit is too small for this report." }; parts += cur; cur = kind.tag; continue }
                parts += "$cur $head"; cur = kind.tag; piece = piece.substring(head.length)
            }
        }
        if (cur != kind.tag) parts += cur
        return if (parts.size < 2) parts else parts.mapIndexed { i, p -> "$p (${i + 1}/${parts.size})" }
    }
}
