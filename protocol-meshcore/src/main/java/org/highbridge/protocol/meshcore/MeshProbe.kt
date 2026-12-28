// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.protocol.meshcore

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.highbridge.core.protocol.RadioEvent

/**
 * Tests of the mesh around a MeshCore companion radio, each one run from start to finish: who answers nearby, a ping to
 * one repeater, a trace along a path and back, a message followed across the mesh, and a sweep of many repeaters. Pings
 * and traces go only through the repeaters they name; only [meshTest] floods.
 */
class MeshProbe(private val mc: MeshCoreRadio) {
    /** Waiting times (shortened in tests). */
    var nearbyMs = 10_000L; var pingMs = 5_000L; var perHopMs = 2_500L; var testMs = 15_000L

    /** A repeater or room server that answered: how well we heard it ([snr], [rssi]) and how well it heard us ([remoteSnr]). */
    data class Near(val keyHex: String, val nodeType: Int, val snr: Float, val rssi: Int, val remoteSnr: Float)

    /** Asks everything in direct range to answer, and lists who did, best first. [onAnswer] gets each one as it arrives. */
    suspend fun nearby(onAnswer: (Near) -> Unit = {}): Result<List<Near>> = runCatching {
        val got = LinkedHashMap<String, Near>()
        val tag = (kotlin.random.Random.nextInt() and 0x7FFFFFFF).coerceAtLeast(1)
        coroutineScope {
            val job = launch(start = CoroutineStart.UNDISPATCHED) {
                mc.discoverReplies.collect { r ->
                    if (r.tag != tag) return@collect
                    val n = Near(MC.hex(r.publicKey), r.nodeType, r.snr, r.rssi, r.remoteSnr)
                    if (got.put(n.keyHex, n) == null) onAnswer(n)
                }
            }
            try { mc.discoverNearby(tag).getOrThrow(); delay(nearbyMs) } finally { job.cancel() }
        }
        got.values.sortedByDescending { minOf(it.snr, it.remoteSnr) }
    }

    /** A ping's answer: how well the repeater heard us ([there]), how well we heard it ([back]), and how long it took. */
    data class Ping(val there: Float?, val back: Float, val ms: Long)

    /**
     * Pings one repeater in direct range by its public key ([keyHex], at least 4 bytes). It's asked by 4 bytes of its key first,
     * so another repeater can't answer for it, and then by 1 byte for firmware that only knows those, unless a contact of
     * yours starts with the same byte. Null when nothing came back.
     */
    suspend fun ping(keyHex: String): Result<Ping?> = runCatching {
        for (id in pingIds(keyHex, mc.contacts.value.values.filter { it.isRepeater || it.isRoom }.map { MC.hex(it.publicKey) })) {
            val (t, ms) = trace(listOf(id), pingMs) ?: continue
            return@runCatching Ping(t.snrs.firstOrNull(), t.finalSnr, ms)
        }
        null
    }

    /** One stop of a path trace: the repeater's id and how well it heard the stop before it. */
    data class Stop(val id: String, val snr: Float?)
    /** The way out and the way back, and how well our own radio heard the last hop home. */
    data class PathResult(val out: List<Stop>, val back: List<Stop>, val home: Float, val ms: Long)

    /** Traces through [ids] in order and back again. Null when no answer came: one of the links on the way didn't work. */
    suspend fun tracePath(ids: List<String>): Result<PathResult?> = runCatching {
        require(ids.isNotEmpty()) { "Add at least one repeater to the path" }
        val loop = ids + ids.dropLast(1).reversed()
        val (t, ms) = trace(loop, pingMs + perHopMs * loop.size) ?: return@runCatching null
        val stops = loop.mapIndexed { i, id -> Stop(id, t.snrs.getOrNull(i)) }
        PathResult(stops.take(ids.size), stops.drop(ids.size), t.finalSnr, ms)
    }

    private suspend fun trace(hops: List<String>, timeoutMs: Long): Pair<MC.Trace, Long>? = coroutineScope {
        // Listening starts before the trace goes out, so an answer that beats the radio's "sent" isn't missed.
        val replies = Channel<MC.Trace>(Channel.UNLIMITED)
        val job = launch(start = CoroutineStart.UNDISPATCHED) { mc.traceReplies.collect { replies.trySend(it) } }
        try {
            val t0 = System.currentTimeMillis()
            val tag = mc.traceHops(hops).getOrThrow()
            withTimeoutOrNull(timeoutMs) {
                var t = replies.receive()
                while (t.tag != tag) t = replies.receive()
                t to System.currentTimeMillis() - t0
            }
        } finally { job.cancel() }
    }

    /** One copy of the test message heard back: the repeaters it had passed through, the last being the one we heard. */
    data class Copy(val path: List<String>, val snr: Float, val rssi: Int)
    /** [contentHash] is what analyzers file the message under, to ask them who heard it; null when it can't be worked out. */
    data class TestResult(val copies: List<Copy>, val contentHash: String?)

    /** Sends [text] on a channel and listens for the repeaters that pass it on. */
    suspend fun meshTest(channel: Int, text: String, onCopy: (Copy) -> Unit = {}): Result<TestResult> = runCatching {
        val heard = ArrayList<RadioEvent.Repeat>()
        var id: String? = null
        coroutineScope {
            val job = launch(start = CoroutineStart.UNDISPATCHED) {
                mc.events.filterIsInstance<RadioEvent.Repeat>().collect { if (it.outgoing && (id == null || it.packetId == id)) { heard += it; if (id != null) onCopy(copy(it)) } }
            }
            try {
                id = mc.sendText(channel, text, null).getOrThrow()
                heard.filter { it.packetId == id }.forEach { onCopy(copy(it)) }
                delay(testMs)
            } finally { job.cancel() }
        }
        TestResult(heard.filter { it.packetId == id }.map(::copy), id?.let { hashOfSent(channel, it, text) })
    }

    private fun copy(r: RadioEvent.Repeat) = Copy(r.path, r.snr, r.rssi)

    /** The analyzer id of a channel message we sent, rebuilt from its send time ("mc-out-<time>-…"), our name and the channel's key. */
    internal fun hashOfSent(channel: Int, packetId: String, text: String): String? {
        val ts = packetId.split('-').getOrNull(2)?.toLongOrNull()?.toInt() ?: return null
        val name = mc.selfInfo.value?.name ?: return null
        val secret = mc.channelSecret(channel) ?: return null
        return MC.contentHash(MC.PAYLOAD_GRP_TXT, MC.sealGroupText(secret, ts, "$name: $text"))
    }

    /** Pings each of [keys] in turn, [gapMs] apart so the channel gets a rest. [onResult] gets each answer (null: none). */
    suspend fun sweep(keys: List<String>, tries: Int = 1, gapMs: Long = 2_000, onResult: (key: String, best: Ping?) -> Unit) {
        keys.forEachIndexed { i, k ->
            if (i > 0) delay(gapMs)
            var best: Ping? = null
            repeat(tries.coerceIn(1, 5)) { n ->
                if (n > 0) delay(gapMs)
                ping(k).getOrThrow()?.let { p -> if (best == null || p.back > best!!.back) best = p }
            }
            onResult(k, best)
        }
    }

    companion object {
        /** The ids to ask a repeater by, in order: 4 bytes of its key, then 1 byte when no other repeater in [known] shares it. */
        fun pingIds(keyHex: String, known: Collection<String>): List<String> {
            val k = keyHex.lowercase()
            require(k.length >= 2 && k.all { it in "0123456789abcdef" }) { "That isn't a repeater's key" }
            val short = k.take(2)
            val unique = known.none { val o = it.lowercase(); o.startsWith(short) && !o.startsWith(k.take(8)) }
            return listOfNotNull(k.take(8).takeIf { it.length == 8 }, short.takeIf { unique || k.length < 8 })
        }

        /** Reads a typed path: ids separated by commas, spaces, arrows or line breaks, all 1, 2 or 4 bytes. Null if it isn't one. */
        fun parsePath(text: String): List<String>? {
            val ids = text.lowercase().split(Regex("[\\s,>→]+")).filter { it.isNotEmpty() }
            if (ids.isEmpty() || ids.any { i -> i.any { it !in "0123456789abcdef" } || i.length !in listOf(2, 4, 8) || i.length != ids[0].length }) return null
            return ids.takeIf { (it.size * 2 - 1) * it[0].length / 2 <= MC.MAX_PATH_SIZE }
        }
    }
}
