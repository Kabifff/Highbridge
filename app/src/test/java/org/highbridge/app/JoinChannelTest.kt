// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.highbridge.app.ui.theme.StPaulMeshTheme
import org.highbridge.core.protocol.EncryptedChannel
import org.highbridge.core.protocol.MeshRadio
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.protocol.meshcore.MC
import org.highbridge.protocol.meshcore.MeshCoreLink
import org.highbridge.protocol.meshcore.MeshCoreRadio
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** A companion radio that keeps each channel's name and secret, as the firmware does. */
class ChannelKeysCompanion : FakeCompanion() {
    val slots = java.util.concurrent.ConcurrentHashMap<Int, Pair<String, String>>().apply { put(0, "Public" to "8b3387e9c5cdea6ac9e5edbaa115cd72") }
    override fun handle(f: ByteArray): List<ByteArray> = when (f[0].toInt() and 0xFF) {
        MC.CMD_GET_CHANNEL -> {
            val idx = f[1].toInt() and 0xFF
            val (name, secret) = slots[idx] ?: ("" to "00".repeat(16))
            if (idx >= 8) listOf(err(2)) else listOf(le(50).put(18).put(idx.toByte()).put(name.toByteArray().copyOf(32)).put(MC.unhex(secret)).array())
        }
        MC.CMD_SET_CHANNEL -> {
            val name = String(f, 2, 32).trimEnd('\u0000')
            if (name.isEmpty()) slots.remove(f[1].toInt()) else slots[f[1].toInt()] = name to f.copyOfRange(34, 50).joinToString("") { "%02x".format(it) }
            listOf(ok())
        }
        else -> super.handle(f)
    }
}

/** Joining a MeshCore channel that already exists, from its name and secret. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h740dp-xhdpi")
class JoinChannelTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val secret = "00112233445566778899aabbccddeeff"
    private val fw = ChannelKeysCompanion()
    private val mc = MeshCoreRadio(MeshCoreLink(fw, false))

    @Suppress("UNCHECKED_CAST")
    private fun radios() = HighbridgeApp.instance.radios.let { r -> r.javaClass.getDeclaredField("_radios").apply { isAccessible = true }.get(r) as MutableStateFlow<Map<ProtocolType, MeshRadio>> }
    private fun plugIn() = runBlocking { check(mc.connect("fake").isSuccess); radios().value = mapOf(ProtocolType.MESHCORE to mc) }
    @After fun unplug() = runBlocking { radios().value = emptyMap(); mc.disconnect() }

    private fun show(route: String) {
        HighbridgeApp.instance.prefs.setOnboarded(true)
        compose.setContent { StPaulMeshTheme(darkTheme = false) { HighbridgeRoot(route) {} } }
        settle()
    }
    private fun settle(ms: Long = 1_500) { compose.mainClock.advanceTimeBy(ms); compose.waitForIdle() }
    private fun seen(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun shoot(name: String) {
        val dir = System.getenv("JOIN_SHOTS") ?: return
        val v = compose.activity.window.decorView; val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(android.graphics.Canvas(bmp))
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun nameAndSecretMakeTheSameChannelAsItsLink() {
        val c = EncryptedChannel.meshCoreByName(" Block Club ", " 00112233 44556677\n8899AABB CCDDEEFF ")
        assertEquals("Block Club", c.name)
        assertEquals(EncryptedChannel.AUTO_SLOT, c.slotIndex)
        assertEquals(EncryptedChannel.fromShareUri("meshcore://channel/add?name=Block%20Club&secret=$secret")!!.keyBase64Url, c.keyBase64Url)
        assertEquals(EncryptedChannel.meshCoreHashtag("#stpaul").keyBase64Url, EncryptedChannel.meshCoreByName("#stpaul", "").keyBase64Url)
        assertEquals("a # name can have its own secret", c.keyBase64Url, EncryptedChannel.meshCoreByName("#club", secret).keyBase64Url)
        for ((n, k) in listOf("Club" to "", "Club" to secret.drop(1), "Club" to secret + "00", "Club" to secret.dropLast(1) + "g", "" to secret, "x".repeat(32) to secret))
            assertThrows("$n / $k", IllegalArgumentException::class.java) { EncryptedChannel.meshCoreByName(n, k) }
    }

    @Test fun joinsInTheNextFreeSlotOnceOnly() = runBlocking {
        fw.slots[1] = "#bots" to "11".repeat(16)
        plugIn()
        val radios = HighbridgeApp.instance.radios
        assertNull(mc.slotWithSecret(MC.unhex(secret)))
        assertEquals(2, radios.applyChannel(EncryptedChannel.meshCoreByName("Block Club", secret)).getOrThrow().slotIndex)
        assertEquals("Block Club" to secret, fw.slots[2])
        // The same secret again, even under another name, is the same channel.
        val again = radios.applyChannel(EncryptedChannel.meshCoreByName("Club", secret)).getOrThrow()
        assertEquals(2 to "Block Club", again.slotIndex to again.name)
        assertEquals(setOf(0, 1, 2), fw.slots.keys.toSet())
        assertEquals(1, HighbridgeApp.instance.db.dao().channelsNow().count { it.slot == 2 })
    }

    @Test fun aWrongSecretIsExplainedAndNotSent() {
        plugIn(); show("channels")
        val list = compose.onAllNodes(hasScrollAction())[0]
        list.performScrollToNode(hasText("Join by name and key"))
        compose.onNode(hasText("Join by name and key")).performClick(); settle()
        compose.onNode(hasSetTextAction() and hasText("Name (or #hashtag)")).performTextInput("Block Club")
        compose.onNode(hasSetTextAction() and hasText("Secret (32 characters)")).performTextInput("1234")
        shoot("0_open")
        compose.onNode(hasText("Join")).performScrollTo().performClick(); settle()
        assertTrue(seen("A MeshCore secret is 32 characters")); shoot("1_error")
        assertEquals(setOf(0), fw.slots.keys.toSet())
        compose.onNode(hasSetTextAction() and hasText("1234")).performTextInput(secret.drop(4))
        settle(); assertFalse("the message goes away once it is corrected", seen("A MeshCore secret is 32 characters")); shoot("2_typed")
    }
}
