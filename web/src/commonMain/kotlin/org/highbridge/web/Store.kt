// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.web

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** One chat message, sent or received (the same fields the Windows app keeps). */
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
    val replyTo: String? = null,
    val reactions: Map<String, List<String>> = emptyMap(),
    val hops: Int? = null,
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("conv", conv).put("from", fromId).put("name", fromName).put("text", text)
        .put("t", timeMs).put("mine", mine).put("st", status).put("re", replyTo ?: JSONObject.NULL)
        .put("rx", JSONObject(reactions.mapValues { JSONArray(it.value) })).put("hops", hops ?: JSONObject.NULL)

    companion object {
        fun fromJson(o: JSONObject) = ChatMsg(o.optString("id"), o.optString("conv"), o.optString("from"), o.optString("name"),
            o.optString("text"), o.optLong("t"), o.optBoolean("mine"), o.optString("st"),
            replyTo = if (o.isNull("re")) null else o.optString("re").ifBlank { null },
            reactions = o.optJSONObject("rx")?.let { r -> r.keySet().associateWith { k -> r.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList() } } ?: emptyMap(),
            hops = if (o.has("hops") && !o.isNull("hops")) o.optInt("hops") else null)
    }
}

data class Settings(
    /** Your name on the mesh, set on each radio when it connects (blank: leave the radio's own name). */
    val name: String = "",
    /** "system", "light" or "dark". */
    val theme: String = "system",
    /** The newest message time you've seen in each chat. */
    val lastRead: Map<String, Long> = emptyMap(),
    /** Crash and problem reports: "ask", "always" or "never" (asked once, as in the other Highbridge apps). */
    val reports: String = "ask",
    /** Pure black instead of the night greens whenever the dark theme shows (OLED screens). */
    val oled: Boolean = false,
    /** The West Seventh picture at the top of Chats. */
    val skyline: Boolean = true,
    /** The name each channel chat last had on its radio, so it keeps it while the radio is away or still listing its channels. */
    val channelTitles: Map<String, String> = emptyMap(),
    /** Your own names for nodes, keyed "PROTOCOL:id", shown instead of theirs (on this device only). */
    val nicknames: Map<String, String> = emptyMap(),
    /** Favourite nodes, keyed "PROTOCOL:id": a star, and first in the node list. */
    val favorites: Set<String> = emptySet(),
    /** MeshCore repeater and room server passwords you chose to remember, by contact id. */
    val repeaterPasswords: Map<String, String> = emptyMap(),
    /** The Mesh check-up tools' own notes, such as earlier checks. */
    val checkup: Map<String, String> = emptyMap(),
    /** The MeshCore region preset last chosen, for the settings and backups. */
    val mcRegion: String = "",
    /** Switch a connected radio to its longest battery life plan when its battery drops to [radioGuardPct]. */
    val radioGuard: Boolean = false,
    val radioGuardPct: Int = 25,
    /** Chats left with their messages kept, each with the time of its newest message then; a newer one brings it back (ChatRemoval). */
    val leftChats: Map<String, Long> = emptyMap(),
) {
    fun toJson(): JSONObject = JSONObject().put("name", name).put("theme", theme).put("reports", reports).put("oled", oled).put("skyline", skyline)
        .put("lastRead", JSONObject(lastRead)).put("channelTitles", JSONObject(channelTitles))
        .put("nicknames", JSONObject(nicknames)).put("favorites", JSONArray(favorites.sorted()))
        .put("repeaterPasswords", JSONObject(repeaterPasswords)).put("checkup", JSONObject(checkup)).put("mcRegion", mcRegion)
        .put("radioGuard", radioGuard).put("radioGuardPct", radioGuardPct).put("leftChats", JSONObject(leftChats))
    companion object {
        private fun JSONObject.strings(key: String): Map<String, String> = optJSONObject(key)?.let { r -> r.keySet().associateWith { r.optString(it) } } ?: emptyMap()

        fun fromJson(o: JSONObject) = Settings(o.optString("name"), o.optString("theme", "system").ifBlank { "system" },
            o.optJSONObject("lastRead")?.let { r -> r.keySet().associateWith { r.optLong(it) } } ?: emptyMap(),
            o.optString("reports", "ask").ifBlank { "ask" }, o.optBoolean("oled", false), o.optBoolean("skyline", true),
            o.strings("channelTitles"),
            nicknames = o.strings("nicknames"),
            favorites = o.optJSONArray("favorites")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() }.toSet() } ?: emptySet(),
            repeaterPasswords = o.strings("repeaterPasswords"),
            checkup = o.strings("checkup"),
            mcRegion = o.optString("mcRegion"),
            radioGuard = o.optBoolean("radioGuard", false),
            radioGuardPct = o.optInt("radioGuardPct", 25).coerceIn(5, 80),
            leftChats = o.optJSONObject("leftChats")?.let { r -> r.keySet().associateWith { r.optLong(it) } } ?: emptyMap())
    }
}

/** Settings and messages, kept in this browser's local storage (nothing leaves the computer). */
class Store(private val scope: CoroutineScope) {
    private val _settings = MutableStateFlow(load(SETTINGS) { Settings.fromJson(JSONObject(it)) } ?: Settings())
    val settings: StateFlow<Settings> = _settings
    private val _messages = MutableStateFlow(load(MESSAGES) { raw ->
        val o = JSONObject(raw)
        o.keySet().associateWith { k -> o.optJSONArray(k)?.let { a -> (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let(ChatMsg::fromJson) } } ?: emptyList() }
    } ?: emptyMap())
    val messages: StateFlow<Map<String, List<ChatMsg>>> = _messages
    private var saveJob: Job? = null

    init { Browser.onLeave { saveNow() } }

    fun updateSettings(f: (Settings) -> Settings) { _settings.update(f); scheduleSave() }
    fun updateMessages(f: (Map<String, List<ChatMsg>>) -> Map<String, List<ChatMsg>>) {
        _messages.update { m -> f(m).mapValues { (_, list) -> if (list.size > MAX_PER_CHAT) list.takeLast(MAX_PER_CHAT) else list } }
        scheduleSave()
    }

    fun clearMessages() { _messages.value = emptyMap(); _settings.update { it.copy(lastRead = emptyMap()) }; saveNow() }

    private fun scheduleSave() {
        saveJob?.cancel()
        saveJob = scope.launch { delay(800); saveNow() }
    }

    fun saveNow() {
        Browser.Storage.set(SETTINGS, _settings.value.toJson().toString())
        val o = JSONObject()
        _messages.value.forEach { (k, list) -> o.put(k, JSONArray(list.map { it.toJson() })) }
        Browser.Storage.set(MESSAGES, o.toString())
    }

    private fun <T> load(key: String, parse: (String) -> T): T? = Browser.Storage.get(key)?.let { runCatching { parse(it) }.getOrNull() }

    companion object {
        const val SETTINGS = "highbridge.settings.v1"
        const val MESSAGES = "highbridge.messages.v1"
        const val MAX_PER_CHAT = 500
    }
}
