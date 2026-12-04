// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.radio

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.highbridge.core.protocol.MeshPacket
import org.highbridge.core.protocol.MeshRadio
import org.highbridge.app.ui.CrashReports
import org.highbridge.core.protocol.RadioEvent

/**
 * Connects a radio with its message and event listeners already running. A MeshCore radio hands over the messages
 * it kept while nobody was connected during connect() itself, and its flows don't replay, so a listener started
 * afterwards would never see them.
 */
object RadioAttach {
    class Attached(val result: Result<Unit>, val jobs: List<Job>)

    /** If the connection fails, the listeners started here are stopped again, so a retry never leaves two behind. */
    suspend fun connect(radio: MeshRadio, scope: CoroutineScope, onPacket: suspend (MeshPacket) -> Unit, onEvent: suspend (RadioEvent) -> Unit): Attached {
        val jobs = listOf(
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                radio.incomingPackets.collect { runCatching { onPacket(it) }.onFailure { CrashReports.problem("Handling a received message", it) } }
            },
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                radio.events.collect { runCatching { onEvent(it) }.onFailure { CrashReports.problem("Handling a radio event", it) } }
            },
        )
        var ok = false
        try {
            val r = radio.connect("")
            ok = r.isSuccess
            return Attached(r, jobs)
        } finally {
            if (!ok) jobs.forEach { it.cancel() }
        }
    }
}
