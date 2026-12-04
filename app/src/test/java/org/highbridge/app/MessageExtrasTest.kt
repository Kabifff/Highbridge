// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app

import org.highbridge.app.ui.BlockList
import org.highbridge.app.ui.HeardCopy
import org.highbridge.app.ui.LinkPreviews
import org.highbridge.app.ui.MessageLocations
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageExtrasTest {
    @Test fun findsPlacesInMessages() {
        fun at(t: String) = MessageLocations.find(t)?.let { it.lat to it.lon }
        assertEquals(44.95372 to -93.09002, at("Meet at 44.95372, -93.09002 by the river"))
        assertEquals(44.9537 to -93.09, at("geo:44.9537,-93.09?z=15"))
        assertEquals(44.9537 to -93.09, at("https://maps.google.com/?q=44.9537,-93.0900"))
        assertEquals(44.9537 to -93.09, at("https://www.google.com/maps/@44.9537,-93.0900,15z"))
        assertEquals(44.9537 to -93.09, at("https://www.openstreetmap.org/#map=15/44.9537/-93.0900"))
        assertEquals(44.9537 to -93.09, at("Camp: 44.9537° N, 93.0900° W"))
        assertEquals(44.9537 to -93.09, at("44.9537, -93.0900"))
        // With compass letters, two decimals are enough (the form the manual shows).
        assertEquals(44.95 to -93.09, at("44.95°N 93.09°W"))
        assertEquals(44.95 to -93.09, at("Picnic at 44.95° N, 93.09° W"))
        assertEquals(-33.87 to 151.21, at("33.87°S 151.21°E"))
        assertEquals(59.91 to 10.75, at("Oslo 59.91º N 10.75º E"))
        listOf("Net at 19.30, 7.45 tonight", "Version 1.18, build 2", "Freq 910.525, 62.5 kHz", "0.000, 0.000", "95.12345, 10.12345", "call 651-555-0101",
            "Version 2.40, 5.10 notes", "Back at 10.30 now, 11.45 west side", "Tune 146.52 N 7.45 W", "95.12°N 10.12°E", "45.12°N 190.12°W",
            "44.9°N 93.1°W", "19.30, 7.45", "Freq 910.53 N, 62.50 E")
            .forEach { assertNull(it, MessageLocations.find(it)) }
    }

    @Test fun linksAndPageDetails() {
        assertEquals(listOf("https://stpaulmesh.com/highbridge.html"), LinkPreviews.links("See https://stpaulmesh.com/highbridge.html."))
        assertEquals(listOf("https://a.example/x", "http://b.example"), LinkPreviews.links("(https://a.example/x) and http://b.example, ok"))
        assertTrue(LinkPreviews.isImageUrl("https://i.example/cat.GIF"))
        assertTrue(LinkPreviews.isImageUrl("https://i.example/p.jpg?w=200"))
        assertFalse(LinkPreviews.isImageUrl("https://i.example/page.html"))
        val head = """<html><head><title>Fallback &amp; title</title>
            <meta property="og:title" content="Saint Paul Mesh">
            <meta content='Community &quot;mesh&quot; radio' name='description'>
            <META PROPERTY="og:image" CONTENT="/img/hero.png"/></head><body><meta property="og:title" content="not this"></body>"""
        val m = LinkPreviews.metaTags(head)
        assertEquals("Saint Paul Mesh", m["og:title"]); assertEquals("Community \"mesh\" radio", m["description"]); assertEquals("/img/hero.png", m["og:image"])
        assertEquals("Ö & ✓", LinkPreviews.unescape("&#214; &amp; &#x2713;"))
    }

    @Test fun previewsStayOffThisNetwork() {
        listOf("http://example.com/", "https://127.0.0.1/", "https://192.168.1.1/admin", "https://10.0.0.5/", "https://[::1]/", "https://169.254.1.1/",
            "https://user:pw@1.1.1.1/", "ftp://1.1.1.1/", "https://100.64.0.1/", "https://100.127.255.254/", "https://0.1.2.3/").forEach { assertFalse(it, LinkPreviews.allowed(it)) }
        assertTrue(LinkPreviews.allowed("https://1.1.1.1/"))
        assertTrue(LinkPreviews.allowed("https://100.128.0.1/"))
    }

    @Test fun repeatsKeepOneCopyPerPath() {
        var s: String? = null
        s = HeardCopy.add(s, HeardCopy(listOf("1a", "2b"), 6.5f, -97, 1))
        s = HeardCopy.add(s, HeardCopy(listOf("1a", "2b"), 7f, -90, 2))
        s = HeardCopy.add(s, HeardCopy(listOf("3c"), -2.25f, -118, 3))
        val list = HeardCopy.decode(s)
        assertEquals(2, list.size)
        assertEquals(HeardCopy(listOf("1a", "2b"), 6.5f, -97, 1), list[0])
        assertEquals(HeardCopy(listOf("3c"), -2.25f, -118, 3), list[1])
        assertEquals(emptyList<HeardCopy>(), HeardCopy.decode(null))
    }

    @Test fun blockListNames() {
        assertEquals("MC · Bob", BlockList.label(BlockList.key("MESHCORE", "name:Bob")))
        assertEquals("MT · !a1b2c3d4", BlockList.label("MESHTASTIC:!a1b2c3d4"))
        assertEquals(setOf("MESHCORE:name:Bob"), BlockList.fromJson(BlockList.toJson(setOf("MESHCORE:name:Bob"))))
    }

    private data class Msg(val id: String, val from: String, val text: String, val mine: Boolean = false, val replyTo: String? = null, val emoji: Boolean = false)

    @Test fun quotesNeverShowBlockedSenders() {
        val blocked = setOf(BlockList.key("MESHCORE", "name:Mallory"))
        val msgs = listOf(
            Msg("1", "name:Mallory", "Something nasty"),
            Msg("2", "name:Ann", "Ignore that", replyTo = "1"),
            Msg("3", "name:Ann", "Lunch at noon?"),
            Msg("4", "name:Bob", "Sure", replyTo = "3"),
            Msg("5", "me", "Count me in", mine = true, replyTo = "2"),
            Msg("6", "name:Mallory", "👎", replyTo = "3", emoji = true),
            Msg("7", "name:Bob", "👍", replyTo = "3", emoji = true))
        val q = BlockList.quotable(msgs, blocked, { it.id }) { if (it.mine) null else BlockList.key("MESHCORE", it.from) }
        assertNull("a reply to a blocked sender quotes nothing of theirs", msgs[1].replyTo?.let { q[it] })
        assertEquals("Lunch at noon?", msgs[3].replyTo?.let { q[it] }?.text)
        assertEquals("your own messages are always quotable", setOf("1", "2", "3", "4", "5", "6", "7") - setOf("1", "6"), q.keys)
        assertEquals("only reactions from people you haven't blocked", listOf("👍"), q.values.filter { it.emoji && it.replyTo == "3" }.map { it.text })
        // Unblocking brings the stored message back into the quote, unchanged.
        val after = BlockList.quotable(msgs, emptySet(), { it.id }) { if (it.mine) null else BlockList.key("MESHCORE", it.from) }
        assertEquals(msgs.size, after.size)
        assertEquals("Something nasty", msgs[1].replyTo?.let { after[it] }?.text)
        // The lookup doesn't depend on a text search: a search that hides "Lunch" from the list still lets Bob's reply quote it.
        val searched = msgs.filter { "sure" in it.text.lowercase() }
        assertEquals(1, searched.size)
        assertEquals("Lunch at noon?", searched[0].replyTo?.let { q[it] }?.text)
    }
}
