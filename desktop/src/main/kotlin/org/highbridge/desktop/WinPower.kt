// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Structure

/** Whether this PC runs on battery and whether Windows' battery saver (energy saver) is on, from GetSystemPowerStatus. */
object WinPower {
    data class Status(val onBattery: Boolean, val saverOn: Boolean, val batteryPct: Int?, val hasBattery: Boolean)

    @Suppress("PropertyName")
    @Structure.FieldOrder("ACLineStatus", "BatteryFlag", "BatteryLifePercent", "SystemStatusFlag", "BatteryLifeTime", "BatteryFullLifeTime")
    class SystemPowerStatus : Structure() {
        @JvmField var ACLineStatus: Byte = 0
        @JvmField var BatteryFlag: Byte = 0
        @JvmField var BatteryLifePercent: Byte = 0
        @JvmField var SystemStatusFlag: Byte = 0
        @JvmField var BatteryLifeTime: Int = 0
        @JvmField var BatteryFullLifeTime: Int = 0
    }

    private interface Kernel32 : Library {
        fun GetSystemPowerStatus(status: SystemPowerStatus): Boolean
        fun SetThreadExecutionState(flags: Int): Int
    }

    /** Acquire and release from the same Compose UI thread. */
    fun keepDisplayOn(): AutoCloseable? = runCatching {
        val kernel = k32
        when {
            kernel != null -> {
                val previous = kernel.SetThreadExecutionState(Int.MIN_VALUE or 3)
                check(previous != 0)
                AutoCloseable { kernel.SetThreadExecutionState(previous or Int.MIN_VALUE) }
            }
            Install.isMacOS -> {
                val child = ProcessBuilder("/usr/bin/caffeinate", "-di", "-w", ProcessHandle.current().pid().toString()).start()
                AutoCloseable { child.destroy() }
            }
            else -> null
        }
    }.getOrNull()

    private val k32: Kernel32? by lazy {
        if (!System.getProperty("os.name", "").startsWith("Windows")) null
        else runCatching { Native.load("kernel32", Kernel32::class.java) }.getOrNull()
    }

    private fun readMacPower(): Status? = runCatching {
        val process = ProcessBuilder("/usr/bin/pmset", "-g", "batt").redirectErrorStream(true).start()
        if (!process.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)) {
            process.destroyForcibly()
            return null
        }
        if (process.exitValue() != 0) return null
        val output = process.inputStream.bufferedReader().use { it.readText() }
        val source = output.lineSequence().firstOrNull().orEmpty()
        val onBattery = source.contains("Battery Power")
        if (!onBattery && !source.contains("AC Power")) return null
        val percentage = Regex("(\\d{1,3})%").find(output)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 0..100 }
        Status(onBattery, false, percentage, percentage != null)
    }.getOrNull()

    /** Null when the operating system does not expose a readable power status. */
    fun read(): Status? {
        if (Install.isMacOS) return readMacPower()
        val k = k32 ?: return null
        val s = SystemPowerStatus()
        if (!runCatching { k.GetSystemPowerStatus(s) }.getOrDefault(false)) return null
        val flag = s.BatteryFlag.toInt() and 0xFF
        val hasBattery = flag != 128 && flag != 255
        return Status(onBattery = (s.ACLineStatus.toInt() and 0xFF) == 0, saverOn = s.SystemStatusFlag.toInt() == 1,
            batteryPct = (s.BatteryLifePercent.toInt() and 0xFF).takeIf { it <= 100 }, hasBattery = hasBattery)
    }
}
