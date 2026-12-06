// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
// A browser can't block a thread, so the app tests' `fun test() = runBlocking { … }` returns a promise that
// kotlin.test waits for. Timing is real (not virtual), exactly as runBlocking is on the JVM.
@file:OptIn(DelicateCoroutinesApi::class)
package kotlinx.coroutines

import kotlin.js.Promise

/**
 * In Node, timers left behind by a finished test (a simulated radio's polling loop, say) would keep the process
 * alive after the last test, as they never do on the JVM. Timers are made "unref" so they don't, and the process
 * is kept alive on purpose only while a test is running (plus a moment for the next one to start).
 */
private fun testStarted(): Unit = js("""{
  const g = globalThis;
  if (!g.__hbPatched && typeof process !== 'undefined' && process.versions && process.versions.node) {
    g.__hbPatched = true;
    const st = g.setTimeout, si = g.setInterval;
    g.__hbSt = st; g.__hbSi = si; g.__hbKeep = 0;
    g.setTimeout = function () { const t = st.apply(this, arguments); if (t && t.unref) t.unref(); return t; };
    g.setInterval = function () { const t = si.apply(this, arguments); if (t && t.unref) t.unref(); return t; };
  }
  if (g.__hbPatched && g.__hbKeep++ === 0) g.__hbTimer = g.__hbSi.call(g, () => {}, 1000000);
}""")

private fun testFinished(): Unit = js("""{
  const g = globalThis;
  if (g.__hbPatched && --g.__hbKeep === 0) { clearInterval(g.__hbTimer); g.__hbSt.call(g, () => {}, 200); }
}""")

fun <T> runBlocking(block: suspend CoroutineScope.() -> T): Promise<JsAny?> {
    testStarted()
    return GlobalScope.promise {
        try { block(); null } finally { testFinished() }
    }
}
