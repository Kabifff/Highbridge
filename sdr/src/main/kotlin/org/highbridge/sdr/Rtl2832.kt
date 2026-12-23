// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
// Ported to Kotlin from librtlsdr's librtlsdr.c (GPL-2.0-or-later):
// Copyright (C) 2012-2013 Steve Markgraf, Copyright (C) 2012 Dimitri Stolnikov, and the RTL-SDR Blog V4 changes.
package org.highbridge.sdr

import java.io.IOException

/** The USB calls the driver needs. Android provides them on the phone; the tests provide a recording. */
interface UsbLink {
    /** The strings stored in the dongle ("RTLSDRBlog", "Blog V4"). They're how a V4 is told from other R828D dongles. */
    val manufacturer: String
    val product: String
    /** A USB control transfer: the number of bytes moved, or negative if it failed. */
    fun control(requestType: Int, value: Int, index: Int, data: ByteArray): Int
    /** Delivers what the dongle streams until [stopStream]. The array is reused. */
    @Throws(IOException::class)
    fun stream(onData: (ByteArray, Int) -> Unit)
    fun stopStream()
    fun close()
}

/** RTL-SDR dongles: the RTL2832U chip with an R820T, R860 or R828D tuner. Covers the RTL-SDR Blog V3, V4 and V4 Lite. */
class Rtl2832(private val usb: UsbLink) : SdrSource {
    internal val isV4 = usb.manufacturer == "RTLSDRBlog" && usb.product == "Blog V4"
    internal val isV4Lite = usb.manufacturer == "RTLSDRBlog" && usb.product == "Blog V4L"
    private val tuner: R82xx
    private var tunerXtal = XTAL
    private var rate = 0L
    private var freq = 0L
    private var ppm = 0
    private var directSampling = 0
    private var gain: Int? = null

    override val info: SdrInfo

    init {
        if (writeReg(USBB, 0x2000, 0x09, 1) < 0) throw IOException("The dongle isn't answering. Unplug it, plug it back in and try again.")
        initBaseband()
        i2cRepeater(true)
        // The same probing order as the C driver, so other tuners are recognized (and refused) instead of misdriven.
        val other = when {
            i2cReadReg(0xc8, 0x02) == 0x40 -> "Elonics E4000"
            i2cReadReg(0xc6, 0x00) == 0xa3 -> "Fitipower FC0013"
            else -> null
        }
        val r828d: Boolean
        if (other != null) throw IOException("This dongle has a $other tuner, which isn't supported yet.")
        else if (i2cReadReg(I2C_R820T, 0) == 0x69) r828d = false
        else if (i2cReadReg(I2C_R828D, 0) == 0x69) r828d = true
        else throw IOException("No supported tuner found in this dongle.")
        // Other R828D dongles have a 16 MHz crystal; the V4 shares the 28.8 MHz one.
        if (r828d && !isV4) tunerXtal = 16_000_000
        tuner = R82xx(this, if (r828d) I2C_R828D else I2C_R820T, r828d)
        demodWrite(1, 0xb1, 0x1a, 1)
        demodWrite(0, 0x08, 0x4d, 1)
        setIfFreq(3_570_000)
        demodWrite(1, 0x15, 0x01, 1)
        initTuner()
        i2cRepeater(false)
        val name = when {
            isV4 -> "RTL-SDR Blog V4"
            isV4Lite -> "RTL-SDR Blog V4 Lite"
            usb.manufacturer == "RTLSDRBlog" -> "RTL-SDR ${usb.product}".trim()
            else -> "RTL-SDR (${if (r828d) "R828D" else "R820T"})"
        }
        val upconverter = isV4 || isV4Lite
        info = SdrInfo(name, 500_000L..1_766_000_000L, listOf(240_000, 960_000, 1_920_000, 2_400_000), GAINS,
            biasTee = true, directSamplingBelow = if (upconverter) 0 else HF_TOP)
    }

    private fun corrected(hz: Long) = (hz * (1.0 + ppm / 1e6)).toLong()
    private fun initTuner(): Boolean { tuner.xtal = corrected(tunerXtal); return tuner.init() }

    // ---- registers ----

    private fun writeReg(block: Int, addr: Int, v: Int, len: Int): Int = usb.control(OUT, addr, (block shl 8) or 0x10, bytes(v, len))
    private fun readReg(block: Int, addr: Int): Int { val d = ByteArray(1); usb.control(IN, addr, block shl 8, d); return d[0].toInt() and 0xFF }
    private fun bytes(v: Int, len: Int) = if (len == 1) byteArrayOf(v.toByte()) else byteArrayOf((v shr 8).toByte(), v.toByte())

    private fun demodWrite(page: Int, addr: Int, v: Int, len: Int): Boolean {
        val r = usb.control(OUT, (addr shl 8) or 0x20, 0x10 or page, bytes(v, len))
        usb.control(IN, (0x01 shl 8) or 0x20, 0x0a, ByteArray(1))
        return r == len
    }

    internal fun i2cWrite(addr: Int, data: ByteArray): Int = usb.control(OUT, addr, (IICB shl 8) or 0x10, data)
    internal fun i2cRead(addr: Int, data: ByteArray): Int = usb.control(IN, addr, IICB shl 8, data)
    private fun i2cReadReg(addr: Int, reg: Int): Int {
        val d = ByteArray(1)
        i2cWrite(addr, byteArrayOf(reg.toByte())); i2cRead(addr, d)
        return d[0].toInt() and 0xFF
    }
    private fun i2cRepeater(on: Boolean) = demodWrite(1, 0x01, if (on) 0x18 else 0x10, 1)

    internal fun setGpio(pin: Int, on: Boolean) {
        val bit = 1 shl pin
        writeReg(SYSB, 0x3004, readReg(SYSB, 0x3004) and bit.inv(), 1)
        writeReg(SYSB, 0x3003, readReg(SYSB, 0x3003) or bit, 1)
        val r = readReg(SYSB, 0x3001)
        writeReg(SYSB, 0x3001, if (on) r or bit else r and bit.inv(), 1)
    }

    private fun initBaseband() {
        writeReg(USBB, 0x2000, 0x09, 1)
        writeReg(USBB, 0x2158, 0x0002, 2)
        writeReg(USBB, 0x2148, 0x1002, 2)
        writeReg(SYSB, 0x300b, 0x22, 1)
        writeReg(SYSB, 0x3000, 0xe8, 1)
        demodWrite(1, 0x01, 0x14, 1)
        demodWrite(1, 0x01, 0x10, 1)
        demodWrite(1, 0x15, 0x00, 1)
        demodWrite(1, 0x16, 0x0000, 2)
        for (i in 0 until 6) demodWrite(1, 0x16 + i, 0x00, 1)
        val fir = IntArray(20)
        for (i in 0 until 8) fir[i] = FIR[i]
        for (i in 0 until 8 step 2) {
            val a = FIR[8 + i]; val b = FIR[9 + i]; val o = 8 + i * 3 / 2
            fir[o] = a shr 4; fir[o + 1] = (a shl 4) or ((b shr 8) and 0x0f); fir[o + 2] = b
        }
        fir.forEachIndexed { i, v -> demodWrite(1, 0x1c + i, v, 1) }
        demodWrite(0, 0x19, 0x05, 1)
        demodWrite(1, 0x93, 0xf0, 1)
        demodWrite(1, 0x94, 0x0f, 1)
        demodWrite(1, 0x11, 0x00, 1)
        demodWrite(1, 0x04, 0x00, 1)
        demodWrite(0, 0x61, 0x60, 1)
        demodWrite(0, 0x06, 0x80, 1)
        demodWrite(1, 0xb1, 0x1b, 1)
        demodWrite(0, 0x0d, 0x83, 1)
    }

    private fun setIfFreq(hz: Long): Boolean {
        val f = -(hz * TWO22 / corrected(XTAL)).toInt()
        val a = demodWrite(1, 0x19, (f shr 16) and 0x3f, 1)
        val b = demodWrite(1, 0x1a, (f shr 8) and 0xff, 1)
        val c = demodWrite(1, 0x1b, f and 0xff, 1)
        return a && b && c
    }

    private fun setRateCorrection() {
        val o = (-ppm * 16_777_216.0 / 1_000_000).toInt()
        demodWrite(1, 0x3f, o and 0xff, 1)
        demodWrite(1, 0x3e, (o shr 8) and 0x3f, 1)
    }

    // ---- what the C library calls rtlsdr_set_* ----

    @Synchronized internal fun setCenter(hz: Long): Boolean {
        val ok = if (directSampling != 0) setIfFreq(hz) else {
            i2cRepeater(true)
            tuner.setFrequency(hz).also { i2cRepeater(false) }
        }
        freq = if (ok) hz else 0
        return ok
    }

    @Synchronized internal fun setDirectSampling(mode: Int) {
        if (mode != 0) {
            i2cRepeater(true); tuner.standby(); i2cRepeater(false)
            demodWrite(1, 0xb1, 0x1a, 1)
            demodWrite(1, 0x15, 0x00, 1)
            demodWrite(0, 0x08, 0x4d, 1)
            demodWrite(0, 0x06, if (mode > 1) 0x90 else 0x80, 1)
        } else {
            i2cRepeater(true); initTuner(); i2cRepeater(false)
            setIfFreq(3_570_000)
            demodWrite(1, 0x15, 0x01, 1)
            demodWrite(0, 0x06, 0x80, 1)
        }
        directSampling = mode
        setCenter(freq)
    }

    @Synchronized internal fun setAgc(on: Boolean) { demodWrite(0, 0x19, if (on) 0x25 else 0x05, 1) }

    @Synchronized internal fun setGainMode(manual: Boolean) {
        i2cRepeater(true); tuner.setGain(if (manual) 0 else null); i2cRepeater(false)
    }

    @Synchronized internal fun setTunerGain(tenths: Int) {
        i2cRepeater(true); tuner.setGain(tenths); i2cRepeater(false)
    }

    @Synchronized override fun setSampleRate(hz: Int): Int {
        require(hz in 225_001..300_000 || hz in 900_001..3_200_000) { "Sample rate $hz isn't possible" }
        val ratio = ((XTAL * TWO22) / hz).toLong() and 0x0ffffffc
        val real = ratio or ((ratio and 0x08000000) shl 1)
        rate = ((XTAL * TWO22) / real).toLong()
        i2cRepeater(true)
        tuner.setBandwidth(rate.toInt())?.let { if (setIfFreq(it)) setCenter(freq) }
        i2cRepeater(false)
        demodWrite(1, 0x9f, (ratio shr 16).toInt(), 2)
        demodWrite(1, 0xa1, (ratio and 0xffff).toInt(), 2)
        setRateCorrection()
        demodWrite(1, 0x01, 0x14, 1)
        demodWrite(1, 0x01, 0x10, 1)
        return rate.toInt()
    }

    @Synchronized override fun setPpm(ppm: Int) {
        if (this.ppm == ppm) return
        this.ppm = ppm
        setRateCorrection()
        tuner.xtal = corrected(tunerXtal)
        if (freq != 0L) setCenter(freq)
    }

    @Synchronized override fun setBiasTee(on: Boolean) = setGpio(0, on)

    @Synchronized internal fun resetBuffer() {
        writeReg(USBB, 0x2148, 0x1002, 2)
        writeReg(USBB, 0x2148, 0x0000, 2)
    }

    /** Tunes, switching the V3 in and out of direct sampling (its shortwave input, on the Q branch) as needed. */
    @Synchronized override fun setFrequency(hz: Long) {
        val wantDirect = if (hz < info.directSamplingBelow) 2 else 0
        if (wantDirect != directSampling) {
            freq = hz
            setDirectSampling(wantDirect)
            if (wantDirect == 0) {      // starting the tuner again forgets its filter and gain
                setSampleRate(rate.toInt())
                setGain(gain)
            }
        } else setCenter(hz)
        if (freq == 0L) throw IOException("The dongle couldn't tune to ${hz / 1000} kHz.")
    }

    @Synchronized override fun setGain(tenthsDb: Int?) {
        gain = tenthsDb
        setAgc(tenthsDb == null && directSampling != 0)
        if (directSampling != 0) return
        setGainMode(tenthsDb != null)
        if (tenthsDb != null) setTunerGain(tenthsDb)
    }

    override fun run(onSamples: (FloatArray, Int) -> Unit) {
        resetBuffer()
        var f = FloatArray(0)
        usb.stream { b, n ->
            if (f.size < n) f = FloatArray(n)
            u8ToFloat(b, n, f)
            onSamples(f, n and 1.inv())
        }
    }
    override fun stop() = usb.stopStream()

    /** Puts the tuner and converter to sleep, so the dongle runs cool until it's used again. */
    @Synchronized internal fun shutDown() {
        i2cRepeater(true); tuner.standby(); i2cRepeater(false)
        writeReg(SYSB, 0x3000, 0x20, 1)
    }
    override fun close() { runCatching { shutDown() }; usb.close() }

    companion object {
        private const val XTAL = 28_800_000L
        private const val TWO22 = 4_194_304.0
        private const val HF_TOP = 24_000_000L
        private const val USBB = 1; private const val SYSB = 2; private const val IICB = 6
        private const val I2C_R820T = 0x34; private const val I2C_R828D = 0x74
        private const val OUT = 0x40; private const val IN = 0xC0
        private val FIR = intArrayOf(-54, -36, -41, -40, -32, -14, 14, 53, 101, 156, 215, 273, 327, 372, 404, 421)
        val GAINS = listOf(0, 9, 14, 27, 37, 77, 87, 125, 144, 157, 166, 197, 207, 229, 254, 280, 297, 328, 338, 364, 372,
            386, 402, 421, 434, 439, 445, 480, 496)

        /** USB ids of RTL2832U dongles (vendor to product). Realtek's own are what the RTL-SDR Blog dongles use. */
        val USB_IDS = setOf(0x0bda to 0x2832, 0x0bda to 0x2838)
    }
}
