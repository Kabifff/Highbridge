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

    private interface Kernel32 : Library { fun GetSystemPowerStatus(status: SystemPowerStatus): Boolean }

    private val k32: Kernel32? by lazy {
        if (!System.getProperty("os.name", "").startsWith("Windows")) null
        else runCatching { Native.load("kernel32", Kernel32::class.java) }.getOrNull()
    }

    /** Null when it can't be read (not Windows). */
    fun read(): Status? {
        val k = k32 ?: return null
        val s = SystemPowerStatus()
        if (!runCatching { k.GetSystemPowerStatus(s) }.getOrDefault(false)) return null
        val flag = s.BatteryFlag.toInt() and 0xFF
        val hasBattery = flag != 128 && flag != 255
        return Status(onBattery = (s.ACLineStatus.toInt() and 0xFF) == 0, saverOn = s.SystemStatusFlag.toInt() == 1,
            batteryPct = (s.BatteryLifePercent.toInt() and 0xFF).takeIf { it <= 100 }, hasBattery = hasBattery)
    }
}
