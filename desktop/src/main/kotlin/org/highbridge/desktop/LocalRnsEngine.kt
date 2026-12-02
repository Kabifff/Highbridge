// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import org.highbridge.protocol.reticulum.RnsEngine
import org.highbridge.protocol.reticulum.RnsListener
import org.json.JSONObject
import java.io.BufferedWriter
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Base64
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Connects only to an explicitly launched, separately installed service over loopback.
 * No RNS/LXMF implementation, Python interpreter, or downloads are included. */
class LocalRnsEngine(private val port: Int, private val token: String) : RnsEngine, AutoCloseable {
    @Volatile override var listener: RnsListener? = null
    @Volatile override var rnodeWriter: ((ByteArray) -> Unit)? = null
    private val requests = ConcurrentHashMap<Int, CompletableFuture<JSONObject>>()
    private val seq = AtomicInteger()
    private val lock = Any()
    @Volatile private var socket: Socket? = null
    @Volatile private var writer: BufferedWriter? = null

    override fun start(o: RnsEngine.StartOptions): String {
        require(port in 1024..65535 && token.length in 16..256) { "Enter the service port and access token." }
        val s = Socket()
        try {
            s.connect(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 5000)
            socket = s
            writer = s.getOutputStream().bufferedWriter(Charsets.UTF_8)
            Thread({
                var reason = "Reticulum service disconnected"
                try {
                    s.getInputStream().bufferedReader(Charsets.UTF_8).use { input ->
                        while (true) {
                            val line = input.readLine() ?: break
                            require(line.length <= 1_000_000) { "Reticulum response too large" }
                            val e = JSONObject(line)
                            if (e.has("req")) requests[e.getInt("req")]?.complete(e) else dispatch(e)
                        }
                    }
                } catch (e: Exception) { reason = e.message ?: reason }
                finally {
                    if (socket === s) { close(); listener?.onDisconnected(reason) }
                }
            }, "Highbridge-local-RNS").apply { isDaemon = true; start() }
            request("hello", JSONObject().put("token", token), 5)
            return request("start", JSONObject().put("name", o.displayName), 60).getString("value")
        } catch (e: Exception) { runCatching { s.close() }; close(); throw e }
    }
    private fun dispatch(e: JSONObject) {
        when (e.optString("ev")) {
            "message" -> listener?.onMessage(e.getString("source"), e.optString("title"), e.getString("text"), e.getLong("time"), if (e.isNull("snr")) null else e.optDouble("snr").toFloat())
            "group" -> listener?.onGroupMessage(e.getInt("index"), e.getString("sender"), e.getString("text"))
            "announce" -> listener?.onAnnounce(e.getString("id"), e.optString("name"), e.optString("aspect"), e.optInt("hops"))
            "delivery" -> listener?.onDelivery(e.getString("id"), e.getBoolean("ok"))
            "log" -> listener?.onLog(e.optString("line").take(300))
        }
    }
    private fun request(cmd: String, args: JSONObject = JSONObject(), timeout: Long = 30): JSONObject = synchronized(lock) {
        val out = writer ?: error("Reticulum service is not connected")
        val id = seq.incrementAndGet()
        val future = CompletableFuture<JSONObject>()
        requests[id] = future
        try {
            out.write(args.put("cmd", cmd).put("req", id).toString()); out.newLine(); out.flush()
            val reply = future.get(timeout, TimeUnit.SECONDS)
            check(reply.optBoolean("ok")) { reply.optString("error", "Reticulum service error") }
            reply
        } catch (e: java.util.concurrent.TimeoutException) { close(); listener?.onDisconnected("Reticulum service timed out"); error("Reticulum service timed out") }
        finally { requests.remove(id) }
    }
    override fun stop() { close() }
    override fun close() {
        val s = socket
        socket = null
        writer = null
        runCatching { s?.close() }
        requests.values.forEach { it.completeExceptionally(IllegalStateException("Reticulum service disconnected")) }
        requests.clear()
    }
    override fun announce() { request("announce") }
    override fun sendLxmf(destHex: String, text: String) = request("send", JSONObject().put("dest", destHex).put("text", text)).getString("value")
    override fun joinGroup(index: Int, name: String, key: ByteArray) = request("join", JSONObject().put("index", index).put("name", name).put("key", Base64.getEncoder().encodeToString(key))).getString("value")
    override fun sendGroup(index: Int, sender: String, text: String) = request("group", JSONObject().put("index", index).put("sender", sender).put("text", text)).getString("value")
    override fun fetchPage(nodeHex: String, path: String, timeoutSec: Int) = request("page", JSONObject().put("id", nodeHex).put("path", path).put("timeout", timeoutSec), timeoutSec.toLong()+10).getString("value")
    override fun rnodeInbound(packet: ByteArray) { error("Configure RNode in the external service instead") }
    override fun status() = request("status").getString("value")
}
