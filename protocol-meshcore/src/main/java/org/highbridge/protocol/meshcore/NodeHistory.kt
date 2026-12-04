// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.protocol.meshcore

import java.io.File

/**
 * Readings from repeaters, room servers and sensors over time, one small text file per node in [dir], so the
 * history charts survive restarts. Each line is "time,name=value;name=value". Only the newest [maxLines] readings
 * are kept and shown, however short each one is. The file is trimmed back to [maxLines] in batches (when it is a
 * tenth over), so a new reading doesn't rewrite the whole file every time.
 */
class NodeHistory(private val dir: File, private val maxLines: Int = 5_000) {
    data class Sample(val timeMs: Long, val values: Map<String, Double>)

    companion object {
        const val BATTERY = "battery_v"; const val NOISE = "noise_dbm"; const val RSSI = "rssi_dbm"; const val SNR = "snr_db"
        const val RECEIVED = "rx_packets"; const val SENT = "tx_packets"; const val AIR = "tx_air_s"; const val UPTIME = "uptime_s"
        const val QUEUE = "queue"; const val TEMPERATURE = "temp_c"; const val HUMIDITY = "humidity_pct"; const val PRESSURE = "pressure_hpa"

        fun fromStatus(s: MC.RepeaterStatus): Map<String, Double> = buildMap {
            put(BATTERY, s.battMv / 1000.0); put(NOISE, s.noiseFloor.toDouble()); put(RSSI, s.lastRssi.toDouble())
            s.lastSnr?.let { put(SNR, it.toDouble()) }
            put(RECEIVED, s.recv.toDouble()); put(SENT, s.sent.toDouble()); put(AIR, s.airTimeSec.toDouble())
            put(UPTIME, s.upTimeSec.toDouble()); put(QUEUE, s.queueLen.toDouble())
        }
        fun fromTelemetry(t: MC.Lpp): Map<String, Double> = buildMap {
            t.voltage?.let { put(BATTERY, it.toDouble()) }; t.temperatureC?.let { put(TEMPERATURE, it.toDouble()) }
            t.humidityPct?.let { put(HUMIDITY, it.toDouble()) }; t.pressureHpa?.let { put(PRESSURE, it.toDouble()) }
        }

        /**
         * Packets per hour between readings, from the running totals in [key]. A total that goes down means the
         * node restarted, so that gap is skipped.
         */
        fun ratePerHour(samples: List<Sample>, key: String): List<Pair<Long, Double>> =
            samples.filter { it.values.containsKey(key) }.zipWithNext().mapNotNull { (a, b) ->
                val dt = (b.timeMs - a.timeMs) / 3_600_000.0
                val dv = b.values.getValue(key) - a.values.getValue(key)
                if (dt <= 0 || dv < 0) null else b.timeMs to dv / dt
            }
    }

    private fun file(nodeId: String) = File(dir, nodeId.filter { it.isLetterOrDigit() || it == '_' || it == '-' }.take(64).ifEmpty { "node" } + ".csv")
    private val slack = maxOf(1, maxLines / 10)
    /** Lines in each file this session, counted once when a file is first touched. */
    private val lineCounts = HashMap<File, Int>()

    @Synchronized fun record(nodeId: String, values: Map<String, Double>, timeMs: Long = System.currentTimeMillis()) {
        if (values.isEmpty()) return
        runCatching {
            dir.mkdirs()
            val f = file(nodeId)
            val before = lineCounts.getOrPut(f) { if (f.exists()) f.useLines { it.count() } else 0 }
            f.appendText("$timeMs," + values.entries.joinToString(";") { "${it.key}=${it.value}" } + "\n")
            lineCounts[f] = before + 1
            if (before + 1 > maxLines + slack) {
                val kept = f.readLines().takeLast(maxLines)
                f.writeText(kept.joinToString("\n", postfix = "\n"))
                lineCounts[f] = kept.size
            }
        }.onFailure { lineCounts.remove(file(nodeId)) }
    }

    @Synchronized fun samples(nodeId: String, sinceMs: Long = 0): List<Sample> = runCatching {
        val f = file(nodeId)
        if (!f.exists()) return emptyList()
        f.readLines().takeLast(maxLines).mapNotNull { line ->
            val comma = line.indexOf(',')
            val t = line.substring(0, comma.coerceAtLeast(0)).toLongOrNull() ?: return@mapNotNull null
            if (t < sinceMs) return@mapNotNull null
            Sample(t, line.substring(comma + 1).split(';').mapNotNull { kv ->
                val eq = kv.indexOf('='); if (eq < 1) null else kv.substring(eq + 1).toDoubleOrNull()?.let { kv.substring(0, eq) to it }
            }.toMap())
        }
    }.getOrDefault(emptyList())

    @Synchronized fun clear(nodeId: String) { runCatching { file(nodeId).let { lineCounts.remove(it); it.delete() } } }

    /** The history as a spreadsheet-friendly CSV with one column per reading. */
    fun csv(nodeId: String): String {
        val s = samples(nodeId)
        val keys = s.flatMap { it.values.keys }.distinct()
        return (listOf((listOf("time_utc") + keys).joinToString(",")) + s.map { r ->
            (listOf(java.time.Instant.ofEpochMilli(r.timeMs).toString()) + keys.map { k -> r.values[k]?.toString() ?: "" }).joinToString(",")
        }).joinToString("\n", postfix = "\n")
    }
}
