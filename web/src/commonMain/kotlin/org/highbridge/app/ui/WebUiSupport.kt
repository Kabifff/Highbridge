// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui

import androidx.compose.runtime.Composable
import org.highbridge.protocol.meshcore.NodeHistory
import org.highbridge.web.compat.Clock
import org.highbridge.web.compat.LocalZone
import org.highbridge.web.compat.PosixTz

// What the screens shared with the Android and desktop apps (see sharedUi in web/build.gradle.kts) need from the
// rest of those apps, for the web and iPhone versions.

/** The web and iPhone versions are in English for now, so every text shows as written. */
fun tr(english: String): String = english

/** This device's time zone as a POSIX rule for the radio's clock, like "CST6CDT,M3.2.0,M11.1.0". */
internal fun posixTz(): String = PosixTz.build(Clock.nowMs(), LocalZone::offsetSeconds, LocalZone::abbreviation)

/** Repeater history isn't kept here yet (MeshCoreRadio.history stays null), so its charts never show. */
@Composable
internal fun NodeHistoryCharts(history: NodeHistory, nodeId: String, refresh: Int, notify: (String, Boolean) -> Unit) {}
