// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.feature.bridge

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.highbridge.core.protocol.MeshChannel
import org.highbridge.core.protocol.MeshNode
import org.highbridge.core.protocol.MeshPacket
import org.highbridge.core.protocol.MeshPayload
import org.highbridge.core.protocol.MeshTransport
import org.highbridge.core.protocol.ProtocolType
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Collections

enum class BridgeMode(val label: String, val activeProtocols: Set<ProtocolType>) {
    MESHTASTIC_MESHCORE("Meshtastic ↔ MeshCore", setOf(ProtocolType.MESHTASTIC, ProtocolType.MESHCORE)),
    MESHTASTIC_RETICULUM("Meshtastic ↔ Reticulum", setOf(ProtocolType.MESHTASTIC, ProtocolType.RETICULUM)),
    MESHCORE_RETICULUM("MeshCore ↔ Reticulum", setOf(ProtocolType.MESHCORE, ProtocolType.RETICULUM)),
    ALL_THREE("All three", setOf(ProtocolType.MESHTASTIC, ProtocolType.MESHCORE, ProtocolType.RETICULUM)),
}

data class BridgeRule(
    val id: String, val protocolA: ProtocolType, val channelA: Int,
    val protocolB: ProtocolType, val channelB: Int,
    val bidirectional: Boolean = true, val forwardMedia: Boolean = true,
    val prefixSenderTag: Boolean = true, val enabled: Boolean = true,
)

/** Saving pairs as text, and suggesting pairs from channel names. */
object BridgeRules {
    /** The pairs a new bridge starts with: each network's main channel (Meshtastic's primary, MeshCore's Public). */
    fun defaults(): List<BridgeRule> = listOf(
        BridgeRule("mt-mc", ProtocolType.MESHTASTIC, 0, ProtocolType.MESHCORE, 0),
        BridgeRule("mt-rns", ProtocolType.MESHTASTIC, 0, ProtocolType.RETICULUM, 0),
        BridgeRule("mc-rns", ProtocolType.MESHCORE, 0, ProtocolType.RETICULUM, 0),
    )

    fun id(a: ProtocolType, ca: Int, b: ProtocolType, cb: Int) = "${a.shortTag}$ca-${b.shortTag}$cb".lowercase()

    /** "MESHTASTIC:1=MESHCORE:2:on:media;…" (flags: on/off, media/nomedia, tag/notag, both/oneway). */
    fun encode(rules: List<BridgeRule>): String = rules.joinToString(";") { r ->
        "${r.protocolA.name}:${r.channelA}=${r.protocolB.name}:${r.channelB}:" +
            listOf(if (r.enabled) "on" else "off", if (r.forwardMedia) "media" else "nomedia",
                if (r.prefixSenderTag) "tag" else "notag", if (r.bidirectional) "both" else "oneway").joinToString(",")
    }

    fun decode(s: String?): List<BridgeRule>? {
        if (s.isNullOrBlank()) return null
        return s.split(';').mapNotNull { item ->
            runCatching {
                val (left, right) = item.split('=', limit = 2)
                val (pa, ca) = left.split(':')
                val parts = right.split(':')
                val pb = ProtocolType.valueOf(parts[0]); val cb = parts[1].toInt()
                val flags = parts.getOrNull(2)?.split(',')?.toSet() ?: emptySet()
                val a = ProtocolType.valueOf(pa)
                BridgeRule(id(a, ca.toInt(), pb, cb), a, ca.toInt(), pb, cb, bidirectional = "oneway" !in flags,
                    forwardMedia = "nomedia" !in flags, prefixSenderTag = "notag" !in flags, enabled = "off" !in flags)
            }.getOrNull()
        }
    }

    private val ORDINALS = mapOf("1st" to "first", "2nd" to "second", "3rd" to "third", "4th" to "fourth", "5th" to "fifth",
        "6th" to "sixth", "7th" to "seventh", "8th" to "eighth", "9th" to "ninth", "10th" to "tenth")
    /** "West7th", "West Seventh" and "#west-seventh" all become "westseventh"; "St Paul" and "StPaul" match too. */
    fun normalize(name: String): String {
        var n = name.lowercase().removePrefix("#")
        ORDINALS.forEach { (k, v) -> n = n.replace(k, v) }
        n = n.replace("saint", "st")
        return n.filter { it.isLetterOrDigit() }
    }

    /**
     * Likely pairs between the [active] networks: channels whose names match, and each network's main channel
     * (slot 0) with the other's. Pairs [BridgePrivacy] wouldn't allow are left out.
     */
    fun suggest(channels: Map<ProtocolType, List<MeshChannel>>, active: Set<ProtocolType>, licensed: Set<ProtocolType> = emptySet()): List<BridgeRule> {
        val protos = active.sortedBy { it.ordinal }
        val out = mutableListOf<BridgeRule>()
        for (i in protos.indices) for (j in i + 1 until protos.size) {
            val a = protos[i]; val b = protos[j]
            val la = channels[a].orEmpty(); val lb = channels[b].orEmpty()
            val mainA = la.firstOrNull { it.index == 0 }; val mainB = lb.firstOrNull { it.index == 0 }
            if (mainA != null && mainB != null && BridgePrivacy.problem(mainA, mainB, licensed) == null) out += BridgeRule(id(a, 0, b, 0), a, 0, b, 0)
            for (ca in la) for (cb in lb) {
                if (ca.index == 0 && cb.index == 0) continue
                val na = normalize(ca.name); val nb = normalize(cb.name)
                if (na.isEmpty() || na != nb) continue
                if (BridgePrivacy.problem(ca, cb, licensed) == null) out += BridgeRule(id(a, ca.index, b, cb.index), a, ca.index, b, cb.index)
            }
        }
        return out.distinctBy { it.id }
    }
}

/**
 * What may be joined to what. A channel is open when anyone can read it (the network's well-known default key, or a
 * MeshCore hashtag channel anyone can join by name) and private otherwise. Private only ever goes with private, and
 * never to a Meshtastic radio in licensed (ham) mode, which sends everything unencrypted.
 */
object BridgePrivacy {
    fun isOpen(ch: MeshChannel): Boolean = !ch.isEncrypted || (ch.protocol == ProtocolType.MESHCORE && ch.name.startsWith("#"))

    /** Why two channels can't be joined: an English [template] with %s for [args], so apps can translate it. */
    data class Problem(val template: String, val args: List<String>) {
        override fun toString() = template.format(*args.toTypedArray())
    }

    /** Why [a] and [b] can't be joined, or null when they can. */
    fun check(a: MeshChannel?, b: MeshChannel?, licensed: Set<ProtocolType> = emptySet()): Problem? {
        if (a == null || b == null) return null
        if (a.protocol == b.protocol) return Problem("Both are on %s; pick channels on two different networks", listOf(a.protocol.shortTag))
        val oa = isOpen(a); val ob = isOpen(b)
        if (oa != ob) {
            val priv = if (oa) b else a; val open = if (oa) a else b
            return Problem("\"%s\" is private and \"%s\" is open to anyone, so its messages would stop being private", listOf(priv.name, open.name))
        }
        if (!oa) listOf(a, b).firstOrNull { it.protocol in licensed }?.let {
            return Problem("Your %s radio is in licensed (ham) mode, which can't carry encrypted messages", listOf(it.protocol.shortTag))
        }
        return null
    }

    /** [check] in plain English, or null when they can be joined. */
    fun problem(a: MeshChannel?, b: MeshChannel?, licensed: Set<ProtocolType> = emptySet()): String? = check(a, b, licensed)?.toString()
}

data class BridgeStats(
    val isRunning: Boolean = false, val activeMode: BridgeMode = BridgeMode.MESHTASTIC_MESHCORE,
    val forwardedCount: Int = 0, val loopsBlocked: Int = 0, val failedCount: Int = 0,
    val lastEvent: String = "Idle",
)

/** Remembers recently bridged messages so they aren't bridged back and forth forever. */
class DeduplicationCache(
    private val maxEntries: Int = 500,
    ttlMs: Long = 120_000L,
    private val nanoClock: () -> Long = System::nanoTime, // monotonic: immune to clock changes
) {
    private val ttlNanos = ttlMs * 1_000_000L
    private val map = object : LinkedHashMap<String, Long>(maxEntries, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?) = size > maxEntries
    }

    @Synchronized
    fun isDuplicateOrRecord(fingerprint: String): Boolean {
        val now = nanoClock()
        val existing = map[fingerprint]
        if (existing != null && (now - existing) < ttlNanos) return true
        map[fingerprint] = now
        return false
    }

    /** For a message that couldn't be sent: when the person sends it again, it isn't a loop. */
    @Synchronized
    fun forget(fingerprint: String) { map.remove(fingerprint) }

    companion object {
        private val TAG_CHAIN = Regex("^(?:\\[(?:MT|MC|RNS):([^\\]]{1,40})]\\s*)+")
        private val ONE_TAG = Regex("\\[(?:MT|MC|RNS):([^\\]]{1,40})]")

        /** Splits "[MC:bridge] [MT:alice] hi" into origin "alice" and body "hi". */
        fun parse(text: String, fallbackSender: String): Pair<String, String> {
            val chain = TAG_CHAIN.find(text) ?: return fallbackSender to text.trim()
            val origin = ONE_TAG.findAll(chain.value).lastOrNull()?.groupValues?.get(1) ?: fallbackSender
            return origin to text.substring(chain.value.length).trim()
        }

        fun hasTag(text: String): Boolean = TAG_CHAIN.containsMatchIn(text.trimStart())

        /** Same text from two different people is NOT a duplicate; the same person's text echoed back is. */
        fun fingerprint(origin: String, body: String, pairKey: String): String = sha("$pairKey|$origin|$body")

        fun fingerprintBytes(portId: Int, data: ByteArray, pairKey: String): String =
            sha("$pairKey|BIN:$portId|" + data.joinToString("") { "%02x".format(it) })

        private fun sha(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray())
            .take(12).joinToString("") { "%02x".format(it) }
    }
}

class MeshBridgeEngine(
    private val transports: Map<ProtocolType, MeshTransport>,
    private val scope: CoroutineScope,
) {
    private val dedup = DeduplicationCache()
    /** Packet ids this bridge sent, so its own messages are never re-bridged. */
    private val sentIds: MutableSet<String> = Collections.synchronizedSet(LinkedHashSet())

    private val _mode = MutableStateFlow(BridgeMode.MESHTASTIC_MESHCORE)
    val mode: StateFlow<BridgeMode> = _mode.asStateFlow()

    private val _rules = MutableStateFlow(BridgeRules.defaults())
    val rules: StateFlow<List<BridgeRule>> = _rules.asStateFlow()

    /** Pass on private messages that start with "@Name" to that person on another network. */
    private val _relay = MutableStateFlow(false)
    val relayDirect: StateFlow<Boolean> = _relay.asStateFlow()
    fun setRelayDirect(on: Boolean) { _relay.value = on }

    /** Which networks' radios are in licensed (ham) mode right now (set by the app). */
    @Volatile var licensed: () -> Set<ProtocolType> = { emptySet() }
    /** Senders blocked or ignored on this phone: never bridged or relayed (set by the app). */
    @Volatile var blocked: (ProtocolType, String) -> Boolean = { _, _ -> false }

    private val _stats = MutableStateFlow(BridgeStats())
    val stats: StateFlow<BridgeStats> = _stats.asStateFlow()
    private val jobs = mutableListOf<Job>()

    @Synchronized
    fun setBridgeMode(newMode: BridgeMode) {
        val wasRunning = _stats.value.isRunning
        if (wasRunning) stop()
        _mode.value = newMode
        _stats.update { it.copy(activeMode = newMode, lastEvent = "Mode: ${newMode.label}") }
        if (wasRunning) start()
    }

    fun updateRules(newRules: List<BridgeRule>) { _rules.value = newRules }

    @Synchronized
    fun start() {
        if (_stats.value.isRunning) return
        _stats.update { it.copy(isRunning = true, activeMode = _mode.value, lastEvent = "Active: ${_mode.value.label}") }
        _mode.value.activeProtocols.forEach { proto ->
            val transport = transports[proto] ?: return@forEach
            jobs += scope.launch {
                // If a radio disconnects or its flow fails, keep retrying instead of silently dying.
                while (isActive) {
                    try {
                        transport.incomingPackets.collect { handleIncoming(it, transport) }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        _stats.update { it.copy(lastEvent = "${proto.shortTag} error: ${e.message ?: e::class.simpleName}") }
                    }
                    delay(5_000)
                }
            }
        }
    }

    @Synchronized
    fun stop() {
        jobs.forEach { it.cancel() }; jobs.clear()
        _stats.update { it.copy(isRunning = false, lastEvent = "Bridge stopped") }
    }

    /** Public so unit tests can feed packets straight in. */
    suspend fun handleIncoming(packet: MeshPacket, source: MeshTransport) {
        val allowed = _mode.value.activeProtocols
        if (source.protocol !in allowed) return
        if (blocked(source.protocol, packet.fromNodeId)) {               // a block applies to automatic passing-on too
            _stats.update { it.copy(lastEvent = "Not passed on: blocked sender") }; return
        }
        if (!packet.isBroadcast) {                      // private messages only through the relay, and only when asked
            if (_relay.value) relay(packet, source)
            return
        }
        if (packet.packetId in sentIds) return          // our own message echoed back

        for (rule in _rules.value) {
            if (!rule.enabled) continue
            val (targetProto, targetChannel) = when {
                rule.protocolA == source.protocol && rule.channelA == packet.channelIndex -> rule.protocolB to rule.channelB
                rule.bidirectional && rule.protocolB == source.protocol && rule.channelB == packet.channelIndex -> rule.protocolA to rule.channelA
                else -> continue
            }
            if (targetProto !in allowed || targetProto == source.protocol) continue
            val target = transports[targetProto] ?: continue
            // Checked on every message, so a channel whose key changed after it was paired is still kept private.
            val why = BridgePrivacy.problem(source.channels.value.firstOrNull { it.index == packet.channelIndex },
                target.channels.value.firstOrNull { it.index == targetChannel }, licensed())
            if (why != null) { _stats.update { it.copy(failedCount = it.failedCount + 1, lastEvent = "Not passed on: $why") }; continue }
            val pairKey = listOf("${source.protocol}:${packet.channelIndex}", "$targetProto:$targetChannel").sorted().joinToString("<->")

            when (val payload = packet.payload) {
                is MeshPayload.Text -> {
                    val (origin, body) = DeduplicationCache.parse(payload.body, packet.fromShortName)
                    if (body.isEmpty()) continue
                    val print = DeduplicationCache.fingerprint(origin, body, pairKey)
                    if (dedup.isDuplicateOrRecord(print)) {
                        _stats.update { it.copy(loopsBlocked = it.loopsBlocked + 1) }; continue
                    }
                    val alreadyTagged = DeduplicationCache.hasTag(payload.body)
                    val outText = when {
                        alreadyTagged -> payload.body.trim()                          // don't stack tags
                        rule.prefixSenderTag -> "[${source.protocol.shortTag}:${packet.fromShortName}] $body"
                        else -> body
                    }
                    val sent = target.sendText(targetChannel, truncateUtf8(outText, target.maxPayloadBytes))
                    if (sent.isFailure) dedup.forget(print)
                    record(targetProto, sent, "${source.protocol.shortTag} → ${targetProto.shortTag}")
                }
                is MeshPayload.Binary -> {
                    if (!rule.forwardMedia) continue
                    if (payload.data.size > target.maxPayloadBytes) { _stats.update { it.copy(failedCount = it.failedCount + 1, lastEvent = "Media too large for ${targetProto.shortTag}") }; continue }
                    val print = DeduplicationCache.fingerprintBytes(payload.portId, payload.data, pairKey)
                    if (dedup.isDuplicateOrRecord(print)) {
                        _stats.update { it.copy(loopsBlocked = it.loopsBlocked + 1) }; continue
                    }
                    val sent = target.sendBinary(targetChannel, payload.portId, payload.data)
                    if (sent.isFailure) dedup.forget(print)
                    record(targetProto, sent, "Media → ${targetProto.shortTag}")
                }
            }
        }
    }

    // ------------------------------------------------------------------ private-message relay

    private val relayed: MutableSet<String> = Collections.synchronizedSet(LinkedHashSet())
    private val introduced: MutableSet<String> = Collections.synchronizedSet(LinkedHashSet())
    private val recentBySender = HashMap<String, ArrayDeque<Long>>()
    /** Monotonic clock for rate limits (replaceable in tests). */
    var nowMs: () -> Long = { System.nanoTime() / 1_000_000 }

    /**
     * A private message to this radio that starts with "@Name" (or "@[Full Name]") goes to the person with that
     * name on another bridged network, as a private message from this radio tagged with who wrote it. Anything
     * else is left alone: it's a normal private message to whoever runs the bridge.
     */
    private suspend fun relay(packet: MeshPacket, source: MeshTransport) {
        val text = (packet.payload as? MeshPayload.Text)?.takeIf { !it.emoji }?.body?.trim() ?: return
        val req = RelayRequest.parse(text) ?: return
        if (!relayed.add(source.protocol.name + packet.packetId)) return
        synchronized(relayed) { while (relayed.size > 500) relayed.remove(relayed.first()) }
        val from = packet.fromNodeId
        suspend fun reply(msg: String) = source.sendText(0, truncateUtf8(msg, source.maxPayloadBytes), from)
        if (req.body.isEmpty()) { reply("Relay: add your message after the name, like @${req.name} see you at 7"); return }
        val key = "${source.protocol}:$from"
        val now = nowMs()
        val tooMany = synchronized(recentBySender) {
            // Forget senders whose window has passed, so a long-running bridge doesn't collect everyone it ever heard.
            if (recentBySender.size > 500) recentBySender.values.removeAll { it.isEmpty() || now - it.last() > RELAY_WINDOW_MS }
            val q = recentBySender.getOrPut(key) { ArrayDeque() }
            while (q.isNotEmpty() && now - q.first() > RELAY_WINDOW_MS) q.removeFirst()
            if (q.size >= RELAY_LIMIT) true else { q.addLast(now); false }
        }
        if (tooMany) { reply("Relay: please wait a few minutes before sending more"); return }

        val others = _mode.value.activeProtocols - source.protocol
        val matches = others.flatMap { p -> transports[p]?.let { t -> RelayRequest.find(req.name, t.discoveredNodes.value).map { p to it } }.orEmpty() }
        val where = others.joinToString(" or ") { it.shortTag }
        when {
            matches.isEmpty() -> { reply("Relay: nobody called ${req.name} on $where"); return }
            matches.size > 1 -> {
                reply(truncateUtf8("Relay: ${matches.size} people match ${req.name}: " +
                    matches.take(4).joinToString(", ") { (p, n) -> "${n.longName.ifBlank { n.shortName }} (${p.shortTag})" } + ". Use the full name: @[Full Name]", source.maxPayloadBytes))
                return
            }
        }
        val (targetProto, node) = matches.single()
        val target = transports.getValue(targetProto)
        val senderName = source.discoveredNodes.value.firstOrNull { it.id == from }?.longName?.ifBlank { null } ?: packet.fromShortName.ifBlank { from }
        val out = truncateUtf8("[${source.protocol.shortTag}:$senderName] ${req.body}", target.maxPayloadBytes)
        val r = target.sendText(0, out, node.id)
        record(targetProto, r, "Private message ${source.protocol.shortTag} → ${targetProto.shortTag}")
        if (r.isFailure) { reply("Relay: couldn't send to ${req.name}: ${r.exceptionOrNull()?.message ?: "no answer"}"); return }
        // The first time someone gets a relayed message, tell them how to answer.
        val first = introduced.add("$targetProto:${node.id}")
        synchronized(introduced) { while (introduced.size > 1000) introduced.remove(introduced.first()) }
        if (first) target.sendText(0, truncateUtf8("Sent through a bridge. To answer, start with ${RelayRequest.mention(senderName)}", target.maxPayloadBytes), node.id)
    }

    private fun record(target: ProtocolType, result: Result<String>, event: String) {
        result.onSuccess { id ->
            sentIds += id
            synchronized(sentIds) { while (sentIds.size > 1000) sentIds.remove(sentIds.first()) }
            _stats.update { it.copy(forwardedCount = it.forwardedCount + 1, lastEvent = event) }
        }.onFailure { e ->
            _stats.update { it.copy(failedCount = it.failedCount + 1, lastEvent = "Failed to ${target.shortTag}: ${e.message}") }
        }
    }

    companion object {
        /** Each person may send this many relayed messages in [RELAY_WINDOW_MS]. */
        const val RELAY_LIMIT = 10
        const val RELAY_WINDOW_MS = 10 * 60_000L

        /** Cuts text to fit [maxBytes] of UTF-8 without breaking a character in half. */
        fun truncateUtf8(text: String, maxBytes: Int): String {
            if (text.toByteArray(StandardCharsets.UTF_8).size <= maxBytes) return text
            val sb = StringBuilder(); var used = 0; val ell = "…"; val ellBytes = 3
            var i = 0
            while (i < text.length) {
                val cp = text.codePointAt(i); val ch = String(Character.toChars(cp))
                val b = ch.toByteArray(StandardCharsets.UTF_8).size
                if (used + b + ellBytes > maxBytes) break
                sb.append(ch); used += b; i += Character.charCount(cp)
            }
            return sb.append(ell).toString()
        }
    }
}

/** "@Name message" or "@[Full Name] message" sent privately to the bridge. */
data class RelayRequest(val name: String, val body: String) {
    companion object {
        fun parse(text: String): RelayRequest? {
            val t = text.trim()
            if (!t.startsWith("@") || t.length < 2) return null
            return if (t.startsWith("@[")) {
                val close = t.indexOf(']')
                if (close < 3) null else RelayRequest(t.substring(2, close).trim(), t.substring(close + 1).trimStart(' ', ':', ',').trim())
            } else {
                val end = t.indexOfFirst { it.isWhitespace() || it == ':' || it == ',' }.let { if (it < 0) t.length else it }
                if (end < 2) null else RelayRequest(t.substring(1, end), t.substring(end).trimStart(' ', ':', ',').trim())
            }.takeIf { it?.name?.isNotBlank() == true }
        }

        /** How to mention [name] so the relay finds it: brackets when it has spaces. */
        fun mention(name: String) = if (name.any { it.isWhitespace() }) "@[$name]" else "@$name"

        /** People called [name]: exact long or short name or id first, then a unique start of a long name. */
        fun find(name: String, nodes: List<MeshNode>): List<MeshNode> {
            val n = name.trim()
            val exact = nodes.filter { it.longName.equals(n, true) || it.shortName.equals(n, true) || it.id.equals(n, true) }
            if (exact.isNotEmpty()) return exact.distinctBy { it.id }
            return nodes.filter { n.length >= 3 && it.longName.startsWith(n, true) }.distinctBy { it.id }
        }
    }
}
