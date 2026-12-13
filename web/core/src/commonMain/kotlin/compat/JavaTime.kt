// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package java.time

import org.highbridge.web.compat.Civil
import org.highbridge.web.compat.Clock
import org.highbridge.web.compat.LocalZone

// The parts of java.time the shared code uses: moments, and dates and times in this device's own time zone, printed
// as the JDK prints them.

private fun two(n: Int) = n.toString().padStart(2, '0')

/** A moment in time. Prints in ISO-8601 UTC, "2026-12-13T20:15:30Z", with ".123" when it has milliseconds. */
class Instant private constructor(private val ms: Long) : Comparable<Instant> {
    fun toEpochMilli(): Long = ms
    val epochSecond: Long get() = ms.floorDiv(1000L)

    /** This moment on the device's clock ([zone] is always the device's own zone here). */
    fun atZone(zone: ZoneId): ZonedDateTime = ZonedDateTime(LocalDateTime.of(ms + LocalZone.offsetSeconds(ms) * 1000L))

    override fun compareTo(other: Instant): Int = ms.compareTo(other.ms)
    override fun equals(other: Any?): Boolean = other is Instant && other.ms == ms
    override fun hashCode(): Int = ms.hashCode()

    override fun toString(): String {
        val t = LocalDateTime.of(ms)
        val milli = ms.mod(1000L).toInt()
        return "${t.toLocalDate()}T${two(t.hour)}:${two(t.minute)}:${two(t.second)}" + (if (milli != 0) "." + milli.toString().padStart(3, '0') else "") + "Z"
    }

    companion object {
        val EPOCH: Instant = Instant(0)
        fun now(): Instant = Instant(Clock.nowMs())
        fun ofEpochMilli(epochMilli: Long): Instant = Instant(epochMilli)
        fun ofEpochSecond(epochSecond: Long): Instant = Instant(epochSecond * 1000)
    }
}

/** Only the device's own time zone is available here. */
class ZoneId private constructor() {
    override fun toString(): String = "SYSTEM"
    companion object {
        private val SYSTEM = ZoneId()
        fun systemDefault(): ZoneId = SYSTEM
    }
}

/** A calendar date. Prints as "2026-12-13". */
data class LocalDate(val year: Int, val monthValue: Int, val dayOfMonth: Int) : Comparable<LocalDate> {
    override fun compareTo(other: LocalDate): Int = compareValuesBy(this, other, { it.year }, { it.monthValue }, { it.dayOfMonth })
    override fun toString(): String = (if (year in 0..9999) year.toString().padStart(4, '0') else year.toString()) + "-${two(monthValue)}-${two(dayOfMonth)}"
    companion object {
        fun now(): LocalDate = Instant.now().atZone(ZoneId.systemDefault()).toLocalDate()
    }
}

/** A date and time of day, to the second. Prints as "2026-12-13T14:05:30", or "2026-12-13T14:05" on the minute, as the JDK does. */
data class LocalDateTime(val date: LocalDate, val hour: Int, val minute: Int, val second: Int) {
    val year: Int get() = date.year
    val monthValue: Int get() = date.monthValue
    val dayOfMonth: Int get() = date.dayOfMonth
    fun toLocalDate(): LocalDate = date
    fun withNano(nano: Int): LocalDateTime = this
    override fun toString(): String = "${date}T${two(hour)}:${two(minute)}" + if (second != 0) ":${two(second)}" else ""

    companion object {
        /** The calendar fields of [ms] milliseconds after 1970-01-01T00:00, with no time zone applied. */
        internal fun of(ms: Long): LocalDateTime {
            val day = ms.floorDiv(86_400_000L)
            val sec = ((ms - day * 86_400_000L) / 1000).toInt()
            val d = Civil.fromEpochDay(day)
            return LocalDateTime(LocalDate(d.year, d.month, d.day), sec / 3600, sec % 3600 / 60, sec % 60)
        }
    }
}

/** A date and time on this device's clock. */
class ZonedDateTime internal constructor(private val local: LocalDateTime) {
    val year: Int get() = local.year
    val monthValue: Int get() = local.monthValue
    val dayOfMonth: Int get() = local.dayOfMonth
    val hour: Int get() = local.hour
    val minute: Int get() = local.minute
    val second: Int get() = local.second
    fun toLocalDate(): LocalDate = local.date
    fun toLocalDateTime(): LocalDateTime = local
    override fun toString(): String = local.toString()
}
