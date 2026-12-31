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
import kotlinx.coroutines.runBlocking
import org.highbridge.app.flasher.EspPort
import org.highbridge.app.flasher.EspRomFlasher
import org.highbridge.app.flasher.RadioBackups
import org.highbridge.app.kit.MapFiles
import org.highbridge.app.kit.TripKeeper
import org.highbridge.app.ui.CodeWordLine
import org.highbridge.app.ui.FirmwareSources
import org.highbridge.app.ui.KitHost
import org.highbridge.app.ui.KitNode
import org.highbridge.app.ui.KitScreen
import org.highbridge.app.ui.KitTool
import org.highbridge.app.ui.RadioBackupCard
import org.highbridge.app.ui.RadioCable
import org.highbridge.app.ui.theme.StPaulMeshTheme
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertTrue

/** The field kit and the backup screen draw without a radio, empty and in use. */
class KitScreensTest {
    private val kv = HashMap<String, String>()
    private val save: (String, String?) -> Unit = { k, v -> if (v == null) kv.remove(k) else kv[k] = v }
    private val kai = TripKeeper.Member("MESHCORE:aa11", "Kai")
    private fun trip() = TripKeeper({ kv[it] }, save, { _, _ -> true }, { listOf("MESHCORE:ch:0") }, { true }, { 44.9 to -93.1 }, { 70 }, { _, _ -> })
    private fun host(t: TripKeeper) = KitHost(emptyMap(), listOf(KitNode("MESHCORE:aa11", "Kai", true, 44.9, -93.1), KitNode("MESHCORE:aa22", "K4i", false, null, null)), 44.9 to -93.1, 70, t, { kv[it] }, save, { _, _ -> },
        { _, _ -> null }, {}, { _, _, _ -> }, {}, listOf(MapFiles.Place("Camp", "", 44.9, -93.1)), {}, { listOf(0L to 4.0) }, {},
        { title, s, c -> Card { Column(Modifier.padding(12.dp), Arrangement.spacedBy(6.dp)) { Text(title); s?.let { Text(it) }; c() } } })

    private fun draw(name: String, content: @Composable () -> Unit): ByteArray {
        val scene = ImageComposeScene(900, 1900, Density(1f)) { StPaulMeshTheme(darkTheme = false) { Surface(Modifier.fillMaxSize()) { Column(Modifier.padding(12.dp), Arrangement.spacedBy(8.dp)) { content() } } } }
        try {
            var img = scene.render(0); for (i in 1..5) { Thread.sleep(30); img = scene.render(i * 100_000_000L) }
            return img.encodeToData()!!.bytes.also { b -> System.getProperty("hb.shots")?.let { File(it, "$name.png").writeBytes(b) } }
        } finally { scene.close() }
    }

    @Test fun everyKitToolDraws() = runBlocking {
        val blank = draw("kit-blank") {}
        KitTool.entries.forEach { t -> assertTrue(draw("kit-${t.route}") { KitScreen(t, host(trip())) }.size > blank.size, t.route) }
        val t = trip(); t.setPlan(TripKeeper.Plan("Bluff walk", listOf(kai))); t.start(); t.startSos(); t.onMessage("MESHCORE:ch:0", "MESHCORE:Lee", "Lee", "SOS! Need help at 44.9,-93.1")
        assertTrue(draw("kit-trip-busy") { KitScreen(KitTool.TRIP, host(t)) }.size > blank.size)
        kv["codewords"] = "junk"; draw("kit-codeline") { CodeWordLine("SNG hello") { kv[it] } }
        Unit
    }

    @Test fun backupsDraw() {
        val dir = Files.createTempDirectory("hb").toFile()
        val cable = object : RadioCable {
            override val backups = RadioBackups(dir).also { it.save(ByteArray(2000), "Heltec V3", false) }
            override suspend fun <T> esp(say: (String) -> Unit, block: suspend (EspRomFlasher) -> T): T = error("no radio")
            override suspend fun currentUf2(say: (String) -> Unit): Pair<String, ByteArray> = error("no radio")
            override suspend fun enterBootloader(say: (String) -> Unit): String? = null
            override suspend fun bootloaderPort(attempt: Int, say: (String) -> Unit): Pair<EspPort, () -> Unit> = error("no radio")
            override fun export(f: File) {}
        }
        try { val blank = draw("blank") {}; assertTrue(draw("backups") { RadioBackupCard(cable); FirmwareSources({}, {}) }.size > blank.size) } finally { dir.deleteRecursively() }
    }
}
