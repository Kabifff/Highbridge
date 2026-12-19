// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.highbridge.app.pro.Automations
import org.highbridge.app.radio.Wardriver
import org.highbridge.app.ui.AbuseReport
import org.highbridge.app.ui.I18n
import org.highbridge.app.ui.I18nPolicy
import org.highbridge.app.ui.ReportReason
import org.highbridge.app.ui.SOS_NOTE
import org.highbridge.app.ui.Terms
import org.highbridge.app.ui.tr
import org.highbridge.core.protocol.MeshChannel
import org.highbridge.core.protocol.MeshNode
import org.highbridge.core.protocol.MeshPacket
import org.highbridge.core.protocol.MeshPayload
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.feature.bridge.BridgeMode
import org.highbridge.feature.bridge.BridgeRule
import org.highbridge.feature.bridge.MeshBridgeEngine
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/** Google Play policy work in 0.22.3: consent, webhooks, abuse reports, blocking and translations. */
class PolicyTest {
    @After fun reset() { I18n.override = null; I18n.refreshSystem(Locale.ENGLISH) }

    @Test fun coverageSharingNeedsCurrentConsent() {
        assertFalse("switched on but never agreed", Wardriver.shareAllowed(upload = true, consentVersion = 0))
        assertFalse("agreed to the older, shorter disclosure", Wardriver.shareAllowed(upload = true, consentVersion = 1))
        assertTrue(Wardriver.shareAllowed(upload = true, consentVersion = Wardriver.CONSENT_VERSION))
        assertFalse("agreed, then switched off", Wardriver.shareAllowed(upload = false, consentVersion = Wardriver.CONSENT_VERSION))
    }

    @Test fun homeCircleHidesNearbySamples() {
        val home = "44.94000,-93.10000"
        assertTrue(Wardriver.insideCircle(home, 300, 44.9400, -93.1000))
        assertTrue("about 110 m north", Wardriver.insideCircle(home, 300, 44.9410, -93.1000))
        assertFalse("about 1.1 km north", Wardriver.insideCircle(home, 300, 44.9500, -93.1000))
        assertFalse("no home set", Wardriver.insideCircle("", 300, 44.9400, -93.1000))
        assertFalse("garbage", Wardriver.insideCircle("north,south", 300, 44.9400, -93.1000))
    }

    @Test fun webhooksNeedHttpsExceptOnYourOwnNetwork() {
        assertTrue(Automations.allowedWebhookUrl("https://ntfy.sh/my-topic"))
        assertTrue(Automations.allowedWebhookUrl("  https://hooks.example.com/x  "))
        assertTrue(Automations.allowedWebhookUrl("http://192.168.1.20:8123/api/webhook/abc"))
        assertTrue(Automations.allowedWebhookUrl("http://homeassistant.local:8123/api/webhook/abc"))
        assertTrue(Automations.allowedWebhookUrl("http://10.0.0.5/hook"))
        assertTrue(Automations.allowedWebhookUrl("http://172.20.1.1/hook"))
        assertTrue(Automations.allowedWebhookUrl("http://localhost:8080/"))
        assertFalse("plain http on the internet", Automations.allowedWebhookUrl("http://example.com/hook"))
        assertFalse("not private: 172.32 is public", Automations.allowedWebhookUrl("http://172.32.0.1/hook"))
        assertFalse(Automations.allowedWebhookUrl("ftp://example.com/x"))
        assertFalse(Automations.allowedWebhookUrl("example.com"))
        assertFalse(Automations.allowedWebhookUrl(""))
    }

    @Test fun catchAllRulesNeverSendPrivateMessageText() {
        val dm = Automations.Event(from = "Alice", text = "meet at the back door", network = "Meshtastic", conversation = "MESHTASTIC:dm:!a11ce000")
        val channel = dm.copy(text = "net check-in", conversation = "MESHTASTIC:ch:0")
        val any = Automations.Rule(name = "all", trigger = Automations.Trigger.KEYWORD, triggerScope = "", action = Automations.Action.WEBHOOK)
        val justAlice = any.copy(triggerScope = "MESHTASTIC:dm:!a11ce000")
        assertEquals("[private message]", Automations.outgoingEvent(any, dm).text)
        assertEquals("Alice", Automations.outgoingEvent(any, dm).from)
        assertEquals("a rule set up for this one chat may send it", "meet at the back door", Automations.outgoingEvent(justAlice, dm).text)
        assertEquals("channels are already public on the air", "net check-in", Automations.outgoingEvent(any, channel).text)
    }

    @Test fun abuseReportHoldsOnlyWhatWasChosen() {
        val base = AbuseReport.Input(ReportReason.SPAM, "MESHCORE", "b0b0b0b0b0b0", "Bob", "buy now", includeMessage = false,
            explanation = "", contact = "")
        val without = AbuseReport.body(base, "0.22.3")
        assertFalse("message left out when unticked", without.contains("buy now"))
        assertFalse(without.contains("Contact me"))
        assertTrue(without.contains("Sender ID: b0b0b0b0b0b0") && without.contains("Category: Spam or flooding"))
        assertTrue(without.contains("identifies a radio, not a person"))
        val with = AbuseReport.body(base.copy(includeMessage = true, messageText = "x".repeat(1000), explanation = "flooding the channel", contact = " me@example.org "), "0.22.3")
        assertTrue(with.contains("Message: \"" + "x".repeat(AbuseReport.MAX_MESSAGE) + "\""))
        assertFalse("capped", with.contains("x".repeat(AbuseReport.MAX_MESSAGE + 1)))
        assertTrue(with.contains("Contact me at: me@example.org") && with.contains("flooding the channel"))
        assertEquals("Highbridge abuse report: Spam or flooding", AbuseReport.subject(base))
    }

    @Test fun blockedSendersAreNotBridged() = runBlocking {
        val mt = BridgeRelayTest.Fake(ProtocolType.MESHTASTIC, listOf(MeshChannel(0, "LongFast", ProtocolType.MESHTASTIC, isEncrypted = false)),
            listOf(MeshNode("!a11ce000", "ALIC", "Alice", ProtocolType.MESHTASTIC)))
        val mc = BridgeRelayTest.Fake(ProtocolType.MESHCORE, listOf(MeshChannel(0, "Public", ProtocolType.MESHCORE, isEncrypted = false)), emptyList())
        val e = MeshBridgeEngine(mapOf(ProtocolType.MESHTASTIC to mt, ProtocolType.MESHCORE to mc), CoroutineScope(Dispatchers.Unconfined))
        e.setBridgeMode(BridgeMode.MESHTASTIC_MESHCORE)
        e.updateRules(listOf(BridgeRule("open", ProtocolType.MESHTASTIC, 0, ProtocolType.MESHCORE, 0)))
        e.blocked = { p, id -> p == ProtocolType.MESHTASTIC && id == "!bad00000" }
        e.handleIncoming(MeshPacket("1", ProtocolType.MESHTASTIC, "!bad00000", "Spammer", null, 0, MeshPayload.Text("spam")), mt)
        assertTrue(mc.sent.isEmpty())
        assertEquals("Not passed on: blocked sender", e.stats.value.lastEvent)
        e.handleIncoming(MeshPacket("2", ProtocolType.MESHTASTIC, "!a11ce000", "Alice", null, 0, MeshPayload.Text("hello")), mt)
        assertEquals(1, mc.sent.size)
    }

    @Test fun termsPointsAndReasonsAreTranslated() {
        val keys = Terms.POINTS + ReportReason.entries.map { it.label } + SOS_NOTE
        for (lang in listOf("es", "nb")) {
            I18n.override = lang
            for (k in keys) assertNotEquals("$lang: $k", k, tr(k))
        }
    }

    @Test fun policyTranslationsAreComplete() {
        assertEquals("Spanish and Norwegian cover the same strings", I18nPolicy.es.keys, I18nPolicy.nb.keys)
        for ((k, v) in I18nPolicy.es + I18nPolicy.nb.mapKeys { "nb:" + it.key }) {
            assertTrue("blank translation for $k", v.isNotBlank())
            val en = k.removePrefix("nb:")
            assertEquals("placeholders kept in $k", Regex("%[sd]").findAll(en).count(), Regex("%[sd]").findAll(v).count())
        }
        I18n.override = "nb"; assertEquals("Personvern og data", tr("Privacy and data"))
        I18n.override = "es"; assertEquals("Privacidad y datos", tr("Privacy and data"))
    }
}
