// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.web.compat

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/** java.util.Formatter's printf syntax (%d %s %f %x %e %c %b %% %n with flags, width and precision), always in the US/ROOT locale. */
object JFormat {
    private val spec = Regex("%(\\d+\\$)?([-#+ 0,(<]*)?(\\d+)?(\\.\\d+)?([a-zA-Z%])")

    fun format(fmt: String, vararg args: Any?): String {
        val sb = StringBuilder()
        var last = 0
        var next = 0
        var prev: Any? = null
        for (m in spec.findAll(fmt)) {
            sb.append(fmt, last, m.range.first)
            last = m.range.last + 1
            val (idx, flags, widthS, precS, convS) = m.destructured
            val conv = convS[0]
            if (conv == '%') { sb.append(pad("%", flags, widthS.toIntOrNull())); continue }
            if (conv == 'n') { sb.append('\n'); continue }
            val arg: Any? = when {
                flags.contains('<') -> prev
                idx.isNotEmpty() -> args.getOrNull(idx.dropLast(1).toInt() - 1)
                else -> { if (next >= args.size) throw IllegalArgumentException("Format specifier '${m.value}' has no argument"); args[next++] }
            }
            prev = arg
            val prec = if (precS.isEmpty()) null else precS.drop(1).toInt()
            sb.append(pad(convert(conv, arg, flags, prec), flags, widthS.toIntOrNull()))
        }
        sb.append(fmt, last, fmt.length)
        return sb.toString()
    }

    private fun pad(s: String, flags: String, width: Int?): String {
        if (width == null || s.length >= width) return s
        return when {
            flags.contains('-') -> s.padEnd(width)
            flags.contains('0') -> {
                val signLen = if (s.startsWith("-") || s.startsWith("+") || s.startsWith(" ")) 1 else if (s.startsWith("0x") || s.startsWith("0X")) 2 else 0
                s.substring(0, signLen) + "0".repeat(width - s.length) + s.substring(signLen)
            }
            else -> s.padStart(width)
        }
    }

    private fun sign(neg: Boolean, body: String, flags: String) = when {
        neg -> if (flags.contains('(')) "($body)" else "-$body"
        flags.contains('+') -> "+$body"
        flags.contains(' ') -> " $body"
        else -> body
    }

    private fun group(digits: String): String {
        val sb = StringBuilder()
        digits.forEachIndexed { i, c -> if (i > 0 && (digits.length - i) % 3 == 0) sb.append(','); sb.append(c) }
        return sb.toString()
    }

    private fun unsignedHex(arg: Any?, radix: Int): String = when (arg) {
        is Byte -> (arg.toInt() and 0xFF).toString(radix)
        is Short -> (arg.toInt() and 0xFFFF).toString(radix)
        is Int -> arg.toUInt().toString(radix)
        is Long -> arg.toULong().toString(radix)
        is UByte -> arg.toString(radix)
        is UInt -> arg.toString(radix)
        is ULong -> arg.toString(radix)
        null -> "null"
        else -> throw IllegalArgumentException("Hex/octal conversion needs an integer, got ${arg::class.simpleName}")
    }

    private fun convert(conv: Char, arg: Any?, flags: String, prec: Int?): String = when (conv) {
        's', 'S' -> (arg?.toString() ?: "null").let { if (prec != null) it.take(prec) else it }.let { if (conv == 'S') it.uppercase() else it }
        'b', 'B' -> (if (arg is Boolean) arg.toString() else (arg != null).toString()).let { if (conv == 'B') it.uppercase() else it }
        'c', 'C' -> when (arg) { is Char -> arg.toString(); is Int -> arg.toChar().toString(); null -> "null"; else -> arg.toString() }.let { if (conv == 'C') it.uppercase() else it }
        'd' -> {
            val v: Long = when (arg) { is Byte -> arg.toLong(); is Short -> arg.toLong(); is Int -> arg.toLong(); is Long -> arg; is UInt -> arg.toLong(); null -> return "null"; else -> throw IllegalArgumentException("%d needs an integer, got ${arg::class.simpleName}") }
            val digits = if (v == Long.MIN_VALUE) "9223372036854775808" else abs(v).toString()
            sign(v < 0, if (flags.contains(',')) group(digits) else digits, flags)
        }
        'x', 'X' -> unsignedHex(arg, 16).let { if (flags.contains('#')) "0x$it" else it }.let { if (conv == 'X') it.uppercase() else it }
        'o' -> unsignedHex(arg, 8).let { if (flags.contains('#')) "0$it" else it }
        'f' -> {
            val d = toDouble(arg) ?: return "null"
            if (d.isNaN()) "NaN" else if (d.isInfinite()) sign(d < 0, "Infinity", flags)
            else {
                val body = fixed(abs(d), prec ?: 6)
                val withGroup = if (flags.contains(',')) body.substringBefore('.').let(::group) + body.drop(body.substringBefore('.').length) else body
                sign(d < 0 || (d == 0.0 && 1.0 / d < 0 && body.any { it in '1'..'9' }), withGroup, flags)
            }
        }
        'e', 'E' -> {
            val d = toDouble(arg) ?: return "null"
            val s = sci(abs(d), prec ?: 6)
            sign(d < 0, if (conv == 'E') s.uppercase() else s, flags)
        }
        'g', 'G' -> {
            val d = toDouble(arg) ?: return "null"
            val p = (prec ?: 6).coerceAtLeast(1)
            val a = abs(d)
            val s = if (a != 0.0 && (a < 1e-4 || a >= 10.0.pow(p))) sci(a, p - 1) else fixed(a, (p - 1 - (if (a == 0.0) 0 else floor(log10(a)).toInt())).coerceAtLeast(0))
            sign(d < 0, if (conv == 'G') s.uppercase() else s, flags)
        }
        'h', 'H' -> (arg?.hashCode()?.toUInt()?.toString(16) ?: "null").let { if (conv == 'H') it.uppercase() else it }
        else -> throw IllegalArgumentException("Unsupported format conversion '%$conv'")
    }

    private fun toDouble(arg: Any?): Double? = when (arg) { null -> null; is Number -> arg.toDouble(); else -> throw IllegalArgumentException("%f needs a number, got ${arg::class.simpleName}") }

    /** [v] ≥ 0 with exactly [digits] decimals, rounded half-up like the JDK. */
    fun fixed(v: Double, digits: Int): String {
        if (v >= 1e15) {
            val whole = v.toLong().toString() // beyond this, doubles hold no fraction anyway
            return if (digits == 0) whole else whole + "." + "0".repeat(digits)
        }
        val scale = 10.0.pow(digits)
        // Nudge by a tiny relative amount so values like 2.675 (stored as 2.67499…) round the way they print.
        var scaled = floor(v * scale + 0.5 + v * scale * 1e-15)
        if (scaled < 0) scaled = 0.0
        val n = scaled.toLong()
        if (digits == 0) return n.toString()
        val s = n.toString().padStart(digits + 1, '0')
        return s.dropLast(digits) + "." + s.takeLast(digits)
    }

    private fun sci(v: Double, digits: Int): String {
        if (v == 0.0) return fixed(0.0, digits) + "e+00"
        var exp = floor(log10(v)).toInt()
        var mant = v / 10.0.pow(exp)
        var m = fixed(mant, digits)
        if (m.startsWith("10")) { exp += 1; mant = v / 10.0.pow(exp); m = fixed(mant, digits) }
        val e = abs(exp).toString().padStart(2, '0')
        return m + "e" + (if (exp < 0) "-" else "+") + e
    }
}

/** sortedMapOf(): a map that iterates in key order. */
class SortedMutableMap<K : Comparable<K>, V> : AbstractMutableMap<K, V>() {
    private var backing = LinkedHashMap<K, V>()
    override val entries: MutableSet<MutableMap.MutableEntry<K, V>> get() = backing.entries
    override fun put(key: K, value: V): V? {
        if (backing.containsKey(key)) return backing.put(key, value)
        backing[key] = value
        if (backing.size > 1) backing = LinkedHashMap<K, V>().also { m -> backing.keys.sorted().forEach { k -> @Suppress("UNCHECKED_CAST") m[k] = backing[k] as V } }
        return null
    }
    override fun remove(key: K): V? = backing.remove(key)
    override fun clear() = backing.clear()
    override fun get(key: K): V? = backing[key]
    override fun containsKey(key: K): Boolean = backing.containsKey(key)
    override val size: Int get() = backing.size
    fun firstKey(): K = backing.keys.first()
    fun lastKey(): K = backing.keys.last()
}

/** String.codePoints() as the radio code uses it: .toArray() and .count(). */
class CodePoints(private val s: String) {
    fun toArray(): IntArray {
        val out = ArrayList<Int>(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c.isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate()) {
                out.add(((c.code - 0xD800) shl 10) + (s[i + 1].code - 0xDC00) + 0x10000); i += 2
            } else { out.add(c.code); i++ }
        }
        return out.toIntArray()
    }
    fun count(): Long = toArray().size.toLong()
}

/** Int code point to its UTF-16 string. */
fun codePointToString(cp: Int): String = if (cp < 0x10000) cp.toChar().toString() else {
    val v = cp - 0x10000
    charArrayOf((0xD800 + (v shr 10)).toChar(), (0xDC00 + (v and 0x3FF)).toChar()).concatToString()
}
