// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.web.compat

/** Browser clock, randomness and threading for the Java stand-ins. */
internal fun jsNowMs(): Double = js("Date.now()")
internal fun jsPerfNowMs(): Double = js("(typeof performance !== 'undefined' ? performance.now() : Date.now())")
/** One cryptographically strong 32-bit value (crypto.getRandomValues). */
internal fun jsRandomU32(): Double = js("crypto.getRandomValues(new Uint32Array(1))[0]")
internal fun jsOffsetMinutes(ms: Double): Int = js("-new Date(ms).getTimezoneOffset()")
internal fun jsZoneName(ms: Double): String =
    js("(() => { try { const p = new Intl.DateTimeFormat('en-US', { timeZoneName: 'short' }).formatToParts(new Date(ms)).find(x => x.type === 'timeZoneName'); return p ? p.value : ''; } catch (e) { return ''; } })()")

actual object Clock {
    actual fun nowMs(): Long = jsNowMs().toLong()
    actual fun nanoTime(): Long = (jsPerfNowMs() * 1_000_000.0).toLong()
}

actual object StrongRandom {
    actual fun nextInt(): Int = jsRandomU32().toLong().toInt()
    actual fun nextBytes(b: ByteArray) {
        var i = 0
        while (i < b.size) {
            var r = nextInt()
            var k = 0
            while (k < 4 && i < b.size) { b[i++] = r.toByte(); r = r ushr 8; k++ }
        }
    }
}

/** One thread in the browser: nothing to lock. */
actual object CompatLock {
    actual fun lock() {}
    actual fun unlock() {}
}

actual object RadioThread {
    actual val dispatcher: kotlinx.coroutines.CoroutineDispatcher get() = kotlinx.coroutines.Dispatchers.Default
}

actual object LocalZone {
    actual fun offsetSeconds(ms: Long): Int = jsOffsetMinutes(ms.toDouble()) * 60
    actual fun abbreviation(ms: Long): String? = jsZoneName(ms.toDouble()).ifBlank { null }
}
