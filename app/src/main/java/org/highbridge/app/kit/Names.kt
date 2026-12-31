// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.kit

import kotlin.math.abs
import kotlin.random.Random

/** Spots names made to look like a favorite's: other alphabets' look-alike letters, 0 for o, or one letter changed. A hint to check, never proof. */
object NameLookalike {
    private val ALPHABETS = mapOf('а' to 'a', 'е' to 'e', 'о' to 'o', 'р' to 'p', 'с' to 'c', 'у' to 'y', 'х' to 'x', 'і' to 'i', 'в' to 'b', 'м' to 'm', 'н' to 'h', 'т' to 't', 'к' to 'k',
        'ј' to 'j', 'ѕ' to 's', 'ԁ' to 'd', 'ɡ' to 'g', 'һ' to 'h', 'κ' to 'k', 'ο' to 'o', 'ν' to 'v', 'α' to 'a', 'ρ' to 'p', 'τ' to 't', 'ι' to 'i')
    private val SHAPES = mapOf('0' to 'o', '1' to 'l', 'i' to 'l', '|' to 'l', '3' to 'e', '4' to 'a', '5' to 's', '7' to 't', '8' to 'b', '\$' to 's', '@' to 'a')

    fun fold(name: String): String = buildString {
        for (raw in name.lowercase()) { val a = ALPHABETS[raw] ?: raw; val c = SHAPES[a] ?: a; if (c.isLetterOrDigit()) append(c) }
    }.replace("rn", "m").replace("vv", "w")

    fun looksLike(name: String, trusted: String): Boolean {
        val a = fold(name); val b = fold(trusted)
        if (a.isEmpty() || b.isEmpty()) return false
        if (numberedUnits(name, trusted)) return false
        return a == b || minOf(a.length, b.length) >= 5 && oneEdit(a, b)
    }
    /** "Relay 1" and "Relay 2" are units of one group, not a copy. */
    private fun numberedUnits(a: String, b: String): Boolean {
        fun split(s: String) = s.lowercase().filter { it.isLetterOrDigit() }.let { val base = it.trimEnd { c -> c.isDigit() }; base to it.removePrefix(base) }
        val (x, m) = split(a); val (y, n) = split(b)
        return x == y && x.isNotEmpty() && m != n
    }
    private fun oneEdit(a: String, b: String): Boolean {
        if (abs(a.length - b.length) > 1) return false
        var i = 0; var j = 0; var edits = 0
        while (i < a.length && j < b.length) {
            if (a[i] == b[j]) { i++; j++; continue }
            if (++edits > 1) return false
            if (a.length >= b.length) i++
            if (b.length >= a.length) j++
        }
        return edits + (a.length - i) + (b.length - j) <= 1
    }

    data class Named(val key: String, val name: String, val favorite: Boolean, val network: String)
    /** Every node whose name copies a favorite's on the same network, with that favorite. */
    fun find(nodes: Collection<Named>): List<Pair<Named, Named>> {
        val trusted = nodes.filter { it.favorite && it.name.isNotBlank() }
        return nodes.filter { !it.favorite }.mapNotNull { n -> trusted.firstOrNull { it.network == n.network && it.key != n.key && looksLike(n.name, it.name) }?.let { n to it } }
    }
}

/** Which path IDs (the first 1 to 3 bytes of a key) MeshCore repeaters share, and which are free for a new one. */
class PrefixCensus(repeaters: Map<String, String>, val bytes: Int) {
    /** ID to the repeaters using it, as key to name. */
    val byId: Map<String, List<Pair<String, String>>> = repeaters.entries.filter { it.key.length >= bytes * 2 }.map { it.key.uppercase() to it.value }.groupBy { it.first.take(bytes * 2) }
    val clashes = byId.entries.filter { it.value.size > 1 }.sortedWith(compareBy({ -it.value.size }, { it.key }))
    fun lookup(q: String): List<Pair<String, String>> {
        val h = q.uppercase().filter { it in '0'..'9' || it in 'A'..'F' }
        return if (h.isEmpty()) emptyList() else byId.values.flatten().filter { it.first.startsWith(h) }
    }
    /** Up to [count] IDs no known repeater uses. MeshCore reserves 00 and FF as a first byte. */
    fun free(count: Int, random: Random = Random.Default): List<String> {
        val out = LinkedHashSet<String>(); var tries = 0
        if (bytes == 1) return (1..254).map { "%02X".format(it) }.filter { it !in byId }.shuffled(random).take(count)
        while (out.size < count && tries++ < count * 50) { val id = "%0${bytes * 2}X".format(random.nextInt(1 shl (8 * bytes))); if (id !in byId && !id.startsWith("00") && !id.startsWith("FF")) out += id }
        return out.toList()
    }
}
