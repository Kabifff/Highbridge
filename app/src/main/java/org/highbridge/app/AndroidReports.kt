// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import org.highbridge.app.ui.ActivityLog
import org.highbridge.app.ui.CrashReports
import org.highbridge.app.ui.I18n
import org.highbridge.core.protocol.ConnectionState
import org.highbridge.protocol.meshcore.MeshCoreRadio
import org.highbridge.protocol.meshtastic.MeshtasticRadio
import java.io.File

/**
 * Crash, freeze and problem reports on Android (see [CrashReports]). Installed first thing when the app starts, so
 * even a crash while starting up is saved. Freezes ("app not responding") and crashes in native code end the app
 * without a Java error to catch, so Android's own record of how the app last ended is read on the next start.
 */
object AndroidReports {
    /** The screen showing now, as its route pattern ("chat/{conv}"), never the conversation or node it shows. */
    @Volatile var screen: String = "start"
    val policy = MutableStateFlow(CrashReports.Policy.ASK)
    private const val PREFS = "reports"

    fun dir(ctx: Context) = File(ctx.filesDir, "reports")

    fun install(app: HighbridgeApp) {
        val sp = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        policy.value = CrashReports.Policy.of(sp.getString("policy", null))
        ActivityLog.start(dir(app))
        CrashReports.install(CrashReports.Setup(dir(app), BuildConfig.VERSION_NAME, platform(),
            policy = { policy.value }, setPolicy = { setPolicy(app, it) }, state = { state(app) }))
        CrashReports.catchCrashes()
        ActivityLog.add("app", "Started Highbridge ${BuildConfig.VERSION_NAME} (${BuildConfig.FLAVOR}) on ${platform()}")
        runCatching { readExits(app, sp) }
    }

    fun setPolicy(ctx: Context, p: CrashReports.Policy) {
        policy.value = p
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("policy", p.key).apply()
        ActivityLog.add("settings", "Crash reports: ${p.key}")
        CrashReports.policyChanged(p)
    }

    fun platform() = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}"

    /** App, device and radio facts for a bug report. Nothing personal: no names, keys, messages or positions. */
    fun diagnostics(app: HighbridgeApp): String = buildString {
        appendLine("Highbridge ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}, ${BuildConfig.FLAVOR}${if (BuildConfig.DEBUG) ", debug" else ""})")
        appendLine("Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT}, ${Build.MANUFACTURER} ${Build.MODEL}")
        appendLine("Language: ${I18n.lang()}")
        val radios = runCatching { app.radios.radios.value }.getOrNull() ?: run { appendLine("Radios: not started yet"); return@buildString }
        if (radios.isEmpty()) appendLine("No radio connected")
        radios.forEach { (p, r) ->
            val state = when (val s = r.connectionState.value) { is ConnectionState.Connected -> "connected"; is ConnectionState.Error -> "error: ${s.message.take(80)}"; else -> s.javaClass.simpleName }
            append("$p: ${r.deviceInfo.value ?: "unknown device"}, $state")
            if (app.radios.tcpHosts.containsKey(p)) append(", Wi-Fi")
            when (r) {
                is MeshtasticRadio -> r.settings.value.let { s ->
                    append(", role ${s.device?.role?.name ?: "?"}, region ${s.lora?.region?.name ?: "?"}, " + if (s.lora?.use_preset == false) "custom radio settings" else "preset ${s.lora?.modem_preset?.name ?: "?"}")
                }
                is MeshCoreRadio -> r.settings.value.device?.let { d -> append(", firmware code ${d.firmwareCode}") }
            }
            appendLine()
        }
    }

    /** What a crash or problem report says about the app at that moment. */
    fun state(app: HighbridgeApp): String = buildString {
        append(runCatching { diagnostics(app) }.getOrDefault("Highbridge ${BuildConfig.VERSION_NAME}\n"))
        appendLine("Screen: $screen")
        val upMin = (SystemClock.uptimeMillis() - android.os.Process.getStartUptimeMillis()) / 60_000
        appendLine("Running for: $upMin min")
        val rt = Runtime.getRuntime()
        appendLine("Memory: ${(rt.totalMemory() - rt.freeMemory()) shr 20} MB used of ${rt.maxMemory() shr 20} MB")
        runCatching { appendLine("Power plan: ${app.prefs.powerProfile.value}") }
        runCatching { appendLine("Link previews: ${if (app.prefs.linkPreviews.value) "on" else "off"}") }
    }

    /** Freezes and native crashes since the last start, from Android's record of how the app ended (Android 11+). */
    private fun readExits(ctx: Context, sp: android.content.SharedPreferences) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val now = System.currentTimeMillis()
        val since = sp.getLong("exitsSeen", 0L)
        sp.edit().putLong("exitsSeen", now).apply()
        if (since == 0L) return // first start with reports: older endings are from before
        val am = ctx.getSystemService(ActivityManager::class.java) ?: return
        for (e in am.getHistoricalProcessExitReasons(ctx.packageName, 0, 8)) {
            if (e.timestamp <= since || e.processName != ctx.packageName) continue
            when (e.reason) {
                ApplicationExitInfo.REASON_ANR -> {
                    val trace = runCatching { e.traceInputStream?.bufferedReader()?.use { it.readText() } }.getOrNull().orEmpty()
                    val main = mainThread(trace)
                    val top = main.lineSequence().map { it.trim() }.firstOrNull { it.startsWith("at org.highbridge") }
                        ?.removePrefix("at ")?.substringBefore('(')?.let { it.substringBeforeLast('.').substringAfterLast('.').substringBefore('$') + "." + it.substringAfterLast('.') }
                    CrashReports.recordTrace(CrashReports.Kind.FREEZE, "Froze: not responding" + (top?.let { " in $it" } ?: ""), "main",
                        "Android: app not responding (${e.description ?: "no details"})\n" + main.ifBlank { "(no trace)" }, ActivityLog.previousRun, e.timestamp)
                }
                ApplicationExitInfo.REASON_CRASH_NATIVE ->
                    CrashReports.recordTrace(CrashReports.Kind.CRASH, "Crash in native code", "",
                        "Android: crash in native code (${e.description ?: "no details"}, status ${e.status})", ActivityLog.previousRun, e.timestamp)
            }
        }
    }

    /** The main thread's part of an Android "not responding" trace. */
    fun mainThread(trace: String): String {
        val lines = trace.lines()
        val start = lines.indexOfFirst { it.startsWith("\"main\"") }
        if (start < 0) return trace.take(4_000)
        val end = (start + 1 until lines.size).firstOrNull { lines[it].isBlank() } ?: lines.size
        return lines.subList(start, minOf(end, start + 120)).joinToString("\n")
    }

    /** A crash the watch saved and sent over: queued here under the phone's choice. */
    fun fromWatch(json: String) = runCatching {
        val o = org.json.JSONObject(json)
        val trace = o.optString("trace")
        val first = trace.lineSequence().firstOrNull().orEmpty()
        val cls = first.substringBefore(':').substringAfterLast('.').ifBlank { "Error" }
        val top = trace.lineSequence().map { it.trim() }.firstOrNull { it.startsWith("at org.highbridge") }
            ?.removePrefix("at ")?.substringBefore('(')?.let { it.substringBeforeLast('.').substringAfterLast('.').substringBefore('$') + "." + it.substringAfterLast('.') }
        CrashReports.recordTrace(CrashReports.Kind.CRASH, "Crash on the watch: $cls" + (top?.let { " in $it" } ?: ""), o.optString("thread"), trace,
            o.optString("activity").lines().filter { it.isNotBlank() }, o.optLong("time").takeIf { it > 0 },
            platform = "Wear OS · " + o.optString("device") + " · watch app " + o.optString("version"), source = "watch")
        CrashReports.sendSoon()
    }
}
