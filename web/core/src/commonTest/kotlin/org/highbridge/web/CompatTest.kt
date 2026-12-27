// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.web

import org.highbridge.core.protocol.EncryptedChannel
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.core.protocol.StPaulQuickJoin
import org.highbridge.protocol.meshcore.MC
import org.highbridge.protocol.meshcore.MeshReactions
import org.highbridge.protocol.meshtastic.MeshtasticSerialLink
import org.highbridge.protocol.meshtastic.StreamDeframer
import org.highbridge.web.compat.JFormat
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
private fun ByteArray.hex() = joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }

/** The Java stand-ins must give exactly the JDK's answers, or the radios would see different bytes. */
class CompatTest {
    @Test fun aesMatchesFips197() {
        val c = javax.crypto.Cipher.getInstance("AES/ECB/NoPadding")
        c.init(javax.crypto.Cipher.ENCRYPT_MODE, javax.crypto.spec.SecretKeySpec(hex("000102030405060708090a0b0c0d0e0f"), "AES"))
        assertEquals("69c4e0d86a7b0430d8cdb78070b4c55a", c.doFinal(hex("00112233445566778899aabbccddeeff")).hex())
        val c256 = javax.crypto.Cipher.getInstance("AES/ECB/NoPadding")
        c256.init(javax.crypto.Cipher.ENCRYPT_MODE, javax.crypto.spec.SecretKeySpec(hex("000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f"), "AES"))
        assertEquals("8ea2b7ca516745bfeafc49904b496089", c256.doFinal(hex("00112233445566778899aabbccddeeff")).hex())
        val d = javax.crypto.Cipher.getInstance("AES/ECB/NoPadding")
        d.init(javax.crypto.Cipher.DECRYPT_MODE, javax.crypto.spec.SecretKeySpec(hex("000102030405060708090a0b0c0d0e0f"), "AES"))
        assertEquals("00112233445566778899aabbccddeeff", d.doFinal(hex("69c4e0d86a7b0430d8cdb78070b4c55a")).hex())
    }

    @Test fun sha256AndHmacMatchTheStandards() {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", md.digest(ByteArray(0)).hex())
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", md.digest("abc".encodeToByteArray()).hex())
        assertEquals("248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1",
            md.digest("abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq".encodeToByteArray()).hex())
        val mac = javax.crypto.Mac.getInstance("HmacSHA256")
        mac.init(javax.crypto.spec.SecretKeySpec("Jefe".encodeToByteArray(), "HmacSHA256"))
        assertEquals("5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843", mac.doFinal("what do ya want for nothing?".encodeToByteArray()).hex())
    }

    @Test fun meshCoreChannelMessagesMatchAnIndependentImplementation() {
        // Built with Python's hashlib/hmac and the cryptography package for the "West Seventh" key.
        val secret = hex("56c32ef69e219934286ef2982c2db0fb")
        val expected = "1c4f5eb4f0261f550d366330afcf22c282ec0d8877e99a99d04659e0fd33acf8d6f7a3"
        assertEquals(28, MC.channelHash(secret))
        assertEquals(expected, MC.sealGroupText(secret, 1_764_000_000, "Hi from Highbridge web ✓").hex())
        val open = assertNotNull(MC.openGroupText(hex(expected), secret))
        assertEquals("Hi from Highbridge web ✓", open.text)
        assertNull(MC.openGroupText(hex(expected), hex("38c409b78d876636ded00d0fd99a9a90")))
    }

    @Test fun reactionHashesMatchOtherApps() {
        // Same expectations as the Android app's McReactionsTest.
        assertEquals("kkqqvesy", MeshReactions.hash("Hello mesh", 1_764_000_000))
        assertEquals("9rzx17v5", MeshReactions.untimedHash("Room hello"))
        assertEquals("5a03", MeshReactions.shortHash(1_764_000_000, "Alice", "Hello mesh"))
        assertEquals(210078619L, MeshReactions.dartHash("Alice"))
        assertEquals(1L, MeshReactions.dartHash(""))
    }

    @Test fun formatBehavesLikeTheJdk() {
        assertEquals("ff", JFormat.format("%02x", (-1).toByte()))
        assertEquals("0a", JFormat.format("%02x", 10.toByte()))
        assertEquals("!ffffffff", JFormat.format("!%08x", -1))
        assertEquals("!0000abcd", JFormat.format("!%08x", 0xabcd))
        assertEquals("2.3", JFormat.format("%.1f", 2.25))
        assertEquals("1.01", JFormat.format("%.2f", 1.005))
        assertEquals("910.525", JFormat.format("%.3f", 910.525))
        assertEquals("-0.50", JFormat.format("%.2f", -0.5))
        assertEquals("44.95370, -93.09000", JFormat.format("%.5f, %.5f", 44.9537, -93.09))
        assertEquals("  7|7  |007", JFormat.format("%3d|%-3d|%03d", 7, 7, 7))
        assertEquals("50% RH", JFormat.format("%.0f%% RH", 49.6))
        assertEquals("a – b MHz", JFormat.format("%s – %s MHz", "a", "b"))
        assertEquals("SF7, CR5", JFormat.format("SF%d, CR%d", 7, 5))
        assertEquals("1,234,567", JFormat.format("%,d", 1234567))
        assertEquals("1.50e+03", JFormat.format("%.2e", 1500.0))
        assertFailsWith<IllegalArgumentException> { JFormat.format("%d", "x") }
    }

    @Test fun byteBufferKeepsByteOrder() {
        val le = java.nio.ByteBuffer.allocate(8).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(0x01020304).putShort(0x0506).array()
        assertEquals("0403020106050000", le.hex())
        val be = java.nio.ByteBuffer.allocate(4).putInt(0x01020304).array()
        assertEquals("01020304", be.hex())
        val w = java.nio.ByteBuffer.wrap(hex("ff0403020100"), 1, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        assertEquals(0x01020304, w.int)
        assertEquals(0x0201, java.nio.ByteBuffer.wrap(hex("000102")).order(java.nio.ByteOrder.LITTLE_ENDIAN).getShort(1).toInt())
        assertEquals(910.525f, java.nio.ByteBuffer.allocate(4).putFloat(910.525f).also { it.flip() }.float)
    }

    @Test fun base64UrlAndUuidLikeTheJdk() {
        val b = hex("fbff00")
        assertEquals("-_8A", java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(b))
        assertEquals("+/8A", java.util.Base64.getEncoder().encodeToString(b))
        assertEquals("AQ==", java.util.Base64.getEncoder().encodeToString(byteArrayOf(1)))
        assertContentEquals(byteArrayOf(1), java.util.Base64.getDecoder().decode("AQ"))
        assertContentEquals(b, java.util.Base64.getUrlDecoder().decode("-_8A"))
        assertFailsWith<IllegalArgumentException> { java.util.Base64.getUrlDecoder().decode("+/8A") }
        val u = java.util.UUID.randomUUID().toString()
        assertTrue(Regex("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}").matches(u), u)
        assertEquals("6ba1b218-15a8-461f-9fa8-5dcae273eafd", java.util.UUID.fromString("6ba1b218-15a8-461f-9fa8-5dcae273eafd").toString())
        assertEquals("St+Paul%21+%C3%A6", java.net.URLEncoder.encode("St Paul! æ", "UTF-8"))
        assertEquals("St Paul! æ", java.net.URLDecoder.decode("St+Paul%21+%C3%A6", "UTF-8"))
    }

    @Test fun jsonRoundTrips() {
        val o = org.json.JSONObject().put("name", "West \"7th\"\n").put("n", 3).put("big", 1_800_000_000_000L).put("f", 910.525)
            .put("ok", true).put("list", org.json.JSONArray().put(1).put("two")).put("none", org.json.JSONObject.NULL)
        val back = org.json.JSONObject(o.toString())
        assertEquals("West \"7th\"\n", back.getString("name"))
        assertEquals(3, back.getInt("n"))
        assertEquals(1_800_000_000_000L, back.getLong("big"))
        assertEquals(910.525, back.getDouble("f"))
        assertTrue(back.getBoolean("ok"))
        assertEquals("two", back.getJSONArray("list").getString(1))
        assertTrue(back.isNull("none"))
        assertEquals("", back.optString("missing"))
        assertEquals(5, back.optInt("missing", 5))
    }

    @Test fun meshtasticSerialFramesSurviveSplitting() {
        val frames = mutableListOf<ByteArray>()
        val logs = mutableListOf<String>()
        val d = StreamDeframer({ frames += it }, { logs += it })
        val payload = ByteArray(300) { it.toByte() }
        val stream = "INFO | booted\n".encodeToByteArray() + MeshtasticSerialLink.frame(payload) + MeshtasticSerialLink.frame(byteArrayOf(9))
        stream.forEach { d.feed(it) }
        assertEquals(2, frames.size)
        assertContentEquals(payload, frames[0])
        assertEquals(listOf("INFO | booted"), logs)
    }

    @Test fun stPaulChannelsAndLinks() {
        val mc = StPaulQuickJoin.meshCoreChannels()
        assertEquals(listOf("West Seventh", "St Paul"), mc.map { it.name })
        assertEquals("56c32ef69e219934286ef2982c2db0fb", mc[0].rawKeyBytes().hex())
        val mt = StPaulQuickJoin.meshtasticChannels()
        assertEquals(32, mt[0].rawKeyBytes().size)
        val made = EncryptedChannel.createRandom(ProtocolType.MESHCORE, 1, "Test Chan")
        assertEquals(16, made.rawKeyBytes().size)
        val link = EncryptedChannel.toMeshCoreUri(made)
        assertTrue(link.startsWith("meshcore://channel/add?name=Test%20Chan&secret="), link)
        assertEquals(made.keyBase64Url, EncryptedChannel.fromShareUri(link)?.keyBase64Url)
        assertEquals(made.keyBase64Url, EncryptedChannel.fromShareUri(made.toShareUri())?.keyBase64Url)
        // Hashtag channels: SHA-256 of "#name", as the MeshCore app makes them.
        val tag = EncryptedChannel.meshCoreHashtag("St Paul")
        assertEquals("#st-paul", tag.name)
        assertTrue(EncryptedChannel.isHashtag(tag))
        // An existing private channel typed in by name and secret.
        val typed = EncryptedChannel.meshCoreByName(" West Seventh ", "56C32EF6 9E219934 286EF298 2C2DB0FB")
        assertEquals(mc[0].name to mc[0].keyBase64Url, typed.name to typed.keyBase64Url)
    }
}
