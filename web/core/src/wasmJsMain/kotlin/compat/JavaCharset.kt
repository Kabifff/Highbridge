// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package java.nio.charset

class Charset private constructor(val name: String) {
    fun name() = name
    override fun toString() = name
    fun encode(s: String): ByteArray = when (this) {
        StandardCharsets.UTF_8 -> s.encodeToByteArray()
        StandardCharsets.US_ASCII -> ByteArray(s.length) { val c = s[it].code; (if (c < 0x80) c else '?'.code).toByte() }
        else -> ByteArray(s.length) { val c = s[it].code; (if (c < 0x100) c else '?'.code).toByte() }
    }
    fun decode(b: ByteArray, off: Int = 0, len: Int = b.size - off): String = when (this) {
        StandardCharsets.UTF_8 -> b.decodeToString(off, off + len)
        StandardCharsets.US_ASCII -> buildString(len) { for (i in off until off + len) { val c = b[i].toInt() and 0xFF; append(if (c < 0x80) c.toChar() else '�') } }
        else -> buildString(len) { for (i in off until off + len) append((b[i].toInt() and 0xFF).toChar()) }
    }
    companion object {
        internal fun make(name: String) = Charset(name)
        fun forName(name: String): Charset = when (name.uppercase().replace("_", "-")) {
            "UTF-8", "UTF8" -> StandardCharsets.UTF_8
            "US-ASCII", "ASCII" -> StandardCharsets.US_ASCII
            "ISO-8859-1", "LATIN1" -> StandardCharsets.ISO_8859_1
            else -> throw IllegalArgumentException("Unsupported charset $name")
        }
        fun defaultCharset() = StandardCharsets.UTF_8
    }
}

object StandardCharsets {
    val UTF_8: Charset = Charset.make("UTF-8")
    val US_ASCII: Charset = Charset.make("US-ASCII")
    val ISO_8859_1: Charset = Charset.make("ISO-8859-1")
}
