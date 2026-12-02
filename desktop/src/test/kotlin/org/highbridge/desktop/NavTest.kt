// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import org.highbridge.core.protocol.ProtocolType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Back and forward work like a browser, and Back closes a page open inside a screen first. */
class NavTest {
    @Test fun backAndForward() {
        val n = Nav()
        assertFalse(n.canGoBack)
        n.screen = Screen.NODES; n.screen = Screen.MAP
        assertTrue(n.back()); assertEquals(Screen.NODES, n.screen)
        assertTrue(n.forward()); assertEquals(Screen.MAP, n.screen)
        assertFalse(n.forward())
        n.back(); n.screen = Screen.TOOLS
        assertFalse(n.canGoForward, "going somewhere new clears forward")
    }

    @Test fun subPagesCloseFirst() {
        val n = Nav()
        n.screen = Screen.RADIOS
        n.radioSettings = ProtocolType.MESHTASTIC to null
        assertTrue(n.closeSubPage()); assertEquals(Screen.RADIOS, n.screen)
        assertFalse(n.closeSubPage())
        n.radioSettings = ProtocolType.MESHCORE to null
        assertTrue(n.back()); assertEquals(Screen.RADIOS, n.screen)
        assertTrue(n.back()); assertEquals(Screen.CHATS, n.screen)
        assertFalse(n.back(), "nothing before Chats")
    }

    @Test fun backFromAnywhereEndsAtChats() {
        val n = Nav()
        n.screen = Screen.SETTINGS
        repeat(60) { n.screen = if (it % 2 == 0) Screen.MAP else Screen.NODES }
        while (n.back()) Unit
        assertEquals(Screen.CHATS, n.screen)
    }
}
