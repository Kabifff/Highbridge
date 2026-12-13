// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.web.compat

/** Browser clock, randomness and threading for the Java stand-ins. */
internal fun jsNowMs(): Double = js("Date.now()")
internal fun jsPerfNowMs(): Double = js("(typeof performance !== 'undefined' ? performance.now() : Date.now())")
/** One cryptographically strong 32-bit value (crypto.getRandomValues). */
internal fun jsRandomU32(): Double = js("crypto.getRandomValues(new Uint32Array(1))[0]")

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
