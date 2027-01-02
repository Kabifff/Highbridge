// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.web

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okio.ByteString.Companion.toByteString
import org.highbridge.app.ui.MeshCoreSettingsPanel
import org.highbridge.app.ui.OpenSections
import org.highbridge.app.ui.panelKey
import org.highbridge.app.ui.theme.StPaulMeshTheme
import org.highbridge.core.protocol.MeshNode
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.core.protocol.RadioEvent
import org.highbridge.core.protocol.SensorReading
import org.highbridge.core.protocol.link.StreamLink
import org.highbridge.protocol.meshcore.MeshCoreLink
import org.highbridge.protocol.meshcore.MeshCoreRadio
import org.highbridge.protocol.meshtastic.MeshtasticLink
import org.highbridge.protocol.meshtastic.MeshtasticRadio
import org.highbridge.web.compat.RadioThread
import org.meshtastic.proto.Channel
import org.meshtastic.proto.ChannelSettings
import org.meshtastic.proto.Config
import org.meshtastic.proto.DeviceMetadata
import org.meshtastic.proto.FromRadio
import org.meshtastic.proto.ModuleConfig
import org.meshtastic.proto.MyNodeInfo
import org.meshtastic.proto.NodeInfo
import org.meshtastic.proto.ToRadio
import org.meshtastic.proto.User
import org.highbridge.web.ui.NodeDetailsScreen
import org.highbridge.web.ui.PageColumn
import org.highbridge.web.ui.RadioSettingsScreen
import org.highbridge.web.ui.SectionCard
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.create
import platform.Foundation.writeToFile
import kotlin.test.Test
import kotlin.test.assertTrue

/** A Meshtastic radio that answers want_config with a full setup, as firmware 2.8 does, so every settings part shows. */
private class SetUpMeshtastic : MeshtasticLink {
    override val name = "Test radio"
    private val out = MutableSharedFlow<ByteArray>(extraBufferCapacity = 256)
    override val frames = out
    override val logs = MutableSharedFlow<String>()
    override val connected = MutableStateFlow(true)
    override suspend fun open() {}
    override fun close() {}
    override suspend fun send(toRadio: ByteArray) {
        val id = ToRadio.ADAPTER.decode(toRadio).want_config_id ?: return
        val me = 0x11223344
        listOf(
            FromRadio(my_info = MyNodeInfo(my_node_num = me)),
            FromRadio(metadata = DeviceMetadata(firmware_version = "2.8.1", hasWifi = true, hasBluetooth = true)),
            FromRadio(node_info = NodeInfo(num = me, user = User(id = "!11223344", long_name = "Kitchen", short_name = "KIT"))),
            FromRadio(config = Config(device = Config.DeviceConfig(role = Config.DeviceConfig.Role.CLIENT, node_info_broadcast_secs = 10800, tzdef = "CST6CDT,M3.2.0,M11.1.0"))),
            FromRadio(config = Config(position = Config.PositionConfig(position_broadcast_secs = 900, position_broadcast_smart_enabled = true))),
            FromRadio(config = Config(power = Config.PowerConfig(ls_secs = 300))),
            FromRadio(config = Config(network = Config.NetworkConfig(wifi_enabled = false, ntp_server = "meshtastic.pool.ntp.org"))),
            FromRadio(config = Config(display = Config.DisplayConfig(screen_on_secs = 60))),
            FromRadio(config = Config(lora = Config.LoRaConfig(region = Config.LoRaConfig.RegionCode.US, use_preset = true,
                modem_preset = Config.LoRaConfig.ModemPreset.MEDIUM_FAST, hop_limit = 3, tx_enabled = true))),
            FromRadio(config = Config(bluetooth = Config.BluetoothConfig(enabled = true, mode = Config.BluetoothConfig.PairingMode.FIXED_PIN, fixed_pin = 123456))),
            FromRadio(config = Config(security = Config.SecurityConfig(public_key = ByteArray(32) { 7 }.toByteString(), private_key = ByteArray(32) { 9 }.toByteString()))),
            FromRadio(moduleConfig = ModuleConfig(mqtt = ModuleConfig.MQTTConfig(enabled = false, root = "msh"))),
            FromRadio(moduleConfig = ModuleConfig(telemetry = ModuleConfig.TelemetryConfig(device_update_interval = 1800))),
            FromRadio(moduleConfig = ModuleConfig(neighbor_info = ModuleConfig.NeighborInfoConfig(enabled = true, update_interval = 14400))),
            FromRadio(moduleConfig = ModuleConfig(range_test = ModuleConfig.RangeTestConfig())),
            FromRadio(moduleConfig = ModuleConfig(store_forward = ModuleConfig.StoreForwardConfig())),
            FromRadio(moduleConfig = ModuleConfig(external_notification = ModuleConfig.ExternalNotificationConfig())),
            FromRadio(moduleConfig = ModuleConfig(canned_message = ModuleConfig.CannedMessageConfig())),
            FromRadio(moduleConfig = ModuleConfig(detection_sensor = ModuleConfig.DetectionSensorConfig())),
            FromRadio(moduleConfig = ModuleConfig(paxcounter = ModuleConfig.PaxcounterConfig())),
            FromRadio(channel = Channel(index = 0, role = Channel.Role.PRIMARY, settings = ChannelSettings(psk = byteArrayOf(1).toByteString()))),
            FromRadio(channel = Channel(index = 1, role = Channel.Role.SECONDARY, settings = ChannelSettings(name = "StPaul", psk = ByteArray(16) { 5 }.toByteString()))),
            FromRadio(config_complete_id = id),
        ).forEach { check(out.tryEmit(it.encode())) }
    }
}

private class QuietStream : StreamLink {
    override val name = "test"
    override val incoming = MutableSharedFlow<ByteArray>()
    override val isOpen = MutableStateFlow(false)
    override suspend fun open(): Result<Unit> = Result.success(Unit)
    override suspend fun write(data: ByteArray): Result<Unit> = Result.success(Unit)
    override fun close() {}
}

/**
 * The node page and every radio setting, drawn as an iPhone would draw them, with each section opened. A setting that
 * can't be drawn here (a Java piece the stand-ins lack, a bad format) fails the test. Pictures of the pages are saved
 * as hb-*.png in the simulator's temporary folder; the iOS workflow collects them.
 */
@OptIn(ExperimentalTestApi::class)
class ScreensTest {
    @Test fun channelQrIsLocalPng() {
        val bytes = qrImage("https://meshtastic.org/e/#example-test-only")
        assertTrue(bytes.take(8) == listOf(137,80,78,71,13,10,26,10).map { it.toByte() })
    }
    private val scope = CoroutineScope(SupervisorJob() + RadioThread.dispatcher)
    private val hub = WebHub(Store(scope), scope)

    @OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
    private fun ComposeUiTest.snap(name: String) {
        waitForIdle()
        val png = Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData(EncodedImageFormat.PNG)?.bytes ?: return
        val dir = NSTemporaryDirectory() + "highbridge-screens"
        NSFileManager.defaultManager.createDirectoryAtPath(dir, withIntermediateDirectories = true, attributes = null, error = null)
        val path = "$dir/hb-$name.png"
        png.usePinned { NSData.create(bytes = it.addressOf(0), length = png.size.toULong()).writeToFile(path, atomically = true) }
        println("Saved $path")
    }

    /** A phone-sized window, tall enough to show a long page. */
    private fun ComposeUiTest.show(dark: Boolean = false, content: @Composable () -> Unit) = setContent {
        StPaulMeshTheme(darkTheme = dark) {
            Surface(color = MaterialTheme.colorScheme.background) { Box(Modifier.size(393.dp, 2200.dp)) { content() } }
        }
    }

    @Test
    fun nodePage() = runComposeUiTest {
        val now = Browser.nowMs()
        val key = "MESHTASTIC:!a1b2c3d4"
        hub.mergeNodes(ProtocolType.MESHTASTIC, listOf(
            MeshNode("!a1b2c3d4", "CHIL", "Cathedral Hill repeater", ProtocolType.MESHTASTIC, rssi = -97, snr = 6.25f, hopsAway = 1,
                latitude = 44.946, longitude = -93.109, batteryPct = 87, voltage = 4.05f, lastHeardMs = now - 120_000),
            MeshNode("!0badf00d", "W7TH", "West 7th roof", ProtocolType.MESHTASTIC, lastHeardMs = now - 600_000),
        ))
        (0 until 8).forEach { i ->
            hub.onEvent(RadioEvent.Telemetry(ProtocolType.MESHTASTIC, "!a1b2c3d4", now - (8 - i) * 900_000L, batteryPct = 95 - i, voltage = 4.15f - i * 0.01f,
                channelUtil = 4f + i, airUtilTx = 1.5f, temperatureC = 3f + i * 0.4f, humidityPct = 70f,
                readings = listOf(SensorReading("PM2.5", 8.0 + i, "µg/m³"))))
        }
        hub.onEvent(RadioEvent.Route(ProtocolType.MESHTASTIC, "!a1b2c3d4", listOf("!0badf00d"), listOf(7.5f, 5.5f)))
        hub.setNickname(key, "Cathedral Hill")
        waitUntil(timeoutMillis = 5_000) { hub.nodes.value[key]?.longName == "Cathedral Hill" }
        listOf("node:name", "node:details", "node:telemetry", "node:route").forEach { OpenSections.set(it, true) }
        show { NodeDetailsScreen(hub, key, onBack = {}, openChat = {}, remoteAdmin = { _, _ -> }) }
        onAllNodesWithText("Cathedral Hill")[0].assertExists()
        onNodeWithText("Its own name: Cathedral Hill repeater").assertExists()
        onNodeWithText("EN34kw").assertExists()
        onNodeWithText("Cathedral Hill · EN34kw").assertExists()
        onNodeWithText("Out: You → W7TH (7.5 dB) → CHIL (5.5 dB)").assertExists()
        onNodeWithText("Sensor readings").assertExists()
        snap("node-details")
    }

    @Test
    fun meshtasticSettings() = runComposeUiTest {
        val mt = MeshtasticRadio(SetUpMeshtastic())
        runBlocking(RadioThread.dispatcher) { hub.attach(mt, RadioInfo(ProtocolType.MESHTASTIC, "Bluetooth", "Test radio", false)) {} }
        show(dark = true) { RadioSettingsScreen(hub, ProtocolType.MESHTASTIC, null, onBack = {}) }
        onNodeWithText("Meshtastic radio settings").assertExists()
        onNodeWithText("You on the mesh").assertExists()
        snap("meshtastic-settings")
        // Every section open at once: each setting's editor has to draw.
        onNodeWithText("Expand all").performClick()
        waitForIdle()
        snap("meshtastic-settings-open")
        listOf("Collapse all", "Use this device's time zone", "Review and apply", "Set the radio's clock from this device").forEach { text ->
            assertTrue(onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty(), "Not on the page with every section open: $text")
        }
    }

    @Test
    fun meshCoreSettingsWaitForTheRadio() = runComposeUiTest {
        val mc = MeshCoreRadio(MeshCoreLink(QuietStream(), isSerial = true))
        show {
            PageColumn {
                MeshCoreSettingsPanel(mc, section = { title, subtitle, content -> SectionCard(title, subtitle, foldKey = panelKey(title)) { content() } },
                    notify = { _, _ -> })
            }
        }
        onNodeWithText("Waiting for the radio to send its settings…").assertExists()
    }

    @Test
    fun settingsPageWithoutARadio() = runComposeUiTest {
        show { RadioSettingsScreen(hub, ProtocolType.MESHCORE, null, onBack = {}) }
        onNodeWithText("MeshCore radio settings").assertExists()
        onNodeWithText("Connect your MeshCore radio on the Radios page to change its settings.").assertExists()
    }
}
