// SPDX-License-Identifier: GPL-3.0-or-later
package org.highbridge.desktop
import kotlin.test.*

class RnsGroupSlotsTest {
    @Test fun slotsNeverFollowJoinOrder() {
        val first = RnsGroupSlots.fingerprint("A", ByteArray(64) { 1 })
        val second = RnsGroupSlots.fingerprint("A", ByteArray(64) { 2 })
        assertNotEquals(first, second)
        val stored = mapOf(first to 1L, second to 2L)
        assertEquals(2,RnsGroupSlots.choose(second, stored, emptySet()))
        assertEquals(1,RnsGroupSlots.choose(first, stored, setOf(2)))
        assertEquals(3,RnsGroupSlots.choose("new", stored, emptySet()))
    }
}
