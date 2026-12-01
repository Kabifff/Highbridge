// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.protocol.meshtastic

import org.meshtastic.proto.AdminMessage
import org.meshtastic.proto.Config
import org.meshtastic.proto.DeviceUIConfig
import org.meshtastic.proto.ModuleConfig
import org.meshtastic.proto.User

/**
 * The parts of a Meshtastic radio's setup that can be read and written as a whole.
 * [config] is the field number inside Config, [module] inside ModuleConfig; [excluded] is the bit a radio sets in
 * DeviceMetadata.excluded_modules when its firmware was built without that part.
 */
enum class MtSection(val config: Int = 0, val module: Int = 0, val excluded: Int = 0) {
    DEVICE(config = 1), POSITION(config = 2), POWER(config = 3), NETWORK(config = 4, excluded = 16384), DISPLAY(config = 5),
    LORA(config = 6), BLUETOOTH(config = 7, excluded = 8192), SECURITY(config = 8),
    /** The touchscreen (MUI) settings. Read and written with their own admin calls rather than set_config. */
    UI(config = 10),
    MQTT(module = 1, excluded = 1), SERIAL(module = 2, excluded = 2), ALERTS(module = 3, excluded = 4), STORE_FORWARD(module = 4, excluded = 8),
    RANGE_TEST(module = 5, excluded = 16), TELEMETRY(module = 6, excluded = 32), CANNED(module = 7, excluded = 64), AUDIO(module = 8, excluded = 128),
    REMOTE_HARDWARE(module = 9, excluded = 256), NEIGHBORS(module = 10, excluded = 512), AMBIENT_LIGHT(module = 11, excluded = 1024),
    DETECTION(module = 12, excluded = 2048), PAXCOUNTER(module = 13, excluded = 4096), STATUS(module = 14, excluded = 32768),
    TRAFFIC(module = 15, excluded = 65536), TAK(module = 16, excluded = 131072), BEACON(module = 17, excluded = 262144),
    /** The owner record: names and the unmessageable flag. */
    OWNER,
    // Read-only extras that come back through their own requests.
    CANNED_TEXT, RINGTONE, CHANNELS, METADATA;

    val isConfig get() = config != 0 && this != UI
    val isModule get() = module != 0

    /** The admin request that asks a radio for this part. CHANNELS asks for one slot at a time, see [MeshtasticRadio.requestSections]. */
    internal fun request(): AdminMessage? = when {
        this == UI -> AdminMessage(get_ui_config_request = true)
        isConfig -> AdminMessage.ConfigType.fromValue(config - 1)?.let { AdminMessage(get_config_request = it) }
        isModule -> AdminMessage.ModuleConfigType.fromValue(module - 1)?.let { AdminMessage(get_module_config_request = it) }
        this == OWNER -> AdminMessage(get_owner_request = true)
        this == CANNED_TEXT -> AdminMessage(get_canned_message_module_messages_request = true)
        this == RINGTONE -> AdminMessage(get_ringtone_request = true)
        this == METADATA -> AdminMessage(get_device_metadata_request = true)
        else -> null
    }

    companion object {
        /** The parts holding editable settings, in the order a full read asks for them. */
        val EDITABLE = entries.filter { it.isConfig || it.isModule || it == UI || it == OWNER }

        fun ofConfig(c: Config): MtSection? = entries.firstOrNull { it.isConfig && ProtoFields.parse(c.encode()).has(it.config) }
        fun ofModule(m: ModuleConfig): MtSection? = entries.firstOrNull { it.isModule && ProtoFields.parse(m.encode()).has(it.module) }

        /** Wraps one part's bytes into the message that writes it. */
        fun configOf(s: MtSection, bytes: ByteArray): Config = Config.ADAPTER.decode(ProtoFields.EMPTY.withMsg(s.config, ProtoFields.parse(bytes)).encode())
        fun moduleOf(s: MtSection, bytes: ByteArray): ModuleConfig = ModuleConfig.ADAPTER.decode(ProtoFields.EMPTY.withMsg(s.module, ProtoFields.parse(bytes)).encode())
        fun ownerOf(bytes: ByteArray): User = User.ADAPTER.decode(bytes)
        fun uiOf(bytes: ByteArray): DeviceUIConfig = DeviceUIConfig.ADAPTER.decode(bytes)
    }
}
