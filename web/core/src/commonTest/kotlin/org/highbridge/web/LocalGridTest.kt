// SPDX-License-Identifier: GPL-3.0-or-later
package org.highbridge.web

import kotlin.test.*

class LocalGridTest {
    @Test fun datelineAndMissingHops() {
        val points = localGrid(mapOf("a" to (0.0 to 179.99), "b" to (0.01 to -179.99),
            "no fix" to (0.0 to 0.0), "invalid" to (Double.NaN to 1.0)))
        assertEquals(2, points.size)
        assertTrue(points.getValue("b").east in 2200.0..2250.0)
        assertTrue(points.getValue("b").north > points.getValue("a").north)
        assertTrue(visibleLegs(listOf("a","unknown","b"), points).isEmpty())
        assertEquals(listOf("b" to "a"), visibleLegs(listOf("b","a"), points))
    }
    @Test fun coincidentNodesAndEmptyMap() {
        assertTrue(localGrid(emptyMap()).isEmpty())
        val both = localGrid(mapOf("a" to (45.0 to 0.0), "b" to (45.0 to 0.0)))
        assertEquals(GridPoint(0.0, 0.0), both["a"])
        assertEquals(both["a"], both["b"])
    }
}
