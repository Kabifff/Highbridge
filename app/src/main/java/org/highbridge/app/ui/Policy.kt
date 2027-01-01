// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import org.highbridge.app.BuildConfig
import org.highbridge.app.HighbridgeApp
import org.highbridge.app.LocalNav
import org.highbridge.app.data.Prefs

/**
 * The Terms of Use and Community Guidelines. Accepting them is needed once before this phone first sends anything people
 * write (messages, photos, voice, reactions, replies from the watch) or turns on the bridge, and again when [VERSION]
 * changes. Receiving, reading, maps, tools, settings, check-ins and SOS never need it.
 */
object Terms {
    /** Raise this when the terms change in a way people must agree to again. */
    const val VERSION = 1
    const val PRIVACY_URL = "https://stpaulmesh.com/highbridge-privacy"
    /** Where abuse reports go: opened in the person's own email app, so they see exactly what is sent. */
    const val REPORT_TO = BugReport.TO

    fun accepted(prefs: Prefs): Boolean = prefs.termsAccepted.value >= VERSION

    /** The short form shown before accepting; the full text is in docs/google-play/TERMS_OF_USE.md and COMMUNITY_GUIDELINES.md. */
    val POINTS = listOf(
        "Radio messages are not private by default. Public channels can be read by anyone in range, and bridges, MQTT gateways and APRS can carry them further, including onto the internet.",
        "You are responsible for what you send and for operating your radio lawfully, including power, frequency, duty cycle and any licence your band requires (amateur radio and APRS need a licence).",
        "Don't harass, threaten, impersonate, spam or jam people, and don't share someone's personal information or location without their consent.",
        "No sexual content involving minors, ever. No sexual exploitation, hate speech, incitement to violence or illegal content.",
        "Don't send false SOS or emergency messages. Highbridge can't guarantee delivery and is not a replacement for emergency services: call your local emergency number when you can.",
        "You can block, hide and report people and messages. Nobody can delete a message from other people's radios, so think before you send.",
    )
}

/** Shows the terms and asks for agreement. Declining keeps everything that doesn't send what you write. */
@Composable
fun TermsDialog(onAccept: () -> Unit, onDecline: () -> Unit) {
    val ctx = LocalContext.current
    HbAlertDialog(onDismissRequest = onDecline,
        title = { Text(tr("Terms of Use and Community Guidelines")) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("Before you send messages, photos or voice for the first time, please agree to these rules."), fontSize = 14.sp)
                Terms.POINTS.forEach { Text("• " + tr(it), fontSize = 13.sp) }
                Text(tr("If you decline, you can still receive and read messages, use maps and tools, send check-ins and SOS, and change settings."),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { openUrl(ctx, Terms.PRIVACY_URL) }) { Text(tr("Privacy policy")) }
            }
        },
        confirmButton = { Button(onClick = onAccept) { Text(tr("I agree")) } },
        dismissButton = { TextButton(onClick = onDecline) { Text(tr("Not now")) } })
}

/**
 * Wraps an action that sends something people wrote: runs it straight away once the terms are accepted, otherwise
 * asks first and runs it only after "I agree". Use as `val gate = rememberTermsGate(); gate { send() }`.
 */
@Composable
fun rememberTermsGate(): ((() -> Unit) -> Unit) {
    val app = HighbridgeApp.instance
    val ctx = LocalContext.current
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    pending?.let { action ->
        TermsDialog(onAccept = { app.prefs.setTermsAccepted(Terms.VERSION); pending = null; action() },
            onDecline = { pending = null; ctx.toast(tr("Nothing was sent. You can agree to the terms any time under Settings › Privacy and data."), long = true) })
    }
    return remember { { action -> if (Terms.accepted(app.prefs)) action() else pending = action } }
}

fun openUrl(ctx: Context, url: String) { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } }

// ---------------------------------------------------------------- reporting

/** Report categories, in the order shown. */
enum class ReportReason(val label: String) {
    HARASSMENT("Harassment or threats"), CHILD_SAFETY("Child sexual abuse or exploitation"), SEXUAL("Sexual or explicit content"),
    HATE("Hate speech or incitement to violence"), ILLEGAL("Illegal content"), IMPERSONATION("Impersonation"), SPAM("Spam or flooding"),
    INTERFERENCE("Jamming or malicious interference"), PERSONAL_INFO("Sharing personal information without consent"),
    FALSE_EMERGENCY("False SOS or emergency abuse"), OTHER("Something else"),
}

/**
 * What an abuse report contains, built only from what the person chose. Never the conversation, keys, positions or media:
 * at most the one selected message's text, and only if they tick the box.
 */
object AbuseReport {
    data class Input(val reason: ReportReason, val protocol: String, val senderId: String, val senderName: String,
                     val messageText: String?, val includeMessage: Boolean, val explanation: String, val contact: String,
                     val messageTimeMs: Long? = null)

    const val MAX_MESSAGE = 300
    const val MAX_EXPLANATION = 1500

    fun subject(i: Input) = "Highbridge abuse report: ${i.reason.label}"

    fun body(i: Input, version: String = BuildConfig.VERSION_NAME): String = buildString {
        appendLine("Highbridge abuse report")
        appendLine("Category: ${i.reason.label}")
        appendLine("Network: ${i.protocol}")
        appendLine("Sender ID: ${i.senderId.ifBlank { "(unknown)" }}")
        appendLine("Sender name as shown: ${i.senderName.ifBlank { "(none)" }}")
        if (i.messageTimeMs != null) appendLine("Message time: ${java.time.Instant.ofEpochMilli(i.messageTimeMs)}")
        if (i.includeMessage && !i.messageText.isNullOrBlank()) appendLine("Message: \"${i.messageText.take(MAX_MESSAGE)}\"")
        if (i.explanation.isNotBlank()) { appendLine(); appendLine("What happened:"); appendLine(i.explanation.take(MAX_EXPLANATION)) }
        if (i.contact.isNotBlank()) { appendLine(); appendLine("Contact me at: ${i.contact.trim()}") }
        appendLine(); appendLine("App: Highbridge $version (Android)")
        appendLine("Note: radio names and IDs can be changed or copied by anyone; this identifies a radio, not a person.")
    }

    fun emailIntent(i: Input): Intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")).apply {
        putExtra(Intent.EXTRA_EMAIL, arrayOf(Terms.REPORT_TO))
        putExtra(Intent.EXTRA_SUBJECT, subject(i))
        putExtra(Intent.EXTRA_TEXT, body(i))
    }
}

/**
 * Report a person or one of their messages. Shows exactly what will be sent and to whom, then opens the person's own
 * email app with it (nothing is uploaded by Highbridge itself). Optionally blocks the sender at the same time.
 */
@Composable
fun ReportDialog(protocol: String, senderId: String, senderName: String, messageText: String? = null, messageTimeMs: Long? = null,
                 onBlock: (() -> Unit)? = null, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var reason by rememberSaveable { mutableStateOf(ReportReason.HARASSMENT) }
    var includeMessage by rememberSaveable { mutableStateOf(messageText != null) }
    var explanation by rememberSaveable { mutableStateOf("") }
    var contact by rememberSaveable { mutableStateOf("") }
    var alsoBlock by rememberSaveable { mutableStateOf(onBlock != null) }
    var preview by rememberSaveable { mutableStateOf(false) }
    val input = AbuseReport.Input(reason, protocol, senderId, senderName, messageText, includeMessage, explanation, contact, messageTimeMs)
    HbAlertDialog(onDismissRequest = onDismiss,
        title = { Text(tr(if (messageText != null) "Report message" else "Report user")) },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!preview) {
                    Text(tr("What's wrong?"), fontWeight = FontWeight.Bold)
                    ReportReason.entries.forEach { r ->
                        Row(Modifier.fillMaxWidth().selectable(reason == r, role = Role.RadioButton) { reason = r }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(reason == r, null); Text(tr(r.label), fontSize = 14.sp)
                        }
                    }
                    if (reason == ReportReason.CHILD_SAFETY) Text(tr("If a child is in danger, call your local emergency number now. In the US you can also report to the NCMEC CyberTipline (report.cybertip.org). Don't save, forward or attach the images."),
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                    if (messageText != null) Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(includeMessage, { includeMessage = it }); Text(tr("Include the text of this one message"), fontSize = 13.sp)
                    }
                    OutlinedTextField(explanation, { explanation = it.take(AbuseReport.MAX_EXPLANATION) }, Modifier.fillMaxWidth(), label = { Text(tr("What happened (optional)")) }, maxLines = 5)
                    OutlinedTextField(contact, { contact = it.take(120) }, Modifier.fillMaxWidth(), label = { Text(tr("Your email, if you want a reply (optional)")) }, singleLine = true)
                    if (onBlock != null) Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(alsoBlock, { alsoBlock = it }); Text(tr("Also block this sender on this phone"), fontSize = 13.sp)
                    }
                    Text(tr("Radio names and IDs can be changed or copied, so a report identifies a radio, not a person. Highbridge can block a sender on your phone, but nobody can remove messages from other people's radios."),
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Text(tr("This exact text goes to %s from your own email app. Nothing else is attached: no conversation, location, keys, photos or voice.").format(Terms.REPORT_TO), fontSize = 13.sp)
                    SelectionContainer { Text(AbuseReport.subject(input) + "\n\n" + AbuseReport.body(input), fontFamily = FontFamily.Monospace, fontSize = 11.sp) }
                }
            }
        },
        confirmButton = {
            if (!preview) Button(onClick = { preview = true }) { Text(tr("Review report")) }
            else Button(onClick = {
                if (alsoBlock) onBlock?.invoke()
                runCatching { ctx.startActivity(AbuseReport.emailIntent(input)) }.onFailure { ctx.toast(tr("No email app found. Write to %s with the text shown.").format(Terms.REPORT_TO), long = true) }
                onDismiss()
            }) { Text(tr("Open in email app")) }
        },
        dismissButton = { TextButton(onClick = { if (preview) preview = false else onDismiss() }) { Text(tr(if (preview) "Back" else "Cancel")) } })
}

// ---------------------------------------------------------------- permissions

/** Runtime permissions, asked only when a feature needs them, and never asked twice after a refusal. */
object Perms {
    fun has(ctx: Context, p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED
    fun hasAnyLocation(ctx: Context) = has(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) || has(ctx, Manifest.permission.ACCESS_FINE_LOCATION)
    fun hasPrecise(ctx: Context) = has(ctx, Manifest.permission.ACCESS_FINE_LOCATION)
    /** Android asks for precise and approximate together; the person can still pick approximate. */
    fun location(precise: Boolean) = if (precise) arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        else arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION)
    /** Finding and connecting Bluetooth radios: Nearby devices on Android 12+, location below (Android needs it for scans there). */
    fun bluetooth(): Array<String> = if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    fun hasBluetooth(ctx: Context) = bluetooth().all { has(ctx, it) } || (Build.VERSION.SDK_INT < 31 && hasAnyLocation(ctx))
    fun openAppSettings(ctx: Context) = runCatching {
        ctx.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/**
 * A permission request with the explanation first. Returns a function that, when called, shows [why] and then Android's
 * prompt; [onResult] gets whether everything needed was granted. After a refusal it explains and offers Android's
 * settings instead of asking again.
 */
@Composable
fun rememberPermissionAsk(key: String, perms: Array<String>, why: String, granted: (Context) -> Boolean = { c -> perms.all { Perms.has(c, it) } },
                          onResult: (Boolean) -> Unit): () -> Unit {
    val app = HighbridgeApp.instance
    val ctx = LocalContext.current
    var explain by remember { mutableStateOf(false) }
    val refused by app.prefs.permsRefused.collectAsState()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val ok = granted(ctx)
        app.prefs.setPermRefused(key, !ok)
        onResult(ok)
    }
    if (explain) HbAlertDialog(onDismissRequest = { explain = false },
        title = { Text(tr("Permission needed")) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(why, fontSize = 14.sp)
            if (key in refused) Text(tr("You said no before. To change that, allow it in Android's settings for Highbridge."), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } },
        confirmButton = { Button(onClick = { explain = false; if (key in refused) Perms.openAppSettings(ctx) else launcher.launch(perms) }) {
            Text(tr(if (key in refused) "Open settings" else "Continue")) } },
        dismissButton = { TextButton(onClick = { explain = false; onResult(false) }) { Text(tr("Not now")) } })
    return { if (granted(ctx)) onResult(true) else explain = true }
}

/** What keeps Highbridge from knowing where you are: a short line to show and what tapping it does, or null when location is on. */
class LocationFix(val text: String, val fix: () -> Unit)

/** Checked again each time the screen comes back, since location can be switched on or off outside Highbridge. */
@Composable
fun rememberLocationFix(): LocationFix? {
    val app = HighbridgeApp.instance
    val ctx = LocalContext.current
    val use by app.prefs.useLocation.collectAsState()
    var resumes by remember { mutableStateOf(0) }
    val lifecycle = androidx.compose.ui.platform.LocalLifecycleOwner.current.lifecycle
    androidx.compose.runtime.DisposableEffect(lifecycle) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) resumes++ }
        lifecycle.addObserver(obs); onDispose { lifecycle.removeObserver(obs) }
    }
    val ask = rememberPermissionAsk("location", Perms.location(precise = false),
        tr("Highbridge uses your approximate location for your grid square, the map and distances. Precise location is asked for separately, only by features that need it, like wardriving and track recording.")) { ok ->
        app.prefs.setUseLocation(ok); if (ok) app.location.start()
    }
    val allowed = remember(resumes, use) { Perms.hasAnyLocation(ctx) }
    val phoneOn = remember(resumes, use) {
        ctx.getSystemService(android.location.LocationManager::class.java)?.let { androidx.core.location.LocationManagerCompat.isLocationEnabled(it) } != false
    }
    return when {
        use != true || !allowed -> LocationFix(tr("Tap to turn on location for your grid square"), ask)
        !phoneOn -> LocationFix(tr("Tap to turn on your phone's location"), { runCatching { ctx.startActivity(Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS)) } })
        else -> null
    }
}

// ---------------------------------------------------------------- safety notes

const val RADIO_LAW_NOTE = "You are responsible for using your radio lawfully. Region presets and duty-cycle limits help but can't guarantee compliance everywhere. Amateur radio, including APRS, needs a licence."

// ---------------------------------------------------------------- privacy and data

/** Settings › Privacy and data: where information goes, and the switches for everything that can leave the phone. */
@Composable
fun PrivacyScreen() {
    val app = HighbridgeApp.instance
    val p = app.prefs
    val ctx = LocalContext.current
    val nav = LocalNav.current
    val useLoc by p.useLocation.collectAsState()
    val share by p.shareLocation.collectAsState()
    val coverage by p.wardriveUpload.collectAsState()
    val coverageV by p.wardriveConsentVersion.collectAsState()
    val previews by p.linkPreviews.collectAsState()
    val terms by p.termsAccepted.collectAsState()
    val reportPolicy by org.highbridge.app.AndroidReports.policy.collectAsState()
    val pending by CrashReports.pending.collectAsState()
    val fwd by p.wdFwdConfirmed.collectAsState()
    val aprsIsOn by p.aprsIs.collectAsState()
    val aprsCall by p.aprsCall.collectAsState()
    val aprsIs = aprsIsOn && aprsCall.isNotBlank()
    var wipeAsk by remember { mutableStateOf(false) }
    var showTerms by remember { mutableStateOf(false) }
    val askLocation = rememberPermissionAsk("location", Perms.location(precise = false),
        tr("Highbridge uses your approximate location for your grid square, the map and distances. Precise location is asked for separately, only by features that need it, like wardriving and track recording.")) { ok ->
        p.setUseLocation(ok); if (ok) app.location.start()
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        HbHeader(tr("Privacy and data"), tr("What stays here, what leaves, and your choices"), onBack = { nav.popBackStack() })
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            HbFoldCard(tr("Where your information goes"), tr("Six places, explained"), key = "privacy:where", startOpen = true) {
                listOf(
                    "Only on this phone" to "Messages, contacts, nodes, channel keys, tracks, coverage logs, settings and saved reports. Kept in Highbridge's private storage until you delete them; Android cloud backup is off.",
                    "Over the radio" to "What you send, your name and node ID, and your position when you share it, go out on the air. Anyone in range on the same channel can receive it; public channels are readable by all.",
                    "To your radio and watch" to "Highbridge sends messages, settings and (if you allow it) your position to the radio you connect by Bluetooth, USB or Wi-Fi, and chats to your own paired Wear OS watch.",
                    "To St. Paul Mesh" to "Only when you choose: coverage samples if you turn on coverage sharing, bug reports you send (with an email address only if you type one), and crash reports you agree to send. Sent over HTTPS to stpaulmesh.com.",
                    "To other internet services" to "Only for features you use: map tiles (OpenStreetMap, OpenTopoMap, USGS), elevation (Open-Meteo, AWS Terrain Tiles), landmarks (Overpass), call sign lookups, APRS-IS, link previews and radio firmware downloads. Each sees your internet address.",
                    "To places you choose" to "Webhooks, IFTTT, your own coverage endpoint and MQTT servers you set up receive exactly what those settings describe. A mesh analyzer you set up sees which repeaters you look up or watch and the ids of messages you test.",
                ).forEach { (h, b) -> Text(tr(h), fontWeight = FontWeight.Bold); Text(tr(b), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Text(tr("Highbridge has no accounts, ads, analytics or tracking."), fontSize = 13.sp)
                TextButton(onClick = { openUrl(ctx, Terms.PRIVACY_URL) }) { Text(tr("Read the full privacy policy")) }
            }

            SectionLabel(tr("Your choices"), inset = false)
            ToggleRow(tr("Use this phone's location"), tr("Grid square, map, distances and sharing. Off = Highbridge doesn't start the GPS."), useLoc == true) { on ->
                if (on) askLocation() else { p.setUseLocation(false); app.location.stop() }
            }
            ToggleRow(tr("Share my position with the mesh"), tr("Broadcasts your position, rounded as set under Settings › Location, to everyone on the channel."), share) { p.setShareLocation(it) }
            ToggleRow(tr("Share wardriving coverage with stpaulmesh.com"),
                tr("Coverage samples (position rounded to about 10 m, time and signal) for the public map. Asked the first time you wardrive."),
                coverage && coverageV >= org.highbridge.app.radio.Wardriver.CONSENT_VERSION) { on ->
                p.setWardriveUpload(on)
                if (on && coverageV < org.highbridge.app.radio.Wardriver.CONSENT_VERSION) nav.navigate("wardrive")
            }
            if (fwd.isNotBlank()) Text(tr("Coverage also goes to your own endpoint: %s (change it on the wardriving screen).").format(Uri.parse(fwd).host ?: fwd), fontSize = 12.sp)
            ToggleRow(tr("Link previews and pictures"), tr("Fetches titles and pictures for links in messages. The linked site sees your internet address."), previews) { p.setLinkPreviews(it) }
            if (aprsIs) Text(tr("APRS-IS is on: your call sign, position beacons and APRS messages go to the APRS internet servers and are public."), fontSize = 12.sp)
            HbNavCard(tr("Webhooks and IFTTT"), tr("Rules that call a web address send what the rule describes. Private message text is hidden unless the rule watches only that chat.")) { nav.navigate("automations") }

            HbFoldCard(tr("Crash and problem reports"), tr(when (reportPolicy) {
                CrashReports.Policy.ASK -> "Ask me first"; CrashReports.Policy.AUTO -> "Send automatically"; else -> "Don't make reports" }), key = "privacy:reports") {
                CrashReportSetting(reportPolicy) { org.highbridge.app.AndroidReports.setPolicy(app, it) }
                Text(tr("Reports saved and not sent: %d").format(pending.size), fontSize = 13.sp)
                if (pending.isNotEmpty()) OutlinedButton(onClick = { CrashReports.discardPending(); ctx.toast(tr("Saved reports deleted")) }) { Text(tr("Delete saved reports")) }
                Text(tr("Watch crashes are handed to this phone first and then follow the choice above. Nothing goes to St. Paul Mesh unless you send it or chose Send automatically."),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            HbFoldCard(tr("Terms of Use and Community Guidelines"), tr(if (terms >= Terms.VERSION) "Accepted" else "Not accepted"), key = "privacy:terms") {
                Terms.POINTS.forEach { Text("• " + tr(it), fontSize = 13.sp) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (terms >= Terms.VERSION) OutlinedButton(onClick = { p.setTermsAccepted(0) }) { Text(tr("Withdraw agreement")) }
                    else Button(onClick = { showTerms = true }) { Text(tr("Review and agree")) }
                }
                Text(tr("Without agreement you can still receive messages, use maps and tools, check in and send SOS."), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            HbFoldCard(tr("Your data on this phone"), tr("Back up, block, or erase"), key = "privacy:data") {
                Text(tr("Back up messages, nodes, keys and settings with a password under Settings › Encrypted backup. Delete one message from its menu, a wardriving session from its list, a track from Tracks."), fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { nav.navigate("settings") }) { Text(tr("Settings")) }
                    OutlinedButton(onClick = { Perms.openAppSettings(ctx) }) { Text(tr("Android permissions")) }
                }
                Text(tr("Erase everything removes all messages, nodes, keys, tracks, coverage logs, reports and settings from this phone and closes the app. It can't remove what others already received, or coverage already on the public map."), fontSize = 12.sp)
                Button(onClick = { wipeAsk = true }, colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text(tr("Erase everything on this phone")) }
            }
        }
    }
    if (showTerms) TermsDialog(onAccept = { p.setTermsAccepted(Terms.VERSION); showTerms = false }, onDecline = { showTerms = false })
    if (wipeAsk) HbAlertDialog(onDismissRequest = { wipeAsk = false }, title = { Text(tr("Erase everything?")) },
        text = { Text(tr("This can't be undone. Make an encrypted backup first if you want to keep anything.")) },
        confirmButton = { TextButton(onClick = { wipeAsk = false; app.wipeEverything() }) { Text(tr("Erase"), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { wipeAsk = false }) { Text(tr("Cancel")) } })
}

@Composable
private fun ToggleRow(title: String, summary: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(title); Text(summary, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Switch(on, onChange)
    }
}
