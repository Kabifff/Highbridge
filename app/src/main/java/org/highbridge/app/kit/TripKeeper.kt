// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.kit

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

/**
 * Trips, check-ins and a repeating SOS. Lives as long as the app does, and both apps feed it every
 * text message and a tick twice a minute. The only thing it ever sends by itself is the repeat of an SOS the person
 * started; reminders and overdue alerts only notify.
 */
class TripKeeper(
    private val load: (String) -> String?,
    private val save: (String, String?) -> Unit,
    /** Sends [text] to a chat ("MESHCORE:dm:id"); true when the radio took it. */
    private val send: suspend (conv: String, text: String) -> Boolean,
    /** Chats an SOS also goes to: the main channel of every connected mesh radio. */
    private val sosChats: () -> List<String>,
    /** Whether the radio a chat needs is connected. */
    private val ready: (conv: String) -> Boolean,
    private val position: () -> Pair<Double, Double>?,
    private val battery: () -> Int?,
    private val notify: (title: String, text: String) -> Unit,
    /** What this person's radios are called, to tell an answer to their own SOS on a channel from one to somebody else's. */
    private val myNames: () -> List<String> = { emptyList() },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** Someone on the trip. [key] is "PROTOCOL:id", as nodes are keyed everywhere else. */
    data class Member(val key: String, val name: String) { val conv get() = key.substringBefore(':') + ":dm:" + key.substringAfter(':') }
    data class Plan(val name: String = "", val members: List<Member> = emptyList(), val overdueMin: Int = 60, val reminderMin: Int = 0,
                    val shareLocation: Boolean = true, val shareBattery: Boolean = false)
    data class Entry(val timeMs: Long, val text: String)
    data class Sos(val startedMs: Long, val lastMs: Long, val sends: Int, val answeredBy: String? = null) {
        /** Every 5 minutes for the first half hour, then further apart to spare the battery and the channel. */
        val gapMs get() = 60_000L * when { sends < 6 -> 5; sends < 12 -> 10; sends < 18 -> 20; else -> 30 }
        fun due(now: Long) = answeredBy == null && now - lastMs >= gapMs
    }
    /** An SOS or an "Are you OK?" from someone else, waiting for an answer. */
    data class Ask(val conv: String, val key: String, val name: String, val text: String, val timeMs: Long, val sos: Boolean)
    data class State(
        val plan: Plan = Plan(), val startedMs: Long? = null, val lastCheckInMs: Long = 0, val remindedMs: Long = 0,
        /** When each member was last heard from during the trip, and what they said. */
        val heard: Map<String, Entry> = emptyMap(), val overdue: Set<String> = emptySet(),
        val askedMs: Long? = null, val answers: Map<String, Entry> = emptyMap(),
        val sos: Sos? = null, val asks: List<Ask> = emptyList(), val log: List<Entry> = emptyList(),
    ) { val active get() = startedMs != null }

    companion object {
        const val MAX_MEMBERS = 6
        const val SOS_LIMIT_MS = 24 * 3_600_000L
        private const val KEY = "trip"

        private fun entry(o: JSONObject) = Entry(o.getLong("t"), o.getString("x"))
        private fun json(e: Entry) = JSONObject().put("t", e.timeMs).put("x", e.text)
        private fun json(m: Map<String, Entry>) = JSONObject().apply { m.forEach { (k, v) -> put(k, json(v)) } }
        private fun entries(o: JSONObject?) = o?.keys()?.asSequence()?.associateWith { entry(o.getJSONObject(it)) }.orEmpty()
        private fun <T> list(a: JSONArray?, f: (JSONObject) -> T) = (0 until (a?.length() ?: 0)).map { f(a!!.getJSONObject(it)) }

        fun encode(s: State): String = JSONObject().put("name", s.plan.name).put("over", s.plan.overdueMin).put("rem", s.plan.reminderMin).put("loc", s.plan.shareLocation).put("bat", s.plan.shareBattery)
            .put("members", JSONArray(s.plan.members.map { JSONObject().put("k", it.key).put("n", it.name) })).put("start", s.startedMs ?: 0).put("last", s.lastCheckInMs).put("nag", s.remindedMs)
            .put("heard", json(s.heard)).put("late", JSONArray(s.overdue.toList())).put("asked", s.askedMs ?: 0).put("answers", json(s.answers))
            .apply { s.sos?.let { put("sos", JSONObject().put("s", it.startedMs).put("l", it.lastMs).put("n", it.sends).put("by", it.answeredBy ?: "")) } }
            .put("asks", JSONArray(s.asks.map { JSONObject().put("c", it.conv).put("k", it.key).put("n", it.name).put("x", it.text).put("t", it.timeMs).put("s", it.sos) }))
            .put("log", JSONArray(s.log.map { json(it) })).toString()

        fun decode(text: String?): State = runCatching {
            val o = JSONObject(text!!)
            State(Plan(o.optString("name"), list(o.optJSONArray("members")) { Member(it.getString("k"), it.getString("n")) }.take(MAX_MEMBERS), o.optInt("over", 60).coerceIn(15, 1440), o.optInt("rem"),
                o.optBoolean("loc", true), o.optBoolean("bat")), o.optLong("start").takeIf { it > 0 }, o.optLong("last"), o.optLong("nag"), entries(o.optJSONObject("heard")),
                o.optJSONArray("late")?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }.orEmpty(), o.optLong("asked").takeIf { it > 0 }, entries(o.optJSONObject("answers")),
                o.optJSONObject("sos")?.let { Sos(it.getLong("s"), it.getLong("l"), it.getInt("n"), it.optString("by").ifEmpty { null }) },
                list(o.optJSONArray("asks")) { Ask(it.getString("c"), it.getString("k"), it.getString("n"), it.getString("x"), it.getLong("t"), it.getBoolean("s")) },
                list(o.optJSONArray("log")) { entry(it) })
        }.getOrDefault(State())
    }

    private val _state = MutableStateFlow(decode(load(KEY)))
    val state: StateFlow<State> = _state.asStateFlow()
    private val sending = Mutex()

    @Synchronized private fun change(f: (State) -> State) {
        val before = _state.value; val after = f(before)
        if (after != before) { _state.value = after; save(KEY, encode(after)) }
    }
    private fun State.logged(text: String) = copy(log = (listOf(Entry(clock(), text)) + log).take(300))

    fun setPlan(p: Plan) = change { it.copy(plan = p.copy(members = p.members.distinctBy { m -> m.key }.take(MAX_MEMBERS))) }
    fun start() = change { val now = clock(); it.copy(startedMs = now, lastCheckInMs = now, remindedMs = now, heard = emptyMap(), overdue = emptySet(), askedMs = null, answers = emptyMap()).logged("Trip started: ${it.plan.name.ifBlank { "My trip" }}") }
    fun stop() = change { it.copy(startedMs = null, overdue = emptySet(), askedMs = null, answers = emptyMap()).logged("Trip ended") }
    /** Forgets everything and stops any SOS, for the duress PIN. */
    @Synchronized fun reset() { _state.value = State(); save(KEY, null) }
    fun clearLog() = change { it.copy(log = emptyList()) }
    fun note(text: String) { if (text.isNotBlank()) change { it.logged(text.trim()) } }

    /** Sends a status to everyone on the trip. Returns how many radios' sends were taken, out of how many people. */
    suspend fun checkIn(status: String): Pair<Int, Int> {
        val p = _state.value.plan; val asksHelp = status == SafetyText.NEED_HELP || status == SafetyText.PICK_ME_UP
        val text = SafetyText.checkIn(status, clock(), if (p.shareLocation || asksHelp) position() else null, if (p.shareBattery) battery() else null)
        val ok = p.members.count { sendQuietly(it.conv, text) }
        change { s -> (if (ok > 0) s.copy(lastCheckInMs = clock(), remindedMs = clock(), asks = s.asks.filter { it.sos }) else s).logged("Check-in \"$status\": sent to $ok of ${p.members.size}") }
        return ok to p.members.size
    }

    suspend fun askEveryone(): Pair<Int, Int> {
        val text = SafetyText.checkIn(SafetyText.ARE_YOU_OK, clock(), null, null); val m = _state.value.plan.members; val at = clock()
        change { it.copy(askedMs = at, answers = emptyMap()) }
        val ok = m.count { sendQuietly(it.conv, text) }
        change { it.logged("Asked \"${SafetyText.ARE_YOU_OK}\": sent to $ok of ${m.size}") }
        return ok to m.size
    }

    private suspend fun sendQuietly(conv: String, text: String): Boolean = try { ready(conv) && send(conv, text) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { false }

    /** Starts an SOS, sent now and again until someone answers or [endSos]. Returns how many chats it went to. */
    suspend fun startSos(): Int { change { it.copy(sos = Sos(clock(), 0, 0)).logged("SOS started") }; return sendSos() }

    private suspend fun sendSos(): Int = sending.withLock {
        val s = _state.value.sos ?: return 0
        if (s.answeredBy != null) return 0
        val text = SafetyText.sos(position(), battery())
        val ok = (sosChats() + _state.value.plan.members.map { it.conv }).distinct().count { _state.value.sos != null && sendQuietly(it, text) }
        // Only a send that left the phone counts, so a disconnected radio doesn't use up the repeats: it goes out on reconnecting.
        change { st -> if (ok == 0 || st.sos == null) st else st.copy(sos = st.sos.copy(lastMs = clock(), sends = st.sos.sends + 1)).logged("SOS sent to $ok chats") }
        ok
    }
    fun sosAnswered(by: String) = change { s -> if (s.sos == null || s.sos.answeredBy != null) s else s.copy(sos = s.sos.copy(answeredBy = by)).logged("SOS answered by $by") }
    fun keepSosGoing() = change { s -> s.copy(sos = s.sos?.copy(answeredBy = null)) }

    /** Ends your SOS. With [tellEveryone], everyone who got it hears that you're safe. */
    suspend fun endSos(tellEveryone: Boolean): Int {
        if (_state.value.sos == null) return 0
        change { it.copy(sos = null).logged("SOS ended") }
        // Waits for a repeat that is on its way out, so "I'm safe" is always the last thing people see.
        return sending.withLock { if (!tellEveryone) 0 else { val t = SafetyText.allClear(clock()); (sosChats() + _state.value.plan.members.map { it.conv }).distinct().count { sendQuietly(it, t) } } }
    }

    /** Answers someone's SOS. Their app stops repeating once it sees this. */
    suspend fun answer(a: Ask): Boolean {
        // Straight to the person where the network says who sent it; MeshCore channel messages only carry a name.
        val conv = if (a.conv.contains(":ch:") && a.key.startsWith("MESHTASTIC:!")) Member(a.key, a.name).conv else a.conv
        val ok = sendQuietly(conv, "${SafetyText.ACK}, ${a.name}. I'm getting help.")
        if (ok) change { s -> s.copy(asks = s.asks - a).logged("Answered the SOS from ${a.name}") }
        return ok
    }
    /** Answers "Are you OK?" with a status. */
    suspend fun reply(a: Ask, status: String): Boolean {
        val ok = sendQuietly(a.conv, SafetyText.checkIn(status, clock(), if (_state.value.plan.shareLocation || status == SafetyText.NEED_HELP) position() else null, null))
        if (ok) change { s -> s.copy(asks = s.asks - a, lastCheckInMs = clock(), remindedMs = clock()).logged("Told ${a.name}: $status") }
        return ok
    }
    fun dismiss(a: Ask) = change { it.copy(asks = it.asks - a) }

    /** Every text message from someone else. [key] is the sender ("PROTOCOL:id"); on MeshCore channels it's only a name. */
    fun onMessage(conv: String, key: String, name: String, text: String) {
        val now = clock(); val said = SafetyText.read(text); val direct = conv.contains(":dm:")
        val member = _state.value.plan.members.firstOrNull { it.key == key }
        change { s0 ->
            var s = s0
            // Only a person on the trip, or the words of an answer, stop the repeats: an auto-reply from a bot must not.
            val answers = direct && member != null && said?.kind != SafetyText.Kind.SOS ||
                text.contains(SafetyText.ACK, true) && (direct || myNames().any { it.isNotBlank() && text.contains(it, true) })
            if (s.sos != null && s.sos!!.answeredBy == null && answers)
                s = s.copy(sos = s.sos!!.copy(answeredBy = name)).logged("SOS answered by $name: $text")
            if (member != null && s.active) {
                s = s.copy(heard = s.heard + (key to Entry(now, said?.status ?: text.take(80))), overdue = s.overdue - key)
                if (said?.kind == SafetyText.Kind.CHECK_IN) s = s.logged("$name: ${said.status}")
            }
            if (member != null && s.askedMs != null && key !in s.answers && said?.kind != SafetyText.Kind.ARE_YOU_OK) s = s.copy(answers = s.answers + (key to Entry(now, said?.status ?: text.take(80))))
            when (said?.kind) {
                SafetyText.Kind.SOS -> s = s.copy(asks = (s.asks.filterNot { it.key == key && it.sos } + Ask(conv, key, name, text, now, true)).takeLast(20)).logged("SOS from $name: $text")
                SafetyText.Kind.ALL_CLEAR -> s = s.copy(asks = s.asks.filterNot { it.key == key && it.sos }).logged("$name says all clear")
                SafetyText.Kind.ARE_YOU_OK -> if (direct) s = s.copy(asks = (s.asks.filterNot { it.key == key && !it.sos } + Ask(conv, key, name, text, now, false)).takeLast(20)).logged("$name asks if you're OK")
                else -> {}
            }
            s
        }
        if (said?.kind == SafetyText.Kind.CHECK_IN && (said.status == SafetyText.NEED_HELP || said.status == SafetyText.PICK_ME_UP)) notify("$name: ${said.status}", text)
    }

    /** Reminders, overdue people and SOS repeats. Call it about twice a minute. */
    suspend fun tick() {
        val now = clock(); val s = _state.value; val start = s.startedMs
        if (start != null) {
            if (s.plan.reminderMin > 0 && now - maxOf(s.lastCheckInMs, s.remindedMs) >= s.plan.reminderMin * 60_000L) {
                change { it.copy(remindedMs = now) }; notify("Time to check in", "Let your trip contacts know how you're doing.")
            }
            val late = s.plan.members.filter { it.key !in s.overdue && now - maxOf(start, s.heard[it.key]?.timeMs ?: 0) >= s.plan.overdueMin * 60_000L }
            if (late.isNotEmpty()) {
                change { st -> st.copy(overdue = st.overdue + late.map { it.key }).logged("Overdue: ${late.joinToString { it.name }}") }
                late.forEach { notify("${it.name} is overdue", "Nothing heard for ${s.plan.overdueMin} minutes. That can be a radio out of range as well as trouble.") }
            }
        }
        s.sos?.let { if (now - it.startedMs > SOS_LIMIT_MS) change { st -> st.copy(sos = null).logged("SOS stopped after 24 hours") } else if (it.due(now)) sendSos() }
    }

    /** The log as text, oldest first. */
    fun exportLog(): String = _state.value.log.asReversed().joinToString("\n") { java.time.Instant.ofEpochMilli(it.timeMs).toString().take(19) + "Z  " + it.text }
}
