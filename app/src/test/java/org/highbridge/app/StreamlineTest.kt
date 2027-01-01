// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app

import okio.ByteString.Companion.toByteString
import org.highbridge.app.location.NmeaDop
import org.highbridge.app.location.StillDetector
import org.highbridge.app.ui.I18nDe
import org.highbridge.app.ui.I18nFr
import org.highbridge.app.ui.I18nStreamline
import org.highbridge.app.ui.screens.FIELD_TOOL_GROUPS
import org.highbridge.core.protocol.LocationUpdateMode
import org.highbridge.core.protocol.PowerProfile
import org.highbridge.protocol.meshtastic.MeshtasticChannelLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.meshtastic.proto.ChannelSet
import org.meshtastic.proto.ChannelSettings
import java.util.Base64

class StreamlineTest {
    @Test fun dopFromGsaSentences() {
        assertEquals(2.5 to 1.3, NmeaDop.parse("\$GPGSA,A,3,04,05,,09,12,,,24,,,,,2.5,1.3,2.1*39"))
        // NMEA 4.10 adds a system id after VDOP.
        assertEquals(1.8 to 0.9, NmeaDop.parse("\$GNGSA,A,3,10,23,28,32,,,,,,,,,1.8,0.9,1.5,1*0A"))
        assertNull(NmeaDop.parse("\$GPGGA,123519,4807.038,N,01131.000,E,1,08,0.9,545.4,M,46.9,M,,*47"))
        assertNull(NmeaDop.parse("\$GPGSA,A,1,,,,,,,,,,,,,,,*1E"))
    }

    @Test fun gpsRestsOnlyWhenStillAndNotRecording() {
        val fast = LocationUpdateMode.FAST
        assertEquals(fast.intervalMs, StillDetector.intervalMs(fast, PowerProfile.BALANCED, recording = false, resting = false))
        assertEquals(StillDetector.REST_INTERVAL_MS, StillDetector.intervalMs(fast, PowerProfile.BALANCED, recording = false, resting = true))
        assertEquals(StillDetector.TRACK_INTERVAL_MS, StillDetector.intervalMs(fast, PowerProfile.BALANCED, recording = true, resting = true))
        // A slower mode than the rest interval stays as slow as it was.
        assertEquals(LocationUpdateMode.ULTRA_ECO.intervalMs, StillDetector.intervalMs(LocationUpdateMode.ULTRA_ECO, PowerProfile.BALANCED, false, true))
    }

    @Test fun meshtasticChannelLinks() {
        val set = ChannelSet(settings = listOf(ChannelSettings(name = "", psk = byteArrayOf(1).toByteString()),
            ChannelSettings(name = "West7th", psk = ByteArray(32) { 7 }.toByteString())))
        val data = Base64.getUrlEncoder().withoutPadding().encodeToString(set.encode())
        val replace = "https://meshtastic.org/e/#$data"
        val add = "https://meshtastic.org/e/?add=true#$data"
        assertTrue(MeshtasticChannelLink.isLink(replace)); assertFalse(MeshtasticChannelLink.isLink("meshcore://channel/add?x"))
        assertFalse(MeshtasticChannelLink.wantsAdd(replace)); assertTrue(MeshtasticChannelLink.wantsAdd(add))
        val chans = MeshtasticChannelLink.channels(add)
        assertEquals(listOf("", "West7th"), chans.map { it.name })
        assertEquals(32, chans[1].rawKeyBytes().size)
        assertTrue(runCatching { MeshtasticChannelLink.channels("https://meshtastic.org/e/#") }.isFailure)
    }

    @Test fun everyToolIsInOneGroupAndHasWords() {
        val routes = FIELD_TOOL_GROUPS.flatMap { g -> g.entries.map { it.route } }
        assertEquals(routes.toSet().size, routes.size)
        assertTrue(routes.containsAll(listOf("wardrive", "search", "aprs", "callsign", "ar", "rangefinder", "los", "automations", "ringtones", "predict",
            "discover", "checkin", "topology", "geofences", "weather", "morse", "rangetest", "tracks", "atak", "airtime", "packetlog",
            "simulation", "monitor", "diagnostics", "rflab", "hamref", "qsolog", "netcontrol")))
        assertTrue(FIELD_TOOL_GROUPS.all { it.entries.isNotEmpty() || it.key == "links" })
    }

    @Test fun newTextInEveryLanguage() {
        for (m in listOf(I18nStreamline.nb, I18nStreamline.fr, I18nStreamline.de)) assertEquals(I18nStreamline.es.keys, m.keys)
        assertTrue(I18nStreamline.es.keys.all { it in I18nFr.fr && it in I18nDe.de })
        val ph = Regex("%[-0-9.]*[sdf]|%\\d\\$[sdf]")
        for (m in listOf(I18nStreamline.es, I18nStreamline.nb, I18nStreamline.fr, I18nStreamline.de)) for ((en, t) in m)
            assertEquals(en, ph.findAll(en).map { it.value }.sorted().toList(), ph.findAll(t).map { it.value }.sorted().toList())
    }
}
