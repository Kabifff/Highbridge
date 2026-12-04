// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import org.highbridge.app.pro.Automations
import org.highbridge.app.ui.ChannelMembers
import org.highbridge.app.ui.ContactGroups
import org.highbridge.app.ui.I18n
import org.highbridge.app.ui.I18nDe
import org.highbridge.app.ui.I18nFr
import org.highbridge.app.ui.I18nParity2
import org.highbridge.app.ui.LockdownRules
import org.highbridge.app.ui.MessageFormat
import org.highbridge.app.ui.NodeExport
import org.highbridge.app.ui.PingSizes
import org.highbridge.app.ui.RelayName
import org.highbridge.app.ui.SettingsSearch
import org.highbridge.protocol.meshcore.MC
import org.highbridge.protocol.meshtastic.MeshtasticRadio
import org.json.JSONObject
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The second batch of features from other mesh apps, shared by the phone and desktop apps. */
class MeshAppParity2Test {
    @AfterTest fun reset() { I18n.override = null }

    @Test fun relayNameFromIdOrLastByte() {
        val names = mapOf("!a1b2c3d4" to "Hilltop", "!000000c3" to "Valley", "!11223344" to "Roof")
        assertEquals("Hilltop", RelayName.label("!a1b2c3d4", names))
        assertEquals("Roof", RelayName.label("44", names))
        assertEquals("…d4", RelayName.label("d4", mapOf("!a1b2c3d4" to "A", "!ffffffd4" to "B")))
        assertNull(RelayName.label("", names))
        assertNull(RelayName.label(null, names))
    }

    @Test fun contactGroupsRoundTripAndEdit() {
        var g = ContactGroups.create(emptyMap(), "Family")
        g = ContactGroups.create(g, "family") // same name, different case: ignored
        g = ContactGroups.create(g, "Repeaters\twith tab")
        assertEquals(listOf("Family", "Repeaters with tab"), g.keys.toList())
        g = ContactGroups.toggle(g, "Family", "MESHTASTIC:!a1")
        g = ContactGroups.toggle(g, "Family", "MESHCORE:ab")
        g = ContactGroups.toggle(g, "Family", "MESHCORE:ab")
        assertEquals(listOf("MESHTASTIC:!a1"), g["Family"])
        g = ContactGroups.rename(g, "Family", "Home")
        assertEquals(listOf("Home"), ContactGroups.groupsOf(g, "MESHTASTIC:!a1"))
        assertEquals(g, ContactGroups.decode(ContactGroups.encode(g)))
        assertEquals(listOf("Repeaters with tab"), ContactGroups.remove(g, "Home").keys.toList())
    }

    @Test fun channelMembersNewestFirstWithoutMe() {
        val msgs = listOf(
            ChannelMembers.Msg("!a", "Ann", 1_000, false), ChannelMembers.Msg("!b", "Bo · 2 hops", 5_000, false),
            ChannelMembers.Msg("!a", "Ann", 9_000, false), ChannelMembers.Msg("", "me", 10_000, true),
            ChannelMembers.Msg("", "Cy", 2_000, false),
        )
        val m = ChannelMembers.of(msgs)
        assertEquals(listOf("Ann", "Bo", "Cy"), m.map { it.name })
        assertEquals(2, m.first().messages)
        assertEquals(listOf("Ann", "Bo"), ChannelMembers.of(msgs, sinceMs = 4_000).map { it.name })
    }

    @Test fun nodeExportJson() {
        val o = JSONObject(NodeExport.json(listOf(NodeExport.Row("MESHTASTIC", "!a1", "A1", "Alpha", 0L, hops = 2, lat = 44.9, lon = -93.1,
            favorite = true, groups = listOf("Home"))), "0.18.0"))
        assertEquals("highbridge-nodes", o.getString("format"))
        val n = o.getJSONArray("nodes").getJSONObject(0)
        assertEquals("Alpha", n.getString("long_name")); assertEquals(2, n.getInt("hops")); assertTrue(n.getBoolean("favorite"))
        assertEquals("Home", n.getJSONArray("groups").getString(0)); assertFalse(n.has("battery_percent"))
    }

    @Test fun pingSizesFitTheRadio() {
        assertEquals("ping", PingSizes.text(0, 200))
        assertEquals(4 + 1 + 16, PingSizes.text(16, 200).length)
        assertTrue(PingSizes.text(150, 40).length <= 40)
    }

    @Test fun messageFormattingMarkers() {
        assertEquals("bold and italic and code", MessageFormat.plain("**bold** and *italic* and `code`"))
        assertEquals("2 * 3 * 4", MessageFormat.plain("2 * 3 * 4"))
        assertEquals("snake_case_name", MessageFormat.plain("snake_case_name"))
        assertTrue(MessageFormat.has("~~gone~~")); assertFalse(MessageFormat.has("plain text"))
        val v = MessageFormat.toggle(androidx.compose.ui.text.input.TextFieldValue("hi there", androidx.compose.ui.text.TextRange(3, 8)), MessageFormat.Style.BOLD)
        assertEquals("hi **there**", v.text)
        assertEquals("hi there", MessageFormat.toggle(v, MessageFormat.Style.BOLD).text)
    }

    @Test fun meshCoreContactsJsonRoundTrip() {
        val key = ByteArray(32) { it.toByte() }
        val c = MC.Contact(key, 2, 0, 0xFF, ByteArray(64), "Hill repeater", 0, 44.95, -93.1)
        val back = MC.ContactsJson.read(MC.ContactsJson.write(listOf(c)))
        assertEquals(1, back.size); assertEquals("Hill repeater", back[0].name); assertEquals(2, back[0].type)
        assertTrue(back[0].publicKey.contentEquals(key))
        assertEquals(0, MC.ContactsJson.read("""[{"name":"bad","public_key":"abcd"}]""").size)
        assertEquals(1, MC.ContactsJson.read("""[{"adv_name":"Alt","publicKey":"${"ab".repeat(32)}"}]""").size)
    }

    @Test fun lowNodeBatteryFiresOnceOnTheWayDown() {
        val r = Automations.Rule(name = "low", trigger = Automations.Trigger.NODE_BATTERY, triggerValue = "20", action = Automations.Action.NOTIFY)
        assertEquals(1, Automations.lowNodeBattery(listOf(r), "MESHTASTIC:!a", 25, 19, 100_000).size)
        assertEquals(0, Automations.lowNodeBattery(listOf(r), "MESHTASTIC:!a", 19, 18, 100_000).size)
        assertEquals(0, Automations.lowNodeBattery(listOf(r), "MESHTASTIC:!a", null, 10, 100_000).size)
        assertEquals(0, Automations.lowNodeBattery(listOf(r.copy(triggerScope = "MESHTASTIC:!b")), "MESHTASTIC:!a", 25, 19, 100_000).size)
    }

    @Test fun quietNodesFireOncePerSilence() {
        val r = Automations.Rule(name = "quiet", trigger = Automations.Trigger.NODE_QUIET, triggerValue = "30", action = Automations.Action.NOTIFY)
        val heard = mapOf("MESHTASTIC:!a" to 0L + 1, "MESHTASTIC:!b" to 10 * 60_000L)
        val fav = setOf("MESHTASTIC:!a", "MESHTASTIC:!b")
        // !a's 30 minutes ended at 30 min + 1 ms: inside (29 min, 31 min], so it fires; !b's ends at 40 min.
        assertEquals(listOf("MESHTASTIC:!a"), Automations.quietNodes(listOf(r), heard, fav, 29 * 60_000L, 31 * 60_000L).map { it.second })
        assertEquals(emptyList(), Automations.quietNodes(listOf(r), heard, fav, 31 * 60_000L, 35 * 60_000L).map { it.second })
        // Below the minimum, the rule waits 15 minutes anyway.
        val short = r.copy(triggerValue = "1")
        assertEquals(emptyList(), Automations.quietNodes(listOf(short), heard, fav, 0, 2 * 60_000L).map { it.second })
        assertEquals(3, Automations.templates().size)
    }

    @Test fun lockdownPassphraseRules() {
        assertNotNull(LockdownRules.passphraseProblem("", ""))
        assertNotNull(LockdownRules.passphraseProblem("short", "short"))
        assertNotNull(LockdownRules.passphraseProblem("long enough", "long enougH"))
        assertNotNull(LockdownRules.passphraseProblem("x".repeat(33), "x".repeat(33)))
        assertNull(LockdownRules.passphraseProblem("long enough", "long enough"))
        I18n.override = "es"
        assertEquals("Frase de contraseña incorrecta", LockdownRules.stateText(MeshtasticRadio.Lockdown("UNLOCK_FAILED")))
    }

    @Test fun settingsSearchIgnoresCaseAndAccents() {
        assertTrue(SettingsSearch.matches("", "anything"))
        assertTrue(SettingsSearch.matches("batt SAVER", "Power", "battery saver ultra low"))
        assertTrue(SettingsSearch.matches("ecran", "Écran"))
        assertFalse(SettingsSearch.matches("battery gps", "Power", "battery saver"))
    }

    @Test fun frenchAndGermanCoverEverything() {
        assertEquals("fr", I18n.fromLocale(Locale.FRANCE)); assertEquals("de", I18n.fromLocale(Locale.GERMANY))
        val missingFr = I18n.es.keys.filter { it !in I18nFr.fr }
        val missingDe = I18n.es.keys.filter { it !in I18nDe.de }
        assertTrue(missingFr.isEmpty(), "No French for: ${missingFr.take(5)}")
        assertTrue(missingDe.isEmpty(), "No German for: ${missingDe.take(5)}")
        for (m in listOf(I18nParity2.es, I18nParity2.nb, I18nParity2.fr, I18nParity2.de)) assertEquals(I18nParity2.es.keys, m.keys)
        I18n.override = "fr"; assertEquals("Rechercher dans les réglages", tr("Search settings"))
        I18n.override = "de"; assertEquals("Einstellungen durchsuchen", tr("Search settings"))
    }

    @Test fun placeholdersSurviveTranslation() {
        val ph = Regex("%[-0-9.]*[sdf]|\\{[a-z]+}")
        for ((name, m) in listOf("fr" to I18nFr.fr, "de" to I18nDe.de)) for ((en, t) in m) {
            assertEquals(ph.findAll(en).map { it.value }.sorted().toList(), ph.findAll(t).map { it.value }.sorted().toList(), "$name: $en")
        }
    }
}
