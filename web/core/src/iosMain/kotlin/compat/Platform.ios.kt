// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.web.compat

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.newSingleThreadContext
import platform.Foundation.NSDate
import platform.Foundation.NSRecursiveLock
import platform.Foundation.NSTimeZone
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.localTimeZone
import platform.Foundation.timeIntervalSince1970
import platform.Security.SecRandomCopyBytes
import platform.Security.kSecRandomDefault
import kotlin.time.TimeSource

actual object Clock {
    private val start = TimeSource.Monotonic.markNow()
    actual fun nowMs(): Long = (NSDate().timeIntervalSince1970 * 1000.0).toLong()
    actual fun nanoTime(): Long = start.elapsedNow().inWholeNanoseconds
}

actual object StrongRandom {
    actual fun nextInt(): Int {
        val b = ByteArray(4)
        nextBytes(b)
        return (b[0].toInt() and 0xFF) or ((b[1].toInt() and 0xFF) shl 8) or ((b[2].toInt() and 0xFF) shl 16) or (b[3].toInt() shl 24)
    }

    @OptIn(ExperimentalForeignApi::class)
    actual fun nextBytes(b: ByteArray) {
        if (b.isEmpty()) return
        val ok = b.usePinned { SecRandomCopyBytes(kSecRandomDefault, b.size.toULong(), it.addressOf(0)) }
        check(ok == 0) { "No secure random numbers available" }
    }
}

/** One lock for every synchronized block: coarse, but it can't deadlock, and the blocks are short. */
actual object CompatLock {
    private val lock = NSRecursiveLock()
    actual fun lock() = lock.lock()
    actual fun unlock() = lock.unlock()
}

actual object RadioThread {
    @OptIn(DelicateCoroutinesApi::class, ExperimentalCoroutinesApi::class)
    actual val dispatcher: CoroutineDispatcher = newSingleThreadContext("Highbridge radio")
}

actual object LocalZone {
    actual fun offsetSeconds(ms: Long): Int =
        NSTimeZone.localTimeZone.secondsFromGMTForDate(NSDate.dateWithTimeIntervalSince1970(ms / 1000.0)).toInt()
    actual fun abbreviation(ms: Long): String? =
        NSTimeZone.localTimeZone.abbreviationForDate(NSDate.dateWithTimeIntervalSince1970(ms / 1000.0))
}
