// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.pro.field

import kotlin.math.*
import java.util.Locale
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import org.json.JSONArray
import org.json.JSONObject
import org.highbridge.core.protocol.MeshNode

object RadioMath {
    private fun positive(v: Double) = v.isFinite() && v > 0
    fun wavelengthM(mhz: Double): Double {
        require(positive(mhz))
        return 299.792458 / mhz
    }
    fun antennaM(mhz: Double, fraction: Double, factor: Double = .95): Double {
        require(positive(fraction) && positive(factor) && factor <= 1)
        return wavelengthM(mhz) * fraction * factor
    }
    fun wattsToDbm(watts: Double): Double { require(positive(watts)); return 10 * log10(watts) + 30 }
    fun dbmToWatts(dbm: Double): Double { require(dbm.isFinite()); return 10.0.pow((dbm - 30) / 10) }
    fun eirpDbm(watts: Double, gainDbi: Double, lossDb: Double): Double {
        require(gainDbi.isFinite() && lossDb.isFinite() && lossDb >= 0)
        return wattsToDbm(watts) + gainDbi - lossDb
    }
    fun fsplDb(mhz: Double, km: Double): Double {
        require(positive(mhz) && positive(km))
        return 20 * log10(4 * PI * km * 1000 / wavelengthM(mhz))
    }
    fun reflectedPercent(swr: Double): Double {
        require(swr.isFinite() && swr >= 1)
        return 100 * ((swr - 1) / (swr + 1)).pow(2)
    }
    fun mismatchLossDb(swr: Double): Double = -10 * log10(1 - reflectedPercent(swr) / 100)
    fun horizonKm(aM: Double, bM: Double, k: Double = 4.0 / 3): Double {
        require(aM.isFinite() && bM.isFinite() && aM >= 0 && bM >= 0 && positive(k))
        return sqrt(2 * 6371 * k) * (sqrt(aM / 1000) + sqrt(bM / 1000))
    }
    fun fresnelM(mhz: Double, aKm: Double, bKm: Double): Double {
        require(positive(aKm) && positive(bKm))
        return sqrt(wavelengthM(mhz) * aKm * bKm / (aKm + bKm) * 1000)
    }
    fun runtimeHours(ah: Double, txA: Double, rxA: Double, idleA: Double, txPct: Double, rxPct: Double, usablePct: Double): Double {
        require(positive(ah) && listOf(txA,rxA,idleA).all { it.isFinite() && it >= 0 })
        require(txPct in 0.0..100.0 && rxPct in 0.0..100.0 && txPct + rxPct <= 100 && usablePct > 0 && usablePct <= 100)
        val current = (txA*txPct + rxA*rxPct + idleA*(100-txPct-rxPct))/100
        require(positive(current))
        return ah * usablePct / 100 / current
    }
    fun gridCenter(locator: String): Pair<Double,Double> {
        val s = locator.trim().uppercase(Locale.ROOT)
        require(s.matches(Regex("[A-R]{2}(?:[0-9]{2}(?:[A-X]{2}(?:[0-9]{2})?)?)?"))) { "Use a 2, 4, 6 or 8 character Maidenhead locator." }
        var lon = -180.0 + (s[0]-'A')*20
        var lat = -90.0 + (s[1]-'A')*10
        var w = 20.0; var h = 10.0
        if(s.length >= 4) { w/=10; h/=10; lon+=(s[2]-'0')*w; lat+=(s[3]-'0')*h }
        if(s.length >= 6) { w/=24; h/=24; lon+=(s[4]-'A')*w; lat+=(s[5]-'A')*h }
        if(s.length >= 8) { w/=10; h/=10; lon+=(s[6]-'0')*w; lat+=(s[7]-'0')*h }
        return lat+h/2 to lon+w/2
    }
}

data class Qso(val call: String, val mhz: Double, val mode: String, val sent: String, val received: String, val time: Instant = Instant.now())
object QsoExport {
    val modes = listOf("FM", "SSB", "CW", "AM", "FT8", "FT4", "RTTY", "PSK31", "DMR", "M17", "C4FM", "DSTAR", "FREEDV")
    fun validate(q: Qso) {
        require(q.call.matches(Regex("[A-Z0-9/]{3,20}")) && q.call.any(Char::isDigit) && q.call.any(Char::isLetter)) { "Enter a call sign." }
        require(q.mhz.isFinite() && q.mhz > 0 && q.mhz < 100_000) { "Enter a frequency in MHz." }
        require(q.mode in modes)
        require(listOf(q.sent,q.received).all { it.matches(Regex("[A-Z0-9+\\-]{0,8}")) }) { "Invalid signal report." }
    }
    fun adif(entries: List<Qso>): String = buildString {
        appendLine("Highbridge QSO log")
        appendLine("<ADIF_VER:5>3.1.4 <PROGRAMID:10>Highbridge <EOH>")
        fun field(name: String, value: String) { if(value.isNotEmpty()) append("<$name:${value.length}>$value ") }
        entries.forEach { q ->
            validate(q)
            field("CALL",q.call)
            field("FREQ",java.math.BigDecimal.valueOf(q.mhz).stripTrailingZeros().toPlainString())
            if(q.mode in listOf("FT8","FT4")) { field("MODE","MFSK"); field("SUBMODE",q.mode) }
            else if(q.mode in listOf("DMR","M17","C4FM","DSTAR","FREEDV")) { field("MODE","DIGITALVOICE"); field("SUBMODE",q.mode) }
            else if(q.mode=="PSK31") { field("MODE","PSK"); field("SUBMODE","PSK31") }
            else field("MODE",q.mode)
            field("QSO_DATE", DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC).format(q.time))
            field("TIME_ON", DateTimeFormatter.ofPattern("HHmmss").withZone(ZoneOffset.UTC).format(q.time))
            field("RST_SENT",q.sent); field("RST_RCVD",q.received)
            appendLine("<EOR>")
        }
    }
}
class LocalQsoLog(private val file: File) {
    fun append(item: Qso): List<Qso> = synchronized(LocalQsoLog::class.java) {
        (load() + item).also { save(it) }
    }
    fun load(): List<Qso> {
        if (!file.exists()) return emptyList()
        val a = JSONArray(file.readText())
        return (0 until a.length()).map { i ->
            val j = a.getJSONObject(i)
            Qso(j.getString("call"),j.getDouble("mhz"),j.getString("mode"),j.getString("sent"),j.getString("received"),Instant.parse(j.getString("time"))).also(QsoExport::validate)
        }
    }
    fun save(entries: List<Qso>) {
        entries.forEach(QsoExport::validate)
        val a = JSONArray()
        entries.forEach { q -> a.put(JSONObject().put("call",q.call).put("mhz",q.mhz).put("mode",q.mode).put("sent",q.sent).put("received",q.received).put("time",q.time.toString())) }
        file.absoluteFile.parentFile.mkdirs()
        val temp = Files.createTempFile(file.absoluteFile.parentFile.toPath(),"qso-",".tmp")
        try {
            Files.write(temp, a.toString().toByteArray(Charsets.UTF_8))
            Files.move(temp,file.toPath(),StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE)
        } finally { Files.deleteIfExists(temp) }
    }
}
object NodeReport {
    // Protect spreadsheet applications from formula execution on radio-supplied strings.
    fun cell(value: String): String {
        val safe = if (value.trimStart().firstOrNull() in listOf('=','+','-','@') || value.firstOrNull() in listOf('\t','\r','\n')) "'$value" else value
        return "\"" + safe.replace("\"","\"\"") + "\""
    }
    fun csv(nodes: List<MeshNode>, includePositions: Boolean = false): String = buildString {
        append("protocol,id,name,rssi_dbm,snr_db,hops,battery_percent,last_heard_utc")
        if(includePositions) append(",latitude,longitude")
        appendLine()
        nodes.forEach { n ->
            append(listOf(cell(n.protocol.name),cell(n.id),cell(n.longName), n.rssi?.toString().orEmpty(),
                n.snr?.toString().orEmpty(), n.hopsAway.toString(),n.batteryPct?.toString().orEmpty(),
                cell(Instant.ofEpochMilli(n.lastHeardMs).toString())).joinToString(","))
            if(includePositions) append(",${n.latitude ?: ""},${n.longitude ?: ""}")
            appendLine()
        }
    }
}
