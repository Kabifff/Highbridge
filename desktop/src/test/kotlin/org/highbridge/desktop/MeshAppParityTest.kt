// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import org.highbridge.app.ui.ChannelRetention
import org.highbridge.app.ui.ChatOptions
import org.highbridge.app.ui.I18n
import org.highbridge.app.ui.Nicknames
import org.highbridge.app.ui.PinnedChats
import org.highbridge.app.ui.Readings
import org.highbridge.core.protocol.MeshNode
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.core.protocol.SensorReading
import org.highbridge.protocol.meshcore.MC
import org.highbridge.protocol.meshtastic.TelemetryReadings
import org.json.JSONObject
import org.meshtastic.proto.AirQualityMetrics
import org.meshtastic.proto.EnvironmentMetrics
import org.meshtastic.proto.SoilWaterMetrics
import org.meshtastic.proto.Telemetry
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Sensor readings, pinned chats, channel retention and nicknames, shared by the phone and desktop apps. */
class MeshAppParityTest {
    @AfterTest fun reset() { I18n.override = null }

    @Test fun meshtasticReadingsBeyondTheBasics() {
        val env = Telemetry(environment_metrics = EnvironmentMetrics(wind_speed = 10f, lux = 1200f, soil_moisture = 40, one_wire_temperature_ch1 = 18.5f))
        val air = Telemetry(air_quality_metrics = AirQualityMetrics(pm25_standard = 12, co2 = 650))
        val soil = Telemetry(soil_water_metrics = SoilWaterMetrics(soil_ph = 6.5f, nitrogen = 20f))
        val r = (TelemetryReadings.of(env) + TelemetryReadings.of(air) + TelemetryReadings.of(soil)).associateBy { it.name }
        assertEquals(6.5, r.getValue("Soil pH").value, 0.001)
        assertEquals("20 mg/kg", r.getValue("Nitrogen").valueText())
        assertEquals(36.0, r.getValue("Wind speed").value, 0.001)
        assertEquals("km/h", r.getValue("Wind speed").unit)
        assertEquals("1200 lx", r.getValue("Light").valueText())
        assertEquals(40.0, r.getValue("Soil moisture").value, 0.001)
        assertEquals(18.5, r.getValue("Temperature probe 2").value, 0.001)
        assertEquals("12 µg/m³", r.getValue("PM2.5").valueText())
        assertEquals(650.0, r.getValue("CO₂").value, 0.001)
        assertFalse("Rain, last hour" in r, "absent sensors are left out")
    }

    @Test fun meshCoreLppReadings() {
        // ch1 voltage 4.10 V, ch2 temperature 22.5 °C, ch3 temperature 30.0 °C, ch2 light 300 lx, ch1 percentage 55
        val tel = byteArrayOf(0x8B.toByte(), 0, 1, 2, 3, 4, 5, 6,
            1, 0x74, 0x01, 0x9A.toByte(), 2, 0x67, 0x00, 0xE1.toByte(), 3, 0x67, 0x01, 0x2C, 2, 0x65, 0x01, 0x2C, 1, 0x78, 55)
        val (_, t) = MC.parseTelemetry(tel)!!
        assertEquals(4.10f, t.voltage)
        assertEquals(22.5f, t.temperatureC)
        val r = t.readings.associateBy { it.name }
        assertEquals(30.0, r.getValue("Temperature 3").value, 0.001)
        assertEquals(300.0, r.getValue("Light 2").value, 0.001)
        assertEquals(55.0, r.getValue("Percentage").value, 0.001)
    }

    @Test fun readingNamesAreTranslated() {
        I18n.override = "es"
        assertEquals("Velocidad del viento: 36 km/h", Readings.line(SensorReading("Wind speed", 36.0, "km/h")))
        assertEquals("Sonda de temperatura 2", Readings.label("Temperature probe 2"))
        assertEquals("Tensión del canal 3", Readings.label("Channel 3 voltage"))
        I18n.override = "nb"
        assertEquals("Temperatur 3", Readings.label("Temperature 3"))
        // Chemical symbols read the same in every language.
        TelemetryReadings.NAMES.filterNot { it.startsWith("PM") || it == "CO₂" || it == "Ammonium" || it == "Nitrogen" }.forEach { n -> assertTrue(n.replace("%d", "1").let { Readings.label(it) != it }, "no Norwegian for $n") }
    }

    @Test fun pinnedChatsComeFirst() {
        val convs = listOf("MESHTASTIC:ch:0", "MESHCORE:dm:ab", "MESHCORE:ch:1")
        assertEquals(listOf("MESHCORE:ch:1", "MESHTASTIC:ch:0", "MESHCORE:dm:ab"), PinnedChats.order(convs, listOf("MESHCORE:ch:1", "MESHCORE:ch:9")))
        val pinned = PinnedChats.toggle(PinnedChats.toggle(emptyList(), "a"), "b")
        assertEquals(listOf("b"), PinnedChats.toggle(pinned, "a"))
        assertEquals(pinned, PinnedChats.decode(PinnedChats.encode(pinned)))
    }

    @Test fun retentionOnlyDeletesOldUnpinnedChannelMessages() {
        val now = 100L * 86_400_000
        val old = now - 8L * 86_400_000
        assertNull(ChannelRetention.cutoff(0, now))
        assertTrue(ChannelRetention.expired("MESHCORE:ch:1", old, 7, emptyList(), now))
        assertFalse(ChannelRetention.expired("MESHCORE:ch:1", now - 86_400_000, 7, emptyList(), now))
        assertFalse(ChannelRetention.expired("MESHCORE:dm:ab", old, 7, emptyList(), now), "direct messages stay")
        assertFalse(ChannelRetention.expired("MESHCORE:ch:1", old, 7, listOf("MESHCORE:ch:1"), now), "pinned chats stay")
        assertFalse(ChannelRetention.expired("MESHCORE:ch:1", old, 0, emptyList(), now), "forever keeps everything")
        val o = ChatOptions(channelRetentionDays = 30)
        assertEquals(30, ChatOptions.fromJson(o.toJson()).channelRetentionDays)
        assertEquals(0, ChatOptions.fromJson("{}").channelRetentionDays)
    }

    @Test fun nicknames() {
        var m = Nicknames.set(emptyMap(), "MESHTASTIC:!a1b2", "  Dad's truck\n")
        assertEquals("Dad's truck", m["MESHTASTIC:!a1b2"])
        m = Nicknames.set(m, "MESHCORE:ff", "Roof=repeater")
        assertEquals(m, Nicknames.decode(Nicknames.encode(m)))
        assertEquals(Nicknames.MAX, Nicknames.clean("x".repeat(100)).length)
        assertEquals(setOf("MESHCORE:ff"), Nicknames.set(m, "MESHTASTIC:!a1b2", " ").keys)
        val node = MeshNode("!a1b2", "A1B2", "Meshtastic a1b2", ProtocolType.MESHTASTIC)
        assertEquals("Dad's truck", Nicknames.apply(node, m["MESHTASTIC:!a1b2"]).longName)
        assertEquals("Meshtastic a1b2", Nicknames.apply(node, null).longName)
    }

    @Test fun settingsKeepPinsAndNicknames() {
        val s = Settings(pinned = listOf("MESHCORE:ch:0"), nicknames = mapOf("MESHCORE:ff" to "Roof"))
        val back = Settings.fromJson(JSONObject(s.toJson().toString()))
        assertEquals(s.pinned, back.pinned)
        assertEquals(s.nicknames, back.nicknames)
    }
}
