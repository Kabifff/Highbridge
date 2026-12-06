// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.web.compat

/** Browser clock and randomness for the Java stand-ins. */
internal fun jsNowMs(): Double = js("Date.now()")
internal fun jsPerfNowMs(): Double = js("(typeof performance !== 'undefined' ? performance.now() : Date.now())")
/** One cryptographically strong 32-bit value (crypto.getRandomValues). */
internal fun jsRandomU32(): Double = js("crypto.getRandomValues(new Uint32Array(1))[0]")

object Clock {
    fun nowMs(): Long = jsNowMs().toLong()
    fun nanoTime(): Long = (jsPerfNowMs() * 1_000_000.0).toLong()
}

object StrongRandom {
    fun nextInt(): Int = jsRandomU32().toLong().toInt()
    fun nextBytes(b: ByteArray) {
        var i = 0
        while (i < b.size) {
            var r = nextInt()
            var k = 0
            while (k < 4 && i < b.size) { b[i++] = r.toByte(); r = r ushr 8; k++ }
        }
    }
}
