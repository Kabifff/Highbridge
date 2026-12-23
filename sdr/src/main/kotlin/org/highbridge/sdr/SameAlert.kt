// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.sdr

import java.util.Calendar
import java.util.GregorianCalendar
import java.util.TimeZone

/** One weather radio alert: what, where and for how long. */
data class SameAlert(val header: String, val originator: String, val event: String, val areas: List<String>, val minutes: Int, val issuedAt: Long, val station: String) {
    val eventName: String get() = EVENTS[event] ?: event
    val isTest: Boolean get() = event in TESTS
    val severity: Severity get() = when {
        isTest -> Severity.TEST
        event.endsWith("W") || event in setOf("TOR", "SVR", "EVI", "CAE", "LAE", "EAN", "TOE", "CEM", "BLU") -> Severity.WARNING
        event.endsWith("A") -> Severity.WATCH
        else -> Severity.STATEMENT
    }
    enum class Severity { TEST, STATEMENT, WATCH, WARNING }
    fun expiresAt() = issuedAt + minutes * 60_000L
    /** True if [county] (five digits, state then county) is covered. "000" covers a whole state, or everywhere. */
    fun covers(county: String): Boolean = areas.any { a -> val c = a.takeLast(5); c == county || c == "00000" || (c.endsWith("000") && c.take(2) == county.take(2)) }
    /** The states named by the area codes, for people who don't know their county code. */
    fun states(): List<String> = areas.mapNotNull { STATES[it.takeLast(5).take(2)] }.distinct()

    companion object {
        private val FORM = Regex("ZCZC-([A-Z]{3})-([A-Z]{3})((?:-\\d{6}){1,31})\\+(\\d{2})(\\d{2})-(\\d{3})(\\d{2})(\\d{2})-(.{8})-?")
        fun parse(s: String, now: Long = System.currentTimeMillis()): SameAlert? {
            val m = FORM.find(s) ?: return null
            val (org, ev, areas, hh, mm, day, h, min, station) = m.destructured
            val utc = TimeZone.getTimeZone("UTC")
            val c = GregorianCalendar(utc).apply { timeInMillis = now }
            // The header has no year: pick the one that puts it nearest to now.
            fun at(year: Int) = GregorianCalendar(utc).apply { clear(); set(year, 0, 1, h.toInt(), min.toInt()); add(Calendar.DAY_OF_YEAR, day.toInt() - 1) }.timeInMillis
            val y = c.get(Calendar.YEAR)
            val issued = listOf(at(y - 1), at(y), at(y + 1)).minByOrNull { kotlin.math.abs(it - now) }!!
            return SameAlert(m.value.trimEnd('-'), org, ev, areas.split('-').filter { it.isNotEmpty() }, hh.toInt() * 60 + mm.toInt(), issued, station.trim())
        }
        private val TESTS = setOf("RWT", "RMT", "NPT", "DMO", "NAT", "NIC", "NMN", "NST")
        /** The National Weather Service's own names for the event codes. */
        val EVENTS = mapOf("ADR" to "Administrative Message", "AVA" to "Avalanche Watch", "AVW" to "Avalanche Warning", "BLU" to "Blue Alert",
            "BZW" to "Blizzard Warning", "CAE" to "Child Abduction Emergency", "CDW" to "Civil Danger Warning", "CEM" to "Civil Emergency Message",
            "CFA" to "Coastal Flood Watch", "CFW" to "Coastal Flood Warning", "DMO" to "Practice/Demo Warning", "DSW" to "Dust Storm Warning",
            "EAN" to "National Emergency Message", "EQW" to "Earthquake Warning", "EVI" to "Evacuation Immediate", "EWW" to "Extreme Wind Warning",
            "FFA" to "Flash Flood Watch", "FFS" to "Flash Flood Statement", "FFW" to "Flash Flood Warning", "FLA" to "Flood Watch",
            "FLS" to "Flood Statement", "FLW" to "Flood Warning", "FRW" to "Fire Warning", "HLS" to "Hurricane Statement", "HMW" to "Hazardous Materials Warning",
            "HUA" to "Hurricane Watch", "HUW" to "Hurricane Warning", "HWA" to "High Wind Watch", "HWW" to "High Wind Warning", "LAE" to "Local Area Emergency",
            "LEW" to "Law Enforcement Warning", "MEP" to "Missing and Endangered Persons", "NIC" to "National Information Center", "NMN" to "Network Message Notification",
            "NPT" to "Nationwide Test", "NUW" to "Nuclear Power Plant Warning", "RHW" to "Radiological Hazard Warning", "RMT" to "Required Monthly Test",
            "RWT" to "Required Weekly Test", "SMW" to "Special Marine Warning", "SPS" to "Special Weather Statement", "SPW" to "Shelter in Place Warning",
            "SQW" to "Snow Squall Warning", "SSA" to "Storm Surge Watch", "SSW" to "Storm Surge Warning", "SVA" to "Severe Thunderstorm Watch",
            "SVR" to "Severe Thunderstorm Warning", "SVS" to "Severe Weather Statement", "TOA" to "Tornado Watch", "TOE" to "911 Telephone Outage Emergency",
            "TOR" to "Tornado Warning", "TRA" to "Tropical Storm Watch", "TRW" to "Tropical Storm Warning", "TSA" to "Tsunami Watch", "TSW" to "Tsunami Warning",
            "VOW" to "Volcano Warning", "WSA" to "Winter Storm Watch", "WSW" to "Winter Storm Warning")
        val STATES: Map<String, String> = ("01AL 02AK 04AZ 05AR 06CA 08CO 09CT 10DE 11DC 12FL 13GA 15HI 16ID 17IL 18IN 19IA 20KS 21KY 22LA 23ME 24MD 25MA 26MI 27MN 28MS " +
            "29MO 30MT 31NE 32NV 33NH 34NJ 35NM 36NY 37NC 38ND 39OH 40OK 41OR 42PA 44RI 45SC 46SD 47TN 48TX 49UT 50VT 51VA 53WA 54WV 55WI 56WY 60AS 66GU 69MP 72PR 78VI")
            .split(' ').associate { it.take(2) to it.drop(2) }
    }
}
