// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui.screens

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.GnssMeasurementsEvent
import android.location.GnssStatus
import android.location.LocationListener
import android.location.LocationManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.telephony.CellInfo
import android.telephony.CellInfoCdma
import android.telephony.CellInfoGsm
import android.telephony.CellInfoLte
import android.telephony.CellInfoNr
import android.telephony.CellInfoWcdma
import android.telephony.CellIdentityNr
import android.telephony.CellSignalStrengthNr
import android.telephony.TelephonyManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.delay
import org.highbridge.app.LocalNav
import org.highbridge.app.ui.HbCard
import org.highbridge.app.ui.HbHeader
import org.highbridge.app.ui.Perms
import org.highbridge.app.ui.rememberPermissionAsk
import org.highbridge.app.ui.tr

/** What the phone's own radios report. Android gives apps readings, not the raw signal, so this is as deep as it goes. */
internal object PhoneRadio {
    /** The Wi-Fi channel number and band for a frequency in MHz. */
    fun wifiChannel(mhz: Int): Pair<String, Int>? = when (mhz) {
        2484 -> "2.4 GHz" to 14
        in 2412..2472 -> "2.4 GHz" to (mhz - 2407) / 5
        in 5160..5895 -> "5 GHz" to (mhz - 5000) / 5
        5935 -> "6 GHz" to 2
        in 5955..7115 -> "6 GHz" to (mhz - 5950) / 5
        else -> null
    }
    /** How crowded each of the three 2.4 GHz channels that don't overlap is: the sum of the received powers, in dBm. */
    fun crowding(networks: List<Pair<Int, Int>>): Map<Int, Double> = listOf(1, 6, 11).associateWith { ch ->
        val center = 2407 + ch * 5
        val mw = networks.filter { (f, _) -> kotlin.math.abs(f - center) < 20 }.sumOf { (f, dbm) -> Math.pow(10.0, dbm / 10.0) * (1 - kotlin.math.abs(f - center) / 20.0) }
        if (mw <= 0) -100.0 else 10 * Math.log10(mw)
    }
    /** A rough guess from strength. Walls, pockets and bodies change it a lot. */
    fun near(rssi: Int) = when { rssi > -50 -> "Within reach"; rssi > -65 -> "Very close"; rssi > -80 -> "In this area"; else -> "Far or blocked" }

    enum class Gps { FEW, WEAK, FAIR, GOOD, INTERFERENCE }
    /**
     * Judges satellite reception from the four strongest signals. Interference shows as the receiver turning its own gain
     * down ([gainDrop] dB below the best seen) while satellites get weaker at once; walls make them weaker without that.
     */
    fun judge(cn0: List<Float>, gainDrop: Double?): Gps {
        val top = cn0.filter { it > 0 }.sortedDescending().take(4)
        val avg = if (top.isEmpty()) 0f else top.average().toFloat()
        return when { (gainDrop ?: 0.0) >= 8 && avg < 30 -> Gps.INTERFERENCE; top.size < 4 -> Gps.FEW; avg < 25 -> Gps.WEAK; avg < 35 -> Gps.FAIR; else -> Gps.GOOD }
    }
}

private enum class PhoneTab(val label: String) { WIFI("Wi-Fi"), BT("Bluetooth"), CELL("Cell towers"), GPS("GPS satellites") }

@Composable
fun PhoneRadiosScreen() {
    val nav = LocalNav.current
    var tab by rememberSaveable { mutableStateOf(PhoneTab.WIFI) }
    Column(Modifier.fillMaxSize()) {
        HbHeader(tr("This phone's radios"), tr("What your phone hears around you"), onBack = { nav.popBackStack() })
        LazyRow(Modifier.padding(vertical = 6.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(PhoneTab.entries) { t -> FilterChip(t == tab, { tab = t }, { Text(tr(t.label)) }) }
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when (tab) {
                PhoneTab.WIFI -> Located { WifiTab() }
                PhoneTab.BT -> BluetoothTab()
                PhoneTab.CELL -> Located { CellTab() }
                PhoneTab.GPS -> Located { GpsTab() }
            }
            Small(tr("Nothing on this page is saved or sent. Android gives apps these readings but not the raw signal, so listening to other bands needs a USB receiver such as an RTL-SDR."))
        }
    }
}

@Composable private fun Small(t: String) = Text(t, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
@Composable
private fun Strength(title: String, detail: String, dbm: Int?, onClick: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) { Text(title, fontWeight = FontWeight.SemiBold); Small(detail) }
        if (dbm != null) Column(Modifier.width(84.dp), horizontalAlignment = Alignment.End) { Text("$dbm dBm", fontSize = 13.sp); LinearProgressIndicator(progress = { ((dbm + 110) / 80f).coerceIn(0f, 1f) }, Modifier.fillMaxWidth()) }
    }
    HorizontalDivider()
}

/** Android counts nearby networks, towers and satellites as location, so those need precise location allowed and switched on. */
@Composable
private fun Located(content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    var ok by remember { mutableStateOf(Perms.hasPrecise(ctx)) }
    var on by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) { while (true) { ok = Perms.hasPrecise(ctx); on = LocationManagerCompat.isLocationEnabled(ctx.getSystemService(LocationManager::class.java)); delay(1_500) } }
    val why = tr("Android treats nearby networks, cell towers and satellites as a clue to where you are, so it only shows them to apps allowed to use precise location. Highbridge shows them on this page and nothing else.")
    val ask = rememberPermissionAsk("phoneradios", Perms.location(precise = true), why, { Perms.hasPrecise(it) }) { ok = Perms.hasPrecise(ctx) }
    when {
        !ok -> HbCard { Text(why); Button(onClick = ask) { Text(tr("Allow precise location")) } }
        !on -> HbCard { Text(tr("Turn on Location in Android's settings to see this.")); Button(onClick = { runCatching { ctx.startActivity(Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS)) } }) { Text(tr("Open settings")) } }
        else -> content()
    }
}

@SuppressLint("MissingPermission")      // Located checks it
@Composable
private fun WifiTab() {
    val ctx = LocalContext.current
    val wifi = remember { ctx.applicationContext.getSystemService(WifiManager::class.java) }
    var list by remember { mutableStateOf(runCatching { wifi?.scanResults }.getOrNull().orEmpty()) }
    DisposableEffect(Unit) {
        val r = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { runCatching { wifi?.scanResults }.getOrNull()?.let { list = it } } }
        ContextCompat.registerReceiver(ctx, r, IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION), ContextCompat.RECEIVER_EXPORTED)
        onDispose { runCatching { ctx.unregisterReceiver(r) } }
    }
    // Android allows four scans every two minutes.
    @Suppress("DEPRECATION") LaunchedEffect(Unit) { while (true) { runCatching { wifi?.startScan() }; delay(31_000) } }
    if (list.isEmpty()) { HbCard { Text(tr("No Wi-Fi networks heard yet. Check that Wi-Fi is on.")) }; return }
    val crowd = PhoneRadio.crowding(list.map { it.frequency to it.level })
    HbCard {
        Text(tr("How crowded 2.4 GHz is"), fontWeight = FontWeight.SemiBold)
        val best = crowd.minByOrNull { it.value }!!.key
        crowd.forEach { (ch, dbm) -> Strength(tr("Channel %d").format(ch), if (ch == best) tr("Quietest for your own router") else "", dbm.toInt()) }
    }
    HbCard {
        Text(tr("%d networks").format(list.size), fontWeight = FontWeight.SemiBold)
        list.sortedByDescending { it.level }.forEach { n ->
            @Suppress("DEPRECATION") val name = n.SSID.orEmpty()
            val c = PhoneRadio.wifiChannel(n.frequency)
            val lock = when { "WPA3" in n.capabilities || "SAE" in n.capabilities -> "WPA3"; "WPA" in n.capabilities || "RSN" in n.capabilities -> "WPA2"; "WEP" in n.capabilities -> "WEP"; else -> tr("Open") }
            Strength(name.ifBlank { tr("Hidden network") }, listOfNotNull(c?.let { "${it.first} · " + tr("Channel %d").format(it.second) }, listOf(20, 40, 80, 160, 160, 320).getOrNull(n.channelWidth)?.let { "$it MHz" }, lock).joinToString(" · "), n.level)
        }
    }
}

private class Beacon(val address: String, val name: String?, val rssi: Int, val at: Long)

@SuppressLint("MissingPermission")
@Composable
private fun BluetoothTab() {
    val ctx = LocalContext.current
    var ok by remember { mutableStateOf(Perms.hasBluetooth(ctx)) }
    val why = tr("Highbridge needs to look for nearby Bluetooth devices to list them here.")
    val ask = rememberPermissionAsk("bluetooth", Perms.bluetooth(), why, { Perms.hasBluetooth(it) }) { ok = it }
    if (!ok) { HbCard { Text(why); Button(onClick = ask) { Text(tr("Continue")) } }; return }
    val seen = remember { mutableStateMapOf<String, Beacon>() }
    var problem by remember { mutableStateOf<String?>(null) }
    var follow by remember { mutableStateOf<String?>(null) }
    val adapter = remember { ctx.getSystemService(BluetoothManager::class.java)?.adapter }
    DisposableEffect(Unit) {
        val cb = object : ScanCallback() {
            override fun onScanResult(type: Int, r: ScanResult) {
                val old = seen[r.device.address]
                // Strength jumps around, so show a running average.
                val rssi = if (old != null && System.currentTimeMillis() - old.at < 5_000) (old.rssi * 2 + r.rssi) / 3 else r.rssi
                seen[r.device.address] = Beacon(r.device.address, r.scanRecord?.deviceName ?: old?.name ?: runCatching { r.device.name }.getOrNull(), rssi, System.currentTimeMillis())
            }
            override fun onScanFailed(code: Int) { problem = tr("Android couldn't start the search. Wait a minute and try again.") }
        }
        val scanner = adapter?.takeIf { it.isEnabled }?.bluetoothLeScanner
        if (scanner == null) problem = tr("Turn on Bluetooth to see this.")
        else runCatching { scanner.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb) }.onFailure { problem = it.message }
        onDispose { runCatching { scanner?.stopScan(cb) } }
    }
    LaunchedEffect(Unit) { while (true) { delay(5_000); val t = System.currentTimeMillis(); seen.values.filter { t - it.at > 60_000 }.forEach { seen.remove(it.address) } } }
    problem?.let { HbCard { Text(it) } }
    val f = follow
    if (f != null) {
        val b = seen[f]
        HbCard {
            Text(b?.name ?: f, fontWeight = FontWeight.SemiBold)
            Text(if (b == null) tr("Lost it") else "${b.rssi} dBm", fontSize = 40.sp, color = MaterialTheme.colorScheme.primary)
            LinearProgressIndicator(progress = { (((b?.rssi ?: -110) + 105) / 70f).coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
            Text(if (b == null) tr("Go back to where you last had a signal.") else tr(PhoneRadio.near(b.rssi)))
            Small(tr("Walk slowly and turn around: the number rises toward zero as you get closer. Useful for a lost radio, tracker or headset."))
            TextButton(onClick = { follow = null }) { Text(tr("Back to the list")) }
        }
        return
    }
    val list = seen.values.sortedByDescending { it.rssi }
    if (list.isEmpty() && problem == null) HbCard { Text(tr("Looking for Bluetooth devices…")) }
    if (list.isNotEmpty()) HbCard {
        Text(tr("%d devices. Tap one to find it by signal.").format(list.size), fontWeight = FontWeight.SemiBold)
        list.sortedByDescending { it.name != null }.forEach { b -> Strength(b.name ?: tr("Unnamed device"), "${b.address} · " + tr(PhoneRadio.near(b.rssi)), b.rssi) { follow = b.address } }
    }
}

private class Tower(val tech: String, val who: String, val detail: String, val dbm: Int, val connected: Boolean)

private fun known(v: Int) = v.takeIf { it != CellInfo.UNAVAILABLE && it >= 0 }
@Suppress("DEPRECATION")
private fun tower(c: CellInfo): Tower? {
    fun t(tech: String, who: CharSequence?, dbm: Int, vararg d: String?) = Tower(tech, who?.toString().orEmpty(), d.filterNotNull().joinToString(" · "), dbm, c.isRegistered)
    fun band(b: IntArray, prefix: String) = b.takeIf { it.isNotEmpty() }?.joinToString("/", tr("band") + " ") { prefix + it }
    return when {
        c is CellInfoLte -> c.cellIdentity.let { i -> t("LTE (4G)", if (Build.VERSION.SDK_INT >= 28) i.operatorAlphaLong else null, c.cellSignalStrength.dbm, if (Build.VERSION.SDK_INT >= 30) band(i.bands, "") else null, known(i.earfcn)?.let { "EARFCN $it" }, known(i.pci)?.let { "PCI $it" }) }
        Build.VERSION.SDK_INT >= 29 && c is CellInfoNr -> (c.cellIdentity as CellIdentityNr).let { i -> t("5G", i.operatorAlphaLong, (c.cellSignalStrength as CellSignalStrengthNr).dbm, if (Build.VERSION.SDK_INT >= 30) band(i.bands, "n") else null, known(i.nrarfcn)?.let { "ARFCN $it" }, known(i.pci)?.let { "PCI $it" }) }
        c is CellInfoWcdma -> c.cellIdentity.let { i -> t("WCDMA (3G)", if (Build.VERSION.SDK_INT >= 28) i.operatorAlphaLong else null, c.cellSignalStrength.dbm, known(i.uarfcn)?.let { "UARFCN $it" }) }
        c is CellInfoGsm -> c.cellIdentity.let { i -> t("GSM (2G)", if (Build.VERSION.SDK_INT >= 28) i.operatorAlphaLong else null, c.cellSignalStrength.dbm, known(i.arfcn)?.let { "ARFCN $it" }) }
        c is CellInfoCdma -> t("CDMA", null, c.cellSignalStrength.dbm)
        else -> null
    }
}

@SuppressLint("MissingPermission")
@Composable
private fun CellTab() {
    val ctx = LocalContext.current
    val tm = remember { ctx.getSystemService(TelephonyManager::class.java) }
    var list by remember { mutableStateOf<List<Tower>?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            fun got(l: List<CellInfo>?) { list = l.orEmpty().mapNotNull(::tower).filter { it.dbm in -160..-20 } }
            runCatching {
                if (Build.VERSION.SDK_INT >= 29) tm.requestCellInfoUpdate(ctx.mainExecutor, object : TelephonyManager.CellInfoCallback() { override fun onCellInfo(l: MutableList<CellInfo>) = got(l) }) else got(tm.allCellInfo)
            }.onFailure { list = list.orEmpty() }
            delay(4_000)
        }
    }
    val l = list
    HbCard {
        when {
            l == null -> Text(tr("Asking the phone…"))
            l.isEmpty() -> Text(tr("No cell towers reported. Tablets without a SIM and phones in airplane mode have none."))
            else -> l.sortedWith(compareBy({ !it.connected }, { -it.dbm })).forEach { t -> Strength(t.tech + if (t.who.isNotBlank()) " · ${t.who}" else "", (if (t.connected) tr("In use now") + " · " else "") + t.detail, t.dbm) }
        }
        Small(tr("Closer to zero is stronger. Handy for finding the best spot for a hotspot or a cell booster."))
    }
}

private class Sat(val system: String, val id: Int, val cn0: Float, val used: Boolean)

@SuppressLint("MissingPermission")
@Composable
private fun GpsTab() {
    val ctx = LocalContext.current
    var sats by remember { mutableStateOf<List<Sat>>(emptyList()) }
    var agcBest by remember { mutableStateOf<Double?>(null) }; var agc by remember { mutableStateOf<Double?>(null) }
    var none by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        val lm = ctx.getSystemService(LocationManager::class.java); val h = Handler(Looper.getMainLooper())
        val status = object : GnssStatus.Callback() {
            override fun onSatelliteStatusChanged(s: GnssStatus) {
                sats = List(s.satelliteCount) { i -> Sat(when (s.getConstellationType(i)) { GnssStatus.CONSTELLATION_GPS -> "GPS"; GnssStatus.CONSTELLATION_GLONASS -> "GLONASS"; GnssStatus.CONSTELLATION_GALILEO -> "Galileo"
                    GnssStatus.CONSTELLATION_BEIDOU -> "BeiDou"; GnssStatus.CONSTELLATION_QZSS -> "QZSS"; GnssStatus.CONSTELLATION_SBAS -> "SBAS"; else -> tr("Other") }, s.getSvid(i), s.getCn0DbHz(i), s.usedInFix(i)) }
            }
        }
        val raw = object : GnssMeasurementsEvent.Callback() {
            @Suppress("DEPRECATION") override fun onGnssMeasurementsReceived(e: GnssMeasurementsEvent) {
                val v = if (Build.VERSION.SDK_INT >= 34) e.gnssAutomaticGainControls.map { it.levelDb } else e.measurements.filter { it.hasAutomaticGainControlLevelDb() }.map { it.automaticGainControlLevelDb }
                if (v.isNotEmpty()) { val m = v.average(); agc = m; agcBest = maxOf(agcBest ?: m, m) }
            }
        }
        val fix = LocationListener { }
        // Satellites are only reported while something asks for a position; this stops when you leave the page.
        runCatching { lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1_000, 0f, fix, Looper.getMainLooper()) }.onFailure { none = true }
        runCatching { lm.registerGnssStatusCallback(status, h) }; runCatching { lm.registerGnssMeasurementsCallback(raw, h) }
        onDispose { runCatching { lm.removeUpdates(fix) }; runCatching { lm.unregisterGnssStatusCallback(status) }; runCatching { lm.unregisterGnssMeasurementsCallback(raw) } }
    }
    if (none) { HbCard { Text(tr("This device has no GPS receiver.")) }; return }
    val drop = agcBest?.let { b -> agc?.let { b - it } }
    HbCard {
        Text(tr("%d in view, %d used for your position").format(sats.size, sats.count { it.used }), fontWeight = FontWeight.SemiBold)
        if (sats.isNotEmpty()) Text(tr(when (PhoneRadio.judge(sats.map { it.cn0 }, drop)) {
            PhoneRadio.Gps.FEW -> "Too few satellites. Go outside, away from tall walls."
            PhoneRadio.Gps.WEAK -> "Weak signals. Something is in the way, such as a roof, trees or your hand."
            PhoneRadio.Gps.FAIR -> "Fair reception."
            PhoneRadio.Gps.GOOD -> "Good reception."
            PhoneRadio.Gps.INTERFERENCE -> "Possible interference: the GPS receiver turned itself down while every satellite got weaker. A jammer or a noisy device may be close."
        })) else Text(tr("Searching the sky. This can take a minute outdoors."))
        if (agc == null && sats.isNotEmpty()) Small(tr("This phone doesn't report what's needed to spot interference."))
    }
    if (sats.isNotEmpty()) HbCard {
        sats.filter { it.cn0 > 0 }.sortedByDescending { it.cn0 }.forEach { x ->
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${x.system} ${x.id}", Modifier.width(110.dp), fontSize = 13.sp, fontWeight = if (x.used) FontWeight.Bold else FontWeight.Normal)
                LinearProgressIndicator(progress = { (x.cn0 / 50f).coerceIn(0f, 1f) }, Modifier.weight(1f), color = if (x.used) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
                Text("%.0f dB".format(x.cn0), Modifier.width(48.dp), fontSize = 13.sp)
            }
        }
        Small(tr("Bold ones are used for your position."))
    }
}
