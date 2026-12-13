// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.MulticastSocket
import java.net.SocketTimeoutException

/**
 * Finds Meshtastic radios on the local network: Wi-Fi radios (ESP32) and meshtasticd announce themselves over mDNS as
 * `_meshtastic._tcp`, with their short name and node ID. One query from a spare port (so the computer's own mDNS
 * service can keep port 5353), answered directly or to the whole network; whatever answers within [timeoutMs] is kept.
 */
object MdnsBrowser {
    data class Found(val name: String, val host: String, val port: Int, val shortName: String?, val nodeId: String?)

    const val SERVICE = "_meshtastic._tcp.local"
    private val GROUP: InetAddress = InetAddress.getByName("224.0.0.251")

    suspend fun find(service: String = SERVICE, timeoutMs: Int = 2500): List<Found> = withContext(Dispatchers.IO) {
        val sock = MulticastSocket(0)
        try {
            sock.soTimeout = 250
            runCatching { sock.timeToLive = 255 }
            runCatching { @Suppress("DEPRECATION") sock.joinGroup(GROUP) }
            val q = query(service)
            repeat(2) { sock.send(DatagramPacket(q, q.size, GROUP, 5353)) }
            val records = mutableListOf<Rec>()
            val end = System.currentTimeMillis() + timeoutMs
            val buf = ByteArray(9000)
            while (System.currentTimeMillis() < end) {
                val p = DatagramPacket(buf, buf.size)
                try { sock.receive(p) } catch (_: SocketTimeoutException) { continue }
                runCatching { records += parse(buf.copyOf(p.length), p.address) }
            }
            assemble(records, service)
        } finally { runCatching { sock.close() } }
    }

    /** A record from an answer: [kind] is "PTR", "SRV", "TXT" or "A". */
    internal data class Rec(val name: String, val kind: String, val data: String, val port: Int = 0, val from: InetAddress? = null)

    internal fun query(service: String): ByteArray {
        val o = ByteArrayOutputStream()
        o.write(byteArrayOf(0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0))       // id 0, flags 0, one question
        writeName(o, service)
        o.write(byteArrayOf(0, 12, 0x80.toByte(), 1))                    // PTR, class IN with the "answer me directly" bit
        return o.toByteArray()
    }

    private fun writeName(o: ByteArrayOutputStream, name: String) {
        name.trimEnd('.').split('.').forEach { l -> val b = l.toByteArray(); o.write(b.size); o.write(b) }
        o.write(0)
    }

    internal fun parse(b: ByteArray, from: InetAddress?): List<Rec> {
        fun u16(i: Int) = ((b[i].toInt() and 0xFF) shl 8) or (b[i + 1].toInt() and 0xFF)
        /** Reads a (possibly compressed) name at [start]; returns it and where reading continues. */
        fun name(start: Int): Pair<String, Int> {
            val parts = mutableListOf<String>(); var i = start; var end = -1; var jumps = 0
            while (true) {
                val len = b[i].toInt() and 0xFF
                when {
                    len == 0 -> { if (end < 0) end = i + 1; break }
                    len and 0xC0 == 0xC0 -> { if (end < 0) end = i + 2; i = ((len and 0x3F) shl 8) or (b[i + 1].toInt() and 0xFF); require(++jumps < 20) }
                    else -> { parts += String(b, i + 1, len, Charsets.UTF_8); i += len + 1 }
                }
            }
            return parts.joinToString(".") to end
        }
        val qd = u16(4); val an = u16(6); val ns = u16(8); val ar = u16(10)
        var i = 12
        repeat(qd) { i = name(i).second + 4 }
        val out = mutableListOf<Rec>()
        repeat(an + ns + ar) {
            val (n, after) = name(i); i = after
            val type = u16(i); val len = u16(i + 8); val d = i + 10
            when (type) {
                12 -> out += Rec(n, "PTR", name(d).first)
                33 -> out += Rec(n, "SRV", name(d + 6).first, port = u16(d + 4))
                16 -> { var j = d; val txt = mutableListOf<String>(); while (j < d + len) { val l = b[j].toInt() and 0xFF; txt += String(b, j + 1, l, Charsets.UTF_8); j += l + 1 }
                        out += Rec(n, "TXT", txt.joinToString("\n")) }
                1 -> if (len == 4) out += Rec(n, "A", InetAddress.getByAddress(b.copyOfRange(d, d + 4)).hostAddress)
            }
            i = d + len
        }
        return out.map { it.copy(from = from) }
    }

    internal fun assemble(records: List<Rec>, service: String): List<Found> {
        val svc = service.trimEnd('.').lowercase()
        val instances = records.filter { it.kind == "PTR" && it.name.lowercase() == svc }.map { it.data }.distinct()
        return instances.mapNotNull { inst ->
            val srv = records.lastOrNull { it.kind == "SRV" && it.name.equals(inst, true) }
            val txt = records.lastOrNull { it.kind == "TXT" && it.name.equals(inst, true) }?.data?.lines()
                ?.associate { it.substringBefore('=') to it.substringAfter('=', "") } ?: emptyMap()
            val target = srv?.data
            val ip = records.lastOrNull { it.kind == "A" && target != null && it.name.equals(target, true) }?.data
                ?: records.firstOrNull { it.name.equals(inst, true) }?.from?.takeIf { it is Inet4Address }?.hostAddress
                ?: return@mapNotNull null
            Found(inst.removeSuffix(".$svc").removeSuffix("." + service.trimEnd('.')), ip, srv?.port?.takeIf { it > 0 } ?: 4403,
                txt["shortname"]?.ifBlank { null }, txt["id"]?.ifBlank { null })
        }.distinctBy { it.host to it.port }
    }
}
