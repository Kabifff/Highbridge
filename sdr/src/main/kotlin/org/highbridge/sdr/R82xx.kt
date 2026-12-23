// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
// Ported to Kotlin from librtlsdr's tuner_r82xx.c (GPL-2.0-or-later):
// Copyright (C) 2013 Mauro Carvalho Chehab, Copyright (C) 2013 Steve Markgraf, and the RTL-SDR Blog V4 changes.
package org.highbridge.sdr

/** The Rafael Micro R820T/R860 (RTL-SDR V3, V4 Lite) and R828D (V4) tuner chips. */
internal class R82xx(private val dev: Rtl2832, private val i2c: Int, private val isR828D: Boolean) {
    var xtal = 0L
    private val regs = IntArray(NUM_REGS)
    private var intFreq = 0L
    private var filCalCode = 0
    private var input = 0
    private var hasLock = false
    private var initDone = false

    /** Thrown inside a tuning step that failed, like the negative return codes of the C driver. */
    private class Failed : Exception() { override fun fillInStackTrace(): Throwable = this }

    private inline fun step(block: () -> Unit): Boolean = try { block(); true } catch (_: Failed) { false }

    private fun write(reg: Int, vals: IntArray) {
        val r = reg - SHADOW_START
        // Setting a register to what it already holds is slow and pointless.
        if (vals.indices.all { regs[r + it] == vals[it] }) return
        vals.copyInto(regs, r)
        var pos = 0
        while (pos < vals.size) {
            val size = minOf(vals.size - pos, MAX_I2C - 1)
            val buf = ByteArray(size + 1)
            buf[0] = (reg + pos).toByte()
            for (i in 0 until size) buf[i + 1] = vals[pos + i].toByte()
            if (dev.i2cWrite(i2c, buf) != size + 1) throw Failed()
            pos += size
        }
    }
    private fun write(reg: Int, v: Int) = write(reg, intArrayOf(v and 0xFF))
    private fun mask(reg: Int, v: Int, mask: Int) = write(reg, (regs[reg - SHADOW_START] and mask.inv() and 0xFF) or (v and mask))

    private fun read(len: Int): IntArray {
        if (dev.i2cWrite(i2c, byteArrayOf(0)) != 1) throw Failed()
        val p = ByteArray(len)
        if (dev.i2cRead(i2c, p) != len) throw Failed()
        return IntArray(len) { Integer.reverse(p[it].toInt() and 0xFF) ushr 24 }
    }

    private fun setMux(hz: Long) {
        val mhz = hz / 1_000_000
        val r = RANGES.last { it[0] <= mhz }
        mask(0x17, r[1], 0x08)      // open drain
        mask(0x1a, r[2], 0xc3)      // RF mux, polyphase mux
        write(0x1b, r[3])           // tracking filter band
        mask(0x10, 0x00, 0x0b)      // crystal capacitor: high drive, 0 pF
        mask(0x08, 0x00, 0x3f)
        mask(0x09, 0x00, 0x3f)
    }

    private fun setPll(hz: Long) {
        val khz = (hz + 500) / 1000
        mask(0x1a, 0x00, 0x0c)      // PLL autotune 128 kHz
        val r = regs.copyOfRange(0x10 - SHADOW_START, 0x17 - SHADOW_START)
        fun m(i: Int, v: Int, mask: Int) { r[i] = (r[i] and mask.inv() and 0xFF) or (v and mask) }
        m(0, 0, 0x10)
        m(2, 0x80, 0xe0)            // VCO current
        var mixDiv = 2; var divNum = 0
        while (mixDiv <= 64) {
            if (khz * mixDiv in VCO_MIN until VCO_MIN * 2) {
                var d = mixDiv
                while (d > 2) { d = d shr 1; divNum++ }
                break
            }
            mixDiv = mixDiv shl 1
        }
        val data = read(5)
        val powerRef = if (isR828D || dev.isV4Lite) 1 else 2
        val fine = (data[4] and 0x30) shr 4
        if (fine > powerRef) divNum-- else if (fine < powerRef) divNum++
        m(0, divNum shl 5, 0xe0)

        val vcoDiv = (xtal + 65536L * hz * mixDiv) / (2 * xtal)
        val nint = (vcoDiv / 65536).toInt() and 0xFF
        val sdm = (vcoDiv % 65536).toInt()
        if (nint > 128 / powerRef - 1) throw Failed()
        val ni = ((nint - 13) / 4) and 0xFF
        val si = (nint - 4 * ni - 13) and 0xFF
        r[4] = (ni + (si shl 6)) and 0xFF
        m(2, if (sdm == 0) 0x08 else 0x00, 0x08)
        r[5] = sdm and 0xFF; r[6] = sdm shr 8
        write(0x10, r)

        var locked = false
        for (i in 0 until 2) {
            locked = read(3)[2] and 0x40 != 0
            if (locked) break
            if (i == 0) mask(0x12, 0x60, 0xe0)   // didn't lock: more VCO current
        }
        hasLock = locked
        if (locked) mask(0x1a, 0x08, 0x08)       // PLL autotune 8 kHz
    }

    private fun setTvStandard() {
        INIT.copyInto(regs)
        mask(0x0c, 0x00, 0x0f)
        mask(0x13, 49, 0x3f)
        mask(0x1d, 0x00, 0x38)
        intFreq = 3_570_000
        for (i in 0 until 2) {                   // calibrate the channel filter
            mask(0x0b, 0x6b, 0x60)
            mask(0x0f, 0x04, 0x04)
            mask(0x10, 0x00, 0x03)
            setPll(56_000_000)
            if (!hasLock) return
            mask(0x0b, 0x10, 0x10)
            mask(0x0b, 0x00, 0x10)
            mask(0x0f, 0x00, 0x04)
            filCalCode = read(5)[4] and 0x0f
            if (filCalCode != 0 && filCalCode != 0x0f) break
        }
        if (filCalCode == 0x0f) filCalCode = 0
        mask(0x0a, 0x10 or filCalCode, 0x1f)
        mask(0x0b, 0x6b, 0xef)
        mask(0x07, 0x00, 0x80)
        mask(0x06, 0x10, 0x30)
        mask(0x1e, 0x60, 0x60)
        mask(0x05, 0x01, 0x80)
        mask(0x1f, 0x00, 0x80)
        mask(0x0f, 0x00, 0x80)
        mask(0x19, 0x60, 0x60)
    }

    private fun systemSetup() {
        mask(0x1d, 0xe5, 0xc7)
        mask(0x1c, 0x24, 0xf8)
        write(0x0d, 0x53)
        write(0x0e, 0x75)
        input = 0
        mask(0x05, 0x00, 0x60)
        mask(0x06, 0x00, 0x08)
        mask(0x11, 0x38, 0x38)
        mask(0x17, 0x30, 0x30)
        mask(0x0a, 0x40, 0x60)
        mask(0x1d, 0x00, 0x38)
        mask(0x1c, 0x00, 0x04)
        mask(0x06, 0x00, 0x40)
        mask(0x1a, 0x30, 0x30)
        mask(0x1d, 0x18, 0x38)
        mask(0x1c, 0x24, 0x04)
        mask(0x1e, 14, 0x1f)
        mask(0x1a, 0x20, 0x30)
    }

    fun init(): Boolean = step {
        regs.fill(0)
        // Like the C driver, a failure here shows up in the next step rather than ending it.
        step { write(SHADOW_START, INIT) }
        setTvStandard()
        systemSetup()
        initDone = true
    }

    fun standby(): Boolean = !initDone || step {
        for ((r, v) in STANDBY) write(r, v)
    }

    /** Fixed gain in tenths of a dB, or automatic when null. */
    fun setGain(tenths: Int?): Boolean = step {
        if (tenths != null) {
            mask(0x05, 0x10, 0x10)
            mask(0x07, 0x00, 0x10)
            read(4)
            mask(0x0c, 0x08, 0x9f)
            var total = 0; var lna = 0; var mix = 0
            for (i in 0 until 15) {
                if (total >= tenths) break
                total += LNA_STEPS[++lna]
                if (total >= tenths) break
                total += MIXER_STEPS[++mix]
            }
            mask(0x05, lna, 0x0f)
            mask(0x07, mix, 0x0f)
        } else {
            mask(0x05, 0x00, 0x10)
            mask(0x07, 0x10, 0x10)
            mask(0x0c, 0x0b, 0x9f)
        }
    }

    /** Sets the filter and returns the intermediate frequency it needs, or null if it failed. */
    fun setBandwidth(hz: Int): Long? {
        var bw = hz
        val a: Int; var b: Int
        when {
            bw > 7_000_000 -> { a = 0x10; b = 0x0b; intFreq = 4_570_000 }
            bw > 6_000_000 -> { a = 0x10; b = 0x2a; intFreq = 4_570_000 }
            bw > LOW_PASS[0] + HP1 + HP2 -> { a = 0x10; b = 0x6b; intFreq = 3_570_000 }
            else -> {
                a = 0x00; b = 0x80; intFreq = 2_300_000
                var real = 0
                if (bw > LOW_PASS[0] + HP1) { bw -= HP2; intFreq += HP2; real += HP2 } else b = b or 0x20
                if (bw > LOW_PASS[0]) { bw -= HP1; intFreq += HP1; real += HP1 } else b = b or 0x40
                val i = (LOW_PASS.indexOfFirst { bw > it }.let { if (it < 0) LOW_PASS.size else it }) - 1
                b = b or (15 - i)
                real += LOW_PASS[i.coerceAtLeast(0)]
                intFreq -= real / 2
            }
        }
        return if (step { mask(0x0a, a, 0x10); mask(0x0b, b, 0xef) }) intFreq else null
    }

    fun setFrequency(hz: Long): Boolean = step {
        val v4 = dev.isV4; val lite = dev.isV4Lite
        // The V4 and V4 Lite move shortwave up by 28.8 MHz before the tuner.
        val lo = (if ((v4 || lite) && hz < HF_LIMIT) hz + HF_LIMIT else hz) + intFreq
        setMux(lo)
        setPll(lo)
        if (!hasLock) return@step
        if (v4 || lite) {
            if (v4) {   // broadcast notch filters: off only while listening inside them
                val inNotch = hz <= 2_200_000 || hz in 85_000_000..112_000_000 || hz in 172_000_000..242_000_000
                mask(0x17, if (inNotch) 0x00 else 0x08, 0x08)
            }
            val band = if (hz <= HF_LIMIT) HF else if (v4 && hz < 250_000_000) VHF else UHF
            if (band == HF) { mask(0x1a, 0x40, 0xc3); write(0x1b, 0x00) }   // the tracking filter only loses signal here
            if (band != input) {
                input = band
                if (v4) mask(0x06, if (band == HF) 0x08 else 0x00, 0x08)
                dev.setGpio(5, band != HF)                                  // upconverter switch on newer batches
                mask(0x05, if (band == (if (v4) VHF else HF)) 0x40 else 0x00, 0x40)
                mask(0x05, if (band == UHF) 0x00 else 0x20, 0x20)
            }
        } else {
            val cable = if (hz > 345_000_000) 0x00 else 0x60
            if (isR828D && cable != input) { input = cable; mask(0x05, cable, 0x60) }
        }
    }

    private companion object {
        const val SHADOW_START = 5; const val NUM_REGS = 30; const val MAX_I2C = 8
        const val VCO_MIN = 1_770_000L
        const val HF_LIMIT = 28_800_000L
        const val HF = 1; const val VHF = 2; const val UHF = 3
        const val HP1 = 350_000; const val HP2 = 380_000
        val INIT = intArrayOf(0x83, 0x32, 0x75, 0xc0, 0x40, 0xd6, 0x6c, 0xf5, 0x63, 0x75, 0x68, 0x6c, 0x83, 0x80, 0x00,
            0x0f, 0x00, 0xc0, 0x30, 0x48, 0xcc, 0x60, 0x00, 0x54, 0xae, 0x4a, 0xc0) + IntArray(3)
        /** From MHz, open drain, RF mux, tracking filter. */
        val RANGES = arrayOf(
            intArrayOf(0, 0x08, 0x02, 0xdf), intArrayOf(50, 0x08, 0x02, 0xbe), intArrayOf(55, 0x08, 0x02, 0x8b),
            intArrayOf(60, 0x08, 0x02, 0x7b), intArrayOf(65, 0x08, 0x02, 0x69), intArrayOf(70, 0x08, 0x02, 0x58),
            intArrayOf(75, 0x00, 0x02, 0x44), intArrayOf(90, 0x00, 0x02, 0x34), intArrayOf(110, 0x00, 0x02, 0x24),
            intArrayOf(140, 0x00, 0x02, 0x14), intArrayOf(180, 0x00, 0x02, 0x13), intArrayOf(250, 0x00, 0x02, 0x11),
            intArrayOf(280, 0x00, 0x02, 0x00), intArrayOf(310, 0x00, 0x41, 0x00), intArrayOf(588, 0x00, 0x40, 0x00))
        val LNA_STEPS = intArrayOf(0, 9, 13, 40, 38, 13, 31, 22, 26, 31, 26, 14, 19, 5, 35, 13)
        val MIXER_STEPS = intArrayOf(0, 5, 10, 10, 19, 9, 10, 25, 17, 10, 8, 16, 13, 6, 3, -8)
        val LOW_PASS = intArrayOf(1_700_000, 1_600_000, 1_550_000, 1_450_000, 1_200_000, 900_000, 700_000, 550_000, 450_000, 350_000)
        val STANDBY = listOf(0x06 to 0xb1, 0x05 to 0xa0, 0x07 to 0x3a, 0x08 to 0x40, 0x09 to 0xc0, 0x0a to 0x36,
            0x0c to 0x35, 0x0f to 0x68, 0x11 to 0x03, 0x17 to 0xf4, 0x19 to 0x0c)
    }
}
