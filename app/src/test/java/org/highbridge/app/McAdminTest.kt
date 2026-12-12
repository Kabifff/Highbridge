// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.highbridge.core.protocol.MeshCorePresets
import org.highbridge.core.protocol.NoticeKind
import org.highbridge.core.protocol.RadioEvent
import org.highbridge.protocol.meshcore.MC
import org.highbridge.protocol.meshcore.MeshCoreLink
import org.highbridge.protocol.meshcore.MeshCoreRadio
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The companion from [FakeCompanion] plus a repeater on the far side of the mesh, answering command-line requests
 * the way simple_repeater does (including dropping a command whose timestamp isn't newer than the last one), and a
 * direct-message peer whose receipts can be held back to exercise retries.
 */
class MeshFake : FakeCompanion() {
    val repeaterKey = ByteArray(32) { (0x50 + it).toByte() }
    val peerKey = ByteArray(32) { (0x70 + it).toByte() }
    val rpt = linkedMapOf("name" to "Hilltop", "lat" to "44.95", "lon" to "-93.06", "repeat" to "on", "flood.max" to "64",
        "path.hash.mode" to "0", "advert.interval" to "0", "flood.advert.interval" to "12", "guest.password" to "hello",
        "owner.info" to "Owner|stpaulmesh.com", "loop.detect" to "off", "radio" to "910.525,62.5,7,5")
    var lastTs = 0
    var dropped = 0
    var adminPassword = "password"
    val regionsAllowed = mutableListOf("*", "twincities"); val regionsDenied = mutableListOf<String>()
    val inbox = ArrayDeque<ByteArray>()
    val sends = mutableListOf<Pair<Int, Int>>()   // (attempt, timestamp) of direct messages to the peer
    var ackOnAttempt = -1                         // the attempt whose receipt comes back; -1 = none ever
    var femRx = true

    init {
        contacts += C(repeaterKey, 2, 0, 1, byteArrayOf(0x33) + ByteArray(63), "Hilltop")
        contacts += C(peerKey, 1, 0, 2, byteArrayOf(0x33, 0x44) + ByteArray(62), "Friend")
        contacts += C(ByteArray(32) { 0x7E }, 1, MC.CONTACT_FAVORITE, 0xFF, ByteArray(64), "Fav")
    }

    private fun ackCode(attempt: Int, ts: Int) = (ts * 31 + attempt)
    private fun push(f: ByteArray, ms: Long = 30) { scope.launch { delay(ms); incoming.emit(f) } }

    private fun repeaterAnswer(cmd: String): String = when {
        cmd.startsWith("get ") -> rpt[cmd.removePrefix("get ")]?.let { "> $it" } ?: "unknown config: ${cmd.removePrefix("get ")}"
        cmd.startsWith("set ") -> {
            val k = cmd.removePrefix("set ").substringBefore(' '); val v = cmd.removePrefix("set $k ").trim()
            when {
                k == "flood.max" && (v.toIntOrNull() ?: 99) > 64 -> "Error, max 64"
                k == "path.hash.mode" && (v.toIntOrNull() ?: 9) > 2 -> "Error, must be 0,1, or 2"
                k in rpt -> { rpt[k] = v; "OK" }
                else -> "unknown config: $k"
            }
        }
        cmd.startsWith("password ") -> { adminPassword = cmd.removePrefix("password "); "password now: $adminPassword" }
        cmd == "neighbors" -> "50515253:12:26\n99887766:400:-8"
        cmd == "region list allowed" -> regionsAllowed.joinToString(",") + ","
        cmd == "region list denied" -> if (regionsDenied.isEmpty()) "-none-" else regionsDenied.joinToString(",") + ","
        cmd == "region home" -> " home is twincities"
        cmd == "region default" -> " default scope is <null>"
        cmd.startsWith("region denyf ") -> cmd.removePrefix("region denyf ").let { n -> if (regionsAllowed.remove(n)) { regionsDenied += n; "OK" } else "Err - unknown region" }
        cmd.startsWith("region put ") -> { regionsAllowed += cmd.removePrefix("region put "); "OK - (flood allowed)" }
        cmd == "region save" -> "OK"
        cmd == "clock sync" -> "OK - clock set: 12:00 - 1/12/2026 UTC"
        else -> "Unknown command"
    }

    override fun cli(cmd: String): String = when {
        cmd == "get radio.fem.rxgain" -> "> " + if (femRx) "on" else "off"
        cmd.startsWith("set radio.fem.rxgain ") -> { femRx = cmd.endsWith("on"); "OK - LoRa FEM RX gain ${if (femRx) "on" else "off"}" }
        cmd == "get radio.fem.txgain" -> "Error: unsupported"
        else -> super.cli(cmd)
    }

    override fun handle(f: ByteArray): List<ByteArray> {
        val len = f.size
        return when (f[0].toInt() and 0xFF) {
            2 -> {
                val type = f[1].toInt(); val attempt = f[2].toInt(); val ts = u32(f, 3); val to = f.copyOfRange(7, 13)
                val text = String(f, 13, len - 13)
                val flood = contacts.firstOrNull { it.key.copyOf(6).contentEquals(to) }?.outPathLen == 0xFF
                val sent = le(10).put(6).put(if (flood) 1 else 0).putInt(ackCode(attempt, ts)).putInt(0).array()
                if (to.contentEquals(repeaterKey.copyOf(6)) && type == MC.TXT_CLI_DATA) {
                    if (ts <= lastTs) dropped++ else {
                        lastTs = ts
                        val answer = repeaterAnswer(text)
                        inbox.addLast(le(16 + answer.toByteArray().size).put(16).put(24).put(0).put(0).put(repeaterKey.copyOf(6)).put(1)
                            .put(MC.TXT_CLI_DATA.toByte()).putInt(ts + 1).put(answer.toByteArray()).array())
                        push(byteArrayOf(0x83.toByte()))
                    }
                } else if (to.contentEquals(peerKey.copyOf(6))) {
                    sends += attempt to ts
                    if (attempt == ackOnAttempt) push(le(5).put(0x82.toByte()).putInt(ackCode(attempt, ts)).array(), 120)
                }
                listOf(sent)
            }
            10 -> listOf(inbox.removeFirstOrNull() ?: byteArrayOf(10))
            15 -> { val k = f.copyOfRange(1, 33); if (contacts.removeIf { it.key.contentEquals(k) }) listOf(ok()) else listOf(err(2)) }
            50 -> {
                val tag = 0x5EED
                if (f[33].toInt() == MC.REQ_ACCESS_LIST)
                    push(le(6 + 14).put(0x8C.toByte()).put(0).putInt(tag).put(peerKey.copyOf(6)).put(3).put(ByteArray(6) { 0x7E }).put(1).array())
                listOf(le(10).put(6).put(0).putInt(tag).putInt(0).array())
            }
            else -> super.handle(f)
        }
    }
}

class McAdminTest {
    @org.junit.Test
    fun remoteAdminRetriesAndBackups() = runBlocking {
        fails = 0
        withTimeout(90_000) {
            val fw = MeshFake()
            val mc = MeshCoreRadio(MeshCoreLink(fw, false))
            mc.ackMarginMs = 150; mc.minAckWaitMs = 300
            check("Admin fake connects", mc.connect("fake").isSuccess)
            mc.loadSettings()
            val rpt = MC.hex(fw.repeaterKey, 6)
            val peer = MC.hex(fw.peerKey, 6)

            // Remote settings: each "get" is answered, in order, even when asked back to back in the same second.
            val names = listOf("name", "flood.max", "path.hash.mode", "owner.info", "loop.detect").map { mc.remoteGet(rpt, it) }
            check("Remote get: values come back in order", names == listOf("Hilltop", "64", "0", "Owner|stpaulmesh.com", "off"))
            check("Remote get: no command dropped as a repeat", fw.dropped == 0)
            check("Remote get: unknown setting is null", mc.remoteGet(rpt, "bridge.enabled") == null)
            check("Remote set: path hash 2 bytes", mc.remoteSet(rpt, "set path.hash.mode 1", "Path hash").isSuccess && fw.rpt["path.hash.mode"] == "1")
            check("Remote set: refusal comes back as a failure with its words", mc.remoteSet(rpt, "set flood.max 99", "Flood max").exceptionOrNull()?.message?.contains("max 64") == true)
            check("Remote set: admin password", mc.remoteSet(rpt, "password s3cret", "Admin").isSuccess && fw.adminPassword == "s3cret")
            check("Remote clock sync", mc.remoteSet(rpt, "clock sync", "Clock").getOrNull()?.startsWith("OK") == true)
            val nb = mc.neighbours(rpt).getOrNull()
            check("Neighbours parsed with SNR / 4", nb?.size == 2 && nb[0].prefixHex == "50515253" && nb[0].snr == 6.5f && nb[1].secondsAgo == 400L && nb[1].snr == -2f)
            check("Region names parsed", MC.parseRegionNames(mc.remoteAsk(rpt, "region list allowed") ?: "") == listOf("*", "twincities") &&
                MC.parseRegionNames(mc.remoteAsk(rpt, "region list denied") ?: "x").isEmpty())
            check("Region deny moves it", mc.remoteSet(rpt, "region denyf twincities", "Region").isSuccess && fw.regionsDenied == listOf("twincities"))
            val acl = mc.accessList(rpt).getOrNull()
            check("Access list from a binary answer", acl == listOf(MC.hex(fw.peerKey, 6) to 3, "7e7e7e7e7e7e" to 1))

            // Direct messages: no receipt → 5 tries with one timestamp, the path reset before the last, then failed.
            fw.ackOnAttempt = -1
            val failed = async { withTimeoutOrNull(20_000) { mc.events.filterIsInstance<RadioEvent.Ack>().first() } }
            val id1 = mc.sendText(0, "anyone there?", peer).getOrThrow()
            val ack1 = failed.await()
            check("Retry: 5 tries on a known path", fw.sends.size == 5 && fw.sends.map { it.second }.toSet().size == 1)
            check("Retry: attempts count up (capped at 3)", fw.sends.map { it.first } == listOf(0, 1, 2, 3, 3))
            check("Retry: path reset before the last try", fw.log.indexOfLast { it[0].toInt() == 13 } in fw.log.indices &&
                fw.log.indexOfLast { it[0].toInt() == 13 } < fw.log.indexOfLast { it[0].toInt() == 2 })
            check("Retry: marked not delivered at the end", ack1?.packetId == id1 && ack1.delivered == false)

            // A receipt for the second try stops the retries and marks it delivered.
            fw.sends.clear(); fw.contacts.first { it.name == "Friend" }.outPathLen = 2; mc.refreshContacts(); fw.ackOnAttempt = 1
            val good = async { withTimeoutOrNull(20_000) { mc.events.filterIsInstance<RadioEvent.Ack>().first() } }
            val id2 = mc.sendText(0, "second try lands", peer).getOrThrow()
            val ack2 = good.await(); delay(800)
            check("Retry: stops once delivered", ack2?.packetId == id2 && ack2.delivered && fw.sends.size == 2)

            // Retries off: one try, then not delivered.
            fw.sends.clear(); mc.autoRetry = false; fw.ackOnAttempt = -1
            val one = async { withTimeoutOrNull(10_000) { mc.events.filterIsInstance<RadioEvent.Ack>().first() } }
            mc.sendText(0, "just once", peer).getOrThrow()
            check("No retry: one send, then failed", one.await()?.delivered == false && fw.sends.size == 1)
            mc.autoRetry = true

            // A chosen number of tries, and stopping a message that's still being tried.
            fw.sends.clear(); mc.directAttempts = 2; mc.floodAttempts = 2; fw.ackOnAttempt = -1
            val two = async { withTimeoutOrNull(10_000) { mc.events.filterIsInstance<RadioEvent.Ack>().first() } }
            mc.sendText(0, "two tries", peer).getOrThrow()
            check("Retry: the number of tries set", two.await()?.delivered == false && fw.sends.size == 2)
            mc.directAttempts = 5; mc.floodAttempts = 3
            fw.sends.clear(); fw.ackOnAttempt = -1
            val stopped = async { withTimeoutOrNull(10_000) { mc.events.filterIsInstance<RadioEvent.Ack>().first() } }
            val id3 = mc.sendText(0, "never mind", peer).getOrThrow()
            delay(100)
            check("Stop trying: accepted while waiting for a receipt", mc.stopRetrying(id3))
            val s3 = stopped.await()
            check("Stop trying: not delivered, no more tries", s3?.packetId == id3 && s3.delivered == false && s3.reason == "Stopped trying" && fw.sends.size == 1)
            check("Stop trying: nothing left to stop", !mc.stopRetrying(id3))

            // Radio clock: messages use the radio's time when asked.
            fw.sends.clear(); fw.clock = 1_900_000_000L; mc.loadSettings(); mc.useRadioClock = true; mc.autoRetry = false
            mc.sendText(0, "by the radio's clock", peer).getOrThrow(); delay(100)
            check("Radio clock stamps the message", kotlin.math.abs((fw.sends.first().second.toLong() and 0xFFFFFFFFL) - 1_900_000_000L) < 5)
            mc.useRadioClock = false; mc.autoRetry = true

            // Notices: a full contact list.
            val notice = async { withTimeoutOrNull(5_000) { mc.events.filterIsInstance<RadioEvent.Notice>().first() } }
            delay(50); fw.incoming.emit(byteArrayOf(0x90.toByte()))
            check("Notice: contacts full", notice.await()?.kind == NoticeKind.CONTACTS_FULL)

            // Front-end gain and presets with a path hash size.
            check("FEM rx gain read and changed", mc.settings.value.advanced?.femRxGain == true && mc.settings.value.advanced?.femTxGain == null &&
                mc.setFemRxGain(false).isSuccess && !fw.femRx)
            val canada = MeshCorePresets.ALL.first { it.name == "Canada" }
            check("Preset with 3-byte paths sets path hash mode 2", mc.applyPreset(canada, 22).isSuccess && fw.pathHashMode == 2)
            check("Preset without a size leaves it", mc.applyPreset(MeshCorePresets.ALL.first { it.name == "USA" }, 22).isSuccess && fw.pathHashMode == 2)
            check("Every preset is legal for its band", MeshCorePresets.ALL.all { MeshCorePresets.validate(it).isEmpty() })
            check("Hop limits per hash size", MC.maxHops(1) == 63 && MC.maxHops(2) == 32 && MC.maxHops(3) == 21)

            // Backups: chosen parts only; identity and contacts only when asked for.
            check("Name for the backup", mc.setName("Kitchen node").isSuccess)
            val plain = mc.exportConfig("#twincities")
            check("Backup default has no key or contacts", !plain.contains("private_key_hex") && !plain.contains("\"contacts\"") && plain.contains("path_hash_mode"))
            val all = mc.exportConfig("#twincities", MeshCoreRadio.BackupPart.entries.toSet(), mc.exportPrivateKey().getOrThrow())
            check("Backup parts read back", mc.backupParts(all) == MeshCoreRadio.BackupPart.entries.toSet() - MeshCoreRadio.BackupPart.POSITION)
            val fresh = FakeCompanion()
            val mc2 = MeshCoreRadio(MeshCoreLink(fresh, false))
            check("Second radio connects", mc2.connect("fake").isSuccess); mc2.loadSettings()
            val r = mc2.importConfig(all, parts = setOf(MeshCoreRadio.BackupPart.OTHER, MeshCoreRadio.BackupPart.CONTACTS, MeshCoreRadio.BackupPart.PRIVATE_KEY))
            check("Restore: chosen parts only", r.isSuccess && r.getOrNull() == null && fresh.pathHashMode == 2 && fresh.contacts.size == fw.contacts.size &&
                fresh.privateKey.contentEquals(fw.privateKey) && fresh.nodeName != fw.nodeName)
            check("Restore: favorite flag kept", fresh.contacts.first { it.name == "Fav" }.flags == MC.CONTACT_FAVORITE)

            // Purge: favorites kept, then all.
            check("Purge keeps favorites", mc.purgeContacts(keepFavorites = true).getOrNull() == 3 - 1 && fw.contacts.map { it.name } == listOf("Fav"))
            check("Purge all", mc.purgeContacts(keepFavorites = false).getOrNull() == 1 && fw.contacts.isEmpty())

            // Message parsing: hops and hash size from the path byte.
            val m = MC.Message(true, 0, null, (1 shl 6) or 3, 0, 0, "x", null)
            check("Message: 3 hops of 2 bytes", m.hops == 3 && m.hashSize == 2 && MC.Message(true, 0, null, 0xFF, 0, 0, "x", null).hops == null)
        }
        println("ALL ${if (fails == 0) "PASSED" else "FAILED ($fails)"}")
        org.junit.Assert.assertEquals(0, fails)
    }
}
