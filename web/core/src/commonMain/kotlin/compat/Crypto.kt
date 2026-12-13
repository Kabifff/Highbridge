// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.web.compat

/**
 * SHA-256 and AES block encryption written out in Kotlin. The browser's own crypto (SubtleCrypto) only works
 * asynchronously, and the radio code calls these synchronously while it decodes a frame.
 */
object Sha256 {
    private val K = intArrayOf(
        0x428a2f98, 0x71374491, -0x4a3f0431, -0x164a245b, 0x3956c25b, 0x59f111f1, -0x6dc07d5c, -0x54e3a12b,
        -0x27f85568, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, -0x7f214e02, -0x6423f959, -0x3e640e8c,
        -0x1b64963f, -0x1041b87a, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
        -0x67c1aeae, -0x57ce3993, -0x4ffcd838, -0x40a68039, -0x391ff40d, -0x2a586eb9, 0x06ca6351, 0x14292967,
        0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, -0x7e3d36d2, -0x6d8dd37b,
        -0x5d40175f, -0x57e599b5, -0x3db47490, -0x3893ae5d, -0x2e6d17e7, -0x2966f9dc, -0xbf1ca7b, 0x106aa070,
        0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
        0x748f82ee, 0x78a5636f, -0x7b3787ec, -0x7338fdf8, -0x6f410006, -0x5baf9315, -0x41065c09, -0x398e870e,
    )

    class Digest {
        private val h = intArrayOf(0x6a09e667, -0x4498517b, 0x3c6ef372, -0x5ab00ac6, 0x510e527f, -0x64fa9774, 0x1f83d9ab, 0x5be0cd19)
        private val block = ByteArray(64)
        private var blockLen = 0
        private var total = 0L
        private val w = IntArray(64)

        fun update(b: ByteArray, off: Int = 0, len: Int = b.size - off) {
            for (i in off until off + len) {
                block[blockLen++] = b[i]
                if (blockLen == 64) { compress(); blockLen = 0 }
            }
            total += len
        }

        fun digest(): ByteArray {
            val bits = total * 8
            update(byteArrayOf(0x80.toByte()))
            while (blockLen != 56) update(byteArrayOf(0))
            val lenBytes = ByteArray(8) { (bits ushr (56 - 8 * it)).toByte() }
            update(lenBytes)
            return ByteArray(32) { (h[it / 4] ushr (24 - 8 * (it % 4))).toByte() }
        }

        private fun compress() {
            for (t in 0 until 16) w[t] = ((block[t * 4].toInt() and 0xFF) shl 24) or ((block[t * 4 + 1].toInt() and 0xFF) shl 16) or
                ((block[t * 4 + 2].toInt() and 0xFF) shl 8) or (block[t * 4 + 3].toInt() and 0xFF)
            for (t in 16 until 64) {
                val s0 = w[t - 15].rotateRight(7) xor w[t - 15].rotateRight(18) xor (w[t - 15] ushr 3)
                val s1 = w[t - 2].rotateRight(17) xor w[t - 2].rotateRight(19) xor (w[t - 2] ushr 10)
                w[t] = w[t - 16] + s0 + w[t - 7] + s1
            }
            var a = h[0]; var b = h[1]; var c = h[2]; var d = h[3]; var e = h[4]; var f = h[5]; var g = h[6]; var hh = h[7]
            for (t in 0 until 64) {
                val s1 = e.rotateRight(6) xor e.rotateRight(11) xor e.rotateRight(25)
                val ch = (e and f) xor (e.inv() and g)
                val t1 = hh + s1 + ch + K[t] + w[t]
                val s0 = a.rotateRight(2) xor a.rotateRight(13) xor a.rotateRight(22)
                val maj = (a and b) xor (a and c) xor (b and c)
                val t2 = s0 + maj
                hh = g; g = f; f = e; e = d + t1; d = c; c = b; b = a; a = t1 + t2
            }
            h[0] += a; h[1] += b; h[2] += c; h[3] += d; h[4] += e; h[5] += f; h[6] += g; h[7] += hh
        }
    }

    fun hash(b: ByteArray): ByteArray = Digest().also { it.update(b) }.digest()

    fun hmac(key: ByteArray, data: ByteArray): ByteArray {
        var k = if (key.size > 64) hash(key) else key
        k = k.copyOf(64)
        val ipad = ByteArray(64) { (k[it].toInt() xor 0x36).toByte() }
        val opad = ByteArray(64) { (k[it].toInt() xor 0x5c).toByte() }
        return hash(opad + hash(ipad + data))
    }
}

/** AES (FIPS-197) for 128, 192 and 256-bit keys, one 16-byte block at a time. */
class Aes(key: ByteArray) {
    private val nr: Int
    private val rk: IntArray

    init {
        require(key.size == 16 || key.size == 24 || key.size == 32) { "Invalid AES key length: ${key.size}" }
        val nk = key.size / 4
        nr = nk + 6
        rk = IntArray(4 * (nr + 1))
        for (i in 0 until nk) rk[i] = ((key[4 * i].toInt() and 0xFF) shl 24) or ((key[4 * i + 1].toInt() and 0xFF) shl 16) or
            ((key[4 * i + 2].toInt() and 0xFF) shl 8) or (key[4 * i + 3].toInt() and 0xFF)
        var rcon = 1
        for (i in nk until rk.size) {
            var t = rk[i - 1]
            if (i % nk == 0) {
                t = subWord(t.rotateLeft(8)) xor (rcon shl 24)
                rcon = xtime(rcon)
            } else if (nk > 6 && i % nk == 4) t = subWord(t)
            rk[i] = rk[i - nk] xor t
        }
    }

    private fun subWord(w: Int) = (S[(w ushr 24) and 0xFF] shl 24) or (S[(w ushr 16) and 0xFF] shl 16) or (S[(w ushr 8) and 0xFF] shl 8) or S[w and 0xFF]

    fun encryptBlock(inp: ByteArray, inOff: Int, out: ByteArray, outOff: Int) {
        val s = IntArray(16) { inp[inOff + it].toInt() and 0xFF }
        addRoundKey(s, 0)
        for (round in 1 until nr) { subBytes(s, S); shiftRows(s); mixColumns(s); addRoundKey(s, round) }
        subBytes(s, S); shiftRows(s); addRoundKey(s, nr)
        for (i in 0 until 16) out[outOff + i] = s[i].toByte()
    }

    fun decryptBlock(inp: ByteArray, inOff: Int, out: ByteArray, outOff: Int) {
        val s = IntArray(16) { inp[inOff + it].toInt() and 0xFF }
        addRoundKey(s, nr)
        for (round in nr - 1 downTo 1) { invShiftRows(s); subBytes(s, SI); addRoundKey(s, round); invMixColumns(s) }
        invShiftRows(s); subBytes(s, SI); addRoundKey(s, 0)
        for (i in 0 until 16) out[outOff + i] = s[i].toByte()
    }

    private fun addRoundKey(s: IntArray, round: Int) {
        for (c in 0 until 4) {
            val k = rk[round * 4 + c]
            s[c * 4] = s[c * 4] xor ((k ushr 24) and 0xFF)
            s[c * 4 + 1] = s[c * 4 + 1] xor ((k ushr 16) and 0xFF)
            s[c * 4 + 2] = s[c * 4 + 2] xor ((k ushr 8) and 0xFF)
            s[c * 4 + 3] = s[c * 4 + 3] xor (k and 0xFF)
        }
    }
    private fun subBytes(s: IntArray, box: IntArray) { for (i in 0 until 16) s[i] = box[s[i]] }
    private fun shiftRows(s: IntArray) {
        val t = s.copyOf()
        for (c in 0 until 4) for (r in 0 until 4) s[c * 4 + r] = t[((c + r) % 4) * 4 + r]
    }
    private fun invShiftRows(s: IntArray) {
        val t = s.copyOf()
        for (c in 0 until 4) for (r in 0 until 4) s[((c + r) % 4) * 4 + r] = t[c * 4 + r]
    }
    private fun mixColumns(s: IntArray) {
        for (c in 0 until 4) {
            val a0 = s[c * 4]; val a1 = s[c * 4 + 1]; val a2 = s[c * 4 + 2]; val a3 = s[c * 4 + 3]
            s[c * 4] = xtime(a0) xor (xtime(a1) xor a1) xor a2 xor a3
            s[c * 4 + 1] = a0 xor xtime(a1) xor (xtime(a2) xor a2) xor a3
            s[c * 4 + 2] = a0 xor a1 xor xtime(a2) xor (xtime(a3) xor a3)
            s[c * 4 + 3] = (xtime(a0) xor a0) xor a1 xor a2 xor xtime(a3)
        }
    }
    private fun invMixColumns(s: IntArray) {
        for (c in 0 until 4) {
            val a0 = s[c * 4]; val a1 = s[c * 4 + 1]; val a2 = s[c * 4 + 2]; val a3 = s[c * 4 + 3]
            s[c * 4] = mul(a0, 14) xor mul(a1, 11) xor mul(a2, 13) xor mul(a3, 9)
            s[c * 4 + 1] = mul(a0, 9) xor mul(a1, 14) xor mul(a2, 11) xor mul(a3, 13)
            s[c * 4 + 2] = mul(a0, 13) xor mul(a1, 9) xor mul(a2, 14) xor mul(a3, 11)
            s[c * 4 + 3] = mul(a0, 11) xor mul(a1, 13) xor mul(a2, 9) xor mul(a3, 14)
        }
    }

    companion object {
        private fun xtime(x: Int): Int = ((x shl 1) xor (if (x and 0x80 != 0) 0x1b else 0)) and 0xFF
        private fun mul(a: Int, b: Int): Int {
            var x = a; var y = b; var r = 0
            while (y != 0) { if (y and 1 != 0) r = r xor x; x = xtime(x); y = y ushr 1 }
            return r
        }
        val S: IntArray = IntArray(256).also { box ->
            // Build the S-box from GF(2^8) inverses and the affine transform.
            var p = 1; var q = 1
            do {
                p = p xor ((p shl 1) and 0xFF) xor (if (p and 0x80 != 0) 0x1B else 0)
                q = q xor (q shl 1); q = q xor (q shl 2); q = q xor (q shl 4); q = q and 0xFF
                if (q and 0x80 != 0) q = q xor 0x09
                val x = q xor (q.rotl8(1)) xor (q.rotl8(2)) xor (q.rotl8(3)) xor (q.rotl8(4))
                box[p] = (x xor 0x63) and 0xFF
            } while (p != 1)
            box[0] = 0x63
        }
        val SI: IntArray = IntArray(256).also { inv -> for (i in 0 until 256) inv[S[i]] = i }
        private fun Int.rotl8(n: Int) = ((this shl n) or (this ushr (8 - n))) and 0xFF
    }
}
