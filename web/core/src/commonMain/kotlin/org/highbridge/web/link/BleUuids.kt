// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.web.link

/** The Bluetooth services and characteristics of Meshtastic and MeshCore radios, for the browser and the iPhone. */
object BleUuids {
    const val MT_SERVICE = "6ba1b218-15a8-461f-9fa8-5dcae273eafd"
    const val MT_TO_RADIO = "f75c76d2-129e-4dad-a1dd-7866124401e7"
    const val MT_FROM_RADIO = "2c55e69e-4993-11ed-b878-0242ac120002"
    const val MT_FROM_NUM = "ed9da18c-a800-4f66-a670-aa7547e34453"
    /** Nordic UART Service: MeshCore (and WhisperOS) companions. */
    const val NUS_SERVICE = "6e400001-b5a3-f393-e0a9-e50e24dcca9e"
    const val NUS_RX = "6e400002-b5a3-f393-e0a9-e50e24dcca9e" // browser -> radio
    const val NUS_TX = "6e400003-b5a3-f393-e0a9-e50e24dcca9e" // radio -> browser
}
