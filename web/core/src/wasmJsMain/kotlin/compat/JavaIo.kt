// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
// Browser stand-ins for the few java.io classes the shared radio code uses.
package java.io

interface Closeable : AutoCloseable {
    override fun close()
}

open class IOException(message: String? = null, cause: Throwable? = null) : Exception(message, cause)

class ByteArrayOutputStream(initial: Int = 32) {
    private var buf = ByteArray(maxOf(initial, 1))
    private var count = 0
    private fun ensure(n: Int) { if (count + n > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, count + n)) }
    fun write(b: Int) { ensure(1); buf[count++] = b.toByte() }
    fun write(b: ByteArray) = write(b, 0, b.size)
    fun write(b: ByteArray, off: Int, len: Int) { ensure(len); b.copyInto(buf, count, off, off + len); count += len }
    fun writeBytes(b: ByteArray) = write(b)
    fun reset() { count = 0 }
    fun size(): Int = count
    fun toByteArray(): ByteArray = buf.copyOf(count)
    override fun toString(): String = toByteArray().decodeToString()
    fun close() {}
}
