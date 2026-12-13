// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
// A java.nio.ByteBuffer that behaves like the JDK's for the calls the radio code makes.
package java.nio

class ByteOrder private constructor(private val name: String) {
    override fun toString() = name
    companion object {
        val BIG_ENDIAN = ByteOrder("BIG_ENDIAN")
        val LITTLE_ENDIAN = ByteOrder("LITTLE_ENDIAN")
        fun nativeOrder(): ByteOrder = LITTLE_ENDIAN
    }
}

class BufferUnderflowException : RuntimeException("Buffer underflow")
class BufferOverflowException : RuntimeException("Buffer overflow")

class ByteBuffer private constructor(private val hb: ByteArray, private var pos: Int, private var lim: Int) {
    private var bo: ByteOrder = ByteOrder.BIG_ENDIAN
    private val little get() = bo === ByteOrder.LITTLE_ENDIAN

    companion object {
        fun allocate(capacity: Int) = ByteBuffer(ByteArray(capacity), 0, capacity)
        fun wrap(array: ByteArray) = ByteBuffer(array, 0, array.size)
        fun wrap(array: ByteArray, offset: Int, length: Int): ByteBuffer {
            if (offset < 0 || length < 0 || offset + length > array.size) throw IndexOutOfBoundsException("offset $offset length $length size ${array.size}")
            return ByteBuffer(array, offset, offset + length)
        }
    }

    fun order(): ByteOrder = bo
    fun order(o: ByteOrder): ByteBuffer { bo = o; return this }
    fun array(): ByteArray = hb
    fun arrayOffset(): Int = 0
    fun hasArray() = true
    fun capacity(): Int = hb.size
    fun position(): Int = pos
    fun position(p: Int): ByteBuffer { require(p in 0..lim) { "position $p" }; pos = p; return this }
    fun limit(): Int = lim
    fun limit(l: Int): ByteBuffer { require(l in 0..hb.size) { "limit $l" }; lim = l; if (pos > l) pos = l; return this }
    fun remaining(): Int = lim - pos
    fun hasRemaining(): Boolean = pos < lim
    fun flip(): ByteBuffer { lim = pos; pos = 0; return this }
    fun rewind(): ByteBuffer { pos = 0; return this }
    fun clear(): ByteBuffer { pos = 0; lim = hb.size; return this }

    private fun next(n: Int): Int { if (lim - pos < n) throw BufferUnderflowException(); val p = pos; pos += n; return p }
    private fun nextPut(n: Int): Int { if (lim - pos < n) throw BufferOverflowException(); val p = pos; pos += n; return p }
    private fun check(i: Int, n: Int) { if (i < 0 || i + n > lim) throw IndexOutOfBoundsException("index $i") }

    private fun rd(i: Int, n: Int): Long {
        var v = 0L
        if (little) for (k in n - 1 downTo 0) v = (v shl 8) or (hb[i + k].toLong() and 0xFF)
        else for (k in 0 until n) v = (v shl 8) or (hb[i + k].toLong() and 0xFF)
        return v
    }
    private fun wr(i: Int, n: Int, value: Long) {
        var v = value
        if (little) for (k in 0 until n) { hb[i + k] = v.toByte(); v = v shr 8 }
        else for (k in n - 1 downTo 0) { hb[i + k] = v.toByte(); v = v shr 8 }
    }

    fun get(): Byte = hb[next(1)]
    fun get(index: Int): Byte { check(index, 1); return hb[index] }
    fun get(dst: ByteArray): ByteBuffer = get(dst, 0, dst.size)
    fun get(dst: ByteArray, offset: Int, length: Int): ByteBuffer { val p = next(length); hb.copyInto(dst, offset, p, p + length); return this }
    fun getShort(): Short = rd(next(2), 2).toShort()
    fun getShort(index: Int): Short { check(index, 2); return rd(index, 2).toShort() }
    fun getChar(): Char = rd(next(2), 2).toInt().toChar()
    fun getInt(): Int = rd(next(4), 4).toInt()
    fun getInt(index: Int): Int { check(index, 4); return rd(index, 4).toInt() }
    fun getLong(): Long = rd(next(8), 8)
    fun getLong(index: Int): Long { check(index, 8); return rd(index, 8) }
    fun getFloat(): Float = Float.fromBits(getInt())
    fun getFloat(index: Int): Float = Float.fromBits(getInt(index))
    fun getDouble(): Double = Double.fromBits(getLong())
    fun getDouble(index: Int): Double = Double.fromBits(getLong(index))

    // Kotlin's property syntax for the JDK getters (bb.int, bb.short …).
    val short: Short get() = getShort()
    val int: Int get() = getInt()
    val long: Long get() = getLong()
    val float: Float get() = getFloat()
    val double: Double get() = getDouble()
    val char: Char get() = getChar()

    fun put(b: Byte): ByteBuffer { hb[nextPut(1)] = b; return this }
    fun put(index: Int, b: Byte): ByteBuffer { check(index, 1); hb[index] = b; return this }
    fun put(src: ByteArray): ByteBuffer = put(src, 0, src.size)
    fun put(src: ByteArray, offset: Int, length: Int): ByteBuffer { val p = nextPut(length); src.copyInto(hb, p, offset, offset + length); return this }
    fun put(src: ByteBuffer): ByteBuffer { val n = src.remaining(); val tmp = ByteArray(n); src.get(tmp); return put(tmp) }
    fun putShort(v: Short): ByteBuffer { wr(nextPut(2), 2, v.toLong()); return this }
    fun putShort(index: Int, v: Short): ByteBuffer { check(index, 2); wr(index, 2, v.toLong()); return this }
    fun putChar(v: Char): ByteBuffer { wr(nextPut(2), 2, v.code.toLong()); return this }
    fun putInt(v: Int): ByteBuffer { wr(nextPut(4), 4, v.toLong()); return this }
    fun putInt(index: Int, v: Int): ByteBuffer { check(index, 4); wr(index, 4, v.toLong()); return this }
    fun putLong(v: Long): ByteBuffer { wr(nextPut(8), 8, v); return this }
    fun putLong(index: Int, v: Long): ByteBuffer { check(index, 8); wr(index, 8, v); return this }
    fun putFloat(v: Float): ByteBuffer = putInt(v.toRawBits())
    fun putFloat(index: Int, v: Float): ByteBuffer = putInt(index, v.toRawBits())
    fun putDouble(v: Double): ByteBuffer = putLong(v.toRawBits())
    fun putDouble(index: Int, v: Double): ByteBuffer = putLong(index, v.toRawBits())

    fun slice(): ByteBuffer = ByteBuffer(hb.copyOfRange(pos, lim), 0, lim - pos)
    fun duplicate(): ByteBuffer = ByteBuffer(hb, pos, lim).also { it.bo = bo }
}
