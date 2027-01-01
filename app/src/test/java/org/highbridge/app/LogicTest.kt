// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app

import org.highbridge.app.data.NotifySettings as NS
import org.highbridge.app.data.NotifyKind as K
import org.highbridge.core.protocol.*
import org.highbridge.core.media.*
import org.highbridge.feature.bridge.*
import org.highbridge.app.pro.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.highbridge.app.pro.TopologyBuilder
import org.highbridge.app.pro.Geo
import org.highbridge.app.pro.GeofenceRules
import org.highbridge.app.pro.Zambretti
import org.highbridge.app.pro.CwTimingDecoder

var fails = 0
fun check(name: String, ok: Boolean) { println((if (ok) "PASS " else "FAIL ") + name); if (!ok) fails++ }

class FakeTransport(override val protocol: ProtocolType, override val maxPayloadBytes: Int) : MeshTransport {
    val sent = mutableListOf<String>(); var n = 0
    override val connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    override val discoveredNodes = MutableStateFlow(emptyList<MeshNode>())
    override val channels = MutableStateFlow(emptyList<MeshChannel>())
    override val incomingPackets = MutableSharedFlow<MeshPacket>()
    override suspend fun connect(address: String) = Result.success(Unit)
    override suspend fun disconnect() {}
    override suspend fun sendText(channelIndex: Int, text: String, toNodeId: String?): Result<String> { sent += text; return Result.success("${protocol.shortTag}-${n++}") }
    override suspend fun sendBinary(channelIndex: Int, portId: Int, data: ByteArray, toNodeId: String?): Result<String> { sent += "BIN${data.size}"; return Result.success("${protocol.shortTag}-${n++}") }
}
fun pkt(p: ProtocolType, from: String, text: String, to: String? = null, id: String = java.util.UUID.randomUUID().toString()) =
    MeshPacket(id, p, from, from, to, 0, MeshPayload.Text(text))

class LogicTest {
@org.junit.Test
fun everything() = runBlocking {
    fails = 0
    // Regions
    check("27 Meshtastic regions (0-26)", MeshtasticRegion.entries.size == 27 && MeshtasticRegion.entries.map { it.code } == (0..26).toList())
    check("Unknown future region code doesn't crash", MeshtasticRegion.fromCode(33) == null)
    check("Suggest: Germany -> EU_868", MeshtasticRegion.suggestFor("de") == MeshtasticRegion.EU_868)
    check("Suggest: Japan -> JP; Brazil -> BR_902; Unknown -> null", MeshtasticRegion.suggestFor("JP") == MeshtasticRegion.JP && MeshtasticRegion.suggestFor("BR") == MeshtasticRegion.BR_902 && MeshtasticRegion.suggestFor("ZZ") == null)
    check("No country in two regions", MeshtasticRegion.entries.flatMap { it.countries }.let { it.size == it.toSet().size })
    check("Every MeshCore preset is legal for its band", MeshCorePresets.ALL.all { MeshCorePresets.validate(it).isEmpty() })
    check("Illegal MeshCore freq caught", MeshCorePresets.validate(MeshCorePresets.ALL[0].copy(frequencyKhz = 869_618)).isNotEmpty())
    check("Default region is UNSET, power = region default", MeshtasticLoRaConfig().region == MeshtasticRegion.UNSET && MeshtasticLoRaConfig().txPowerDbm == 0)
    check("TX power capped by region (JP 13 dBm)", MeshtasticLoRaConfig(region = MeshtasticRegion.JP, txPowerDbm = 30).effectiveTxPowerDbm == 13)
    check("St. Paul quick-join = US + Medium Fast", StPaulQuickJoin.meshtastic.preset == MeshtasticModemPreset.MEDIUM_FAST && StPaulQuickJoin.meshtastic.region == MeshtasticRegion.US)
    // Channels
    val ch = EncryptedChannel.createRandom(ProtocolType.MESHCORE, 1, "West Seventh")
    val back = EncryptedChannel.fromShareUri(ch.toShareUri())
    check("Share link round-trips (with space in name)", back != null && back.name == "West Seventh" && back.rawKeyBytes().size == 16)
    check("Meshtastic name >11 bytes rejected", runCatching { EncryptedChannel.createRandom(ProtocolType.MESHTASTIC, 0, "WestSeventhSt") }.isFailure)
    check("Meshtastic slot 8 rejected", EncryptedChannel.fromShareUri(EncryptedChannel.createRandom(ProtocolType.MESHTASTIC, 7, "a").toShareUri().replace("i=7", "i=8")) == null)
    // Media
    val data = ByteArray(1000) { it.toByte() }
    val frames = MediaChunker.split(data, MediaType.IMAGE_WEBP, transferId = 42)
    check("All frames <= 156 bytes", frames.all { it.size <= 156 })
    val r = MediaReassembler()
    frames.reversed().forEach { r.onFrameReceived("bob", it) }.let {}
    val r2 = MediaReassembler(); var done: ReassemblyEvent? = null
    for (f in frames.shuffled()) done = r2.onFrameReceived("bob", f)
    check("Reassembles out-of-order", done is ReassemblyEvent.Completed && (done as ReassemblyEvent.Completed).data.contentEquals(data))
    val bad = frames[0].copyOf(); bad[5] = (bad[5] + 1).toByte()
    check("Corrupted header (transferId) now rejected", MediaFrame.decode(bad) == null)
    val r3 = MediaReassembler(); r3.onFrameReceived("alice", frames[0]); r3.onFrameReceived("bob", frames[1])
    check("Two senders with same transferId don't mix", r3.missingChunks("alice", 42).size == frames.size - 1)
    val nack = MediaFrame.nack(MediaType.IMAGE_WEBP, 42, frames.size, listOf(2, 5))
    check("NACK builds and parses", (r3.onFrameReceived("bob", nack) as? ReassemblyEvent.NackReceived)?.missingChunks == listOf(2, 5))
    val manyMissing = (0 until 100).toList()
    val nackRotated = MediaFrame.nack(MediaType.IMAGE_WEBP, 42, 100, manyMissing, 70)
    val rotatedPayload = MediaFrame.decode(nackRotated)!!.payload
    check("NACK window rotates past the first 70 chunks", rotatedPayload.size == 140 && java.nio.ByteBuffer.wrap(rotatedPayload).short.toInt() == 70)
    check("Only supported Codec2 modes accepted", isSupportedCodec2Mode(4) && isSupportedCodec2Mode(5) && isSupportedCodec2Mode(8) && !isSupportedCodec2Mode(99))
    check("Oversize media refused", runCatching { MediaChunker.split(ByteArray(40_000), MediaType.BINARY_FILE) }.isFailure)
    // Bridge
    val mt = FakeTransport(ProtocolType.MESHTASTIC, 200); val mc = FakeTransport(ProtocolType.MESHCORE, 40)
    val eng = MeshBridgeEngine(mapOf(ProtocolType.MESHTASTIC to mt, ProtocolType.MESHCORE to mc), this)
    eng.handleIncoming(pkt(ProtocolType.MESHTASTIC, "alice", "ok"), mt)
    eng.handleIncoming(pkt(ProtocolType.MESHTASTIC, "bob", "ok"), mt)
    check("Same text from two people both bridged", mc.sent.size == 2)
    eng.handleIncoming(pkt(ProtocolType.MESHCORE, "bridge2", "[MT:alice] ok"), mc)
    check("Echo of alice's message blocked", mt.sent.isEmpty())
    eng.handleIncoming(pkt(ProtocolType.MESHTASTIC, "carol", "secret", to = "dave"), mt)
    check("Direct messages never bridged", mc.sent.size == 2)
    eng.handleIncoming(pkt(ProtocolType.MESHTASTIC, "erin", "x".repeat(100)), mt)
    check("Long text truncated to target limit", mc.sent.last().toByteArray().size <= 40)
    eng.handleIncoming(pkt(ProtocolType.MESHCORE, "frank", "hello"), mc)
    eng.handleIncoming(pkt(ProtocolType.MESHTASTIC, "x", "y", id = "MT-0"), mt)
    check("Own sent packet id not re-bridged", mt.sent.size == 1 && mc.sent.size == 3)
    eng.handleIncoming(pkt(ProtocolType.MESHCORE, "relay", "[MT:gina] hi there"), mc)
    check("No tag stacking", mt.sent.last() == "[MT:gina] hi there")
    check("UTF-8 truncation keeps whole characters", MeshBridgeEngine.truncateUtf8("héllo wörld ✓✓✓", 10).toByteArray().size <= 10)
    // Field tools
    val xml = AtakCotBridge.buildCotXml(MeshNode("1", "Bob \"<x>\" & co", "L", ProtocolType.MESHTASTIC, latitude = 44.9, longitude = -93.1))!!
    check("CoT XML escapes names", "<x>" !in xml && "&lt;x&gt;" in xml)
    javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml.byteInputStream()).also { check("CoT XML is well-formed", true) }
    val g = GpxTrackRecorder(); g.record(44.9, -93.1); val gpx = g.exportGpx("A & B <trip>")
    javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(gpx.byteInputStream()); check("GPX well-formed with odd name", true)
    var t = 0L; val am = AirtimeMonitor(MeshtasticRegion.EU_868) { t }
    am.recordTx(300_000); check("EU 868: 5 min/hr = 8.3%, warns at 80% of 10%", am.shouldWarn() && !am.mustHold())
    check("US has no duty limit", !AirtimeMonitor(MeshtasticRegion.US) { 0 }.apply { recordTx(3_000_000) }.mustHold())
    check("MeshCore reset path = 13 + 32-byte key", org.highbridge.protocol.meshcore.MC.resetPath(ByteArray(32)).let { it[0] == 13.toByte() && it.size == 33 })
    val cli = org.highbridge.protocol.meshcore.MC.remoteCli(ByteArray(6) { 7 }, "neighbors")
    check("MeshCore CLI frame: type 2, txt_type 1, len 13+text", cli[0] == 2.toByte() && cli[1] == 1.toByte() && cli.size == 13 + 9)
    // MeshCore #channels and share links
    fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    check("#mesh key matches MeshCore", hex(EncryptedChannel.meshCoreHashtag("mesh").rawKeyBytes()) == "5b664cde0b08b220612113db980650f3")
    check("#hackerspacenijmegen key matches MeshCore", hex(EncryptedChannel.meshCoreHashtag("#hackerspacenijmegen").rawKeyBytes()) == "f7eaefaa8f8098f31e7ff589c54f88a6")
    check("Hashtag names normalize", EncryptedChannel.normalizeHashtag(" #St Paul ") == "#st-paul")
    val mcLink = EncryptedChannel.fromShareUri("meshcore://channel/add?name=%23hackerspacenijmegen&secret=f7eaefaa8f8098f31e7ff589c54f88a6")
    check("MeshCore app link imports with auto slot", mcLink != null && mcLink.slotIndex == EncryptedChannel.AUTO_SLOT && EncryptedChannel.isHashtag(mcLink))
    check("MeshCore link round-trips", mcLink != null && EncryptedChannel.fromShareUri(EncryptedChannel.toMeshCoreUri(mcLink))?.keyBase64Url == mcLink.keyBase64Url)
    check("Private channel with auto slot", EncryptedChannel.createRandom(ProtocolType.MESHTASTIC, EncryptedChannel.AUTO_SLOT, "Family").rawKeyBytes().size == 32)
    check("Bad MeshCore link rejected", EncryptedChannel.fromShareUri("meshcore://channel/add?name=x&secret=zz") == null)
    val di = ByteArray(80).also { it[0] = 13; it[1] = 8; it[3] = 40 }
    check("MeshCore device info reads 40 channels", org.highbridge.protocol.meshcore.MC.parseDeviceInfo(di)?.maxChannels == 40)
    check("Old MeshCore firmware: 8 channels", org.highbridge.protocol.meshcore.MC.parseDeviceInfo(ByteArray(80).also { it[1] = 2; it[3] = 40 })?.maxChannels == 8)
    // WhisperOS (MeshCore-based firmware): its device info, Bluetooth name and update checks
    val mcDi = org.highbridge.protocol.meshcore.MC.DeviceInfo(8, "13 Apr 2026", "Heltec V4", "v1.11.0")
    val wosDi = org.highbridge.protocol.meshcore.MC.DeviceInfo(8, "08-Nov-2026", "Heltec V4 OLED", "1.5.1")
    check("Stock MeshCore isn't WhisperOS", !mcDi.isWhisperOS && mcDi.firmwareName == "MeshCore v1.11.0")
    check("WhisperOS recognized from its device info", wosDi.isWhisperOS && wosDi.firmwareName == "WhisperOS 1.5.1")
    check("WhisperOS Bluetooth name", org.highbridge.protocol.meshcore.MC.isWhisperOSName("Whisper-ab12") && !org.highbridge.protocol.meshcore.MC.isWhisperOSName("MeshCore-ab12"))
    check("MeshCore release isn't an update for WhisperOS", !org.highbridge.app.flasher.UpdateChecker.isUpdateFor("MeshCore", "v1.11.0", "WhisperOS 1.5.1 · Heltec V4 OLED"))
    check("Newer MeshCore is still an update for MeshCore", org.highbridge.app.flasher.UpdateChecker.isUpdateFor("MeshCore", "v1.12.0", "MeshCore v1.11.0 · Heltec V4"))
    // Firmware lists
    check("Board hint from Meshtastic", org.highbridge.app.flasher.UpdateChecker.boardHint("Meshtastic 2.7.15 · HELTEC_V4") == "heltec-v4")
    check("Flashable filter", org.highbridge.app.flasher.UpdateChecker.isFlashable("firmware-heltec-v4-2.7.15.abc.bin") &&
        !org.highbridge.app.flasher.UpdateChecker.isFlashable("firmware-2.7.26.json") && !org.highbridge.app.flasher.UpdateChecker.isFlashable("x.elf"))
    // MeshCore RX log, telemetry and contact links
    val rx = byteArrayOf(0x88.toByte(), 22, -70, (0x05 shl 2 or 0x01).toByte(), 2, 0x11, 0x2a, 0x7c, 0x01, 0x02)
    val pr = org.highbridge.protocol.meshcore.MC.parseRxLog(rx)
    check("RX log: SNR, RSSI, hops, last hop, channel hash", pr != null && pr.snr == 5.5f && pr.rssi == -70 && pr.hops == 2 && pr.lastHop == "2a" && pr.channelHash == 0x7c)
    val rx2 = byteArrayOf(0x88.toByte(), 8, -90, (0x04 shl 2 or 0x01).toByte(), (0x40 or 1).toByte(), 0xAB.toByte(), 0xCD.toByte())
    check("RX log: 2-byte path hashes", org.highbridge.protocol.meshcore.MC.parseRxLog(rx2)?.lastHop == "abcd")
    val tel = byteArrayOf(0x8B.toByte(), 0, 1, 2, 3, 4, 5, 6, 1, 0x74, 0x01, 0x9A.toByte(), 2, 0x67, 0x00, 0xE1.toByte())
    val tp = org.highbridge.protocol.meshcore.MC.parseTelemetry(tel)
    check("LPP telemetry: 4.10 V, 22.5 °C", tp != null && tp.first == "010203040506" && tp.second.voltage == 4.10f && tp.second.temperatureC == 22.5f)
    val cu = org.highbridge.protocol.meshcore.MC.contactUri("Fort Road", ByteArray(32) { it.toByte() }, 1)
    val cback = org.highbridge.protocol.meshcore.MC.parseContactUri(cu)
    check("MeshCore contact link round-trips", cback != null && cback.name == "Fort Road" && cback.publicKey.contentEquals(ByteArray(32) { it.toByte() }))
    check("#wardriving channel hash is stable", org.highbridge.protocol.meshcore.MeshCoreRadio.wardriveChannelHash in 0..255)
    // Security
    val blob = EncryptedBackupManager.encrypt("keys".toByteArray(), "correct horse".toCharArray())
    check("Backup round-trips", EncryptedBackupManager.decrypt(blob, "correct horse".toCharArray()).decodeToString() == "keys")
    check("Wrong backup password fails", runCatching { EncryptedBackupManager.decrypt(blob, "wrong pass".toCharArray()) }.isFailure)
    var now = 0L
    var pinSaved = 0 to 0L
    val pinRec = AppSecurityManager.create("1234", 1000)
    val sec = AppSecurityManager(pinRec, AppSecurityManager.create("9999", 1000), clock = { now }, onState = { f, u -> pinSaved = f to u })
    check("PIN unlock / duress", sec.verify("1234") == PinResult.UNLOCKED && sec.verify("9999") == PinResult.DURESS_WIPE)
    repeat(5) { sec.verify("0000") }; check("Lockout after 5 wrong PINs", sec.verify("1234") == PinResult.LOCKED_OUT)
    check("Lockout is saved", pinSaved.first == 5 && pinSaved.second == 30_000L)
    val reopened = AppSecurityManager(pinRec, null, clock = { now }, failures = pinSaved.first, lockedUntilMs = pinSaved.second)
    check("Reopening the app keeps the lockout", reopened.verify("1234") == PinResult.LOCKED_OUT)
    val clockBack = AppSecurityManager(pinRec, null, clock = { now }, failures = 9, lockedUntilMs = now + 365L * 86_400_000)
    check("A lockout from a wrong clock is capped", clockBack.verify("1234") == PinResult.LOCKED_OUT && run { now += 33 * 60_000; clockBack.verify("1234") == PinResult.UNLOCKED })
    now += 31_000; check("Unlocks after waiting", sec.verify("1234") == PinResult.UNLOCKED && pinSaved == (0 to 0L))
    val enc = "${pinRec.saltB64}|${pinRec.hashB64}|${pinRec.iterations}"
    check("PIN record parses; damaged ones are ignored", AppSecurityManager.parse(enc) == pinRec && AppSecurityManager.parse("a|b|x") == null &&
        AppSecurityManager.parse("%%%|${pinRec.hashB64}|1000") == null && AppSecurityManager.parse(null) == null)
    check("Morse round-trip", MorseCodec.decode(MorseCodec.encode("SOS at 7th & Grand!")) == "SOS AT 7TH & GRAND!")

    // ---------------- added with the full app ----------------
    // MeshCore codec
    val c = org.highbridge.protocol.meshcore.MC
    val st = c.sendText(ByteArray(32) { 7 }, "héllo")
    check("MC send text frame: code 2, plain, 6-byte prefix", st[0].toInt() == 2 && st[1].toInt() == 0 && st.copyOfRange(7, 13).all { it.toInt() == 7 } && String(st, 13, st.size - 13) == "héllo")
    check("MC text capped at 160 bytes on a UTF-8 boundary", c.utf8Cap("é".repeat(100), 160).size == 160 && String(c.utf8Cap("é".repeat(100), 160)).length == 80)
    check("MC set channel needs 16-byte secret", runCatching { c.setChannel(1, "x", ByteArray(32)) }.isFailure && c.setChannel(1, "Fort Road", ByteArray(16)).size == 2 + 32 + 16)
    check("MC radio params validated", runCatching { c.setRadio(910_525, 62_500, 7, 5) }.isSuccess && runCatching { c.setRadio(910_525, 62_500, 13, 5) }.isFailure)
    val contactFrame = byteArrayOf(3) + ByteArray(32) { it.toByte() } + byteArrayOf(2, 0, 2) + byteArrayOf(0x11, 0x22) + ByteArray(62) + "Schmidt Rptr".toByteArray().copyOf(32) +
        java.nio.ByteBuffer.allocate(12).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(1_700_000_000).putInt(44_925_000).putInt(-93_125_000).array()
    val pc = c.parseContact(contactFrame)
    check("MC contact parses (name, repeater, path, position)", pc != null && pc.name == "Schmidt Rptr" && pc.isRepeater && pc.directPath!!.contentEquals(byteArrayOf(0x11, 0x22)) && kotlin.math.abs(pc.lat - 44.925) < 1e-6)
    val upd = c.updateContactPath(pc!!, byteArrayOf(0x33))
    check("MC path editor frame", upd[0].toInt() == 9 && upd[35].toInt() == 1 && upd[36].toInt() == 0x33 && c.parseContact(byteArrayOf(3) + upd.copyOfRange(1, upd.size))?.name == "Schmidt Rptr")
    val chMsg = byteArrayOf(17, 8, 0, 0, 1, 2, 0) + java.nio.ByteBuffer.allocate(4).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(1).array() + "Fran: hi there".toByteArray()
    val pm = c.parseMessage(chMsg)
    check("MC v3 channel message parses with SNR", pm != null && pm.isChannel && pm.channelIdx == 1 && pm.snr == 2f && pm.text == "Fran: hi there")
    var got: ByteArray? = null
    val de = org.highbridge.protocol.meshcore.MC.SerialDeframer { got = it }
    (byteArrayOf(0x41, '>'.code.toByte(), 3, 0, 5, 6, 7)).forEach { de.feed(it) }
    check("MC USB deframer skips junk and reads '>' frames", got?.contentEquals(byteArrayOf(5, 6, 7)) == true)
    check("MC USB frame header", c.serialFrame(byteArrayOf(1, 2)).contentEquals(byteArrayOf('<'.code.toByte(), 2, 0, 1, 2)))
    // KISS
    val k = org.highbridge.protocol.reticulum.Kiss
    val payload = byteArrayOf(0xC0.toByte(), 0x01, 0xDB.toByte(), 0x02)
    var kd: Pair<Int, ByteArray>? = null
    val dec = org.highbridge.protocol.reticulum.Kiss.Decoder { cmd, d -> kd = cmd to d }
    k.frame(k.CMD_DATA, payload).forEach { dec.feed(it) }
    check("KISS escape round-trip", kd?.first == 0 && kd?.second?.contentEquals(payload) == true)
    check("RNode bitrate estimate (SF8, 125 kHz, CR5) ~3125 bps", org.highbridge.protocol.reticulum.RNodeParams(915_000_000, 125_000, 17, 8, 5).bitrate in 3000..3200)
    // Meshtastic serial deframer
    val frames2 = mutableListOf<ByteArray>(); val logs = mutableListOf<String>()
    val sd = org.highbridge.protocol.meshtastic.StreamDeframer({ frames2 += it }, { logs += it })
    ("INFO boot\n".toByteArray() + org.highbridge.protocol.meshtastic.MeshtasticSerialLink.frame(byteArrayOf(8, 1))).forEach { sd.feed(it) }
    check("Meshtastic deframer splits log text and frames", frames2.size == 1 && frames2[0].contentEquals(byteArrayOf(8, 1)) && logs == listOf("INFO boot"))
    // Airtime
    val ms = LoRaAirtime.timeOnAirMs(50, LoRaAirtime.forPreset(MeshtasticModemPreset.LONG_FAST))
    check("LongFast 50-byte airtime ~640 ms (Semtech formula, 16-symbol preamble)", ms in 600.0..680.0)
    check("Slower presets take longer", LoRaAirtime.timeOnAirMs(50, LoRaAirtime.forPreset(MeshtasticModemPreset.LONG_SLOW)) > ms)
    // Geo
    val hb = 44.9331 to -93.1044; val schmidt = 44.9220 to -93.1260
    val d = Geo.distanceM(hb.first, hb.second, schmidt.first, schmidt.second)
    check("High Bridge to Schmidt Brewery ~2 km", d in 1800.0..2300.0)
    check("Bearing from the bridge to the brewery is south-west", Geo.compassPoint(Geo.bearingDeg(hb.first, hb.second, schmidt.first, schmidt.second)) == "SW")
    check("Point in polygon", Geo.inPolygon(1.0, 1.0, listOf(0.0 to 0.0, 0.0 to 2.0, 2.0 to 2.0, 2.0 to 0.0)) && !Geo.inPolygon(3.0, 3.0, listOf(0.0 to 0.0, 0.0 to 2.0, 2.0 to 2.0, 2.0 to 0.0)))
    check("Trail drift distance", Geo.distanceToTrailM(44.9300, -93.1000, listOf(44.9300 to -93.1100, 44.9300 to -93.0900)) < 5 &&
        Geo.distanceToTrailM(44.9400, -93.1000, listOf(44.9300 to -93.1100, 44.9300 to -93.0900)) in 1000.0..1200.0)
    check("Geofence circle", GeofenceRules.isInside(GeofenceRules.Kind.CIRCLE, listOf(hb), 100.0, hb.first, hb.second) && !GeofenceRules.isInside(GeofenceRules.Kind.CIRCLE, listOf(hb), 100.0, schmidt.first, schmidt.second))
    // Weather
    check("Zambretti: high and rising is fine", Zambretti.forecast(1035.0, Zambretti.Trend.RISING, true).contains("fine", true))
    check("Zambretti: low and falling is stormy or rainy", Zambretti.forecast(960.0, Zambretti.Trend.FALLING, false).let { it.contains("storm", true) || it.contains("rain", true) })
    check("Sea-level correction raises pressure at altitude", Zambretti.seaLevel(990.0, 214.0) > 1010.0)
    // UF2
    val blk = java.nio.ByteBuffer.allocate(512).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(0x0A324655).putInt(0x9E5D5157.toInt()).putInt(0x2000)
        .putInt(0).putInt(256).putInt(0).putInt(1).putInt(0xADA52840.toInt()).also { it.putInt(508, 0x0AB16F30) }.array()
    check("UF2 validates and reads nRF52840 family", org.highbridge.app.flasher.Uf2Flasher.validate(blk).let { org.highbridge.app.flasher.Uf2Flasher.familyName(it.familyId) == "nRF52840" })
    check("UF2 rejects random data", runCatching { org.highbridge.app.flasher.Uf2Flasher.validate(ByteArray(512)) }.isFailure)
    check("ESP32 offsets: factory at 0, app update at 0x10000", org.highbridge.app.flasher.EspRomFlasher.offsetFor("firmware-heltec-v4-2.7.11.factory.bin") == 0 &&
        org.highbridge.app.flasher.EspRomFlasher.offsetFor("firmware-heltec-v4-2.7.11.bin") == 0x10000)
    // Update checker
    val uc = org.highbridge.app.flasher.UpdateChecker
    check("Version compare", uc.isNewer("v2.7.12.abcd", "2.7.11") && !uc.isNewer("v2.7.11", "2.7.11.5b2") && uc.isNewer("v1.12.0", null))
    // CW
    val cw = CwTimingDecoder()
    listOf(100L, 300L).forEach { cw.onTone(it); cw.onGap(100) } // .-  = A
    cw.onGap(400)
    listOf(300L, 100L, 100L, 100L).forEach { cw.onTone(it); cw.onGap(100) } // -... = B
    check("CW timing decoder reads AB", cw.text.replace(" ", "") == "AB")
    // Topology
    val tn = listOf(org.highbridge.app.data.NodeEntity("MESHTASTIC:!a", "MESHTASTIC", "!a", "A", "Node A", hops = 0, snr = 5f, lastHeardMs = System.currentTimeMillis()),
        org.highbridge.app.data.NodeEntity("MESHTASTIC:!b", "MESHTASTIC", "!b", "B", "Node B", hops = 1, lastHeardMs = System.currentTimeMillis()))
    val tr = listOf(org.highbridge.app.data.RouteEntity(protocol = "MESHTASTIC", destId = "!b", hops = "!a", snrs = "5.0,-3.0", hopsBack = "", snrsBack = "", timeMs = 1))
    val topo = TopologyBuilder.build(mapOf("MESHTASTIC" to "!me"), tn, tr, 3_600_000)
    check("Topology: me -> A -> B with SNR", topo.edges.any { it.from == "MESHTASTIC:!me" && it.to == "MESHTASTIC:!a" && it.snr == 5f } && topo.edges.any { it.from == "MESHTASTIC:!a" && it.to == "MESHTASTIC:!b" && it.snr == -3f })
    // Media manager NACK path
    val sentBins = mutableListOf<ByteArray>()
    val fake = object : MeshTransport by FakeTransport(ProtocolType.MESHTASTIC, 228) {
        override suspend fun sendBinary(channelIndex: Int, portId: Int, data: ByteArray, toNodeId: String?): Result<String> { sentBins += data; return Result.success("x") }
    }
    val mm = MediaTransferManager({ mapOf(ProtocolType.MESHTASTIC to fake) }, { 0L })
    check("MeshCore DM media fails instead of leaking to channel 0", runCatching { mm.send(ProtocolType.MESHCORE, 0, "bob", MediaType.IMAGE_WEBP, byteArrayOf(1)) }.isFailure)
    val tid = mm.send(ProtocolType.MESHTASTIC, 0, null, MediaType.VOICE_CODEC2, ByteArray(500) { 1 })
    delay(300)
    val nChunks = sentBins.size
    mm.onPacket(MeshPacket("n", ProtocolType.MESHTASTIC, "bob", "bob", null, 0, MeshPayload.Binary(256, MediaFrame.nack(MediaType.VOICE_CODEC2, tid, nChunks, listOf(1)))))
    delay(300)
    check("Media: 500 bytes -> 4 chunks, NACK resends chunk 1", nChunks == 4 && sentBins.size == 5 && sentBins[4].contentEquals(sentBins[1]))

    // MQTT 3.1.1 framing used by the client proxy
    val mq = org.highbridge.protocol.meshtastic.MqttProxy.packet(0x30, org.highbridge.protocol.meshtastic.MqttProxy.utf8("msh/x") + byteArrayOf(1, 2))
    check("MQTT: PUBLISH header, length, topic", mq[0] == 0x30.toByte() && mq[1] == 9.toByte() && mq[2] == 0.toByte() && mq[3] == 5.toByte() && String(mq, 4, 5) == "msh/x")
    val big = org.highbridge.protocol.meshtastic.MqttProxy.packet(0x30, ByteArray(200))
    check("MQTT: remaining length over 127 uses two bytes", big[1] == (0x80 or (200 and 0x7F)).toByte() && big[2] == 1.toByte() && big.size == 203)
    // MeshCore region scope key = first 16 bytes of sha256("#" + name)
    val rk = org.highbridge.protocol.meshcore.MC.regionKey("twincities")
    check("MeshCore region key", rk.size == 16 && rk.contentEquals(java.security.MessageDigest.getInstance("SHA-256").digest("#twincities".toByteArray()).copyOf(16)))
    // Coverage prediction
    val lb = org.highbridge.app.pro.LinkBudget
    val budgetTerrain = org.highbridge.app.pro.LinkBudget.Terrain.SUBURBAN
    check("LoRa sensitivity SF11/250k about -131.5 dBm", kotlin.math.abs(lb.sensitivityDbm(11, 250_000.0) - (-131.5)) < 0.6)
    check("Radio horizon 10 m + 2 m about 18.9 km", kotlin.math.abs(lb.horizonKm(10.0, 2.0) - 18.9) < 0.2)
    val predicted = lb.predict(22.0, 3.0, 2.0, 1.0, 11, 250_000.0, 915.0, 10.0, 1.5, budgetTerrain)
    check("Prediction: suburban range is a few km and below free space", predicted.rangeKm in 1.0..15.0 && predicted.pathLossRangeKm < predicted.freeSpaceKm)
    // Geo destination round trip
    val dst = org.highbridge.app.pro.Geo.destination(44.95, -93.1, 90.0, 1000.0)
    check("Geo: 1 km east and back", kotlin.math.abs(org.highbridge.app.pro.Geo.distanceM(44.95, -93.1, dst.first, dst.second) - 1000) < 1 &&
        kotlin.math.abs(org.highbridge.app.pro.Geo.bearingDeg(44.95, -93.1, dst.first, dst.second) - 90) < 0.1)
    check("Elevation difference text", org.highbridge.app.ui.screens.elevationLine(250.0, 200.0, true) == "50 m above you" &&
        org.highbridge.app.ui.screens.elevationLine(190.0, 200.0, false) == "32 ft below you")
    // Translations fall back to English and keep format placeholders
    check("I18n: every Spanish and Norwegian entry keeps its % placeholders", org.highbridge.app.ui.I18n.es.all { (k, v) -> Regex("%[.0-9]*[a-z%]").findAll(k).count() == Regex("%[.0-9]*[a-z%]").findAll(v).count() } &&
        org.highbridge.app.ui.I18n.nb.all { (k, v) -> Regex("%[.0-9]*[a-z%]").findAll(k).count() == Regex("%[.0-9]*[a-z%]").findAll(v).count() })
    // Meshtastic profile round trip
    val prof = org.meshtastic.proto.DeviceProfile(long_name = "Test", config = org.meshtastic.proto.LocalConfig(lora = org.meshtastic.proto.Config.LoRaConfig(hop_limit = 5))).encode()
    check("Meshtastic DeviceProfile encodes and decodes", org.meshtastic.proto.DeviceProfile.ADAPTER.decode(prof).config?.lora?.hop_limit == 5)

    // APRS
    val aprsKiss = org.highbridge.app.aprs.Kiss
    val aprsFrame = byteArrayOf(1, 0xC0.toByte(), 2, 0xDB.toByte(), 3)
    val aprsKissed = aprsKiss.encode(aprsFrame)
    check("KISS escapes FEND and FESC", aprsKissed.contentEquals(byteArrayOf(0xC0.toByte(), 0, 1, 0xDB.toByte(), 0xDC.toByte(), 2, 0xDB.toByte(), 0xDD.toByte(), 3, 0xC0.toByte())))
    val aprsKd = org.highbridge.app.aprs.Kiss.Decoder()
    val aprsSplit = aprsKd.feed(aprsKissed.copyOfRange(0, 4)) + aprsKd.feed(aprsKissed.copyOfRange(4, aprsKissed.size))
    check("KISS decoder rejoins a split frame", aprsSplit.size == 1 && aprsSplit[0].contentEquals(aprsFrame))
    val aprsPkt = org.highbridge.app.aprs.AprsPacket("N0CALL-7", "APZHBG", listOf("WIDE1-1", "WIDE2-1"), "=4457.00N/09305.60W[Test")
    val ax25Back = org.highbridge.app.aprs.Ax25.decode(org.highbridge.app.aprs.Ax25.encode(aprsPkt))
    check("AX.25 round trip", ax25Back == aprsPkt)
    check("TNC2 parse", org.highbridge.app.aprs.AprsPacket.parseTnc2("K0ABC-9>APDR16,WIDE1-1*,qAR,N0XYZ:!4457.00N/09305.60W>hi") ==
        org.highbridge.app.aprs.AprsPacket("K0ABC-9", "APDR16", listOf("WIDE1-1*", "qAR", "N0XYZ"), "!4457.00N/09305.60W>hi"))
    val aprsPos = org.highbridge.app.aprs.AprsParser.parse(aprsPkt) as? org.highbridge.app.aprs.AprsData.Position
    check("APRS uncompressed position", aprsPos != null && kotlin.math.abs(aprsPos.lat - 44.95) < 1e-6 && kotlin.math.abs(aprsPos.lon + 93.0933333) < 1e-6 && aprsPos.symbol == "/[" && aprsPos.comment == "Test")
    val aprsAlt = org.highbridge.app.aprs.AprsParser.parse(aprsPkt.copy(info = "!4457.00N/09305.60W>090/045 car /A=000850")) as? org.highbridge.app.aprs.AprsData.Position
    check("APRS course, speed and altitude", aprsAlt?.courseDeg == 90 && aprsAlt.speedKnots == 45 && aprsAlt.altitudeFt == 850 && aprsAlt.comment == "car")
    // Compressed: 44.95 N, 93.0933 W built from the spec's formulas
    fun b91(v: Int) = String(CharArray(4) { i -> (33 + (v / Math.pow(91.0, (3 - i).toDouble()).toInt()) % 91).toChar() })
    val cy = b91(Math.round(380926 * (90 - 44.95)).toInt()); val cx = b91(Math.round(190463 * (180 - 93.0933333)).toInt())
    val cpos = org.highbridge.app.aprs.AprsParser.parse(aprsPkt.copy(info = "=/$cy$cx>  T")) as? org.highbridge.app.aprs.AprsData.Position
    check("APRS compressed position", cpos != null && kotlin.math.abs(cpos.lat - 44.95) < 1e-4 && kotlin.math.abs(cpos.lon + 93.0933) < 1e-4 && cpos.symbol == "/>")
    // Mic-E: destination S32U6T = 33°25.64' N, West; longitude 93°05.60'
    val mic = org.highbridge.app.aprs.AprsParser.parse(org.highbridge.app.aprs.AprsPacket("K0ABC-9", "S32U6T", emptyList(), "`" + (93 + 28).toChar() + (5 + 88).toChar() + (60 + 28).toChar() + "l\u001c\u001c>/")) as? org.highbridge.app.aprs.AprsData.Position
    check("APRS Mic-E position", mic != null && kotlin.math.abs(mic.lat - (33 + 25.64 / 60)) < 1e-6 && kotlin.math.abs(mic.lon + (93 + 5.60 / 60)) < 1e-6 && mic.symbol == "/>")
    val aprsMsg = org.highbridge.app.aprs.AprsParser.parse(aprsPkt.copy(info = ":N0CALL-7 :Hello there{42")) as? org.highbridge.app.aprs.AprsData.Message
    check("APRS message with number", aprsMsg?.addressee == "N0CALL-7" && aprsMsg.text == "Hello there" && aprsMsg.msgNo == "42")
    val aprsAck = org.highbridge.app.aprs.AprsParser.parse(aprsPkt.copy(info = ":N0CALL-7 :ack42")) as? org.highbridge.app.aprs.AprsData.Ack
    check("APRS ack", aprsAck?.msgNo == "42" && !aprsAck.rejected)
    check("APRS message format", org.highbridge.app.aprs.AprsFormat.message("k0abc", "hi {there}", "7") == ":K0ABC    :hi  there}{7")
    check("APRS position format", org.highbridge.app.aprs.AprsFormat.position(44.95, -93.0933333, "/[", "Test") == "=4457.00N/09305.60W[Test")
    check("APRS-IS passcode N0CALL = 13023", org.highbridge.app.aprs.AprsFormat.passcode("N0CALL-9") == 13023)
    check("Call sign check", org.highbridge.app.aprs.AprsFormat.isCallsign("KF0WNW-7") && org.highbridge.app.aprs.AprsFormat.isCallsign("VE3ABC") && !org.highbridge.app.aprs.AprsFormat.isCallsign("HELLO"))
    val unwrapped = org.highbridge.app.aprs.AprsParser.unwrap(aprsPkt.copy(info = "}K0ABC>APRS,TCPIP,N0CALL*::N0CALL-7 :hi{1"))
    check("APRS third-party unwrap", unwrapped.source == "K0ABC" && unwrapped.info == ":N0CALL-7 :hi{1")
    // Grid squares
    check("Maidenhead: Saint Paul is EN34", org.highbridge.app.pro.Geo.maidenhead(44.95, -93.09, 4) == "EN34" &&
        org.highbridge.app.pro.Geo.maidenhead(51.4778, -0.0015) == "IO91xl")
    // Gateway
    var aprsRegs = ""
    val aprsGw = org.highbridge.app.aprs.AprsGateway({ aprsRegs }, { aprsRegs = it })
    val aprsUn = aprsGw.onMeshDirect("MESHTASTIC:!abcd", "K0XYZ: hello")
    check("Gateway refuses unregistered users", aprsUn is org.highbridge.app.aprs.AprsGateway.Action.Reply && (aprsUn as org.highbridge.app.aprs.AprsGateway.Action.Reply).text.startsWith("Register"))
    aprsGw.onMeshDirect("MESHTASTIC:!abcd", "!register n0call-7")
    val sendA = aprsGw.onMeshDirect("MESHTASTIC:!abcd", "K0XYZ: hello", now = 1_000_000)
    check("Gateway sends as the registered call", sendA == org.highbridge.app.aprs.AprsGateway.Action.SendAprs("N0CALL-7", "K0XYZ", "hello"))
    check("Gateway ignores ordinary chat", aprsGw.onMeshDirect("MESHTASTIC:!abcd", "see you at 5", now = 2_000_000) == org.highbridge.app.aprs.AprsGateway.Action.None &&
        aprsGw.meshKeyFor("N0CALL-7") == "MESHTASTIC:!abcd")

    // Saint Paul Mesh local channels match the ones published on stpaulmesh.com
    val (west7th, stPaulMt) = org.highbridge.core.protocol.StPaulQuickJoin.meshtasticChannels()
    val urlPsk = java.util.Base64.getUrlDecoder().decode("CisSIIjOOla7v4k2ESZuDWskknSHhazkzxIJR4xOQJt7KofsGgdXZXN0N3Ro").copyOfRange(4, 36)
    check("West7th channel key matches the site's channel link", west7th.name == "West7th" && west7th.rawKeyBytes().contentEquals(urlPsk))
    val stPaulPsk = java.util.Base64.getUrlDecoder().decode("Ci4SIPudm7dA8ihUUWewJ3gePzKYF080TQALIR-qGmamynTXGgZTdFBhdWwoATAB").copyOfRange(4, 36)
    check("StPaul channel key matches the site's channel link", stPaulMt.name == "StPaul" && stPaulMt.rawKeyBytes().contentEquals(stPaulPsk))
    val (west7, stPaulMc) = org.highbridge.core.protocol.StPaulQuickJoin.meshCoreChannels()
    check("West Seventh MeshCore secret is 16 bytes", west7.name == "West Seventh" && west7.rawKeyBytes().size == 16 && west7.rawKeyBytes()[0] == 0x56.toByte())
    check("St Paul MeshCore secret matches the site", stPaulMc.name == "St Paul" && stPaulMc.rawKeyBytes().size == 16 &&
        stPaulMc.rawKeyBytes().joinToString("") { "%02x".format(it) } == "38c409b78d876636ded00d0fd99a9a90")

    // 0.6.0: ringtones, rangefinder, line of sight, automations
    val beep = Rtttl.parse("Beep:d=8,o=6,b=120:a,p,a")
    check("RTTTL parses notes, rests and tempo", beep.isSuccess && beep.getOrThrow().notes.size == 3 &&
        kotlin.math.abs(beep.getOrThrow().notes[0].freqHz - 1760.0) < 0.5 && beep.getOrThrow().notes[1].freqHz == 0.0 &&
        beep.getOrThrow().notes[0].ms == 250)
    val dotted = Rtttl.parse("x:d=4,o=5,b=60:c.,8c#6").getOrThrow()
    check("RTTTL dotted notes and sharps", dotted.notes[0].ms == 1500 && kotlin.math.abs(dotted.notes[1].freqHz - 1108.73) < 0.5)
    check("RTTTL rejects broken tunes", Rtttl.parse("no colons").isFailure && Rtttl.parse("x:b=60:h4").isFailure)
    check("Every built-in tune parses and fits a radio", Rtttl.LIBRARY.all { Rtttl.parse(it.second).isSuccess && it.second.length <= 230 })
    check("Rangefinder: 1.6 m eyes looking 45° down is 1.6 m away", kotlin.math.abs((Rangefinder.fromEyeHeight(1.6, -45.0) ?: 0.0) - 1.6) < 0.01)
    check("Rangefinder refuses aiming up", Rangefinder.fromEyeHeight(1.6, 5.0) == null)
    val rfD = Rangefinder.fromKnownHeight(30.0, -2.0, 15.0) ?: 0.0
    check("Rangefinder known height and height-at agree", rfD > 0 && kotlin.math.abs(Rangefinder.heightAt(rfD, -2.0, 15.0) - 30.0) < 0.01)
    val flat = LineOfSight.compute(List(51) { 250.0 }, 5_000.0, 30.0, 30.0, 915.0)
    val low = LineOfSight.compute(List(51) { 250.0 }, 5_000.0, 10.0, 10.0, 915.0)
    check("Line of sight: flat 5 km is clear; 30 m masts clear the Fresnel zone, 10 m ones only partly", flat.clear && flat.fresnelClearance > 0.6 && low.clear && low.fresnelClearance in 0.3..0.6)
    val hill = LineOfSight.compute(List(51) { i -> if (i == 25) 300.0 else 250.0 }, 5_000.0, 10.0, 10.0, 915.0)
    check("Line of sight: a 50 m hill in the middle blocks it", !hill.clear && kotlin.math.abs(hill.worstAtM - 2_500.0) < 1 && hill.worstBlockM > 30)
    val far = LineOfSight.compute(List(101) { 250.0 }, 60_000.0, 2.0, 2.0, 915.0)
    check("Line of sight: the earth's curve blocks 60 km at 2 m", !far.clear)
    val kw = Automations.Rule(id = 1, name = "net", trigger = Automations.Trigger.KEYWORD, triggerValue = "net", action = Automations.Action.NOTIFY)
    check("Automation keyword is a whole word, any case", Automations.matchMessage(listOf(kw), "MT:ch:0", "Is the NET on tonight?", 100_000).size == 1 &&
        Automations.matchMessage(listOf(kw), "MT:ch:0", "internet down", 100_000).isEmpty())
    check("Automation keyword waits a minute between runs", Automations.matchMessage(listOf(kw.copy(lastRunMs = 90_000)), "MT:ch:0", "net", 100_000).isEmpty())
    check("Automation keyword respects its chat", Automations.matchMessage(listOf(kw.copy(triggerScope = "MC:ch:1")), "MT:ch:0", "net", 100_000).isEmpty())
    val daily = Automations.Rule(id = 2, name = "d", trigger = Automations.Trigger.DAILY, triggerValue = "20:00", triggerScope = "1111100", action = Automations.Action.CHECKIN)
    val mon8 = java.time.LocalDateTime.of(2026, 11, 30, 20, 0)   // a Monday
    val sat8 = java.time.LocalDateTime.of(2026, 11, 28, 20, 0)
    check("Daily automation runs at its time on chosen days", Automations.dueOnSchedule(listOf(daily), mon8, 10_000_000).size == 1 &&
        Automations.dueOnSchedule(listOf(daily), sat8, 10_000_000).isEmpty() &&
        Automations.dueOnSchedule(listOf(daily), mon8.plusMinutes(1), 10_000_000).isEmpty())
    val every = Automations.Rule(id = 3, name = "e", trigger = Automations.Trigger.EVERY, triggerValue = "2", action = Automations.Action.POSITION, lastRunMs = 0)
    check("Repeating automation runs no more than every 10 minutes", Automations.dueOnSchedule(listOf(every), mon8, 9 * 60_000L).isEmpty() &&
        Automations.dueOnSchedule(listOf(every), mon8, 10 * 60_000L).size == 1)
    check("Automation placeholders fill in", Automations.fill("{from} said {text} on {network} at {time}, {battery} {grid}",
        Automations.Event("Bob", "hi", "Meshtastic"), 42, "EN34kw", mon8) == "Bob said hi on Meshtastic at 20:00, 42% EN34kw")
    check("IFTTT address", Automations.iftttUrl("abc123|mesh msg") == "https://maker.ifttt.com/trigger/mesh+msg/with/key/abc123" &&
        runCatching { Automations.iftttUrl("abc123") }.isFailure)
    val saved = Automations.save(listOf(kw, daily))
    check("Automations save and load", Automations.load(saved) == listOf(kw, daily) && Automations.load("garbage").isEmpty())
    check("Accent themes: twelve, all distinct", org.highbridge.app.ui.theme.Accent.entries.size == 12 &&
        org.highbridge.app.ui.theme.Accent.entries.map { it.light }.toSet().size == 12)

    // 0.6.2: notification settings
    run {
        val d = NS()
        check("Notify: a DM notifies as a direct message", NS.kindForMessage(d, false, "ALL", false, false) == K.DM)
        check("Notify: a channel message notifies as a channel message", NS.kindForMessage(d, true, "ALL", false, false) == K.CHANNEL)
        check("Notify: a mention gets the mentions kind", NS.kindForMessage(d, true, "ALL", true, false) == K.MENTION)
        check("Notify: mentions-only chats skip other messages", NS.kindForMessage(d, true, "MENTIONS", false, false) == null &&
            NS.kindForMessage(d, true, "MENTIONS", true, false) == K.MENTION)
        check("Notify: muted chats stay quiet, but SOS gets through", NS.kindForMessage(d, true, "NONE", true, false) == null &&
            NS.kindForMessage(d, true, "NONE", false, true) == K.SOS)
        val noCh = d.with(K.CHANNEL, false)
        check("Notify: mentions still come through with channel messages off", NS.kindForMessage(noCh, true, "ALL", false, false) == null &&
            NS.kindForMessage(noCh, true, "ALL", true, false) == K.MENTION)
        check("Notify: mentions off falls back to channel messages", NS.kindForMessage(d.with(K.MENTION, false), true, "ALL", true, false) == K.CHANNEL)
        check("Notify: SOS can be turned off", NS.kindForMessage(d.with(K.SOS, false), false, "ALL", false, true) == null)
        check("Notify: DMs off", NS.kindForMessage(d.with(K.DM, false), false, "ALL", false, false) == null)
        val q = d.copy(quietOn = true, quietFrom = 22 * 60, quietTo = 7 * 60)
        check("Quiet hours cross midnight", q.inQuietHours(23 * 60) && q.inQuietHours(3 * 60) && !q.inQuietHours(12 * 60) && !q.inQuietHours(7 * 60))
        check("Quiet hours in the day", d.copy(quietOn = true, quietFrom = 9 * 60, quietTo = 17 * 60).let { it.inQuietHours(10 * 60) && !it.inQuietHours(18 * 60) })
        check("Quiet hours let SOS through unless told not to", !NS.quietFor(q, K.SOS, 60) && NS.quietFor(q, K.DM, 60) &&
            NS.quietFor(q.copy(quietLetSos = false), K.SOS, 60) && !NS.quietFor(d, K.DM, 60))
        val full = d.with(K.WAYPOINT, false).with(K.GEOFENCE, false).copy(defaultChannel = "MENTIONS", defaultDm = "NONE", hideOnLockScreen = true,
            quietOn = true, quietFrom = 21 * 60 + 30, quietTo = 6 * 60, quietLetSos = false)
        check("Notification settings save and load", NS.fromJson(full.toJson()) == full && NS.fromJson("nonsense") == NS() && NS.fromJson(null) == NS())
        check("Notification channel IDs are unique", K.entries.map { it.channelId }.toSet().size == K.entries.size)
    }

    // 0.6.3: suggestions, Morse key, GPS modes, location precision
    run {
        val G = org.highbridge.app.pro.Geo
        val (fl, fo) = G.fuzz(44.95123, -93.10456, 500)
        check("Location precision: rounded to within the chosen distance", G.distanceM(44.95123, -93.10456, fl, fo) <= 500 * 0.75)
        check("Location precision: same spot, same answer", G.fuzz(44.95123, -93.10456, 500) == G.fuzz(44.95124, -93.10457, 500))
        check("Location precision: exact leaves it alone", G.fuzz(44.95123, -93.10456, 0) == (44.95123 to -93.10456))
        check("Location precision: nearby spots in one square share a position", G.fuzz(44.9501, -93.1001, 5000) == G.fuzz(44.9502, -93.1002, 5000))
        val wp = org.highbridge.app.pro.WordPredictor.seeded()
        repeat(3) { wp.learn("Heading to Mississippi Market for coffee", 2.0) }
        check("Suggestions finish the word", wp.suggest("Heading to Miss").firstOrNull() == "Mississippi")
        check("Suggestions guess the next word", wp.suggest("Heading to Mississippi ").firstOrNull() == "Market")
        check("Suggestions start from common phrases", wp.suggest("").isNotEmpty() && wp.suggest("Copy ").contains("that"))
        check("Suggestions complete @names", wp.suggest("hi @Ir", listOf("IrvinePark", "Highbridge")) == listOf("@IrvinePark"))
        check("Choosing a suggestion", wp.apply("Heading to Miss", "Mississippi") == "Heading to Mississippi " && wp.apply("Copy ", "that") == "Copy that ")
        val mk = org.highbridge.app.pro.MorseKeying(100.0)
        mk.press(90); mk.press(320)   // · –
        check("Morse key: short is a dot, long a dash", mk.pattern == ".-" && mk.finishLetter() == "A" && mk.finishLetter() == null)
        mk.add('-'); mk.add('-'); mk.add('-')
        check("Morse buttons", mk.finishLetter() == "O")
        mk.add('.'); mk.add('.'); mk.add('.'); mk.add('.'); mk.add('.'); mk.add('.'); mk.add('.')
        check("Morse: unknown pattern is ?", mk.finishLetter() == "?")
        check("GPS modes run fast to ultra eco", org.highbridge.core.protocol.LocationUpdateMode.entries.map { it.intervalSeconds } == listOf(35, 60, 120, 300, 900))
    }

    // Node search
    run {
        val n = org.highbridge.app.data.NodeEntity("MESHTASTIC:!a1b2c3d4", "MESHTASTIC", "!a1b2c3d4", "COMO", "Cómo Park Base")
        val m = org.highbridge.app.ui.screens.nodeMatches(n, "")
        check("node search: words in any order", org.highbridge.app.ui.screens.nodeMatches(n, "base como"))
        check("node search: ignores accents and case", org.highbridge.app.ui.screens.nodeMatches(n, "COMO park"))
        check("node search: ID with or without !", org.highbridge.app.ui.screens.nodeMatches(n, "!a1b2") && org.highbridge.app.ui.screens.nodeMatches(n, "c3d4"))
        check("node search: short name", org.highbridge.app.ui.screens.nodeMatches(n, "como"))
        check("node search: no false match", !org.highbridge.app.ui.screens.nodeMatches(n, "lowertown") && m)
    }

    // Telemetry chart titles (labels like "Battery %" must not be parsed as format specifiers)
    run {
        val battery = org.highbridge.app.ui.screens.telemetryChartTitle("Battery %", 85f)
        val channel = org.highbridge.app.ui.screens.telemetryChartTitle("Channel use %", 12.34f)
        val voltage = org.highbridge.app.ui.screens.telemetryChartTitle("Voltage", 4.12f)
        check("telemetry chart title allows % in Battery label", battery == "Battery % · latest " + "%.1f".format(85f))
        check("telemetry chart title allows % in Channel use label", channel == "Channel use % · latest " + "%.1f".format(12.34f))
        check("telemetry chart title formats plain labels", voltage == "Voltage · latest " + "%.1f".format(4.12f))
    }

    // Bluetooth IDs must match the ones Meshtastic publishes (meshtastic.org/docs/development/device/client-api/).
    run {
        val b = org.highbridge.protocol.meshtastic.MeshtasticBleLink
        check("meshtastic ble service id", b.SERVICE.toString() == "6ba1b218-15a8-461f-9fa8-5dcae273eafd")
        check("meshtastic ble toradio id", b.TO_RADIO.toString() == "f75c76d2-129e-4dad-a1dd-7866124401e7")
        check("meshtastic ble fromradio id", b.FROM_RADIO.toString() == "2c55e69e-4993-11ed-b878-0242ac120002")
        check("meshtastic ble fromnum id", b.FROM_NUM.toString() == "ed9da18c-a800-4f66-a670-aa7547e34453")
        check("gatt status 133 explained", org.highbridge.core.protocol.link.GattClient.describe(133).contains("133"))
    }

    // ESP32 ROM flashing against a pretend bootloader that answers in bursts (several replies per read).
    run {
        class FakeRom : org.highbridge.app.flasher.EspPort {
            val out = java.io.ByteArrayOutputStream(); val flash = java.io.ByteArrayOutputStream(); var size = 0
            private val frame = java.io.ByteArrayOutputStream(); private var inFrame = false; private var esc = false
            private fun reply(op: Int, value: Int, body: ByteArray) {
                val b = java.nio.ByteBuffer.allocate(8 + body.size + 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                b.put(1).put(op.toByte()).putShort((body.size + 4).toShort()).putInt(value).put(body).putInt(0)
                out.write(0xC0); b.array().forEach { v -> when (v.toInt() and 0xFF) { 0xC0 -> { out.write(0xDB); out.write(0xDC) }; 0xDB -> { out.write(0xDB); out.write(0xDD) }; else -> out.write(v.toInt()) } }; out.write(0xC0)
            }
            private fun handle(p: ByteArray) {
                val bb = java.nio.ByteBuffer.wrap(p).order(java.nio.ByteOrder.LITTLE_ENDIAN); val op = p[1].toInt() and 0xFF
                when (op) {
                    0x08 -> repeat(8) { reply(op, 0, ByteArray(0)) }
                    0x0A -> reply(op, 0x00f01d83, ByteArray(0))
                    0x02 -> { size = bb.getInt(8); reply(op, 0, ByteArray(0)) }
                    0x03 -> { val n = bb.getInt(8); flash.write(p, 8 + 16, n); reply(op, 0, ByteArray(0)) }
                    0x13 -> reply(op, 0, java.security.MessageDigest.getInstance("MD5").digest(flash.toByteArray().copyOf(size)).joinToString("") { "%02x".format(it) }.toByteArray())
                    else -> reply(op, 0, ByteArray(0))
                }
            }
            override fun write(data: ByteArray, timeoutMs: Int) = data.forEach { x ->
                val v = x.toInt() and 0xFF
                if (v == 0xC0) { if (inFrame && frame.size() > 0) { handle(frame.toByteArray()); frame.reset(); inFrame = false } else { inFrame = true; frame.reset() } }
                else if (esc) { frame.write(if (v == 0xDC) 0xC0 else 0xDB); esc = false } else if (v == 0xDB) esc = true else frame.write(v)
            }
            override fun read(buf: ByteArray, timeoutMs: Int): Int {
                val a = out.toByteArray(); if (a.isEmpty()) { Thread.sleep(2); return 0 }
                val n = minOf(a.size, buf.size); a.copyInto(buf, 0, 0, n); out.reset(); out.write(a, n, a.size - n); return n
            }
            override fun setDtr(on: Boolean) {}; override fun setRts(on: Boolean) {}; override fun setBaud(baud: Int) {}; override fun purge() { out.reset() }
        }
        val rom = FakeRom()
        val image = ByteArray(3000) { (it * 7).toByte() }.also { it[5] = 0xC0.toByte(); it[6] = 0xDB.toByte() }
        val f = org.highbridge.app.flasher.EspRomFlasher(rom, false) {}
        val chip = runCatching { f.connect() }.getOrElse { it.message ?: "" }
        check("esp flasher syncs and reads the chip", chip == "ESP32")
        val flashed = runCatching { f.speedUp(); f.flash(image, 0x10000) {} }
        check("esp flasher writes and verifies (${flashed.exceptionOrNull()?.message ?: "ok"})", flashed.isSuccess && rom.flash.toByteArray().copyOf(image.size).contentEquals(image))
    }

    coroutineContext.cancelChildren()
    println(if (fails == 0) "ALL PASSED" else "$fails FAILED")
    org.junit.Assert.assertEquals(0, fails)
}
}
