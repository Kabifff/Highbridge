// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.web.compat

import kotlinx.coroutines.CoroutineDispatcher

/** The clock behind System.currentTimeMillis and System.nanoTime for the shared radio code. */
expect object Clock {
    fun nowMs(): Long
    fun nanoTime(): Long
}

/** Cryptographically strong random numbers (channel keys, packet ids). */
expect object StrongRandom {
    fun nextInt(): Int
    fun nextBytes(b: ByteArray)
}

/** The lock behind the stand-in for Java's synchronized. The browser has one thread, so there it does nothing. */
expect object CompatLock {
    fun lock()
    fun unlock()
}

/**
 * Where the shared radio code runs. It was written for the JVM but runs here with stand-ins for Java's collections,
 * which assume one thread at a time, as in the browser. On iPhone it gets a single background thread of its own.
 */
expect object RadioThread {
    val dispatcher: CoroutineDispatcher
}

/** This device's time zone: its offset from UTC at a moment (seconds, east is positive) and its short name then ("CST"). */
expect object LocalZone {
    fun offsetSeconds(ms: Long): Int
    fun abbreviation(ms: Long): String?
}
