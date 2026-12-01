// SPDX-License-Identifier: GPL-3.0-or-later
package org.highbridge.app

import org.highbridge.app.pro.BatteryEstimator
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max

/** Simulated radio batteries: a lithium-ion cell charged at a constant current, then a constant voltage, then unplugged. */
class BatteryTest {
    private class Cell(var soc: Float, val ratePerHour: Float, val lift: Float = 0.2f) {
        var plugged = false; var sinceUnplugMin = 999f
        fun step(min: Float) {
            if (plugged) {
                val cv = BatteryEstimator.ocvVoltage(soc) + lift >= 4.2f
                soc = (soc + (if (cv) ratePerHour * max(0.05f, (100 - soc) / 30f) else ratePerHour) * min / 60f).coerceAtMost(100f)
            } else { soc -= 1.5f * min / 60f; sinceUnplugMin += min }
        }
        fun volts(): Float = if (plugged) minOf(4.2f, BatteryEstimator.ocvVoltage(soc) + lift)
            else BatteryEstimator.ocvVoltage(soc) + 0.15f * exp(-sinceUnplugMin / 6f)
    }

    private fun run(ext: Boolean, label: String) {
        val e = BatteryEstimator()
        val cell = Cell(30f, 14f)
        var t = 0L
        fun tick(n: Int) = repeat(n) { cell.step(1f); t += 60_000; e.add(t, cell.volts() + ((t / 60_000 % 3) - 1) * 0.004f, if (ext && cell.plugged) 101 else BatteryEstimator.ocvSoc(cell.volts()).toInt()) }
        tick(40)
        check("$label: on battery ≈ real charge", abs(e.state.percent!! - cell.soc) < 6)
        cell.plugged = true
        tick(180)
        val naive = BatteryEstimator.ocvSoc(cell.volts())
        check("$label: charging detected", e.state.charging)
        check("$label: while charging, estimate (${e.state.percent}) close to real (${cell.soc.toInt()}), voltage alone says ${naive.toInt()}",
            abs(e.state.percent!! - cell.soc) < 12 && abs(e.state.percent!! - cell.soc) < abs(naive - cell.soc))
        check("$label: time to full given (${e.state.minutesToFull} min)", (e.state.minutesToFull ?: 0) > 30)
        cell.plugged = false; cell.sinceUnplugMin = 0f
        tick(5)
        check("$label: just unplugged, no drop to the resting voltage yet (${e.state.percent} vs real ${cell.soc.toInt()})", abs(e.state.percent!! - cell.soc) < 14 && e.state.settling)
        tick(40)
        check("$label: settled ≈ real (${e.state.percent} vs ${cell.soc.toInt()})", abs(e.state.percent!! - cell.soc) < 6 && !e.state.charging)
        check("$label: learned a charge rate near the real 14 %/h (${e.learnedChargeRate})", e.learnedChargeRate in 7f..25f)
    }

    @org.junit.Test
    fun estimates() {
        fails = 0
        run(ext = true, label = "Meshtastic (plugged-in flag)")
        run(ext = false, label = "MeshCore (voltage only)")
        val full = BatteryEstimator(); var t = 0L
        repeat(120) { t += 60_000; full.add(t, 4.2f, 101) }
        check("Battery at the charger's limit for an hour reads full", full.state.full && full.state.percent == 100)
        val none = BatteryEstimator(); none.add(0, 5.0f, 101)
        check("No battery (5 V) is shown as plugged in", none.state.noBattery && none.state.percent == null)
        check("Settings round-trip", BatteryEstimator.parseSettings(BatteryEstimator.formatSettings(BatteryEstimator.Settings(BatteryEstimator.Hint.SOLAR, 3000, 500, 1.02f))) ==
            BatteryEstimator.Settings(BatteryEstimator.Hint.SOLAR, 3000, 500, 1.02f))
        val learned = BatteryEstimator("cr=12.5;dr=0.8")
        check("Learned values reload", learned.learnedChargeRate == 12.5f && learned.learnedDrainRate == 0.8f)
        println("ALL ${if (fails == 0) "PASSED" else "FAILED ($fails)"}")
        org.junit.Assert.assertEquals(0, fails)
    }
}
