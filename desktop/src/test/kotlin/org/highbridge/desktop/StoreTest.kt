// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Settings and messages on disk: nothing is lost to a damaged file or to the order of the saves. */
class StoreTest {
    private val dir: File = Files.createTempDirectory("hb-store").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private fun msg(i: Int) = ChatMsg("m$i", "MESHTASTIC:ch:0", "!1", "Ann", "text $i", i.toLong(), false, "")

    @AfterTest fun clean() { scope.cancel(); dir.deleteRecursively() }

    @Test fun aDamagedFileIsKept() {
        File(dir, "settings.json").writeText("{\"longName\": \"Kit")
        val s = Store(scope, dir)
        assertEquals("", s.settings.value.longName)
        s.flush()
        assertEquals("{\"longName\": \"Kit", File(dir, "settings.json.damaged").readText())
    }

    @Test fun oneBadMessageCostsOnlyItself() {
        File(dir, "messages.json").writeText("[" + msg(1).toJson() + ", 42, " + msg(2).toJson() + "]")
        assertEquals(listOf("m1", "m2"), Store(scope, dir).messages.value.values.flatten().map { it.id })
        assertTrue(File(dir, "messages.json.damaged").exists())
    }

    @Test fun aSteadyStreamOfChangesIsStillSaved() {
        val s = Store(scope, dir); val f = File(dir, "messages.json")
        val end = System.currentTimeMillis() + 2_500
        var i = 0
        while (System.currentTimeMillis() < end) { val m = msg(i++); s.updateMessages { it + (m.conv to it[m.conv].orEmpty() + m) }; Thread.sleep(50) }
        assertTrue(f.exists(), "saved while the changes kept coming")
        Thread.sleep(1_500)
        assertEquals(i, Store(scope, dir).messages.value.values.flatten().size, "and the last change is there too")
    }

    @Test fun mapNobodyMovedForgetsSaintPaulButKeepsAChosenView() {
        fun read(json: String) = Settings.fromJson(org.json.JSONObject(json))
        val old = read("""{"mapLat":44.9537,"mapLon":-93.09,"mapZoom":11}"""); val fresh = Settings()
        assertEquals(Triple(fresh.mapLat, fresh.mapLon, fresh.mapZoom), Triple(old.mapLat, old.mapLon, old.mapZoom))
        val mine = read("""{"mapLat":53.43,"mapLon":-1.95,"mapZoom":12,"skyline":false}""")
        assertEquals(Triple(53.43, -1.95, 12), Triple(mine.mapLat, mine.mapLon, mine.mapZoom)); assertEquals(false, mine.skyline)
        assertEquals(mine, Settings.fromJson(org.json.JSONObject(mine.toJson().toString()))); assertEquals(true, fresh.skyline)
    }
}
