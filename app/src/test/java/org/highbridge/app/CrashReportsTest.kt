// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app

import kotlinx.coroutines.runBlocking
import org.highbridge.app.ui.ActivityLog
import org.highbridge.app.ui.CrashReports
import org.highbridge.app.ui.CrashReports.Kind
import org.highbridge.app.ui.CrashReports.Policy
import org.highbridge.app.ui.Scrub
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class CrashReportsTest {
    private lateinit var dir: File
    private var policy = Policy.ASK
    private val sent = mutableListOf<CrashReports.Report>()
    private var online = true
    private var now = 1_764_800_000_000L

    private fun setup() = CrashReports.install(CrashReports.Setup(dir, "0.16.0", "Android 15 (API 35) · Test Phone",
        policy = { policy }, setPolicy = { policy = it }, state = { "Screen: chats\nRadios: MESHCORE connected" }))

    @Before fun start() {
        dir = kotlin.io.path.createTempDirectory("reports").toFile()
        CrashReports.resetForTests()
        CrashReports.clock = { now }
        CrashReports.pauseBetweenMs = 0
        CrashReports.sender = { r -> if (online) { sent += r; Result.success("HB-TEST") } else Result.failure(java.io.IOException("offline")) }
        ActivityLog.clear()
        setup()
    }

    @After fun end() { CrashReports.resetForTests(); CrashReports.clock = System::currentTimeMillis; dir.deleteRecursively() }

    private fun boom(message: String = "Radio said 'Bob' at 44.95372, -93.09002"): Throwable =
        IllegalStateException(message, IllegalArgumentException("Bad key psk=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="))

    @Test fun nothingPersonalLeavesTheDevice() {
        val line = "Ann (!a1b2c3d4) at 192.168.1.40 / fe80:0:0:0:1:2:3:4 via AA:BB:CC:DD:EE:FF said \"meet at the park\" " +
            "in C:\\Users\\chris\\AppData and /Users/chris/Library; https://example.com/x?token=abc ann@example.com 44.95372, -93.09002 " +
            "key 3q2+7wAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA= text=hello there"
        val s = Scrub.strict(line)
        listOf("!a1b2c3d4", "192.168.1.40", "fe80", "AA:BB", "meet at the park", "chris", "token=abc", "ann@example.com", "44.95372", "3q2+7w", "hello there")
            .forEach { assertFalse("$it still in: $s", it in s) }
        listOf("[node]", "[ip]", "[device]", "[text]", "[user]", "https://example.com/[…]", "[email]", "[position]", "[code]", "text=[message]")
            .forEach { assertTrue("$it missing in: $s", it in s) }
        // Code names are kept, even long ones, and so are an apostrophe and the lines of a stack trace.
        assertEquals("JobCancellationException in ComposableSingletonsKt can't wait", Scrub.strict("JobCancellationException in ComposableSingletonsKt can't wait"))
        val trace = boom().stackTraceToString()
        val clean = Scrub.trace(trace)
        assertTrue(clean.lines().filter { it.trim().startsWith("at ") } == trace.lines().filter { it.trim().startsWith("at ") })
        assertFalse("Bob" in clean); assertFalse("44.95372" in clean); assertFalse("AAAAAAAAAAAAAAAAAAAA" in clean)
        assertTrue("java.lang.IllegalStateException: Radio said [text] at [position], [position]" in clean)
    }

    @Test fun theSameBugHasTheSameSignature() {
        fun at(line: Int, method: String = "onPacket") = IllegalStateException("x").apply {
            stackTrace = arrayOf(StackTraceElement("org.highbridge.app.radio.RadioManager", method, "RadioManager.kt", line))
        }
        assertEquals(CrashReports.signature(at(10)), CrashReports.signature(at(99)))
        assertNotEquals(CrashReports.signature(at(10)), CrashReports.signature(at(10, "attach")))
        assertNotEquals(CrashReports.signature(at(10)), CrashReports.signature(IllegalArgumentException("x").apply { stackTrace = at(10).stackTrace }))
    }

    @Test fun reportsAreKeptAndCounted() {
        ActivityLog.add("radio", "MC: connected to Ann's radio at 10.0.0.5")
        val e = boom()
        val r = CrashReports.record(Kind.CRASH, e, "main")!!
        assertTrue(r.title.startsWith("Crash: IllegalStateException in CrashReportsTest."))
        assertTrue("[ip]" in r.activity); assertFalse("10.0.0.5" in r.activity)
        assertEquals("Screen: chats\nRadios: MESHCORE connected", r.state)
        CrashReports.record(Kind.CRASH, e, "main")
        assertEquals("one report, counted twice", 1, CrashReports.pending.value.size)
        assertEquals(2, CrashReports.pending.value.single().count)
        assertEquals(1, dir.listFiles { f -> f.name.endsWith(".report") }!!.size)
        // Still there after a restart.
        CrashReports.resetForTests(); setup()
        assertEquals(listOf(2), CrashReports.pending.value.map { it.count })
        val text = CrashReports.text(CrashReports.pending.value.single())
        listOf("Highbridge crash report", "== Error ==", "== App state ==", "== Recent activity, oldest first ==", "happened 2 times").forEach { assertTrue(it, it in text) }
        val json = CrashReports.json(CrashReports.pending.value.single())
        listOf("\"v\":1", "\"app\":\"Highbridge\"", "\"kind\":\"crash\"", "\"version\":\"0.16.0\"", "\"count\":\"2\"", "\"signature\":\"").forEach { assertTrue(it, it in json) }
        assertFalse("one line, newlines escaped", '\n' in json)
    }

    @Test fun offMeansNothingIsMade() {
        CrashReports.record(Kind.CRASH, boom(), "main")
        policy = Policy.OFF; CrashReports.policyChanged(Policy.OFF)
        assertTrue(CrashReports.pending.value.isEmpty())
        assertNull(CrashReports.record(Kind.CRASH, boom(), "main"))
        assertEquals(0, dir.listFiles { f -> f.name.endsWith(".report") }!!.size)
    }

    @Test fun dontSendStopsAskingAboutThatBug() = runBlocking {
        CrashReports.record(Kind.PROBLEM, boom(), "main", "Handling a received message")
        CrashReports.dontSend()
        assertTrue(CrashReports.pending.value.isEmpty())
        assertNull("the same problem isn't offered again", CrashReports.record(Kind.PROBLEM, boom(), "main", "Handling a received message"))
        val other = RuntimeException("other").apply { stackTrace = arrayOf(StackTraceElement("org.highbridge.app.Other", "run", "Other.kt", 1)) }
        assertTrue("a different one is", CrashReports.record(Kind.PROBLEM, other, "main", "Elsewhere") != null)
        assertEquals(0, sent.size)
    }

    @Test fun askMeansNothingGoesUntilSend() = runBlocking {
        CrashReports.record(Kind.CRASH, boom(), "main")
        CrashReports.sendSoon(0); kotlinx.coroutines.delay(200)
        assertEquals("asking: nothing sent by itself", 0, sent.size)
        assertEquals(1, CrashReports.flush(force = true))
        assertEquals(1, sent.size); assertTrue(CrashReports.pending.value.isEmpty())
        assertEquals(0, dir.listFiles { f -> f.name.endsWith(".report") }!!.size)
    }

    @Test fun revocationStopsAutomaticDelivery() = runBlocking {
        policy = Policy.AUTO
        CrashReports.record(Kind.CRASH, boom(), "main")
        policy = Policy.ASK
        CrashReports.policyChanged(policy)
        assertEquals(0, CrashReports.flush(force = false))
        assertEquals(0, CrashReports.flush(force = true, approved = emptySet()))
        assertTrue(sent.isEmpty())
        CrashReports.dontSend()
        assertTrue(CrashReports.pending.value.isEmpty())
    }

    @Test fun automaticSendingHasLimits() = runBlocking {
        policy = Policy.AUTO
        val e = boom()
        CrashReports.record(Kind.CRASH, e, "main")
        assertEquals(1, CrashReports.flush(force = false))
        // The same bug again within a day waits, and is counted.
        CrashReports.record(Kind.CRASH, e, "main"); CrashReports.record(Kind.CRASH, e, "main")
        assertEquals(0, CrashReports.flush(force = false))
        now += CrashReports.SAME_BUG_EVERY_MS + 1
        assertEquals(1, CrashReports.flush(force = false))
        assertEquals(2, sent.last().count)
        // At most ten a day, however many different bugs.
        now += 24 * 3_600_000L + 1
        repeat(12) { i -> CrashReports.record(Kind.PROBLEM, RuntimeException("p$i").apply { stackTrace = arrayOf(StackTraceElement("org.highbridge.app.P$i", "run", "P.kt", 1)) }, "main", "Task $i") }
        assertEquals(10, CrashReports.flush(force = false))
        assertEquals(2, CrashReports.pending.value.size)
        // No internet: nothing is lost, and it goes later.
        online = false
        now += 24 * 3_600_000L + 1
        assertEquals(0, CrashReports.flush(force = false))
        assertEquals(2, CrashReports.pending.value.size)
        online = true
        assertEquals(2, CrashReports.flush(force = false))
        assertTrue(CrashReports.pending.value.isEmpty())
    }

    @Test fun differentProblemsInTheSameMillisecondAreAllKept() {
        // Every report here gets the same time, so only the random part of their names tells them apart.
        repeat(40) { round ->
            CrashReports.discardPending()
            repeat(CrashReports.MAX_PENDING) { i ->
                CrashReports.record(Kind.PROBLEM, RuntimeException("q$i").apply { stackTrace = arrayOf(StackTraceElement("org.highbridge.app.Q$i", "run", "Q.kt", 1)) }, "main", "Task $i")
            }
            assertEquals("round $round", CrashReports.MAX_PENDING, CrashReports.pending.value.map { it.id }.toSet().size)
        }
    }

    @Test fun alwaysSendSwitchesToAutomatic() = runBlocking {
        CrashReports.record(Kind.FREEZE, boom(), "main")
        CrashReports.sendAlways()
        kotlinx.coroutines.withTimeout(5_000) { while (sent.isEmpty()) kotlinx.coroutines.delay(20) }
        assertEquals(Policy.AUTO, policy)
        assertEquals(Kind.FREEZE, sent.single().kind)
    }

    @Test fun crashesOnAnyThreadAreSaved() {
        val before = Thread.getDefaultUncaughtExceptionHandler()
        var passedOn = false
        Thread.setDefaultUncaughtExceptionHandler { _, _ -> passedOn = true }
        try {
            CrashReports.catchCrashes()
            val t = Thread({ throw IllegalStateException("worker failed") }, "radio-worker")
            t.start(); t.join()
            assertTrue("the platform still sees the crash", passedOn)
            val r = CrashReports.pending.value.single()
            assertEquals(Kind.CRASH, r.kind); assertEquals("radio-worker", r.thread)
        } finally { Thread.setDefaultUncaughtExceptionHandler(before) }
    }

    @Test fun freezeTracesFromAndroid() {
        val anr = """
            ----- pid 123 at 2026-12-03 -----
            "Signal Catcher" daemon prio=10 tid=4 Runnable
              at dalvik.system.VMStack.getThreadStackTrace(Native method)

            "main" prio=5 tid=1 Blocked
              at org.highbridge.app.radio.RadioManager.sendText(RadioManager.kt:512)
              - waiting to lock <0x0abc> (a java.lang.Object) held by thread 17
              at org.highbridge.app.ui.screens.ChatsKt.ChatScreen(Chats.kt:330)

            "binder" prio=5 tid=9 Native
        """.trimIndent()
        val main = AndroidReports.mainThread(anr)
        assertTrue(main.startsWith("\"main\""))
        assertTrue("ChatScreen" in main); assertFalse("Signal Catcher" in main); assertFalse("binder" in main)
        val r = CrashReports.recordTrace(Kind.FREEZE, "Froze: not responding in RadioManager.sendText", "main", main, listOf("t [screen] chat/{conv}"), now)!!
        assertTrue("at org.highbridge.app.radio.RadioManager.sendText(RadioManager.kt:512)" in r.trace)
        assertEquals(r.signature, CrashReports.recordTrace(Kind.FREEZE, "Froze: not responding in RadioManager.sendText", "main", main, emptyList(), now)!!.signature)
        assertEquals(2, CrashReports.pending.value.single().count)
    }

    @Test fun theActivityLogIsShortCleanAndSurvivesARestart() {
        val logDir = File(dir, "log")
        ActivityLog.start(logDir)
        repeat(320) { ActivityLog.add("screen", "chats $it") }
        ActivityLog.add("radio", "Connected to 192.168.1.9 as !deadbeef")
        val recent = ActivityLog.recent()
        assertEquals(300, recent.size)
        assertTrue(recent.last().endsWith("[radio] Connected to [ip] as [node]"))
        Thread.sleep(300) // the file is written in the background
        ActivityLog.start(logDir)
        assertTrue(ActivityLog.previousRun.last().endsWith("[radio] Connected to [ip] as [node]"))
        ActivityLog.clear()
    }
}
