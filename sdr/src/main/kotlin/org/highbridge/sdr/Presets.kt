// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.sdr

/** Places on the dial worth knowing, so people don't have to look them up. */
data class Preset(val name: String, val hz: Long, val demod: Demod)
data class PresetGroup(val name: String, val items: List<Preset>)

object Presets {
    /** NOAA Weather Radio and Weatheradio Canada. */
    val WEATHER = listOf(162_550_000L, 162_400_000L, 162_475_000L, 162_425_000L, 162_450_000L, 162_500_000L, 162_525_000L)
    /** The shared APRS frequency in each part of the world. */
    val APRS = listOf("North America" to 144_390_000L, "Europe" to 144_800_000L, "Australia" to 145_175_000L, "New Zealand" to 144_575_000L, "Japan" to 144_640_000L)
    val GROUPS = listOf(
        PresetGroup("Weather radio", WEATHER.map { Preset("%.3f MHz".format(java.util.Locale.ROOT, it / 1e6), it, Demod.NFM) }),
        PresetGroup("Aircraft voice", listOf(Preset("Emergency", 121_500_000, Demod.AM), Preset("Air to air (US)", 122_750_000, Demod.AM), Preset("Small airports (US)", 122_800_000, Demod.AM))),
        PresetGroup("Boats", listOf(Preset("Channel 16: calling and distress", 156_800_000, Demod.NFM), Preset("Channel 13: bridges and ships", 156_650_000, Demod.NFM), Preset("Channel 22A: US Coast Guard", 157_100_000, Demod.NFM))),
        PresetGroup("Walkie-talkies", listOf(Preset("FRS/GMRS 1", 462_562_500, Demod.NFM), Preset("FRS/GMRS 20", 462_675_000, Demod.NFM), Preset("PMR446 1 (Europe)", 446_006_250, Demod.NFM), Preset("CB 19", 27_185_000, Demod.AM))),
        PresetGroup("Ham radio", listOf(Preset("2 m calling (Americas)", 146_520_000, Demod.NFM), Preset("70 cm calling (Americas)", 446_000_000, Demod.NFM), Preset("2 m calling (Europe)", 145_500_000, Demod.NFM), Preset("Space station voice", 145_800_000, Demod.NFM), Preset("20 m voice", 14_230_000, Demod.USB), Preset("40 m voice", 7_200_000, Demod.LSB), Preset("40 m Morse", 7_030_000, Demod.CW))),
        PresetGroup("Shortwave", listOf(Preset("WWV time signal", 10_000_000, Demod.AM), Preset("WWV time signal", 5_000_000, Demod.AM), Preset("CHU Canada time signal", 7_850_000, Demod.USB))),
        PresetGroup("FM radio", listOf(Preset("Middle of the band", 98_100_000, Demod.WFM))),
    )
    /** Ranges to scan: name, from, to, step, how to listen. */
    class Range(val name: String, val from: Long, val to: Long, val step: Int, val demod: Demod) { fun channels() = (from..to step step.toLong()).toList() }
    val SCANS = listOf(
        Range("Aircraft voice", 118_000_000, 136_975_000, 25_000, Demod.AM), Range("Boats", 156_050_000, 157_425_000, 25_000, Demod.NFM),
        Range("FRS and GMRS (US)", 462_550_000, 462_725_000, 12_500, Demod.NFM), Range("PMR446 (Europe)", 446_006_250, 446_193_750, 12_500, Demod.NFM),
        Range("Ham 2 m repeaters (US)", 145_110_000, 147_390_000, 15_000, Demod.NFM), Range("Ham 70 cm repeaters (US)", 442_000_000, 444_975_000, 25_000, Demod.NFM),
        Range("Weather radio", 162_400_000, 162_550_000, 25_000, Demod.NFM), Range("CB", 26_965_000, 27_405_000, 10_000, Demod.AM),
    )
}
