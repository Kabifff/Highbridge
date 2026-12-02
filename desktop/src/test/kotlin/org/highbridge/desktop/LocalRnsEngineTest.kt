// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import kotlin.test.*
import org.highbridge.protocol.reticulum.RnsEngine
import org.json.JSONObject
import java.net.ServerSocket
import java.net.InetAddress
import kotlin.concurrent.thread

class LocalRnsEngineTest {
    @Test fun authenticatedLocalProtocol() {
        val token = "test-token-1234567890"
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            val worker = thread(isDaemon=true) {
                server.accept().use { socket ->
                    val reader = socket.getInputStream().bufferedReader()
                    val writer = socket.getOutputStream().bufferedWriter()
                    while (true) {
                        val line = reader.readLine() ?: break
                        val c = JSONObject(line)
                        val value = when(c.getString("cmd")) {
                            "hello" -> if(c.optString("token")==token) "1" else "wrong"
                            "start" -> "00112233445566778899aabbccddeeff"
                            "status" -> "mock running"
                            "send" -> c.getString("text")
                            else -> ""
                        }
                        writer.write(JSONObject().put("req",c.getInt("req")).put("ok",true).put("value",value).toString()); writer.newLine(); writer.flush()
                    }
                }
            }
            LocalRnsEngine(server.localPort,token).use { engine ->
                val opts = RnsEngine.StartOptions("",false,emptyList(),false,1200,"Test")
                assertEquals("00112233445566778899aabbccddeeff",engine.start(opts))
                assertEquals("mock running",engine.status())
                assertEquals("hello",engine.sendLxmf("00112233445566778899aabbccddeeff","hello"))
            }
            worker.join(3000)
            assertFalse(worker.isAlive)
        }
    }
}
