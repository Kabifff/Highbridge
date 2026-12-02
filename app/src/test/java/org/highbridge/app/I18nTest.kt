// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app

import org.highbridge.app.ui.I18n
import org.highbridge.app.ui.durationLabel
import org.highbridge.app.ui.tr
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class I18nTest {
    @After fun reset() { I18n.override = null; I18n.refreshSystem(Locale.ENGLISH) }

    @Test fun durations() {
        I18n.override = "en"
        assertEquals("1 hour", durationLabel(60))
        assertEquals("12 hours", durationLabel(720))
        assertEquals("1 day", durationLabel(1440))
        assertEquals("7 days", durationLabel(10080))
        I18n.override = "es"
        assertEquals("7 días", durationLabel(10080))
        I18n.override = "nb"
        assertEquals("2 timer", durationLabel(120))
    }

    @Test fun languageFollowsSystemUntilOverridden() {
        I18n.refreshSystem(Locale.forLanguageTag("nb-NO"))
        assertEquals("Språk", tr("Language"))
        I18n.override = "es"
        assertEquals("Idioma", tr("Language"))
        I18n.override = ""          // blank means follow the phone again
        assertEquals("Språk", tr("Language"))
        I18n.refreshSystem(Locale.forLanguageTag("no"))
        assertEquals("nb", I18n.lang())
    }
}
