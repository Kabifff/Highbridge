// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import org.highbridge.app.ui.ActivityLog
import org.highbridge.app.ui.CrashReports
import java.io.File
import java.lang.management.ManagementFactory
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Crash, freeze and problem reports on Windows and Mac (see [CrashReports]). Crashes are caught on every thread; a
 * watchdog notices when the window stops responding and saves what it was stuck on.
 */
object DesktopReports {
    @Volatile var hub: Hub? = null
    @Volatile var nav: Nav? = null

    fun platform() = "${System.getProperty("os.name")} ${System.getProperty("os.version")} (${System.getProperty("os.arch")})" +
        (if (Install.portable) " · portable" else "")

    /** Before anything else: crashes while starting up are saved too. */
    fun start(dataDir: File) {
        ActivityLog.start(File(dataDir, "reports"))
        CrashReports.catchCrashes()
    }

    fun install(dataDir: File, store: Store) {
        CrashReports.install(CrashReports.Setup(File(dataDir, "reports"), AppInfo.version, platform(),
            policy = { CrashReports.Policy.of(store.settings.value.reportPolicy) },
            setPolicy = { p -> setPolicy(store, p) },
            state = { state() },
            fatal = { t -> t.name == "main" || t.name.startsWith("AWT-EventQueue") }))
        ActivityLog.add("app", "Started Highbridge ${AppInfo.version} on ${platform()}")
        CrashReports.sendSoon(10_000)
        FreezeWatch.start()
        // For checking reports by hand: -Dhb.testCrash=true throws a test error in the background soon after start.
        if (System.getProperty("hb.testCrash") == "true") Thread({
            Thread.sleep(3_000); throw IllegalStateException("Test error for checking crash reports")
        }, "hb-test-crash").apply { isDaemon = true }.start()
    }

    fun setPolicy(store: Store, p: CrashReports.Policy) {
        store.updateSettings { it.copy(reportPolicy = p.key) }
        ActivityLog.add("settings", "Crash reports: ${p.key}")
        CrashReports.policyChanged(p)
    }

    /** What a crash or problem report says about the app at that moment. Nothing personal. */
    fun state(): String = buildString {
        val h = hub
        if (h != null) append(runCatching { desktopDiagnostics(h) }.getOrDefault(""))
        else appendLine("Highbridge ${AppInfo.version} for ${if (Install.isMacOS) "macOS" else "Windows"}, still starting")
        nav?.let { appendLine("Screen: ${it.screen.name.lowercase()}" + if (it.radioSettings != null) " (radio settings)" else if (it.node != null) " (node details)" else "") }
        appendLine("Running for: ${ManagementFactory.getRuntimeMXBean().uptime / 60_000} min")
        val rt = Runtime.getRuntime()
        appendLine("Memory: ${(rt.totalMemory() - rt.freeMemory()) shr 20} MB used of ${rt.maxMemory() shr 20} MB")
        h?.store?.settings?.value?.let { s -> appendLine("Power saving: ${s.powerSaving}; link previews: ${if (s.linkPreviews) "on" else "off"}") }
    }
}

/**
 * Notices when the window stops responding: every few seconds it asks the window's thread to tick, and if it hasn't
 * after [LIMIT_S] seconds (and still hasn't a little later, so a computer waking from sleep doesn't count), it saves a
 * freeze report with what that thread was stuck on.
 */
object FreezeWatch {
    const val LIMIT_S = 10L
    @Volatile private var started = false

    fun start() {
        if (started) return
        started = true
        Thread({
            while (true) {
                runCatching { check() }
                Thread.sleep(5_000)
            }
        }, "hb-freeze-watch").apply { isDaemon = true }.start()
    }

    private fun tick(): CountDownLatch = CountDownLatch(1).also { l -> javax.swing.SwingUtilities.invokeLater { l.countDown() } }

    private fun check() {
        val first = tick()
        if (first.await(LIMIT_S, TimeUnit.SECONDS)) return
        if (tick().await(3, TimeUnit.SECONDS)) return // it was asleep, or caught up
        val since = System.currentTimeMillis() - (LIMIT_S + 3) * 1000
        val edt = Thread.getAllStackTraces().entries.firstOrNull { it.key.name.startsWith("AWT-EventQueue") }
        val trace = edt?.let { (t, frames) -> "\"window\" thread ${t.state}\n" + frames.take(80).joinToString("\n") { "\tat $it" } } ?: "(window thread not found)"
        val top = edt?.value?.firstOrNull { it.className.startsWith("org.highbridge") }
            ?.let { it.className.substringAfterLast('.').substringBefore('$') + "." + it.methodName }
        ActivityLog.add("freeze", "Window not responding for $LIMIT_S s")
        CrashReports.recordTrace(CrashReports.Kind.FREEZE, "Froze: window not responding" + (top?.let { " in $it" } ?: ""), "window",
            trace, ActivityLog.recent(150), since)
        val stuck = System.currentTimeMillis()
        first.await() // wait for it to come back before watching again
        ActivityLog.add("freeze", "Window responding again after ${(System.currentTimeMillis() - stuck) / 1000 + LIMIT_S + 3} s")
        CrashReports.sendSoon()
    }
}
