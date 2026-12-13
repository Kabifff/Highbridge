// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui

/**
 * This device's time zone as a POSIX rule for the radio's clock, like "CST6CDT,M3.2.0,M11.1.0". POSIX writes the
 * offset the other way round (hours to add to reach UTC). Zones without a usable short name get "<+03>" style names.
 */
internal fun posixTz(zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String {
    val rules = zone.rules
    val now = java.time.Instant.now()
    val std = rules.getStandardOffset(now)
    fun off(o: java.time.ZoneOffset): String {
        val s = -o.totalSeconds; val a = kotlin.math.abs(s)
        return (if (s < 0) "-" else "") + (a / 3600) + (if (a % 3600 != 0) ":%02d".format(a % 3600 / 60) else "")
    }
    fun name(dst: Boolean, o: java.time.ZoneOffset): String {
        val a = java.util.TimeZone.getTimeZone(zone).getDisplayName(dst, java.util.TimeZone.SHORT, java.util.Locale.US)
        if (a.matches(Regex("[A-Za-z]{3,6}"))) return a
        val t = o.totalSeconds; val h = kotlin.math.abs(t) / 3600; val mm = kotlin.math.abs(t) % 3600 / 60
        return "<" + (if (t < 0) "-" else "+") + "%02d".format(h) + (if (mm != 0) "%02d".format(mm) else "") + ">"
    }
    val tr = rules.transitionRules
    val start = tr.firstOrNull { it.offsetAfter.totalSeconds > it.offsetBefore.totalSeconds }
    val end = tr.firstOrNull { it.offsetAfter.totalSeconds < it.offsetBefore.totalSeconds }
    if (start == null || end == null) {
        val o = rules.getOffset(now)
        return name(false, o) + off(o)
    }
    fun rule(r: java.time.zone.ZoneOffsetTransitionRule): String {
        val dom = r.dayOfMonthIndicator
        val week = when { dom < 0 -> 5; dom + 6 >= r.month.maxLength() -> 5; else -> (dom - 1) / 7 + 1 }
        val dow = (r.dayOfWeek?.value ?: 7) % 7
        var secs = (if (r.isMidnightEndOfDay) 86_400 else r.localTime.toSecondOfDay()) + when (r.timeDefinition) {
            java.time.zone.ZoneOffsetTransitionRule.TimeDefinition.UTC -> r.offsetBefore.totalSeconds
            java.time.zone.ZoneOffsetTransitionRule.TimeDefinition.STANDARD -> r.offsetBefore.totalSeconds - r.standardOffset.totalSeconds
            else -> 0
        }
        val time = if (secs == 7200) "" else "/" + (secs / 3600) + (if (secs % 3600 != 0) ":%02d".format(secs % 3600 / 60) else "")
        return "M${r.month.value}.$week.$dow$time"
    }
    val dstOff = start.offsetAfter
    val dstPart = name(true, dstOff) + if (dstOff.totalSeconds - std.totalSeconds != 3600) off(dstOff) else ""
    return name(false, std) + off(std) + dstPart + "," + rule(start) + "," + rule(end)
}
