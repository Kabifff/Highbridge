// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.kit

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.highbridge.core.protocol.RadioEvent

/**
 * Listens on one set of MeshCore radio settings after another to find other meshes nearby. The radio's own settings are
 * saved before the first change and put back at the end, and the saved copy stays until the radio has taken them back,
 * so an app that closes midway can still restore them.
 */
class NetworkScan(
    private val apply: suspend (Setting) -> Result<Unit>, private val events: Flow<RadioEvent>,
    private val remember: (String?) -> Unit,
) {
    data class Setting(val name: String, val freqKhz: Int, val bwHz: Int, val sf: Int, val cr: Int) {
        fun same(o: Setting) = freqKhz == o.freqKhz && bwHz == o.bwHz && sf == o.sf && cr == o.cr
        fun encode() = "$freqKhz,$bwHz,$sf,$cr"
        val summary get() = "%.3f MHz · %s kHz · SF%d · CR 4/%d".format(java.util.Locale.US, freqKhz / 1000.0, (bwHz / 1000.0).toString().removeSuffix(".0"), sf, cr)
        companion object { fun decode(s: String?): Setting? = s?.split(',')?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 4 }?.let { Setting("", it[0], it[1], it[2], it[3]) } }
    }
    data class Found(val setting: Setting, val packets: Int, val bestSnr: Float, val bestRssi: Int, val senders: Int)

    companion object {
        /** Where the radio's own settings wait while a scan runs, as "public key|settings". */
        const val KEY = "scan-restore"
        fun setting(me: org.highbridge.protocol.meshcore.MC.SelfInfo) = Setting("", me.freqKhz, me.bwHz, me.sf, me.cr)
        fun of(mc: org.highbridge.protocol.meshcore.MeshCoreRadio, save: (String, String?) -> Unit): NetworkScan {
            val id = mc.selfInfo.value?.let { org.highbridge.protocol.meshcore.MC.hex(it.publicKey) }.orEmpty()
            return NetworkScan({ s -> mc.setRadio(s.freqKhz, s.bwHz, s.sf, s.cr, null) }, mc.events) { save(KEY, it?.let { s -> "$id|$s" }) }
        }
        /** Called when a MeshCore radio connects: puts its settings back if a scan was cut off by the app closing or the link dropping. */
        suspend fun finishLast(mc: org.highbridge.protocol.meshcore.MeshCoreRadio, load: (String) -> String?, save: (String, String?) -> Unit): Boolean {
            val saved = load(KEY) ?: return false; val me = mc.selfInfo.value ?: return false
            if (saved.substringBefore('|') != org.highbridge.protocol.meshcore.MC.hex(me.publicKey)) return false
            val original = Setting.decode(saved.substringAfter('|')) ?: run { save(KEY, null); return false }
            if (original.same(setting(me))) { save(KEY, null); return false }
            return of(mc, save).restore(original)
        }
        /** One entry per set of radio settings: many countries share them. */
        fun distinct(all: List<Setting>): List<Setting> = all.groupBy { it.encode() }.map { (_, same) -> same.first().copy(name = same.joinToString(", ") { it.name }) }
    }

    suspend fun run(original: Setting, targets: List<Setting>, dwellMs: Long, progress: (index: Int, results: List<Found>) -> Unit): List<Found> {
        val results = mutableListOf<Found>(); val seen = mutableListOf<RadioEvent.RxLog>()
        remember(original.encode())
        coroutineScope {
            val listener = launch(Dispatchers.Default) { events.collect { if (it is RadioEvent.RxLog) synchronized(seen) { seen += it } } }
            try {
                targets.forEachIndexed { i, t ->
                    progress(i, results.toList())
                    apply(t).getOrThrow(); delay(300); synchronized(seen) { seen.clear() }
                    delay(dwellMs)
                    val got = synchronized(seen) { seen.toList() }
                    if (got.isNotEmpty()) results += Found(t, got.size, got.maxOf { it.snr }, got.maxOf { it.rssi }, got.mapNotNull { it.lastHop }.distinct().size)
                }
                progress(targets.size, results.toList())
            } finally {
                listener.cancel()
                withContext(NonCancellable) { restore(original) }
            }
        }
        return results
    }

    /** Puts the radio back, trying a few times; the remembered settings go only once it has taken them. */
    suspend fun restore(original: Setting): Boolean {
        repeat(4) { if (apply(original).isSuccess) { remember(null); return true }; delay(1_000) }
        return false
    }
}
