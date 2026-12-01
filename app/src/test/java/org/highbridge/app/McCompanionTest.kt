// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.highbridge.core.protocol.link.StreamLink
import org.highbridge.protocol.meshcore.MC
import org.highbridge.protocol.meshcore.MeshCoreLink
import org.highbridge.protocol.meshcore.MeshCoreRadio
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * A MeshCore companion radio in software, answering the way firmware 1.18 (protocol 14) does: byte layouts,
 * range checks and error codes copied from examples/companion_radio/MyMesh.cpp. Lets the tests drive
 * MeshCoreRadio end to end and check exactly what the firmware would store.
 */
open class FakeCompanion(var fwCode: Int = 14, val wifi: Boolean = false, val keyExport: Boolean = true) : StreamLink {
    override val name = "fake"
    override val incoming = MutableSharedFlow<ByteArray>(extraBufferCapacity = 64)
    override val isOpen = MutableStateFlow(false)
    protected val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val log = mutableListOf<ByteArray>()

    // NodePrefs
    var nodeName = "a1b2c3d4"; var txPower = 22; val maxTx = 22; var lat = 0; var lon = 0
    var multiAcks = 0; var advertLoc = 0; var telBase = 0; var telLoc = 0; var telEnv = 0; var manualAdd = 0
    var freq = 910.525f; var bw = 62.5f; var sf = 7; var cr = 5; var repeat = false; var pathHashMode = 0
    var blePin = 123456; var rxDelay = 0f; var airtime = 1f; var autoAddConfig = 0x1E; var autoAddMaxHops = 0
    var scopeName = ""; var scopeKey = ByteArray(16); var tz = 0; var clock = 1_800_000_000L
    var wifiSsid = ""; var wifiPwd = ""; var wifiEnabled = 0
    var cad = false; var rxGain = false; var intThresh = 0; var agc = 0; var txDelay = 0.5f; var directTxDelay = 0.3f
    val customVars = linkedMapOf("gps" to "0", "gps_interval" to "900")
    var privateKey = ByteArray(64) { (it + 1).toByte() }
    val pubKey = ByteArray(32) { (0xA0 + it).toByte() }
    data class C(val key: ByteArray, var type: Int, var flags: Int, var outPathLen: Int, var outPath: ByteArray, var name: String)
    val contacts = mutableListOf<C>()

    override suspend fun open(): Result<Unit> { isOpen.value = true; return Result.success(Unit) }
    override fun close() { isOpen.value = false }
    /** A late reply to some earlier command, delivered just before the next real one (as a slow BLE link can). */
    var strayBeforeNextReply: ByteArray? = null
    override suspend fun write(data: ByteArray): Result<Unit> {
        log += data
        val replies = listOfNotNull(strayBeforeNextReply.also { strayBeforeNextReply = null }) + handle(data)
        scope.launch { replies.forEach { incoming.emit(it) } }
        return Result.success(Unit)
    }

    protected fun le(n: Int) = ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN)
    protected fun ok() = byteArrayOf(0)
    protected fun err(code: Int) = byteArrayOf(1, code.toByte())
    protected fun u32(b: ByteArray, o: Int) = ByteBuffer.wrap(b, o, 4).order(ByteOrder.LITTLE_ENDIAN).int
    private fun cstr(b: ByteArray, o: Int, n: Int): String { val e = (o until minOf(b.size, o + n)).firstOrNull { b[it].toInt() == 0 } ?: minOf(b.size, o + n); return String(b, o, e - o) }

    fun selfInfo(): ByteArray {
        val nb = nodeName.toByteArray()
        val b = le(58 + nb.size).put(5).put(1).put(txPower.toByte()).put(maxTx.toByte()).put(pubKey).putInt(lat).putInt(lon)
            .put(multiAcks.toByte()).put(advertLoc.toByte()).put(((telEnv shl 4) or (telLoc shl 2) or telBase).toByte()).put(manualAdd.toByte())
            .putInt((freq * 1000).toInt()).putInt((bw * 1000).toInt()).put(sf.toByte()).put(cr.toByte()).put(nb)
        return b.array()
    }

    protected open fun cli(cmd: String): String = when {
        cmd == "get tz.offset" -> "> $tz"
        cmd.startsWith("set tz.offset ") -> cmd.removePrefix("set tz.offset ").toFloat().toInt().let { if (it < -12 || it > 14) "Error, must be from -12 to +14" else { tz = it; "OK" } }
        cmd == "get cad" -> "> " + if (cad) "on" else "off"
        cmd.startsWith("set cad ") -> { cad = cmd.substring(8).startsWith("on"); "OK" }
        cmd == "get radio.rxgain" -> "> " + if (rxGain) "on" else "off"
        cmd.startsWith("set radio.rxgain ") -> { rxGain = cmd.substring(17).startsWith("on"); "OK" }
        cmd == "get int.thresh" -> "> $intThresh"
        cmd.startsWith("set int.thresh ") -> { intThresh = cmd.substring(15).toInt(); "OK" }
        cmd == "get agc.reset.interval" -> "> $agc"
        cmd.startsWith("set agc.reset.interval ") -> { agc = cmd.substring(23).toInt() / 4 * 4; "OK - interval rounded to $agc" }
        cmd == "get txdelay" -> "> $txDelay"
        cmd.startsWith("set txdelay ") -> cmd.substring(12).toFloat().let { if (it in 0f..2f) { txDelay = it; "OK" } else "Error, must be 0-2" }
        cmd == "get direct.txdelay" -> "> $directTxDelay"
        cmd.startsWith("set direct.txdelay ") -> cmd.substring(19).toFloat().let { if (it in 0f..2f) { directTxDelay = it; "OK" } else "Error, must be 0-2" }
        wifi && cmd.startsWith("set wifi.ssid ") -> { wifiSsid = cmd.substring(14).take(32); "> wifi.ssid is now $wifiSsid (set wifi.pwd too, then reboot)" }
        wifi && cmd.startsWith("set wifi.pwd ") -> { wifiPwd = cmd.substring(13).take(63); "> wifi.pwd updated (reboot to apply)" }
        wifi && cmd == "set wifi.clear" -> { wifiSsid = ""; wifiPwd = ""; "> wifi config cleared (reboot to apply)" }
        wifi && cmd == "get wifi.ssid" -> "> " + wifiSsid.ifEmpty { "(not set)" }
        wifi && cmd.startsWith("set wifi.enabled ") -> { wifiEnabled = if (cmd.substring(17).toIntOrNull() ?: 0 != 0) 1 else 0; "> wifi.enabled is now $wifiEnabled (reboot to apply)" }
        wifi && cmd == "get wifi.enabled" -> "> $wifiEnabled"
        wifi && cmd == "get wifi.status" -> "> disconnected"
        wifi && cmd == "get wifi.ip" -> "> (not connected)"
        cmd == "poweroff" || cmd == "shutdown" -> { isOpen.value = false; "" }
        else -> "Unknown command"
    }

    open fun handle(f: ByteArray): List<ByteArray> {
        val len = f.size
        return when (f[0].toInt() and 0xFF) {
            1 -> listOf(selfInfo())
            22 -> listOf(le(82).put(13).put(fwCode.toByte()).put(175.toByte()).put(40).putInt(blePin)
                .put("29 Nov 2026".toByteArray().copyOf(12)).put("Heltec V4".toByteArray().copyOf(40)).put("v1.18.0".toByteArray().copyOf(20))
                .put(if (repeat) 1 else 0).put(pathHashMode.toByte()).array().let { if (fwCode >= 10) it else it.copyOf(80) })
            6 -> { val s = u32(f, 1).toLong() and 0xFFFFFFFFL; if (s >= clock) { clock = s; listOf(ok()) } else listOf(err(6)) }
            5 -> listOf(le(5).put(9).putInt(clock.toInt()).array())
            4 -> listOf(le(5).put(2).putInt(contacts.size).array()) + contacts.map { c ->
                le(1 + 32 + 3 + 64 + 32 + 16).put(3).put(c.key).put(c.type.toByte()).put(c.flags.toByte()).put(c.outPathLen.toByte()).put(c.outPath.copyOf(64))
                    .put(c.name.toByteArray().copyOf(32)).putInt(0).putInt(0).putInt(0).putInt(0).array()
            } + listOf(le(5).put(4).putInt(0).array())
            31 -> listOf(if ((f[1].toInt() and 0xFF) < 40) le(50).put(18).put(f[1]).put(if (f[1].toInt() == 0) "Public".toByteArray().copyOf(32) else ByteArray(32)).put(ByteArray(16)).array() else err(2))
            10 -> listOf(byteArrayOf(10))
            8 -> { val n = minOf(len - 1, 31); nodeName = String(f, 1, n); listOf(ok()) }
            14 -> { val la = u32(f, 1); val lo = u32(f, 5); if (la in -90_000_000..90_000_000 && lo in -180_000_000..180_000_000) { lat = la; lon = lo; listOf(ok()) } else listOf(err(6)) }
            11 -> {
                val fq = u32(f, 1); val b = u32(f, 5); val s = f[9].toInt(); val c = f[10].toInt(); val rp = if (len > 11) f[11].toInt() != 0 else false
                if (rp && fq !in 433_000..433_000) listOf(err(6))
                else if (fq in 150_000..2_500_000 && s in 5..12 && c in 5..8 && b in 7_000..500_000) { freq = fq / 1000f; bw = b / 1000f; sf = s; cr = c; repeat = rp; listOf(ok()) }
                else listOf(err(6))
            }
            12 -> { val p = f[1].toInt(); if (p < -9 || p > maxTx) listOf(err(6)) else { txPower = p; listOf(ok()) } }
            21 -> { rxDelay = u32(f, 1) / 1000f; airtime = u32(f, 5) / 1000f; listOf(ok()) }
            43 -> listOf(le(9).put(23).putInt((rxDelay * 1000).toInt()).putInt((airtime * 1000).toInt()).array())
            38 -> { manualAdd = f[1].toInt(); if (len >= 3) { telBase = f[2].toInt() and 3; telLoc = (f[2].toInt() shr 2) and 3; telEnv = (f[2].toInt() shr 4) and 3
                if (len >= 4) { advertLoc = f[3].toInt(); if (len >= 5) multiAcks = f[4].toInt() } }; listOf(ok()) }
            61 -> if (f[1].toInt() == 0 && len >= 3) { if (f[2] >= 3) listOf(err(6)) else { pathHashMode = f[2].toInt(); listOf(ok()) } } else listOf(err(1))
            20 -> listOf(le(11).put(12).putShort(4012).putInt(120).putInt(1024).array())
            23 -> listOf(if (keyExport) byteArrayOf(14) + privateKey else byteArrayOf(15))
            24 -> if (len >= 65) { privateKey = f.copyOfRange(1, 65); listOf(ok()) } else listOf(err(1))
            37 -> if (len >= 5) { val p = u32(f, 1); if (p == 0 || p in 100000..999999) { blePin = p; listOf(ok()) } else listOf(err(6)) } else listOf(err(1))
            40 -> listOf(byteArrayOf(21) + customVars.entries.joinToString(",") { "${it.key}:${it.value}" }.toByteArray())
            41 -> { val t = String(f, 1, len - 1); val k = t.substringBefore(':', ""); if (len >= 4 && k in customVars) { customVars[k] = t.substringAfter(':'); listOf(ok()) } else listOf(err(6)) }
            56 -> when (f[1].toInt()) {
                0 -> listOf(le(11).put(24).put(0).putShort(4012).putInt(7300).putShort(0).put(2).array())
                1 -> listOf(le(14).put(24).put(1).putShort(-118).put(-97).put(26).putInt(65).putInt(3600).array())
                2 -> listOf(le(30).put(24).put(2).putInt(5000).putInt(321).putInt(1).putInt(2).putInt(3).putInt(4).putInt(17).array())
                else -> listOf(err(6))
            }
            51 -> if (String(f, 1, minOf(5, len - 1)) == "reset") { isOpen.value = false; emptyList() } else listOf(err(1))
            54 -> listOf(ok())
            63 -> if (len >= 1 + 31 + 16) { val n = cstr(f, 1, 31); if (n.isNotEmpty() && n.length < 31) { scopeName = n; scopeKey = f.copyOfRange(32, 48); listOf(ok()) } else listOf(err(6)) }
                  else { scopeName = ""; scopeKey = ByteArray(16); listOf(ok()) }
            64 -> listOf(if (scopeName.isEmpty()) byteArrayOf(28) else byteArrayOf(28) + scopeName.toByteArray().copyOf(31) + scopeKey)
            58 -> { autoAddConfig = f[1].toInt() and 0xFF; if (len >= 3) autoAddMaxHops = minOf(f[2].toInt() and 0xFF, 64); listOf(ok()) }
            59 -> listOf(byteArrayOf(25, autoAddConfig.toByte(), autoAddMaxHops.toByte()))
            60 -> listOf(le(9).put(26).putInt(433_000).putInt(433_000).array())
            66 -> if (fwCode >= 14 && len >= 3) listOf(byteArrayOf(29) + cli(String(f, 1, len - 1)).toByteArray()) else listOf(err(1))
            9 -> {
                val key = f.copyOfRange(1, 33)
                val c = contacts.firstOrNull { it.key.contentEquals(key) } ?: C(key, 0, 0, 0xFF, ByteArray(64), "").also { contacts += it }
                c.type = f[33].toInt(); c.flags = f[34].toInt() and 0xFF; c.outPathLen = f[35].toInt() and 0xFF; c.outPath = f.copyOfRange(36, 100); c.name = cstr(f, 100, 32)
                listOf(ok())
            }
            13 -> { contacts.firstOrNull { it.key.contentEquals(f.copyOfRange(1, 33)) }?.outPathLen = 0xFF; listOf(ok()) }
            7 -> listOf(ok())
            19 -> emptyList()
            else -> listOf(err(1))
        }
    }
}

class McCompanionTest {
    @org.junit.Test
    fun companionSettings() = runBlocking {
        fails = 0
        withTimeout(60_000) {
            val fw = FakeCompanion(wifi = true)
            fw.contacts += FakeCompanion.C(ByteArray(32) { 0x11 }, 2, 0, (1 shl 6) or 2, byteArrayOf(0x21, 0x22, 0x31, 0x32), "Two-byte Rptr")
            fw.contacts += FakeCompanion.C(ByteArray(32) { 0x44 }, 1, 0, 0xFF, ByteArray(64), "Ünïcode friend")
            val mc = MeshCoreRadio(MeshCoreLink(fw, false))
            check("MC fake: connects", mc.connect("fake").isSuccess)
            val st = mc.loadSettings()
            check("MC settings: firmware 14, 350 contacts, 40 channels, PIN 123456", st.device?.firmwareCode == 14 && st.device?.maxContacts == 350 && st.device?.maxChannels == 40 && st.device?.blePin == 123456)
            check("MC settings: client repeat off, path hash 1 byte", st.device?.clientRepeat == false && st.device?.pathHashMode == 0)
            check("MC settings: tuning, autoadd, custom vars", st.tuning?.airtimeFactor == 1f && st.autoAdd?.config == 0x1E && st.customVars["gps_interval"] == "900")
            check("MC settings: battery and storage", st.battery?.battMv == 4012 && st.battery?.usedKb == 120L && st.battery?.totalKb == 1024L)
            check("MC settings: stats from all three replies", st.stats?.uptimeSec == 7300L && st.stats?.queueLen == 2 && st.stats?.noiseFloor == -118 && st.stats?.lastSnr == 6.5f && st.stats?.recv == 5000L && st.stats?.recvErrors == 17L)
            check("MC settings: clock, time zone, Wi-Fi via CLI", st.clockSec != null && st.timezoneOffset == 0 && st.wifi?.ssid == "" && st.wifi?.status == "disconnected")
            check("MC settings: advanced radio via CLI", st.advanced == MeshCoreRadio.Advanced(false, false, 0, 0, 0.5f, 0.3f))
            check("MC settings: allowed repeat range", st.repeatFreqs == listOf(433_000..433_000))

            // Name: multi-byte characters are never cut in half, and the stored name round-trips.
            check("MC name saves", mc.setName("Chris 🛰️ Highbridge relay station").isSuccess)
            check("MC name fits 31 bytes on a character boundary", fw.nodeName.toByteArray().size <= 31 && !fw.nodeName.contains('�') && mc.selfInfo.value?.name == fw.nodeName)
            check("MC blank name refused locally", mc.setName("   ").isFailure)

            // Radio: the repeat byte is always sent on firmware 9+, so client repeat isn't silently switched off.
            fw.repeat = true; fw.freq = 433f; mc.loadSettings()
            check("MC radio keeps repeat when not asked to change it", mc.setRadio(433_000, 62_500, 8, 5, 20).isSuccess && fw.repeat && fw.sf == 8 && fw.txPower == 20)
            check("MC radio refuses repeat on a disallowed frequency", mc.setRadio(910_525, 62_500, 7, 5, null, repeat = true).isFailure && fw.freq == 433f)
            check("MC radio: switch off repeat and move to US preset", mc.setRadio(910_525, 62_500, 7, 5, 22, repeat = false).isSuccess && !fw.repeat && fw.freq == 910.525f && mc.selfInfo.value?.freqKhz == 910_525)
            check("MC radio: tx power clamps to the radio's max", mc.setRadio(910_525, 62_500, 7, 5, 30).isSuccess && fw.txPower == 22)
            check("MC radio: illegal SF refused by firmware", mc.setRadio(910_525, 62_500, 13, 5, null).isFailure)

            // Other params merge with current values.
            check("MC other params: telemetry location to Everyone only", mc.setOtherParams(telemetryLoc = 2).isSuccess && fw.telLoc == 2 && fw.telBase == 0 && fw.telEnv == 0)
            check("MC other params: share position, keep telemetry", mc.setOtherParams(advertLocShare = true).isSuccess && fw.advertLoc == 1 && fw.telLoc == 2 && mc.selfInfo.value?.advertLocShare == true)
            check("MC other params: multi-acks and manual add", mc.setOtherParams(multiAcks = 2, manualAddContacts = true).isSuccess && fw.multiAcks == 2 && fw.manualAdd == 1 && fw.advertLoc == 1)

            check("MC position saves", mc.setAdvertPosition(44.95, -93.06).isSuccess && fw.lat == 44_950_000 && fw.lon == -93_060_000)
            check("MC bad position refused", mc.setAdvertPosition(91.0, 0.0).isFailure)
            check("MC tuning saves ×1000", mc.setTuning(2.5f, 3f).isSuccess && fw.rxDelay == 2.5f && fw.airtime == 3f)
            check("MC tuning out of range refused", mc.setTuning(30f, 1f).isFailure)
            check("MC PIN saves and re-reads", mc.setBluetoothPin(654321).isSuccess && fw.blePin == 654321 && mc.settings.value.device?.blePin == 654321)
            check("MC PIN 0 (radio chooses) saves", mc.setBluetoothPin(0).isSuccess && fw.blePin == 0)
            check("MC 5-digit PIN refused", mc.setBluetoothPin(12345).isFailure)
            check("MC custom var saves", mc.setCustomVar("gps", "1").isSuccess && fw.customVars["gps"] == "1" && mc.settings.value.customVars["gps"] == "1")
            check("MC auto-add saves", mc.setAutoAdd(MC.AUTOADD_REPEATER or MC.AUTOADD_OVERWRITE_OLDEST, 3).isSuccess && fw.autoAddConfig == 0x05 && fw.autoAddMaxHops == 3)
            check("MC path hash mode saves", mc.setPathHashMode(1).isSuccess && fw.pathHashMode == 1 && mc.settings.value.device?.pathHashMode == 1)
            check("MC path hash mode 3 refused", mc.setPathHashMode(3).isFailure)

            check("MC region saves session + default", mc.setRegionScope("#TwinCities").isSuccess && fw.scopeName == "TwinCities" && fw.scopeKey.contentEquals(MC.regionKey("TwinCities")) && mc.settings.value.defaultScope == "TwinCities")
            check("MC region clears", mc.setRegionScope(null).isSuccess && fw.scopeName == "" && mc.settings.value.defaultScope == null)
            check("MC clock: backwards is fine (firmware keeps its time)", run { fw.clock = 4_000_000_000L; mc.syncClock().isSuccess })
            check("MC time zone saves", mc.setTimezone(-6).isSuccess && fw.tz == -6)
            check("MC time zone 20 refused", mc.setTimezone(20).isFailure)
            check("MC Wi-Fi saves", mc.setWifi("Good Turn Guest", "beans and more beans", true).isSuccess && fw.wifiSsid == "Good Turn Guest" && fw.wifiPwd == "beans and more beans" && fw.wifiEnabled == 1)
            check("MC Wi-Fi blank password keeps the old one", mc.setWifi("Other", null, true).isSuccess && fw.wifiPwd == "beans and more beans")
            check("MC CAD and rx gain", mc.setCad(true).isSuccess && fw.cad && mc.setRxBoost(true).isSuccess && fw.rxGain)
            check("MC interference threshold and AGC", mc.setInterferenceThreshold(14).isSuccess && fw.intThresh == 14 && mc.setAgcResetInterval(30).isSuccess && fw.agc == 28)
            check("MC tx delays", mc.setTxDelays(0.7f, 0.25f).isSuccess && fw.txDelay == 0.7f && fw.directTxDelay == 0.25f)
            check("MC tx delay 3 refused locally", mc.setTxDelays(3f, 0f).isFailure)
            check("MC private key export", mc.exportPrivateKey().getOrNull()?.contentEquals(fw.privateKey) == true)
            val newKey = ByteArray(64) { 7 }
            check("MC private key import", mc.importPrivateKey(newKey).isSuccess && fw.privateKey.contentEquals(newKey))

            // Contacts: paths with 2-byte hashes are read as 2 hops, not 4.
            val rp = mc.contacts.value.values.first { it.name == "Two-byte Rptr" }
            check("MC 2-byte path: 2 hops", rp.hops == 2 && rp.hashSize == 2 && rp.pathHops()?.map { MC.hex(it) } == listOf("2122", "3132"))
            check("MC path editor saves 2-byte hops", mc.setPathHops(rp.prefixHex, listOf(MC.unhex("abcd"))).isSuccess &&
                fw.contacts[0].outPathLen == ((1 shl 6) or 1) && fw.contacts[0].outPath.copyOf(2).contentEquals(MC.unhex("abcd")))
            check("MC mixed hop sizes refused", mc.setPathHops(rp.prefixHex, listOf(MC.unhex("ab"), MC.unhex("abcd"))).isFailure)
            check("MC flags: favorite + base telemetry, path kept", mc.setContactFlags(rp.prefixHex, MC.CONTACT_FAVORITE or MC.CONTACT_TELEM_BASE).isSuccess &&
                fw.contacts[0].flags == 0x03 && fw.contacts[0].outPathLen == ((1 shl 6) or 1))
            val friend = mc.contacts.value.values.first { it.name.startsWith("Ü") }
            check("MC flags on a flood contact keep flood", mc.setContactFlags(friend.prefixHex, MC.CONTACT_TELEM_LOC).isSuccess && fw.contacts[1].outPathLen == 0xFF && fw.contacts[1].name == "Ünïcode friend")

            fw.strayBeforeNextReply = byteArrayOf(0) // a late OK
            check("MC late OK isn't taken as the tuning reply", mc.loadSettings().tuning?.rxDelayBase == 2.5f)
            fw.strayBeforeNextReply = fw.selfInfo()
            check("MC late self info isn't taken as a CLI reply", mc.setCad(false).isSuccess && !fw.cad)

            check("MC power off closes the link", mc.powerOff().isSuccess)
        }
        withTimeout(30_000) {
            val old = FakeCompanion(fwCode = 8, keyExport = false)
            val mc = MeshCoreRadio(MeshCoreLink(old, false))
            check("MC old firmware connects", mc.connect("fake").isSuccess)
            val st = mc.loadSettings()
            check("MC old firmware: no repeat/hash fields, no CLI values", st.device?.clientRepeat == null && st.device?.pathHashMode == null && st.wifi == null && st.advanced == null && st.timezoneOffset == null)
            check("MC old firmware: set radio sends no repeat byte", mc.setRadio(910_525, 62_500, 7, 5, null).isSuccess && old.log.last { it[0].toInt() == 11 }.size == 11)
            check("MC disabled key export explained", mc.exportPrivateKey().exceptionOrNull()?.message?.contains("turned off", true) == true ||
                mc.exportPrivateKey().exceptionOrNull()?.message?.contains("disabled", true) == true)
            check("MC factory reset survives the dropped link", mc.factoryReset().isSuccess)
        }
        println("ALL ${if (fails == 0) "PASSED" else "FAILED ($fails)"}")
        org.junit.Assert.assertEquals(0, fails)
    }
}
