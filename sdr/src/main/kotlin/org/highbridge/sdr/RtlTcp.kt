// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.sdr

import java.io.DataInputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

/** A receiver on another computer, shared with rtl_tcp or anything that speaks its protocol. */
class RtlTcp(host: String, port: Int = 1234, connectMs: Int = 5_000) : SdrSource {
    private val socket = Socket()
    private val input: DataInputStream
    @Volatile private var running = false
    override val info: SdrInfo

    init {
        try {
            socket.connect(InetSocketAddress(host, port), connectMs)
            socket.tcpNoDelay = true; socket.soTimeout = connectMs
            input = DataInputStream(socket.getInputStream().buffered(1 shl 16))
            if (input.readInt() != 0x52544C30) throw IOException("$host answered, but not with rtl_tcp.")      // "RTL0"
            val tuner = input.readInt(); input.readInt()
            val rafael = tuner == 5 || tuner == 6
            // Range and gains come from the tuner; a program standing in for one (such as for a HackRF) may accept more.
            info = SdrInfo("rtl_tcp · $host", 500_000L..6_000_000_000L, listOf(240_000, 960_000, 1_920_000, 2_400_000), if (rafael || tuner == 0) Rtl2832.GAINS else listOf(0, 90, 140, 190, 240, 290, 340, 420), biasTee = true)
        } catch (e: IOException) { runCatching { socket.close() }; throw e }
    }

    @Synchronized private fun send(cmd: Int, v: Int) {
        socket.getOutputStream().write(byteArrayOf(cmd.toByte(), (v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte()))
    }
    override fun setFrequency(hz: Long) = send(1, hz.toInt())
    override fun setSampleRate(hz: Int): Int { send(2, hz); return hz }
    override fun setGain(tenthsDb: Int?) { send(3, if (tenthsDb == null) 0 else 1); if (tenthsDb != null) send(4, tenthsDb) }
    override fun setPpm(ppm: Int) = send(5, ppm)
    override fun setBiasTee(on: Boolean) = send(14, if (on) 1 else 0)
    override fun run(onSamples: (FloatArray, Int) -> Unit) {
        running = true
        val b = ByteArray(16_384); val f = FloatArray(b.size)
        while (running) {
            try { input.readFully(b) } catch (e: IOException) { if (!running) return; throw IOException("Lost the connection to the rtl_tcp computer.", e) }
            u8ToFloat(b, b.size, f); onSamples(f, b.size)
        }
    }
    override fun stop() { running = false }
    override fun close() { running = false; runCatching { socket.close() } }
}
