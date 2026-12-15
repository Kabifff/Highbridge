// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.protocol.meshtastic

import java.io.ByteArrayOutputStream

/**
 * A protobuf message as a plain list of fields, so the settings screens can read and change any setting by its
 * field number without hand-written code for each of Meshtastic's two hundred settings.
 *
 * Immutable: every `with…` returns a new copy. Fields it doesn't touch, including ones newer than this app,
 * pass through unchanged. Proto3 rules apply: writing a default value (0, false, "") removes the field,
 * unless [keepDefault] is set for an `optional` field, where "set to 0" and "not set" mean different things.
 */
class ProtoFields private constructor(val entries: List<Entry>) {

    /** One field occurrence. [wire]: 0 varint, 1 fixed64, 2 length-delimited, 5 fixed32. */
    class Entry(val tag: Int, val wire: Int, val num: Long = 0, val data: ByteArray? = null) {
        override fun equals(other: Any?) = other is Entry && other.tag == tag && other.wire == wire && other.num == num &&
            (other.data?.contentEquals(data) ?: (data == null))
        override fun hashCode() = (tag * 31 + wire) * 31 + num.hashCode() + (data?.contentHashCode() ?: 0)
    }

    override fun equals(other: Any?) = other is ProtoFields && other.entries == entries
    override fun hashCode() = entries.hashCode()
    override fun toString() = entries.joinToString(prefix = "{", postfix = "}") { "${it.tag}:" + (it.data?.size?.let { n -> "[$n]" } ?: it.num.toString()) }

    fun has(tag: Int) = entries.any { it.tag == tag }
    private fun last(tag: Int) = entries.lastOrNull { it.tag == tag }

    /** A varint or fixed-width number; 0 when absent. int32 fields come back sign-extended. */
    fun num(tag: Int): Long = last(tag)?.takeIf { it.wire != 2 }?.num ?: 0L
    fun bool(tag: Int) = num(tag) != 0L
    fun float(tag: Int): Float = last(tag)?.takeIf { it.wire == 5 }?.let { java.lang.Float.intBitsToFloat(it.num.toInt()) } ?: 0f
    fun bytes(tag: Int): ByteArray = last(tag)?.data ?: ByteArray(0)
    fun string(tag: Int): String = bytes(tag).decodeToString()
    fun msg(tag: Int): ProtoFields = parse(last(tag)?.data)

    /** Every value of a repeated number field, packed or not. */
    fun nums(tag: Int): List<Long> = entries.filter { it.tag == tag }.flatMap { e ->
        if (e.wire == 2) Reader(e.data ?: ByteArray(0)).let { r -> buildList { while (!r.done) add(r.varint()) } } else listOf(e.num)
    }
    /** Every value of a repeated bytes, string or message field. */
    fun allBytes(tag: Int): List<ByteArray> = entries.filter { it.tag == tag && it.wire == 2 }.map { it.data ?: ByteArray(0) }
    fun msgs(tag: Int): List<ProtoFields> = allBytes(tag).map { parse(it) }

    /** The message at [path] (each step a message field), or empty. */
    fun at(path: List<Int>): ProtoFields = path.fold(this) { m, t -> m.msg(t) }

    /** Rewrites the message at [path], creating empty parents as needed. An empty result removes the parent field. */
    fun update(path: List<Int>, edit: (ProtoFields) -> ProtoFields): ProtoFields {
        if (path.isEmpty()) return edit(this)
        val inner = msg(path[0]).update(path.drop(1), edit)
        return if (inner.entries.isEmpty()) without(path[0]) else withMsg(path[0], inner)
    }

    fun without(tag: Int) = ProtoFields(entries.filter { it.tag != tag })

    /** Replaces every occurrence of [tag] with [list], keeping fields in number order. */
    private fun replace(tag: Int, list: List<Entry>): ProtoFields {
        val rest = entries.filter { it.tag != tag }
        val at = rest.indexOfFirst { it.tag > tag }.let { if (it < 0) rest.size else it }
        return ProtoFields(rest.subList(0, at) + list + rest.subList(at, rest.size))
    }

    fun withNum(tag: Int, v: Long, keepDefault: Boolean = false) = replace(tag, if (v == 0L && !keepDefault) emptyList() else listOf(Entry(tag, 0, v)))
    fun withBool(tag: Int, v: Boolean, keepDefault: Boolean = false) = withNum(tag, if (v) 1 else 0, keepDefault)
    fun withFloat(tag: Int, v: Float) = replace(tag, if (v == 0f) emptyList() else listOf(Entry(tag, 5, java.lang.Float.floatToIntBits(v).toLong() and 0xFFFFFFFFL)))
    fun withFixed32(tag: Int, v: Int) = replace(tag, if (v == 0) emptyList() else listOf(Entry(tag, 5, v.toLong() and 0xFFFFFFFFL)))
    fun withBytes(tag: Int, v: ByteArray) = replace(tag, if (v.isEmpty()) emptyList() else listOf(Entry(tag, 2, data = v)))
    fun withString(tag: Int, v: String) = withBytes(tag, v.encodeToByteArray())
    fun withMsg(tag: Int, m: ProtoFields?) = replace(tag, if (m == null) emptyList() else listOf(Entry(tag, 2, data = m.encode())))
    /** Writes a repeated number field packed, as proto3 does. */
    fun withNums(tag: Int, list: List<Long>) = replace(tag, if (list.isEmpty()) emptyList() else
        listOf(Entry(tag, 2, data = ByteArrayOutputStream().also { o -> list.forEach { writeVarint(o, it) } }.toByteArray())))
    fun withAllBytes(tag: Int, list: List<ByteArray>) = replace(tag, list.map { Entry(tag, 2, data = it) })
    fun withMsgs(tag: Int, list: List<ProtoFields>) = withAllBytes(tag, list.map { it.encode() })

    fun encode(): ByteArray {
        val o = ByteArrayOutputStream()
        for (e in entries) {
            writeVarint(o, (e.tag.toLong() shl 3) or e.wire.toLong())
            when (e.wire) {
                0 -> writeVarint(o, e.num)
                1 -> repeat(8) { o.write((e.num ushr (8 * it)).toInt() and 0xFF) }
                5 -> repeat(4) { o.write((e.num ushr (8 * it)).toInt() and 0xFF) }
                else -> { val d = e.data ?: ByteArray(0); writeVarint(o, d.size.toLong()); o.write(d) }
            }
        }
        return o.toByteArray()
    }

    private class Reader(val b: ByteArray) {
        var p = 0
        val done get() = p >= b.size
        fun varint(): Long {
            var r = 0L; var s = 0
            while (true) {
                require(p < b.size) { "Truncated field" }
                val x = b[p++].toInt() and 0xFF
                require(s != 63 || x <= 1) { "Bad number" }
                r = r or ((x and 0x7F).toLong() shl s)
                if (x < 0x80) return r
                s += 7; require(s < 70) { "Bad number" }
            }
        }
        fun fixed(n: Int): Long { require(n <= b.size - p) { "Truncated field" }; var r = 0L; repeat(n) { r = r or ((b[p++].toLong() and 0xFF) shl (8 * it)) }; return r }
    }

    companion object {
        val EMPTY = ProtoFields(emptyList())

        /** Reads a message; throws on malformed input. Groups (wire types 3 and 4) aren't used by Meshtastic and are rejected. */
        fun parse(bytes: ByteArray?): ProtoFields {
            if (bytes == null || bytes.isEmpty()) return EMPTY
            val r = Reader(bytes); val out = ArrayList<Entry>()
            while (!r.done) {
                val key = r.varint()
                require(key in 8L..0xFFFF_FFFFL) { "Bad field number" }
                val tag = (key ushr 3).toInt()
                val wire = (key and 7).toInt()
                out += when (wire) {
                    0 -> Entry(tag, 0, r.varint())
                    1 -> Entry(tag, 1, r.fixed(8))
                    5 -> Entry(tag, 5, r.fixed(4))
                    2 -> {
                        val length = r.varint()
                        require(length in 0L..(bytes.size - r.p).toLong()) { "Truncated field" }
                        val end = r.p + length.toInt()
                        Entry(tag, 2, data = bytes.copyOfRange(r.p, end)).also { r.p = end }
                    }
                    else -> throw IllegalArgumentException("Unsupported wire type $wire")
                }
            }
            return ProtoFields(out)
        }

        private fun writeVarint(o: ByteArrayOutputStream, value: Long) {
            var v = value
            while (v and 0x7FL.inv() != 0L) { o.write(((v and 0x7F) or 0x80).toInt()); v = v ushr 7 }
            o.write(v.toInt())
        }
    }
}
