// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.core.protocol.link

import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.Closeable

/** A two-way byte stream: a serial port, a TCP connection or a Bluetooth UART (Nordic UART Service). */
interface StreamLink : Closeable {
    val name: String
    val incoming: SharedFlow<ByteArray>
    val isOpen: StateFlow<Boolean>
    suspend fun open(): Result<Unit>
    suspend fun write(data: ByteArray): Result<Unit>
}
