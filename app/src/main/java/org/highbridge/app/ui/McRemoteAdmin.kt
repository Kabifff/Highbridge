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
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.launch
import org.highbridge.core.protocol.MeshCorePresets
import org.highbridge.core.protocol.RadioEvent
import org.highbridge.protocol.meshcore.MC
import org.highbridge.protocol.meshcore.MeshCoreRadio

/**
 * Looking after a MeshCore repeater, room server or sensor over the mesh, shared by the Android and Windows apps:
 * log in, then its health, every setting its command line has (read and changed one group at a time, since each
 * answer crosses the mesh), the repeaters it hears, who may log in, its regions and a raw command line.
 * [section] draws a titled card in each app's style.
 */
@Composable
fun McRemoteAdminPanel(
    mc: MeshCoreRadio,
    id: String,
    section: @Composable (title: String, subtitle: String?, content: @Composable () -> Unit) -> Unit,
    notify: (text: String, ok: Boolean) -> Unit,
    savedPassword: String? = null,
    onRememberPassword: (String?) -> Unit = {},
    myLocation: (() -> Pair<Double, Double>?)? = null,
    /** Which tab opens first: 0 health, 1 settings, 2 neighbours, 3 access, 4 regions, 5 command line. */
    initialTab: Int = 0,
) {
    val contacts by mc.contacts.collectAsState()
    val c = mc.contact(id)
    val prefix = c?.prefixHex ?: id.take(12)
    val scope = rememberCoroutineScope()
    var loggedIn by remember(id) { mutableStateOf(false) }
    var admin by remember(id) { mutableStateOf(false) }
    var tab by remember(id) { mutableStateOf(initialTab.coerceIn(0, 5)) }
    val log = remember(id) { mutableStateListOf<String>() }
    var status by remember(id) { mutableStateOf<MC.RepeaterStatus?>(null) }
    var confirm by remember { mutableStateOf<Pair<String, suspend () -> Unit>?>(null) }

    LaunchedEffect(id) { mc.loginResults.collect { (who, ok) -> if (prefix.startsWith(who) || who.startsWith(prefix.take(12))) { loggedIn = ok; if (!ok) admin = false } } }
    var answers by remember(id) { androidx.compose.runtime.mutableIntStateOf(0) }
    LaunchedEffect(id) { mc.repeaterStatus.collect { (who, s) -> if (prefix.startsWith(who) || who.startsWith(prefix.take(12))) { status = s; answers++ } } }
    LaunchedEffect(id) { mc.events.filterIsInstance<RadioEvent.Telemetry>().collect { e -> if (e.nodeId.startsWith(prefix) || prefix.startsWith(e.nodeId)) answers++ } }
    var autoCheck by remember(id) { mutableStateOf(false) }
    LaunchedEffect(autoCheck, id) { while (autoCheck) { mc.requestStatus(id); kotlinx.coroutines.delay(15 * 60_000L) } }
    LaunchedEffect(id) {
        mc.events.filterIsInstance<RadioEvent.AdminReply>().collect { e ->
            if (e.fromId == prefix || prefix.startsWith(e.fromId)) {
                if (e.text.startsWith("Logged in")) { loggedIn = true; admin = e.text.contains("admin") }
                log.add(0, e.text); while (log.size > 60) log.removeAt(log.lastIndex)
            }
        }
    }
    val isRoom = c?.isRoom == true

    // ---------------- Log in
    section(tr("Log in"), tr("Repeaters and room servers answer only after you log in. A blank password logs in as a guest where the owner allows it.")) {
        var pw by remember(id) { mutableStateOf(savedPassword.orEmpty()) }
        var remember by remember(id) { mutableStateOf(savedPassword != null) }
        OutlinedTextField(pw, { pw = it.take(15) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("Password (up to 15 characters)")) },
            visualTransformation = PasswordVisualTransformation())
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(remember, { remember = it }); Text(tr("Remember it on this device"), fontSize = 13.sp)
        }
        Line {
            Button(onClick = {
                onRememberPassword(if (remember) pw else null)
                scope.launch { mc.login(id, pw).fold({ notify(tr("Login sent. The answer shows below."), true) }, { notify(it.message ?: tr("Didn't work"), false) }) }
            }) { Text(tr("Log in")) }
            OutlinedButton(onClick = { scope.launch { mc.requestStatus(id).onFailure { notify(it.message ?: tr("Didn't work"), false) } } }) { Text(tr("Ask for status")) }
            OutlinedButton(onClick = { scope.launch { mc.requestTelemetry(id).onFailure { notify(it.message ?: tr("Didn't work"), false) } } }) { Text(tr("Ask for telemetry")) }
        }
        val route = c?.hops?.let { if (it == 0) tr("direct") else if (it == 1) tr("1 hop") else tr("%d hops").format(it) } ?: tr("flood (no saved path)")
        Text(tr("Route") + ": " + route + if (loggedIn) " · " + tr(if (admin) "logged in as admin" else "logged in") else "", fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    // ---------------- Tabs
    val tabs = listOf("Health", "Settings", "Neighbours", "Access", "Regions", "Command line")
    Line(gapDp = 6) { tabs.forEachIndexed { i, t -> FilterChip(tab == i, { tab = i }, label = { Text(tr(t)) }) } }

    when (tab) {
        0 -> section(tr("Health"), tr("From its last status answer.")) {
            val s = status
            if (s == null) Text(tr("No status yet. Tap \"Ask for status\"."), fontSize = 13.sp) else Facts(listOf(
                tr("Battery") to "%.2f V".format(s.battMv / 1000.0),
                tr("Running for") to rdur(s.upTimeSec),
                tr("Noise floor") to "${s.noiseFloor} dBm",
                tr("Last signal") to "${s.lastRssi} dBm" + (s.lastSnr?.let { ", SNR %.1f dB".format(it) } ?: ""),
                tr("Packets heard / sent") to "${s.recv} / ${s.sent}",
                tr("Time transmitting") to rdur(s.airTimeSec),
                tr("Waiting to send") to "${s.queueLen}",
            ))
            mc.history?.let { h ->
                Text(tr("History"), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Switch(autoCheck, { autoCheck = it })
                    Text(tr("Ask for status every 15 minutes while this is open"), fontSize = 13.sp, modifier = Modifier.padding(start = 8.dp))
                }
                NodeHistoryCharts(h, prefix, answers, notify)
            }
            if (log.isNotEmpty()) {
                Text(tr("Answers"), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                SelectionContainer { Column { log.take(12).forEach { Text(it, fontSize = 12.sp, fontFamily = FontFamily.Monospace) } } }
            }
        }
        1 -> RemoteSettings(mc, id, isRoom, section, notify, myLocation) { q, a -> confirm = q to a }
        2 -> section(tr("Neighbours"), tr("Repeaters this one hears directly, newest first, with the signal of each link.")) {
            val list = remember(id) { mutableStateListOf<MC.Neighbour>() }
            var busy by remember { mutableStateOf(false) }
            OutlinedButton(enabled = !busy, onClick = {
                busy = true
                scope.launch { mc.neighbours(id).fold({ list.clear(); list.addAll(it) }, { notify(it.message ?: tr("Didn't work"), false) }); busy = false }
            }) { Text(tr(if (busy) "Asking…" else "Ask who it hears")) }
            if (list.isEmpty() && !busy) Text(tr("Nothing yet."), fontSize = 13.sp)
            list.forEach { n ->
                val name = contacts.values.firstOrNull { MC.hex(it.publicKey).startsWith(n.prefixHex) }?.name ?: n.prefixHex
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(name, fontWeight = FontWeight.SemiBold)
                        Text("SNR %.1f dB · ".format(n.snr) + ago(n.secondsAgo), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { confirm = tr("Forget %s as a neighbour?").format(name) to { mc.remoteSet(id, "neighbor.remove ${n.prefixHex}", tr("Forget")).onSuccess { list.remove(n) } } }) { Text(tr("Forget")) }
                }
            }
        }
        3 -> section(tr("Who may log in"), tr("Admins only. Guests aren't listed; anyone with the guest password is a guest.")) {
            val list = remember(id) { mutableStateListOf<Pair<String, Int>>() }
            var busy by remember { mutableStateOf(false) }
            val roles = listOf(1 to tr("Read only"), 2 to tr("Read and write"), 3 to tr("Admin"), 0 to tr("Remove"))
            OutlinedButton(enabled = !busy, onClick = {
                busy = true
                scope.launch { mc.accessList(id).fold({ list.clear(); list.addAll(it) }, { notify(it.message ?: tr("Didn't work"), false) }); busy = false }
            }) { Text(tr(if (busy) "Asking…" else "Read the list")) }
            list.forEach { (key, role) ->
                val name = contacts.values.firstOrNull { MC.hex(it.publicKey).startsWith(key) }?.name ?: key
                Line {
                    Text(name, Modifier.widthIn(min = 120.dp), fontWeight = FontWeight.SemiBold)
                    Pick(tr("Role"), roles, role) { r ->
                        scope.launch {
                            mc.remoteSet(id, "setperm $key $r", tr("Role")).fold({ list.remove(key to role); if (r != 0) list.add(key to r); notify(tr("Saved"), true) },
                                { notify(it.message ?: tr("Didn't work"), false) })
                        }
                    }
                }
            }
            Text(tr("Add someone from your contacts"), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            var who by remember { mutableStateOf<String?>(null) }
            var role by remember { mutableStateOf(1) }
            Line {
                Pick(tr("Contact"), contacts.values.filter { !it.isRepeater }.map { MC.hex(it.publicKey) to it.name }, who, tr("Choose")) { who = it }
                Pick(tr("Role"), roles.dropLast(1), role) { role = it }
                OutlinedButton(enabled = who != null, onClick = {
                    scope.launch { mc.remoteSet(id, "setperm $who $role", tr("Access")).fold({ list.add(who!!.take(12) to role); notify(tr("Saved"), true) }, { notify(it.message ?: tr("Didn't work"), false) }) }
                }) { Text(tr("Add")) }
            }
        }
        4 -> RemoteRegions(mc, id, section, notify)
        5 -> section(tr("Command line"), tr("The same commands as a USB cable, e.g. ver, get radio, neighbors, stats. Answers show below.")) {
            var cmd by remember { mutableStateOf("") }
            var busy by remember { mutableStateOf(false) }
            val history = remember(id) { mutableStateListOf<String>() }
            Line {
                OutlinedTextField(cmd, { cmd = it }, Modifier.widthIn(min = 220.dp, max = 420.dp), singleLine = true, label = { Text(tr("Command")) })
                Button(enabled = cmd.isNotBlank() && !busy, onClick = {
                    val k = cmd.trim(); cmd = ""; busy = true; history.add(0, "> $k")
                    scope.launch {
                        runCatching { mc.remoteAsk(id, k) }.fold({ history.add(0, it ?: tr("(no answer yet; it may still arrive in Health)")) }, { history.add(0, it.message ?: tr("Didn't work")) })
                        busy = false
                    }
                }) { Text(tr(if (busy) "Waiting…" else "Send")) }
            }
            Line(gapDp = 6) {
                listOf("ver", "board", "get radio", "get tx", "clock", "stats", "powersaving").forEach { q ->
                    TextButton(onClick = { cmd = q }) { Text(q, fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
                }
            }
            SelectionContainer { Column { history.take(40).forEach { Text(it, fontSize = 12.sp, fontFamily = FontFamily.Monospace) } } }
        }
    }

    confirm?.let { (q, action) ->
        AlertDialog(onDismissRequest = { confirm = null }, title = { Text(tr("Are you sure?")) }, text = { Text(q) },
            confirmButton = { TextButton(onClick = { confirm = null; scope.launch { runCatching { action() }.onFailure { notify(it.message ?: tr("Didn't work"), false) } } }) { Text(tr("Yes")) } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(tr("Cancel")) } })
    }
}

/** One setting on the remote node: its command-line name, how to show it, and how to write it back. */
private data class RField(val key: String, val label: String, val kind: Kind, val help: String? = null,
                          val choices: List<Pair<String, String>> = emptyList(), val roomOnly: Boolean = false)
private enum class Kind { TEXT, NUMBER, DECIMAL, SWITCH, CHOICE, SECRET }

private class RGroup(val title: String, val about: String, val fields: List<RField>)

private val GROUPS = listOf(
    RGroup("Name and place", "What others see, and where it shows on maps.", listOf(
        RField("name", "Name", Kind.TEXT),
        RField("lat", "Latitude", Kind.DECIMAL), RField("lon", "Longitude", Kind.DECIMAL),
        RField("owner.info", "Owner info", Kind.TEXT, "Free text others can read, such as how to reach you. Use | for a new line."),
    )),
    RGroup("On the air", "Radio settings take effect after a restart. Every node on the mesh needs the same frequency, bandwidth and spreading factor.", listOf(
        RField("radio", "Radio (MHz, kHz, SF, CR)", Kind.TEXT, "For example 910.525,62.5,7,5"),
        RField("tx", "Transmit power (dBm)", Kind.NUMBER),
        RField("path.hash.mode", "Path hash size for its adverts", Kind.CHOICE, "Larger sizes tell repeaters apart better but allow fewer hops.",
            listOf("0" to "1 byte (up to 63 hops)", "1" to "2 bytes (up to 32 hops)", "2" to "3 bytes (up to 21 hops)")),
        RField("af", "Airtime factor", Kind.DECIMAL, "Higher waits longer between its own transmissions."),
        RField("multi.acks", "Extra delivery receipts", Kind.CHOICE, null, listOf("0" to "Off", "1" to "On")),
    )),
    RGroup("Forwarding", "How it repeats other radios' packets.", listOf(
        RField("repeat", "Repeat packets", Kind.SWITCH),
        RField("flood.max", "Most hops it forwards", Kind.NUMBER, "0 to 64. Floods that have come further stop here."),
        RField("flood.max.unscoped", "Most hops for packets without a region", Kind.NUMBER, "0 to 64."),
        RField("flood.max.advert", "Most hops for adverts", Kind.NUMBER, "0 to 64."),
        RField("loop.detect", "Loop detection", Kind.CHOICE, "Drops packets that have already passed through it.",
            listOf("off" to "Off", "minimal" to "Minimal", "moderate" to "Moderate", "strict" to "Strict")),
        RField("rxdelay", "RX delay", Kind.DECIMAL), RField("txdelay", "Flood send delay", Kind.DECIMAL, "0 to 2."),
        RField("direct.txdelay", "Direct send delay", Kind.DECIMAL, "0 to 2."),
        RField("int.thresh", "Busy channel threshold (dB)", Kind.NUMBER, "0 turns it off."),
        RField("cad", "Listen before talking", Kind.SWITCH), RField("radio.rxgain", "Boosted receive gain", Kind.SWITCH),
        RField("agc.reset.interval", "Gain reset every (seconds)", Kind.NUMBER),
    )),
    RGroup("Adverts", "How often it announces itself.", listOf(
        RField("advert.interval", "Nearby advert every (minutes)", Kind.NUMBER, "0 turns it off; otherwise 60 to 240. Not repeated by others."),
        RField("flood.advert.interval", "Mesh-wide advert every (hours)", Kind.NUMBER, "0 turns it off; otherwise 3 to 168."),
    )),
    RGroup("Access", "Passwords and room options. The admin password can't be read back, only replaced.", listOf(
        RField("guest.password", "Guest password", Kind.SECRET, "Blank lets anyone log in as a guest."),
        RField("allow.read.only", "Let guests read without posting", Kind.SWITCH, roomOnly = true),
    )),
    RGroup("Battery reading", "Corrects the voltage it reports, if a multimeter disagrees.", listOf(
        RField("adc.multiplier", "Voltage multiplier", Kind.DECIMAL, "0 uses the board's own value."),
    )),
)

@Composable
private fun RemoteSettings(
    mc: MeshCoreRadio, id: String, isRoom: Boolean,
    section: @Composable (title: String, subtitle: String?, content: @Composable () -> Unit) -> Unit,
    notify: (String, Boolean) -> Unit, myLocation: (() -> Pair<Double, Double>?)?, ask: (String, suspend () -> Unit) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val values = remember(id) { mutableStateMapOf<String, String>() }
    val missing = remember(id) { mutableStateMapOf<String, Boolean>() }
    var reading by remember(id) { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf(0f) }

    suspend fun read(g: RGroup) {
        val fields = g.fields.filter { !it.roomOnly || isRoom }
        fields.forEachIndexed { i, f ->
            reading = tr(g.title) + " · ${i + 1}/${fields.size}"; progress = (i + 1f) / fields.size
            val v = runCatching { mc.remoteGet(id, f.key) }.getOrNull()
            if (v == null) missing[f.key] = true else { values[f.key] = v; missing.remove(f.key) }
        }
        reading = null
    }
    reading?.let { r -> Column { Text(tr("Reading") + " $r", fontSize = 12.sp); LinearProgressIndicator(progress = { progress }, Modifier.fillMaxWidth()) } }

    GROUPS.forEach { g ->
        val fields = g.fields.filter { !it.roomOnly || isRoom }
        section(tr(g.title), tr(g.about)) {
            val loaded = fields.any { it.key in values }
            OutlinedButton(enabled = reading == null, onClick = { scope.launch { read(g) } }) { Text(tr(if (loaded) "Read again" else "Read from the radio")) }
            fields.filter { it.key in values }.forEach { f -> RemoteField(f, values[f.key]!!) { v ->
                scope.launch {
                    val cmd = when (f.key) {
                        "owner.info" -> "set owner.info ${v.replace("\n", "|")}"
                        else -> "set ${f.key} $v"
                    }
                    mc.remoteSet(id, cmd, tr(f.label)).fold({ values[f.key] = if (f.key == "owner.info") v.replace("\n", "|") else v; notify(it.take(80), true) },
                        { notify(it.message ?: tr("Didn't work"), false) })
                }
            } }
            val skipped = fields.filter { missing[it.key] == true }
            if (skipped.isNotEmpty()) Text(tr("No answer for") + ": " + skipped.joinToString { tr(it.label) } + ". " + tr("Its firmware may not have them, or an answer got lost."),
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (g.title == "Name and place" && myLocation != null && "lat" in values) TextButton(onClick = {
                myLocation()?.let { (a, b) ->
                    scope.launch {
                        mc.remoteSet(id, "set lat %.6f".format(java.util.Locale.US, a), tr("Latitude")).onSuccess { values["lat"] = "%.6f".format(java.util.Locale.US, a) }
                        mc.remoteSet(id, "set lon %.6f".format(java.util.Locale.US, b), tr("Longitude")).fold({ values["lon"] = "%.6f".format(java.util.Locale.US, b); notify(tr("Position saved"), true) },
                            { notify(it.message ?: tr("Didn't work"), false) })
                    }
                } ?: notify(tr("This device doesn't know where it is yet"), false)
            }) { Text(tr("Put it where I am now")) }
            if (g.title == "On the air" && "radio" in values) {
                var open by remember { mutableStateOf(false) }
                androidx.compose.foundation.layout.Box {
                    TextButton(onClick = { open = true }) { Text(tr("Fill in a preset…")) }
                    DropdownMenu(open, { open = false }) {
                        MeshCorePresets.CURRENT.forEach { p ->
                            DropdownMenuItem(text = { Text(p.name) }, onClick = {
                                open = false
                                val r = "%.3f,%s,%d,%d".format(java.util.Locale.US, p.frequencyMHz, fmtKhz(p.bandwidthKhz), p.spreadingFactor, p.codingRate)
                                ask(tr("Set the remote radio to the %s preset? It needs a restart to use it, and must match the rest of the mesh.").format(p.name)) {
                                    mc.remoteSet(id, "set radio $r", tr("Radio")).getOrThrow(); values["radio"] = r
                                    p.pathHashBytes?.let { b -> mc.remoteSet(id, "set path.hash.mode ${b - 1}", tr("Path hash size")).getOrThrow(); values["path.hash.mode"] = "${b - 1}" }
                                    notify(tr("Saved. Restart it to use the new radio settings."), true)
                                }
                            })
                        }
                    }
                }
            }
            if (g.title == "Access") {
                var pw by remember { mutableStateOf("") }
                Line {
                    OutlinedTextField(pw, { pw = it.take(15) }, Modifier.widthIn(max = 260.dp), singleLine = true, label = { Text(tr("New admin password")) },
                        visualTransformation = PasswordVisualTransformation())
                    OutlinedButton(enabled = pw.isNotEmpty(), onClick = {
                        val p = pw
                        ask(tr("Change the admin password? Saved logins with the old one stop working.")) {
                            mc.remoteSet(id, "password $p", tr("Admin password")).getOrThrow(); pw = ""; notify(tr("Admin password changed"), true)
                        }
                    }) { Text(tr("Change")) }
                }
            }
            if (g.title == "Adverts") Line {
                OutlinedButton(onClick = { scope.launch { mc.remoteSet(id, "advert.zerohop", tr("Advert")).fold({ notify(tr("Nearby advert sent"), true) }, { notify(it.message ?: "", false) }) } }) { Text(tr("Nearby advert now")) }
                OutlinedButton(onClick = { scope.launch { mc.remoteSet(id, "advert", tr("Advert")).fold({ notify(tr("Mesh-wide advert sent"), true) }, { notify(it.message ?: "", false) }) } }) { Text(tr("Mesh-wide advert now")) }
            }
        }
    }

    section(tr("Clock, power and restarts"), tr("Its clock matters for adverts and replay protection; it can only move forward.")) {
        var clock by remember(id) { mutableStateOf<String?>(null) }
        var saving by remember(id) { mutableStateOf<String?>(null) }
        clock?.let { Text(tr("Its clock") + ": $it", fontSize = 13.sp) }
        saving?.let { Text(tr("Power saving") + ": $it", fontSize = 13.sp) }
        Line {
            OutlinedButton(onClick = { scope.launch { clock = runCatching { mc.remoteAsk(id, "clock") }.getOrNull() ?: tr("no answer") } }) { Text(tr("Read its clock")) }
            OutlinedButton(onClick = { scope.launch { mc.remoteSet(id, "clock sync", tr("Clock")).fold({ clock = it.removePrefix("OK - clock set:").trim(); notify(tr("Clock set"), true) }, { notify(it.message ?: "", false) }) } }) { Text(tr("Set it to this device's time")) }
        }
        Line {
            OutlinedButton(onClick = { scope.launch { saving = runCatching { mc.remoteAsk(id, "powersaving") }.getOrNull()?.trim() ?: tr("no answer") } }) { Text(tr("Is power saving on?")) }
            OutlinedButton(onClick = { scope.launch { mc.remoteSet(id, "powersaving on", tr("Power saving")).fold({ saving = it; notify(it, true) }, { notify(it.message ?: "", false) }) } }) { Text(tr("Turn power saving on")) }
            OutlinedButton(onClick = { scope.launch { mc.remoteSet(id, "powersaving off", tr("Power saving")).fold({ saving = it; notify(tr("Power saving off"), true) }, { notify(it.message ?: "", false) }) } }) { Text(tr("Off")) }
        }
        Line {
            OutlinedButton(onClick = { scope.launch { mc.remoteSet(id, "clear stats", tr("Statistics")).fold({ notify(tr("Statistics cleared"), true) }, { notify(it.message ?: "", false) }) } }) { Text(tr("Clear its statistics")) }
            OutlinedButton(onClick = { ask(tr("Restart it? It's off the air for a few seconds.")) { runCatching { mc.remoteCli(id, "reboot") }; notify(tr("Restart sent"), true) } }) { Text(tr("Restart")) }
        }
    }

    section(tr("Identity"), tr("Replaces who this node is. Others must add it again, and the old key is gone unless you saved it.")) {
        var key by remember { mutableStateOf("") }
        OutlinedTextField(key, { key = it.filter { c -> c.isLetterOrDigit() }.take(128) }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text(tr("Private key to load (128 hex characters)")) })
        val ok = key.length == 128 && key.all { it in "0123456789abcdefABCDEF" }
        OutlinedButton(enabled = ok, onClick = {
            ask(tr("Load this identity onto the remote node? It takes effect after a restart.")) {
                mc.remoteSet(id, "set prv.key ${key.lowercase()}", tr("Identity")).getOrThrow(); key = ""; notify(tr("Saved. Restart it to use the new identity."), true)
            }
        }) { Text(tr("Load key")) }
    }
}

@Composable
private fun RemoteField(f: RField, value: String, save: (String) -> Unit) {
    when (f.kind) {
        Kind.SWITCH -> {
            val on = value.equals("on", true) || value == "1"
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text(tr(f.label)); f.help?.let { Text(tr(it), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
                Switch(on, { save(if (it) "on" else "off") })
            }
        }
        Kind.CHOICE -> Column {
            Pick(tr(f.label), f.choices.map { it.first to tr(it.second) }, value.trim()) { save(it) }
            f.help?.let { Text(tr(it), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        else -> {
            val initial = if (f.key == "owner.info") value.replace("|", "\n") else value
            var t by remember(value) { mutableStateOf(initial) }
            Column {
                Line {
                    OutlinedTextField(t, { t = it }, Modifier.widthIn(min = 160.dp, max = 360.dp), singleLine = f.key != "owner.info", label = { Text(tr(f.label)) },
                        visualTransformation = if (f.kind == Kind.SECRET) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
                        keyboardOptions = KeyboardOptions(keyboardType = when (f.kind) { Kind.NUMBER -> KeyboardType.Number; Kind.DECIMAL -> KeyboardType.Decimal; else -> KeyboardType.Text }))
                    OutlinedButton(enabled = t != initial && valid(f, t), onClick = { save(if (f.kind == Kind.DECIMAL) t.trim().replace(',', '.') else t.trim()) }) { Text(tr("Save")) }
                }
                f.help?.let { Text(tr(it), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
}

private fun valid(f: RField, t: String): Boolean = when (f.kind) {
    Kind.NUMBER -> t.trim().toIntOrNull() != null
    Kind.DECIMAL -> t.trim().replace(',', '.').toDoubleOrNull() != null
    Kind.TEXT -> if (f.key == "name") t.isNotBlank() && t.none { it in MC.NAME_FORBIDDEN } && t.toByteArray().size <= 31
        else if (f.key == "radio") t.split(',').size == 4 && t.split(',').all { it.trim().toDoubleOrNull() != null } else true
    else -> true
}

/** The regions a repeater forwards: those it floods, those it refuses, its home and the default for its own packets. */
@Composable
private fun RemoteRegions(
    mc: MeshCoreRadio, id: String,
    section: @Composable (title: String, subtitle: String?, content: @Composable () -> Unit) -> Unit,
    notify: (String, Boolean) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val allowed = remember(id) { mutableStateListOf<String>() }
    val denied = remember(id) { mutableStateListOf<String>() }
    var home by remember(id) { mutableStateOf<String?>(null) }
    var def by remember(id) { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var dirty by remember(id) { mutableStateOf(false) }
    suspend fun load() {
        busy = true
        runCatching {
            allowed.clear(); allowed.addAll(MC.parseRegionNames(mc.remoteAsk(id, "region list allowed") ?: ""))
            denied.clear(); denied.addAll(MC.parseRegionNames(mc.remoteAsk(id, "region list denied") ?: ""))
            home = mc.remoteAsk(id, "region home")?.substringAfter("home is")?.trim()
            def = mc.remoteAsk(id, "region default")?.substringAfter("default scope is")?.trim()
        }.onFailure { notify(it.message ?: tr("Didn't work"), false) }
        busy = false
    }
    suspend fun run(cmd: String, what: String) {
        mc.remoteSet(id, cmd, what).fold({ dirty = true; load() }, { notify(it.message ?: tr("Didn't work"), false) })
    }
    section(tr("Regions"), tr("Packets marked with a region are only repeated by repeaters that allow it. Changes stay in memory until you save them on the radio.")) {
        Line {
            OutlinedButton(enabled = !busy, onClick = { scope.launch { load() } }) { Text(tr(if (busy) "Asking…" else "Read its regions")) }
            if (dirty) Button(onClick = { scope.launch { mc.remoteSet(id, "region save", tr("Regions")).fold({ dirty = false; notify(tr("Regions saved on the radio"), true) }, { notify(it.message ?: "", false) }) } }) { Text(tr("Save on the radio")) }
        }
        home?.let { Text(tr("Home region") + ": $it", fontSize = 13.sp) }
        def?.let { Text(tr("Default for its own packets") + ": $it", fontSize = 13.sp) }
        (allowed.map { it to true } + denied.map { it to false }).forEach { (name, on) ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(name, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                Text(tr(if (on) "repeats" else "refuses"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Switch(on, { v -> scope.launch { run("region ${if (v) "allowf" else "denyf"} $name", tr("Region")) } }, Modifier.padding(start = 8.dp))
                if (name != "*") {
                    TextButton(onClick = { scope.launch { run("region home $name", tr("Home region")) } }) { Text(tr("Home")) }
                    TextButton(onClick = { scope.launch { run("region remove $name", tr("Region")) } }) { Text(tr("Remove")) }
                }
            }
        }
        var add by remember { mutableStateOf("") }
        Line {
            OutlinedTextField(add, { add = it.trim().take(30) }, Modifier.widthIn(max = 220.dp), singleLine = true, label = { Text(tr("Add a region")) }, placeholder = { Text("#twincities") })
            OutlinedButton(enabled = add.isNotBlank() && !add.contains(' '), onClick = { val n = add; add = ""; scope.launch { run("region put $n", tr("Region")) } }) { Text(tr("Add")) }
            OutlinedButton(enabled = add.isNotBlank() && !add.contains(' '), onClick = { val n = add; add = ""; scope.launch { run("region default $n", tr("Default region")) } }) { Text(tr("Make it the default")) }
            TextButton(onClick = { scope.launch { run("region default <null>", tr("Default region")) } }) { Text(tr("No default")) }
        }
    }
}

private fun fmtKhz(k: Double) = if (k % 1.0 == 0.0) k.toInt().toString() else k.toString()
private fun rdur(sec: Long): String = when {
    sec < 3600 -> "${sec / 60} min"
    sec < 86_400 -> "%d h %d min".format(sec / 3600, sec % 3600 / 60)
    else -> "%d d %d h".format(sec / 86_400, sec % 86_400 / 3600)
}
private fun ago(sec: Long): String = tr("%s ago").format(when {
    sec < 90 -> "$sec s"
    sec < 5400 -> "${sec / 60} min"
    sec < 172_800 -> "${sec / 3600} h"
    else -> "${sec / 86_400} d"
})
