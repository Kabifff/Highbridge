// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.web

import org.highbridge.web.compat.Civil
import org.highbridge.web.compat.PosixTz
import kotlin.test.Test
import kotlin.test.assertEquals

/** Dates, java.time.Instant and the radio's POSIX time zone, matching what the Android app makes from java.time. */
class TimeTest {
    private fun utc(y: Int, m: Int, d: Int, h: Int, min: Int = 0) = Civil.epochDay(y, m, d) * 86_400_000L + h * 3_600_000L + min * 60_000L

    /** A zone that's on daylight time from [on] until [off] (UTC), wrapping round the new year in the south. */
    private fun zone(std: Int, dst: Int, stdName: String, dstName: String, on: Long, off: Long): Pair<(Long) -> Int, (Long) -> String?> {
        fun isDst(t: Long) = if (on < off) t in on until off else t >= on || t < off
        return { t: Long -> if (isDst(t)) dst else std } to { t: Long -> if (isDst(t)) dstName else stdName }
    }

    private val now = utc(2026, 12, 13, 20)

    @Test fun civilDates() {
        assertEquals(0L, Civil.epochDay(1970, 1, 1))
        assertEquals(Civil.Date(2026, 12, 13), Civil.fromEpochDay(Civil.epochDay(2026, 12, 13)))
        assertEquals(Civil.Date(2024, 2, 29), Civil.fromEpochDay(Civil.epochDay(2024, 2, 29)))
        assertEquals(Civil.Date(1969, 12, 31), Civil.fromEpochDay(-1))
        assertEquals(0, Civil.dayOfWeek(Civil.epochDay(2026, 12, 13)))   // a Sunday
        assertEquals(4, Civil.dayOfWeek(0))                              // 1 January 1970 was a Thursday
        assertEquals(29, Civil.daysInMonth(2024, 2)); assertEquals(28, Civil.daysInMonth(2026, 2))
    }

    @Test fun instantPrintsLikeTheJdk() {
        assertEquals("1970-01-01T00:00:00Z", java.time.Instant.ofEpochMilli(0).toString())
        assertEquals("2026-12-13T20:15:30Z", java.time.Instant.ofEpochSecond(utc(2026, 12, 13, 20, 15) / 1000 + 30).toString())
        assertEquals("2026-12-13T20:15:30.120Z", java.time.Instant.ofEpochMilli(utc(2026, 12, 13, 20, 15) + 30_120).toString())
        assertEquals("1969-12-31T23:59:59Z", java.time.Instant.ofEpochSecond(-1).toString())
    }

    @Test fun usCentral() {
        val (o, n) = zone(-6 * 3600, -5 * 3600, "CST", "CDT", utc(2026, 3, 8, 8), utc(2026, 11, 1, 7))
        assertEquals("CST6CDT,M3.2.0,M11.1.0", PosixTz.build(now, o, n))
    }

    @Test fun london() {
        val (o, n) = zone(0, 3600, "GMT", "BST", utc(2026, 3, 29, 1), utc(2026, 10, 25, 1))
        assertEquals("GMT0BST,M3.5.0/1,M10.5.0", PosixTz.build(now, o, n))
    }

    @Test fun oslo() {
        val (o, n) = zone(3600, 7200, "CET", "CEST", utc(2026, 3, 29, 1), utc(2026, 10, 25, 1))
        assertEquals("CET-1CEST,M3.5.0,M10.5.0/3", PosixTz.build(now, o, n))
    }

    @Test fun sydney() {
        // Daylight time ends at 3:00 on 5 April and starts at 2:00 on 4 October 2026, local time.
        val (o, n) = zone(10 * 3600, 11 * 3600, "AEST", "AEDT", utc(2026, 10, 3, 16), utc(2026, 4, 4, 16))
        assertEquals("AEST-10AEDT,M10.1.0,M4.1.0/3", PosixTz.build(now, o, n))
    }

    @Test fun fixedZones() {
        assertEquals("IST-5:30", PosixTz.build(now, { 19_800 }, { "IST" }))
        assertEquals("JST-9", PosixTz.build(now, { 9 * 3600 }, { "JST" }))
        assertEquals("<-03>3", PosixTz.build(now, { -3 * 3600 }, { "GMT-3" }))
        assertEquals("<+0545>-5:45", PosixTz.build(now, { 20_700 }, { null }))
    }
}
