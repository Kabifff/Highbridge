// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.web

import androidx.compose.ui.window.ComposeUIViewController
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.highbridge.web.compat.RadioThread
import org.highbridge.web.ui.App
import platform.UIKit.UIViewController

/** The app's state, made once: SwiftUI may ask for the screen more than once. */
private object IosApp {
    private val errors = CoroutineExceptionHandler { _, e -> Reports.capture(e) }
    val store = Store(CoroutineScope(SupervisorJob() + Dispatchers.Main + errors))
    val hub: WebHub by lazy {
        Reports.install(store)
        // The hub's own work (collecting from radios) runs on the radio thread, beside the radio code.
        WebHub(store, CoroutineScope(SupervisorJob() + RadioThread.dispatcher + errors))
    }
}

/** Highbridge's screen, for the iPhone app's SwiftUI wrapper (ios/iosApp/HighbridgeApp.swift). */
fun MainViewController(): UIViewController = ComposeUIViewController { App(IosApp.hub) }
