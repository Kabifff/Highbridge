// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.pro

import org.highbridge.core.protocol.MeshRadio
import org.highbridge.protocol.meshcore.MeshCoreRadio
import org.highbridge.protocol.meshtastic.MeshtasticRadio
import org.meshtastic.proto.Config
import org.meshtastic.proto.ModuleConfig

/** One-tap power plans for the radios themselves, and a guard that switches a radio to the longest-life plan when its battery runs low. */
object PowerSaving {
    enum class Plan(val title: String, val summary: String) {
        LONGEST("Longest battery life", "Screen off quickly, no heartbeat light, position and telemetry once an hour, node info every 3 hours, neighbor info off."),
        BALANCED("Balanced", "Screen off after 30 seconds, position every 15 minutes (only when moving), telemetry every 30 minutes."),
        STANDARD("Standard", "Meshtastic's defaults: screen on for a minute, heartbeat light on, telemetry every 30 minutes."),
    }

    /** Extra savings with side effects, each opt-in. */
    data class Options(
        /** Meshtastic light sleep. Bluetooth stops answering while it sleeps, so only for radios not used with a phone or computer. */
        val deepSleep: Boolean = false,
        val gpsOff: Boolean = false,
        /** Lower transmit power to this (dBm); null leaves it. Shorter range. */
        val txPowerDbm: Int? = null,
        /** Meshtastic Client Mute / MeshCore repeat off: stop relaying other people's packets. */
        val stopRelaying: Boolean = false,
    )

    /** A plan worked out for one radio: what changes, in words, and how to apply it. */
    class Prepared(val changes: List<String>, val apply: suspend () -> Result<Unit>)

    fun prepare(radio: MeshRadio, plan: Plan, o: Options = Options()): Prepared = when (radio) {
        is MeshtasticRadio -> meshtastic(radio, plan, o)
        is MeshCoreRadio -> meshCore(radio, plan, o)
        else -> Prepared(emptyList()) { Result.failure(UnsupportedOperationException("This radio has no power settings")) }
    }

    private fun meshtastic(mt: MeshtasticRadio, plan: Plan, o: Options): Prepared {
        val s = mt.settings.value
        val changes = mutableListOf<String>()
        val configs = mutableListOf<Config>(); val modules = mutableListOf<ModuleConfig>()
        fun note(what: String, from: Any?, to: Any?) { if (from != to) changes += "$what: ${show(from)} → ${show(to)}" }

        s.display?.let { d ->
            val secs = when (plan) { Plan.LONGEST -> 10; Plan.BALANCED -> 30; Plan.STANDARD -> 60 }
            if (d.screen_on_secs != secs) { note("Screen stays on (seconds)", d.screen_on_secs, secs); configs += Config(display = d.copy(screen_on_secs = secs)) }
        }
        s.device?.let { d ->
            val led = plan == Plan.LONGEST
            val info = if (plan == Plan.STANDARD) 10_800 else maxOf(d.node_info_broadcast_secs, 10_800)
            val role = if (o.stopRelaying && d.role == Config.DeviceConfig.Role.CLIENT) Config.DeviceConfig.Role.CLIENT_MUTE else d.role
            if (d.led_heartbeat_disabled != led || d.node_info_broadcast_secs != info || d.role != role) {
                note("Heartbeat light", if (d.led_heartbeat_disabled) "off" else "on", if (led) "off" else "on")
                note("Node info every (seconds)", d.node_info_broadcast_secs, info)
                note("Role", d.role.name, role.name)
                configs += Config(device = d.copy(led_heartbeat_disabled = led, node_info_broadcast_secs = info, role = role))
            }
        }
        s.position?.let { p ->
            val every = when (plan) { Plan.LONGEST -> maxOf(p.position_broadcast_secs, 3600); Plan.BALANCED -> 900; Plan.STANDARD -> 900 }
            val gpsEvery = when (plan) { Plan.LONGEST -> maxOf(p.gps_update_interval, 1800); Plan.BALANCED -> 300; Plan.STANDARD -> 120 }
            val mode = if (o.gpsOff && p.gps_mode == Config.PositionConfig.GpsMode.ENABLED) Config.PositionConfig.GpsMode.DISABLED else p.gps_mode
            val smart = plan != Plan.STANDARD || p.position_broadcast_smart_enabled
            val n = p.copy(position_broadcast_secs = every, gps_update_interval = gpsEvery, gps_mode = mode, position_broadcast_smart_enabled = smart)
            if (n != p) {
                note("Position every (seconds)", p.position_broadcast_secs, every); note("GPS checks every (seconds)", p.gps_update_interval, gpsEvery)
                note("GPS", p.gps_mode.name, mode.name); note("Only send position when moving", p.position_broadcast_smart_enabled, smart)
                configs += Config(position = n)
            }
        }
        s.power?.let { p ->
            val sleep = o.deepSleep && plan == Plan.LONGEST
            if (p.is_power_saving != sleep) { note("Deep power saving (light sleep)", p.is_power_saving, sleep); configs += Config(power = p.copy(is_power_saving = sleep)) }
        }
        if (o.txPowerDbm != null) s.lora?.let { l ->
            val tx = minOf(if (l.tx_power <= 0) 30 else l.tx_power, o.txPowerDbm)
            if (tx != l.tx_power) { note("Transmit power (dBm)", if (l.tx_power <= 0) "maximum" else l.tx_power, tx); configs += Config(lora = l.copy(tx_power = tx)) }
        }
        s.telemetry?.let { t ->
            val every = when (plan) { Plan.LONGEST -> maxOf(t.device_update_interval, 3600); else -> 1800 }
            if (t.device_update_interval != every) { note("Telemetry every (seconds)", t.device_update_interval, every); modules += ModuleConfig(telemetry = t.copy(device_update_interval = every)) }
        }
        if (plan == Plan.LONGEST) s.neighborInfo?.takeIf { it.enabled }?.let { n -> note("Neighbor info", "on", "off"); modules += ModuleConfig(neighbor_info = n.copy(enabled = false)) }
        if (s.device == null && s.position == null) changes += "The radio's settings haven't arrived yet. Open its settings once, then try again."
        return Prepared(changes) {
            if (configs.isEmpty() && modules.isEmpty()) Result.success(Unit) else mt.applySettings(configs, modules)
        }
    }

    private fun meshCore(mc: MeshCoreRadio, plan: Plan, o: Options): Prepared {
        val me = mc.selfInfo.value
        val st = mc.settings.value
        val changes = mutableListOf<String>()
        val steps = mutableListOf<suspend () -> Result<*>>()
        val gps = st.customVars["gps"]; val gpsEvery = st.customVars["gps_interval"]?.toIntOrNull()
        if (gps == "1" && o.gpsOff) { changes += "GPS: on → off"; steps += { mc.setCustomVar("gps", "0") } }
        else if (gps == "1" && gpsEvery != null) {
            val want = when (plan) { Plan.LONGEST -> maxOf(gpsEvery, 3600); Plan.BALANCED -> 900; Plan.STANDARD -> gpsEvery }
            if (want != gpsEvery) { changes += "GPS update (seconds): $gpsEvery → $want"; steps += { mc.setCustomVar("gps_interval", want.toString()) } }
        }
        me?.let { s ->
            val acks = if (plan == Plan.LONGEST) 0 else s.multiAcks
            if (acks != s.multiAcks) { changes += "Extra delivery receipts: ${s.multiAcks} → 0"; steps += { mc.setOtherParams(multiAcks = 0) } }
            o.txPowerDbm?.let { tx -> if (s.txPower > tx) { changes += "Transmit power (dBm): ${s.txPower} → $tx"; steps += { mc.setTxPower(tx) } } }
            if (o.stopRelaying && st.device?.clientRepeat == true) { changes += "Repeat other radios' packets: on → off"; steps += { mc.setRadio(s.freqKhz, s.bwHz, s.sf, s.cr, null, repeat = false) } }
        }
        if (me == null) changes += "The radio's settings haven't arrived yet."
        if (changes.isEmpty()) changes += "MeshCore companions already sleep between packets; nothing else to change for this plan."
        return Prepared(changes) { runCatching { steps.forEach { it().getOrThrow() } } }
    }

    private fun show(v: Any?) = when (v) { true -> "on"; false -> "off"; null -> "—"; 0 -> "default"; else -> v.toString() }

    /**
     * Switches a radio to [Plan.LONGEST] once when its estimated battery falls to [thresholdPct] on battery,
     * and allows it again after the battery has been charged back up.
     */
    class Guard {
        private val applied = HashSet<String>()

        /** Returns a message to show when it switched a radio, null otherwise. */
        suspend fun check(key: String, state: BatteryEstimator.State, radio: MeshRadio, enabled: Boolean, thresholdPct: Int): String? {
            val pct = state.percent ?: return null
            if (state.charging || state.full || pct >= thresholdPct + 15) { applied.remove(key); return null }
            if (!enabled || state.settling || pct > thresholdPct || key in applied) return null
            applied += key
            val r = prepare(radio, Plan.LONGEST).apply()
            return if (r.isSuccess) "Radio battery at $pct%: switched it to the longest battery life plan."
            else "Radio battery at $pct%, but the power plan couldn't be applied: ${r.exceptionOrNull()?.message}"
        }
    }
}
