// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import org.highbridge.core.protocol.LocationUpdateMode
import org.highbridge.core.protocol.MeshtasticRegion
import org.highbridge.core.protocol.PowerProfile

/** Small settings store with observable values. */
class Prefs(ctx: Context) {
    private val sp: SharedPreferences = ctx.getSharedPreferences("highbridge", Context.MODE_PRIVATE)
    private fun <T> state(v: T) = MutableStateFlow(v)

    val onboarded = state(sp.getBoolean("onboarded", false))
    val displayName = state(sp.getString("displayName", "") ?: "")
    val region = state(MeshtasticRegion.fromCode(sp.getInt("region", 0)) ?: MeshtasticRegion.UNSET)
    val locationMode = state(runCatching { LocationUpdateMode.valueOf(sp.getString("locationMode", "FAST")!!) }.getOrDefault(LocationUpdateMode.FAST))
    val shareLocation = state(sp.getBoolean("shareLocation", false))
    val powerProfile = state(runCatching { PowerProfile.valueOf(sp.getString("power", "BALANCED")!!) }.getOrDefault(PowerProfile.BALANCED))
    val autoLowBattery = state(sp.getBoolean("autoLowBattery", true))
    val mapStyle = state(sp.getString("mapStyle", "STANDARD") ?: "STANDARD")
    val staleMinutes = state(sp.getInt("staleMinutes", 120))
    val atakEnabled = state(sp.getBoolean("atak", false))
    val metric = state(sp.getBoolean("metric", false))
    /** Language on Android 12 and older: "" follows the phone, otherwise "en", "es" or "nb". Android 13+ keeps it as the per-app language. */
    val language = state(sp.getString("language", "") ?: "")
    val rnsAuto = state(sp.getBoolean("rnsAuto", true))
    val rnsTcpHosts = state(sp.getString("rnsTcp", "") ?: "")
    val lastDevices = state(sp.getStringSet("lastDevices", emptySet())!!.toSet())
    val pinRecord = state(sp.getString("pin", null))
    val duressRecord = state(sp.getString("duress", null))
    /** Wrong PIN tries and when the lockout ends, kept across restarts. */
    val pinFailures = state(sp.getInt("pinFails", 0))
    val pinLockedUntil = state(sp.getLong("pinLockUntil", 0L))
    val darkMode = state(sp.getString("dark", "SYSTEM") ?: "SYSTEM")
    /** Pure black instead of the night greens whenever the dark theme shows, for OLED screens. */
    val oledBlack = state(sp.getBoolean("oled", false))
    /** The West Seventh picture at the top of Chats and the menu. */
    val skyline = state(sp.getBoolean("skyline", true))
    /** Wardriving: share coverage with the stpaulmesh.com map; ping actively; skip a circle around home. */
    val wardriveUpload = state(sp.getBoolean("wdUpload", true))
    val wardrivePing = state(sp.getBoolean("wdPing", true))
    val wardriveHome = state(sp.getString("wdHome", "") ?: "")
    val wardriveHideM = state(sp.getInt("wdHideM", 400))
    /** Asked once, at the first Start, whether to share coverage. Until then nothing is uploaded. */
    val wardriveAsked = state(sp.getBoolean("wdAsked", false))
    /** The network (ProtocolType name) of your last wardrive, picked again next time ("" = none yet). */
    val wardriveProto = state(sp.getString("wdProto", "") ?: "")
    /** Wardriving mode (WardriveRules.Mode name; "" = the network's default), seconds between steps, metres to move first. */
    val wdMode = state(sp.getString("wdMode", "") ?: "")
    val wdInterval = state(sp.getInt("wdInterval", 30))
    val wdMinDist = state(sp.getInt("wdMinDist", 25))
    /** Smart pinging: hold pings back in squares (wdGrid metres) that already heard the mesh within wdSmartDays. */
    val wdSmart = state(sp.getBoolean("wdSmart", true))
    val wdSmartDays = state(sp.getInt("wdSmartDays", 14))
    val wdGrid = state(sp.getInt("wdGrid", 300))
    val wdShowHeld = state(sp.getBoolean("wdShowHeld", true))
    /** Pings carry your position on the air (off = an anonymous tag only). */
    val wdWithPos = state(sp.getBoolean("wdWithPos", false))
    /** A repeater riding along in your vehicle (start of its key in hex), and whether to drop signals at −30 dBm or stronger. */
    val wdCarId = state(sp.getString("wdCarId", "") ?: "")
    val wdDropStrong = state(sp.getBoolean("wdDropStrong", true))
    val wdAutoStop = state(sp.getBoolean("wdAutoStop", true))
    /** Record a discovery request nobody answered as a dead spot. */
    val wdDiscDrop = state(sp.getBoolean("wdDiscDrop", false))
    /** Take the #wardriving channel off the radio when a session ends. */
    val wdRemoveCh = state(sp.getBoolean("wdRemoveCh", true))
    /** Sounds: master switch, then ping sent, an answer heard, radio lost. */
    val wdSounds = state(sp.getBoolean("wdSounds", false))
    val wdSoundPing = state(sp.getBoolean("wdSoundPing", true))
    val wdSoundReply = state(sp.getBoolean("wdSoundReply", true))
    val wdSoundLost = state(sp.getBoolean("wdSoundLost", true))
    /** Coverage colours (WardriveRules.Palette name), opacity in percent, squares instead of dots, the position marker. */
    val wdPalette = state(sp.getString("wdPalette", "STANDARD") ?: "STANDARD")
    val wdOpacity = state(sp.getInt("wdOpacity", 70))
    val wdSquares = state(sp.getBoolean("wdSquares", false))
    val wdMarker = state(sp.getString("wdMarker", "ARROW") ?: "ARROW")
    /** Lines from each answer to the repeater that gave it, where the repeater's position is known. */
    val wdLines = state(sp.getBoolean("wdLines", false))
    /** Trace mode's repeater (2, 4 or 8 hex digits). */
    val wdTraceId = state(sp.getString("wdTraceId", "") ?: "")
    /** Your own nicknames for repeaters: id=name lines. */
    val wdNicknames = state(sp.getString("wdNick", "") ?: "")
    /** Also send samples to an address of your choosing, with an optional key and your radio's short id. */
    val wdFwdUrl = state(sp.getString("wdFwdUrl", "") ?: "")
    val wdFwdKey = state(sp.getString("wdFwdKey", "") ?: "")
    val wdFwdContact = state(sp.getBoolean("wdFwdContact", false))
    /** Your radio uses an external antenna (sent along with forwarded samples). */
    val wdExtAntenna = state(sp.getBoolean("wdExtAnt", false))
    /** MeshCore region scope applied on every connect ("" = unscoped). */
    val mcRegion = state(sp.getString("mcRegion", "") ?: "")
    /** Per-conversation notifications: "ALL", "MENTIONS" or "NONE", stored as conv=level lines. */
    val notifyLevels = state(sp.getString("notifyLevels", "") ?: "")

    // APRS (amateur radio). Call sign with optional SSID, e.g. "N0CALL-7".
    val aprsCall = state(sp.getString("aprsCall", "") ?: "")
    val aprsSymbol = state(sp.getString("aprsSymbol", "/[") ?: "/[")
    val aprsComment = state(sp.getString("aprsComment", "Highbridge") ?: "Highbridge")
    val aprsPath = state(sp.getString("aprsPath", "WIDE1-1,WIDE2-1") ?: "WIDE1-1,WIDE2-1")
    val aprsIs = state(sp.getBoolean("aprsIs", true))
    val aprsIsHost = state(sp.getString("aprsIsHost", "rotate.aprs2.net:14580") ?: "rotate.aprs2.net:14580")
    val aprsRadiusKm = state(sp.getInt("aprsRadius", 50))
    /** Beacon your position on APRS when you move (separate from sharing on the mesh). */
    val aprsBeacon = state(sp.getBoolean("aprsBeacon", false))
    val aprsGateway = state(sp.getBoolean("aprsGateway", false))
    val aprsGatewayRegs = state(sp.getString("aprsGwRegs", "") ?: "")
    /** Licensed mode: broadcast your Meshtastic node's call sign at least every 10 minutes while you transmit. */
    val autoStationId = state(sp.getBoolean("autoStationId", true))

    fun setAprsCall(v: String) { aprsCall.value = v; save { putString("aprsCall", v) } }
    fun setAprsSymbol(v: String) { aprsSymbol.value = v; save { putString("aprsSymbol", v) } }
    fun setAprsComment(v: String) { aprsComment.value = v; save { putString("aprsComment", v) } }
    fun setAprsPath(v: String) { aprsPath.value = v; save { putString("aprsPath", v) } }
    fun setAprsIs(v: Boolean) { aprsIs.value = v; save { putBoolean("aprsIs", v) } }
    fun setAprsIsHost(v: String) { aprsIsHost.value = v; save { putString("aprsIsHost", v) } }
    fun setAprsRadiusKm(v: Int) { aprsRadiusKm.value = v; save { putInt("aprsRadius", v) } }
    fun setAprsBeacon(v: Boolean) { aprsBeacon.value = v; save { putBoolean("aprsBeacon", v) } }
    fun setAprsGateway(v: Boolean) { aprsGateway.value = v; save { putBoolean("aprsGateway", v) } }
    fun setAprsGatewayRegs(v: String) { aprsGatewayRegs.value = v; save { putString("aprsGwRegs", v) } }
    /** Fetch previews (title, picture) for web links in messages. Off by default: fetching tells the site your address. */
    val linkPreviews = state(sp.getBoolean("linkPreviews", false))
    fun setLinkPreviews(v: Boolean) { linkPreviews.value = v; save { putBoolean("linkPreviews", v) } }
    /** Blocked senders, "PROTOCOL:id" (MeshCore channel senders as "MESHCORE:name:<name>"). Their messages are dropped. */
    val blocked = state(sp.getStringSet("blocked", emptySet())?.toSet() ?: emptySet())
    fun setBlocked(v: Set<String>) { blocked.value = v; save { putStringSet("blocked", v) } }
    /** Networks still to set up for Saint Paul Mesh once their radio connects. */
    val stPaulPending = state(sp.getStringSet("stPaulPending", emptySet())?.toSet() ?: emptySet())
    fun setStPaulPending(v: Set<String>) { stPaulPending.value = v; save { putStringSet("stPaulPending", v) } }
    /** Vibration on taps: OFF, LIGHT, MEDIUM or STRONG. */
    val haptics = state(sp.getString("haptics", "LIGHT") ?: "LIGHT")
    /** What each phone button does, as "VOLUME_UP:MORSE_KEY,VOLUME_DOWN:BACK". Missing buttons keep their normal job. */
    val phoneButtons = state(sp.getString("phoneButtons", "") ?: "")
    fun setPhoneButtons(v: String) { phoneButtons.value = v; save { putString("phoneButtons", v) } }
    /** Feedback while keying Morse with the phone's buttons. */
    val buttonMorseSound = state(sp.getBoolean("btnMorseSound", true))
    val buttonMorseVibrate = state(sp.getBoolean("btnMorseVibrate", true))
    fun setButtonMorseSound(v: Boolean) { buttonMorseSound.value = v; save { putBoolean("btnMorseSound", v) } }
    fun setButtonMorseVibrate(v: Boolean) { buttonMorseVibrate.value = v; save { putBoolean("btnMorseVibrate", v) } }
    fun setHaptics(v: String) { haptics.value = v; save { putString("haptics", v) } }

    val accent = state(sp.getString("accent", "COMO") ?: "COMO")
    fun setAccent(v: String) { accent.value = v; save { putString("accent", v) } }
    /** Tune played on the phone for new messages (RTTTL text), or blank for the normal notification sound. */
    val messageTune = state(sp.getString("messageTune", "") ?: "")
    fun setMessageTune(v: String) { messageTune.value = v; save { putString("messageTune", v) } }
    /** Automation rules as JSON. */
    val automations = state(sp.getString("automations", "[]") ?: "[]")
    fun setAutomations(v: String) = updateAutomations { v }
    /** Changes the rules in one step, so noting a rule's last run can't undo an edit saved at the same moment. */
    @Synchronized fun updateAutomations(change: (String) -> String) { val v = change(automations.value); automations.value = v; save { putString("automations", v) } }

    fun setAutoStationId(v: Boolean) { autoStationId.value = v; save { putBoolean("autoStationId", v) } }

    private fun save(block: SharedPreferences.Editor.() -> Unit) = sp.edit().apply(block).apply()

    fun setOnboarded(v: Boolean) { onboarded.value = v; save { putBoolean("onboarded", v) } }
    fun setDisplayName(v: String) { displayName.value = v; save { putString("displayName", v) } }
    fun setRegion(v: MeshtasticRegion) { region.value = v; save { putInt("region", v.code) } }
    fun setLocationMode(v: LocationUpdateMode) { locationMode.value = v; save { putString("locationMode", v.name) } }
    fun setShareLocation(v: Boolean) { shareLocation.value = v; save { putBoolean("shareLocation", v) } }
    /** How precisely your position is shared, in meters (0 = exact). Applies to the mesh, APRS, check-ins and SOS text. */
    val sharePrecisionM = state(sp.getInt("sharePrecisionM", 0))
    fun setSharePrecisionM(v: Int) { sharePrecisionM.value = v; save { putInt("sharePrecisionM", v) } }
    /** Word suggestions above the message box, learned from your own chats on this phone. */
    val suggestWords = state(sp.getBoolean("suggestWords", true))
    fun setSuggestWords(v: Boolean) { suggestWords.value = v; save { putBoolean("suggestWords", v) } }
    /** GPS checks only every 5 minutes while the phone stays put, until it moves again. */
    val gpsRestWhenStill = state(sp.getBoolean("gpsRest", true))
    fun setGpsRestWhenStill(v: Boolean) { gpsRestWhenStill.value = v; save { putBoolean("gpsRest", v) } }
    /** Field tools opened lately, newest first (routes, comma-separated). */
    val recentTools = state(sp.getString("recentTools", "") ?: "")
    fun setRecentTools(v: String) { recentTools.value = v; save { putString("recentTools", v) } }
    /** Which chats the chat list shows: "ALL", "UNREAD", "CHANNELS" or "DIRECT". */
    val chatFilter = state(sp.getString("chatFilter", "ALL") ?: "ALL")
    fun setChatFilter(v: String) { chatFilter.value = v; save { putString("chatFilter", v) } }
    /** Switch a connected radio to its longest-battery plan when its battery drops to [radioGuardPct]. */
    val radioGuard = state(sp.getBoolean("radioGuard", false))
    val radioGuardPct = state(sp.getInt("radioGuardPct", 25))
    fun setRadioGuard(on: Boolean, pct: Int) { radioGuard.value = on; radioGuardPct.value = pct; save { putBoolean("radioGuard", on).putInt("radioGuardPct", pct) } }
    /** Use Ultra-Low Power while Android's battery saver is on. */
    val followBatterySaver = state(sp.getBoolean("followSaver", true))
    fun setFollowBatterySaver(v: Boolean) { followBatterySaver.value = v; save { putBoolean("followSaver", v) } }
    /** How chats behave (see [org.highbridge.app.ui.ChatOptions]). */
    val chatOptions = state(org.highbridge.app.ui.ChatOptions.fromJson(sp.getString("chatOptions", null)))
    fun setChatOptions(v: org.highbridge.app.ui.ChatOptions) { chatOptions.value = v; save { putString("chatOptions", v.toJson()) } }

    /** Chats pinned to the top of the chat list, newest pin last. */
    val pinnedChats = state(org.highbridge.app.ui.PinnedChats.decode(sp.getString("pinnedChats", null)))
    fun setPinnedChats(v: List<String>) { pinnedChats.value = v; save { putString("pinnedChats", org.highbridge.app.ui.PinnedChats.encode(v)) } }
    /** Chats you left with their messages kept, each with the time of its newest message then; a newer one brings it back. */
    val leftChats = state(org.highbridge.app.ui.ChatRemoval.decode(sp.getString("leftChats", null)))
    fun setLeftChats(v: Map<String, Long>) { leftChats.value = v; save { putString("leftChats", org.highbridge.app.ui.ChatRemoval.encode(v)) } }
    /** The name each channel chat last had on its radio, so it keeps it while the radio is away or still listing its channels. */
    val channelTitles = state(org.highbridge.core.protocol.ChannelTitles.decode(sp.getString("channelTitles", null)))
    fun learnChannelTitles(live: Map<String, String>) {
        org.highbridge.core.protocol.ChannelTitles.learn(channelTitles.value, live)?.let { v ->
            channelTitles.value = v; save { putString("channelTitles", org.highbridge.core.protocol.ChannelTitles.encode(v)) }
        }
    }

    /** Your own names for nodes ("PROTOCOL:id" to nickname), and each nicknamed node's own name so it can come back. */
    val nicknames = state(org.highbridge.app.ui.Nicknames.decode(sp.getString("nicknames", null)))
    val nodeOwnNames = state(org.highbridge.app.ui.Nicknames.decode(sp.getString("nodeOwnNames", null)))
    fun setNicknames(nicks: Map<String, String>, own: Map<String, String>) {
        nicknames.value = nicks; nodeOwnNames.value = own
        save { putString("nicknames", org.highbridge.app.ui.Nicknames.encode(nicks)); putString("nodeOwnNames", org.highbridge.app.ui.Nicknames.encode(own)) }
    }
    /** One line per node in the node list. */
    val compactNodes = state(sp.getBoolean("compactNodes", false))
    fun setCompactNodes(v: Boolean) { compactNodes.value = v; save { putBoolean("compactNodes", v) } }

    /** Your groups of nodes (name to "PROTOCOL:id" keys), in the order made. */
    val contactGroups = state(org.highbridge.app.ui.ContactGroups.decode(sp.getString("contactGroups", null)))
    fun setContactGroups(v: Map<String, List<String>>) { contactGroups.value = v; save { putString("contactGroups", org.highbridge.app.ui.ContactGroups.encode(v)) } }

    /** Extra bytes on a ping from a node's page. */
    val pingSize = state(sp.getInt("pingSize", 0))
    fun setPingSize(v: Int) { pingSize.value = v; save { putInt("pingSize", v) } }

    /** Unsent text per conversation. */
    fun draft(conv: String): String = sp.getString("draft:$conv", "") ?: ""
    fun setDraft(conv: String, text: String) = save { if (text.isBlank()) remove("draft:$conv") else putString("draft:$conv", text) }
    /** Repeater and room server passwords you asked Highbridge to remember, by contact. */
    fun repeaterPassword(id: String): String? = sp.getString("rpw:$id", null)
    fun setRepeaterPassword(id: String, pw: String?) = save { if (pw == null) remove("rpw:$id") else putString("rpw:$id", pw) }

    /** The Mesh check-up tools' own notes: earlier checks, saved plans, the mesh analyzer and watched repeaters. */
    fun checkup(key: String): String? = sp.getString("ck:$key", null)
    fun setCheckup(key: String, v: String?) = save { if (v == null) remove("ck:$key") else putString("ck:$key", v) }

    /** App update choices (GitHub builds). */
    val updateSettings = state(org.highbridge.app.update.AppUpdater.Settings.decode(sp.getString("updates", null)))
    fun setUpdateSettings(v: org.highbridge.app.update.AppUpdater.Settings) { updateSettings.value = v; save { putString("updates", v.encode()) } }

    /** Battery estimates' learned values and settings, per radio. */
    fun batteryGet(key: String): String? = sp.getString("bat:$key", null)
    fun batterySet(key: String, v: String) = save { putString("bat:$key", v) }

    /** Emoji used for reactions, most recent first. */
    val recentEmoji = state(sp.getString("recentEmoji", "")!!.split(' ').filter { it.isNotEmpty() })
    fun useEmoji(e: String) { val l = org.highbridge.app.ui.pushRecentEmoji(recentEmoji.value, e); recentEmoji.value = l; save { putString("recentEmoji", l.joinToString(" ")) } }
    fun setPowerProfile(v: PowerProfile) { powerProfile.value = v; save { putString("power", v.name) } }
    fun setAutoLowBattery(v: Boolean) { autoLowBattery.value = v; save { putBoolean("autoLowBattery", v) } }
    fun setMapStyle(v: String) { mapStyle.value = v; save { putString("mapStyle", v) } }
    /** How strongly map tiles show, 0.2 to 1: lower makes markers and lines stand out. */
    val mapOpacity = state(sp.getFloat("mapOpacity", 1f).coerceIn(0.2f, 1f))
    fun setMapOpacity(v: Float) { val c = v.coerceIn(0.2f, 1f); mapOpacity.value = c; save { putFloat("mapOpacity", c) } }
    fun setStaleMinutes(v: Int) { staleMinutes.value = v; save { putInt("staleMinutes", v) } }
    fun setAtak(v: Boolean) { atakEnabled.value = v; save { putBoolean("atak", v) } }
    fun setMetric(v: Boolean) { metric.value = v; save { putBoolean("metric", v) } }
    fun setLanguage(v: String) { language.value = v; save { putString("language", v) } }
    fun setRnsAuto(v: Boolean) { rnsAuto.value = v; save { putBoolean("rnsAuto", v) } }
    fun setRnsTcpHosts(v: String) { rnsTcpHosts.value = v; save { putString("rnsTcp", v) } }
    fun setDarkMode(v: String) { darkMode.value = v; save { putString("dark", v) } }
    fun setSkyline(v: Boolean) { skyline.value = v; save { putBoolean("skyline", v) } }
    fun setOledBlack(v: Boolean) { oledBlack.value = v; save { putBoolean("oled", v) } }
    fun setWardriveUpload(v: Boolean) { wardriveUpload.value = v; save { putBoolean("wdUpload", v) } }
    fun setWardrivePing(v: Boolean) { wardrivePing.value = v; save { putBoolean("wdPing", v) } }
    fun setWardriveHome(v: String) { wardriveHome.value = v; save { putString("wdHome", v) } }
    fun setWardriveHideM(v: Int) { wardriveHideM.value = v; save { putInt("wdHideM", v) } }
    fun setWardriveAsked(v: Boolean) { wardriveAsked.value = v; save { putBoolean("wdAsked", v) } }
    fun setWardriveProto(v: String) { wardriveProto.value = v; save { putString("wdProto", v) } }
    fun setWdMode(v: String) { wdMode.value = v; save { putString("wdMode", v) } }
    fun setWdInterval(v: Int) { wdInterval.value = v; save { putInt("wdInterval", v) } }
    fun setWdMinDist(v: Int) { wdMinDist.value = v; save { putInt("wdMinDist", v) } }
    fun setWdSmart(v: Boolean) { wdSmart.value = v; save { putBoolean("wdSmart", v) } }
    fun setWdSmartDays(v: Int) { wdSmartDays.value = v; save { putInt("wdSmartDays", v) } }
    fun setWdGrid(v: Int) { wdGrid.value = v; save { putInt("wdGrid", v) } }
    fun setWdShowHeld(v: Boolean) { wdShowHeld.value = v; save { putBoolean("wdShowHeld", v) } }
    fun setWdWithPos(v: Boolean) { wdWithPos.value = v; save { putBoolean("wdWithPos", v) } }
    fun setWdCarId(v: String) { wdCarId.value = v; save { putString("wdCarId", v) } }
    fun setWdDropStrong(v: Boolean) { wdDropStrong.value = v; save { putBoolean("wdDropStrong", v) } }
    fun setWdAutoStop(v: Boolean) { wdAutoStop.value = v; save { putBoolean("wdAutoStop", v) } }
    fun setWdDiscDrop(v: Boolean) { wdDiscDrop.value = v; save { putBoolean("wdDiscDrop", v) } }
    fun setWdRemoveCh(v: Boolean) { wdRemoveCh.value = v; save { putBoolean("wdRemoveCh", v) } }
    fun setWdSounds(v: Boolean) { wdSounds.value = v; save { putBoolean("wdSounds", v) } }
    fun setWdSoundPing(v: Boolean) { wdSoundPing.value = v; save { putBoolean("wdSoundPing", v) } }
    fun setWdSoundReply(v: Boolean) { wdSoundReply.value = v; save { putBoolean("wdSoundReply", v) } }
    fun setWdSoundLost(v: Boolean) { wdSoundLost.value = v; save { putBoolean("wdSoundLost", v) } }
    fun setWdPalette(v: String) { wdPalette.value = v; save { putString("wdPalette", v) } }
    fun setWdOpacity(v: Int) { wdOpacity.value = v; save { putInt("wdOpacity", v) } }
    fun setWdSquares(v: Boolean) { wdSquares.value = v; save { putBoolean("wdSquares", v) } }
    fun setWdMarker(v: String) { wdMarker.value = v; save { putString("wdMarker", v) } }
    fun setWdLines(v: Boolean) { wdLines.value = v; save { putBoolean("wdLines", v) } }
    fun setWdTraceId(v: String) { wdTraceId.value = v; save { putString("wdTraceId", v) } }
    fun setWdNicknames(v: String) { wdNicknames.value = v; save { putString("wdNick", v) } }
    fun setWdFwdUrl(v: String) { wdFwdUrl.value = v; save { putString("wdFwdUrl", v) } }
    fun setWdFwdKey(v: String) { wdFwdKey.value = v; save { putString("wdFwdKey", v) } }
    fun setWdFwdContact(v: Boolean) { wdFwdContact.value = v; save { putBoolean("wdFwdContact", v) } }
    fun setWdExtAntenna(v: Boolean) { wdExtAntenna.value = v; save { putBoolean("wdExtAnt", v) } }
    fun setMcRegion(v: String) { mcRegion.value = v; save { putString("mcRegion", v) } }
    /** This chat's own level, or null if it follows the default for its kind of chat. */
    fun notifyLevelSet(conv: String): String? = notifyLevels.value.lineSequence().firstOrNull { it.startsWith("$conv=") }?.substringAfter('=')
    fun notifyLevel(conv: String): String = notifyLevelSet(conv)
        ?: notifySettings.value.let { if (NotifySettings.isChannel(conv)) it.defaultChannel else it.defaultDm }
    /** "ALL", "MENTIONS" or "NONE"; "DEFAULT" goes back to following the default. */
    fun setNotifyLevel(conv: String, level: String) {
        val v = (notifyLevels.value.lineSequence().filter { it.isNotBlank() && !it.startsWith("$conv=") } + if (level == "DEFAULT") emptySequence() else sequenceOf("$conv=$level")).joinToString("\n")
        notifyLevels.value = v; save { putString("notifyLevels", v) }
    }

    /** How notifications behave overall (see [NotifySettings]). */
    val notifySettings = state(NotifySettings.fromJson(sp.getString("notifySettings", null)))
    fun setNotifySettings(v: NotifySettings) { notifySettings.value = v; save { putString("notifySettings", v.toJson()) } }

    /** Per-chat sounds, as conv=tune lines: a ringtone (RTTTL) or SILENT. Chats not listed use the message sound. */
    val notifyTunes = state(sp.getString("notifyTunes", "") ?: "")
    fun restoreNotifyLines(levels: String, tunes: String) {
        notifyLevels.value = levels; notifyTunes.value = tunes
        save { putString("notifyLevels", levels); putString("notifyTunes", tunes) }
    }
    fun notifyTune(conv: String): String? = notifyTunes.value.lineSequence().firstOrNull { it.startsWith("$conv=") }?.substringAfter('=')
    fun setNotifyTune(conv: String, tune: String) {
        val v = (notifyTunes.value.lineSequence().filter { it.isNotBlank() && !it.startsWith("$conv=") } + if (tune.isBlank()) emptySequence() else sequenceOf("$conv=$tune")).joinToString("\n")
        notifyTunes.value = v; save { putString("notifyTunes", v) }
    }
    /** "BLE|MESHTASTIC|AA:BB:..." or "USB|AUTO|vid:pid", used to reconnect after a reboot. */
    fun rememberDevice(entry: String) {
        val kind = entry.substringBefore('|') + "|" + entry.split('|').getOrNull(1)
        val set = lastDevices.value.filterNot { it.startsWith(kind) }.toSet() + entry
        lastDevices.value = set; save { putStringSet("lastDevices", set) }
    }
    fun forgetDevices() { lastDevices.value = emptySet(); save { remove("lastDevices") } }
    fun setPin(record: String?) { pinRecord.value = record; save { if (record == null) remove("pin") else putString("pin", record) }; setPinTries(0, 0) }
    fun setPinTries(failures: Int, lockedUntil: Long) { pinFailures.value = failures; pinLockedUntil.value = lockedUntil; save { putInt("pinFails", failures).putLong("pinLockUntil", lockedUntil) } }
    fun setDuress(record: String?) { duressRecord.value = record; save { if (record == null) remove("duress") else putString("duress", record) } }
    // ---------------------------------------------------------------- consent and privacy choices (0.22.3)

    /**
     * Whether Highbridge may use this phone's location at all (grid square, maps, sharing, tracks). Null until decided:
     * installs from before 0.22.3 that already had location permission keep using it (see [migrateLocationChoice]).
     * Granting the permission alone never starts the GPS.
     */
    val useLocation = state(if (sp.contains("useLocation")) sp.getBoolean("useLocation", false) else null)
    fun setUseLocation(v: Boolean) { useLocation.value = v; save { putBoolean("useLocation", v) } }
    /** Called once at start: an earlier install that had granted location keeps the behaviour it had. */
    fun migrateLocationChoice(hadPermission: Boolean) {
        if (useLocation.value == null) setUseLocation(onboarded.value && hadPermission)
    }

    /** The Terms of Use and Community Guidelines version accepted on this phone (0 = never). See [org.highbridge.app.ui.Terms]. */
    val termsAccepted = state(sp.getInt("termsAccepted", 0))
    fun setTermsAccepted(v: Int) { termsAccepted.value = v; save { putInt("termsAccepted", v) } }

    /**
     * The coverage-sharing disclosure version the person agreed to (0 = none). Consent to an older version, or to a
     * different recipient, doesn't count: the wardriving screen asks again.
     */
    val wardriveConsentVersion = state(sp.getInt("wdConsentV", if (sp.getBoolean("wdAsked", false)) 1 else 0))
    fun setWardriveConsentVersion(v: Int) { wardriveConsentVersion.value = v; save { putInt("wdConsentV", v) } }
    /** The custom coverage endpoint the person confirmed (blank = none). Samples only go to a confirmed address. */
    val wdFwdConfirmed = state(sp.getString("wdFwdOk", sp.getString("wdFwdUrl", "")) ?: "")
    fun setWdFwdConfirmed(v: String) { wdFwdConfirmed.value = v; save { putString("wdFwdOk", v) } }

    /** Permissions already asked for once and refused, so Highbridge explains instead of asking again. */
    val permsRefused = state(sp.getStringSet("permsRefused", emptySet())?.toSet() ?: emptySet())
    fun setPermRefused(name: String, refused: Boolean) {
        val next = if (refused) permsRefused.value + name else permsRefused.value - name
        permsRefused.value = next; save { putStringSet("permsRefused", next) }
    }
    /** Whether the notification permission was offered once after the first radio connected. */
    val notifAsked = state(sp.getBoolean("notifAsked", false))
    fun setNotifAsked(v: Boolean) { notifAsked.value = v; save { putBoolean("notifAsked", v) } }
    /** The SOS safety note was shown and acknowledged once. */
    val sosNoteSeen = state(sp.getBoolean("sosNoteSeen", false))
    fun setSosNoteSeen(v: Boolean) { sosNoteSeen.value = v; save { putBoolean("sosNoteSeen", v) } }

    fun wipe() { sp.edit().clear().commit() }
}
