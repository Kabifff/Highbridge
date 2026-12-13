// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
// Browser versions of the two MeshCore helpers that can't come across unchanged.
package org.highbridge.protocol.meshcore

/**
 * The JVM's LinkedHashMap, which the MeshCore code subclasses for a size-capped map (removeEldestEntry).
 * Kotlin's LinkedHashMap is final in the browser, so this one wraps it and asks the same question after each put.
 */
internal open class LinkedHashMap<K, V> : AbstractMutableMap<K, V>() {
    private val m = kotlin.collections.LinkedHashMap<K, V>()
    protected open fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean = false
    override val entries: MutableSet<MutableMap.MutableEntry<K, V>> get() = m.entries
    override fun put(key: K, value: V): V? {
        val old = m.put(key, value)
        val eldest = m.entries.firstOrNull()
        if (eldest != null && removeEldestEntry(eldest)) m.remove(eldest.key)
        return old
    }
    override fun get(key: K): V? = m[key]
    override fun containsKey(key: K): Boolean = m.containsKey(key)
    override fun remove(key: K): V? = m.remove(key)
    override fun clear() = m.clear()
    override val size: Int get() = m.size
}

/**
 * Repeater, room server and sensor history charts are saved as files by the apps. The web version keeps no history
 * yet, so nothing is recorded (MeshCoreRadio.history stays null).
 */
class NodeHistory {
    fun record(nodeId: String, values: Map<String, Double>) {}
    companion object {
        fun fromStatus(s: MC.RepeaterStatus): Map<String, Double> = emptyMap()
        fun fromTelemetry(t: MC.Lpp): Map<String, Double> = emptyMap()
    }
}
