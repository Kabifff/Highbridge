// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okio.ByteString.Companion.toByteString
import org.highbridge.app.ui.MtK
import org.highbridge.app.ui.MtRow
import org.highbridge.app.ui.MtSpec
import org.highbridge.app.ui.decodeKey
import org.highbridge.app.ui.ipString
import org.highbridge.app.ui.parseIp
import org.highbridge.app.ui.parseNodeList
import org.highbridge.app.ui.posixTz
import org.highbridge.app.ui.span
import org.highbridge.protocol.meshtastic.MeshtasticLink
import org.highbridge.protocol.meshtastic.MeshtasticRadio
import org.highbridge.protocol.meshtastic.MtSection
import org.highbridge.protocol.meshtastic.ProtoFields
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.meshtastic.proto.AdminMessage
import org.meshtastic.proto.Channel
import org.meshtastic.proto.ChannelSettings
import org.meshtastic.proto.Config
import org.meshtastic.proto.Data
import org.meshtastic.proto.DeviceMetadata
import org.meshtastic.proto.FromRadio
import org.meshtastic.proto.ModuleConfig
import org.meshtastic.proto.MyNodeInfo
import org.meshtastic.proto.NodeInfo
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.ToRadio
import org.meshtastic.proto.User
import org.meshtastic.proto.MeshPacket as MtPacket

/**
 * A Meshtastic radio on the other end of the link: it answers want_config with a small setup, records every admin
 * message it's sent, and replies to get requests for itself and for one remote node, the way firmware does.
 */
class FakeMeshtastic : MeshtasticLink {
    override val name = "Fake"
    private val _frames = MutableSharedFlow<ByteArray>(extraBufferCapacity = 256)
    override val frames: SharedFlow<ByteArray> = _frames
    override val logs: SharedFlow<String> = MutableSharedFlow()
    override val connected: StateFlow<Boolean> = MutableStateFlow(true)
    val me = 0x11223344; val far = 0x55667788
    val sent = mutableListOf<Pair<Int, AdminMessage>>()
    var remoteLora = Config.LoRaConfig(region = Config.LoRaConfig.RegionCode.US, hop_limit = 5, tx_power = 20)
    var passkeyServed = 0
    override suspend fun open() {}
    override fun close() {}
    private fun emit(f: FromRadio) { check(_frames.tryEmit(f.encode())) }
    override suspend fun send(toRadio: ByteArray) {
        val t = ToRadio.ADAPTER.decode(toRadio)
        t.want_config_id?.let { id ->
            listOf(FromRadio(my_info = MyNodeInfo(my_node_num = me)),
                FromRadio(metadata = DeviceMetadata(firmware_version = "2.8.1", hasWifi = true, hasBluetooth = true, excluded_modules = 2048)),
                FromRadio(node_info = NodeInfo(num = me, user = User(id = "!11223344", long_name = "Kitchen", short_name = "KIT", is_licensed = true))),
                FromRadio(config = Config(device = Config.DeviceConfig(role = Config.DeviceConfig.Role.CLIENT, node_info_broadcast_secs = 10800))),
                FromRadio(config = Config(lora = Config.LoRaConfig(region = Config.LoRaConfig.RegionCode.US, use_preset = true, hop_limit = 3, tx_power = -1))),
                FromRadio(config = Config(security = Config.SecurityConfig(public_key = ByteArray(32) { 7 }.toByteString(), private_key = ByteArray(32) { 9 }.toByteString()))),
                FromRadio(moduleConfig = ModuleConfig(mqtt = ModuleConfig.MQTTConfig(enabled = false, root = "msh"))),
                FromRadio(moduleConfig = ModuleConfig(statusmessage = ModuleConfig.StatusMessageConfig(node_status = "here"))),
                FromRadio(channel = Channel(index = 0, role = Channel.Role.PRIMARY, settings = ChannelSettings(psk = byteArrayOf(1).toByteString()))),
                FromRadio(config_complete_id = id)).forEach { emit(it) }
        }
        val p = t.packet ?: return
        val d = p.decoded ?: return
        if (d.portnum != PortNum.ADMIN_APP) return
        val a = AdminMessage.ADAPTER.decode(d.payload)
        sent += p.to to a
        val reply = when {
            p.to == me && a.get_owner_request == true -> AdminMessage(get_owner_response = User(long_name = "Kitchen", short_name = "KIT", is_licensed = true))
            p.to == me && a.get_ringtone_request == true -> AdminMessage(get_ringtone_response = "beep:d=4,o=5,b=120:c")
            p.to == far && a.get_config_request == AdminMessage.ConfigType.LORA_CONFIG -> AdminMessage(get_config_response = Config(lora = remoteLora))
            p.to == far && a.get_config_request == AdminMessage.ConfigType.SECURITY_CONFIG ->
                AdminMessage(get_config_response = Config(security = Config.SecurityConfig(public_key = ByteArray(32) { 3 }.toByteString())))
            p.to == far && a.get_device_metadata_request == true -> AdminMessage(get_device_metadata_response = DeviceMetadata(firmware_version = "2.7.15"))
            p.to == far && a.get_channel_request != null -> AdminMessage(get_channel_response = Channel(index = a.get_channel_request!! - 1,
                role = if (a.get_channel_request == 1) Channel.Role.PRIMARY else Channel.Role.DISABLED, settings = ChannelSettings(name = "Far")))
            else -> null
        } ?: return
        val withKey = if (p.to == far) reply.copy(session_passkey = byteArrayOf(4, 2, passkeyServed++.toByte()).toByteString()) else reply
        emit(FromRadio(packet = MtPacket(from = p.to, to = me, decoded = Data(portnum = PortNum.ADMIN_APP, payload = withKey.encode().toByteString(), request_id = p.id))))
    }
}

class MtSettingsTest {

    // ------------------------------------------------------------ the codec

    @Test fun protoFieldsRoundTripsEveryKindOfField() {
        val lora = Config.LoRaConfig(use_preset = true, region = Config.LoRaConfig.RegionCode.EU_868, tx_power = -3, hop_limit = 7,
            frequency_offset = 0.25f, ignore_incoming = listOf(1, 0x7FFFFFFF))
        val f = ProtoFields.parse(lora.encode())
        assertEquals(-3L, f.num(10))
        assertEquals(0.25f, f.float(6))
        assertEquals(listOf(1L, 0x7FFFFFFFL), f.nums(103))
        assertArrayEquals(lora.encode(), f.encode())
        // Setting a value back to its default removes the field, exactly as Wire writes it.
        val g = f.withNum(10, 0).withBool(1, false).withFloat(6, 0f).withNums(103, emptyList())
        assertEquals(lora.copy(tx_power = 0, use_preset = false, frequency_offset = 0f, ignore_incoming = emptyList()), Config.LoRaConfig.ADAPTER.decode(g.encode()))
        assertEquals(f, ProtoFields.parse(f.encode()))
    }

    @Test fun nestedEditsCreateAndDropParents() {
        val mqtt = ProtoFields.EMPTY.update(listOf(11)) { it.withNum(1, 7200) }
        assertEquals(7200, ModuleConfig.MQTTConfig.ADAPTER.decode(mqtt.encode()).map_report_settings?.publish_interval_secs)
        assertFalse(mqtt.update(listOf(11)) { it.withNum(1, 0) }.has(11))
        val ip = ProtoFields.EMPTY.update(listOf(8)) { it.withFixed32(1, parseIp("192.168.1.20")!!.toInt()) }
        assertEquals("192.168.1.20", ipString(Config.NetworkConfig.ADAPTER.decode(ip.encode()).ipv4_config!!.ip.toLong() and 0xFFFFFFFFL))
    }

    @Test fun optionalFieldsKeepAnExplicitZero() {
        val t = ProtoFields.EMPTY.withNum(4, 0, keepDefault = true)
        assertEquals(0, ModuleConfig.MeshBeaconConfig.BroadcastTarget.ADAPTER.decode(t.encode()).channel_index)
        assertNull(ModuleConfig.MeshBeaconConfig.BroadcastTarget.ADAPTER.decode(ProtoFields.EMPTY.encode()).channel_index)
    }

    @Test fun unknownFieldsSurviveAnEdit() {
        val withFuture = ProtoFields.parse(Config.DeviceConfig(role = Config.DeviceConfig.Role.ROUTER).encode()).withString(500, "from the future")
        val edited = withFuture.withNum(7, 3600)
        assertEquals("from the future", edited.string(500))
        assertEquals(Config.DeviceConfig.Role.ROUTER, Config.DeviceConfig.ADAPTER.decode(edited.encode()).role)
    }

    // ------------------------------------------------------------ the spec against the real protobufs

    /** Writes a non-default value into every setting and checks Wire reads it back from the same field. */
    @Test fun everySettingLandsInItsProtobufField() {
        val all = MtSpec.fields.values + MtSpec.channel
        for (f in all) {
            val v: (ProtoFields) -> ProtoFields = when (f.kind) {
                MtK.BOOL -> { m -> m.withBool(f.path.last(), true) }
                MtK.FLOAT -> { m -> m.withFloat(f.path.last(), 1.5f) }
                MtK.TEXT, MtK.SECRET -> { m -> m.withString(f.path.last(), "x") }
                MtK.KEY, MtK.PSK -> { m -> m.withBytes(f.path.last(), ByteArray(16) { 1 }) }
                MtK.KEYS -> { m -> m.withAllBytes(f.path.last(), listOf(ByteArray(32) { 2 })) }
                MtK.NODES -> { m -> m.withNums(f.path.last(), listOf(5)) }
                MtK.IPV4 -> { m -> m.withFixed32(f.path.last(), 0x0100007F) }
                MtK.LIST -> { m -> m.withMsgs(f.path.last(), listOf(ProtoFields.EMPTY.withNum(f.sub.first().path.last(), 2))) }
                MtK.ENUM, MtK.FLAGS, MtK.PRECISION -> { m -> m.withNum(f.path.last(), f.opts.last().first.takeIf { it != 0L } ?: 1L) }
                else -> { m -> m.withNum(f.path.last(), 2) }
            }
            val msg = ProtoFields.EMPTY.update(f.path.dropLast(1), v)
            val back: ByteArray = when {
                f.sec == null -> ChannelSettings.ADAPTER.encode(ChannelSettings.ADAPTER.decode(msg.encode()))
                f.sec == MtSection.OWNER -> User.ADAPTER.decode(msg.encode()).encode()
                f.sec == MtSection.UI -> MtSection.uiOf(msg.encode()).encode()
                f.sec!!.isConfig -> ProtoFields.parse(MtSection.configOf(f.sec!!, msg.encode()).encode()).bytes(f.sec!!.config)
                else -> ProtoFields.parse(MtSection.moduleOf(f.sec!!, msg.encode()).encode()).bytes(f.sec!!.module)
            }
            // Wire drops a field it doesn't recognise as that type into unknown fields, which it re-encodes as-is,
            // so also check the typed object isn't the default.
            assertTrue("${f.key} lost", ProtoFields.parse(back).at(f.path.dropLast(1)).has(f.path.last()))
            val typed: com.squareup.wire.Message<*, *> = when {
                f.sec == null -> ChannelSettings.ADAPTER.decode(msg.encode())
                f.sec == MtSection.OWNER -> User.ADAPTER.decode(msg.encode())
                f.sec == MtSection.UI -> MtSection.uiOf(msg.encode())
                f.sec!!.isConfig -> MtSection.configOf(f.sec!!, msg.encode())
                else -> MtSection.moduleOf(f.sec!!, msg.encode())
            }
            assertFalse("${f.key} went to unknown fields: $typed", unknownAnywhere(typed))
        }
    }

    /** True if Wire filed anything under unknown fields, which means a field number in the spec is wrong. */
    private fun unknownAnywhere(m: com.squareup.wire.Message<*, *>): Boolean {
        if (m.unknownFields.size > 0) return true
        for (fld in m.javaClass.declaredFields) {
            if (java.lang.reflect.Modifier.isStatic(fld.modifiers)) continue
            fld.isAccessible = true
            when (val v = fld.get(m)) {
                is com.squareup.wire.Message<*, *> -> if (unknownAnywhere(v)) return true
                is List<*> -> if (v.filterIsInstance<com.squareup.wire.Message<*, *>>().any { unknownAnywhere(it) }) return true
            }
        }
        return false
    }

    @Test fun layoutPlacesEveryFieldOnceAndKnowsEveryPiece() {
        val placed = MtSpec.parts.flatMap { p -> p.rows.filterIsInstance<MtRow.Field>().map { it.key } }
        assertEquals(placed.size, placed.toSet().size)
        assertEquals(MtSpec.fields.keys, placed.toSet())
        val pieces = MtSpec.parts.flatMap { p -> p.rows.filterIsInstance<MtRow.Piece>().map { it.id } }.toSet()
        assertEquals(setOf("overview", "fixedpos", "channels", "privkey", "ringtone", "canned", "tz", "settime", "maint", "mirror"), pieces)
        MtSpec.fields.values.forEach { f -> f.showIf?.let { assertNotNull("${f.key} depends on ${it.first}", MtSpec.fields[it.first]) } }
    }

    @Test fun everyLabelIsTranslated() {
        val presetNames = MtSpec.fields.getValue("lora.modem_preset").opts.map { it.second }.toSet()
        val texts = (MtSpec.fields.values + MtSpec.channel + MtSpec.fields.values.flatMap { it.sub }).filter { !it.noTr }.flatMap { f ->
            listOfNotNull(f.label, f.help) + f.opts.map { it.second }.filter { it !in presetNames } + f.optHelp.values
        } + MtSpec.parts.flatMap { p -> listOfNotNull(p.chip, p.title, p.subtitle) + p.rows.filterIsInstance<MtRow.Head>().map { it.text } }
        val names = setOf("CalTopo", "Victron VE.Direct", "SH1107 128×128")
        val words = texts.filter { t -> t.any { it.isLetter() } && t !in names && !Regex("[0-9A-Z]+ ?bit/s|[0-9A-Z ]+").matches(t) }.toSet()
        val missingEs = words.filter { org.highbridge.app.ui.I18n.es[it] == null }
        val missingNb = words.filter { org.highbridge.app.ui.I18n.nb[it] == null }
        assertTrue("Spanish missing: $missingEs", missingEs.isEmpty())
        assertTrue("Norwegian missing: $missingNb", missingNb.isEmpty())
    }

    // ------------------------------------------------------------ helpers

    @Test fun timeZonesBecomePosixRules() {
        assertEquals("CST6CDT,M3.2.0,M11.1.0", posixTz(java.time.ZoneId.of("America/Chicago")))
        assertEquals("GMT0BST,M3.5.0/1,M10.5.0", posixTz(java.time.ZoneId.of("Europe/London")))
        assertEquals("CET-1CEST,M3.5.0,M10.5.0/3", posixTz(java.time.ZoneId.of("Europe/Oslo")))
        assertEquals("AEST-10AEDT,M10.1.0,M4.1.0/3", posixTz(java.time.ZoneId.of("Australia/Sydney")))
        assertEquals("IST-5:30", posixTz(java.time.ZoneId.of("Asia/Kolkata")))
        assertEquals("JST-9", posixTz(java.time.ZoneId.of("Asia/Tokyo")))
        // No daylight time since 2019; Java may name it BRT or only by its offset.
        assertTrue(posixTz(java.time.ZoneId.of("America/Sao_Paulo")).let { it == "BRT3" || it == "<-03>3" })
    }

    @Test fun smallParsers() {
        assertEquals(listOf(0xa1b2c3d4L, 5L), parseNodeList("!a1b2c3d4, 5"))
        assertNull(parseNodeList("!zz"))
        assertNull(parseIp("10.0.0.256")); assertNull(parseIp("10.0.0"))
        assertEquals(32, decodeKey("ab".repeat(32))!!.size)
        assertEquals(32, decodeKey(java.util.Base64.getEncoder().encodeToString(ByteArray(32) { 5 }))!!.size)
        assertEquals(listOf(1), decodeKey("AQ")!!.map { it.toInt() })
        assertEquals("3 h", span(10800)); assertEquals("1 h 30 min", span(5400)); assertEquals("45 min", span(2700)); assertEquals("2 d 4 h", span(187_200))
    }

    // ------------------------------------------------------------ the radio

    private fun connected(): Pair<FakeMeshtastic, MeshtasticRadio> = runBlocking {
        val link = FakeMeshtastic(); val mt = MeshtasticRadio(link)
        mt.remoteGapMs = 10
        mt.connect("fake").getOrThrow()
        withTimeout(5000) { while (mt.settings.value.statusMessage == null || mt.settings.value.channels.isEmpty()) delay(20) }
        link to mt
    }

    @Test fun handshakeFillsTheNewParts() {
        val (_, mt) = connected()
        val st = mt.settings.value
        assertEquals("here", st.statusMessage?.node_status)
        assertEquals("Kitchen", st.owner?.long_name)
        assertTrue(st.excludes(MtSection.DETECTION))
        assertFalse(st.excludes(MtSection.MQTT))
        assertEquals(-1L, ProtoFields.parse(st.bytesOf(MtSection.LORA)).num(10))
        assertEquals(Channel.Role.PRIMARY, st.channels[0]?.role)
    }

    @Test fun ownerNamesRespectTargetFirmwareAndUtf8() = runBlocking {
        val (link, mt) = connected()
        val base = "a".repeat(21)
        val name = base + "🌉é"
        mt.setOwnerName(name, "TEST").getOrThrow()
        val written = link.sent.last().second.set_owner!!
        assertEquals(base + "🌉", written.long_name)
        assertTrue(written.is_licensed)
        assertEquals(written, mt.settings.value.owner)
        assertEquals("a".repeat(24), mt.settings.value.fitOwnerName("a".repeat(24) + "é"))
        val older = mt.settings.value.copy(metadata = DeviceMetadata(firmware_version = "2.7.15"))
        assertEquals(name, older.fitOwnerName(name))
        assertEquals(39, older.fitOwnerName("a".repeat(42)).length)
    }

    @Test fun localSaveIsOneTransaction() = runBlocking {
        val (link, mt) = connected()
        link.sent.clear()
        val lora = ProtoFields.parse(mt.settings.value.bytesOf(MtSection.LORA)).withNum(8, 5)
        val owner = ProtoFields.parse(mt.settings.value.bytesOf(MtSection.OWNER)).withString(2, "Garage")
        mt.saveSections(mapOf(MtSection.LORA to lora.encode(), MtSection.OWNER to owner.encode())).getOrThrow()
        val kinds = link.sent.map { (_, a) -> when { a.begin_edit_settings == true -> "begin"; a.commit_edit_settings == true -> "commit"; a.set_config != null -> "config"; a.set_owner != null -> "owner"; else -> "?" } }
        assertEquals(listOf("begin", "config", "owner", "commit"), kinds)
        val owned = link.sent.first { it.second.set_owner != null }.second.set_owner!!
        assertEquals("Garage", owned.long_name)
        assertTrue("licensed flag kept", owned.is_licensed)
        assertEquals(5, mt.settings.value.lora?.hop_limit)
        assertEquals(5, mt.currentLora?.hop_limit)
        assertEquals("Garage", mt.settings.value.owner?.long_name)
    }

    @Test fun remoteReadAndWrite() = runBlocking {
        val (link, mt) = connected()
        val far = MeshtasticRadio.idOf(link.far)
        mt.requestSections(far, listOf(MtSection.LORA, MtSection.SECURITY, MtSection.CHANNELS)).getOrThrow()
        withTimeout(5000) { while (mt.remoteSettings.value[far]?.lora == null || mt.remoteSettings.value[far]?.channels?.size != 8) delay(20) }
        val rs = mt.remoteSettings.value.getValue(far)
        assertEquals(5, rs.lora?.hop_limit)
        assertEquals(0, rs.security?.private_key?.size)
        assertEquals("Far", rs.channels[0]?.settings?.name)
        // A write goes straight to the node (no edit transaction), carrying the passkey from its last reply.
        link.sent.clear()
        mt.saveSections(mapOf(MtSection.LORA to ProtoFields.parse(rs.bytesOf(MtSection.LORA)).withNum(8, 2).encode()), far).getOrThrow()
        val set = link.sent.single { it.second.set_config != null }
        assertEquals(link.far, set.first)
        assertTrue(set.second.session_passkey.size > 0)
        assertTrue(link.sent.none { it.second.begin_edit_settings == true })
        assertEquals(2, mt.remoteSettings.value[far]?.lora?.hop_limit)
        assertEquals(3, mt.settings.value.lora?.hop_limit)
    }

    @Test fun ownerRingtoneFixedPositionAndChannels() = runBlocking {
        val (link, mt) = connected()
        mt.requestSections(null, listOf(MtSection.RINGTONE)).getOrThrow()
        withTimeout(5000) { while (mt.settings.value.ringtone == null) delay(20) }
        assertEquals("beep:d=4,o=5,b=120:c", mt.settings.value.ringtone)
        mt.setFixedPosition(44.95, -93.09, 260).getOrThrow()
        val pos = link.sent.last().second.set_fixed_position!!
        assertEquals(449_500_000, pos.latitude_i); assertEquals(260, pos.altitude)
        assertTrue(mt.settings.value.position?.fixed_position == true)
        mt.removeFixedPosition().getOrThrow()
        assertEquals(true, link.sent.last().second.remove_fixed_position)
        val ch = ChannelSettings(name = "Hike", psk = ByteArray(16) { 6 }.toByteString(), uplink_enabled = true,
            module_settings = org.meshtastic.proto.ModuleSettings(position_precision = 13))
        mt.saveChannel(1, ch).getOrThrow()
        val written = link.sent.last().second.set_channel!!
        assertEquals(Channel.Role.SECONDARY, written.role)
        assertEquals(13, written.settings?.module_settings?.position_precision)
        assertTrue(mt.channels.value.any { it.index == 1 && it.name == "Hike" })
        assertFalse(mt.settings.value.mutedConversation("MESHTASTIC:ch:1"))
        mt.saveChannel(1, ch.copy(module_settings = ch.module_settings!!.copy(is_muted = true))).getOrThrow()
        assertTrue(mt.settings.value.mutedConversation("MESHTASTIC:ch:1"))
        for (other in listOf("MESHTASTIC:ch:0", "MESHCORE:ch:1", "MESHTASTIC:dm:1", "MESHTASTIC:ch:bad")) {
            assertFalse(mt.settings.value.mutedConversation(other))
        }
        assertEquals(13, link.sent.last().second.set_channel!!.settings!!.module_settings!!.position_precision)
        mt.saveChannel(1, ch).getOrThrow()
        assertFalse(mt.settings.value.mutedConversation("MESHTASTIC:ch:1"))
    }
}
