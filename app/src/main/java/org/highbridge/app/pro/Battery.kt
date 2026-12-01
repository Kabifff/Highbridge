// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.pro

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * A radio's battery charge, estimated far better than the radio's own voltage-to-percent table.
 *
 * Why the radio gets it wrong: it turns the battery voltage into a percentage, but while a charger is
 * pushing current in, the voltage reads 0.1–0.2 V higher than the battery's real resting voltage. The cell
 * reaches the charger's 4.2 V limit when it's only about 70 % full, so the radio shows "full" for the
 * hours the charger still needs, and right after unplugging the voltage drops back to where the charge
 * really is (often 30–60 %).
 *
 * What this does instead:
 * - On battery it uses a proper lithium-ion resting-voltage curve on a smoothed voltage.
 * - While charging it stops trusting the voltage: it starts from the last good reading before the charger
 *   went on and adds charge at the rate the battery is really taking it (learned from past charges, from the
 *   battery and charger sizes you enter, and from how fast the voltage climbs), slowing down near full the way
 *   chargers do. The voltage is only used as an upper and lower bound.
 * - Right after unplugging it waits for the voltage to settle before believing it, and uses that settled
 *   reading to correct its charge rate for next time.
 * - It works out the power source (plugged in, solar or battery), the time to full and the time left.
 */
class BatteryEstimator(learned: String? = null) {
    enum class Source { UNKNOWN, BATTERY, PLUGGED_IN, SOLAR, CHARGING }
    /** What the owner says powers the radio. */
    enum class Hint { AUTO, BATTERY, SOLAR, NO_BATTERY }

    data class Settings(val hint: Hint = Hint.AUTO, val capacityMah: Int = 0, val chargeMa: Int = 0, val calibration: Float = 1f)

    data class State(
        /** Best estimate of the charge, 0–100; null until there's a reading or when there's no battery. */
        val percent: Int?,
        /** Calibrated battery voltage. */
        val voltage: Float?,
        val source: Source,
        val charging: Boolean,
        val full: Boolean,
        val minutesToFull: Int?,
        val hoursLeft: Float?,
        /** Just unplugged: the voltage is still settling, so the estimate leans on the charge model. */
        val settling: Boolean,
        /** What the radio itself reports, to compare. */
        val radioPercent: Int?,
        val noBattery: Boolean,
        /** Charge rate in use while charging (% per hour) and where it came from. */
        val chargeRatePerHour: Float? = null,
        val rateSource: String? = null,
    )

    var settings = Settings()
    private val samples = ArrayDeque<Sample>()
    private data class Sample(val t: Long, val v: Float, val radioPct: Int?, val ext: Boolean)

    private var charging = false
    private var soc = -1f
    private var socTime = 0L
    private var chargeStartSoc = -1f
    private var chargeStartMs = 0L
    private var unplugMs = 0L
    private var unplugSoc = -1f
    private var learnPending = false
    private var plateauSince = 0L
    private var full = false
    private var rateUsed = 0f
    private var rateSource: String? = null
    private var chargeSlopeRate = 0f
    private var drainFromMs = 0L
    private var drainFromSoc = -1f

    /** Learned between charges and kept by the app. */
    var learnedChargeRate = 0f; private set
    var learnedDrainRate = 0f; private set

    init {
        learned?.split(';')?.forEach { kv ->
            val (k, v) = kv.split('=').let { (it.getOrNull(0) ?: "") to (it.getOrNull(1)?.toFloatOrNull() ?: 0f) }
            when (k) { "cr" -> learnedChargeRate = v.coerceIn(0f, 200f); "dr" -> learnedDrainRate = v.coerceIn(0f, 100f) }
        }
    }

    /** The learned values, to save and pass back next time. */
    fun learned(): String = "cr=$learnedChargeRate;dr=$learnedDrainRate"

    var state: State = State(null, null, Source.UNKNOWN, false, false, null, null, false, null, false); private set

    /**
     * Adds a reading. [voltage] in volts as the radio reports it (null if it sends none); [radioPercent] is
     * the radio's own figure, where Meshtastic uses 101 for "on external power".
     */
    fun add(timeMs: Long, voltage: Float?, radioPercent: Int?): State {
        val ext = radioPercent != null && radioPercent > 100
        val v = voltage?.takeIf { it > 0.5f }?.times(settings.calibration)
        if (v == null) {
            // No voltage: all we have is the radio's own figure.
            state = state.copy(percent = radioPercent?.takeIf { it in 0..100 }, radioPercent = radioPercent,
                source = if (ext) Source.PLUGGED_IN else if (radioPercent != null) Source.BATTERY else Source.UNKNOWN, charging = ext)
            return state
        }
        // A long gap (radio was disconnected): start the trend over.
        samples.lastOrNull()?.let { if (timeMs - it.t > 45 * MIN) { samples.clear(); plateauSince = 0 } }
        samples.addLast(Sample(timeMs, v, radioPercent, ext))
        while (samples.size > 2 && (timeMs - samples.first().t > 3 * HOUR || samples.size > 600)) samples.removeFirst()

        val noBattery = settings.hint == Hint.NO_BATTERY || v > 4.45f || v < 2.5f
        if (noBattery) {
            state = State(null, v, Source.PLUGGED_IN, false, false, null, null, false, radioPercent, true)
            return state
        }
        val vs = smoothed(timeMs)
        // Volts per hour, null until there's enough. Radios that report rarely get a longer window.
        val slope = slope(timeMs, 20 * MIN) ?: slope(timeMs, 90 * MIN)
        val wasCharging = charging
        charging = when {
            ext -> true
            slope == null -> charging
            !charging && slope > 0.05f -> true
            charging && slope < -0.02f && !ext -> false
            else -> charging
        }
        if (charging && !wasCharging) startCharge(timeMs, vs)
        if (!charging && wasCharging) stopCharge(timeMs)

        if (soc < 0) { soc = ocvSoc(if (charging) vs - CHARGE_LIFT else vs); socTime = timeMs }
        val dtH = ((timeMs - socTime).coerceAtLeast(0) / HOUR.toFloat()).coerceAtMost(1f)
        socTime = timeMs

        // The charge rate from the voltage climb uses only readings since the charger went on (not the jump when it did).
        val chargeSlope = if (charging) slope(timeMs, 30 * MIN, since = chargeStartMs + 3 * MIN) else null
        if (charging) {
            val rate = chargeRate(vs, chargeSlope)
            soc += taper(soc) * rate * dtH
            // Voltage while charging reads high, so the real charge is at most what it suggests (except at the charger's limit).
            if (vs < 4.12f) soc = min(soc, ocvSoc(vs) + 2f)
            soc = max(soc, ocvSoc(vs - 0.3f))
            // Holding at the charger's limit voltage with no more rise: the charger is topping off, then done.
            if (vs >= 4.12f && slope != null && abs(slope) < 0.03f) {
                if (plateauSince == 0L) plateauSince = timeMs
                val held = (timeMs - plateauSince) / MIN
                if (held >= 20) soc = max(soc, 90f + min(10f, (held - 20) / 4f))
                if (held >= 60) full = true
            } else if (vs < 4.1f) { plateauSince = 0; full = false }
            if (full) soc = 100f
        } else {
            full = false; plateauSince = 0
            val est = ocvSoc(vs)
            val sinceUnplug = timeMs - unplugMs
            soc = if (unplugMs > 0 && sinceUnplug < SETTLE && unplugSoc >= 0) {
                // Just unplugged: lean on the charge model, moving to the settling voltage over half an hour.
                val w = sinceUnplug.toFloat() / SETTLE
                unplugSoc * (1 - w) + est * w
            } else {
                if (learnPending) learnFromRest(est, timeMs)
                // On battery the charge only goes down; allow a little noise.
                if (soc in 0f..100f) min(soc + 0.3f, est).let { if (est < soc - 15) est else it } else est
            }
            trackDrain(timeMs)
        }
        soc = soc.coerceIn(0f, 100f)

        val source = when {
            ext -> Source.PLUGGED_IN
            charging && settings.hint == Hint.SOLAR -> Source.SOLAR
            charging -> Source.CHARGING
            else -> Source.BATTERY
        }
        val minutes = if (charging && !full) minutesToFull(soc, rateUsed.takeIf { it > 0 } ?: chargeRate(vs, chargeSlope)) else null
        state = State(
            percent = soc.toInt().let { if (charging && !full) min(it, 99) else it }, voltage = v, source = source, charging = charging && !full, full = full,
            minutesToFull = minutes, hoursLeft = if (!charging && learnedDrainRate > 0.05f) soc / learnedDrainRate else null,
            settling = !charging && unplugMs > 0 && timeMs - unplugMs < SETTLE, radioPercent = radioPercent, noBattery = false,
            chargeRatePerHour = if (charging) rateUsed else null, rateSource = if (charging) rateSource else null,
        )
        return state
    }

    private fun startCharge(t: Long, vs: Float) {
        // The last settled reading on battery is the best starting point; otherwise allow for the charger lifting the voltage.
        chargeStartSoc = if (soc >= 0 && unplugMs == 0L || soc >= 0 && t - unplugMs >= SETTLE) soc else ocvSoc(vs - CHARGE_LIFT)
        soc = chargeStartSoc
        chargeStartMs = t
        chargeSlopeRate = 0f
        plateauSince = 0; full = false
        learnPending = false
    }

    private fun stopCharge(t: Long) {
        unplugMs = t; unplugSoc = soc
        learnPending = chargeStartSoc >= 0 && t - chargeStartMs > 20 * MIN
        drainFromMs = 0
    }

    /** After the voltage settles, compare what the battery really gained with what the model thought, and adjust the rate. */
    private fun learnFromRest(settledSoc: Float, t: Long) {
        learnPending = false
        val modelGain = unplugSoc - chargeStartSoc
        val realGain = settledSoc - chargeStartSoc
        val hours = (unplugMs - chargeStartMs) / HOUR.toFloat()
        if (modelGain > 5f && realGain > 1f && hours > 0.3f && unplugSoc < 99f) {
            val observed = (rateUsed * realGain / modelGain).coerceIn(1f, 150f)
            learnedChargeRate = if (learnedChargeRate > 0) learnedChargeRate * 0.5f + observed * 0.5f else observed
        }
        soc = settledSoc; socTime = t
    }

    private fun trackDrain(t: Long) {
        if (drainFromMs == 0L || unplugMs > 0 && t - unplugMs < SETTLE) { drainFromMs = t; drainFromSoc = soc; return }
        val h = (t - drainFromMs) / HOUR.toFloat()
        if (h >= 2f) {
            val drop = drainFromSoc - soc
            if (drop > 0.5f) learnedDrainRate = (drop / h).let { if (learnedDrainRate > 0) learnedDrainRate * 0.6f + it * 0.4f else it }
            drainFromMs = t; drainFromSoc = soc
        }
    }

    /** % per hour going in: learned, from the sizes entered, or from how fast the voltage is climbing. */
    private fun chargeRate(vs: Float, slope: Float?): Float {
        val fromSizes = if (settings.capacityMah > 0 && settings.chargeMa > 0) settings.chargeMa * 90f / settings.capacityMah else 0f
        // In the constant-current part of a charge the voltage climbs with the resting curve: rate ≈ dV/dt ÷ dV/d%.
        val here = if (soc >= 0) soc else ocvSoc(vs - CHARGE_LIFT)
        val measured = if (slope != null && slope > 0.02f && vs < 4.08f) (slope / ocvSlopePerPct(here)).coerceIn(2f, 120f) else 0f
        if (measured > 0) chargeSlopeRate = if (chargeSlopeRate > 0) chargeSlopeRate * 0.7f + measured * 0.3f else measured
        // Near the top the climb stops telling us anything; keep the rate measured earlier in this charge.
        val fromSlope = chargeSlopeRate
        val r = when {
            fromSizes > 0 -> { rateSource = "battery and charger sizes"; fromSizes }
            learnedChargeRate > 0 && fromSlope > 0 -> { rateSource = "past charges and voltage"; learnedChargeRate * 0.6f + fromSlope * 0.4f }
            learnedChargeRate > 0 -> { rateSource = "past charges"; learnedChargeRate }
            fromSlope > 0 -> { rateSource = "voltage"; fromSlope }
            else -> { rateSource = "typical radio charger"; DEFAULT_RATE }
        }
        rateUsed = r
        return r
    }

    private fun taper(s: Float) = if (s < 80f) 1f else max(0.12f, (100f - s) / 25f)

    private fun minutesToFull(from: Float, rate: Float): Int {
        var s = from; var m = 0f
        while (s < 99.5f && m < 48 * 60) { val r = taper(s) * rate / 60f; s += r; m += 1f }
        return m.toInt()
    }

    private fun smoothed(t: Long): Float {
        val recent = samples.filter { t - it.t <= 3 * MIN }.map { it.v }.sorted()
        return if (recent.isEmpty()) samples.last().v else recent[recent.size / 2]
    }

    /** Least-squares voltage trend over [window], volts per hour; null without enough readings. */
    private fun slope(t: Long, window: Long, since: Long = 0L): Float? {
        val pts = samples.filter { t - it.t <= window && it.t >= since }
        if (pts.size < 4 || pts.last().t - pts.first().t < 8 * MIN) return null
        val t0 = pts.first().t
        val xs = pts.map { (it.t - t0) / HOUR.toDouble() }; val ys = pts.map { it.v.toDouble() }
        val mx = xs.average(); val my = ys.average()
        val den = xs.sumOf { (it - mx) * (it - mx) }
        if (den <= 0) return null
        return (xs.indices.sumOf { (xs[it] - mx) * (ys[it] - my) } / den).toFloat()
    }

    companion object {
        private const val MIN = 60_000L
        private const val HOUR = 3_600_000L
        private const val SETTLE = 30 * MIN
        /** How far a charger lifts the voltage above resting, in the constant-current part. */
        const val CHARGE_LIFT = 0.12f
        /** % per hour when nothing better is known (about 2500 mAh at 450 mA). */
        const val DEFAULT_RATE = 16f

        /** Resting voltage of a lithium-ion / LiPo cell at 100, 90 … 0 % (Meshtastic's default table). */
        private val OCV = floatArrayOf(4.19f, 4.05f, 3.99f, 3.89f, 3.80f, 3.72f, 3.63f, 3.53f, 3.42f, 3.30f, 3.10f)

        /** Charge (0–100) for a resting voltage. */
        fun ocvSoc(v: Float): Float {
            if (v >= OCV[0]) return 100f
            if (v <= OCV[10]) return 0f
            for (i in 0 until 10) {
                val hi = OCV[i]; val lo = OCV[i + 1]
                if (v in lo..hi) return (100 - i * 10) - (hi - v) / (hi - lo) * 10f
            }
            return 0f
        }

        /** Resting voltage for a charge (0–100). */
        fun ocvVoltage(soc: Float): Float {
            val s = soc.coerceIn(0f, 100f)
            val i = ((100 - s) / 10).toInt().coerceIn(0, 9)
            val f = ((100 - s) - i * 10) / 10f
            return OCV[i] + (OCV[i + 1] - OCV[i]) * f
        }

        /** Volts per 1 % of charge around [soc]. */
        fun ocvSlopePerPct(soc: Float): Float = ((ocvVoltage(soc + 5f) - ocvVoltage(soc - 5f)) / 10f).let { if (it < 0.002f) 0.002f else it }

        /** "about 2 h 10 min" */
        fun duration(minutes: Int): String = when {
            minutes < 60 -> "$minutes min"
            minutes < 48 * 60 -> "${minutes / 60} h" + if (minutes % 60 >= 5) " ${minutes % 60} min" else ""
            else -> "${minutes / 1440} d " + "${minutes % 1440 / 60} h"
        }

        /** Readings the owner typed, as settings. Format: "hint,capacity,charge mA,calibration". */
        fun parseSettings(s: String?): Settings {
            val p = s?.split(',') ?: return Settings()
            return Settings(runCatching { Hint.valueOf(p[0]) }.getOrDefault(Hint.AUTO), p.getOrNull(1)?.toIntOrNull() ?: 0,
                p.getOrNull(2)?.toIntOrNull() ?: 0, p.getOrNull(3)?.toFloatOrNull()?.takeIf { it in 0.5f..2f } ?: 1f)
        }
        fun formatSettings(s: Settings) = "${s.hint},${s.capacityMah},${s.chargeMa},${s.calibration}"
    }
}

/**
 * One [BatteryEstimator] per connected radio, keyed "PROTOCOL:nodeId". [load] and [save] keep the learned
 * charge and drain rates and the owner's settings between runs.
 */
class BatteryTracker(private val load: (String) -> String?, private val save: (String, String) -> Unit) {
    private val estimators = HashMap<String, BatteryEstimator>()
    private val _states = kotlinx.coroutines.flow.MutableStateFlow<Map<String, BatteryEstimator.State>>(emptyMap())
    val states: kotlinx.coroutines.flow.StateFlow<Map<String, BatteryEstimator.State>> = _states

    @Synchronized
    private fun est(key: String) = estimators.getOrPut(key) {
        BatteryEstimator(load("$key#learned")).also { it.settings = BatteryEstimator.parseSettings(load("$key#settings")) }
    }

    @Synchronized
    fun add(key: String, timeMs: Long, voltage: Float?, radioPercent: Int?) {
        val e = est(key)
        val before = e.learned()
        val s = e.add(timeMs, voltage, radioPercent)
        if (e.learned() != before) save("$key#learned", e.learned())
        _states.value = _states.value + (key to s)
    }

    @Synchronized
    fun settings(key: String): BatteryEstimator.Settings = est(key).settings

    @Synchronized
    fun setSettings(key: String, s: BatteryEstimator.Settings) {
        est(key).settings = s
        save("$key#settings", BatteryEstimator.formatSettings(s))
    }

    /** Forget a radio that disconnected (its learned values stay saved). */
    @Synchronized
    fun drop(key: String) { _states.value = _states.value - key }
}
