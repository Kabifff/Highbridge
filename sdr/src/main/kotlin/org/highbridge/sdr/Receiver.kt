// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.sdr

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sqrt

/** How to turn a signal into sound. [width] is the usual channel width in Hz; [step] the usual tuning step. */
enum class Demod(val label: String, val width: Int, val widths: List<Int>, val step: Int) {
    WFM("FM radio", 200_000, listOf(120_000, 160_000, 200_000), 100_000),
    NFM("FM", 12_500, listOf(8_000, 12_500, 16_000, 25_000), 12_500),
    AM("AM", 8_000, listOf(5_000, 8_000, 10_000, 20_000), 5_000),
    USB("USB", 2_700, listOf(1_800, 2_400, 2_700, 3_500), 100),
    LSB("LSB", 2_700, listOf(1_800, 2_400, 2_700, 3_500), 100),
    CW("CW", 500, listOf(250, 500, 1_000), 10),
}

/** One listening channel: picks a signal out of the band and turns it into 48 kHz sound. */
class Receiver(private val rate: Int, val demod: Demod, val width: Int = demod.width, europeanFm: Boolean = false) {
    private val mixer = Mixer(rate)
    private val first: ComplexFir? = if (rate == MID) null else {
        val (pass, stop) = if (demod == Demod.WFM) 100_000.0 to 140_000.0 else 24_000.0 to 200_000.0
        ComplexFir(Filters.lowPass((pass + stop) / 2 / rate, (stop - pass) / rate), rate / MID)
    }
    private val second: ComplexFir? = if (demod == Demod.WFM) null else ComplexFir(Filters.lowPass(23_000.0 / MID, 20_000.0 / MID), MID / AUDIO)
    private val channel: ComplexFir = when (demod) {
        Demod.WFM -> ComplexFir(Filters.lowPass(width / 2.0 / MID, 30_000.0 / MID))
        Demod.NFM, Demod.AM -> ComplexFir(Filters.lowPass((width / 2.0).coerceAtMost(20_000.0) / AUDIO, 2_500.0 / AUDIO))
        // Sidebands: from 150 Hz up to the width, on the right side of the carrier.
        Demod.USB, Demod.LSB -> ComplexFir(Filters.lowPass((width - 150) / 2.0 / AUDIO, 300.0 / AUDIO), 1,
            (width + 150) / 2.0 / AUDIO * (if (demod == Demod.USB) 1 else -1))
        Demod.CW -> ComplexFir(Filters.lowPass(width / 2.0 / AUDIO, 250.0 / AUDIO))
    }
    private val fm = if (demod == Demod.WFM) Discriminator(MID, 75_000.0) else Discriminator(AUDIO, width * 0.4)
    private val audioFir = when (demod) {
        Demod.WFM -> RealFir(Filters.lowPass(15_000.0 / MID, 4_000.0 / MID), MID / AUDIO)
        else -> RealFir(Filters.lowPass((if (demod == Demod.AM) width / 2.0 else 3_400.0).coerceIn(2_000.0, 9_000.0) / AUDIO, 800.0 / AUDIO))
    }
    private val beat = Mixer(AUDIO).apply { hz = -CW_PITCH }
    private val deemph = 1 - exp(-1.0 / (AUDIO * (if (demod == Demod.WFM) (if (europeanFm) 50e-6 else 75e-6) else 150e-6))).toFloat()
    private var de = 0f
    private var hpIn = 0f; private var hpOut = 0f
    private var carrier = 0f; private var agc = 0.01f
    private var open = false; private var hang = 0
    private var fade = 0f

    /** Distance of the signal from the center of the band, in Hz. */
    var offset: Double
        get() = mixer.hz
        set(v) { mixer.hz = v }
    /** Sound is muted below this level (dB below full scale). Null keeps it open. */
    @Volatile var squelch: Float? = null
    /** Strength of the signal in the channel, dB below full scale. */
    @Volatile var level = -140f; private set
    val isOpen get() = open
    /** FM sound before any filtering or squelch, which is what the APRS and alert decoders want. */
    var onRaw: ((FloatArray, Int) -> Unit)? = null
    private var audio = FloatArray(0)

    fun process(iq: FloatArray, len: Int, onAudio: (FloatArray, Int) -> Unit) {
        var x = mixer.process(iq, len); var n = len
        first?.let { n = it.process(x, n); x = it.out }
        second?.let { n = it.process(x, n); x = it.out }
        n = channel.process(x, n); x = channel.out
        if (n == 0) return
        var p = 0f
        for (i in 0 until n) p += x[i] * x[i]
        level = db(p / (n / 2))
        val limit = squelch
        val hangSamples = if (demod == Demod.WFM) MID / 5 else AUDIO / 5
        when {
            limit == null || level >= limit -> { open = true; hang = hangSamples }
            level >= limit - 2 && open -> hang = hangSamples
            else -> { hang -= n / 2; if (hang <= 0) open = false }
        }
        val m: Int; val src: FloatArray
        when (demod) {
            Demod.WFM, Demod.NFM -> {
                m = fm.process(x, n); src = fm.out
                if (demod == Demod.NFM) onRaw?.invoke(src, m)
            }
            Demod.AM -> {
                m = n / 2; if (audio.size < m) audio = FloatArray(m); src = audio
                for (k in 0 until m) {
                    val a = sqrt(x[2 * k] * x[2 * k] + x[2 * k + 1] * x[2 * k + 1])
                    carrier += (a - carrier) * (if (carrier == 0f) 1f else 0.0005f)
                    src[k] = (a / max(carrier, 1e-6f) - 1f) * 0.7f
                }
            }
            else -> {
                m = n / 2; if (audio.size < m) audio = FloatArray(m); src = audio
                val y = if (demod == Demod.CW) beat.process(x, n) else x
                for (k in 0 until m) {
                    val v = y[2 * k]
                    val a = abs(v)
                    agc += (a - agc) * (if (a > agc) 0.02f else 0.00004f)      // quick to turn down, slow to turn up
                    src[k] = v / max(agc, 1e-5f) * 0.3f
                }
            }
        }
        val c = audioFir.process(src, m); val out = audioFir.out
        val target = if (open) 1f else 0f
        for (k in 0 until c) {
            var v = out[k]
            if (demod == Demod.WFM || demod == Demod.NFM) { de += deemph * (v - de); v = de }
            // Takes out the low tones many repeaters send under the voice, and any tuning offset.
            hpOut = HP * (hpOut + v - hpIn); hpIn = v
            fade += (target - fade) * 0.01f                                     // no click as the squelch opens or closes
            out[k] = ((if (demod == Demod.WFM) v else if (demod == Demod.NFM) hpOut * 1.6f else hpOut) * fade).coerceIn(-1f, 1f)
        }
        onAudio(out, c)
    }

    companion object {
        const val AUDIO = 48_000
        const val MID = 240_000
        const val CW_PITCH = 700.0
        private const val HP = 0.965f
    }
}
