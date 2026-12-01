// SPDX-License-Identifier: GPL-3.0-or-later
package org.highbridge.app

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.highbridge.app.pro.PowerSaving
import org.highbridge.app.ui.EmojiCatalog
import org.highbridge.app.ui.Mentions
import org.highbridge.app.update.AppUpdater
import org.highbridge.protocol.meshcore.MeshCoreLink
import org.highbridge.protocol.meshcore.MeshCoreRadio
import java.io.File

/** Mentions, the emoji catalog, the updater's logic and MeshCore power plans. */
class ExtrasTest {
    @org.junit.Test
    fun extras() = runBlocking {
        fails = 0
        // @mentions
        check("Mention typing found", Mentions.typing("hi @Chr") == "Chr" && Mentions.typing("hi @[Chris H") == "Chris H" && Mentions.typing("hello") == null)
        check("Mention suggestions: starts-with first", Mentions.suggest("@ch", listOf("Rich", "Chris", "chuck", "Ann")) == listOf("Chris", "chuck", "Rich"))
        check("Mention applied", Mentions.apply("hey @chr", "Chris H") == "hey @[Chris H] " && Mentions.apply("@[Ch", "Chris") == "@[Chris] ")
        check("No suggestions after a finished mention", Mentions.suggest("@[Chris] ok", listOf("Chris")).isEmpty())
        // Emoji
        check("All Unicode emoji are in the catalog (${EmojiCatalog.count})", EmojiCatalog.count >= 1900 && EmojiCatalog.groups.size == 9)
        val wave = EmojiCatalog.all.first { it.name == "waving hand" }
        check("Skin tones", wave.tones.size == 5 && EmojiCatalog.withTone(wave, 3) == "👋🏽" && EmojiCatalog.withTone(wave, 0) == "👋")
        val hands = EmojiCatalog.all.first { it.name == "people holding hands" }
        check("Multi-person skin tones", EmojiCatalog.withTone(hands, 1) == "🧑🏻‍🤝‍🧑🏻")
        check("Emoji search", EmojiCatalog.search("thumbs up").any { it.emoji == "👍" } && EmojiCatalog.search("flag norway").any { it.emoji == "🇳🇴" })
        check("Flags group has every country flag", EmojiCatalog.groups.last().third.size > 250)
        // Updater
        check("Version compare", AppUpdater.isNewer("0.10.0", "0.9.0") && !AppUpdater.isNewer("0.9.0", "0.9.0") && !AppUpdater.isNewer("0.9.1", "0.10.0") && AppUpdater.isNewer("v1.0", "0.10.3"))
        val sums = AppUpdater.parseSums("${"a".repeat(64)}  Highbridge-full.apk\n${"B".repeat(64)} *HighbridgePortable.paf.exe\njunk\n")
        check("SHA256SUMS parsed", sums == mapOf("Highbridge-full.apk" to "a".repeat(64), "HighbridgePortable.paf.exe" to "b".repeat(64)))
        val s = AppUpdater.Settings(auto = true, intervalHours = 168, anyNetwork = true, installWithoutAsking = true, cleanUp = false, lastCheckMs = 123, skipped = "0.10.1")
        check("Update settings round-trip", AppUpdater.Settings.decode(s.encode()) == s && AppUpdater.Settings.decode(null) == AppUpdater.Settings())
        check("Update due", AppUpdater.due(s.copy(lastCheckMs = 0), 168 * 3_600_000L) && !AppUpdater.due(s.copy(lastCheckMs = 1), 168 * 3_600_000L) && !AppUpdater.due(s.copy(auto = false), Long.MAX_VALUE))
        val f = File.createTempFile("hbtest", ".bin").apply { writeText("abc") }
        check("SHA-256 of a file", AppUpdater.sha256(f) == "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"); f.delete()
        // MeshCore power plan against the simulated radio
        withTimeout(30_000) {
            val fw = FakeCompanion(); fw.customVars["gps"] = "1"; fw.multiAcks = 2
            val mc = MeshCoreRadio(MeshCoreLink(fw, false))
            check("Power: connects", mc.connect("fake").isSuccess)
            mc.loadSettings()
            val plan = PowerSaving.prepare(mc, PowerSaving.Plan.LONGEST, PowerSaving.Options(txPowerDbm = 17))
            check("Power plan lists its changes (${plan.changes})", plan.changes.any { it.contains("GPS update") } && plan.changes.any { it.contains("delivery receipts") } && plan.changes.any { it.contains("Transmit power") })
            check("Power plan applies", plan.apply().isSuccess && fw.customVars["gps_interval"] == "3600" && fw.multiAcks == 0 && fw.txPower == 17)
            val off = PowerSaving.prepare(mc, PowerSaving.Plan.LONGEST, PowerSaving.Options(gpsOff = true))
            check("GPS off option", off.apply().isSuccess && fw.customVars["gps"] == "0")
            mc.disconnect()
        }
        println("ALL ${if (fails == 0) "PASSED" else "FAILED ($fails)"}")
        org.junit.Assert.assertEquals(0, fails)
    }
}
