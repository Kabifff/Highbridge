// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

/** Reserve group chat slots permanently per name/key identity. Never store the key itself.
 * Distinct groups must not share a saved conversation merely because they joined in a different order. */
object RnsGroupSlots {
    fun fingerprint(name: String, key: ByteArray): String = java.util.Base64.getUrlEncoder().withoutPadding()
        .encodeToString(java.security.MessageDigest.getInstance("SHA-256").apply {
            update(name.toByteArray(Charsets.UTF_8)); update(0.toByte()); update(key)
        }.digest())
    fun choose(fingerprint: String, known: Map<String, Long>, active: Set<Int>): Int {
        val previous = known[fingerprint]
        if (previous != null) {
            require(previous in 1L..Int.MAX_VALUE.toLong() && known.count { it.value == previous } == 1) { "Conflicting saved group identities; restore a valid backup" }
            return previous.toInt()
        }
        val reserved = known.values.toHashSet()
        return (1..Int.MAX_VALUE).first { it.toLong() !in reserved && it !in active }
    }
}
