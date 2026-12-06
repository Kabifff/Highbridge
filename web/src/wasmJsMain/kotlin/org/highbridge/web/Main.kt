// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.web

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.ComposeViewport
import kotlinx.browser.document
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.plus
import org.highbridge.web.ui.App

private fun hideLoader(): Unit = js("{ const l = document.getElementById('loading'); if (l) l.remove(); }")

@OptIn(ExperimentalComposeUiApi::class)
fun main() {
    val scope = MainScope() + CoroutineExceptionHandler { _, e -> Reports.capture(e) }
    val store = Store(scope)
    Reports.install(store)
    val hub = WebHub(store, scope)
    ComposeViewport(document.getElementById("app") ?: document.body!!) { App(hub) }
    hideLoader()
}
