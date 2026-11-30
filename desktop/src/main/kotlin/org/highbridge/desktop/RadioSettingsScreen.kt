// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Router
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.highbridge.core.protocol.MeshCorePresets
import org.highbridge.core.protocol.MeshtasticLoRaConfig
import org.highbridge.core.protocol.MeshtasticModemPreset
import org.highbridge.core.protocol.MeshtasticRegion
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.protocol.meshcore.MeshCoreRadio
import org.highbridge.protocol.meshtastic.MeshtasticRadio
import org.meshtastic.proto.AdminMessage
import org.meshtastic.proto.Config
import org.meshtastic.proto.ModuleConfig
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

/** A confirmation to show before something that can't be undone. */
private data class Confirm(val question: String, val action: suspend () -> Result<*>)

/**
 * Settings stored on a connected radio. [target] is another Meshtastic node to administer over the mesh
 * (remote admin), or null for your own radio.
 */
@Composable
fun RadioSettingsScreen(hub: Hub, protocol: ProtocolType, target: String? = null, onBack: () -> Unit) {
    val radios by hub.radios.collectAsState()
    val reconnecting by hub.reconnecting.collectAsState()
    val radio = radios[protocol]
    val scope = rememberCoroutineScope()
    var results by remember { mutableStateOf<List<Pair<Boolean, String>>>(emptyList()) }
    var confirm by remember { mutableStateOf<Confirm?>(null) }
    fun done(r: Result<*>, what: String, restarts: Boolean = true) {
        results = listOf(r.fold({ true to (what + if (restarts) " saved. The radio may restart to apply it; Highbridge reconnects by itself." else "") },
            { false to "$what: ${it.message ?: "didn't work"}" }))
    }
    fun launch(block: suspend () -> Unit) { scope.launch { runCatching { block() }.onFailure { results = listOf(false to (it.message ?: "Something went wrong")) } } }

    Column(Modifier.fillMaxSize()) {
        ScreenTitle(if (target != null) "Remote admin · $target" else "${Hub.label(protocol)} radio settings",
            if (target != null) "Settings of another node, changed over the mesh" else "Stored on the radio itself") {
            OutlinedButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null); Spacer(Modifier.width(6.dp)); Text("Back") }
        }
        if (radio == null) {
            EmptyState(androidx.compose.material.icons.Icons.Filled.Router, if (protocol in reconnecting) "Reconnecting…" else "Not connected",
                if (protocol in reconnecting) "The radio is restarting to apply a change. Highbridge reconnects by itself in a few seconds."
                else "Connect your ${Hub.label(protocol)} radio on the Radios screen to change its settings.")
            return
        }
        ScrollPage {
            if (results.isNotEmpty()) ResultLines(results)
            when (radio) {
                is MeshtasticRadio -> MeshtasticSettings(hub, radio, target, ::launch, ::done) { confirm = it }
                is MeshCoreRadio -> MeshCoreSettings(hub, radio, ::launch, ::done, { results = it }) { confirm = it }
                else -> Text("This radio has no settings to change here.")
            }
        }
    }
    confirm?.let { c ->
        AlertDialog(onDismissRequest = { confirm = null }, title = { Text("Are you sure?") }, text = { Text(c.question) },
            confirmButton = { TextButton(onClick = { confirm = null; launch { done(c.action(), "Done", restarts = false) } }) { Text("Yes") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } })
    }
}

// ---------- Small form pieces ----------

@Composable
fun Toggle(label: String, value: Boolean, help: String? = null, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label)
            help?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Switch(value, onChange)
    }
}

@Composable
fun NumField(label: String, value: String, modifier: Modifier = Modifier.width(280.dp), onChange: (String) -> Unit) {
    OutlinedTextField(value, { v -> onChange(v.filter { it.isDigit() }.take(9)) }, modifier, label = { Text(label) }, singleLine = true)
}

private fun nice(e: Enum<*>) = e.name.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }

@Composable
private fun <E : Enum<E>> EnumPicker(label: String, value: E, options: List<E>, onPick: (E) -> Unit) {
    Picker(label, options.filter { !it.name.startsWith("UNRECOGNIZED") && !it.name.contains("DEPRECATED") && it.name != "REPEATER" && it.name != "ROUTER_CLIENT" }
        .map { it to nice(it) }, value, onPick = onPick)
}

@Composable
private fun Hint(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

private fun roleHelp(r: Config.DeviceConfig.Role): String = when (r.name) {
    "CLIENT" -> "Normal: sends, receives and relays. Right for most people."
    "CLIENT_MUTE" -> "Sends and receives but never relays. Good in crowded places."
    "CLIENT_HIDDEN" -> "Only talks when needed; hidden from others' node lists."
    "TRACKER" -> "Sends its GPS position often. For a tracker with no phone."
    "SENSOR" -> "Sends sensor readings often."
    "TAK", "TAK_TRACKER" -> "Tuned for ATAK users."
    "LOST_AND_FOUND" -> "Broadcasts its location to help find a lost radio."
    "ROUTER" -> "Always relays first. Only for well-placed, always-on infrastructure."
    "ROUTER_LATE" -> "Relays only when others didn't. For infrastructure filling gaps."
    "CLIENT_BASE" -> "A home base that relays your own nodes' traffic first."
    else -> ""
}

fun saveFile(title: String, name: String): File? {
    val d = FileDialog(null as Frame?, title, FileDialog.SAVE).apply { file = name; isVisible = true }
    return d.file?.let { File(d.directory, it) }
}

fun openFile(title: String, pattern: String = "*.*"): File? {
    val d = FileDialog(null as Frame?, title, FileDialog.LOAD).apply { file = pattern; isVisible = true }
    return d.file?.let { File(d.directory, it) }
}

// ---------- Meshtastic ----------

@Composable
private fun MeshtasticSettings(
    hub: Hub, mt: MeshtasticRadio, target: String?,
    launch: (suspend () -> Unit) -> Unit, done: (Result<*>, String, Boolean) -> Unit, ask: (Confirm) -> Unit,
) {
    val local by mt.settings.collectAsState()
    val remote by mt.remoteSettings.collectAsState()
    val s = if (target == null) local else remote[target] ?: MeshtasticRadio.Settings()
    LaunchedEffect(target) { if (target != null) mt.requestRemoteSettings(target) }
    suspend fun cfg(c: Config) = mt.setConfig(c, target)
    suspend fun mod(m: ModuleConfig) = mt.setModule(m, target)

    if (target != null) SectionCard("Remote admin") {
        Hint("Settings arrive one section at a time over the mesh and can take a minute. This only works if that node lists your radio's public key as an admin key (its Security settings) or still uses a legacy \"admin\" channel.")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = { launch { mt.requestRemoteSettings(target) } }) { Text("Fetch again") }
            OutlinedButton(onClick = { ask(Confirm("Restart node $target?") { mt.remoteAction(target, AdminMessage(reboot_seconds = 5)) }) }) { Text("Restart it") }
        }
    }
    if (s.device == null && s.lora == null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.width(10.dp))
            Text(if (target == null) "Waiting for the radio to send its settings…" else "Waiting for the node to answer…")
        }
    }

    // LoRa
    s.lora?.let { l ->
        SectionCard("LoRa", "Region, preset, hops and power. Everyone on a mesh must use the same region and preset. Saint Paul uses Medium Fast.") {
            var region by remember(l) { mutableStateOf(MeshtasticRegion.fromCode(l.region.value) ?: MeshtasticRegion.UNSET) }
            var preset by remember(l) { mutableStateOf(MeshtasticModemPreset.fromCode(l.modem_preset.value) ?: MeshtasticModemPreset.LONG_FAST) }
            var hops by remember(l) { mutableStateOf(l.hop_limit.coerceIn(0, 7)) }
            var power by remember(l) { mutableStateOf(l.tx_power.coerceAtLeast(0).toString()) }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Picker("Region", MeshtasticRegion.entries.filter { it != MeshtasticRegion.UNSET }.map { it to it.label }, region) { region = it }
                Picker("Preset", MeshtasticModemPreset.entries.map { it to it.label }, preset) { preset = it }
                Picker("Hops", (0..7).map { it to "$it" }, hops) { hops = it }
            }
            NumField("Transmit power, dBm (0 = region maximum, ${region.powerLimitDbm})", power) { power = it }
            if (!l.use_preset) Hint("This radio uses custom LoRa settings. Saving switches it back to a preset.")
            Button(enabled = region != MeshtasticRegion.UNSET, onClick = {
                launch {
                    val r = if (target == null) mt.applyLoRa(MeshtasticLoRaConfig(region, preset, hops, power.toIntOrNull() ?: 0))
                    else cfg(Config(lora = l.copy(use_preset = true, region = Config.LoRaConfig.RegionCode.fromValue(region.code) ?: l.region,
                        modem_preset = Config.LoRaConfig.ModemPreset.fromValue(preset.code) ?: l.modem_preset, hop_limit = hops,
                        tx_power = minOf(power.toIntOrNull() ?: 0, region.powerLimitDbm))))
                    done(r, "LoRa", true)
                }
            }) { Text("Save LoRa") }
        }
    }

    s.device?.let { d ->
        SectionCard("Device") {
            var role by remember(d) { mutableStateOf(d.role) }
            var rebroadcast by remember(d) { mutableStateOf(d.rebroadcast_mode) }
            var nodeInfo by remember(d) { mutableStateOf(d.node_info_broadcast_secs.toString()) }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                EnumPicker("Role", role, Config.DeviceConfig.Role.entries) { role = it }
                EnumPicker("Rebroadcast", rebroadcast, Config.DeviceConfig.RebroadcastMode.entries) { rebroadcast = it }
            }
            Hint(roleHelp(role))
            NumField("Node info every (seconds)", nodeInfo) { nodeInfo = it }
            Button(onClick = { launch { done(cfg(Config(device = d.copy(role = role, rebroadcast_mode = rebroadcast,
                node_info_broadcast_secs = nodeInfo.toIntOrNull() ?: d.node_info_broadcast_secs))), "Device", true) } }) { Text("Save device") }
        }
    }

    s.position?.let { p ->
        SectionCard("Position") {
            var every by remember(p) { mutableStateOf(p.position_broadcast_secs.toString()) }
            var smart by remember(p) { mutableStateOf(p.position_broadcast_smart_enabled) }
            var fixed by remember(p) { mutableStateOf(p.fixed_position) }
            var gps by remember(p) { mutableStateOf(p.gps_mode) }
            NumField("Broadcast every (seconds)", every) { every = it }
            Toggle("Smart position", smart, "Sends more often when moving") { smart = it }
            Toggle("Fixed position", fixed, "Uses the spot stored on the radio. Good for nodes on a roof.") { fixed = it }
            EnumPicker("GPS", gps, Config.PositionConfig.GpsMode.entries) { gps = it }
            Button(onClick = { launch { done(cfg(Config(position = p.copy(position_broadcast_secs = every.toIntOrNull() ?: p.position_broadcast_secs,
                position_broadcast_smart_enabled = smart, fixed_position = fixed, gps_mode = gps))), "Position", true) } }) { Text("Save position") }
        }
    }

    s.power?.let { p ->
        SectionCard("Power") {
            var saving by remember(p) { mutableStateOf(p.is_power_saving) }
            var shutdownAfter by remember(p) { mutableStateOf(p.on_battery_shutdown_after_secs.toString()) }
            Toggle("Power saving", saving, "Sleeps between messages. Best for solar nodes you don't use over Bluetooth.") { saving = it }
            NumField("Shut down after on battery (seconds, 0 = never)", shutdownAfter) { shutdownAfter = it }
            Button(onClick = { launch { done(cfg(Config(power = p.copy(is_power_saving = saving,
                on_battery_shutdown_after_secs = shutdownAfter.toIntOrNull() ?: p.on_battery_shutdown_after_secs))), "Power", true) } }) { Text("Save power") }
        }
    }

    s.network?.let { n ->
        SectionCard("Wi-Fi", "For ESP32 radios. On Wi-Fi, the radio can be reached at its IP address (Radios › Wi-Fi / network). Bluetooth turns off while Wi-Fi is on.") {
            var on by remember(n) { mutableStateOf(n.wifi_enabled) }
            var ssid by remember(n) { mutableStateOf(n.wifi_ssid) }
            var psk by remember(n) { mutableStateOf(n.wifi_psk) }
            var ntp by remember(n) { mutableStateOf(n.ntp_server) }
            Toggle("Wi-Fi on", on) { on = it }
            OutlinedTextField(ssid, { ssid = it }, Modifier.width(360.dp), label = { Text("Network name (SSID)") }, singleLine = true)
            OutlinedTextField(psk, { psk = it }, Modifier.width(360.dp), label = { Text("Wi-Fi password") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
            OutlinedTextField(ntp, { ntp = it }, Modifier.width(360.dp), label = { Text("Time server (NTP)") }, singleLine = true)
            Button(onClick = { launch { done(cfg(Config(network = n.copy(wifi_enabled = on, wifi_ssid = ssid.trim(), wifi_psk = psk, ntp_server = ntp.trim()))), "Wi-Fi", true) } }) { Text("Save Wi-Fi") }
        }
    }

    s.display?.let { d ->
        SectionCard("Screen") {
            var on by remember(d) { mutableStateOf(d.screen_on_secs.toString()) }
            var carousel by remember(d) { mutableStateOf(d.auto_screen_carousel_secs.toString()) }
            var flip by remember(d) { mutableStateOf(d.flip_screen) }
            var units by remember(d) { mutableStateOf(d.units) }
            var h12 by remember(d) { mutableStateOf(d.use_12h_clock) }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NumField("Screen on for (seconds)", on, Modifier.width(220.dp)) { on = it }
                NumField("Flip pages every (seconds, 0 = off)", carousel, Modifier.width(260.dp)) { carousel = it }
            }
            EnumPicker("Units", units, Config.DisplayConfig.DisplayUnits.entries) { units = it }
            Toggle("Flip the screen upside down", flip) { flip = it }
            Toggle("12-hour clock", h12) { h12 = it }
            Button(onClick = { launch { done(cfg(Config(display = d.copy(screen_on_secs = on.toIntOrNull() ?: d.screen_on_secs,
                auto_screen_carousel_secs = carousel.toIntOrNull() ?: d.auto_screen_carousel_secs, flip_screen = flip, units = units, use_12h_clock = h12))), "Screen", true) } }) { Text("Save screen") }
        }
    }

    s.bluetooth?.let { b ->
        SectionCard("Bluetooth") {
            var on by remember(b) { mutableStateOf(b.enabled) }
            var mode by remember(b) { mutableStateOf(b.mode) }
            var pin by remember(b) { mutableStateOf(b.fixed_pin.takeIf { it > 0 }?.toString() ?: "") }
            Toggle("Bluetooth on", on, "If you turn it off, you'll need USB or Wi-Fi to reach the radio.") { on = it }
            EnumPicker("Pairing", mode, Config.BluetoothConfig.PairingMode.entries) { mode = it }
            if (mode == Config.BluetoothConfig.PairingMode.FIXED_PIN) NumField("Fixed PIN (6 digits)", pin) { pin = it.take(6) }
            Button(onClick = { launch { done(cfg(Config(bluetooth = b.copy(enabled = on, mode = mode, fixed_pin = pin.toIntOrNull() ?: b.fixed_pin))), "Bluetooth", true) } }) { Text("Save Bluetooth") }
        }
    }

    s.mqtt?.let { m ->
        SectionCard("MQTT", "Links the radio to an internet server. With \"Use this computer's internet\", Highbridge carries the traffic so the radio doesn't need Wi-Fi.") {
            var on by remember(m) { mutableStateOf(m.enabled) }
            var addr by remember(m) { mutableStateOf(m.address) }
            var user by remember(m) { mutableStateOf(m.username) }
            var pass by remember(m) { mutableStateOf(m.password) }
            var root by remember(m) { mutableStateOf(m.root) }
            var enc by remember(m) { mutableStateOf(m.encryption_enabled) }
            var json by remember(m) { mutableStateOf(m.json_enabled) }
            var tls by remember(m) { mutableStateOf(m.tls_enabled) }
            var proxy by remember(m) { mutableStateOf(m.proxy_to_client_enabled) }
            var mapRep by remember(m) { mutableStateOf(m.map_reporting_enabled) }
            Toggle("MQTT on", on) { on = it }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(addr, { addr = it }, Modifier.width(300.dp), label = { Text("Server (blank = mqtt.meshtastic.org)") }, singleLine = true)
                OutlinedTextField(root, { root = it }, Modifier.width(200.dp), label = { Text("Root topic") }, singleLine = true)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(user, { user = it }, Modifier.width(200.dp), label = { Text("Username") }, singleLine = true)
                OutlinedTextField(pass, { pass = it }, Modifier.width(200.dp), label = { Text("Password") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
            }
            Toggle("Encrypted uplink", enc) { enc = it }
            Toggle("Also publish JSON", json) { json = it }
            Toggle("TLS", tls) { tls = it }
            Toggle("Use this computer's internet (client proxy)", proxy) { proxy = it }
            Toggle("Report to the public map", mapRep) { mapRep = it }
            Button(onClick = { launch {
                val r = mod(ModuleConfig(mqtt = m.copy(enabled = on, address = addr.trim(), username = user.trim(), password = pass, root = root.trim(),
                    encryption_enabled = enc, json_enabled = json, tls_enabled = tls, proxy_to_client_enabled = proxy, map_reporting_enabled = mapRep)))
                if (target == null) mt.refreshMqttProxy()
                done(r, "MQTT", true)
            } }) { Text("Save MQTT") }
        }
    }

    s.telemetry?.let { t ->
        SectionCard("Telemetry") {
            var dev by remember(t) { mutableStateOf(t.device_update_interval.toString()) }
            var envOn by remember(t) { mutableStateOf(t.environment_measurement_enabled) }
            var env by remember(t) { mutableStateOf(t.environment_update_interval.toString()) }
            var powOn by remember(t) { mutableStateOf(t.power_measurement_enabled) }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NumField("Device readings every (seconds)", dev, Modifier.width(260.dp)) { dev = it }
                NumField("Environment every (seconds)", env, Modifier.width(260.dp)) { env = it }
            }
            Toggle("Environment sensors", envOn, "Temperature, humidity and pressure, if the radio has a sensor") { envOn = it }
            Toggle("Power sensors", powOn) { powOn = it }
            Button(onClick = { launch { done(mod(ModuleConfig(telemetry = t.copy(device_update_interval = dev.toIntOrNull() ?: t.device_update_interval,
                environment_measurement_enabled = envOn, environment_update_interval = env.toIntOrNull() ?: t.environment_update_interval,
                power_measurement_enabled = powOn))), "Telemetry", true) } }) { Text("Save telemetry") }
        }
    }

    SectionCard("Other modules", "Each switch saves right away.") {
        s.neighborInfo?.let { n -> Toggle("Neighbor info", n.enabled, "Shares which radios it hears") { v -> launch { done(mod(ModuleConfig(neighbor_info = n.copy(enabled = v, update_interval = maxOf(n.update_interval, 14400)))), "Neighbor info", true) } } }
        s.storeForward?.let { f -> Toggle("Store and forward server", f.enabled, "Keeps messages for radios that were away. Needs a board with PSRAM.") { v -> launch { done(mod(ModuleConfig(store_forward = f.copy(enabled = v))), "Store and forward", true) } } }
        s.rangeTest?.let { r -> Toggle("Range test", r.enabled) { v -> launch { done(mod(ModuleConfig(range_test = r.copy(enabled = v))), "Range test", true) } } }
        s.externalNotification?.let { e -> Toggle("External notification", e.enabled, "Buzzer or LED when a message arrives") { v -> launch { done(mod(ModuleConfig(external_notification = e.copy(enabled = v, alert_message = v || e.alert_message))), "External notification", true) } } }
        s.detectionSensor?.let { d -> Toggle("Detection sensor", d.enabled) { v -> launch { done(mod(ModuleConfig(detection_sensor = d.copy(enabled = v))), "Detection sensor", true) } } }
        s.paxcounter?.let { p -> Toggle("Paxcounter", p.enabled, "Counts nearby phones") { v -> launch { done(mod(ModuleConfig(paxcounter = p.copy(enabled = v))), "Paxcounter", true) } } }
        s.serial?.let { m -> Toggle("Serial module", m.enabled, "Text over the radio's serial pins") { v -> launch { done(mod(ModuleConfig(serial = m.copy(enabled = v))), "Serial", true) } } }
        s.audio?.let { m -> Toggle("Audio", m.codec2_enabled, "Codec2 voice on boards that support it") { v -> launch { done(mod(ModuleConfig(audio = m.copy(codec2_enabled = v))), "Audio", true) } } }
        s.remoteHardware?.let { m -> Toggle("Remote hardware", m.enabled, "Control the radio's pins over the mesh") { v -> launch { done(mod(ModuleConfig(remote_hardware = m.copy(enabled = v))), "Remote hardware", true) } } }
        s.ambientLighting?.let { m -> Toggle("Ambient lighting LED", m.led_state) { v -> launch { done(mod(ModuleConfig(ambient_lighting = m.copy(led_state = v))), "Ambient lighting", true) } } }
        s.tak?.let { m ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                EnumPicker("TAK team", m.team, org.meshtastic.proto.Team.entries) { v -> launch { done(mod(ModuleConfig(tak = m.copy(team = v))), "TAK", true) } }
                EnumPicker("TAK role", m.role, org.meshtastic.proto.MemberRole.entries) { v -> launch { done(mod(ModuleConfig(tak = m.copy(role = v))), "TAK", true) } }
            }
        }
        s.trafficManagement?.let { m ->
            var minPos by remember(m) { mutableStateOf(m.position_min_interval_secs.toString()) }
            var window by remember(m) { mutableStateOf(m.rate_limit_window_secs.toString()) }
            var maxPk by remember(m) { mutableStateOf(m.rate_limit_max_packets.toString()) }
            var unknown by remember(m) { mutableStateOf(m.unknown_packet_threshold.toString()) }
            Text("Traffic management (for routers; 0 turns a rule off)", fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NumField("Drop repeat positions sooner than (s)", minPos, Modifier.width(270.dp)) { minPos = it }
                NumField("Rate limit window (s)", window, Modifier.width(200.dp)) { window = it }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NumField("Most packets per node per window (max 60)", maxPk, Modifier.width(300.dp)) { maxPk = it }
                NumField("Unreadable packets per 5 min (max 60)", unknown, Modifier.width(280.dp)) { unknown = it }
            }
            OutlinedButton(onClick = { launch { done(mod(ModuleConfig(traffic_management = m.copy(position_min_interval_secs = minPos.toIntOrNull() ?: 0,
                rate_limit_window_secs = window.toIntOrNull() ?: 0, rate_limit_max_packets = (maxPk.toIntOrNull() ?: 0).coerceAtMost(60),
                unknown_packet_threshold = (unknown.toIntOrNull() ?: 0).coerceAtMost(60)))), "Traffic management", true) } }) { Text("Save traffic management") }
        }
    }

    if (target == null) SectionCard("Canned messages and ringtone", "For radios with buttons or a buzzer.") {
        var canned by remember { mutableStateOf("") }
        OutlinedTextField(canned, { canned = it.take(200) }, Modifier.fillMaxWidth(), label = { Text("Canned messages, separated with |") }, singleLine = true)
        OutlinedButton(enabled = canned.isNotBlank(), onClick = { launch { done(mt.setCannedMessages(canned), "Canned messages", false) } }) { Text("Save canned messages") }
        var tune by remember { mutableStateOf("") }
        OutlinedTextField(tune, { tune = it.take(230) }, Modifier.fillMaxWidth(), label = { Text("Ringtone (RTTTL), e.g. 24:d=32,o=5,b=565:f6,p,f6,4p,p,f6,p,f6,2p") }, singleLine = true)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(enabled = tune.contains(':'), onClick = { launch { done(mt.setRingtone(tune.trim()), "Ringtone", false) } }) { Text("Save ringtone") }
            OutlinedButton(onClick = { launch { done(mt.playRingtone(), "Played", false) } }) { Text("Play on the radio") }
        }
    }

    s.security?.let { sec ->
        SectionCard("Security", "Direct messages are end-to-end encrypted with the radio's keys on firmware 2.5 and later.") {
            SelectionContainer { Text("Public key: " + sec.public_key.base64(), fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
            Toggle("Managed mode", sec.is_managed, "Only admins can change settings, over the mesh") { v -> launch { done(cfg(Config(security = sec.copy(is_managed = v))), "Security", true) } }
            Toggle("Legacy admin channel", sec.admin_channel_enabled) { v -> launch { done(cfg(Config(security = sec.copy(admin_channel_enabled = v))), "Security", true) } }
        }
    }

    if (target == null) {
        SectionCard("Back up or copy this radio", "Saves every setting as a .cfg profile, the same format the official Meshtastic apps use. It can include keys, so keep it private.") {
            var withSecurity by remember { mutableStateOf(false) }
            Toggle("Also import security keys from the file", withSecurity) { withSecurity = it }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = {
                    val f = saveFile("Save radio profile", "meshtastic-profile.cfg") ?: return@OutlinedButton
                    val me = mt.discoveredNodes.value.firstOrNull { it.id == mt.myNodeId.value }
                    done(runCatching { f.writeBytes(mt.exportProfile(me?.longName, me?.shortName)) }, "Profile saved to ${f.name}", false)
                }) { Text("Export profile") }
                OutlinedButton(onClick = {
                    val f = openFile("Choose a Meshtastic profile", "*.cfg") ?: return@OutlinedButton
                    launch { done(mt.importProfile(f.readBytes(), keepSecurity = !withSecurity).map { "Wrote $it sections" }, "Profile", true) }
                }) { Text("Import profile") }
            }
        }
        SectionCard("Licensed (ham) mode", "For licensed amateur operators. Uses your call sign as the node name and turns off encryption, as amateur rules don't allow encrypted traffic. Anyone can then read your messages.") {
            var call by remember { mutableStateOf(hub.store.settings.value.aprsCall) }
            var power by remember { mutableStateOf("30") }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(call, { call = it.uppercase().take(8) }, Modifier.width(200.dp), label = { Text("Call sign") }, singleLine = true)
                NumField("Transmit power (dBm)", power, Modifier.width(200.dp)) { power = it }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(enabled = call.length >= 3, onClick = { ask(Confirm("Switch to licensed mode as $call? Encryption is turned off.") { mt.setHamMode(call, power.toIntOrNull() ?: 30) }) }) { Text("Turn on licensed mode") }
                if (mt.isLicensed) OutlinedButton(onClick = { launch { done(mt.sendStationId(), "Station ID sent", false) } }) { Text("Send station ID") }
            }
            val st by hub.store.settings.collectAsState()
            Toggle("Identify automatically", st.autoStationId, "In licensed mode, re-sends your call sign every 10 minutes while you're transmitting (FCC 97.119).") { v -> hub.store.updateSettings { it.copy(autoStationId = v) } }
        }
        SectionCard("Radio actions") {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = { ask(Confirm("Restart the radio?") { mt.reboot() }) }) { Text("Restart") }
                OutlinedButton(onClick = { ask(Confirm("Turn the radio off? You'll need to press its button to turn it back on.") { mt.shutdown() }) }) { Text("Shut down") }
                OutlinedButton(onClick = { ask(Confirm("Forget every node the radio knows? It relearns them as they're heard.") { mt.nodeDbReset() }) }) { Text("Reset node list") }
                OutlinedButton(onClick = { ask(Confirm("Erase all radio settings and channels? Your keys and node list stay. This can't be undone.") { mt.factoryReset(false) }) }) {
                    Text("Factory reset", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

// ---------- MeshCore ----------

@Composable
private fun MeshCoreSettings(
    hub: Hub, mc: MeshCoreRadio,
    launch: (suspend () -> Unit) -> Unit, done: (Result<*>, String, Boolean) -> Unit, show: (List<Pair<Boolean, String>>) -> Unit, ask: (Confirm) -> Unit,
) {
    val self by mc.selfInfo.collectAsState()
    val settings by hub.store.settings.collectAsState()
    self?.let { me ->
        SectionCard("This radio") {
            Text(me.name, fontWeight = FontWeight.SemiBold)
            SelectionContainer { Text("Public key: " + me.publicKey.joinToString("") { "%02x".format(it) }, fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
        }
    }
    SectionCard("Radio preset", "Everyone on a MeshCore mesh must use the same preset. In the US and Canada that's \"USA / Canada\".") {
        var preset by remember { mutableStateOf(MeshCorePresets.ALL.first()) }
        var power by remember { mutableStateOf(22) }
        Picker("Preset", MeshCorePresets.ALL.map { it to "${it.name} · %.3f MHz".format(it.frequencyMHz) }, preset) { preset = it; power = power.coerceAtMost(minOf(22, it.band.powerLimitDbm)) }
        Hint("SF ${preset.spreadingFactor} · bandwidth ${preset.bandwidthKhz} kHz · CR ${preset.codingRate}")
        val problems = MeshCorePresets.validate(preset)
        problems.forEach { Text(it, color = MaterialTheme.colorScheme.error) }
        Text("Transmit power: $power dBm")
        Slider(power.toFloat(), { power = it.toInt() }, Modifier.width(360.dp), valueRange = 1f..minOf(22, preset.band.powerLimitDbm).toFloat())
        Button(enabled = problems.isEmpty(), onClick = { launch { done(mc.applyPreset(preset, power), "Radio preset", false) } }) { Text("Save preset") }
    }
    SectionCard("Announce yourself", "An advert lets others add you as a contact. Zero-hop reaches radios in direct range; flood goes across the mesh.") {
        var showQr by remember { mutableStateOf(false) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = { launch { done(mc.advertise(false), "Zero-hop advert sent", false) } }) { Text("Zero-hop advert") }
            OutlinedButton(onClick = { launch { done(mc.advertise(true), "Flood advert sent", false) } }) { Text("Flood advert") }
            OutlinedButton(enabled = mc.myContactUri() != null, onClick = { showQr = true }) { Text("My contact QR") }
        }
        val link = mc.myContactUri()
        if (showQr && link != null) AlertDialog(onDismissRequest = { showQr = false },
            title = { Text("Your MeshCore contact") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Others scan this in the MeshCore app or Highbridge to add you.")
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { QrCode(link, Modifier.size(240.dp)) }
                SelectionContainer { Text(link, fontFamily = FontFamily.Monospace, fontSize = 11.sp) }
            } },
            confirmButton = { TextButton(onClick = { showQr = false }) { Text("Close") } })
    }
    SectionCard("Region scope", "On meshes whose repeaters use regions (firmware 1.10 and later), your flood packets stay inside this region. Leave it blank for normal flooding.") {
        var region by remember { mutableStateOf(settings.mcRegion) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(region, { region = it.trim().take(30) }, Modifier.width(260.dp), singleLine = true, placeholder = { Text("e.g. #twincities") })
            OutlinedButton(onClick = { launch {
                val r = mc.setRegionScope(region)
                if (r.isSuccess) hub.store.updateSettings { it.copy(mcRegion = region) }
                done(r, if (region.isBlank()) "Region scope cleared" else "Flooding scoped to $region", false)
            } }) { Text("Set") }
        }
    }
    SectionCard("Back up or copy this radio", "Name, radio settings, power, channels and region, as a file you can load onto this or another MeshCore radio.") {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = {
                val f = saveFile("Save MeshCore settings", "meshcore-config.json") ?: return@OutlinedButton
                done(runCatching { f.writeText(mc.exportConfig(settings.mcRegion.ifBlank { null })) }, "Saved to ${f.name}", false)
            }) { Text("Export") }
            OutlinedButton(onClick = {
                val f = openFile("Choose MeshCore settings", "*.json") ?: return@OutlinedButton
                launch {
                    val r = mc.importConfig(f.readText())
                    r.getOrNull()?.let { region -> hub.store.updateSettings { it.copy(mcRegion = region) } }
                    done(r, "Settings loaded", false)
                }
            }) { Text("Import") }
        }
    }
    SectionCard("Radio command line", "Sends a command to the radio itself, as in the MeshCore console. For example: get radio, get tx, ver.") {
        var cmd by remember { mutableStateOf("") }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(cmd, { cmd = it }, Modifier.width(360.dp), singleLine = true, label = { Text("Command") })
            OutlinedButton(enabled = cmd.isNotBlank(), onClick = { val c = cmd.trim(); launch { show(listOf(mc.localCli(c).fold({ true to "> $c\n$it" }, { false to "$c: ${it.message}" }))) } }) { Text("Send") }
        }
    }
    SectionCard("Radio actions") {
        OutlinedButton(onClick = { ask(Confirm("Restart the MeshCore radio?") { mc.reboot() }) }) { Text("Restart") }
    }
}
