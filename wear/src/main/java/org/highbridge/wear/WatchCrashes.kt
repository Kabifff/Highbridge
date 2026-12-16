// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.wear

import android.content.Context
import android.os.Build
import org.json.JSONObject
import java.io.File
import java.time.Instant

/**
 * Crashes on the watch: saved when they happen, then handed to the phone the next time the watch app opens. The
 * phone treats them like its own reports (it cleans them and asks first, or sends them, as you chose there).
 */
object WatchCrashes {
    private val recent = ArrayDeque<String>()

    /** A plain fact about what the watch app was doing, like "screen: conversation". Never names or messages. */
    fun note(line: String) = synchronized(recent) {
        recent.addLast(Instant.now().toString() + " [watch] " + line)
        while (recent.size > 40) recent.removeFirst()
    }

    private var installed = false

    @Synchronized
    fun install(ctx: Context) {
        if (installed) return
        val file = File(ctx.filesDir, "crash.json")
        val version = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "?"
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                file.writeText(JSONObject()
                    .put("time", System.currentTimeMillis()).put("thread", t.name).put("trace", e.stackTraceToString().take(14_000))
                    .put("device", "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}").put("version", version)
                    .put("activity", synchronized(recent) { recent.joinToString("\n") }).toString())
            }
            previous?.uncaughtException(t, e)
        }
        installed = true
        note("started, watch app $version")
    }

    /** Hands a saved crash to the phone; it's deleted once the phone has it. */
    suspend fun sendWaiting(ctx: Context, link: PhoneLink) {
        val file = File(ctx.filesDir, "crash.json")
        if (!file.exists()) return
        val body = runCatching { file.readText() }.getOrNull() ?: return
        if (link.send(PhoneLink.PATH_REPORT, body)) file.delete()
    }
}
