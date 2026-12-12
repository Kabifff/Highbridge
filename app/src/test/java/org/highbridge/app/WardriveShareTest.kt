// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app

import org.highbridge.app.radio.Wardriver
import org.highbridge.app.ui.I18n
import org.highbridge.app.ui.screens.shareMessage
import org.highbridge.core.protocol.ProtocolType
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class WardriveShareTest {
    @After fun reset() { I18n.override = null; I18n.refreshSystem(Locale.ENGLISH) }

    @Test fun nothingPendingIsNotAnError() {
        I18n.override = "en"
        assertEquals("Nothing new to share: everything you recorded is already on the stpaulmesh.com map.",
            shareMessage(Wardriver.ShareResult(emptyMap(), null)))
    }

    @Test fun namesTheMapEachNetworkWentTo() {
        I18n.override = "en"
        assertEquals("Shared 12 samples with the MeshCore map",
            shareMessage(Wardriver.ShareResult(mapOf(ProtocolType.MESHCORE to 12), null)))
        assertEquals("Shared 1 sample with the Meshtastic map\nShared 3 samples with the MeshCore map",
            shareMessage(Wardriver.ShareResult(linkedMapOf(ProtocolType.MESHTASTIC to 1, ProtocolType.MESHCORE to 3), null)))
    }

    @Test fun errorsAreShown() {
        I18n.override = "en"
        assertEquals("Couldn't share with stpaulmesh.com: MeshCore: stpaulmesh.com answered HTTP 503",
            shareMessage(Wardriver.ShareResult(emptyMap(), "MeshCore: stpaulmesh.com answered HTTP 503")))
        assertEquals("Shared 5 samples with the Meshtastic map\nSome couldn't be sent: MeshCore: timeout",
            shareMessage(Wardriver.ShareResult(mapOf(ProtocolType.MESHTASTIC to 5), "MeshCore: timeout")))
    }

    @Test fun yourEndpointToo() {
        I18n.override = "en"
        assertEquals("Shared 2 samples with the MeshCore map\nSent 7 samples to your endpoint",
            shareMessage(Wardriver.ShareResult(mapOf(ProtocolType.MESHCORE to 2), null, forwarded = 7)))
        assertEquals("Couldn't send to your endpoint: data.example.org answered HTTP 401",
            shareMessage(Wardriver.ShareResult(emptyMap(), null, forwarded = null, forwardError = "data.example.org answered HTTP 401")))
        // Keeping coverage on the phone: nothing is said about the stpaulmesh.com map.
        assertEquals("Nothing new to send.", shareMessage(Wardriver.ShareResult(emptyMap(), null, forwarded = 0, mapOn = false)))
    }

    @Test fun translated() {
        I18n.override = "es"
        assertEquals("Se compartieron 4 muestras con el mapa de MeshCore",
            shareMessage(Wardriver.ShareResult(mapOf(ProtocolType.MESHCORE to 4), null)))
        I18n.override = "nb"
        assertEquals("Delte 4 målinger med MeshCore-kartet",
            shareMessage(Wardriver.ShareResult(mapOf(ProtocolType.MESHCORE to 4), null)))
    }
}
