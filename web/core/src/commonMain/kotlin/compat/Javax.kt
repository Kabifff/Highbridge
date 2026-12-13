// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
// javax.crypto stand-ins: AES/ECB/NoPadding and HmacSHA256, the two the MeshCore code uses.
package javax.crypto

import org.highbridge.web.compat.Aes
import org.highbridge.web.compat.Sha256

interface Key { fun getEncoded(): ByteArray; fun getAlgorithm(): String }

class Cipher private constructor(private val transformation: String) {
    private var aes: Aes? = null
    private var mode = 0
    fun init(mode: Int, key: Key) { this.mode = mode; aes = Aes(key.getEncoded()) }
    fun doFinal(input: ByteArray): ByteArray = doFinal(input, 0, input.size)
    fun doFinal(input: ByteArray, off: Int, len: Int): ByteArray {
        val a = aes ?: throw IllegalStateException("Cipher not initialized")
        if (len % 16 != 0) throw IllegalArgumentException("Input length not multiple of 16 bytes")
        val out = ByteArray(len)
        var i = 0
        while (i < len) {
            if (mode == ENCRYPT_MODE) a.encryptBlock(input, off + i, out, i) else a.decryptBlock(input, off + i, out, i)
            i += 16
        }
        return out
    }
    companion object {
        const val ENCRYPT_MODE = 1
        const val DECRYPT_MODE = 2
        fun getInstance(transformation: String): Cipher {
            val t = transformation.uppercase()
            if (t != "AES/ECB/NOPADDING" && t != "AES") throw java.security.NoSuchAlgorithmException(transformation)
            return Cipher(transformation)
        }
    }
}

class Mac private constructor(private val algorithm: String) {
    private var key: ByteArray? = null
    private val data = java.io.ByteArrayOutputStream()
    fun init(k: Key) { key = k.getEncoded(); data.reset() }
    fun update(b: ByteArray) { data.write(b) }
    fun update(b: ByteArray, off: Int, len: Int) { data.write(b, off, len) }
    fun doFinal(): ByteArray = Sha256.hmac(key ?: throw IllegalStateException("MAC not initialized"), data.toByteArray()).also { data.reset() }
    fun doFinal(b: ByteArray): ByteArray { update(b); return doFinal() }
    fun getAlgorithm() = algorithm
    companion object {
        fun getInstance(algorithm: String): Mac {
            if (algorithm.uppercase() != "HMACSHA256") throw java.security.NoSuchAlgorithmException(algorithm)
            return Mac(algorithm)
        }
    }
}
