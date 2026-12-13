// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.web.compat

/**
 * This device's time zone as a POSIX rule for a Meshtastic radio's clock, like "CST6CDT,M3.2.0,M11.1.0": the same
 * text the Android and desktop apps make from java.time, worked out here from what browsers and iPhones can tell,
 * the zone's offset from UTC at any moment ([offsetAt], seconds east of UTC) and its short name ([abbrevAt]).
 * It looks for this year's offset changes hour by hour, then to the minute. POSIX writes offsets the other way round
 * (hours to add to reach UTC). Zones without a usable short name get "<+03>" style names.
 */
object PosixTz {
    private const val HOUR = 3_600_000L
    private const val MINUTE = 60_000L
    private const val DAY = 86_400_000L

    fun build(nowMs: Long, offsetAt: (Long) -> Int, abbrevAt: (Long) -> String?): String {
        val year = Civil.fromEpochDay(nowMs.floorDiv(DAY)).year
        val from = Civil.epochDay(year, 1, 1) * DAY
        val to = Civil.epochDay(year + 1, 1, 1) * DAY
        val changes = ArrayList<Long>()
        var t = from
        var before = offsetAt(t)
        while (t < to) {
            val next = t + HOUR
            val after = offsetAt(next)
            if (after != before) {
                var lo = t; var hi = next
                while (hi - lo > MINUTE) {
                    val mid = lo + (hi - lo) / (2 * MINUTE) * MINUTE
                    if (offsetAt(mid) == before) lo = mid else hi = mid
                }
                changes += hi
                before = after
            }
            t = next
        }
        val start = changes.firstOrNull { offsetAt(it) > offsetAt(it - 1) }
        val end = changes.firstOrNull { offsetAt(it) < offsetAt(it - 1) }
        if (start == null || end == null) {
            val o = offsetAt(nowMs)
            return name(abbrevAt(nowMs), o) + off(o)
        }
        val std = offsetAt(start - 1)
        val dst = offsetAt(start)
        return name(abbrevAt(start - 1), std) + off(std) + name(abbrevAt(start), dst) + (if (dst - std != 3600) off(dst) else "") +
            "," + rule(start, offsetAt(start - 1)) + "," + rule(end, offsetAt(end - 1))
    }

    private fun two(n: Int) = n.toString().padStart(2, '0')

    private fun off(east: Int): String {
        val s = -east; val a = kotlin.math.abs(s)
        return (if (s < 0) "-" else "") + (a / 3600) + (if (a % 3600 != 0) ":" + two(a % 3600 / 60) else "")
    }

    private fun name(abbrev: String?, east: Int): String {
        if (abbrev != null && abbrev.matches(Regex("[A-Za-z]{3,6}"))) return abbrev
        val h = kotlin.math.abs(east) / 3600; val m = kotlin.math.abs(east) % 3600 / 60
        return "<" + (if (east < 0) "-" else "+") + two(h) + (if (m != 0) two(m) else "") + ">"
    }

    /** "M3.2.0" (second Sunday of March), with "/1" when the change isn't at 2:00 local time. */
    private fun rule(at: Long, offsetBefore: Int): String {
        val local = at + offsetBefore * 1000L
        val day = local.floorDiv(DAY)
        val date = Civil.fromEpochDay(day)
        val week = if (date.day + 7 > Civil.daysInMonth(date.year, date.month)) 5 else (date.day - 1) / 7 + 1
        val secs = ((local - day * DAY) / 1000).toInt()
        val time = if (secs == 7200) "" else "/" + (secs / 3600) + (if (secs % 3600 != 0) ":" + two(secs % 3600 / 60) else "")
        return "M${date.month}.$week.${Civil.dayOfWeek(day)}$time"
    }
}
