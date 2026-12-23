// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app

import android.graphics.Bitmap
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbInterface
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.highbridge.app.sdr.AndroidUsbLink
import org.highbridge.app.sdr.Sdr
import org.highbridge.app.sdr.WavFile
import org.highbridge.app.ui.screens.PhoneRadio
import org.highbridge.app.ui.screens.parseHz
import org.highbridge.app.ui.theme.StPaulMeshTheme
import org.highbridge.sdr.Demod
import org.highbridge.sdr.Job
import org.highbridge.sdr.MeshBand
import org.highbridge.sdr.SameAlert
import org.highbridge.sdr.SdrInfo
import org.highbridge.sdr.SdrSource
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** The software radio's screens with a pretend dongle that hears a few signals. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h740dp-xhdpi")
class SdrScreensTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    @After fun stop() { Sdr.engine.stop() }

    /** Hears steady signals at [stations] (Hz to strength), and one on [sometimes] a tenth of the time. */
    private class Pretend(private val stations: List<Pair<Long, Double>>, private val sometimes: Long = 0) : SdrSource {
        override val info = SdrInfo("RTL-SDR Blog V4", 500_000L..1_766_000_000L, listOf(240_000, 960_000, 1_920_000), listOf(0, 197, 496), true, 0)
        @Volatile private var alive = true; @Volatile private var center = 0L; @Volatile private var rate = 240_000
        override fun setFrequency(hz: Long) { center = hz }
        override fun setSampleRate(hz: Int): Int { rate = hz; return hz }
        override fun setGain(tenthsDb: Int?) {}
        override fun run(onSamples: (FloatArray, Int) -> Unit) {
            val b = FloatArray(16_384); val r = java.util.Random(2); val ph = DoubleArray(stations.size + 1); var t = 0.0; var n = 0
            while (alive) {
                n++; val all = if (sometimes > 0 && n % 10 == 0) stations + (sometimes to 0.2) else stations
                for (i in 0 until b.size / 2) {
                    var x = r.nextGaussian() * 0.01; var y = r.nextGaussian() * 0.01; t += 2 * PI * 700 / rate
                    all.forEachIndexed { k, (hz, a) -> if (Math.abs(hz - center) < rate / 2) { ph[k] += 2 * PI * (hz - center + 2_500 * sin(t * (k + 1))) / rate; x += a * cos(ph[k]); y += a * sin(ph[k]) } }
                    b[2 * i] = x.toFloat(); b[2 * i + 1] = y.toFloat()
                }
                onSamples(b, b.size); Thread.sleep(1)
            }
        }
        override fun stop() { alive = false }
        override fun close() {}
    }

    private fun show(route: String, dark: Boolean = false) {
        HighbridgeApp.instance.prefs.setOnboarded(true)
        compose.setContent { StPaulMeshTheme(darkTheme = dark) { HighbridgeRoot(route) {} } }
        settle()
    }
    private fun settle(ms: Long = 1_500) { compose.mainClock.advanceTimeBy(ms); compose.waitForIdle() }
    private fun play(job: Job, source: SdrSource) {
        Sdr.engine.openAudio = { null }
        Sdr.engine.start(job) { source }
        val end = System.nanoTime() + 10_000_000_000; while (!Sdr.engine.state.value.running && System.nanoTime() < end) Thread.sleep(10)
        assertTrue(Sdr.engine.state.value.running)
    }
    private fun shoot(name: String) {
        val dir = System.getenv("SDR_SHOTS") ?: return
        val v = compose.activity.window.decorView; val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(android.graphics.Canvas(bmp))
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun seen(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun tab(name: String) { compose.onAllNodes(hasScrollAction())[0].performScrollToNode(hasText(name)); compose.onAllNodes(hasText(name))[0].performClick(); settle() }

    @Test fun everyPageOpensWithoutADongle() {
        show("sdr"); assertTrue(seen("No dongle plugged in")); assertTrue(seen("V3 and V4")); shoot("0_none")
        listOf("Aircraft" to "Find aircraft", "Ships" to "Find ships", "Sensors" to "433.92", "APRS" to "North America", "Weather alerts" to "162.550", "Mesh band" to "Check the band").forEach { (t, has) -> tab(t); assertTrue("$t shows $has", seen(has)) }
    }
    @Test fun listening() {
        play(Job.Listen(162_400_000), Pretend(listOf(162_400_000L to 0.3, 162_550_000L to 0.08, 162_100_000L to 0.03)))
        show("sdr"); repeat(40) { Thread.sleep(30); settle(60) }
        assertTrue(seen("162.4")); assertTrue(seen("RTL-SDR Blog V4")); shoot("1_listen")
        Sdr.engine.stop(); settle(); assertFalse(Sdr.engine.state.value.running)
    }
    @Test fun meshBandInTheDark() {
        play(Job.Survey(MeshBand.ALL[0]), Pretend(listOf(903_300_000L to 0.05, 915_000_000L to 0.2), 906_875_000))
        val end = System.nanoTime() + 30_000_000_000; while ((Sdr.engine.survey.value?.sweeps ?: 0) < 4 && System.nanoTime() < end) Thread.sleep(50)
        show("sdr", dark = true); assertTrue(seen("Time in use")); shoot("2_mesh")
        Sdr.engine.stop()
    }
    @Test fun phoneRadiosExplainThemselvesBeforeAsking() {
        show("phoneradios"); assertTrue(seen("Allow precise location")); shoot("3_phone")
        listOf("Bluetooth", "Cell towers", "GPS satellites").forEach { tab(it) }
    }

    @Test fun dongleGoesToTheSoftwareRadioAndMeshRadiosDont() {
        fun dev(v: Int, p: Int, name: String? = null) = Shadow.newInstanceOf(UsbDevice::class.java).also { mapOf("mVendorId" to v, "mProductId" to p, "mProductName" to name, "mInterfaces" to emptyArray<UsbInterface>()).forEach { (k, x) -> ReflectionHelpers.setField(it, k, x) } }
        org.highbridge.sdr.SdrKind.entries.filter { it != org.highbridge.sdr.SdrKind.PORTAPACK }.forEach { k -> k.ids.forEach { (v, p) -> assertEquals(k, AndroidUsbLink.kind(dev(v, p))) } }
        assertEquals(org.highbridge.sdr.SdrKind.PORTAPACK, AndroidUsbLink.kind(dev(0x1D50, 0x6018, "PortaPack Mayhem"))); assertNull(AndroidUsbLink.kind(dev(0x1D50, 0x6018, "Black Magic Probe")))
        assertNull(AndroidUsbLink.kind(dev(0x10C4, 0xEA60))); assertNull(AndroidUsbLink.kind(dev(0x0BDA, 0x8153)))   // Realtek also makes network adapters
    }

    @Test fun typedFrequenciesAndAddresses() {
        assertEquals(162_550_000L, parseHz("162.55")); assertEquals(162_550_000L, parseHz(" 162,55 MHz")); assertEquals(7_200_000L, parseHz("7200 kHz")); assertEquals(1_010_000L, parseHz("1010k")); assertNull(parseHz("abc")); assertNull(parseHz(""))
        assertEquals("pi.local" to 1234, Sdr.parseAddress(" pi.local ")); assertEquals("10.0.0.2" to 5555, Sdr.parseAddress("rtl_tcp://10.0.0.2:5555/")); assertEquals("fe80::1" to 1234, Sdr.parseAddress("fe80::1")); assertEquals("fe80::1" to 99, Sdr.parseAddress("[fe80::1]:99"))
        assertNull(Sdr.parseAddress("")); assertNull(Sdr.parseAddress("a b")); assertNull(Sdr.parseAddress("host:99999")); assertNull(Sdr.parseAddress("host:x"))
    }
    @Test fun alertsAreFilteredByCounty() {
        fun a(ev: String, areas: String) = SameAlert.parse("ZCZC-WXR-$ev$areas+0100-3571200-KMPX/NWS-")!!
        val tor = a("TOR", "-027123")
        assertTrue(Sdr.wanted(tor, "", false)); assertTrue(Sdr.wanted(tor, "27053, 27123", false)); assertFalse(Sdr.wanted(tor, "27053", false))
        assertTrue("whole state", Sdr.wanted(a("TOR", "-027000"), "27123", false))
        assertFalse(Sdr.wanted(a("RWT", "-027123"), "", false)); assertTrue(Sdr.wanted(a("RWT", "-027123"), "", true))
    }
    @Test fun bookmarksSurviveARestart() {
        Sdr.bookmark(Sdr.Bookmark("Tower\tSaint  Paul", 119_100_000, Demod.AM, 8_000)); Sdr.bookmark(Sdr.Bookmark("KEC65", 162_550_000, Demod.NFM, 12_500))
        Sdr.install(HighbridgeApp.instance)
        assertEquals(listOf("Tower Saint Paul", "KEC65"), Sdr.bookmarks.value.map { it.name }); assertEquals(Demod.AM, Sdr.bookmarks.value[0].demod)
        Sdr.bookmarks.value.forEach(Sdr::forget); assertTrue(Sdr.bookmarks.value.isEmpty())
    }
    @Test fun recordingsArePlayableWavFiles() {
        val f = File.createTempFile("rec", ".wav"); WavFile(f).run { write(FloatArray(4_800) { 0.5f }, 4_800); close(); write(FloatArray(10), 10); close() }
        val b = java.nio.ByteBuffer.wrap(f.readBytes()).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        assertEquals(44 + 9_600, b.capacity()); assertEquals("RIFF", String(b.array(), 0, 4)); assertEquals(36 + 9_600, b.getInt(4)); assertEquals(48_000, b.getInt(24)); assertEquals(9_600, b.getInt(40)); assertEquals(16_000, b.getShort(44).toInt()); f.delete()
    }

    @Test fun wifiChannelsAndGpsJudgement() {
        assertEquals("2.4 GHz" to 6, PhoneRadio.wifiChannel(2437)); assertEquals("5 GHz" to 36, PhoneRadio.wifiChannel(5180)); assertEquals("6 GHz" to 1, PhoneRadio.wifiChannel(5955)); assertNull(PhoneRadio.wifiChannel(900))
        val c = PhoneRadio.crowding(listOf(2412 to -40, 2437 to -80)); assertTrue(c[1]!! > c[6]!! && c[6]!! > c[11]!!)
        assertEquals(PhoneRadio.Gps.GOOD, PhoneRadio.judge(List(8) { 42f }, 0.0)); assertEquals(PhoneRadio.Gps.FEW, PhoneRadio.judge(listOf(40f, 0f, 0f), null))
        assertEquals("walls", PhoneRadio.Gps.WEAK, PhoneRadio.judge(List(6) { 18f }, 1.0)); assertEquals("jammer", PhoneRadio.Gps.INTERFERENCE, PhoneRadio.judge(List(6) { 18f }, 12.0))
        assertEquals("a strong signal nearby that does no harm", PhoneRadio.Gps.GOOD, PhoneRadio.judge(List(6) { 41f }, 12.0))
    }

    @Test fun everyLanguageHasTheSameTexts() {
        val all = org.highbridge.app.ui.I18nSdr.run { listOf(es, nb, fr, de) }
        all.forEach { m -> assertEquals(all[0].keys, m.keys); m.forEach { (k, v) -> assertEquals(k, Regex("%[a-z]").findAll(k).map { it.value }.toList(), Regex("%[a-z]").findAll(v).map { it.value }.toList()); String.format(v, *Regex("%[a-z]").findAll(v).map { if (it.value == "%d") 1 else "x" }.toList().toTypedArray<Any>()) } }
    }

    @Test fun everyReceiverIsInTheListAndroidOffersToOpen() {
        val x = File("src/main/res/xml/device_filter.xml").readText()
        org.highbridge.sdr.SdrKind.entries.flatMap { it.ids.toList() }.forEach { (v, p) -> assertTrue(x.contains("vendor-id=\"$v\" product-id=\"$p\"")) }
    }
}
