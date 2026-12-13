// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package java.util

import org.highbridge.web.compat.StrongRandom

class Locale private constructor(val tag: String) {
    override fun toString() = tag
    companion object {
        val ROOT = Locale("")
        val US = Locale("en_US")
        val ENGLISH = Locale("en")
        fun getDefault() = US
    }
}

open class Random {
    open fun nextBytes(b: ByteArray) = StrongRandom.nextBytes(b)
    open fun nextInt(): Int = StrongRandom.nextInt()
    open fun nextInt(bound: Int): Int = java.security.SecureRandom().nextInt(bound)
    open fun nextLong(): Long = java.security.SecureRandom().nextLong()
    open fun nextDouble(): Double = java.security.SecureRandom().nextDouble()
    open fun nextBoolean(): Boolean = StrongRandom.nextInt() and 1 == 1
}

object Collections {
    fun <E> newSetFromMap(@Suppress("UNUSED_PARAMETER") map: MutableMap<E, Boolean>): MutableSet<E> = LinkedHashSet()
    fun <T> emptyList(): List<T> = kotlin.collections.emptyList()
    fun <T> unmodifiableList(l: List<T>): List<T> = l.toList()
}

/** Like the JDK's: basic and URL-safe alphabets, padding optional when decoding. */
object Base64 {
    private const val STD = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private const val URL = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    class Encoder internal constructor(private val alphabet: String, private val pad: Boolean) {
        fun withoutPadding() = Encoder(alphabet, false)
        fun encodeToString(src: ByteArray): String = buildString((src.size + 2) / 3 * 4) {
            var i = 0
            while (i + 3 <= src.size) {
                val n = ((src[i].toInt() and 0xFF) shl 16) or ((src[i + 1].toInt() and 0xFF) shl 8) or (src[i + 2].toInt() and 0xFF)
                append(alphabet[n shr 18 and 63]); append(alphabet[n shr 12 and 63]); append(alphabet[n shr 6 and 63]); append(alphabet[n and 63])
                i += 3
            }
            val rem = src.size - i
            if (rem == 1) {
                val n = (src[i].toInt() and 0xFF) shl 16
                append(alphabet[n shr 18 and 63]); append(alphabet[n shr 12 and 63]); if (pad) append("==")
            } else if (rem == 2) {
                val n = ((src[i].toInt() and 0xFF) shl 16) or ((src[i + 1].toInt() and 0xFF) shl 8)
                append(alphabet[n shr 18 and 63]); append(alphabet[n shr 12 and 63]); append(alphabet[n shr 6 and 63]); if (pad) append('=')
            }
        }
        fun encode(src: ByteArray): ByteArray = encodeToString(src).encodeToByteArray()
    }

    class Decoder internal constructor(private val alphabet: String, private val mime: Boolean) {
        private val table = IntArray(128) { -1 }.also { t -> alphabet.forEachIndexed { i, c -> t[c.code] = i } }
        fun decode(src: String): ByteArray {
            val out = java.io.ByteArrayOutputStream(src.length * 3 / 4)
            var acc = 0; var bits = 0
            for (c in src) {
                if (c == '=') break
                val v = if (c.code < 128) table[c.code] else -1
                if (v < 0) { if (mime) continue; throw IllegalArgumentException("Illegal base64 character ${c.code.toString(16)}") }
                acc = (acc shl 6) or v; bits += 6
                if (bits >= 8) { bits -= 8; out.write((acc shr bits) and 0xFF) }
            }
            return out.toByteArray()
        }
        fun decode(src: ByteArray): ByteArray = decode(src.decodeToString())
    }

    fun getEncoder() = Encoder(STD, true)
    fun getUrlEncoder() = Encoder(URL, true)
    fun getMimeEncoder() = Encoder(STD, true)
    fun getDecoder() = Decoder(STD, false)
    fun getUrlDecoder() = Decoder(URL, false)
    fun getMimeDecoder() = Decoder(STD, true)
}

class UUID(val mostSigBits: Long, val leastSigBits: Long) : Comparable<UUID> {
    override fun toString(): String {
        fun hex(v: Long, digits: Int) = (v and ((1L shl (digits * 4)) - 1).let { if (digits == 16) -1L else it }).toULong().toString(16).padStart(digits, '0')
        val m = mostSigBits; val l = leastSigBits
        return hex(m ushr 32, 8) + "-" + hex(m ushr 16, 4) + "-" + hex(m, 4) + "-" + hex(l ushr 48, 4) + "-" + hex(l, 12)
    }
    override fun equals(other: Any?) = other is UUID && other.mostSigBits == mostSigBits && other.leastSigBits == leastSigBits
    override fun hashCode() = (mostSigBits xor leastSigBits).let { (it shr 32).toInt() xor it.toInt() }
    override fun compareTo(other: UUID): Int = compareValuesBy(this, other, { it.mostSigBits }, { it.leastSigBits })
    fun getMostSignificantBits() = mostSigBits
    fun getLeastSignificantBits() = leastSigBits
    companion object {
        fun randomUUID(): UUID {
            val b = ByteArray(16).also { StrongRandom.nextBytes(it) }
            b[6] = ((b[6].toInt() and 0x0f) or 0x40).toByte()
            b[8] = ((b[8].toInt() and 0x3f) or 0x80).toByte()
            var m = 0L; var l = 0L
            for (i in 0 until 8) m = (m shl 8) or (b[i].toLong() and 0xFF)
            for (i in 8 until 16) l = (l shl 8) or (b[i].toLong() and 0xFF)
            return UUID(m, l)
        }
        fun fromString(s: String): UUID {
            val p = s.split('-')
            require(p.size == 5) { "Invalid UUID string: $s" }
            val m = (p[0].toLong(16) shl 32) or (p[1].toLong(16) shl 16) or p[2].toLong(16)
            val l = (p[3].toLong(16) shl 48) or p[4].toULong(16).toLong()
            return UUID(m, l)
        }
    }
}
