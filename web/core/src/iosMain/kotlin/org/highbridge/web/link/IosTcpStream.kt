// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
@file:OptIn(ExperimentalForeignApi::class)

package org.highbridge.web.link

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocPointerTo
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.highbridge.core.protocol.link.TcpStreamLink
import platform.Foundation.NSLock
import platform.posix.AF_UNSPEC
import platform.posix.EINPROGRESS
import platform.posix.F_GETFL
import platform.posix.F_SETFL
import platform.posix.O_NONBLOCK
import platform.posix.POLLOUT
import platform.posix.SHUT_RDWR
import platform.posix.SOCK_STREAM
import platform.posix.SOL_SOCKET
import platform.posix.SO_ERROR
import platform.posix.SO_NOSIGPIPE
import platform.posix.addrinfo
import platform.posix.close as closeFd
import platform.posix.dup
import platform.posix.connect
import platform.posix.errno
import platform.posix.fcntl
import platform.posix.freeaddrinfo
import platform.posix.getaddrinfo
import platform.posix.getsockopt
import platform.posix.poll
import platform.posix.pollfd
import platform.posix.recv
import platform.posix.send
import platform.posix.setsockopt
import platform.posix.shutdown
import platform.posix.socket
import platform.posix.socklen_tVar

/**
 * A Wi-Fi radio: a TCP connection to a Meshtastic radio (port 4403) or a MeshCore companion (port 5000).
 * The socket is read on a background thread; whatever arrives goes to [incoming].
 */
class IosTcpStream(private val host: String, private val port: Int) : TcpStreamLink() {
    override val name: String = "$host:$port"
    private val _incoming = MutableSharedFlow<ByteArray>(extraBufferCapacity = 256, onBufferOverflow = BufferOverflow.SUSPEND)
    override val incoming: SharedFlow<ByteArray> = _incoming
    private val _open = MutableStateFlow(false)
    override val isOpen: StateFlow<Boolean> = _open
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var fd = -1
    private var closed = false
    private val stateLock = NSLock()
    private val ioLock = Mutex()

    private inline fun <T> locked(block: () -> T): T {
        stateLock.lock()
        try { return block() } finally { stateLock.unlock() }
    }

    // shutdown() wakes all users of this socket. Each pending I/O operation keeps its
    // own descriptor until it finishes, even if the system reuses the original number.
    private fun borrowSocket(): Int = locked {
        check(fd >= 0 && !closed) { "Not connected" }
        dup(fd).also { check(it >= 0) { "Not connected" } }
    }

    override suspend fun open(): Result<Unit> = try {
        withContext(Dispatchers.IO) {
            runCatching {
                ioLock.withLock {
                    if (_open.value) return@withLock
                    locked { check(!closed) { "Not connected" } }
                    val socket = connectTcp(host, port, CONNECT_TIMEOUT_MS)
                    locked {
                        if (closed) {
                            closeFd(socket)
                            error("Not connected")
                        }
                        fd = socket
                        _open.value = true
                    }
                    scope.launch { readLoop() }
                    Unit
                }
            }
        }
    } catch (e: CancellationException) {
        close()
        throw e
    }

    private suspend fun readLoop() {
        val socket = locked { if (closed) return else dup(fd) }
        try {
            if (socket < 0) return
            val buf = ByteArray(4096)
            while (_open.value) {
                val n = buf.usePinned { recv(socket, it.addressOf(0), buf.size.convert(), 0) }
                if (n <= 0) break
                _incoming.emit(buf.copyOf(n.toInt()))
            }
        } finally {
            if (socket >= 0) closeFd(socket)
            close()
        }
    }

    override suspend fun write(data: ByteArray): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            ioLock.withLock {
                val socket = borrowSocket()
                try {
                    var off = 0
                    while (off < data.size) {
                        val n = data.usePinned { send(socket, it.addressOf(off), (data.size - off).convert(), 0) }
                        if (n <= 0) {
                            close()
                            error("The Wi-Fi connection was lost")
                        }
                        off += n.toInt()
                    }
                } finally {
                    closeFd(socket)
                }
            }
        }
    }

    override fun close() {
        locked {
            if (closed) return
            closed = true
            _open.value = false
            if (fd >= 0) {
                shutdown(fd, SHUT_RDWR)
                closeFd(fd)
                fd = -1
            }
        }
        scope.cancel()
    }

    companion object {
        const val CONNECT_TIMEOUT_MS = 8_000

        /** "192.168.1.50", "meshtastic.local" or "host:port", with [defaultPort] when none is given. */
        fun parse(address: String, defaultPort: Int): Pair<String, Int> {
            val a = address.trim().removePrefix("tcp://").trimEnd('/')
            val colon = a.lastIndexOf(':')
            return if (colon > 0 && a.indexOf(':') == colon) a.substring(0, colon) to (a.substring(colon + 1).toIntOrNull() ?: defaultPort)
            else a to defaultPort
        }

        /** Connects with a timeout, trying each address the name resolves to. Returns the socket. */
        private fun connectTcp(host: String, port: Int, timeoutMs: Int): Int = memScoped {
            val hints = alloc<addrinfo>().apply { ai_family = AF_UNSPEC; ai_socktype = SOCK_STREAM }
            val res = allocPointerTo<addrinfo>()
            if (getaddrinfo(host, port.toString(), hints.ptr, res.ptr) != 0) error("Couldn't find $host on this network")
            try {
                var ai = res.value
                while (ai != null) {
                    val a = ai.pointed
                    val s = socket(a.ai_family, a.ai_socktype, a.ai_protocol)
                    if (s >= 0) {
                        // A lost connection must be an error, not a signal that ends the app.
                        val one = alloc<IntVar>().apply { value = 1 }
                        setsockopt(s, SOL_SOCKET, SO_NOSIGPIPE, one.ptr, sizeOf<IntVar>().convert())
                        val flags = fcntl(s, F_GETFL, 0)
                        fcntl(s, F_SETFL, flags or O_NONBLOCK)
                        val rc = connect(s, a.ai_addr, a.ai_addrlen)
                        var ok = rc == 0
                        if (!ok && errno == EINPROGRESS) {
                            val p = alloc<pollfd>().apply { this.fd = s; events = POLLOUT.toShort() }
                            if (poll(p.ptr, 1u, timeoutMs) == 1) {
                                val err = alloc<IntVar>()
                                val len = alloc<socklen_tVar>().apply { value = sizeOf<IntVar>().convert() }
                                ok = getsockopt(s, SOL_SOCKET, SO_ERROR, err.ptr, len.ptr) == 0 && err.value == 0
                            }
                        }
                        if (ok) { fcntl(s, F_SETFL, flags); return@memScoped s }
                        closeFd(s)
                    }
                    ai = a.ai_next
                }
            } finally { freeaddrinfo(res.value) }
            error("Couldn't connect to $host:$port. Is the radio's Wi-Fi on, and is this iPhone on the same network?")
        }
    }
}
