// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.sdr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** Answers like a dongle and writes down every USB message. The C recording was made against the same answers. */
internal class FakeDongle(override val manufacturer: String, override val product: String, private val i2c: Int) : UsbLink {
    val log = mutableListOf<String>()
    private val sys = HashMap<Int, Int>()
    private var ptr = 0
    override fun control(requestType: Int, value: Int, index: Int, data: ByteArray, request: Int): Int {
        val block = index shr 8
        if (requestType and 0x80 != 0) {
            if (block == 2) data[0] = (sys[value] ?: 0).toByte()
            if (block == 6 && value == i2c) for (i in data.indices) data[i] = (CHIP.getOrElse(ptr + i) { 0 }).toByte()
            log += "R %04x %04x %d".format(value, index, data.size)
        } else {
            log += "W %04x %04x %s".format(value, index, data.joinToString("") { "%02x".format(it) })
            if (block == 2) sys[value] = data[0].toInt() and 0xFF
            if (block == 6 && value == i2c) ptr = data[0].toInt() and 0xFF
        }
        return data.size
    }
    override fun stream(onData: (ByteArray, Int) -> Unit) {}
    override fun stopStream() {}
    override fun close() {}
    private companion object { val CHIP = listOf(0x69, 0x00, 0x02, 0x21, 0xA4) }
}

/**
 * The recordings in resources/rtl are every USB message librtlsdr 2.0.3 sent for the steps in their "#" lines,
 * captured by building the C library against a stand-in for libusb. The port has to send exactly the same ones.
 */
class RtlDriverTest {
    private fun replay(file: String, man: String, prod: String, i2c: Int) {
        val steps = mutableListOf<Pair<String, MutableList<String>>>()
        javaClass.getResource("/rtl/$file.txt")!!.readText().lines().filter { it.isNotBlank() }.forEach {
            if (it.startsWith("# ")) steps += it.removePrefix("# rtlsdr_") to mutableListOf() else steps.last().second += it
        }
        assertTrue(steps.size > 50)
        val usb = FakeDongle(man, prod, i2c)
        lateinit var d: Rtl2832
        for ((step, expected) in steps) {
            usb.log.clear()
            val arg = Regex(",(-?\\d+)\\)").find(step)?.groupValues?.get(1)?.toLong() ?: 0
            when (step.substringBefore('(')) {
                "open" -> d = Rtl2832(usb)
                "set_sample_rate" -> d.setSampleRate(arg.toInt())
                "set_center_freq" -> d.setCenter(arg)
                "set_tuner_gain_mode" -> d.setGainMode(arg != 0L)
                "set_tuner_gain" -> d.setTunerGain(arg.toInt())
                "set_freq_correction" -> d.setPpm(arg.toInt())
                "set_agc_mode" -> d.setAgc(arg != 0L)
                "set_bias_tee" -> d.setBiasTee(arg != 0L)
                "set_direct_sampling" -> d.setDirectSampling(arg.toInt())
                "reset_buffer" -> d.resetBuffer()
                "close" -> d.shutDown()
                else -> error("Unknown step $step")
            }
            assertEquals("$file: $step", expected.joinToString("\n"), usb.log.joinToString("\n"))
        }
    }

    @Test fun v3SendsWhatLibrtlsdrSends() = replay("v3", "RTLSDRBlog", "Blog V3", 0x34)
    @Test fun v4SendsWhatLibrtlsdrSends() = replay("v4", "RTLSDRBlog", "Blog V4", 0x74)
    @Test fun v4LiteSendsWhatLibrtlsdrSends() = replay("v4l", "RTLSDRBlog", "Blog V4L", 0x34)
    @Test fun otherR828dSendsWhatLibrtlsdrSends() = replay("r828d", "Generic", "R828D", 0x74)

    @Test fun v3UsesDirectSamplingForShortwaveAndComesBack() {
        val usb = FakeDongle("RTLSDRBlog", "Blog V3", 0x34)
        val d = Rtl2832(usb)
        assertEquals("RTL-SDR Blog V3", d.info.name)
        d.setSampleRate(960_000); d.setGain(297); d.setFrequency(162_400_000)
        usb.log.clear()
        d.setFrequency(7_200_000)
        assertTrue("Q input selected", usb.log.any { it == "W 0620 0010 90" })
        usb.log.clear()
        d.setFrequency(100_000_000)
        assertTrue("back to the tuner", usb.log.any { it == "W 0620 0010 80" })
        // LNA 8, mixer 7 is what 29.7 dB works out to: restored after the tuner restarts.
        assertTrue("gain restored", usb.log.any { it.startsWith("W 0034 0610 05") })
    }

    @Test fun v4NeedsNoDirectSampling() {
        val usb = FakeDongle("RTLSDRBlog", "Blog V4", 0x74)
        val d = Rtl2832(usb)
        assertEquals("RTL-SDR Blog V4", d.info.name)
        d.setSampleRate(960_000); usb.log.clear(); d.setFrequency(7_200_000)
        assertTrue(usb.log.none { it == "W 0620 0010 90" })
    }

    @Test fun unsupportedTunerIsRefused() {
        assertThrows(IOException::class.java) { Rtl2832(FakeDongle("x", "y", 0x99)) }
    }
}
