// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app

import org.highbridge.app.pro.Geo
import org.highbridge.app.pro.field.MapStart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MapStartTest {
    private val glossop = 53.443 to -1.949

    @Test fun opensOnYouThenYourLastViewThenYourNodesThenTheWorld() {
        val saved = MapStart.View(51.5, -0.1, 9.0, 2); val nodes = listOf(53.4 to -2.0, 53.5 to -1.9, 53.45 to -1.95)
        assertEquals(MapStart.View(53.443, -1.949, MapStart.CLOSE, 3), MapStart.pick(glossop, saved, nodes))
        assertEquals(saved, MapStart.pick(null, saved, nodes))
        assertEquals(MapStart.View(53.45, -1.95, 10.0, 1), MapStart.pick(null, null, nodes))
        assertEquals(MapStart.WORLD, MapStart.pick(null, null, emptyList()))
    }

    @Test fun oneFarNodeOrAMissingPositionDoesNotMoveTheMap() {
        assertEquals(53.45 to -1.95, MapStart.middle(listOf(53.4 to -2.0, 53.45 to -1.95, 53.5 to -1.9, 0.0 to 0.0)))
        assertEquals(53.5, MapStart.middle(listOf(53.4 to -2.0, 53.5 to -1.9, 60.0 to 100.0))!!.first, 0.0)
        assertNull(MapStart.middle(listOf(0.0 to 0.0, 200.0 to 5.0)))
    }

    @Test fun lastViewIsKept() {
        assertEquals(MapStart.View(53.443, -1.949, 12.5, 2), MapStart.decode(MapStart.encode(53.443, -1.949, 12.5)))
        for (bad in listOf(null, "", "a|b|c", "91|0|5", "1|2", "1|2|99", "NaN|0|5")) assertNull("$bad", MapStart.decode(bad))
    }

    @Test fun gridSquareFollowsYou() {
        assertEquals("IO93", Geo.maidenhead(glossop.first, glossop.second).take(4))
        assertEquals("IO93ak", Geo.maidenhead(53.43, -1.95)); assertEquals("IO83wl", Geo.maidenhead(53.48, -2.10))
        assertEquals("QF56od", Geo.maidenhead(-33.86, 151.2))
    }
}
