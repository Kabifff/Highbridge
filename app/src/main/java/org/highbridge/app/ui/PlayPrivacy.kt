// SPDX-License-Identifier: GPL-3.0-or-later
package org.highbridge.app.ui

import android.Manifest.permission.*
import android.content.Context
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.highbridge.app.HighbridgeApp

fun localized(en: String, es: String, nb: String) = when (I18n.lang()) {
    "es" -> es
    "nb", "no" -> nb
    else -> en
}

fun Context.granted(permission: String) = checkSelfPermission(permission) == PERMISSION_GRANTED

@Composable
fun OnVisibilityChange(onVisible: () -> Unit = {}, onHidden: () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val show by rememberUpdatedState(onVisible)
    val hide by rememberUpdatedState(onHidden)
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> show()
                Lifecycle.Event.ON_PAUSE -> hide()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); hide() }
    }
}

@Composable
fun LocationAccess(route: String?) {
    val app = HighbridgeApp.instance
    val tracking by app.radios.trackRecording.collectAsState()
    val sharing by app.prefs.shareLocation.collectAsState()
    val needsFix = tracking || sharing || route?.substringBefore('/') in setOf(
        "map", "compass", "geofences", "tracks", "rangetest", "checkin", "ar",
        "aprs", "predict", "los", "atak", "node", "settings", "tools", "weather")
    var resumed by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    OnVisibilityChange({ resumed = true; refresh++ }, { resumed = false; app.location.stop() })
    val ask = rememberLauncherForActivityResult(RequestMultiplePermissions()) { refresh++ }
    val allowed = app.granted(ACCESS_COARSE_LOCATION) || app.granted(ACCESS_FINE_LOCATION)
    LaunchedEffect(needsFix, resumed, refresh, allowed) {
        if (needsFix && resumed && allowed) app.location.start() else app.location.stop()
    }
    if (needsFix && (!allowed || (!app.granted(ACCESS_FINE_LOCATION) && route in listOf("tracks", "settings")))) {
        TextButton(onClick = {
            ask.launch(if (allowed) arrayOf(ACCESS_COARSE_LOCATION, ACCESS_FINE_LOCATION)
                else arrayOf(ACCESS_COARSE_LOCATION))
        }) {
            Text(if (allowed) localized("Use precise GPS for tracks and tools", "Usar GPS preciso para rutas y herramientas", "Bruk nøyaktig GPS for spor og verktøy")
                else localized("Use approximate location for maps and tools", "Usar ubicación aproximada para mapas y herramientas", "Bruk omtrentlig posisjon for kart og verktøy"))
        }
    }
}

@Composable
fun NotificationAccess() {
    if (Build.VERSION.SDK_INT < 33) return
    val ctx = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    val request = rememberLauncherForActivityResult(RequestPermission()) { refresh++ }
    key(refresh) {
        if (!ctx.granted(POST_NOTIFICATIONS)) TextButton(onClick = { request.launch(POST_NOTIFICATIONS) }) {
            Text(localized("Enable message and radio notifications", "Activar notificaciones de mensajes y radio", "Slå på varsler for meldinger og radio"))
        }
    }
}

fun rulesRequired() = localized("Accept the community rules on your phone before sending.",
    "Acepta las normas en el teléfono antes de enviar.", "Godta reglene på telefonen før du sender.")

@Composable
fun PrivacyControls(onlyIfNeeded: Boolean = false) {
    val ctx = LocalContext.current
    val prefs = HighbridgeApp.instance.prefs
    val accepted by prefs.rulesAccepted.collectAsState()
    var visible by remember { mutableStateOf(false) }
    if (onlyIfNeeded && accepted) return
    val title = localized("Privacy & community rules", "Privacidad y normas", "Personvern og regler")
    TextButton(onClick = { visible = true }) {
        Text(if (onlyIfNeeded) localized("Read only • Review rules to send", "Solo lectura • Revisa las normas para enviar", "Kun lesing • Se reglene for å sende") else title)
    }
    if (!visible) return
    AlertDialog(onDismissRequest = { visible = false }, title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(localized(
                    "Use radio lawfully. No harassment, threats, hate, exploitation, sexual abuse of children, illegal content, impersonation, spam, interference, sharing personal information without permission or false distress calls.",
                    "Usa la radio legalmente. Se prohíben acoso, amenazas, odio, explotación, abuso sexual infantil, contenido ilegal, suplantación, spam, interferencias, difundir datos privados sin permiso y falsas alarmas.",
                    "Bruk radio lovlig. Trakassering, trusler, hat, utnyttelse, seksuelle overgrep mot barn, ulovlig innhold, falsk identitet, spam, forstyrrelser, deling av personopplysninger uten samtykke og falske nødmeldinger er forbudt."))
                Text(localized(
                    "Public messages may cross networks. Hold a message to block or report. Blocking is local and cannot erase radio broadcasts. SOS does not call emergency services. Delivery is not guaranteed.",
                    "Los mensajes públicos pueden cruzar redes. Mantén pulsado para bloquear o denunciar. El bloqueo local no borra transmisiones. SOS no llama a emergencias ni garantiza entrega.",
                    "Offentlige meldinger kan krysse nettverk. Hold inne for å blokkere eller rapportere. Lokal blokkering sletter ikke sendinger. SOS ringer ikke nødetatene. Levering er ikke garantert."))
                Text(localized(
                    "Chats are stored locally. Radios send to peers. Maps, previews, APRS and automations may send location, links or messages to internet providers. Manage sharing in Wardriving and crash reports in Settings. Clear local data in Android app settings.",
                    "Los chats se guardan localmente. Las radios transmiten a otros usuarios. Mapas, vistas previas, APRS y automatizaciones pueden enviar ubicación, enlaces o mensajes a proveedores. Gestiona cobertura en Wardriving e informes en Ajustes. Borra datos locales en Android.",
                    "Samtaler lagres lokalt. Radioer sender til andre. Kart, forhåndsvisning, APRS og regler kan sende posisjon, lenker eller meldinger til nettjenester. Styr deling i Wardriving og feilrapporter i Innstillinger. Slett lokale data i Android."))
                TextButton(onClick = {
                    runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,
                        android.net.Uri.parse("https://stpaulmesh.com/highbridge-privacy"))) }
                        .onFailure { android.widget.Toast.makeText(ctx, "https://stpaulmesh.com/highbridge-privacy", android.widget.Toast.LENGTH_LONG).show() }
                }) { Text(localized("Privacy policy", "Política de privacidad", "Personvernerklæring")) }
            }
        },
        confirmButton = {
            if (!accepted) TextButton(onClick = { prefs.acceptRules(); visible = false }) {
                Text(localized("I accept the rules", "Acepto las normas", "Jeg godtar reglene"))
            }
        },
        dismissButton = { TextButton(onClick = { visible = false }) { Text(tr("Close")) } })
}

@Composable
fun ReportMessage(message: org.highbridge.app.data.MessageEntity, close: () -> Unit) {
    val ctx = LocalContext.current
    var reason by remember(message.rowId) { mutableStateOf("") }
    var details by remember(message.rowId) { mutableStateOf("") }
    var includeReference by remember(message.rowId) { mutableStateOf(true) }
    val reference = buildString {
        appendLine(message.protocol)
        appendLine(message.fromId.take(96))
        if (includeReference) appendLine(message.packetId.take(96))
    }
    AlertDialog(onDismissRequest = close,
        title = { Text(localized("Report abuse", "Denunciar abuso", "Rapporter misbruk")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(localized("Review in your email app. Your email address will be visible. No attachments. Do not include private or illegal content.",
                    "Revisa el correo. Tu dirección será visible. Sin adjuntos. No incluyas contenido privado o ilegal.",
                    "Se gjennom i e-postappen. Adressen din blir synlig. Ingen vedlegg. Ikke ta med privat eller ulovlig innhold."))
                Text(BugReport.TO)
                Text(reference)
                Row {
                    Checkbox(includeReference, { includeReference = it })
                    Text(localized("Include message ID", "Incluir ID del mensaje", "Ta med meldings-ID"))
                }
                OutlinedTextField(reason, { reason = it.take(60) }, singleLine = true,
                    label = { Text(localized("Category", "Categoría", "Kategori")) })
                OutlinedTextField(details, { details = it.take(400) },
                    label = { Text(localized("Details (optional)", "Detalles (opcional)", "Detaljer (valgfritt)")) })
            }
        }, confirmButton = {
            TextButton(enabled = reason.isNotBlank(), onClick = {
                val body = android.net.Uri.encode(reference + reason + "\n" + details)
                val uri = android.net.Uri.parse("mailto:" + BugReport.TO + "?subject=Highbridge%20safety&body=" + body)
                runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_SENDTO, uri)) }
                    .onSuccess { close() }
                    .onFailure { android.widget.Toast.makeText(ctx, BugReport.TO, android.widget.Toast.LENGTH_LONG).show() }
            }) { Text(localized("Review email", "Revisar correo", "Se e-post")) }
        }, dismissButton = { TextButton(onClick = close) { Text(tr("Cancel")) } })
}
