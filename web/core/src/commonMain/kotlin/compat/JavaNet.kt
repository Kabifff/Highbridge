// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package java.net

/** application/x-www-form-urlencoded, as the JDK does it. */
object URLEncoder {
    fun encode(s: String, @Suppress("UNUSED_PARAMETER") enc: String = "UTF-8"): String = buildString {
        for (b in s.encodeToByteArray()) {
            val c = b.toInt() and 0xFF
            when {
                c in 'a'.code..'z'.code || c in 'A'.code..'Z'.code || c in '0'.code..'9'.code || c == '.'.code || c == '-'.code || c == '*'.code || c == '_'.code -> append(c.toChar())
                c == ' '.code -> append('+')
                else -> { append('%'); append("0123456789ABCDEF"[c shr 4]); append("0123456789ABCDEF"[c and 15]) }
            }
        }
    }
    fun encode(s: String, cs: java.nio.charset.Charset): String = encode(s, cs.name)
}

object URLDecoder {
    fun decode(s: String, @Suppress("UNUSED_PARAMETER") enc: String = "UTF-8"): String {
        val out = java.io.ByteArrayOutputStream(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '+' -> { out.write(' '.code); i++ }
                c == '%' && i + 2 < s.length -> {
                    val v = s.substring(i + 1, i + 3).toIntOrNull(16) ?: throw IllegalArgumentException("URLDecoder: Illegal hex characters in escape (%) pattern")
                    out.write(v); i += 3
                }
                c == '%' -> throw IllegalArgumentException("URLDecoder: Incomplete trailing escape (%) pattern")
                else -> { out.write(c.toString().encodeToByteArray()); i++ }
            }
        }
        return out.toByteArray().decodeToString()
    }
    fun decode(s: String, cs: java.nio.charset.Charset): String = decode(s, cs.name)
}
