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
    /** True when [gains] are plain steps (ten apart) because the maker gives no dB figures. */
    val gainSteps: Boolean = false,
    /** What the antenna socket gets when [biasTee] is on. */
    val biasVolts: Float = 4.5f,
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

/** The USB calls the drivers need. Android provides them on the phone; the tests provide a recording. */
interface UsbLink {
    /** The strings stored in the receiver ("RTLSDRBlog", "Blog V4"). They're how a V4 is told from other R828D dongles. */
    val manufacturer: String
    val product: String
    /** A USB control transfer: the number of bytes moved, or negative if it failed. */
    fun control(requestType: Int, value: Int, index: Int, data: ByteArray, request: Int = 0): Int
    /** Delivers what the receiver streams until [stopStream]. The array is reused. */
    @Throws(IOException::class)
    fun stream(onData: (ByteArray, Int) -> Unit)
    fun stopStream()
    fun close()
}

/** The USB receivers with a built-in driver, by vendor and product id. */
enum class SdrKind(vararg val ids: Pair<Int, Int>) {
    /** Realtek's own ids, which the RTL-SDR Blog dongles use. */
    RTL(0x0bda to 0x2838, 0x0bda to 0x2832),
    /** HackRF One and Pro, Jawbreaker and rad1o. A PortaPack is one of these once it's in HackRF mode. */
    HACKRF(0x1d50 to 0x6089, 0x1d50 to 0x604b, 0x1d50 to 0xcc15),
    /** Airspy R2 and Mini. The HF+ is a different design. */
    AIRSPY(0x1d50 to 0x60a1),
    /** A HackRF running the PortaPack Mayhem firmware on its own. It has to be put in HackRF mode first: see [PortaPack]. */
    PORTAPACK(0x1d50 to 0x6018);

    fun open(usb: UsbLink): SdrSource = when (this) {
        RTL -> Rtl2832(usb)
        HACKRF -> HackRf(usb)
        AIRSPY -> Airspy(usb)
        PORTAPACK -> throw IOException("The PortaPack didn't switch to HackRF mode. Choose HackRF on its own menu, then try again.")
    }

    companion object {
        /** Debugging probes share the PortaPack's id, so its name has to match too. */
        fun of(vendor: Int, product: Int, name: String?): SdrKind? = entries.firstOrNull { (vendor to product) in it.ids }
            ?.takeIf { it != PORTAPACK || name.orEmpty().contains("PortaPack", ignoreCase = true) }
    }
}

/** What to send a PortaPack's USB serial port so it becomes an ordinary HackRF. It then disconnects and comes back as one. */
object PortaPack {
    /** The serial port starts listening once a program "opens" it: request type, request, value, index. */
    val OPEN = intArrayOf(0x21, 0x22, 0x03, 0)
    /** An empty line first, in case something half-typed is waiting. */
    val HACKRF_MODE = "\r\nhackrf\r\n".toByteArray()
}

/** Turns the RTL-SDR's unsigned bytes into floats. */
internal val U8_TO_FLOAT = FloatArray(256) { (it - 127.4f) / 128f }
internal fun u8ToFloat(src: ByteArray, len: Int, out: FloatArray) { for (i in 0 until len) out[i] = U8_TO_FLOAT[src[i].toInt() and 0xFF] }
