// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.sdr

import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class EngineTest {
    /** A receiver that hears one FM station, wherever it's tuned, with [open] counting how many are open at once. */
    private class FakeSource(private val stationHz: Long, private val open: AtomicInteger = AtomicInteger(), private val failAfter: Int = -1, private val noTune: Boolean = false) : SdrSource {
        override val info = SdrInfo("Fake", 24_000_000L..1_766_000_000L, listOf(240_000, 960_000, 1_920_000, 2_000_000), listOf(0, 200, 400), true, 0)
        @Volatile var center = 0L; @Volatile var rate = 240_000; @Volatile var alive = true; @Volatile var gained: Int? = -5; @Volatile var tunes = 0
        init { assertEquals("only one open at a time", 1, open.incrementAndGet()) }
        override fun setFrequency(hz: Long) { if (noTune) throw java.io.IOException("can't tune"); center = hz; tunes++ }
        override fun setSampleRate(hz: Int): Int { rate = hz; return hz }
        override fun setGain(tenthsDb: Int?) { gained = tenthsDb }
        override fun setPpm(ppm: Int) {}
        override fun setBiasTee(on: Boolean) {}
        override fun run(onSamples: (FloatArray, Int) -> Unit) {
            val b = FloatArray(16_384); var p = 0.0; var t = 0.0; var blocks = 0; val rnd = java.util.Random(1)
            while (alive) {
                if (blocks++ == failAfter) throw java.io.IOException("unplugged")
                val r = rate; val off = stationHz - center
                for (i in 0 until b.size / 2) {
                    t += 2 * PI * 1_000 / r; if (t > 2 * PI) t -= 2 * PI
                    p += 2 * PI * (off + 3_000 * sin(t)) / r; if (p > PI) p -= 2 * PI
                    val a = if (Math.abs(off) < r / 2) 0.3 else 0.0
                    b[2 * i] = (a * cos(p) + rnd.nextGaussian() * 0.003).toFloat(); b[2 * i + 1] = (a * sin(p) + rnd.nextGaussian() * 0.003).toFloat()
                }
                onSamples(b, b.size); Thread.sleep(2)
            }
            Thread.sleep(150)       // a dongle takes a moment to let go
        }
        override fun stop() { alive = false }
        override fun close() { open.decrementAndGet() }
    }
    private class Sound : AudioSink {
        val heard = Collections.synchronizedList(ArrayList<Float>()); @Volatile var closed = false
        override fun write(samples: FloatArray, length: Int) { for (i in 0 until length) heard += samples[i] }
        override fun close() { closed = true }
    }
    private val engine = SdrEngine()
    @After fun end() { engine.stop() }
    private fun until(what: String, ok: () -> Boolean) { val end = System.nanoTime() + 10_000_000_000; while (!ok()) { assertTrue(what, System.nanoTime() < end); Thread.sleep(5) } }

    @Test fun listensTunesAndRecords() {
        val src = FakeSource(146_520_000); val out = Sound(); val file = Sound()
        engine.openAudio = { out }; engine.setGain(200)
        engine.start(Job.Listen(146_520_000)) { src }
        until("sound") { out.heard.size > 24_000 }
        // The station's 1 kHz tone comes out of the speaker.
        val x = synchronized(out.heard) { out.heard.takeLast(9_600) }; var up = 0
        for (i in 1 until x.size) if (x[i - 1] < 0 && x[i] >= 0) up++
        assertEquals(200.0, up.toDouble(), 6.0)
        assertEquals(200, src.gained)
        until("a picture of the band") { engine.spectrum.value?.rate == 960_000 }
        // A small move stays on the same picture, a big one tunes the receiver.
        val n = src.tunes
        engine.tune(146_600_000); until("moved") { engine.state.value.hz == 146_600_000L }; assertEquals(n, src.tunes)
        engine.tune(162_550_000); until("moved far") { engine.state.value.center == 162_550_000L }; assertEquals(n + 1, src.tunes)
        engine.startRecording(file); until("recording") { file.heard.size > 4_800 }
        // Muting stops the speaker but not the recording.
        engine.setMuted(true); Thread.sleep(100); val quiet = out.heard.size; val kept = file.heard.size
        until("still recording") { file.heard.size > kept + 4_800 }; assertEquals(quiet, out.heard.size)
        engine.stop(); until("closed") { out.closed && file.closed }
        assertFalse(engine.state.value.running); assertFalse(engine.state.value.recording)
    }

    @Test fun startingAgainWaitsForTheDongle() {
        val open = AtomicInteger()
        repeat(4) { engine.start(Job.Listen(100_000_000)) { FakeSource(100_000_000, open) }; Thread.sleep(if (it % 2 == 0) 0L else 120L) }
        until("running") { engine.state.value.running }
        assertNull(engine.state.value.error)
        engine.stop(); until("let go") { open.get() == 0 }
    }

    @Test fun problemsAreReported() {
        engine.start(Job.Listen(100_000_000)) { throw IllegalStateException("No dongle") }
        until("said so") { engine.state.value.error == "No dongle" }; assertFalse(engine.state.value.starting)
        engine.start(Job.Listen(100_000_000)) { FakeSource(100_000_000, failAfter = 20) }
        until("unplugged") { engine.state.value.error == "unplugged" }; assertFalse(engine.state.value.running)
        var opened = false; engine.openAudio = { opened = true; null }
        engine.start(Job.Listen(100_000_000)) { FakeSource(100_000_000, noTune = true) }
        until("can't tune") { engine.state.value.error == "can't tune" }; assertFalse("speaker left alone", opened)
    }

    @Test fun scanStopsOnTheOneInUseAndCanSkipIt() {
        engine.start(Job.Scan((0 until 40).map { 144_000_000L + it * 25_000 }, Demod.NFM)) { FakeSource(144_500_000) }
        until("found") { engine.state.value.let { it.holding && it.hz == 144_500_000L } }
        until("open") { engine.state.value.open }
        engine.skipChannel(); until("went on") { !engine.state.value.holding }
        Thread.sleep(400); assertFalse("skipped for good", engine.state.value.holding)
    }

    @Test fun surveyHasNoBlindSpots() {
        // 915.0 MHz is exactly where one of the sweep's stops is centered.
        engine.start(Job.Survey(MeshBand.ALL[0])) { FakeSource(915_000_000) }
        until("surveyed") { (engine.survey.value?.sweeps ?: 0) >= 4 }
        assertTrue("seen in the shifted sweeps", engine.survey.value!!.at(915_010_000)!!.peakDb > engine.survey.value!!.floorDb + 15)
    }

    @Test fun changesJobsWithoutReopening() {
        val open = AtomicInteger(); val src = FakeSource(906_875_000, open)
        engine.start(Job.Listen(906_875_000)) { src }; until("running") { engine.state.value.running }
        engine.switchTo(Job.Survey(MeshBand.ALL[0]))
        until("surveyed") { (engine.survey.value?.sweeps ?: 0) >= 2 }
        val r = engine.survey.value!!
        assertTrue("the station's slot is busy", r.at(906_875_000)!!.busy > 0.8f)
        assertTrue("quiet ones are quiet", r.quietest().all { it.busy < 0.05f })
        engine.switchTo(Job.Aircraft); until("aircraft") { engine.state.value.center == 1_090_000_000L && src.rate == 2_000_000 }
        engine.switchTo(Job.Ships); until("ships") { engine.state.value.center == AisDecoder.CENTER }
        engine.switchTo(Job.Sensors(433_920_000)); until("sensors") { engine.state.value.center == 433_920_000L }
        assertEquals(1, open.get())
    }
}
