// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import org.highbridge.app.pro.field.MapStart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.highbridge.app.data.NotifySettings
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** One chat message, sent or received. */
data class ChatMsg(
    val id: String,
    val conv: String,
    val fromId: String,
    val fromName: String,
    val text: String,
    val timeMs: Long,
    val mine: Boolean,
    /** "sending", "sent", "delivered", "failed" for messages you sent; "" for received ones. */
    val status: String = "",
    val bridged: Boolean = false,
    /** Id of the message this one answers. */
    val replyTo: String? = null,
    /** Emoji reactions: emoji to the names of who sent it. */
    val reactions: Map<String, List<String>> = emptyMap(),
    /** A photo sent or received over LoRa, saved on this computer. */
    val image: String? = null,
    /** Repeaters a received message passed through, and (MeshCore) the bytes per hop its sender used. */
    val hops: Int? = null,
    val pathBytes: Int? = null,
    /** MeshCore channel messages: each copy heard on air, as HeardCopy lines. */
    val repeats: String? = null,
    /** Meshtastic: the repeater that passed a received message on (a node id, or the last byte of one in hex). */
    val relay: String? = null,
    /** Why a sent message wasn't delivered, when the radio said (English; shown translated). */
    val failReason: String? = null,
) {
    fun toJson() = JSONObject().put("id", id).put("conv", conv).put("from", fromId).put("name", fromName).put("text", text)
        .put("t", timeMs).put("mine", mine).put("st", status).put("br", bridged)
        .put("re", replyTo ?: JSONObject.NULL).put("rx", JSONObject(reactions.mapValues { JSONArray(it.value) })).put("img", image ?: JSONObject.NULL)
        .put("hops", hops ?: JSONObject.NULL).put("pb", pathBytes ?: JSONObject.NULL).put("rp", repeats ?: JSONObject.NULL)
        .put("rl", relay ?: JSONObject.NULL).put("fr", failReason ?: JSONObject.NULL)

    companion object {
        fun fromJson(o: JSONObject) = ChatMsg(o.optString("id"), o.optString("conv"), o.optString("from"), o.optString("name"),
            o.optString("text"), o.optLong("t"), o.optBoolean("mine"), o.optString("st"), o.optBoolean("br"),
            replyTo = if (o.isNull("re")) null else o.optString("re").ifBlank { null },
            reactions = o.optJSONObject("rx")?.let { r -> r.keySet().associateWith { k -> r.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList() } } ?: emptyMap(),
            image = if (o.isNull("img")) null else o.optString("img").ifBlank { null },
            hops = if (o.has("hops") && !o.isNull("hops")) o.optInt("hops") else null,
            pathBytes = if (o.has("pb") && !o.isNull("pb")) o.optInt("pb") else null,
            repeats = if (o.has("rp") && !o.isNull("rp")) o.optString("rp").ifBlank { null } else null,
            relay = if (o.has("rl") && !o.isNull("rl")) o.optString("rl").ifBlank { null } else null,
            failReason = if (o.has("fr") && !o.isNull("fr")) o.optString("fr").ifBlank { null } else null)
    }
}

/** A connection the app can reopen with one click. */
data class SavedLink(val kind: String, val protocol: String, val address: String, val label: String, val baud: Int? = null) {
    val key get() = "$kind|$protocol|$address"
    fun toJson() = JSONObject().put("kind", kind).put("protocol", protocol).put("address", address).put("label", label)
        .put("baud", baud ?: JSONObject.NULL)
    companion object {
        fun fromJson(o: JSONObject) = SavedLink(o.optString("kind"), o.optString("protocol"), o.optString("address"), o.optString("label"),
            if (o.has("baud") && !o.isNull("baud")) o.optInt("baud") else null)
    }
}

data class Settings(
    val longName: String = "",
    val shortName: String = "",
    /** "system", "light" or "dark". */
    val theme: String = "system",
    /** Pure black instead of the night greens whenever the dark theme shows (OLED screens). */
    val oled: Boolean = false,
    val accent: String = "COMO",
    val notify: NotifySettings = NotifySettings(),
    /** Per-chat notification level: ALL, MENTIONS or NONE. */
    val notifyLevels: Map<String, String> = emptyMap(),
    /** Battery estimates' learned values and settings, per radio. */
    val battery: Map<String, String> = emptyMap(),
    /** Switch a connected radio to its longest-battery plan when its battery drops to [radioGuardPct]. */
    val radioGuard: Boolean = false,
    val radioGuardPct: Int = 25,
    /** "off", "battery" (when this PC is on battery or battery saver) or "always". */
    val powerSaving: String = "battery",
    /** App update choices, as AppUpdater.Settings.encode(). */
    val updates: String = "",
    val keepInTray: Boolean = true,
    val suggestions: Boolean = true,
    val aprsCall: String = "",
    val aprsSymbol: String = "/[",
    val aprsComment: String = "Highbridge",
    val aprsPath: String = "WIDE1-1,WIDE2-1",
    val aprsIsHost: String = "rotate.aprs2.net:14580",
    val aprsRadiusKm: Int = 50,
    val homeLat: Double? = null,
    val homeLon: Double? = null,
    /** Rounds the position you share to this many meters (0 = exact). */
    val sharePrecisionM: Int = 0,
    val recent: List<SavedLink> = emptyList(),
    val bridgeChannelMt: Int = 0,
    val bridgeChannelMc: Int = 0,
    /** Where the map was left. The whole world until you, your nodes or a drag give it somewhere to be. */
    val mapLat: Double = MapStart.WORLD.lat,
    val mapLon: Double = MapStart.WORLD.lon,
    val mapZoom: Int = MapStart.WORLD.zoom.toInt(),
    /** The West Seventh picture at the top of Chats. */
    val skyline: Boolean = true,
    val lastRead: Map<String, Long> = emptyMap(),
    /** The name each channel chat last had on its radio, so it keeps it while the radio is away or still listing its channels. */
    val channelTitles: Map<String, String> = emptyMap(),
    /** MeshCore flood scope (region), blank for normal flooding. */
    val mcRegion: String = "",
    /** One-click replies in chats. */
    val quickReplies: List<String> = listOf("OK", "On my way", "Copy that", "Thanks!", "Can't talk now"),
    /** Emoji used for reactions, most recent first. */
    val recentEmoji: List<String> = emptyList(),
    /** Automations, in the Android app's JSON format. */
    val automations: String = "[]",
    val geofences: String = "[]",
    // Group identity fingerprints (never keys) reserve local chat slots across sessions.
    val rnsGroupSlots: Map<String, Long> = emptyMap(),
    /** Send node positions to ATAK/WinTAK on this network. */
    val atak: Boolean = false,
    /** Map tile style key (see TileStyles). */
    val mapStyle: String = "osm",
    /** Nodes marked as favorites, keyed "PROTOCOL:id". */
    val favorites: Set<String> = emptySet(),
    /** Mesh ⇄ APRS gateway for registered licensed users. */
    val aprsGateway: Boolean = false,
    /** Gateway registrations, lines of "PROTOCOL:nodeId=CALL". */
    val aprsGatewayRegs: String = "",
    /** Re-send the station ID (call sign) every 10 minutes while transmitting in Meshtastic licensed mode. */
    val autoStationId: Boolean = true,
    /** PIN lock: "salt|hash|iterations" (PBKDF2), or null when off. */
    val pinRecord: String? = null,
    /** A second PIN that erases Highbridge's data on this computer when typed. */
    val duressRecord: String? = null,
    /** Wrong PIN tries and when the lockout ends, kept across restarts. */
    val pinFailures: Int = 0,
    val pinLockedUntil: Long = 0L,
    /** "" follows Windows; otherwise "en", "es" or "nb". */
    val language: String = "",
    /** How chats behave (shared with the Android app). */
    val chat: org.highbridge.app.ui.ChatOptions = org.highbridge.app.ui.ChatOptions(),
    /** Unsent text per conversation. */
    val drafts: Map<String, String> = emptyMap(),
    /** Repeater and room server passwords you asked Highbridge to remember, by contact. */
    val repeaterPasswords: Map<String, String> = emptyMap(),
    /** The Mesh check-up tools' own notes: earlier checks, saved plans, the mesh analyzer and watched repeaters. */
    val checkup: Map<String, String> = emptyMap(),
    /** Fetch previews (title, picture) for web links in messages. Off unless turned on: the site sees this computer's address. */
    val linkPreviews: Boolean = false,
    /** Blocked senders, "PROTOCOL:id" (MeshCore channel senders as "MESHCORE:name:<name>"). */
    val blocked: Set<String> = emptySet(),
    /** The bridge's channel pairs (BridgeRules.encode); blank = start from the two channels above. */
    val bridgeRules: String = "",
    /** Pass on private messages that start with @Name. */
    val bridgeRelay: Boolean = false,
    /** Crash and problem reports: "ask" (the default), "auto" or "off". */
    val reportPolicy: String = "ask",
    /** Chats pinned to the top of the chat list, in pin order. */
    val pinned: List<String> = emptyList(),
    /** Chats left with their messages kept, each with the time of its newest message then; a newer one brings it back (ChatRemoval). */
    val leftChats: Map<String, Long> = emptyMap(),
    /** Your own names for nodes, "PROTOCOL:id" to nickname. Only on this computer. */
    val nicknames: Map<String, String> = emptyMap(),
    /** One line per node in the node list. */
    val compactNodes: Boolean = false,
    /** Your node groups, in ContactGroups' format (shared with the Android app). */
    val contactGroups: String = "",
    /** Extra bytes in a node ping (see PingSizes). */
    val pingSize: Int = 0,
    /** How strongly map tiles show, 0.2 to 1 (1 = fully). */
    val mapOpacity: Float = 1f,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("longName", longName).put("shortName", shortName).put("theme", theme).put("oled", oled).put("skyline", skyline).put("accent", accent)
        .put("notify", notify.toJson()).put("notifyLevels", JSONObject(notifyLevels)).put("battery", JSONObject(battery)).put("radioGuard", radioGuard).put("radioGuardPct", radioGuardPct).put("powerSaving", powerSaving).put("updates", updates).put("keepInTray", keepInTray)
        .put("suggestions", suggestions).put("aprsCall", aprsCall).put("aprsSymbol", aprsSymbol).put("aprsComment", aprsComment)
        .put("aprsPath", aprsPath).put("aprsIsHost", aprsIsHost).put("aprsRadiusKm", aprsRadiusKm)
        .put("homeLat", homeLat ?: JSONObject.NULL).put("homeLon", homeLon ?: JSONObject.NULL).put("sharePrecisionM", sharePrecisionM)
        .put("recent", JSONArray(recent.map { it.toJson() })).put("bridgeChannelMt", bridgeChannelMt).put("bridgeChannelMc", bridgeChannelMc)
        .put("mapLat", mapLat).put("mapLon", mapLon).put("mapZoom", mapZoom).put("lastRead", JSONObject(lastRead)).put("channelTitles", JSONObject(channelTitles))
        .put("mcRegion", mcRegion).put("quickReplies", JSONArray(quickReplies)).put("recentEmoji", JSONArray(recentEmoji)).put("automations", automations).put("geofences", geofences).put("rnsGroupSlots", JSONObject(rnsGroupSlots)).put("atak", atak)
        .put("mapStyle", mapStyle).put("favorites", JSONArray(favorites.toList()))
        .put("aprsGateway", aprsGateway).put("aprsGatewayRegs", aprsGatewayRegs).put("autoStationId", autoStationId)
        .put("pinRecord", pinRecord ?: JSONObject.NULL).put("duressRecord", duressRecord ?: JSONObject.NULL).put("language", language)
        .put("pinFailures", pinFailures).put("pinLockedUntil", pinLockedUntil)
        .put("chat", chat.toJson()).put("drafts", JSONObject(drafts)).put("repeaterPasswords", JSONObject(repeaterPasswords)).put("checkup", JSONObject(checkup))
        .put("linkPreviews", linkPreviews).put("blocked", JSONArray(blocked.toList()))
        .put("bridgeRules", bridgeRules).put("bridgeRelay", bridgeRelay).put("reportPolicy", reportPolicy)
        .put("pinned", JSONArray(pinned)).put("leftChats", JSONObject(leftChats)).put("nicknames", JSONObject(nicknames))
        .put("compactNodes", compactNodes).put("contactGroups", contactGroups).put("pingSize", pingSize).put("mapOpacity", mapOpacity.toDouble())

    companion object {
        private fun JSONObject.strMap(key: String): Map<String, String> =
            optJSONObject(key)?.let { o -> o.keySet().associateWith { o.optString(it) } } ?: emptyMap()
        private fun JSONObject.longMap(key: String): Map<String, Long> =
            optJSONObject(key)?.let { o -> o.keySet().associateWith { o.optLong(it) } } ?: emptyMap()
        private fun JSONObject.optDoubleOrNull(key: String): Double? = if (isNull(key) || !has(key)) null else optDouble(key).takeIf { !it.isNaN() }

        fun fromJson(o: JSONObject): Settings {
            val d = Settings()
            // Before 0.27.2 a map nobody had moved was saved as Saint Paul's default view: treat that as not moved yet.
            val left = MapStart.View(o.optDouble("mapLat", d.mapLat), o.optDouble("mapLon", d.mapLon), o.optInt("mapZoom", d.mapZoom).toDouble(), 2)
            val at = if (left.lat == 44.9537 && left.lon == -93.09 && left.zoom == 11.0) MapStart.WORLD else left
            return Settings(
                longName = o.optString("longName", d.longName), shortName = o.optString("shortName", d.shortName),
                theme = o.optString("theme", d.theme), oled = o.optBoolean("oled", d.oled), skyline = o.optBoolean("skyline", d.skyline), accent = o.optString("accent", d.accent),
                notify = NotifySettings.fromJson(o.optString("notify", "")), notifyLevels = o.strMap("notifyLevels"), battery = o.strMap("battery"), radioGuard = o.optBoolean("radioGuard", false), radioGuardPct = o.optInt("radioGuardPct", 25),
                powerSaving = o.optString("powerSaving", "battery"), updates = o.optString("updates", ""),
                keepInTray = o.optBoolean("keepInTray", d.keepInTray), suggestions = o.optBoolean("suggestions", d.suggestions),
                aprsCall = o.optString("aprsCall", d.aprsCall), aprsSymbol = o.optString("aprsSymbol", d.aprsSymbol),
                aprsComment = o.optString("aprsComment", d.aprsComment), aprsPath = o.optString("aprsPath", d.aprsPath),
                aprsIsHost = o.optString("aprsIsHost", d.aprsIsHost), aprsRadiusKm = o.optInt("aprsRadiusKm", d.aprsRadiusKm),
                homeLat = o.optDoubleOrNull("homeLat"), homeLon = o.optDoubleOrNull("homeLon"),
                sharePrecisionM = o.optInt("sharePrecisionM", d.sharePrecisionM),
                recent = o.optJSONArray("recent")?.let { a -> (0 until a.length()).map { SavedLink.fromJson(a.getJSONObject(it)) } } ?: emptyList(),
                bridgeChannelMt = o.optInt("bridgeChannelMt", 0), bridgeChannelMc = o.optInt("bridgeChannelMc", 0),
                mapLat = at.lat, mapLon = at.lon, mapZoom = at.zoom.toInt(),
                lastRead = o.longMap("lastRead"), channelTitles = o.strMap("channelTitles"),
                mcRegion = o.optString("mcRegion", ""),
                quickReplies = o.optJSONArray("quickReplies")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() } } ?: d.quickReplies,
                recentEmoji = o.optJSONArray("recentEmoji")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() } } ?: d.recentEmoji,
                automations = o.optString("automations", "[]"), geofences = o.optString("geofences", "[]"), rnsGroupSlots = o.longMap("rnsGroupSlots"), atak = o.optBoolean("atak", false), mapStyle = o.optString("mapStyle", "osm"),
                favorites = o.optJSONArray("favorites")?.let { a -> (0 until a.length()).map { a.optString(it) }.toSet() } ?: emptySet(),
                aprsGateway = o.optBoolean("aprsGateway", false), aprsGatewayRegs = o.optString("aprsGatewayRegs", ""),
                autoStationId = o.optBoolean("autoStationId", true),
                pinRecord = if (o.isNull("pinRecord")) null else o.optString("pinRecord").ifBlank { null },
                duressRecord = if (o.isNull("duressRecord")) null else o.optString("duressRecord").ifBlank { null },
                pinFailures = o.optInt("pinFailures", 0), pinLockedUntil = o.optLong("pinLockedUntil", 0L),
                language = o.optString("language", ""),
                chat = org.highbridge.app.ui.ChatOptions.fromJson(o.optString("chat", "")), drafts = o.strMap("drafts"), repeaterPasswords = o.strMap("repeaterPasswords"), checkup = o.strMap("checkup"),
                linkPreviews = o.optBoolean("linkPreviews", false),
                blocked = o.optJSONArray("blocked")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() }.toSet() } ?: emptySet(),
                bridgeRules = o.optString("bridgeRules", ""), bridgeRelay = o.optBoolean("bridgeRelay", false),
                reportPolicy = o.optString("reportPolicy", "ask"),
                pinned = o.optJSONArray("pinned")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() }.distinct() } ?: emptyList(),
                leftChats = o.longMap("leftChats"),
                nicknames = o.strMap("nicknames"),
                compactNodes = o.optBoolean("compactNodes", false), contactGroups = o.optString("contactGroups", ""),
                pingSize = o.optInt("pingSize", 0).coerceIn(0, 200),
                mapOpacity = o.optDouble("mapOpacity", 1.0).toFloat().takeIf { !it.isNaN() }?.coerceIn(0.2f, 1f) ?: 1f,
            )
        }
    }
}

/** Saves settings and messages as JSON in %APPDATA%\Highbridge (the portable edition: its Data folder; elsewhere ~/.highbridge). */
class Store(private val scope: CoroutineScope, val dir: File = Install.dataDir()) {
    init { dir.mkdirs() }
    val cacheDir: File = Install.cacheDir(dir).apply { mkdirs() }

    private val settingsFile = File(dir, "settings.json")
    private val messagesFile = File(dir, "messages.json")

    val settings = MutableStateFlow(load(settingsFile) { Settings.fromJson(JSONObject(it)) } ?: Settings())
    val messages = MutableStateFlow(load(messagesFile) { text ->
        val a = JSONArray(text)
        val good = (0 until a.length()).mapNotNull { i -> runCatching { ChatMsg.fromJson(a.getJSONObject(i)) }.getOrNull() }
        if (good.size < a.length()) setAside(messagesFile) // one bad message costs only itself, and its text is kept
        good.groupBy { it.conv }
    } ?: emptyMap())

    private val settingsDue = AtomicBoolean(false)
    private val messagesDue = AtomicBoolean(false)

    /** Null when there's no file, or when it can't be read. A file that can't be read is kept, not written over. */
    private fun <T> load(f: File, parse: (String) -> T): T? {
        if (!f.exists()) return null
        return runCatching { parse(f.readText()) }.onFailure {
            System.err.println("Couldn't read ${f.name}: ${it.message}")
            setAside(f)
        }.getOrNull()
    }

    private fun setAside(f: File) {
        runCatching { Files.copy(f.toPath(), File(f.parentFile, "${f.name}.damaged").toPath(), StandardCopyOption.REPLACE_EXISTING) }
    }

    /** One write at a time: debounced writes and flush must never overwrite each other's files. */
    private val writeLock = ReentrantLock()

    /** [text] is made once it's this write's turn, so a slower, older write can't put old contents back. */
    private fun writeAtomically(f: File, text: () -> String) {
        writeLock.withLock {
            try {
                val tmp = Files.createTempFile(f.parentFile.toPath(), f.name + ".", ".tmp")
                try {
                    Files.writeString(tmp, text(), Charsets.UTF_8)
                    try {
                        Files.move(tmp, f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                    } catch (_: AtomicMoveNotSupportedException) {
                        Files.move(tmp, f.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    } catch (_: FileAlreadyExistsException) {
                        Files.move(tmp, f.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    }
                } finally {
                    runCatching { Files.deleteIfExists(tmp) }
                }
            } catch (e: Exception) {
                System.err.println("Couldn't write ${f.name}: ${e.message}")
            }
        }
    }

    fun updateSettings(change: (Settings) -> Settings) {
        settings.update(change)
        saveSoon(settingsDue, 400, ::writeSettings)
    }

    /** One save covers every change made while it waits, so a steady stream of changes can't keep putting it off. */
    private fun saveSoon(due: AtomicBoolean, waitMs: Long, write: () -> Unit) {
        if (!due.compareAndSet(false, true)) return
        scope.launch(Dispatchers.IO) {
            delay(waitMs)
            due.set(false) // before writing: a change from here on needs a save of its own
            write()
        }
    }

    private fun writeSettings() = writeAtomically(settingsFile) { settings.value.toJson().toString(2) }
    private fun writeMessages() = writeAtomically(messagesFile) { JSONArray(messages.value.values.flatten().map { it.toJson() }).toString() }

    fun updateMessages(change: (Map<String, List<ChatMsg>>) -> Map<String, List<ChatMsg>>) {
        messages.update { m -> change(m).mapValues { (_, list) -> if (list.size > MAX_PER_CHAT) list.takeLast(MAX_PER_CHAT) else list } }
        saveSoon(messagesDue, 800, ::writeMessages)
    }

    /** Settings and messages as one JSON document, for an encrypted backup. */
    fun backupJson(): String = JSONObject().put("app", "Highbridge-desktop").put("settings", settings.value.toJson())
        .put("messages", JSONArray(messages.value.values.flatten().map { it.toJson() })).toString()

    /** Replaces settings and messages with a backup made by [backupJson]. */
    fun restore(json: String) {
        val o = JSONObject(json)
        require(o.has("settings") && o.has("messages")) { "That isn't a Highbridge for Windows backup" }
        val s = Settings.fromJson(o.getJSONObject("settings"))
        val a = o.getJSONArray("messages")
        val m = (0 until a.length()).map { ChatMsg.fromJson(a.getJSONObject(it)) }.groupBy { it.conv }
        updateSettings { s }
        updateMessages { m }
    }

    /** The duress PIN: erases settings, messages, photos and map tiles on this computer. */
    fun wipe() {
        settings.value = Settings()
        messages.value = emptyMap()
        writeLock.withLock {
            runCatching { dir.listFiles()?.forEach { it.deleteRecursively() } }
            runCatching { cacheDir.listFiles()?.forEach { it.deleteRecursively() } }
        }
        flush()
    }

    /** Writes anything still waiting, for when the app is closing. */
    fun flush() {
        writeSettings()
        writeMessages()
    }

    companion object { const val MAX_PER_CHAT = 2000 }
}
