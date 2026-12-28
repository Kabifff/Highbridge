// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.highbridge.app.pro.Geo
import org.highbridge.app.pro.Ground
import org.highbridge.app.pro.Horizon
import org.highbridge.app.pro.KnownRepeater
import org.highbridge.app.pro.LinkModel
import org.highbridge.app.pro.MeshObservers
import org.highbridge.app.pro.RepeaterWatch
import org.highbridge.app.pro.SitePlanner
import org.highbridge.app.pro.Terrain
import org.highbridge.app.ui.CheckHost
import org.highbridge.app.ui.CheckTool
import org.highbridge.app.ui.HorizonTool
import org.highbridge.app.ui.MeshCheckTool
import org.highbridge.app.ui.MeshHealth
import org.highbridge.app.ui.MeshHealthTool
import org.highbridge.app.ui.PlanHost
import org.highbridge.app.ui.SitePlannerTool
import org.highbridge.app.ui.SkylineView
import org.highbridge.app.ui.planPdf
import org.highbridge.app.ui.theme.StPaulMeshTheme
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The Mesh check-up, planner and health screens draw without a radio, and the mesh analyzer's answers survive a restart. */
class CheckupScreensTest {
    private val here = 44.94 to -93.10
    private fun at(name: String, bearing: Double, m: Double) = Geo.destination(here.first, here.second, bearing, m).let { KnownRepeater("%08x".format(name.hashCode()).repeat(8), name, it.first, it.second) }
    private val around = listOf(at("Cathedral", 20.0, 1800.0), at("High Bridge", 200.0, 2500.0), at("Battle Creek", 100.0, 7000.0), at("Afton", 95.0, 21_000.0), at("Como", 330.0, 5200.0))
    private val kv = HashMap<String, String>()
    private fun host() = CheckHost(null, true, "US", here, around, { kv[it] }, { k, v -> if (v == null) kv.remove(k) else kv[k] = v }, { _, _ -> }, open = {}, planner = true,
        section = { t, s, c -> Card { Column(Modifier.padding(12.dp), Arrangement.spacedBy(6.dp)) { Text(t); s?.let { Text(it) }; c() } } })

    private fun draw(name: String, content: @Composable () -> Unit) {
        val scene = ImageComposeScene(900, 1500, Density(1f)) { StPaulMeshTheme(darkTheme = false) { Surface(Modifier.fillMaxSize()) { Column(Modifier.padding(12.dp), Arrangement.spacedBy(8.dp)) { content() } } } }
        try {
            var img = scene.render(0); for (i in 1..5) { Thread.sleep(30); img = scene.render(i * 100_000_000L) }
            System.getProperty("hb.shots")?.let { d -> File(d, "$name.png").writeBytes(img.encodeToData()!!.bytes) }
        } finally { scene.close() }
    }

    private fun mesh(now: Long) = MeshObservers.Mesh(around.mapIndexed { i, k -> MeshObservers.Node(k.keyHex, k.name, k.lat, k.lon, now - i * 20 * MeshObservers.HOUR, 100 * i, false) },
        listOf(MeshObservers.Edge(around[0].keyHex, around[1].keyHex, 40, 5.5)), now)

    @Test fun everyToolDraws() {
        val dir = Files.createTempDirectory("hb").toFile()
        val health = MeshHealth(File(dir, "h.json"), "t", { kv[it] }, { k, v -> if (v == null) kv.remove(k) else kv[k] = v })
        val plan = PlanHost(host(), Terrain(dir, "t") { error("no internet") }, health, { _, _ -> })
        CheckTool.entries.forEach { t -> draw("tool-${t.route}") { MeshCheckTool(t, host()) } }
        draw("siteplan") { SitePlannerTool(plan) }; draw("horizon") { HorizonTool(plan) }; draw("health") { MeshHealthTool(plan) {} }
        dir.deleteRecursively()
    }

    @Test fun healthIsRemembered() {
        val dir = Files.createTempDirectory("hb").toFile(); val f = File(dir, "h.json"); val m = mesh(1_800_000_000_000)
        f.writeText(MeshHealth.write(m).toString()); kv["analyzer"] = "https://mesh.example.org"
        val h = MeshHealth(f, "t", { kv[it] }, { k, v -> if (v == null) kv.remove(k) else kv[k] = v })
        assertEquals(m, h.mesh.value); assertEquals(5, h.known.size)
        h.watch(RepeaterWatch.Item(around[0].keyHex, "Cathedral")); assertEquals(1, MeshHealth(f, "t", { kv[it] }, { _, _ -> }).watched.value.size)
        assertFalse(h.setAddress("http://plain.example.org")); assertTrue(h.setAddress("")); assertEquals(null, h.mesh.value); assertFalse(f.exists())
        dir.deleteRecursively()
    }

    @Test fun planOnPaper() {
        val g = Ground { la, lo -> 230 + 30 * kotlin.math.sin(la * 300) + 25 * kotlin.math.cos(lo * 250) }; val radio = LinkModel.Radio()
        val p = SitePlanner.plan(g, SitePlanner.Site(here.first, here.second, 8.0), around, radio)
        val b = planPdf(p, radio, false, "2026-12-28"); assertTrue(String(b, Charsets.ISO_8859_1).contains("Battle Creek"))
        System.getProperty("hb.shots")?.let { File(it, "plan.pdf").writeBytes(b) }
        val v = Horizon.view(g, here.first, here.second, 3.0, around, radio); draw("skyline") { SkylineView(v, 60f, null) }
    }
}
