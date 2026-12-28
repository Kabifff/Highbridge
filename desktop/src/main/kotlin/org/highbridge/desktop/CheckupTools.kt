// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.highbridge.app.pro.Geo
import org.highbridge.app.ui.CheckHost
import org.highbridge.app.ui.CheckTool
import org.highbridge.app.ui.HeardAt
import org.highbridge.app.ui.HorizonTool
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
