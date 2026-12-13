// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
// The browser runs Highbridge on one thread, so the JDK's concurrent collections are plain ones here.
package java.util.concurrent

typealias ConcurrentHashMap<K, V> = HashMap<K, V>
typealias ConcurrentLinkedDeque<E> = ArrayDeque<E>
typealias CopyOnWriteArrayList<E> = ArrayList<E>
