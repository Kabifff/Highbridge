// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import org.highbridge.app.ui.Aqi
import org.highbridge.app.ui.ChatFilter
import org.highbridge.app.ui.ChatOptions
import org.highbridge.app.ui.GroupedMenu
import org.highbridge.app.ui.HopHistogram
import org.highbridge.app.ui.I18n
import org.highbridge.app.ui.I18nStreamline
import org.highbridge.app.ui.MapNodeFilter
import org.highbridge.app.ui.MenuEntry
import org.highbridge.app.ui.MenuGroup
import org.highbridge.app.ui.OpenSections
import org.highbridge.app.ui.panelKey
import org.highbridge.core.protocol.SensorReading
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Folding sections, grouped menus and shared chat controls. */
class StreamlineParityTest {
    @AfterTest fun reset() { I18n.override = null; OpenSections.clear() }

    @Test fun sectionsStartClosedAndRemember() {
        assertFalse(OpenSections.isOpen("settings:Location"))
        OpenSections.toggle("settings:Location")
        assertTrue(OpenSections.isOpen("settings:Location"))
        OpenSections.preferOpen(panelKey("Overview"))
        assertTrue(OpenSections.isOpen("panel:Overview"))
        OpenSections.toggle("panel:Overview")
        assertFalse(OpenSections.isOpen("panel:Overview"), "closing a section that starts open sticks")
        OpenSections.setAll(listOf("a", "b"), true)
        assertTrue(OpenSections.anyOpen(listOf("a", "z")))
    }

    @Test fun groupedMenuSearchRecentAndSummary() {
        I18n.override = "en"
        val groups = listOf(
            MenuGroup("maps", "Maps and navigation", "", listOf(MenuEntry("tracks", "GPX tracks", "Record where you went", "gpx"), MenuEntry("weather", "Barometer forecast", "Offline", "pressure"))),
            MenuGroup("ham", "Ham radio", "", listOf(MenuEntry("morse", "Morse code", "Translate and key", "cw"), MenuEntry("aprs", "APRS", "Positions", ""),
                MenuEntry("callsign", "Call sign lookup", "Who holds it", ""), MenuEntry("x", "Extra", "", ""))))
        assertEquals(listOf("morse"), GroupedMenu.search(groups, "cw").map { it.route })
        assertEquals(listOf("morse", "aprs", "callsign", "x"), GroupedMenu.search(groups, "ham").map { it.route }, "a group's name finds its tools")
        assertTrue(GroupedMenu.search(groups, "  ").isEmpty())
        var recent = ""
        listOf("aprs", "tracks", "aprs", "morse", "weather", "callsign").forEach { recent = GroupedMenu.pushRecent(recent, it) }
        assertEquals("callsign,weather,morse,aprs", recent)
        assertEquals(listOf("callsign", "weather", "morse", "aprs"), GroupedMenu.recent(groups, recent + ",gone").map { it.route })
        assertEquals("Morse code, APRS, Call sign lookup and 1 more", GroupedMenu.summary(groups[1]))
        assertEquals("GPX tracks, Barometer forecast", GroupedMenu.summary(groups[0]))
    }

    @Test fun desktopToolsAllGrouped() {
        val all = DESKTOP_TOOL_GROUPS.flatMap { it.second }
        assertTrue("Net control" in all)
        assertEquals(40, all.size); assertEquals(all.toSet().size, all.size)
    }

    @Test fun chatFilter() {
        assertTrue(ChatFilter.keep("ALL", "MESHCORE:dm:ab", 0))
        assertTrue(ChatFilter.keep("UNREAD", "MESHCORE:dm:ab", 2)); assertFalse(ChatFilter.keep("UNREAD", "MESHCORE:ch:0", 0))
        assertTrue(ChatFilter.keep("CHANNELS", "MESHTASTIC:ch:1", 0)); assertFalse(ChatFilter.keep("CHANNELS", "MESHTASTIC:dm:!a1", 0))
        assertTrue(ChatFilter.keep("DIRECT", "MESHTASTIC:dm:!a1", 0)); assertFalse(ChatFilter.keep("DIRECT", "APRS:ch:0", 3))
    }

    @Test fun usAqiFromParticles() {
        assertEquals(0, Aqi.fromPm25(0.0)); assertEquals(50, Aqi.fromPm25(9.0)); assertEquals(51, Aqi.fromPm25(9.1))
        assertEquals(56, Aqi.fromPm25(12.0)); assertEquals(100, Aqi.fromPm25(35.4)); assertEquals(151, Aqi.fromPm25(55.5))
        assertEquals(50, Aqi.fromPm25(9.04), "PM2.5 is truncated to 0.1 first")
        assertEquals(50, Aqi.fromPm10(54.9)); assertEquals(101, Aqi.fromPm10(155.0)); assertEquals(500, Aqi.fromPm10(900.0))
        assertNull(Aqi.fromPm25(-1.0))
        assertEquals("Unhealthy for sensitive groups", Aqi.category(120)); assertEquals("Good", Aqi.category(42))
        val r = Aqi.of(listOf(SensorReading("PM2.5", 12.0, "µg/m³"), SensorReading("PM10", 160.0, "µg/m³")))
        assertEquals(103, r?.value); assertEquals("PM10", r?.pollutant)
        assertNull(Aqi.of(listOf(SensorReading("CO₂", 600.0, "ppm"))))
        I18n.override = "en"
        assertEquals("US AQI 56 · Moderate (PM2.5, estimate from the latest reading)", Aqi.line(Aqi.Result(56, "Moderate", "PM2.5")))
    }

    @Test fun hopHistogramAndMapFilters() {
        assertEquals(listOf(2, 1, 0, 0, 0, 0, 0, 2, 2), HopHistogram.counts(listOf(0, 0, 1, 7, 9, null, -1)))
        I18n.override = "en"
        assertEquals("4 nodes · 1 direct · 1.3 hops on average", HopHistogram.summary(listOf(0, 1, 3, null)))
        assertTrue(MapNodeFilter.keep(0, "Hilltop (repeater)", "DIRECT", "INFRA"))
        assertFalse(MapNodeFilter.keep(2, "Hilltop (repeater)", "DIRECT", "ALL"))
        assertFalse(MapNodeFilter.keep(null, "Anna", "RELAYED", "ALL"))
        assertTrue(MapNodeFilter.keep(3, "Anna", "RELAYED", "PEOPLE"))
        assertFalse(MapNodeFilter.keep(3, "Library (room)", "ALL", "PEOPLE"))
        assertEquals(3, MapNodeFilter.count("DIRECT", "ALL", true, false, true))
    }

    @Test fun chatOptionsKeepTriesAndTimestamps() {
        val o = ChatOptions(directAttempts = 7, floodAttempts = 2, fullTimestamps = true)
        assertEquals(o, ChatOptions.fromJson(o.toJson()))
        assertEquals(ChatOptions(), ChatOptions.fromJson("{\"retry\":true}"), "old settings keep the defaults")
        assertEquals(10, ChatOptions.fromJson("{\"directTries\":99}").directAttempts)
    }

    @Test fun newTextTranslated() {
        for (m in listOf(I18nStreamline.nb, I18nStreamline.fr, I18nStreamline.de)) assertEquals(I18nStreamline.es.keys, m.keys)
        I18n.override = "es"; assertEquals("Abrir todo", tr("Expand all"))
        I18n.override = "nb"; assertEquals("Hopp fra deg", tr("Hops from you"))
        I18n.override = "fr"; assertEquals("Marquer comme non lu", tr("Mark as unread"))
        I18n.override = "de"; assertEquals("Nicht weiter versuchen", tr("Stop trying"))
    }
}
