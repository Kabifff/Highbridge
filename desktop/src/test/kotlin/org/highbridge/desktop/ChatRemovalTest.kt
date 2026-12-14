// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import org.highbridge.app.ui.ChatRemoval
import org.highbridge.app.ui.ChatRemoval.Choice
import org.highbridge.app.ui.I18n
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The chat list's long-press and right-click menu: delete a chat or channel, leave it with its messages, or delete only the messages. */
class ChatRemovalTest {
    @AfterTest fun reset() { I18n.override = null }

    @Test fun channelsOnARadioCanBeDeletedLeftOrEmptied() {
        assertEquals(listOf(Choice.DELETE, Choice.LEAVE_KEEP, Choice.CLEAR), ChatRemoval.choices("MESHTASTIC:ch:2", onRadio = true, hasMessages = true))
        assertEquals(listOf(Choice.DELETE, Choice.LEAVE_KEEP, Choice.CLEAR), ChatRemoval.choices("MESHCORE:ch:1", onRadio = true, hasMessages = true))
        // Nothing to empty in a quiet channel, but it can still be left.
        assertEquals(listOf(Choice.DELETE, Choice.LEAVE_KEEP), ChatRemoval.choices("MESHCORE:ch:1", onRadio = true, hasMessages = false))
        assertTrue(ChatRemoval.leavesRadio("MESHTASTIC:ch:7", true))
    }

    @Test fun thePrimaryChannelAndOthersThatCantBeLeftOnlyLoseTheirMessages() {
        assertEquals(listOf(Choice.CLEAR), ChatRemoval.choices("MESHTASTIC:ch:0", onRadio = true, hasMessages = true))
        assertEquals(listOf(Choice.CLEAR), ChatRemoval.choices("MESHCORE:ch:0", onRadio = true, hasMessages = true))
        assertEquals(listOf(Choice.CLEAR), ChatRemoval.choices("RETICULUM:ch:3", onRadio = true, hasMessages = true))
        assertEquals(emptyList(), ChatRemoval.choices("MESHTASTIC:ch:0", onRadio = true, hasMessages = false))
        assertFalse(ChatRemoval.leavesRadio("MESHTASTIC:ch:0", true))
        assertFalse(ChatRemoval.leavesRadio("RETICULUM:ch:3", true))
    }

    @Test fun privateChatsAndLeftChannelsCanBeDeletedOrLeft() {
        assertEquals(listOf(Choice.DELETE, Choice.LEAVE_KEEP), ChatRemoval.choices("MESHTASTIC:dm:!a1b2c3d4", onRadio = false, hasMessages = true))
        // A channel no longer on a radio is only its history now.
        assertEquals(listOf(Choice.DELETE, Choice.LEAVE_KEEP), ChatRemoval.choices("MESHCORE:ch:4", onRadio = false, hasMessages = true))
        assertFalse(ChatRemoval.leavesRadio("MESHCORE:ch:4", false))
        assertFalse(ChatRemoval.leavesRadio("MESHTASTIC:dm:!a1b2c3d4", true))
    }

    @Test fun labelsAndQuestionsFitWhatHappens() {
        I18n.override = "en"
        assertEquals("Delete channel", ChatRemoval.label(Choice.DELETE, "MESHTASTIC:ch:2", true))
        assertEquals("Leave channel, keep messages", ChatRemoval.label(Choice.LEAVE_KEEP, "MESHTASTIC:ch:2", true))
        assertEquals("Delete messages only", ChatRemoval.label(Choice.CLEAR, "MESHTASTIC:ch:0", true))
        assertEquals("Delete chat", ChatRemoval.label(Choice.DELETE, "MESHCORE:dm:ab12", false))
        assertEquals("Leave chat, keep messages", ChatRemoval.label(Choice.LEAVE_KEEP, "MESHCORE:dm:ab12", false))
        assertEquals("Leave Hams?", ChatRemoval.confirmTitle(Choice.LEAVE_KEEP, "MESHTASTIC:ch:2", true, "Hams"))
        // Leaving a private chat only takes it off the list, so nothing to confirm.
        assertNull(ChatRemoval.confirmTitle(Choice.LEAVE_KEEP, "MESHCORE:dm:ab12", false, "Ana"))
        assertEquals("Delete Ana?", ChatRemoval.confirmTitle(Choice.DELETE, "MESHCORE:dm:ab12", false, "Ana"))
        assertEquals("Leave", ChatRemoval.confirmButton(Choice.LEAVE_KEEP))
        assertEquals("Delete", ChatRemoval.confirmButton(Choice.CLEAR))
    }

    @Test fun everyLineIsTranslated() {
        val convs = listOf("MESHTASTIC:ch:2" to true, "MESHCORE:dm:ab12" to false)
        fun all(): List<String> = convs.flatMap { (conv, onRadio) ->
            Choice.values().flatMap { c ->
                listOfNotNull(ChatRemoval.label(c, conv, onRadio), ChatRemoval.confirmTitle(c, conv, onRadio, "X"), ChatRemoval.confirmText(c, conv, onRadio),
                    ChatRemoval.confirmButton(c), ChatRemoval.doneText(c, conv, onRadio, "X"))
            }
        }
        I18n.override = "en"
        val english = all()
        for (lang in listOf("es", "nb", "fr", "de")) {
            I18n.override = lang
            all().zip(english).forEach { (t, en) -> assertNotEquals(en, t, "$lang is missing \"$en\"") }
            assertNotEquals("Chat options", org.highbridge.app.ui.tr("Chat options"), lang)
        }
    }

    @Test fun aLeftChatComesBackWithItsNextMessage() {
        val left = ChatRemoval.leave(emptyMap(), "MESHTASTIC:dm:!a1b2c3d4", 1_000L)
        assertFalse(ChatRemoval.shown(left, "MESHTASTIC:dm:!a1b2c3d4", 1_000L))
        assertTrue(ChatRemoval.shown(left, "MESHTASTIC:dm:!a1b2c3d4", 1_001L))
        assertTrue(ChatRemoval.shown(left, "MESHCORE:dm:ab12", 0L))
        assertEquals(left, ChatRemoval.decode(ChatRemoval.encode(left)))
        assertEquals(emptyMap(), ChatRemoval.decode("broken\n=5\nx=notanumber"))
    }
}
