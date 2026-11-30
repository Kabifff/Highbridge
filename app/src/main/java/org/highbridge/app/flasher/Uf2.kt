// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.flasher

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** UF2 file checks, shared by the Android and Windows apps. */
object Uf2 {
    data class Info(val blocks: Int, val familyId: Long?, val bytes: Int)

    /** Checks the UF2 magic numbers on every 512-byte block. */
    fun validate(data: ByteArray): Info {
        require(data.size >= 512 && data.size % 512 == 0) { "Not a UF2 file (size must be a multiple of 512)" }
        var family: Long? = null
        val bb = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until data.size / 512) {
            val o = i * 512
            require(bb.getInt(o) == 0x0A324655 && bb.getInt(o + 4) == 0x9E5D5157.toInt() && bb.getInt(o + 508) == 0x0AB16F30) { "Block $i isn't valid UF2" }
            val flags = bb.getInt(o + 8)
            if (flags and 0x2000 != 0) family = bb.getInt(o + 28).toLong() and 0xFFFFFFFFL
        }
        return Info(data.size / 512, family, data.size)
    }

    fun familyName(id: Long?): String = when (id) {
        0xADA52840L -> "nRF52840"
        0x621E937AL -> "nRF52833"
        0xE48BFF56L -> "RP2040"
        0xC47E5767L -> "ESP32-S3"
        0xBFDD4EEEL -> "ESP32-S2"
        null -> "unknown"
        else -> "0x%08X".format(id)
    }
}
