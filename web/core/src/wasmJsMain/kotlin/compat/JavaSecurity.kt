// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package java.security

import org.highbridge.web.compat.Sha256
import org.highbridge.web.compat.StrongRandom

open class GeneralSecurityException(message: String? = null) : Exception(message)
class NoSuchAlgorithmException(message: String? = null) : GeneralSecurityException(message)

/** SHA-256 only, which is all the radio code asks for. */
class MessageDigest private constructor(private val algorithm: String) {
    private var d = Sha256.Digest()
    fun update(b: ByteArray) { d.update(b) }
    fun update(b: ByteArray, off: Int, len: Int) { d.update(b, off, len) }
    fun update(b: Byte) { d.update(byteArrayOf(b)) }
    fun digest(): ByteArray = d.digest().also { reset() }
    fun digest(b: ByteArray): ByteArray { update(b); return digest() }
    fun reset() { d = Sha256.Digest() }
    fun getAlgorithm() = algorithm
    companion object {
        fun getInstance(algorithm: String): MessageDigest {
            if (algorithm.uppercase().replace("-", "") != "SHA256") throw NoSuchAlgorithmException(algorithm)
            return MessageDigest(algorithm)
        }
    }
}

/** Backed by the browser's crypto.getRandomValues. */
open class SecureRandom {
    open fun nextBytes(bytes: ByteArray) = StrongRandom.nextBytes(bytes)
    open fun nextInt(): Int = StrongRandom.nextInt()
    open fun nextInt(bound: Int): Int {
        require(bound > 0) { "bound must be positive" }
        val limit = (UInt.MAX_VALUE / bound.toUInt()) * bound.toUInt()
        while (true) { val r = StrongRandom.nextInt().toUInt(); if (r < limit) return (r % bound.toUInt()).toInt() }
    }
    open fun nextLong(): Long = (StrongRandom.nextInt().toLong() shl 32) or (StrongRandom.nextInt().toLong() and 0xFFFFFFFFL)
    open fun nextBoolean(): Boolean = StrongRandom.nextInt() and 1 == 1
    open fun nextDouble(): Double = (nextLong() ushr 11) * (1.0 / (1L shl 53))
    open fun nextFloat(): Float = (StrongRandom.nextInt() ushr 8) * (1.0f / (1 shl 24))
}
