// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * A stand-in for the Bluetooth helper, run as its own process: replies to every command, and acts on a few
 * test characteristics. "die" exits without replying, "flood" sends a burst of notifications first.
 */
object FakeBleHelper {
    @JvmStatic fun main(args: Array<String>) {
        val out = System.out
        System.`in`.bufferedReader().forEachLine { line ->
            val req = Regex("\"req\":(\\d+)").find(line)?.groupValues?.get(1) ?: "0"
            val char = Regex("\"char\":\"([^\"]*)\"").find(line)?.groupValues?.get(1) ?: ""
            when {
                line.contains("\"quit\"") -> { out.flush(); kotlin.system.exitProcess(0) }
                char == "die" -> kotlin.system.exitProcess(3)
                char == "flood" -> {
                    val data = Base64.getEncoder().encodeToString(ByteArray(48) { it.toByte() })
                    repeat(5_000) { out.println("{\"ev\":\"notify\",\"char\":\"flood\",\"data\":\"$data\"}") }
                }
            }
            out.println(if (line.contains("\"read\"")) "{\"ev\":\"value\",\"req\":$req,\"data\":\"AQI=\"}" else "{\"ev\":\"ok\",\"req\":$req}")
            out.flush()
        }
    }
}

class BleHelperTest {
    private fun fake() = BleHelper {
        listOf(File(System.getProperty("java.home"), "bin/java").absolutePath, "-cp", System.getProperty("java.class.path"), FakeBleHelper::class.java.name)
    }

    @Test fun repliesReachTheirRequests() = runBlocking {
        val h = fake()
        try {
            withTimeout(20_000) {
                h.write("svc", "chr", byteArrayOf(1))
                assertEquals(listOf<Byte>(1, 2), h.read("svc", "chr").toList())
            }
        } finally { h.close() }
    }

    @Test fun aHelperThatStopsFailsItsRequestAndTheNextCallStartsAFreshOne() = runBlocking {
        val h = fake()
        try {
            withTimeout(30_000) {
                h.write("svc", "chr", byteArrayOf(1))
                val e = assertFailsWith<BleError> { h.read("svc", "die") }
                assertEquals("helper_stopped", e.code)
                while (h.isRunning) kotlinx.coroutines.delay(20)
                h.write("svc", "chr", byteArrayOf(2))   // starts a new helper
                assertTrue(h.isRunning)
            }
        } finally { h.close() }
    }

    @Test fun aBurstOfNotificationsArrivesWhileCommandsKeepGoing() = runBlocking {
        val h = fake()
        try {
            withTimeout(60_000) {
                h.write("svc", "chr", byteArrayOf(0))
                // Listen before asking for the burst: a shared flow doesn't keep what arrives before anyone listens.
                val got = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { h.notifications.take(5_000).toList() }
                val writes = async { repeat(200) { h.write("svc", "chr", byteArrayOf(it.toByte())) } }
                h.subscribe("svc", "flood")
                writes.await()
                assertEquals(5_000, got.await().size)
            }
        } finally { h.close() }
    }

    @Test fun closingFailsWhatsStillWaiting() = runBlocking {
        val h = fake()
        h.write("svc", "chr", byteArrayOf(1))
        h.close()
        assertTrue(!h.connected.first())
    }
}
