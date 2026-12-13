// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
// A small org.json work-alike (the Android and desktop apps use the real one) for config and contact backups.
package org.json

class JSONException(message: String) : RuntimeException(message)

private object Null { override fun toString() = "null"; override fun equals(other: Any?) = other == null || other === this; override fun hashCode() = 0 }

internal fun wrap(v: Any?): Any = when (v) {
    null -> JSONObject.NULL
    is JSONObject, is JSONArray, is String, is Boolean, is Int, is Long, is Double -> v
    is Float -> v.toDouble()
    is Short -> v.toInt()
    is Byte -> v.toInt()
    is Number -> v.toDouble()
    is Char -> v.toString()
    is Map<*, *> -> JSONObject(v)
    is Collection<*> -> JSONArray(v)
    is Array<*> -> JSONArray(v.toList())
    is IntArray -> JSONArray(v.toList())
    is LongArray -> JSONArray(v.toList())
    is DoubleArray -> JSONArray(v.toList())
    else -> if (v === JSONObject.NULL) v else v.toString()
}

private fun toNumber(v: Any?, key: Any): Number = when (v) {
    is Number -> v
    is String -> v.trim().let { s -> s.toLongOrNull() ?: s.toDoubleOrNull() } ?: throw JSONException("JSON value [$key] is not a number.")
    else -> throw JSONException("JSON value [$key] is not a number.")
}

private fun quote(s: String, sb: StringBuilder) {
    sb.append('"')
    for (c in s) when (c) {
        '"' -> sb.append("\\\""); '\\' -> sb.append("\\\\"); '\n' -> sb.append("\\n"); '\r' -> sb.append("\\r"); '\t' -> sb.append("\\t")
        '\b' -> sb.append("\\b"); '\u000C' -> sb.append("\\f")
        '/' -> sb.append("\\/")
        else -> if (c < ' ' || c in ' '..' ') { sb.append("\\u"); sb.append(c.code.toString(16).padStart(4, '0')) } else sb.append(c)
    }
    sb.append('"')
}

private fun numberText(n: Number): String = when (n) {
    is Double -> if (n.isNaN() || n.isInfinite()) throw JSONException("JSON does not allow non-finite numbers.")
        else if (n == kotlin.math.floor(n) && kotlin.math.abs(n) < 1e15) n.toLong().toString() else n.toString()
    else -> n.toString()
}

internal fun write(v: Any?, sb: StringBuilder) {
    when (v) {
        null, JSONObject.NULL -> sb.append("null")
        is String -> quote(v, sb)
        is Number -> sb.append(numberText(v))
        is Boolean -> sb.append(v)
        is JSONObject -> v.writeTo(sb)
        is JSONArray -> v.writeTo(sb)
        else -> quote(v.toString(), sb)
    }
}

private class Parser(private val s: String) {
    var i = 0
    fun fail(msg: String): Nothing = throw JSONException("$msg at character $i")
    fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }
    fun value(): Any {
        ws()
        if (i >= s.length) fail("End of input")
        return when (val c = s[i]) {
            '{' -> obj()
            '[' -> arr()
            '"', '\'' -> str(c)
            else -> literal()
        }
    }
    fun obj(): JSONObject {
        val o = JSONObject(); i++; ws()
        if (i < s.length && s[i] == '}') { i++; return o }
        while (true) {
            ws()
            val k = if (i < s.length && (s[i] == '"' || s[i] == '\'')) str(s[i]) else literal().toString()
            ws(); if (i >= s.length || s[i] != ':') fail("Expected a ':' after a key"); i++
            o.put(k, value()); ws()
            if (i >= s.length) fail("Unterminated object")
            when (s[i]) { ',' -> i++; '}' -> { i++; return o }; else -> fail("Expected a ',' or '}'") }
        }
    }
    fun arr(): JSONArray {
        val a = JSONArray(); i++; ws()
        if (i < s.length && s[i] == ']') { i++; return a }
        while (true) {
            a.put(value()); ws()
            if (i >= s.length) fail("Unterminated array")
            when (s[i]) { ',' -> i++; ']' -> { i++; return a }; else -> fail("Expected a ',' or ']'") }
        }
    }
    fun str(q: Char): String {
        i++
        val sb = StringBuilder()
        while (true) {
            if (i >= s.length) fail("Unterminated string")
            val c = s[i++]
            when {
                c == q -> return sb.toString()
                c == '\\' -> {
                    if (i >= s.length) fail("Unterminated string")
                    when (val e = s[i++]) {
                        'n' -> sb.append('\n'); 'r' -> sb.append('\r'); 't' -> sb.append('\t'); 'b' -> sb.append('\b'); 'f' -> sb.append('\u000C')
                        'u' -> { if (i + 4 > s.length) fail("Illegal escape"); sb.append(s.substring(i, i + 4).toInt(16).toChar()); i += 4 }
                        else -> sb.append(e)
                    }
                }
                else -> sb.append(c)
            }
        }
    }
    fun literal(): Any {
        val start = i
        while (i < s.length && s[i] !in ",:]}/\\\"[{;=#" && !s[i].isWhitespace()) i++
        val t = s.substring(start, i)
        if (t.isEmpty()) fail("Missing value")
        return when (t.lowercase()) {
            "true" -> true; "false" -> false; "null" -> JSONObject.NULL
            else -> t.toIntOrNull() ?: t.toLongOrNull() ?: t.toDoubleOrNull() ?: t
        }
    }
}

class JSONObject() {
    internal val map = LinkedHashMap<String, Any>()

    constructor(source: String) : this() {
        val p = Parser(source)
        val v = p.value()
        if (v !is JSONObject) throw JSONException("A JSONObject text must begin with '{'")
        map.putAll(v.map)
    }
    constructor(m: Map<*, *>) : this() { m.forEach { (k, v) -> if (v != null) map[k.toString()] = wrap(v) } }

    fun put(key: String, value: Any?): JSONObject { if (value == null) map.remove(key) else map[key] = wrap(value); return this }
    fun put(key: String, value: Int): JSONObject { map[key] = value; return this }
    fun put(key: String, value: Long): JSONObject { map[key] = value; return this }
    fun put(key: String, value: Double): JSONObject { map[key] = value; return this }
    fun put(key: String, value: Boolean): JSONObject { map[key] = value; return this }
    fun putOpt(key: String?, value: Any?): JSONObject { if (key != null && value != null) put(key, value); return this }
    fun remove(key: String): Any? = map.remove(key)

    fun has(key: String) = map.containsKey(key)
    fun isNull(key: String) = map[key].let { it == null || it === NULL }
    fun length() = map.size
    fun keys(): Iterator<String> = map.keys.toList().iterator()
    fun keySet(): Set<String> = map.keys
    fun names(): JSONArray? = if (map.isEmpty()) null else JSONArray(map.keys.toList())

    fun opt(key: String): Any? = map[key]
    fun get(key: String): Any = map[key] ?: throw JSONException("JSONObject[\"$key\"] not found.")
    fun optString(key: String, fallback: String = ""): String = map[key].let { if (it == null || it === NULL) fallback else it.toString() }
    fun getString(key: String): String = get(key).let { it as? String ?: throw JSONException("JSONObject[\"$key\"] is not a string.") }
    fun optInt(key: String, fallback: Int = 0): Int = runCatching { toNumber(map[key], key).toInt() }.getOrDefault(fallback)
    fun getInt(key: String): Int = toNumber(get(key), key).toInt()
    fun optLong(key: String, fallback: Long = 0L): Long = runCatching { toNumber(map[key], key).toLong() }.getOrDefault(fallback)
    fun getLong(key: String): Long = toNumber(get(key), key).toLong()
    fun optDouble(key: String, fallback: Double = kotlin.Double.NaN): Double = runCatching { toNumber(map[key], key).toDouble() }.getOrDefault(fallback)
    fun getDouble(key: String): Double = toNumber(get(key), key).toDouble()
    fun optBoolean(key: String, fallback: Boolean = false): Boolean = when (val v = map[key]) { is Boolean -> v; is String -> v.equals("true", true) || (!v.equals("false", true) && fallback); else -> fallback }
    fun getBoolean(key: String): Boolean = when (val v = get(key)) { is Boolean -> v; is String -> when { v.equals("true", true) -> true; v.equals("false", true) -> false; else -> throw JSONException("JSONObject[\"$key\"] is not a Boolean.") }; else -> throw JSONException("JSONObject[\"$key\"] is not a Boolean.") }
    fun optJSONObject(key: String): JSONObject? = map[key] as? JSONObject
    fun getJSONObject(key: String): JSONObject = get(key) as? JSONObject ?: throw JSONException("JSONObject[\"$key\"] is not a JSONObject.")
    fun optJSONArray(key: String): JSONArray? = map[key] as? JSONArray
    fun getJSONArray(key: String): JSONArray = get(key) as? JSONArray ?: throw JSONException("JSONObject[\"$key\"] is not a JSONArray.")

    internal fun writeTo(sb: StringBuilder) {
        sb.append('{')
        var first = true
        for ((k, v) in map) { if (!first) sb.append(','); first = false; quote(k, sb); sb.append(':'); write(v, sb) }
        sb.append('}')
    }
    override fun toString(): String = StringBuilder().also { writeTo(it) }.toString()
    fun toString(@Suppress("UNUSED_PARAMETER") indent: Int): String = toString()
    override fun equals(other: Any?) = other is JSONObject && other.map == map
    override fun hashCode() = map.hashCode()

    companion object {
        val NULL: Any = Null
        fun quote(s: String): String = StringBuilder().also { quote(s, it) }.toString()
    }
}

class JSONArray() : Iterable<Any?> {
    internal val list = ArrayList<Any>()

    constructor(source: String) : this() {
        val v = Parser(source).value()
        if (v !is JSONArray) throw JSONException("A JSONArray text must start with '['")
        list.addAll(v.list)
    }
    constructor(c: Collection<*>) : this() { c.forEach { list.add(wrap(it)) } }

    fun put(value: Any?): JSONArray { list.add(wrap(value)); return this }
    fun put(value: Int): JSONArray { list.add(value); return this }
    fun put(value: Long): JSONArray { list.add(value); return this }
    fun put(value: Double): JSONArray { list.add(value); return this }
    fun put(value: Boolean): JSONArray { list.add(value); return this }
    fun put(index: Int, value: Any?): JSONArray { while (list.size <= index) list.add(JSONObject.NULL); list[index] = wrap(value); return this }
    fun remove(index: Int): Any? = if (index in list.indices) list.removeAt(index) else null
    fun length() = list.size
    fun isNull(i: Int) = opt(i).let { it == null || it === JSONObject.NULL }
    fun opt(i: Int): Any? = list.getOrNull(i)
    fun get(i: Int): Any = list.getOrNull(i) ?: throw JSONException("JSONArray[$i] not found.")
    fun optString(i: Int, fallback: String = ""): String = opt(i).let { if (it == null || it === JSONObject.NULL) fallback else it.toString() }
    fun getString(i: Int): String = get(i) as? String ?: throw JSONException("JSONArray[$i] is not a String.")
    fun optInt(i: Int, fallback: Int = 0): Int = runCatching { toNumber(opt(i), i).toInt() }.getOrDefault(fallback)
    fun getInt(i: Int): Int = toNumber(get(i), i).toInt()
    fun optLong(i: Int, fallback: Long = 0L): Long = runCatching { toNumber(opt(i), i).toLong() }.getOrDefault(fallback)
    fun getLong(i: Int): Long = toNumber(get(i), i).toLong()
    fun optDouble(i: Int, fallback: Double = kotlin.Double.NaN): Double = runCatching { toNumber(opt(i), i).toDouble() }.getOrDefault(fallback)
    fun getDouble(i: Int): Double = toNumber(get(i), i).toDouble()
    fun optBoolean(i: Int, fallback: Boolean = false): Boolean = (opt(i) as? Boolean) ?: fallback
    fun getBoolean(i: Int): Boolean = get(i) as? Boolean ?: throw JSONException("JSONArray[$i] is not a boolean.")
    fun optJSONObject(i: Int): JSONObject? = opt(i) as? JSONObject
    fun getJSONObject(i: Int): JSONObject = get(i) as? JSONObject ?: throw JSONException("JSONArray[$i] is not a JSONObject.")
    fun optJSONArray(i: Int): JSONArray? = opt(i) as? JSONArray
    fun getJSONArray(i: Int): JSONArray = get(i) as? JSONArray ?: throw JSONException("JSONArray[$i] is not a JSONArray.")
    override fun iterator(): Iterator<Any?> = list.iterator()

    internal fun writeTo(sb: StringBuilder) {
        sb.append('[')
        list.forEachIndexed { i, v -> if (i > 0) sb.append(','); write(v, sb) }
        sb.append(']')
    }
    override fun toString(): String = StringBuilder().also { writeTo(it) }.toString()
    fun toString(@Suppress("UNUSED_PARAMETER") indent: Int): String = toString()
    override fun equals(other: Any?) = other is JSONArray && other.list == list
    override fun hashCode() = list.hashCode()
}
