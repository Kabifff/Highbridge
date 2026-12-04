// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import org.highbridge.app.ui.ActivityLog
import org.highbridge.app.ui.CrashReports
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Crash reports on Windows and Mac: which errors count as crashes, and the state a report describes. */
class DesktopReportsTest {
    @Test fun onlyTheMainAndWindowThreadsCrashTheApp() {
        val dir = kotlin.io.path.createTempDirectory("reports").toFile()
        CrashReports.resetForTests()
        CrashReports.install(CrashReports.Setup(dir, "0.16.0", DesktopReports.platform(), policy = { CrashReports.Policy.ASK }, setPolicy = {},
            state = { DesktopReports.state() }, fatal = { t -> t.name == "main" || t.name.startsWith("AWT-EventQueue") }))
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, _ -> }
        try {
            CrashReports.catchCrashes()
            fun fail(name: String, cls: String) {
                val t = Thread({
                    throw IllegalStateException("x").apply { stackTrace = arrayOf(StackTraceElement("org.highbridge.desktop.$cls", "run", "$cls.kt", 1)) }
                }, name)
                t.start(); t.join()
            }
            fail("hb-worker", "Worker")
            fail("AWT-EventQueue-0", "Window")
            val kinds = CrashReports.pending.value.associate { it.thread to it.kind }
            assertEquals(CrashReports.Kind.PROBLEM, kinds["hb-worker"])
            assertEquals(CrashReports.Kind.CRASH, kinds["AWT-EventQueue-0"])
            // Before the hub exists, the state still says something useful.
            val state = CrashReports.pending.value.first().state
            assertTrue("still starting" in state, state)
            assertTrue("Memory:" in state, state)
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
            CrashReports.resetForTests(); ActivityLog.clear(); dir.deleteRecursively()
        }
    }
}
