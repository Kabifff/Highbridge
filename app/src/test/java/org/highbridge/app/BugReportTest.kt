// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app

import org.highbridge.app.ui.BugReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BugReportTest {
    @Test fun redactionKeepsNodeIdsAndDropsPrivateThings() {
        val line = "Got !a1b2c3d4 at 44.951234,-93.091234 key=AAcOFRwjKjE4P0ZNVFtiaXB3foWMk5qhqK+2vcTL0tk= msg=meet at the park"
        val r = BugReport.redact(line)
        assertTrue(r, r.contains("!a1b2c3d4"))
        assertFalse(r, r.contains("44.95")); assertFalse(r, r.contains("93.09"))
        assertFalse(r, r.contains("AAcOFRwj")); assertFalse(r, r.contains("park"))
        assertEquals("password=[hidden] then", BugReport.redact("password=hunter2 then"))
        assertEquals("from [email]", BugReport.redact("from someone@example.com"))
        assertEquals("pub [code]", BugReport.redact("pub " + "ab".repeat(32)))
        assertEquals("latitude_i=[position], longitude_i=[position]", BugReport.redact("latitude_i=449512345, longitude_i=-930912345"))
    }

    @Test fun jsonEscapesEverything() {
        val r = BugReport.Report("0.12.0", "Win \"11\"", "Crash\n\tnow", "a\\b", "", "", "x\u0001y", "")
        val j = BugReport.json(r)
        assertTrue(j, j.startsWith("{\"v\":1,\"app\":\"Highbridge\","))
        assertTrue(j, j.contains("\"title\":\"Crash\\n\\tnow\""))
        assertTrue(j, j.contains("\"platform\":\"Win \\\"11\\\"\""))
        assertTrue(j, j.contains("\"details\":\"a\\\\b\""))
        assertTrue(j, j.contains("x\\u0001y"))
    }

    @Test fun emailBodyFitsALink() {
        val r = BugReport.Report("0.12.0", "Android 15", "Crash", "Long story", "", "", "facts", "log line\n".repeat(500))
        val b = BugReport.emailBody(r)
        assertTrue(b.length <= 1800)
        assertTrue(b.endsWith("[…shortened]"))
        assertTrue(b.startsWith("Long story"))
    }
}
