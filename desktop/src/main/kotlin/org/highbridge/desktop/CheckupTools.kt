// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.highbridge.app.kit.MapFiles
import org.highbridge.app.pro.Geo
import org.highbridge.app.ui.CheckHost
import org.highbridge.app.ui.CheckTool
import org.highbridge.app.ui.HeardAt
import org.highbridge.app.ui.HorizonTool
import org.highbridge.app.ui.KitHost
import org.highbridge.app.ui.KitNode
import org.highbridge.app.ui.KitScreen
import org.highbridge.app.ui.KitTool
import org.highbridge.app.ui.MeshCheckTool
import org.highbridge.app.ui.MeshHealthTool
import org.highbridge.app.ui.NetworkDetail
import org.highbridge.app.ui.PlanHost
import org.highbridge.app.ui.SitePlannerTool
import org.highbridge.app.ui.tr
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.protocol.meshcore.MeshCoreRadio

/** Which desktop tool each check-up route opens, and the tool shown last, so coming back from the map finds it. */
internal object DesktopCheckup {
    val ROUTES = CheckTool.entries.associate { it.route to it.title } + mapOf("siteplan" to "Site planner", "horizon" to "Horizon view", "meshhealth" to "Mesh health")
    val TOOLS = ROUTES.values.toSet()
    var wanted: String? = null
}

/** The Mesh check-up, planning and mesh health tools: the phone app's own screens, in the desktop's cards. */
@Composable
internal fun CheckupTool(hub: Hub, tool: String, showMap: () -> Unit, open: (String) -> Unit) {
    val radios by hub.radios.collectAsState()
    val settings by hub.store.settings.collectAsState()
    val mesh by hub.meshHealth.mesh.collectAsState()
    val address by hub.meshHealth.address.collectAsState()
    var said by remember(tool) { mutableStateOf<Pair<String, Boolean>?>(null) }
    val here = settings.homeLat?.let { la -> settings.homeLon?.let { la to it } }
    val health = hub.meshHealth
    val country = java.util.Locale.getDefault().country
    lateinit var host: CheckHost
    host = CheckHost(
        mc = radios[ProtocolType.MESHCORE] as? MeshCoreRadio, metric = country !in listOf("US", "LR", "MM"), country = country, here = here,
        network = remember(mesh) { health.known }, load = { hub.store.settings.value.checkup[it] }, save = hub::saveCheckup,
        notify = { t, ok -> said = t to ok }, password = { hub.store.settings.value.repeaterPasswords[it] }, open = { r -> DesktopCheckup.ROUTES[r]?.let(open) },
        whoHeard = if (address.isBlank()) null else { id -> (health.api()?.whoHeard(id) ?: Result.success(emptyList())).map { l -> l.map { HeardAt(it.station, it.hops, it.snr,
            if (here != null && it.lat != null && it.lon != null) Geo.distanceM(here.first, here.second, it.lat, it.lon) else null) } } },
        planner = true,
        networkView = { key -> NetworkDetail(health, key, host) },
        section = { title, subtitle, content -> SectionCard(title, subtitle) { content() } })
    val plan = PlanHost(host, hub.terrain, health, savePdf = { name, bytes ->
        saveFile(tr("Save the site plan"), name)?.let { f -> said = runCatching { f.writeBytes(bytes) }.fold({ tr("Saved") to true }, { (it.message ?: tr("Didn't work")) to false }) } })
    said?.let { (t, ok) -> RawText(t, color = if (ok) androidx.compose.material3.MaterialTheme.colorScheme.primary else androidx.compose.material3.MaterialTheme.colorScheme.error) }
    when (tool) {
        "Site planner" -> SitePlannerTool(plan)
        "Horizon view" -> HorizonTool(plan)
        "Mesh health" -> MeshHealthTool(plan) { showMap() }
        else -> CheckTool.entries.firstOrNull { it.title == tool }?.let { MeshCheckTool(it, host) }
    }
}

internal val KIT_TITLES = KitTool.entries.map { it.title }.toSet()

/** Trips, reports, checklists and the other field kit tools, shared with the phone app. */
@Composable
internal fun KitToolCard(hub: Hub, tool: String) {
    val radios by hub.radios.collectAsState()
    val settings by hub.store.settings.collectAsState()
    val nodes by hub.nodes.collectAsState()
    val positions by hub.positions.collectAsState()
    val pins by hub.waypoints.collectAsState()
    var said by remember(tool) { mutableStateOf<Pair<String, Boolean>?>(null) }
    val clip = androidx.compose.ui.platform.LocalClipboardManager.current
    val mine = radios.mapNotNull { (p, r) -> r.myNodeId.value?.let { "${p.name}:$it" } }.toSet()
    val list = remember(nodes, positions, settings.favorites, mine) { nodes.filterKeys { it !in mine && !it.contains(":name:") }.map { (k, n) ->
        KitNode(k, n.longName.ifBlank { n.shortName.ifBlank { n.id } }, k in settings.favorites, positions[k]?.lat ?: n.latitude, positions[k]?.lon ?: n.longitude) } }
    val host = KitHost(radios, list, hub.home(), null, hub.trip, load = { hub.store.settings.value.checkup[it] }, save = hub::saveCheckup,
        notify = { t, ok -> said = t to ok }, send = { c, t -> hub.send(c, t) }, copy = { clip.setText(androidx.compose.ui.text.AnnotatedString(it)); said = tr("Copied") to true },
        saveFile = { name, _, text -> saveFile(tr("Save as a file"), name)?.let { f -> said = runCatching { f.writeText(text) }.fold({ tr("Saved") to true }, { (it.message ?: tr("Didn't work")) to false }) } },
        openFile = { got -> openFile(tr("Choose a file"), "*.kml;*.geojson;*.json;*.gpx")?.let { f ->
            if (f.length() > 20_000_000) said = tr("That file is too big.") to false else runCatching { f.readText() }.onSuccess(got).onFailure { said = (it.message ?: tr("Didn't work")) to false } } },
        places = pins.values.map { MapFiles.Place(it.name, it.description, it.lat, it.lon) },
        addPlaces = { hub.addPlaces(it) },
        batteryHistory = { k -> kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            hub.nodeHistory.samples((if (k.startsWith("MESHTASTIC:")) "mt_" else "") + k.substringAfter(':'), System.currentTimeMillis() - 14 * 86_400_000L)
                .mapNotNull { s -> s.values[org.highbridge.protocol.meshcore.NodeHistory.BATTERY]?.let { s.timeMs to it } } } },
        speak = Speaker::speak, section = { title, subtitle, content -> SectionCard(title, subtitle) { content() } })
    said?.let { (t, ok) -> RawText(t, color = if (ok) androidx.compose.material3.MaterialTheme.colorScheme.primary else androidx.compose.material3.MaterialTheme.colorScheme.error) }
    KitTool.entries.firstOrNull { it.title == tool }?.let { KitScreen(it, host) }
}
