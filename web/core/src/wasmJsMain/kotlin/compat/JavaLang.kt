// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package java.lang

object Float {
    fun intBitsToFloat(bits: Int): kotlin.Float = kotlin.Float.fromBits(bits)
    fun floatToIntBits(f: kotlin.Float): Int = f.toBits()
    fun floatToRawIntBits(f: kotlin.Float): Int = f.toRawBits()
}

object Double {
    fun longBitsToDouble(bits: Long): kotlin.Double = kotlin.Double.fromBits(bits)
    fun doubleToLongBits(d: kotlin.Double): Long = d.toBits()
}
