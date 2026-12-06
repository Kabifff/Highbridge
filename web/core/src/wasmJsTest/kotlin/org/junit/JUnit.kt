// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
// Lets the app's JUnit 4 protocol tests run unchanged against the WebAssembly build.
package org.junit

typealias Test = kotlin.test.Test
typealias Before = kotlin.test.BeforeTest
typealias After = kotlin.test.AfterTest
typealias Ignore = kotlin.test.Ignore

object Assert {
    fun assertEquals(expected: Any?, actual: Any?) = kotlin.test.assertEquals(expected, actual)
    fun assertEquals(message: String?, expected: Any?, actual: Any?) = kotlin.test.assertEquals(expected, actual, message)
    fun assertEquals(expected: Double, actual: Double, delta: Double) { kotlin.test.assertTrue(kotlin.math.abs(expected - actual) <= delta, "expected $expected but was $actual (±$delta)") }
    fun assertEquals(message: String?, expected: Double, actual: Double, delta: Double) { kotlin.test.assertTrue(kotlin.math.abs(expected - actual) <= delta, "$message: expected $expected but was $actual") }
    fun assertEquals(expected: Float, actual: Float, delta: Float) { kotlin.test.assertTrue(kotlin.math.abs(expected - actual) <= delta, "expected $expected but was $actual (±$delta)") }
    fun assertEquals(expected: Long, actual: Long) = kotlin.test.assertEquals(expected, actual)
    fun assertNotEquals(unexpected: Any?, actual: Any?) = kotlin.test.assertNotEquals(unexpected, actual)
    fun assertNotEquals(message: String?, unexpected: Any?, actual: Any?) = kotlin.test.assertNotEquals(unexpected, actual, message)
    fun assertTrue(condition: Boolean) = kotlin.test.assertTrue(condition)
    fun assertTrue(message: String?, condition: Boolean) = kotlin.test.assertTrue(condition, message)
    fun assertFalse(condition: Boolean) = kotlin.test.assertFalse(condition)
    fun assertFalse(message: String?, condition: Boolean) = kotlin.test.assertFalse(condition, message)
    fun assertNull(actual: Any?) = kotlin.test.assertNull(actual)
    fun assertNull(message: String?, actual: Any?) = kotlin.test.assertNull(actual, message)
    fun assertNotNull(actual: Any?) { kotlin.test.assertNotNull(actual) }
    fun assertNotNull(message: String?, actual: Any?) { kotlin.test.assertNotNull(actual, message) }
    fun assertArrayEquals(expected: ByteArray?, actual: ByteArray?) = kotlin.test.assertContentEquals(expected, actual)
    fun assertArrayEquals(message: String?, expected: ByteArray?, actual: ByteArray?) = kotlin.test.assertContentEquals(expected, actual, message)
    fun assertArrayEquals(expected: IntArray?, actual: IntArray?) = kotlin.test.assertContentEquals(expected, actual)
    fun assertArrayEquals(expected: Array<out Any?>?, actual: Array<out Any?>?) = kotlin.test.assertContentEquals(expected?.toList(), actual?.toList())
    fun assertSame(expected: Any?, actual: Any?) = kotlin.test.assertSame(expected, actual)
    fun fail(message: String? = null): Nothing = kotlin.test.fail(message)
}
