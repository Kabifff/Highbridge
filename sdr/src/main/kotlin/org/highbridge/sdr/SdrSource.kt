// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.sdr

import java.io.IOException

/** What a receiver can do, so the screens only offer what works on it. */
data class SdrInfo(
    val name: String,
    /** Frequencies it can tune, in Hz. */
    val range: LongRange,
    /** Sample rates to use, lowest first. All are multiples of 240 kHz except [adsbRate]. */
    val rates: List<Int>,
    /** Tuner gain steps in tenths of a dB; empty means automatic only. */
    val gains: List<Int>,
    val biasTee: Boolean = false,
    /** Shortwave needs direct sampling (the RTL-SDR V3; the V4 has an upconverter and doesn't need it). */
    val directSamplingBelow: Long = 0,
    val adsbRate: Int = 2_000_000,
)

/**
 * One receiver. Everything above this (spectrum, audio, decoders) works on any radio that implements it, so adding
 * another SDR means writing one of these. Samples arrive as interleaved I and Q floats between -1 and 1.
 */
interface SdrSource {
    val info: SdrInfo
    fun setFrequency(hz: Long)
    /** Sets the rate and returns the one actually used. */
    fun setSampleRate(hz: Int): Int
    /** Tuner gain in tenths of a dB, or null for automatic. */
    fun setGain(tenthsDb: Int?)
    fun setPpm(ppm: Int) {}
    /** Powers an amplifier or active antenna through the antenna socket. */
    fun setBiasTee(on: Boolean) {}
    /** Delivers samples on the calling thread until [stop]. The array is reused between calls. */
    @Throws(IOException::class)
    fun run(onSamples: (iq: FloatArray, length: Int) -> Unit)
    fun stop()
    fun close()
}

/** Turns the RTL-SDR's unsigned bytes into floats. */
internal val U8_TO_FLOAT = FloatArray(256) { (it - 127.4f) / 128f }
internal fun u8ToFloat(src: ByteArray, len: Int, out: FloatArray) { for (i in 0 until len) out[i] = U8_TO_FLOAT[src[i].toInt() and 0xFF] }
