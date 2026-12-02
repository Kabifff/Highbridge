// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.highbridge.core.protocol.MeshCorePresets
import org.highbridge.protocol.meshcore.MC
import org.highbridge.protocol.meshcore.MeshCoreRadio

/**
 * Every MeshCore companion setting, shared by the Android app and the Windows app (plain Compose, no platform code).
 * Highbridge's own order: an overview, then who you are, how you sound on the air, how your messages find their way,
 * where you are, who you keep, what you share, how you pair, then the advanced and maintenance parts. A row of chips
 * at the top jumps to each part. [section] draws a titled card in each app's style; [notify] shows a result;
 * [myLocation] is this device's position if it knows one. [savedRegion]/[onRegion] keep the app's own copy of the
 * region, which it re-applies on radios too old to remember it.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun MeshCoreSettingsPanel(
    mc: MeshCoreRadio,
    section: @Composable (title: String, subtitle: String?, content: @Composable () -> Unit) -> Unit,
    notify: (text: String, ok: Boolean) -> Unit,
    myLocation: (() -> Pair<Double, Double>?)? = null,
    savedRegion: String = "",
    onRegion: (String) -> Unit = {},
) {
    val me by mc.selfInfo.collectAsState()
    val st by mc.settings.collectAsState()
    val contacts by mc.contacts.collectAsState()
    val scope = rememberCoroutineScope()
    val clip = LocalClipboardManager.current
    var confirm by remember { mutableStateOf<Pair<String, suspend () -> Result<*>>?>(null) }
    var loading by remember { mutableStateOf(true) }
    LaunchedEffect(mc) { runCatching { mc.loadSettings() }; loading = false }
    fun act(done: String, block: suspend () -> Result<*>) {
        scope.launch { block().fold({ notify(tr(done), true) }, { notify(it.message ?: tr("Didn't work"), false) }) }
    }
    val fw = st.device?.firmwareCode ?: 0
    val self = me ?: run {
        Text(tr("Waiting for the radio to send its settings…"))
        return
    }
    val anchors = remember { mutableMapOf<String, androidx.compose.foundation.relocation.BringIntoViewRequester>() }
    @Composable
    fun part(key: String, title: String, subtitle: String?, content: @Composable () -> Unit) {
        val r = anchors.getOrPut(key) { androidx.compose.foundation.relocation.BringIntoViewRequester() }
        androidx.compose.foundation.layout.Box(Modifier.bringIntoViewRequester(r)) { section(title, subtitle, content) }
    }

    // ---------------- Jump bar
    val jumps = listOfNotNull("glance" to "Overview", "you" to "You", "air" to "On the air", "routing" to "Routing", "place" to "Location",
        "contacts" to "Contacts", "share" to "Sharing", "pair" to "Pairing", "clock" to "Clock", "advanced" to "Advanced",
        if (fw >= 14) "cli" to "Command line" else null, "upkeep" to "Restart and reset")
    Line(gapDp = 6) {
        jumps.forEach { (k, label) ->
            androidx.compose.material3.AssistChip(onClick = {
                // A tall target makes the scroller line the card's top up with the top of the view.
                scope.launch { anchors[k]?.bringIntoView(androidx.compose.ui.geometry.Rect(0f, 0f, 1f, 100_000f)) }
            }, label = { Text(tr(label), fontSize = 12.sp) })
        }
    }

    // ---------------- Overview
    part("glance", tr("Overview"), null) {
        val d = st.device
        Facts(listOfNotNull(
            tr("Connected by") to mc.connectedBy,
            d?.manufacturer?.takeIf { it.isNotBlank() }?.let { tr("Board") to it },
            d?.let { tr("Firmware") to listOf(if (it.isWhisperOS) it.firmwareName else it.version, it.buildDate).filter { s -> s.isNotBlank() }.joinToString(" · ").ifBlank { "code ${it.firmwareCode}" } },
            st.battery?.let { b -> tr("Battery") to "%.2f V".format(b.battMv / 1000.0) },
            st.battery?.takeIf { it.totalKb != null && it.totalKb!! > 0 }?.let { b -> tr("Storage") to "${b.usedKb} / ${b.totalKb} KB" },
            d?.takeIf { it.maxContacts > 0 }?.let { tr("Contacts") to "${contacts.size} / ${it.maxContacts}" },
            d?.takeIf { it.maxChannels > 0 }?.let { tr("Channels") to "${mc.channelsUsed()} / ${it.maxChannels}" },
            st.stats?.uptimeSec?.let { tr("Running for") to duration(it) },
            tr("Public key") to MC.hex(self.publicKey),
        ))
        Line {
            OutlinedButton(onClick = { clip.setText(AnnotatedString(MC.hex(self.publicKey))); notify(tr("Copied"), true) }) { Text(tr("Copy public key")) }
            mc.myContactUri()?.let { u -> OutlinedButton(onClick = { clip.setText(AnnotatedString(u)); notify(tr("Copied. Others paste it to add you."), true) }) { Text(tr("Copy my contact link")) } }
            OutlinedButton(onClick = { scope.launch { loading = true; runCatching { mc.loadSettings() }; loading = false } }) { Text(if (loading) tr("Reading…") else tr("Read again")) }
        }
        if (d?.isWhisperOS == true) {
            val uri = androidx.compose.ui.platform.LocalUriHandler.current
            Text(tr("This radio runs WhisperOS, which is built on MeshCore. Highbridge handles its messages, contacts, channels and radio settings. WhisperOS's own extras (quick messages, screen capture, GPS tracks and its Pro key) are in Haikou, its web tool."),
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Line {
                OutlinedButton(onClick = { runCatching { uri.openUri(MC.WHISPEROS_HAIKOU) } }) { Text(tr("Open Haikou")) }
                OutlinedButton(onClick = { runCatching { uri.openUri(MC.WHISPEROS_MANUAL) } }) { Text(tr("WhisperOS manual")) }
            }
        }
        st.stats?.let { s ->
            Text(tr("Since it started"), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Facts(listOfNotNull(
                s.noiseFloor?.let { tr("Noise floor") to "$it dBm" },
                s.lastRssi?.let { tr("Last signal") to "$it dBm, SNR %.1f dB".format(s.lastSnr ?: 0f) },
                s.txAirSec?.let { tr("Time transmitting") to duration(it) },
                s.rxAirSec?.let { tr("Time receiving") to duration(it) },
                s.recv?.let { tr("Packets heard / sent") to "$it / ${s.sent ?: 0}" + (s.recvErrors?.takeIf { e -> e > 0 }?.let { e -> " ($e " + tr("damaged") + ")" } ?: "") },
                s.queueLen?.let { tr("Waiting to send") to "$it" },
            ))
        }
    }

    // ---------------- You: name and identity
    part("you", tr("You"), tr("Your name is what others see in adverts and on their contact lists: up to 31 bytes, and emoji count as 4. The private key is who this radio is; anyone holding it can pretend to be you.")) {
        var name by remember(self.name) { mutableStateOf(self.name) }
        val bytes = name.trim().toByteArray().size
        val badChars = name.filter { it in MC.NAME_FORBIDDEN }.toSet()
        OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("Radio name")) },
            supportingText = { Text(if (badChars.isNotEmpty()) tr("Names can't contain") + " " + badChars.joinToString(" ") else "$bytes / 31") }, isError = bytes > 31 || badChars.isNotEmpty())
        Button(enabled = name.isNotBlank() && name.trim() != self.name && badChars.isEmpty() && bytes <= 31, onClick = { act("Name saved. Send an advert so others see it.") { mc.setName(name) } }) { Text(tr("Save name")) }
        var shown by remember { mutableStateOf<String?>(null) }
        var paste by remember { mutableStateOf("") }
        Text(tr("Identity key"), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        Line {
            OutlinedButton(onClick = { scope.launch { mc.exportPrivateKey().fold({ shown = MC.hex(it) }, { notify(it.message ?: tr("Didn't work"), false) }) } }) { Text(tr(if (shown == null) "Show private key" else "Hide it")) }
            shown?.let { k -> OutlinedButton(onClick = { clip.setText(AnnotatedString(k)); notify(tr("Copied. Keep it somewhere safe."), true) }) { Text(tr("Copy it")) } }
        }
        shown?.let { SelectionContainer { Text(it, fontFamily = FontFamily.Monospace, fontSize = 11.sp) } }
        OutlinedTextField(paste, { paste = it.filter { c -> c.isLetterOrDigit() }.take(128) }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text(tr("Private key to load (128 hex characters)")) })
        val key = paste.takeIf { it.length == 128 && it.all { c -> c in "0123456789abcdefABCDEF" } }
        OutlinedButton(enabled = key != null, onClick = {
            confirm = tr("Replace this radio's identity with the pasted key? Its current identity is gone unless you saved its key.") to { mc.importPrivateKey(MC.unhex(key!!.lowercase())) }
        }) { Text(tr("Load key")) }
    }

    // ---------------- On the air
    part("air", tr("On the air"), tr("Every radio on a MeshCore mesh needs the same frequency, bandwidth, spreading factor and coding rate. Pick your area's preset; some also set the path hash size their mesh agreed on.")) {
        var freq by remember(self.freqKhz) { mutableStateOf("%.3f".format(java.util.Locale.US, self.freqKhz / 1000.0)) }
        var bw by remember(self.bwHz) { mutableStateOf(self.bwHz / 1000.0) }
        var sf by remember(self.sf) { mutableStateOf(self.sf) }
        var cr by remember(self.cr) { mutableStateOf(self.cr) }
        var power by remember(self.txPower) { mutableStateOf(self.txPower) }
        var chosen by remember(self.freqKhz, self.bwHz, self.sf, self.cr) { mutableStateOf<org.highbridge.core.protocol.MeshCoreRadioPreset?>(null) }
        val maxPower = self.maxTxPower.takeIf { it > 0 } ?: 22
        // Presets can share radio values and differ only in path hash size (USA and Canada): prefer the one that matches it too.
        val sameRadio = MeshCorePresets.ALL.filter { p ->
            freq.replace(',', '.').toDoubleOrNull()?.let { kotlin.math.abs(it * 1000 - p.frequencyKhz) < 1 } == true && p.bandwidthKhz == bw && p.spreadingFactor == sf && p.codingRate == cr
        }
        val hashBytes = (st.device?.pathHashMode ?: 0) + 1
        val matching = chosen ?: sameRadio.firstOrNull { it.pathHashBytes == hashBytes } ?: sameRadio.firstOrNull { it.pathHashBytes == null } ?: sameRadio.firstOrNull()
        Pick(tr("Preset"), (MeshCorePresets.CURRENT + listOfNotNull(matching?.takeIf { it.deprecated })).map { it to it.name + (it.pathHashBytes?.let { b -> " · $b B" } ?: "") }, matching, tr("Custom")) { p ->
            chosen = p
            freq = "%.3f".format(java.util.Locale.US, p.frequencyMHz); bw = p.bandwidthKhz; sf = p.spreadingFactor; cr = p.codingRate
            power = power.coerceAtMost(minOf(maxPower, p.band.powerLimitDbm))
        }
        chosen?.pathHashBytes?.let { b -> if (fw >= 10) Text(tr(if (b == 1) "Saving also sets 1-byte path hashes." else "Saving also sets %d-byte path hashes.").format(b), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Line {
            OutlinedTextField(freq, { v -> chosen = null; freq = v.filter { it.isDigit() || it == '.' || it == ',' }.take(9) }, Modifier.widthIn(max = 180.dp), singleLine = true,
                label = { Text(tr("Frequency (MHz)")) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            Pick(tr("Bandwidth"), BANDWIDTHS.map { it to "${fmtBw(it)} kHz" }, bw) { chosen = null; bw = it }
        }
        Line {
            Pick(tr("Spreading factor"), (5..12).map { it to "SF$it" }, sf) { chosen = null; sf = it }
            Pick(tr("Coding rate"), (5..8).map { it to "4/$it" }, cr) { chosen = null; cr = it }
        }
        Text(tr("Transmit power") + ": $power dBm (" + tr("max") + " $maxPower)")
        Slider(power.toFloat(), { power = it.toInt() }, valueRange = -9f..maxPower.toFloat())
        val freqKhz = freq.replace(',', '.').toDoubleOrNull()?.let { (it * 1000).toInt() }
        val repeatAllowed = st.repeatFreqs.any { freqKhz != null && freqKhz in it }
        var repeat by remember(st.device?.clientRepeat) { mutableStateOf(st.device?.clientRepeat ?: false) }
        if (fw >= 9 && (st.repeatFreqs.isNotEmpty() || repeat)) {
            Toggle(tr("Repeat other radios' packets"), repeat,
                tr("Lets this companion act as a repeater too. The firmware only allows it on some frequencies") +
                    (if (st.repeatFreqs.isNotEmpty()) ": " + st.repeatFreqs.joinToString { r -> if (r.first == r.last) "%.3f MHz".format(r.first / 1000.0) else "%.3f–%.3f MHz".format(r.first / 1000.0, r.last / 1000.0) } else "") + ".") { repeat = it }
            if (repeat && freqKhz != null && st.repeatFreqs.isNotEmpty() && !repeatAllowed) Text(tr("Repeating isn't allowed on this frequency; the radio will refuse."), color = MaterialTheme.colorScheme.error)
        }
        val valid = freqKhz != null && freqKhz in 150_000..2_500_000
        Button(enabled = valid, onClick = {
            val p = chosen
            act("Radio settings saved") {
                mc.setRadio(freqKhz!!, (bw * 1000).toInt(), sf, cr, power, if (fw >= 9) repeat else null).mapCatching {
                    p?.pathHashBytes?.let { b -> if (fw >= 10 && st.device?.pathHashMode != b - 1) mc.setPathHashMode(b - 1).getOrThrow() }
                }
            }
        }) { Text(tr("Save radio settings")) }
    }

    // ---------------- Routing
    part("routing", tr("Routing"), tr("How your messages find their way and how far they spread.")) {
        if (fw >= 10) {
            val mode = st.device?.pathHashMode ?: 0
            Text(tr("Default path hash size"), fontWeight = FontWeight.SemiBold)
            Text(tr("Each repeater a message passes adds a short ID to its path. Longer IDs keep repeaters from being mixed up, but leave room for fewer hops, and every repeater on your paths needs MeshCore 1.14 or newer to pass them on."),
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Line(gapDp = 6) {
                (0..2).forEach { m ->
                    val b = MC.hashBytes(m)
                    FilterChip(mode == m, {
                        if (m == mode) return@FilterChip
                        if (m == 0) act("Path hash size: 1 byte") { mc.setPathHashMode(0) }
                        else confirm = tr("Use %d-byte path hashes? Repeaters older than MeshCore 1.14 can't pass your messages on, so direct messages through them fail.").format(b) to { mc.setPathHashMode(m) }
                    }, label = { Text(if (b == 1) tr("1 byte · up to %d hops").format(MC.maxHops(b)) else tr("%1\$d bytes · up to %2\$d hops").format(b, MC.maxHops(b))) })
                }
            }
            Text(tr("New paths use this. A path the radio already knows keeps its size until it's reset."), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else Text(tr("This radio's firmware always uses 1-byte path hashes. MeshCore 1.14 or newer can use 2 or 3."), fontSize = 12.sp)

        Text(tr("Default region"), fontWeight = FontWeight.SemiBold)
        Text(tr("On meshes whose repeaters use regions, your flood packets stay inside this one. Leave it blank for normal flooding."), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        var region by remember(st.defaultScope) { mutableStateOf(st.defaultScope?.let { "#$it" } ?: savedRegion) }
        Line {
            OutlinedTextField(region, { region = it.trim().let { t -> if (t.startsWith("#")) t.take(31) else t.take(30) } }, Modifier.widthIn(max = 240.dp), singleLine = true, placeholder = { Text(tr("e.g. #twincities")) })
            OutlinedButton(onClick = { act(if (region.isBlank()) "Region cleared" else "Region saved") { mc.setRegionScope(region.ifBlank { null }).onSuccess { onRegion(region) } } }) { Text(tr("Save")) }
        }

        Pick(tr("Extra delivery receipts"), listOf(0 to tr("Off"), 1 to "1", 2 to "2"), self.multiAcks.coerceIn(0, 2)) { v -> act("Saved") { mc.setOtherParams(multiAcks = v) } }
        Text(tr("Your radio sends extra copies of each receipt for direct messages it gets, so fewer show as not delivered on busy meshes."), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    // ---------------- Location and adverts
    part("place", tr("Location and adverts"), tr("An advert announces you so others can add you. Nearby (zero-hop) adverts reach radios in direct range; mesh-wide ones go through repeaters.")) {
        Toggle(tr("Include my position in adverts"), self.advertLocShare, tr("Others then see you on their maps.")) { v -> act("Saved") { mc.setOtherParams(advertLocShare = v) } }
        var lat by remember(self.lat) { mutableStateOf(if (self.lat == 0.0 && self.lon == 0.0) "" else "%.5f".format(java.util.Locale.US, self.lat)) }
        var lon by remember(self.lon) { mutableStateOf(if (self.lat == 0.0 && self.lon == 0.0) "" else "%.5f".format(java.util.Locale.US, self.lon)) }
        Line {
            OutlinedTextField(lat, { lat = it.take(12) }, Modifier.widthIn(max = 165.dp), singleLine = true, label = { Text(tr("Latitude")) })
            OutlinedTextField(lon, { lon = it.take(12) }, Modifier.widthIn(max = 165.dp), singleLine = true, label = { Text(tr("Longitude")) })
        }
        Line {
            val la = lat.replace(',', '.').toDoubleOrNull(); val lo = lon.replace(',', '.').toDoubleOrNull()
            OutlinedButton(enabled = la != null && lo != null, onClick = { act("Position saved on the radio") { mc.setAdvertPosition(la!!, lo!!) } }) { Text(tr("Save position")) }
            myLocation?.let { get ->
                TextButton(onClick = { get()?.let { (a, b) -> lat = "%.5f".format(java.util.Locale.US, a); lon = "%.5f".format(java.util.Locale.US, b) } ?: notify(tr("This device doesn't know where it is yet"), false) }) { Text(tr("Use this device's location")) }
            }
        }
        st.customVars["gps"]?.let { g ->
            Toggle(tr("Radio's own GPS"), g == "1", tr("For boards with a GPS. Uses more battery.")) { v -> act("Saved") { mc.setCustomVar("gps", if (v) "1" else "0") } }
            st.customVars["gps_interval"]?.let { iv ->
                var interval by remember(iv) { mutableStateOf(iv) }
                Line {
                    OutlinedTextField(interval, { interval = it.filter { c -> c.isDigit() }.take(5) }, Modifier.widthIn(max = 230.dp), singleLine = true, label = { Text(tr("GPS update (seconds)")) })
                    OutlinedButton(enabled = interval.isNotEmpty(), onClick = { act("Saved") { mc.setCustomVar("gps_interval", interval) } }) { Text(tr("Save")) }
                }
            }
        }
        st.customVars.filterKeys { it != "gps" && it != "gps_interval" }.forEach { (k, v) -> Text("$k: $v", fontSize = 12.sp) }
        Line {
            OutlinedButton(onClick = { act("Nearby advert sent") { mc.advertise(false) } }) { Text(tr("Nearby advert")) }
            OutlinedButton(onClick = { act("Mesh-wide advert sent") { mc.advertise(true) } }) { Text(tr("Mesh-wide advert")) }
        }
    }

    // ---------------- Contacts
    part("contacts", tr("Contacts"), tr("Who gets added to the radio's contact list when their advert arrives, and clearing it out.")) {
        Toggle(tr("Add contacts automatically"), !self.manualAddContacts, tr("Off: only the ones you add yourself (from Discover or a link).")) { v -> act("Saved") { mc.setOtherParams(manualAddContacts = !v) } }
        st.autoAdd?.let { aa ->
            if (!self.manualAddContacts) {
                Text(tr("Add these kinds"), fontWeight = FontWeight.SemiBold)
                Line {
                    listOf(MC.AUTOADD_CHAT to "Companions", MC.AUTOADD_REPEATER to "Repeaters", MC.AUTOADD_ROOM to "Room servers", MC.AUTOADD_SENSOR to "Sensors").forEach { (bit, label) ->
                        FilterChip(aa.config and bit != 0, { act("Saved") { mc.setAutoAdd(aa.config xor bit, aa.maxHops) } }, label = { Text(tr(label)) })
                    }
                }
                Pick(tr("Only from"), listOf(0 to tr("any distance"), 1 to tr("direct range")) + (2..8).map { it to "${it - 1} " + tr("hops or fewer") } +
                    listOfNotNull(aa.maxHops.takeIf { it > 8 }?.let { it to "${it - 1} " + tr("hops or fewer") }), aa.maxHops) { h -> act("Saved") { mc.setAutoAdd(aa.config, h) } }
                Toggle(tr("Replace the oldest when the list is full"), aa.config and MC.AUTOADD_OVERWRITE_OLDEST != 0, tr("Favorites are never replaced.")) { v ->
                    act("Saved") { mc.setAutoAdd(if (v) aa.config or MC.AUTOADD_OVERWRITE_OLDEST else aa.config and MC.AUTOADD_OVERWRITE_OLDEST.inv(), aa.maxHops) }
                }
            }
        }
        Text(tr("Clear out"), fontWeight = FontWeight.SemiBold)
        Line {
            OutlinedButton(onClick = { confirm = tr("Delete every contact except favorites from the radio?") to { mc.purgeContacts(keepFavorites = true).map { } } }) { Text(tr("Delete all but favorites")) }
            OutlinedButton(onClick = { confirm = tr("Delete every contact from the radio, favorites too? They come back as their adverts arrive.") to { mc.purgeContacts(keepFavorites = false).map { } } }) {
                Text(tr("Delete all"), color = MaterialTheme.colorScheme.error)
            }
        }
    }

    // ---------------- What you share
    part("share", tr("What you share"), tr("What this radio tells others who ask for its telemetry. \"Contacts I allow\" means the ones you've given permission in their contact details.")) {
        val modes = listOf(0 to tr("Nobody"), 1 to tr("Contacts I allow"), 2 to tr("Everyone"))
        Pick(tr("Battery"), modes, self.telemetryBase) { v -> act("Saved") { mc.setOtherParams(telemetryBase = v) } }
        Pick(tr("Position"), modes, self.telemetryLoc) { v -> act("Saved") { mc.setOtherParams(telemetryLoc = v) } }
        Pick(tr("Sensors"), modes, self.telemetryEnv) { v -> act("Saved") { mc.setOtherParams(telemetryEnv = v) } }
        if (fw >= 14) Text(tr("A contact can also be allowed to run commands on this radio, in that contact's details. Leave it off unless you trust them completely."),
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    // ---------------- Pairing and Wi-Fi
    part("pair", tr("Pairing and Wi-Fi"), tr("The Bluetooth PIN phones and computers type when pairing. Changes take effect after a restart.")) {
        val current = st.device?.blePin ?: 0
        var pin by remember(current) { mutableStateOf(if (current == 0) "" else "%06d".format(current)) }
        Toggle(tr("Choose my own PIN"), current != 0, tr(if (current == 0) "Now the radio picks one each time and shows it on its screen (boards without a screen use 123456)." else "Off lets the radio pick one each time; it needs a screen to show it.")) { v ->
            if (!v) act("The radio will choose its own PIN after a restart") { mc.setBluetoothPin(0) } else pin = ""
        }
        Line {
            OutlinedTextField(pin, { pin = it.filter { c -> c.isDigit() }.take(6) }, Modifier.widthIn(max = 180.dp), singleLine = true, label = { Text(tr("6-digit PIN")) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
            OutlinedButton(enabled = pin.length == 6 && pin[0] != '0', onClick = { act("PIN saved. Restart the radio to use it.") { mc.setBluetoothPin(pin.toInt()) } }) { Text(tr("Save PIN")) }
        }
        Text(tr("A PIN can't start with 0."), fontSize = 12.sp)
        st.wifi?.let { w ->
            Text(tr("Wi-Fi") + if (w.status.isNotBlank() || w.ip.isNotBlank()) " · " + tr("now") + ": ${w.status} ${w.ip}".trimEnd() else "", fontWeight = FontWeight.SemiBold)
            var ssid by remember(w.ssid) { mutableStateOf(w.ssid) }
            var pwd by remember { mutableStateOf("") }
            var on by remember(w.enabled) { mutableStateOf(w.enabled) }
            OutlinedTextField(ssid, { ssid = it.take(32) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("Network name (SSID)")) })
            OutlinedTextField(pwd, { pwd = it.take(63) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("Wi-Fi password (blank keeps the old one)")) },
                visualTransformation = PasswordVisualTransformation())
            Toggle(tr("Wi-Fi on"), on, null) { on = it }
            Button(onClick = { act("Wi-Fi saved. Restart the radio to use it.") { mc.setWifi(ssid, pwd.ifEmpty { null }, on) } }) { Text(tr("Save Wi-Fi")) }
        }
    }

    // ---------------- Clock
    part("clock", tr("Clock"), null) {
        st.clockSec?.let { c -> Text(tr("Radio clock") + ": " + java.time.Instant.ofEpochSecond(c).atZone(java.time.ZoneId.systemDefault()).toLocalDateTime().withNano(0).toString().replace('T', ' ')) }
        OutlinedButton(onClick = { act("Clock set to this device's time") { mc.syncClock() } }) { Text(tr("Set the clock now")) }
        if (fw >= 14) Pick(tr("Time zone on its screen"), (-12..14).map { it to "UTC" + (if (it >= 0) "+" else "") + it }, st.timezoneOffset ?: 0) { h -> act("Saved") { mc.setTimezone(h) } }
    }

    // ---------------- Advanced
    part("advanced", tr("Advanced radio"), tr("For mesh operators. RX delay spreads out relays of the same packet; the airtime factor makes the radio wait longer between its own transmissions.")) {
        val t = st.tuning
        if (t == null) Text(tr("This radio's firmware doesn't report these."), fontSize = 12.sp) else {
            var rx by remember(t) { mutableStateOf(t.rxDelayBase.toString()) }
            var af by remember(t) { mutableStateOf(t.airtimeFactor.toString()) }
            Line {
                OutlinedTextField(rx, { rx = it.take(6) }, Modifier.widthIn(max = 150.dp), singleLine = true, label = { Text(tr("RX delay")) })
                OutlinedTextField(af, { af = it.take(6) }, Modifier.widthIn(max = 150.dp), singleLine = true, label = { Text(tr("Airtime factor")) })
                val r = rx.replace(',', '.').toFloatOrNull(); val a = af.replace(',', '.').toFloatOrNull()
                OutlinedButton(enabled = r != null && a != null, onClick = { act("Saved") { mc.setTuning(r!!, a!!) } }) { Text(tr("Save")) }
            }
            af.replace(',', '.').toFloatOrNull()?.takeIf { it >= 0f }?.let { a ->
                Text(tr("Most time on air (duty cycle)") + ": " + "%.1f%%".format(100f / (a + 1f)), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        st.advanced?.let { adv ->
            adv.cad?.let { Toggle(tr("Listen before talking"), it, tr("Waits for a quiet channel before each transmission.")) { v -> act("Saved") { mc.setCad(v) } } }
            adv.rxBoost?.let { Toggle(tr("Boosted receive gain"), it, tr("Hears weaker signals on SX1262 radios, for a little more power.")) { v -> act("Saved") { mc.setRxBoost(v) } } }
            adv.femRxGain?.let { Toggle(tr("Front-end receive amplifier"), it, tr("On boards with a front-end module, such as the Heltec V4: hears weaker signals. Turn it off if strong nearby signals overload it.")) { v -> act("Saved") { mc.setFemRxGain(v) } } }
            adv.femTxGain?.let { Toggle(tr("Front-end transmit gain"), it, tr("On boards with a 1-watt front end: full output when on, less power and heat when off.")) { v -> act("Saved") { mc.setFemTxGain(v) } } }
            adv.interferenceThreshold?.let { cur ->
                var t2 by remember(cur) { mutableStateOf(cur.toString()) }
                Line {
                    OutlinedTextField(t2, { t2 = it.filter { c -> c.isDigit() }.take(3) }, Modifier.widthIn(max = 250.dp), singleLine = true, label = { Text(tr("Busy channel threshold (dB)")) })
                    OutlinedButton(enabled = t2.toIntOrNull()?.let { it in 0..255 } == true, onClick = { act("Saved") { mc.setInterferenceThreshold(t2.toInt()) } }) { Text(tr("Save")) }
                }
                Text(tr("Signal this far above the noise floor counts as busy, and the radio waits. 0 turns it off."), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            adv.agcResetSec?.let { cur ->
                var t2 by remember(cur) { mutableStateOf(cur.toString()) }
                Line {
                    OutlinedTextField(t2, { t2 = it.filter { c -> c.isDigit() }.take(4) }, Modifier.widthIn(max = 250.dp), singleLine = true, label = { Text(tr("Gain reset every (seconds)")) })
                    OutlinedButton(enabled = t2.toIntOrNull()?.let { it in 0..1020 } == true, onClick = { act("Saved") { mc.setAgcResetInterval(t2.toInt()) } }) { Text(tr("Save")) }
                }
            }
            if (adv.floodTxDelay != null && adv.directTxDelay != null) {
                var fl by remember(adv.floodTxDelay) { mutableStateOf(adv.floodTxDelay.toString()) }
                var di by remember(adv.directTxDelay) { mutableStateOf(adv.directTxDelay.toString()) }
                Line {
                    OutlinedTextField(fl, { fl = it.take(5) }, Modifier.widthIn(max = 150.dp), singleLine = true, label = { Text(tr("Flood delay")) })
                    OutlinedTextField(di, { di = it.take(5) }, Modifier.widthIn(max = 150.dp), singleLine = true, label = { Text(tr("Direct delay")) })
                    val f = fl.replace(',', '.').toFloatOrNull(); val d = di.replace(',', '.').toFloatOrNull()
                    OutlinedButton(enabled = f != null && d != null && f in 0f..2f && d in 0f..2f, onClick = { act("Saved") { mc.setTxDelays(f!!, d!!) } }) { Text(tr("Save")) }
                }
                Text(tr("Random wait (0 to 2) before this radio relays a packet, when it repeats."), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    // ---------------- Command line
    if (fw >= 14) part("cli", tr("Command line"), tr("Talks to the radio's own console, as over a USB cable. For example: ver, board, get radio, get tx, get path.hash.mode.")) {
        var cmd by remember { mutableStateOf("") }
        val history = remember { androidx.compose.runtime.mutableStateListOf<String>() }
        Line {
            OutlinedTextField(cmd, { cmd = it }, Modifier.widthIn(min = 220.dp, max = 420.dp), singleLine = true, label = { Text(tr("Command")) })
            Button(enabled = cmd.isNotBlank(), onClick = {
                val k = cmd.trim(); cmd = ""; history.add(0, "> $k")
                scope.launch { mc.localCli(k).fold({ history.add(0, it.trim()) }, { history.add(0, it.message ?: tr("Didn't work")) }) }
            }) { Text(tr("Send")) }
        }
        SelectionContainer { Column { history.take(40).forEach { Text(it, fontSize = 12.sp, fontFamily = FontFamily.Monospace) } } }
    }

    // ---------------- Restart and reset
    part("upkeep", tr("Restart and reset"), null) {
        Line {
            OutlinedButton(onClick = { confirm = tr("Restart the MeshCore radio?") to { mc.reboot() } }) { Text(tr("Restart")) }
            if (fw >= 14) OutlinedButton(onClick = { confirm = tr("Turn the radio off? You'll need to press its button to turn it back on.") to { mc.powerOff() } }) { Text(tr("Shut down")) }
            OutlinedButton(onClick = { confirm = tr("Erase everything on this radio: its identity, contacts, channels and settings? This can't be undone. Save its private key first if you want to keep this identity.") to { mc.factoryReset() } }) {
                Text(tr("Factory reset"), color = MaterialTheme.colorScheme.error)
            }
        }
    }

    confirm?.let { (q, action) ->
        AlertDialog(onDismissRequest = { confirm = null }, title = { Text(tr("Are you sure?")) }, text = { Text(q) },
            confirmButton = { TextButton(onClick = { confirm = null; act("Done") { action() } }) { Text(tr("Yes")) } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(tr("Cancel")) } })
    }
}

/** Which parts of a MeshCore backup to save or load, as chips. The identity and contacts are off unless chosen. */
@Composable
fun McBackupParts(parts: Set<MeshCoreRadio.BackupPart>, available: Set<MeshCoreRadio.BackupPart> = MeshCoreRadio.BackupPart.entries.toSet(),
                  onChange: (Set<MeshCoreRadio.BackupPart>) -> Unit) {
    Line(gapDp = 6) {
        MeshCoreRadio.BackupPart.entries.filter { it in available }.forEach { p ->
            FilterChip(p in parts, { onChange(if (p in parts) parts - p else parts + p) }, label = { Text(tr(p.label)) })
        }
    }
    if (MeshCoreRadio.BackupPart.PRIVATE_KEY in parts) Text(tr("A file with the private key lets anyone pretend to be this radio. Keep it private."), fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
}

private val BANDWIDTHS = listOf(7.8, 10.4, 15.6, 20.8, 31.25, 41.7, 62.5, 125.0, 250.0, 500.0)
private fun fmtBw(k: Double) = if (k % 1.0 == 0.0) k.toInt().toString() else k.toString()
private fun duration(sec: Long): String = when {
    sec < 3600 -> "${sec / 60} min"
    sec < 86_400 -> "%d h %d min".format(sec / 3600, sec % 3600 / 60)
    else -> "%d d %d h".format(sec / 86_400, sec % 86_400 / 3600)
}

@Composable
internal fun Facts(rows: List<Pair<String, String>>) {
    rows.forEach { (k, v) ->
        Row { Text(k, Modifier.width(150.dp).padding(end = 10.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp); SelectionContainer { Text(v, fontSize = 13.sp) } }
    }
}

@Composable
internal fun Toggle(label: String, value: Boolean, help: String?, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label)
            help?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Switch(value, onChange)
    }
}

/** A labeled drop-down. [value] null shows [placeholder]. */
@Composable
internal fun <T> Pick(label: String, options: List<Pair<T, String>>, value: T?, placeholder: String = "", onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Line(gapDp = 0) {
        Text("$label: ", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        androidx.compose.foundation.layout.Box {
            TextButton(onClick = { open = true }) { Text(options.firstOrNull { it.first == value }?.second ?: placeholder.ifBlank { value?.toString() ?: "…" }) }
            DropdownMenu(open, { open = false }) {
                options.forEach { (v, l) -> DropdownMenuItem(text = { Text(l) }, onClick = { open = false; onPick(v) }) }
            }
        }
    }
}

/** Per-contact MeshCore permissions: favorite, which of this radio's telemetry the contact may read, and remote commands. */
@Composable
fun McContactPermissions(mc: MeshCoreRadio, contactId: String, notify: (text: String, ok: Boolean) -> Unit) {
    val contacts by mc.contacts.collectAsState()
    val c = contacts[contactId] ?: return
    val scope = rememberCoroutineScope()
    fun flip(bit: Int, on: Boolean) {
        val f = if (on) c.flags or bit else c.flags and bit.inv()
        scope.launch { mc.setContactFlags(contactId, f).fold({ notify(tr("Saved"), true) }, { notify(it.message ?: tr("Didn't work"), false) }) }
    }
    Column {
        Toggle(tr("Favorite on the radio"), c.flags and MC.CONTACT_FAVORITE != 0, tr("Favorites are never pushed out when the contact list is full.")) { flip(MC.CONTACT_FAVORITE, it) }
        Text(tr("May read my telemetry (when sharing is set to \"Contacts I allow\")"), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        Line {
            listOf(MC.CONTACT_TELEM_BASE to "Battery", MC.CONTACT_TELEM_LOC to "Position", MC.CONTACT_TELEM_ENV to "Sensors").forEach { (bit, label) ->
                FilterChip(c.flags and bit != 0, { flip(bit, c.flags and bit == 0) }, label = { Text(tr(label)) })
            }
        }
        val fw = mc.settings.collectAsState().value.device?.firmwareCode ?: 0
        if (fw >= 14 && !c.isRepeater && !c.isRoom) {
            var ask by remember { mutableStateOf(false) }
            Toggle(tr("May run commands on my radio"), c.flags and MC.CONTACT_REMOTE_CLI != 0,
                tr("Lets this contact change your radio's settings and restart it over the mesh. Only for someone you trust completely.")) { on ->
                if (on) ask = true else flip(MC.CONTACT_REMOTE_CLI, false)
            }
            if (ask) AlertDialog(onDismissRequest = { ask = false }, title = { Text(tr("Are you sure?")) },
                text = { Text(tr("%s could change any setting on your radio, read its settings and restart it.").format(c.name)) },
                confirmButton = { TextButton(onClick = { ask = false; flip(MC.CONTACT_REMOTE_CLI, true) }) { Text(tr("Allow")) } },
                dismissButton = { TextButton(onClick = { ask = false }) { Text(tr("Cancel")) } })
        }
    }
}

/** Lays its children out left to right, wrapping onto new lines when the width runs out, each line centered vertically. */
@Composable
internal fun Line(gapDp: Int = 8, content: @Composable () -> Unit) {
    androidx.compose.ui.layout.Layout(content) { measurables, constraints ->
        val gap = gapDp.dp.roundToPx(); val vgap = 6.dp.roundToPx()
        val maxW = if (constraints.hasBoundedWidth) constraints.maxWidth else Int.MAX_VALUE
        val placeables = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        val lines = mutableListOf<MutableList<androidx.compose.ui.layout.Placeable>>()
        var cur = mutableListOf<androidx.compose.ui.layout.Placeable>(); var w = 0
        for (pl in placeables) {
            if (cur.isNotEmpty() && w + gap + pl.width > maxW) { lines += cur; cur = mutableListOf(); w = 0 }
            w += (if (cur.isEmpty()) 0 else gap) + pl.width; cur += pl
        }
        if (cur.isNotEmpty()) lines += cur
        val heights = lines.map { l -> l.maxOf { it.height } }
        val used = lines.maxOfOrNull { l -> l.sumOf { it.width } + gap * (l.size - 1) } ?: 0
        val height = heights.sum() + vgap * (lines.size - 1).coerceAtLeast(0)
        layout(used.coerceIn(constraints.minWidth, maxOf(constraints.minWidth, minOf(maxW, used))), height.coerceAtLeast(constraints.minHeight)) {
            var y = 0
            lines.forEachIndexed { i, l ->
                var x = 0
                l.forEach { pl -> pl.place(x, y + (heights[i] - pl.height) / 2); x += pl.width + gap }
                y += heights[i] + vgap
            }
        }
    }
}
