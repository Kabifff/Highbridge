// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app

import org.highbridge.app.ui.theme.printGrain
import org.highbridge.app.ui.hapticTaps
import org.highbridge.app.ui.tr

import org.highbridge.app.ui.toast
import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SettingsInputAntenna
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationBar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.launch
import org.highbridge.app.ui.Gap
import org.highbridge.app.ui.Skyline
import org.highbridge.app.ui.screens.*
import org.highbridge.app.ui.theme.StPaulMeshPalette
import org.highbridge.app.ui.theme.StPaulMeshTheme

val LocalNav = staticCompositionLocalOf<NavHostController> { error("No nav") }

class MainActivity : ComponentActivity() {
    private val pendingRoute = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIntent(intent)
        val app = application as HighbridgeApp
        setContent {
            val dark by app.prefs.darkMode.collectAsState()
            val accent by app.prefs.accent.collectAsState()
            val oled by app.prefs.oledBlack.collectAsState()
            val darkNow = when (dark) { "DARK" -> true; "LIGHT" -> false; else -> isSystemInDarkTheme() }
            // Status and navigation bars follow the theme, black ones included.
            LaunchedEffect(darkNow, oled) { applySystemBars(darkNow, oled) }
            StPaulMeshTheme(darkTheme = darkNow, oled = oled,
                accent = runCatching { org.highbridge.app.ui.theme.Accent.valueOf(accent) }.getOrDefault(org.highbridge.app.ui.theme.Accent.COMO)) {
                var unlocked by remember { mutableStateOf(app.prefs.pinRecord.value == null) }
                if (!unlocked) LockScreen(onUnlocked = { unlocked = true })
                else HighbridgeRoot(pendingRoute.value) { pendingRoute.value = null }
            }
        }
    }

    /** Light or dark status-bar icons to match the theme; the bars themselves stay see-through (edge to edge). */
    private fun applySystemBars(dark: Boolean, oled: Boolean) {
        val style = if (dark) androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
            else androidx.activity.SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
        // The window behind the app matches it, so nothing lighter shows during rotations or under a navigation scrim.
        window.decorView.setBackgroundColor(when { dark && oled -> android.graphics.Color.BLACK; dark -> 0xFF111912.toInt(); else -> 0xFFFDF6EC.toInt() })
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handleIntent(intent) }

    /** Phone buttons with a job from Settings › Phone buttons go to Highbridge first; the rest work as usual. */
    private val buttonHost = object : org.highbridge.app.ui.PhoneButtons.Host {
        override fun back() = onBackPressedDispatcher.onBackPressed()
        override fun open(route: String) { pendingRoute.value = route }
        override fun say(message: String) = toast(message)
        override fun send(sos: Boolean) {
            val app = application as HighbridgeApp
            if (app.radios.radios.value.isEmpty()) { toast(tr("Connect a radio first.")); return }
            kotlinx.coroutines.MainScope().launch {
                val sent = app.radios.broadcastStatus(sos)
                toast(if (sent.isEmpty()) tr("Nothing sent") else (if (sos) tr("SOS sent on") else tr("Check-in sent on")) + " " + sent.joinToString(), long = true)
            }
        }
    }

    // Android changes the volume (or plays music) only if these return false, so a button with a job doesn't also do its usual one.
    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent): Boolean =
        org.highbridge.app.ui.PhoneButtons.onKey(this, (application as HighbridgeApp).prefs, event, buttonHost) || super.onKeyDown(keyCode, event)
    override fun onKeyUp(keyCode: Int, event: android.view.KeyEvent): Boolean =
        org.highbridge.app.ui.PhoneButtons.onKey(this, (application as HighbridgeApp).prefs, event, buttonHost) || super.onKeyUp(keyCode, event)

    /** A new phone or per-app language: redraw the text in place instead of restarting (which would ask for the PIN again). */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        org.highbridge.app.ui.I18n.refreshSystem(newConfig.locales.get(0))
    }

    private fun usbDevice(i: Intent) = androidx.core.content.IntentCompat.getParcelableExtra(i, android.hardware.usb.UsbManager.EXTRA_DEVICE, android.hardware.usb.UsbDevice::class.java)
    private fun handleIntent(i: Intent?) {
        i ?: return
        i.getStringExtra("conversation")?.let { pendingRoute.value = "chat/${Uri.encode(it)}" }
        if (i.action == Intent.ACTION_VIEW && i.data?.scheme == "highbridge") pendingRoute.value = "channels?import=${Uri.encode(i.dataString)}"
        // An NFC tag holding a channel or contact link: the same offer as scanning its QR code.
        if (i.action == android.nfc.NfcAdapter.ACTION_NDEF_DISCOVERED) i.dataString?.takeIf { org.highbridge.app.nfc.NfcShare.isShareLink(it) }
            ?.let { pendingRoute.value = "channels?import=${Uri.encode(it)}" }
        if (i.action == "android.hardware.usb.action.USB_DEVICE_ATTACHED") pendingRoute.value = if (usbDevice(i)?.let(org.highbridge.app.sdr.AndroidUsbLink::kind) != null) "sdr" else "connect"
        i.getStringExtra("route")?.let { pendingRoute.value = it }
    }

    override fun onResume() {
        super.onResume()
        val app = application as HighbridgeApp
        app.radios.foreground = true
        // Location can be revoked, or reset by Android for unused apps, while Highbridge is away: stop the GPS cleanly
        // instead of failing, and pick it up again if the person allowed it again.
        if (!org.highbridge.app.ui.Perms.hasAnyLocation(this)) app.location.stop()
        else if (app.prefs.useLocation.value == true) app.location.start()
    }
    override fun onPause() { super.onPause(); (application as HighbridgeApp).radios.foreground = false }
}

private data class Tab(val route: String, val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)
private val tabs = listOf(
    Tab("chats", "Chats", Icons.AutoMirrored.Filled.Chat), Tab("map", "Map", Icons.Filled.Map), Tab("nodes", "Nodes", Icons.Filled.Hub),
    Tab("bridge", "Bridge", Icons.Filled.Link), Tab("radio", "Radio", Icons.Filled.Tune),
)
/** Screens with an entry in the menu, so the menu can show where you are. */
private val menuRoutes = listOf("tools", "sdr", "settings", "channels", "aprs", "usb", "updates", "connect", "bugreport", "privacy", "about", "help") + tabs.map { it.route }.reversed()

@Composable
fun HighbridgeRoot(pendingRoute: String?, consumed: () -> Unit) {
    val app = HighbridgeApp.instance
    val ctx = LocalContext.current
    val nav = rememberNavController()
    val tv = org.highbridge.app.ui.screens.isTelevision(ctx)
    val home = if (tv) "tv" else "chats"
    val onboarded by app.prefs.onboarded.collectAsState()
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    // No permissions are asked for at launch. Each feature asks when it's used (see ui/Policy.kt › Perms):
    // Bluetooth on the Connect screen, location when you turn it on or start wardriving or a track,
    // the microphone and camera when you record or scan, notifications once your first radio connects.
    val useLoc by app.prefs.useLocation.collectAsState()
    LaunchedEffect(useLoc) { if (useLoc == true) app.location.start() else app.location.stop() }
    LaunchedEffect(Unit) { app.radios.toasts.collect { ctx.toast(it, long = true) } }
    val radiosNow by app.radios.radios.collectAsState()
    val notifAsked by app.prefs.notifAsked.collectAsState()
    val notifPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { app.prefs.setNotifAsked(true) }
    LaunchedEffect(radiosNow.isNotEmpty(), notifAsked) {
        if (radiosNow.isNotEmpty() && !notifAsked && Build.VERSION.SDK_INT >= 33 &&
            !org.highbridge.app.ui.Perms.has(ctx, Manifest.permission.POST_NOTIFICATIONS)) notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    LaunchedEffect(onboarded) { if (onboarded) runCatching { app.radios.reconnectRemembered() } }

    // Where you are, for the menu: this screen if it has a menu entry, otherwise the screen it was opened from
    // (Morse code lights up Field tools), otherwise the nearest menu screen still open underneath.
    val current by nav.currentBackStackEntryAsState()
    // For crash reports: which screen was open (its pattern, like "chat/{conv}", never what it showed).
    LaunchedEffect(current?.destination?.route) {
        current?.destination?.route?.let { AndroidReports.screen = it; org.highbridge.app.ui.ActivityLog.add("screen", it) }
    }
    val reportPolicy by AndroidReports.policy.collectAsState()
    if (onboarded) org.highbridge.app.ui.CrashReportPrompt(asking = reportPolicy == org.highbridge.app.ui.CrashReports.Policy.ASK)
    val here = run {
        fun menu(r: String?) = r?.substringBefore('?')?.takeIf { it in menuRoutes }
        menu(current?.destination?.route) ?: menu(nav.previousBackStackEntry?.destination?.route)
            ?: menuRoutes.firstOrNull { r -> runCatching { nav.getBackStackEntry(r) }.isSuccess }
    }

    CompositionLocalProvider(LocalNav provides nav) {
        ModalNavigationDrawer(drawerState = drawer, gesturesEnabled = onboarded, modifier = Modifier.hapticTaps(), drawerContent = {
            ModalDrawerSheet(drawerContainerColor = MaterialTheme.colorScheme.background) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Box(Modifier.fillMaxWidth()) {
                        if (app.prefs.skyline.collectAsState().value) Skyline(Modifier.statusBarsPadding().fillMaxWidth().height(40.dp))
                        androidx.compose.material3.IconButton(onClick = { scope.launch { drawer.close() } }, Modifier.align(androidx.compose.ui.Alignment.TopEnd).statusBarsPadding()) {
                            Icon(Icons.Filled.Close, tr("Close menu"))
                        }
                    }
                    Text("Highbridge", Modifier.padding(20.dp, 12.dp, 20.dp, 0.dp), style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
                    Text("West 7th · Saint Paul", Modifier.padding(horizontal = 20.dp), color = StPaulMeshPalette.SchmidtBrick, style = MaterialTheme.typography.labelMedium)
                    Gap(12)
                    fun go(r: String) {
                        scope.launch { drawer.close() }
                        if (nav.currentDestination?.route == r) return
                        if (here == r) { nav.popBackStack(r, inclusive = false); return }   // back up to it from one of its own pages
                        if (tabs.any { it.route == r }) nav.navigate(r) { popUpTo(home); launchSingleTop = true } else nav.navigate(r) { launchSingleTop = true }
                    }
                    @Composable fun item(r: String, label: String, icon: androidx.compose.ui.graphics.vector.ImageVector) =
                        NavigationDrawerItem(label = { Text(label) }, icon = { Icon(icon, null) }, selected = here == r, onClick = { go(r) },
                            modifier = Modifier.padding(horizontal = 12.dp))
                    tabs.forEach { t -> item(t.route, tr(t.label), t.icon) }
                    // The rest in three short groups, so the menu reads at a glance.
                    @Composable fun head(text: String) = org.highbridge.app.ui.SectionLabel(text, Modifier.padding(start = 8.dp, top = 10.dp))
                    head(tr("Radios"))
                    item("connect", tr("Connect a radio"), Icons.Filled.Bluetooth)
                    item("channels", tr("Channels & QR codes"), Icons.Filled.Key)
                    item("usb", tr("USB terminal & flashing"), Icons.Filled.Usb)
                    item("updates", tr("Firmware updates"), Icons.Filled.SettingsInputAntenna)
                    head(tr("Tools"))
                    item("tools", tr("Field tools"), Icons.Filled.Build)
                    item("aprs", "APRS", Icons.Filled.CellTower)
                    item("sdr", tr("Software radio"), Icons.Filled.GraphicEq)
                    head("Highbridge")
                    item("settings", tr("Settings"), Icons.Filled.Settings)
                    item("privacy", tr("Privacy and data"), Icons.Filled.Security)
                    item("bugreport", tr("Report a bug"), Icons.Filled.BugReport)
                    item("about", tr("About us"), Icons.Filled.Info)
                    item("help", tr("How to help"), Icons.Filled.Favorite)
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    fun open(url: String) { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                    val pad = Modifier.padding(horizontal = 12.dp)
                    Column(Modifier.padding(horizontal = 24.dp)) {
                        org.highbridge.app.ui.CollapsibleSection(tr("Websites and manuals"), "stpaulmesh.com, Meshtastic, MeshCore", key = "drawer:links") {}
                    }
                    if (org.highbridge.app.ui.OpenSections.isOpen("drawer:links")) {
                    NavigationDrawerItem(label = { Text("stpaulmesh.com") }, selected = false, onClick = { open("https://stpaulmesh.com") }, modifier = pad)
                    NavigationDrawerItem(label = { Text(tr("Meshtastic docs")) }, selected = false, onClick = { open("https://meshtastic.org/docs/") }, modifier = pad)
                    NavigationDrawerItem(label = { Text("MeshCore") }, selected = false, onClick = { open("https://meshcore.io") }, modifier = pad)
                    if (org.highbridge.app.rns.ReticulumSupport.AVAILABLE) NavigationDrawerItem(label = { Text(tr("Reticulum manual")) }, selected = false, onClick = { open("https://reticulum.network/manual/") }, modifier = pad)
                    }
                    Gap(12)
                }
            }
        }) {
            val back by nav.currentBackStackEntryAsState()
            val route = back?.destination?.route
            androidx.compose.runtime.CompositionLocalProvider(org.highbridge.app.ui.LocalOpenDrawer provides
                (if (onboarded && route != "welcome") ({ scope.launch { drawer.open() } }) else null)) {
            Scaffold(modifier = Modifier.printGrain(), containerColor = MaterialTheme.colorScheme.background, bottomBar = {
                if (!tv && onboarded && tabs.any { it.route == route }) NavigationBar(
                    containerColor = MaterialTheme.colorScheme.background, tonalElevation = 0.dp,
                    modifier = Modifier.border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(14.dp))
                ) {
                    val colors = MaterialTheme.colorScheme
                    val night = org.highbridge.app.ui.isDarkUi
                    val trim = if (night) colors.primary else colors.secondary
                    tabs.forEach { t ->
                        val active = route == t.route
                        val ink = if (active) colors.onSecondary else colors.onBackground
                        Column(Modifier.weight(1f).padding(horizontal = 3.dp).drawBehind {
                            val step = size.width / 12
                            repeat(11) { i ->
                                val x = step * (i + 1)
                                val h = when {
                                    active && i == 5 -> 7.dp
                                    i % 5 == 0 -> 5.dp
                                    else -> 2.dp
                                }
                                drawLine(if (active && i == 5) colors.secondary else trim, Offset(x, size.height),
                                    Offset(x, size.height - h.toPx()), 1.dp.toPx())
                            }
                        }.padding(bottom = 9.dp).clip(RoundedCornerShape(10.dp))
                            .background(if (active) colors.secondary else Color.Transparent)
                            .selectable(active, role = Role.Tab, onClick = {
                                nav.navigate(t.route) { popUpTo("chats"); launchSingleTop = true }
                            }).padding(vertical = 5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(t.icon, null, tint = ink)
                            Text(tr(t.label), color = ink, style = MaterialTheme.typography.titleMedium,
                                fontSize = MaterialTheme.typography.labelLarge.fontSize, maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        }
                    }
                }
            }) { pad ->
                Box(Modifier.padding(pad).fillMaxSize()) {
                    val start = remember { if (onboarded) home else "welcome" }
                    NavHost(nav, startDestination = start) {
                        composable("tv") { org.highbridge.app.ui.screens.TvHome { nav.navigate(it) { launchSingleTop = true } } }
                        composable("welcome") { WelcomeScreen() }
                        composable("chats") { ChatsScreen(openDrawer = { scope.launch { drawer.open() } }) }
                        composable("chat/{c}") { ChatScreen(Uri.decode(it.arguments?.getString("c") ?: "")) }
                        composable("map") { MapScreen() }
                        composable("nodes") { NodesScreen() }
                        composable("node/{k}") { NodeDetailScreen(Uri.decode(it.arguments?.getString("k") ?: "")) }
                        composable("bridge") { BridgeScreen() }
                        composable("radio") { RadioScreen() }
                        composable("connect") { ConnectScreen() }
                        composable("channels?import={i}") { ChannelsScreen(it.arguments?.getString("i")?.let(Uri::decode)) }
                        composable("channels") { ChannelsScreen(null) }
                        composable("tools") { ToolsScreen() }
                        composable("topology") { TopologyScreen() }
                        composable("compass/{k}") { CompassScreen(Uri.decode(it.arguments?.getString("k") ?: "")) }
                        composable("geofences") { GeofenceScreen() }
                        composable("weather") { WeatherScreen() }
                        composable("morse") { MorseScreen() }
                        composable("atak") { AtakScreen() }
                        composable("tracks") { TracksScreen() }
                        composable("rangetest") { RangeTestScreen() }
                        composable("airtime") { AirtimeScreen() }
                        composable("simulation") { org.highbridge.app.ui.screens.SimulationScreen() }
                        composable("monitor") { org.highbridge.app.ui.screens.PacketMonitorTool() }
                        composable("diagnostics") { org.highbridge.app.ui.screens.NodeDiagnostics() }
                        composable("rflab") { org.highbridge.app.ui.screens.RfLab() }
                        composable("hamref") { org.highbridge.app.ui.screens.HamReferenceTools() }
                        composable("netcontrol") {
                            org.highbridge.app.ui.screens.FieldPage("Net control") {
                                org.highbridge.app.pro.field.NetDesk(java.io.File(HighbridgeApp.instance.filesDir, "net-roster.json")) { net ->
                                    org.highbridge.app.ui.screens.ExportButton("Export reminder", "highbridge-net.ics", "text/calendar", true) { net.calendar() }
                                }
                            }
                        }
                        composable("qsolog") { org.highbridge.app.ui.screens.QsoLogTool() }
                        composable("packetlog") { org.highbridge.app.ui.screens.PacketLogScreen() }
                        composable("sdr?tab={t}") { org.highbridge.app.ui.screens.SdrScreen(it.arguments?.getString("t")) }
                        composable("sdr") { org.highbridge.app.ui.screens.SdrScreen(null) }
                        composable("phoneradios") { org.highbridge.app.ui.screens.PhoneRadiosScreen() }
                        composable("checkin") { CheckInScreen() }
                        composable("micron") { MicronScreen() }
                        composable("repeater/{id}") { RepeaterAdminScreen(Uri.decode(it.arguments?.getString("id") ?: "")) }
                        composable("usb") { UsbScreen() }
                        composable("updates") { UpdatesScreen() }
                        composable("settings") { SettingsScreen() }
                        composable("buttons") { org.highbridge.app.ui.screens.PhoneButtonsScreen() }
                        composable("licenses") { LicensesScreen() }
                        composable("mtsettings") { org.highbridge.app.ui.screens.MeshtasticSettingsScreen() }
                        composable("mcsettings") { org.highbridge.app.ui.screens.MeshCoreSettingsScreen() }
                        composable("mtremote/{n}") { b -> org.highbridge.app.ui.screens.MeshtasticSettingsScreen(Uri.decode(b.arguments?.getString("n") ?: "")) }
                        composable("notifications") { org.highbridge.app.ui.screens.NotificationsScreen() }
                        composable("wardrive") { org.highbridge.app.ui.screens.WardriveScreen() }
                        composable("search") { org.highbridge.app.ui.screens.SearchScreen() }
                        composable("discover") { org.highbridge.app.ui.screens.DiscoverScreen() }
                        composable("predict") { org.highbridge.app.ui.screens.CoveragePredictScreen() }
                        composable("ar") { org.highbridge.app.ui.screens.ArScreen() }
                        composable("aprs") { org.highbridge.app.ui.screens.AprsScreen() }
                        composable("about") { org.highbridge.app.ui.screens.AboutUsScreen() }
                        composable("ringtones") { org.highbridge.app.ui.screens.RingtonesScreen() }
                        composable("rangefinder") { org.highbridge.app.ui.screens.RangefinderScreen() }
                        composable("los") { org.highbridge.app.ui.screens.LineOfSightScreen("") }
                        composable("los/{k}") { b -> org.highbridge.app.ui.screens.LineOfSightScreen(Uri.decode(b.arguments?.getString("k") ?: "")) }
                        composable("automations") { org.highbridge.app.ui.screens.AutomationsScreen() }
                        composable("help") { org.highbridge.app.ui.screens.HowToHelpScreen() }
                        composable("privacy") { org.highbridge.app.ui.PrivacyScreen() }
                        composable("bugreport") { org.highbridge.app.ui.screens.BugReportScreen() }
                        org.highbridge.app.ui.CheckTool.entries.forEach { t -> composable(t.route) { org.highbridge.app.ui.screens.MeshCheckScreen(t) } }
                        org.highbridge.app.ui.KitTool.entries.forEach { t -> composable(t.route) { org.highbridge.app.ui.screens.KitToolScreen(t) } }
                        composable("siteplan?at={at}") { b -> org.highbridge.app.ui.screens.SitePlanScreen(b.arguments?.getString("at")?.let(Uri::decode)) }
                        composable("siteplan") { org.highbridge.app.ui.screens.SitePlanScreen(null) }
                        composable("horizon") { org.highbridge.app.ui.screens.HorizonScreen() }
                        composable("meshhealth") { org.highbridge.app.ui.screens.MeshHealthScreen() }
                        composable("callsign") { org.highbridge.app.ui.screens.CallsignScreen() }
                        composable("callsign/{c}") { b -> org.highbridge.app.ui.screens.CallsignScreen(Uri.decode(b.arguments?.getString("c") ?: "")) }
                    }
                    // After NavHost, so a notification or link that opens the app never navigates before the graph exists.
                    LaunchedEffect(pendingRoute) {
                        pendingRoute?.let { r -> runCatching { nav.navigate(r) { launchSingleTop = true } }; consumed() }
                    }
                    // Also after NavHost, so it's asked first: with the menu open, back closes the menu instead of
                    // changing the screen hidden behind it.
                    androidx.activity.compose.BackHandler(enabled = drawer.isOpen) { scope.launch { drawer.close() } }
                }
            }
            }
        }
    }
}
