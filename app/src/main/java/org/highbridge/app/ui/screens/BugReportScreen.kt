// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui.screens

import android.content.Intent
import androidx.core.net.toUri
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.highbridge.app.BuildConfig
import org.highbridge.app.HighbridgeApp
import org.highbridge.app.LocalNav
import org.highbridge.app.ui.BugReport
import org.highbridge.app.ui.BugReportPanel
import org.highbridge.app.ui.HbCard
import org.highbridge.app.ui.HbHeader
import org.highbridge.app.ui.toast
import org.highbridge.app.ui.tr

/** Report a bug: sends it to the developer through stpaulmesh.com, or opens it in the person's email app. */
@Composable
fun BugReportScreen() {
    val app = HighbridgeApp.instance
    val nav = LocalNav.current
    val ctx = LocalContext.current
    Column(Modifier.verticalScroll(rememberScrollState())) {
        HbHeader(tr("Report a bug"), tr("Goes straight to the developer"), onBack = { nav.popBackStack() })
        HbCard(Modifier.padding(16.dp, 4.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                BugReportPanel(
                    version = BuildConfig.VERSION_NAME,
                    platform = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}",
                    diagnostics = { org.highbridge.app.AndroidReports.diagnostics(app) },
                    radioLog = { app.radios.log.replayCache.map { (p, l) -> "[${p.shortTag}] $l" } },
                    openMail = { subject, body ->
                        val i = Intent(Intent.ACTION_SENDTO, "mailto:".toUri()).putExtra(Intent.EXTRA_EMAIL, arrayOf(BugReport.TO))
                            .putExtra(Intent.EXTRA_SUBJECT, subject).putExtra(Intent.EXTRA_TEXT, body)
                        runCatching { ctx.startActivity(Intent.createChooser(i, tr("Send with")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
                    },
                    notify = { t, ok -> ctx.toast(t, long = !ok) },
                )
            }
        }
    }
}
