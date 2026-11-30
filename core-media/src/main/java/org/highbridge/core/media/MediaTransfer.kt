// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.core.media

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.highbridge.core.protocol.MeshPacket
import org.highbridge.core.protocol.MeshPayload
import org.highbridge.core.protocol.MeshTransport
import org.highbridge.core.protocol.ProtocolType
import kotlin.random.Random

/**
 * Sends photos and voice notes as numbered chunks, reassembles incoming ones, and asks for missing
 * chunks (NACK) after a quiet spell. The sender keeps its chunks for 15 minutes to answer NACKs.
 */
class MediaTransferManager(
    private val transports: () -> Map<ProtocolType, MeshTransport>,
    private val chunkIntervalMs: () -> Long = { 3_000L },
) {
    data class Incoming(val protocol: ProtocolType, val senderId: String, val senderName: String, val channelIndex: Int, val toNodeId: String?, val mediaType: MediaType, val data: ByteArray)
    data class Progress(val transferId: Int, val done: Int, val total: Int, val outgoing: Boolean)

    private class Sent(val protocol: ProtocolType, val channel: Int, val to: String?, val chunks: List<ByteArray>, val at: Long)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val reassembler = MediaReassembler()
    private val sent = HashMap<Int, Sent>()
    private val _completed = MutableSharedFlow<Incoming>(extraBufferCapacity = 32)
    val completed = _completed.asSharedFlow()
    private val _progress = MutableSharedFlow<Progress>(extraBufferCapacity = 64)
    val progress = _progress.asSharedFlow()
    private val origin = java.util.concurrent.ConcurrentHashMap<String, MeshPacket>()
    private val nacks = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private val nackOffsets = java.util.concurrent.ConcurrentHashMap<String, Int>()
    /** Recent incoming NACK timestamps per sender + transfer, guarded by itself. */
    private val nackTimes = HashMap<String, MutableList<Long>>()

    init {
        scope.launch {
            while (isActive) {
                delay(15_000)
                for ((sender, id) in reassembler.stalledTransfers(20_000)) {
                    val key = "$sender#$id"
                    val tries = nacks.merge(key, 1, Int::plus) ?: 1
                    if (tries > MAX_NACKS) { // the sender has gone; stop asking
                        reassembler.drop(sender, id); origin.remove(key); nacks.remove(key); nackOffsets.remove(key); continue
                    }
                    val info = reassembler.transferInfo(sender, id) ?: continue
                    val missing = reassembler.missingChunks(sender, id)
                    if (missing.isEmpty()) continue
                    val pkt = origin[key] ?: continue
                    val t = transports()[pkt.protocol] ?: continue
                    // Ask for a different 70-chunk slice each time when more than one frame is missing.
                    val offset = nackOffsets.getOrDefault(key, 0)
                    nackOffsets[key] = offset + NACK_CHUNK_WINDOW
                    reassembler.touch(sender, id)
                    // Ask the sender directly where the radio can (fewer packets on a busy channel). MeshCore
                    // can't send data to one contact, so its NACKs go on the channel the chunks came on.
                    val to = if (pkt.protocol == ProtocolType.MESHCORE) null
                        else pkt.fromNodeId.takeIf { !it.startsWith("name:") && !it.startsWith("channel-") }
                    runCatching { t.sendBinary(pkt.channelIndex, MediaFrame.PRIVATE_PORT_ID, MediaFrame.nack(info.first, id, info.second, missing, offset), to) }
                }
                val now = System.currentTimeMillis()
                val cutoff = now - 15 * 60_000
                synchronized(sent) { sent.entries.removeIf { it.value.at < cutoff } }
                synchronized(nackTimes) { nackTimes.entries.removeIf { it.value.isEmpty() || now - it.value.max() >= INBOUND_NACK_WINDOW_MS } }
            }
        }
    }

    companion object {
        const val MAX_NACKS = 5
        /** Ignore a sender that floods NACKs for one transfer, so retransmissions can't be amplified. */
        private const val MAX_INBOUND_NACKS = 3
        private const val INBOUND_NACK_WINDOW_MS = 30_000L
        private const val NACK_CHUNK_WINDOW = MediaFrame.DEFAULT_MAX_PAYLOAD / 2
    }

    fun chunkPayloadFor(p: ProtocolType): Int = when (p) {
        ProtocolType.MESHTASTIC -> 140
        ProtocolType.MESHCORE -> 110
        ProtocolType.RETICULUM -> 140
        ProtocolType.APRS -> 60
    }

    /** Splits and sends. Returns the transfer id. */
    fun send(protocol: ProtocolType, channelIndex: Int, toNodeId: String?, type: MediaType, data: ByteArray): Int {
        // MeshCore's companion protocol has no contact-data command. Fail before any chunk is
        // queued rather than sending private media to channel 0 and reporting success.
        require(protocol != ProtocolType.MESHCORE || toNodeId == null) { "MeshCore can't send photos or voice in a private chat yet. Send it on a channel instead" }
        val transport = transports()[protocol] ?: error("That radio isn't connected")
        val id = Random.nextInt(1, Int.MAX_VALUE)
        val chunks = MediaChunker.split(data, type, chunkPayloadFor(protocol), id)
        synchronized(sent) { sent[id] = Sent(protocol, channelIndex, toNodeId, chunks, System.currentTimeMillis()) }
        scope.launch {
            chunks.forEachIndexed { i, c ->
                if (transports()[protocol] !== transport) return@launch // radio went away; a NACK can finish it later
                transport.sendBinary(channelIndex, MediaFrame.PRIVATE_PORT_ID, c, toNodeId)
                _progress.emit(Progress(id, i + 1, chunks.size, true))
                if (i < chunks.lastIndex) delay(chunkIntervalMs())
            }
        }
        return id
    }

    /** Feed every incoming packet here; non-media packets are ignored. */
    fun onPacket(p: MeshPacket) {
        val bin = p.payload as? MeshPayload.Binary ?: return
        if (bin.portId != MediaFrame.PRIVATE_PORT_ID) return
        when (val ev = reassembler.onFrameReceived(p.fromNodeId, bin.data)) {
            is ReassemblyEvent.Progress -> {
                origin["${ev.senderId}#${ev.transferId}"] = p
                _progress.tryEmit(Progress(ev.transferId, ev.receivedChunks, ev.totalChunks, false))
            }
            is ReassemblyEvent.Completed -> {
                val key = "${ev.senderId}#${ev.transferId}"
                origin.remove(key); nacks.remove(key); nackOffsets.remove(key)
                synchronized(nackTimes) { nackTimes.remove(key) }
                _completed.tryEmit(Incoming(p.protocol, p.fromNodeId, p.fromShortName, p.channelIndex, p.toNodeId, ev.mediaType, ev.data))
            }
            is ReassemblyEvent.NackReceived -> resend(ev.senderId, ev.transferId, ev.missingChunks)
            null -> {}
        }
    }

    /** At most [MAX_INBOUND_NACKS] retransmission requests per sender and transfer in a short window. */
    private fun acceptNack(senderId: String, transferId: Int): Boolean = synchronized(nackTimes) {
        val key = "$senderId#$transferId"
        val now = System.currentTimeMillis()
        val times = nackTimes.getOrPut(key) { mutableListOf() }
        times.removeAll { now - it >= INBOUND_NACK_WINDOW_MS }
        if (times.size >= MAX_INBOUND_NACKS) false else { times.add(now); true }
    }

    private fun resend(senderId: String, transferId: Int, missing: List<Int>) {
        val s = synchronized(sent) { sent[transferId] } ?: return
        if (s.to != null && s.to != senderId) return // a DM's chunks are only resent to its recipient
        if (!acceptNack(senderId, transferId)) return
        val t = transports()[s.protocol] ?: return
        scope.launch {
            for (i in missing) {
                s.chunks.getOrNull(i)?.let { t.sendBinary(s.channel, MediaFrame.PRIVATE_PORT_ID, it, s.to) }
                delay(chunkIntervalMs())
            }
        }
    }
}
