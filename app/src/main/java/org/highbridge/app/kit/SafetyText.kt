// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.kit

import java.time.Instant

/** Check-ins, SOS and all-clear messages from Highbridge and from other mesh apps (the NOTORYX apps, and MECP beacons). */
object SafetyText {
    enum class Kind { SOS, ALL_CLEAR, DRILL, CHECK_IN, ARE_YOU_OK }
    data class Safety(val kind: Kind, val status: String? = null, val lat: Double? = null, val lon: Double? = null)

    const val ARE_YOU_OK = "Are you OK?"
    const val NEED_HELP = "Need help"
    const val PICK_ME_UP = "Pick me up"
    /** The statuses every app in this family sends, in these exact words. */
    val STATUSES = listOf("I'm OK", "At camp", "Delayed", "Heading back", NEED_HELP, PICK_ME_UP)
    /** Deliberately not starting with "SOS": every Highbridge sounds the alarm for messages that do. */
    const val ACK = "Got your SOS"

    private val BRIDGED = Regex("""^(\[(MT|MC|RNS):[^\]]*]\s*)+""")
    private val SOS_TAG = Regex("""^\[(NOTORYX|Bastion) SOS]\s*""")
    private val CHECK_TAG = Regex("""^\[(NOTORYX|Bastion) (Check-in|Check)]\s*""")
    private val MECP = Regex("""^MECP/(\d+)/([A-Z]\d{2})(?=\s|$)""")
    private val AT = Regex("""(-?\d{1,2}\.\d+),\s?(-?\d{1,3}\.\d+)""")

    private fun at(s: String): Pair<Double, Double>? = AT.find(s)?.let { it.groupValues[1].toDouble() to it.groupValues[2].toDouble() }
        ?.takeIf { it.first in -90.0..90.0 && it.second in -180.0..180.0 && (it.first != 0.0 || it.second != 0.0) }
    private fun make(k: Kind, body: String, status: String? = null) = at(body).let { Safety(k, status, it?.first, it?.second) }

    fun read(text: String): Safety? {
        val t = text.trim().replace(BRIDGED, "")
        SOS_TAG.find(t)?.let { m -> val b = t.substring(m.range.last + 1); return if (b.startsWith("all clear", true)) Safety(Kind.ALL_CLEAR) else make(Kind.SOS, b) }
        CHECK_TAG.find(t)?.let { m ->
            val b = t.substring(m.range.last + 1); val said = b.substringBefore(" | ").trim()
            if (said.equals(ARE_YOU_OK, true)) return Safety(Kind.ARE_YOU_OK)
            return make(Kind.CHECK_IN, b, STATUSES.firstOrNull { it.equals(said, true) } ?: said.ifEmpty { return null })
        }
        MECP.find(t)?.let { m ->
            val rest = t.substring(m.range.last + 1)
            return when {
                m.groupValues[2] == "B03" -> Safety(Kind.ALL_CLEAR)
                m.groupValues[1] != "0" || m.groupValues[2] != "B01" -> null
                else -> make(if (Regex("""^(\s*[A-Z]\d{2})*\s*D01\b""").containsMatchIn(rest)) Kind.DRILL else Kind.SOS, rest)
            }
        }
        if (t.startsWith(ACK, true)) return null
        if (t.startsWith("All clear", true)) return Safety(Kind.ALL_CLEAR)
        if (Regex("^SOS\\b").containsMatchIn(t)) return make(Kind.SOS, t)
        if (t.startsWith("Check-in: ")) { val b = t.removePrefix("Check-in: "); return make(Kind.CHECK_IN, b, b.substringBefore(" at ").substringBefore(" | ").trim().let { s -> if (s == "OK") "I'm OK" else s }) }
        return null
    }
    /** Goes out even when the hour's airtime is used up. */
    fun isUrgent(text: String) = isSos(text) || text.startsWith(ACK, true) || read(text)?.kind == Kind.ALL_CLEAR
    fun isSos(text: String) = read(text)?.kind == Kind.SOS

    private fun stamp(ms: Long) = Instant.ofEpochMilli(ms).toString().take(16).replace('T', ' ') + " UTC"
    private fun pos(p: Pair<Double, Double>?, digits: Int) = p?.let { "%.${digits}f,%.${digits}f".format(java.util.Locale.US, it.first, it.second) }
    /** A check-in in the shared format, so the NOTORYX apps read it too. */
    fun checkIn(status: String, ms: Long, at: Pair<Double, Double>?, battery: Int?): String =
        listOfNotNull("[NOTORYX Check-in] $status", stamp(ms), pos(at, 4)?.let { "Radio advert $it (may be stale)" }, battery?.let { "Battery $it%" }).joinToString(" | ")
    /** An SOS starts with the word itself, which every version of Highbridge alerts on. */
    fun sos(at: Pair<Double, Double>?, battery: Int?): String = "SOS! Need help at " + (pos(at, 5) ?: "location unknown") + (battery?.let { " | Battery $it%" } ?: "")
    fun allClear(ms: Long) = "All clear: I'm safe | ${stamp(ms)}"
}
