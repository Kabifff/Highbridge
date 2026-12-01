// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.data

import org.json.JSONObject

/**
 * Every kind of notification Highbridge shows. Each one is its own Android notification channel,
 * so its sound, vibration and pop-up can also be set in Android's settings.
 */
enum class NotifyKind(val channelId: String, val label: String, val about: String, val high: Boolean, val defaultOn: Boolean = true) {
    DM("messages", "Direct messages", "Messages sent just to you", true),
    CHANNEL("channel_messages", "Channel messages", "Messages on channels and group chats", false),
    MENTION("mentions", "Mentions of you", "Channel messages that @mention you", true),
    SOS("alerts", "SOS and emergencies", "SOS messages from anyone on the mesh", true),
    GEOFENCE("geofence", "Geofence alerts", "When someone enters or leaves an area you're watching", true),
    WAYPOINT("waypoints", "Shared waypoints", "Pins and waypoints other people share", false),
    AUTOMATION("automations", "Automations", "Notifications from your automations", false),
    ROOM("room_posts", "Room server posts", "New posts in MeshCore room servers you've joined", false),
    NEW_CONTACT("new_contacts", "New contacts", "A radio you haven't heard before announces itself", false, defaultOn = false),
    RADIO("radio_alerts", "Radio alerts", "Your radio's contact list is full, or it dropped a contact to make room", false),
}

/** How notifications behave overall. Per-chat choices live in [Prefs.notifyLevels] and [Prefs.notifyTunes]. */
data class NotifySettings(
    val off: Set<NotifyKind> = emptySet(),
    /** Kinds that start off ([NotifyKind.defaultOn] false) and that you turned on. */
    val optIn: Set<NotifyKind> = emptySet(),
    /** For chats you haven't set: "ALL", "MENTIONS" (channels only) or "NONE". */
    val defaultChannel: String = "ALL",
    val defaultDm: String = "ALL",
    val hideOnLockScreen: Boolean = false,
    val quietOn: Boolean = false,
    /** Minutes after midnight. Quiet hours may cross midnight (22:00 to 07:00). */
    val quietFrom: Int = 22 * 60,
    val quietTo: Int = 7 * 60,
    val quietLetSos: Boolean = true,
) {
    fun on(k: NotifyKind) = if (k.defaultOn) k !in off else k in optIn
    fun with(k: NotifyKind, enabled: Boolean) =
        if (k.defaultOn) copy(off = if (enabled) off - k else off + k) else copy(optIn = if (enabled) optIn + k else optIn - k)

    fun inQuietHours(minuteOfDay: Int): Boolean {
        if (!quietOn || quietFrom == quietTo) return false
        return if (quietFrom < quietTo) minuteOfDay in quietFrom until quietTo
        else minuteOfDay >= quietFrom || minuteOfDay < quietTo
    }

    fun toJson(): String = JSONObject()
        .put("off", off.joinToString(",") { it.name }).put("optIn", optIn.joinToString(",") { it.name })
        .put("defaultChannel", defaultChannel).put("defaultDm", defaultDm)
        .put("hideOnLock", hideOnLockScreen)
        .put("quietOn", quietOn).put("quietFrom", quietFrom).put("quietTo", quietTo).put("quietLetSos", quietLetSos)
        .toString()

    companion object {
        fun fromJson(s: String?): NotifySettings = runCatching {
            if (s.isNullOrBlank()) return NotifySettings()
            val o = JSONObject(s)
            NotifySettings(
                off = o.optString("off").split(',').mapNotNull { n -> NotifyKind.entries.firstOrNull { it.name == n } }.toSet(),
                optIn = o.optString("optIn").split(',').mapNotNull { n -> NotifyKind.entries.firstOrNull { it.name == n } }.toSet(),
                defaultChannel = o.optString("defaultChannel", "ALL").takeIf { it in LEVELS } ?: "ALL",
                defaultDm = o.optString("defaultDm", "ALL").takeIf { it in LEVELS } ?: "ALL",
                hideOnLockScreen = o.optBoolean("hideOnLock", false),
                quietOn = o.optBoolean("quietOn", false),
                quietFrom = o.optInt("quietFrom", 22 * 60).coerceIn(0, 1439),
                quietTo = o.optInt("quietTo", 7 * 60).coerceIn(0, 1439),
                quietLetSos = o.optBoolean("quietLetSos", true),
            )
        }.getOrDefault(NotifySettings())

        val LEVELS = setOf("ALL", "MENTIONS", "NONE")
        /** Per-chat sound: "" follows the message sound, SILENT is no sound, anything else is a ringtone (RTTTL). */
        const val SILENT = "SILENT"

        fun isChannel(conv: String) = conv.contains(":ch:")

        /**
         * Which kind of notification a new message gets, or null for none.
         * SOS always gets through unless SOS notifications are turned off. A muted chat stays quiet otherwise.
         * Mentions can still notify when other channel messages are off.
         */
        fun kindForMessage(s: NotifySettings, isChannel: Boolean, level: String, mentionsMe: Boolean, sos: Boolean, isRoom: Boolean = false): NotifyKind? {
            if (sos) return if (s.on(NotifyKind.SOS)) NotifyKind.SOS else null
            when (level) {
                "NONE" -> return null
                "MENTIONS" -> if (isChannel && !mentionsMe) return null
            }
            if (isRoom) return if (s.on(NotifyKind.ROOM)) NotifyKind.ROOM else null
            if (!isChannel) return if (s.on(NotifyKind.DM)) NotifyKind.DM else null
            if (mentionsMe && s.on(NotifyKind.MENTION)) return NotifyKind.MENTION
            return if (s.on(NotifyKind.CHANNEL)) NotifyKind.CHANNEL else null
        }

        /** True if the notification should arrive without sound or vibration because of quiet hours. */
        fun quietFor(s: NotifySettings, kind: NotifyKind, minuteOfDay: Int) =
            s.inQuietHours(minuteOfDay) && !(kind == NotifyKind.SOS && s.quietLetSos)
    }
}
