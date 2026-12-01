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
import org.highbridge.app.ui.I18n
import org.highbridge.app.ui.toast
import org.highbridge.app.ui.tr
import org.highbridge.core.protocol.ConnectionState
import org.highbridge.protocol.meshcore.MeshCoreRadio
import org.highbridge.protocol.meshtastic.MeshtasticRadio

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
                    diagnostics = { androidDiagnostics(app) },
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

/** App, device and radio facts for a bug report. Nothing personal: no names, keys, messages or positions. */
private fun androidDiagnostics(app: HighbridgeApp): String = buildString {
    appendLine("Highbridge ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}, ${BuildConfig.FLAVOR}${if (BuildConfig.DEBUG) ", debug" else ""})")
    appendLine("Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT}, ${Build.MANUFACTURER} ${Build.MODEL}")
    appendLine("Language: ${I18n.lang()}")
    val radios = app.radios.radios.value
    if (radios.isEmpty()) appendLine("No radio connected")
    radios.forEach { (p, r) ->
        val state = when (val s = r.connectionState.value) { is ConnectionState.Connected -> "connected"; is ConnectionState.Error -> "error: ${s.message.take(80)}"; else -> s.javaClass.simpleName }
        append("$p: ${r.deviceInfo.value ?: "unknown device"}, $state")
        if (app.radios.tcpHosts.containsKey(p)) append(", Wi-Fi")
        when (r) {
            is MeshtasticRadio -> r.settings.value.let { s ->
                append(", role ${s.device?.role?.name ?: "?"}, region ${s.lora?.region?.name ?: "?"}, " + if (s.lora?.use_preset == false) "custom radio settings" else "preset ${s.lora?.modem_preset?.name ?: "?"}")
            }
            is MeshCoreRadio -> r.settings.value.device?.let { d -> append(", firmware code ${d.firmwareCode}") }
        }
        appendLine()
    }
}
