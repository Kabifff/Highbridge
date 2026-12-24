// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.pro

/**
 * Word suggestions for the message box: finishes the word you're typing and guesses the next one.
 * It learns only from chats stored on this phone (any language) and never sends anything anywhere.
 * A few common mesh and radio phrases get it started before it has learned anything.
 */
class WordPredictor {
    private val uni = HashMap<String, Double>()
    private val bi = HashMap<String, HashMap<String, Double>>()
    /** The way you last wrote each word (keeps "QSL", "MeshCore", names). */
    private val shown = HashMap<String, String>()

    /** Forgets everything learned, back to the starting phrases. */
    @Synchronized fun reset() {
        uni.clear(); bi.clear(); shown.clear()
        SEED.forEach { learn(it, 0.3) }
    }

    @Synchronized fun learn(text: String, weight: Double = 1.0) {
        var prev = START
        for (w in words(text)) {
            val k = w.lowercase()
            if (k.length > 30 || k.all { it.isDigit() } && k.length > 4) { prev = START; continue }
            uni[k] = (uni[k] ?: 0.0) + weight
            bi.getOrPut(prev) { HashMap() }.let { it[k] = (it[k] ?: 0.0) + weight }
            shown[k] = w
            prev = k
        }
    }

    /**
     * Up to [n] suggestions for [draft]. If the draft ends mid-word, these finish it; after a space, they're
     * likely next words. A word starting with @ is matched against [names] (people and nodes you've heard).
     */
    @Synchronized fun suggest(draft: String, names: Collection<String> = emptyList(), n: Int = 3): List<String> {
        val endsWord = draft.isNotEmpty() && !draft.last().isWhitespace()
        val tokens = words(draft)
        val partial = if (endsWord) tokens.lastOrNull().orEmpty() else ""
        val prev = (if (endsWord) tokens.dropLast(1) else tokens).lastOrNull()?.lowercase() ?: START
        if (partial.startsWith("@")) {
            val q = partial.drop(1).lowercase()
            return names.distinct().filter { it.lowercase().startsWith(q) && !it.equals(q, true) }.sortedBy { it.length }.take(n).map { "@$it" }
        }
        val follows = bi[prev].orEmpty()
        return if (partial.isEmpty()) {
            follows.entries.sortedByDescending { it.value }.map { it.key }.take(n).map { shown[it] ?: it }
        } else {
            val p = partial.lowercase()
            uni.keys.asSequence().filter { it.startsWith(p) && it != p }
                .sortedByDescending { (follows[it] ?: 0.0) * 5 + (uni[it] ?: 0.0) }
                .take(n).map { shown[it] ?: it }.toList()
        }
    }

    /** The draft with [word] chosen: finishes the word being typed, or adds the next word, then a space. */
    fun apply(draft: String, word: String): String {
        val endsWord = draft.isNotEmpty() && !draft.last().isWhitespace()
        val base = if (endsWord) draft.substring(0, lastWordStart(draft)) else draft
        val glue = if (base.isEmpty() || base.last().isWhitespace()) "" else " "
        return base + glue + word + " "
    }

    companion object {
        private const val START = "\u0002"
        private val WORD = Regex("[\\p{L}\\p{N}@#'’_\\-]+")
        fun words(text: String): List<String> = WORD.findAll(text).map { it.value.trim('\'', '’', '-') }.filter { it.isNotEmpty() }.toList()
        private fun lastWordStart(s: String): Int {
            var i = s.length
            while (i > 0 && !s[i - 1].isWhitespace()) i--
            return i
        }

        /** Phrases common on the mesh and on the air, learned lightly so your own words soon take over. */
        val SEED = listOf(
            "Good morning", "Good evening", "Good night", "Hello from Saint Paul", "Hello everyone", "Anyone on tonight?",
            "Copy that", "Copy, thanks", "Roger that", "Loud and clear", "Thanks for the signal report", "How do you copy?",
            "Testing, testing", "Radio check", "Signal report please", "Checking in", "On my way", "I'm OK", "All good here",
            "Need help", "Power is out here", "Power is back on", "Thanks!", "73", "QSL", "See you on the mesh",
            "What's your location?", "Where are you?", "I'm home", "Running late", "Be there soon",
        )
        fun seeded(): WordPredictor = WordPredictor().apply { reset() }
    }
}
