// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.sdr

import kotlin.math.abs
import kotlin.math.ceil

/** A band mesh radios use, and how their channels divide it up. */
data class MeshBand(val id: String, val label: String, val from: Long, val to: Long, val known: List<Known>) {
    /** A frequency many people already use, so it can be pointed out. */
    data class Known(val name: String, val hz: Long, val width: Int)
    companion object {
        val ALL = listOf(
            MeshBand("us915", "915 MHz (Americas, Australia)", 902_000_000, 928_000_000, listOf(
                Known("Meshtastic LongFast (US)", 906_875_000, 250_000), Known("Meshtastic MediumFast (US)", 913_125_000, 250_000), Known("MeshCore (US)", 910_525_000, 62_500))),
            MeshBand("eu868", "868 MHz (Europe)", 863_000_000, 870_000_000, listOf(
                Known("Meshtastic (EU)", 869_525_000, 250_000), Known("MeshCore (EU)", 869_618_000, 62_500))),
            MeshBand("433", "433 MHz", 430_000_000, 440_000_000, listOf(Known("Meshtastic LongFast (EU 433)", 433_875_000, 250_000))),
        )
    }
}

/** One stretch of the band after a survey. [busy] is the share of time something was heard there, from 0 to 1. */
data class Slot(val index: Int, val center: Long, val width: Int, val busy: Float, val peakDb: Float)

data class SurveyResult(val band: MeshBand, val width: Int, val sweeps: Int, val slots: List<Slot>, val floorDb: Float) {
    /** The quietest slots, skipping the outermost ones, where a signal could spill out of the band. */
    fun quietest(n: Int = 3): List<Slot> = slots.drop(1).dropLast(1).sortedWith(compareBy({ (it.busy * 200).toInt() }, { it.peakDb })).take(n)
    fun at(hz: Long): Slot? = slots.minByOrNull { abs(it.center - hz) }?.takeIf { abs(it.center - hz) <= it.width / 2 + 1 }
}

/** Sweeps a band again and again, noting how often each part of it is in use. */
class BandSurvey(val band: MeshBand, private val rate: Int, val slotWidth: Int, private val dwellMs: Int = 60) {
    private val usable = rate * 0.8
    private val hops: List<Long> = ceil((band.to - band.from) / usable).toInt().let { n -> List(n) { i -> band.from + ((band.to - band.from) * (i + 0.5) / n).toLong() } }
    // Bins of about 10 kHz, one row every few milliseconds: short enough to catch single packets.
    private val size = Integer.highestOneBit(rate / 8_000)
    private val meter = SpectrumMeter(size, (rate * 0.004 / size).toInt().coerceAtLeast(1))
    private val bin = rate.toDouble() / size
    private val total = ((band.to - band.from) / bin).toInt()
    private val seen = IntArray(total); private val busy = IntArray(total); private val peak = FloatArray(total) { -140f }
    private var hop = 0; private var taken = 0; private var sweeps = 0; private var floor = -100f

    // Every other sweep is shifted a little, so what the receiver's center spike hides in one shows in the next.
    val current: Long get() = hops[hop] + if (sweeps % 2 == 1) 100_000 else 0

    /** Takes samples from [current]; returns true when it's time to tune to the next [current]. */
    fun feed(iq: FloatArray, len: Int): Boolean {
        meter.feed(iq, len, ::row)
        taken += len / 2
        if (taken < rate / 1000 * dwellMs) return false
        taken = 0; meter.reset()
        if (++hop == hops.size) { hop = 0; sweeps++ }
        return true
    }
    private fun row(r: FloatArray) {
        val f = r.sortedArray()[r.size * 3 / 10]                        // most of the band is empty, so this is the background
        floor += (f - floor) * (if (sweeps == 0) 0.3f else 0.02f)
        val lowest = current - rate / 2
        for (k in r.indices) {
            val hz = lowest + k * bin
            if (abs(hz - current) > usable / 2) continue
            if (abs(k - r.size / 2) <= 1) continue                       // the receiver's own center spike
            val b = ((hz - band.from) / bin).toInt()
            if (b !in 0 until total) continue
            seen[b]++; if (r[k] > f + THRESHOLD) busy[b]++
            if (r[k] > peak[b]) peak[b] = r[k]
        }
    }
    fun result(): SurveyResult {
        val n = ((band.to - band.from) / slotWidth).toInt()
        val slots = List(n) { i ->
            val a = (i * slotWidth / bin).toInt(); val z = ((i + 1) * slotWidth / bin).toInt().coerceIn(a + 1, total)
            val use = (a until z).filter { seen[it] > 0 }.map { busy[it].toFloat() / seen[it] }.sorted()
            // A signal narrower than the slot still blocks it, so judge by the busier part, not the average.
            Slot(i + 1, band.from + (i + 0.5).times(slotWidth).toLong(), slotWidth, if (use.isEmpty()) 0f else use[use.size * 4 / 5], (a until z).maxOf { peak[it] })
        }
        return SurveyResult(band, slotWidth, sweeps, slots, floor)
    }
    private companion object { const val THRESHOLD = 10f }
}

/** Looks through frequencies for one in use. */
class Scanner(channels: List<Long>, private val rate: Int, private val width: Int) {
    private class Hop(val center: Long, val channels: List<Long>)
    private val hops: List<Hop>
    private var hop = 0; private var taken = 0
    private val size = Integer.highestOneBit((rate / 1_500).coerceAtLeast(256))
    private val meter = SpectrumMeter(size, (rate / 25 / size).coerceAtLeast(1))
    private var row: FloatArray? = null
    /** Channels passed over until the scan ends. */
    val skipped = HashSet<Long>()
    init {
        val left = channels.distinct().sorted().toMutableList(); val out = mutableListOf<Hop>()
        while (left.isNotEmpty()) {
            val group = left.takeWhile { it - left.first() <= rate * 0.75 - width }
            // Off to one side when there's only one, so the receiver's own center spike isn't mistaken for a signal.
            out += Hop((group.first() + group.last()) / 2 + (if (group.size % 2 == 1) width * 2L else 0L), group)
            repeat(group.size) { left.removeAt(0) }
        }
        hops = out
    }
    val current: Long get() = hops[hop].center

    sealed interface Step { data object More : Step; data object Next : Step; data class Found(val hz: Long) : Step }

    /** Takes samples from [current]. A channel counts as in use when it's [aboveDb] stronger than the background. */
    fun feed(iq: FloatArray, len: Int, aboveDb: Float): Step {
        meter.feed(iq, len) { if (row == null) row = it }
        val r = row ?: return Step.More
        row = null; meter.reset()
        val floor = r.sortedArray()[r.size * 3 / 10]
        val bin = rate.toDouble() / size
        val h = hops[hop]
        val best = h.channels.filter { it !in skipped }.map { hz ->
            val mid = size / 2 + ((hz - h.center) / bin).toInt(); val half = (width * 0.35 / bin).toInt()
            hz to (mid - half..mid + half).filter { it in r.indices }.maxOf { r[it] } - floor
        }.maxByOrNull { it.second }
        hop = (hop + 1) % hops.size
        return if (best != null && best.second >= aboveDb) Step.Found(best.first) else Step.Next
    }
}
