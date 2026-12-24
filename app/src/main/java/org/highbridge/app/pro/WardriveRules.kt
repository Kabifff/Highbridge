// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.pro

import kotlin.math.cos
import kotlin.math.floor

/**
 * The rules behind wardriving, kept apart from Android so they can be tested: what each mode sends, grid squares for
 * smart pinging, the filter for your own car repeater, anonymous ping text, colour palettes for colour-blind
 * drivers, and the files and forwarding format the samples leave in.
 *
 * Sample kinds (stored in the database): 0 heard on air, 1 our ping, 2 nothing heard here for a while, 3 a repeater
 * answered a discovery request, 4 a repeater answered a trace, 5 a discovery or trace nobody answered,
 * 6 a ping held back because this square was already covered, 7 a noise floor reading (kept on the phone).
 */
object WardriveRules {
    const val HEARD = 0; const val PING = 1; const val DEAD = 2; const val DISC = 3; const val TRACE = 4; const val DROP = 5; const val DEFER = 6
    /** A noise floor reading only, for the session's noise graph; never drawn as coverage or shared. */
    const val NOISE = 7

    /** How a wardriving session works. MeshCore can do all of them; Meshtastic has [ACTIVE], [PASSIVE] and [MANUAL]. */
    enum class Mode(val label: String, val help: String, val meshCoreOnly: Boolean) {
        HYBRID("Hybrid", "Takes turns: asks nearby repeaters to answer, then sends a ping to #wardriving. Half the flooding of Active. Recommended.", true),
        ACTIVE("Active", "Sends a ping to #wardriving every interval and counts the repeaters that repeat it.", false),
        PASSIVE("Passive", "Sends no messages. Records what your radio overhears, and on MeshCore asks repeaters in direct range to answer every 30 seconds.", false),
        TRACE("Trace", "Checks the link to one repeater you pick, with a direct trace every interval. Nothing floods.", true),
        MANUAL("Manual", "Only listens, and pings when you press Ping now.", false);

        companion object {
            fun of(name: String?, meshCore: Boolean): Mode =
                entries.firstOrNull { it.name == name }?.takeIf { meshCore || !it.meshCoreOnly } ?: if (meshCore) HYBRID else ACTIVE
        }
    }

    /** What one automatic step of a mode sends next. */
    enum class Step { PING, DISCOVER, TRACE }

    /** The step for the [n]th automatic turn (0, 1, 2…) of [mode]; null when the mode sends nothing on its own. */
    fun step(mode: Mode, n: Long): Step? = when (mode) {
        Mode.HYBRID -> if (n % 2 == 0L) Step.DISCOVER else Step.PING
        Mode.ACTIVE -> Step.PING
        Mode.PASSIVE -> Step.DISCOVER
        Mode.TRACE -> Step.TRACE
        Mode.MANUAL -> null
    }

    /** Seconds between automatic steps. Passive is fixed at 30 s; Meshtastic never pings faster than once a minute. */
    fun intervalSec(mode: Mode, chosenSec: Int, meshCore: Boolean): Int = when {
        mode == Mode.PASSIVE -> 30
        !meshCore -> maxOf(60, chosenSec)
        else -> chosenSec.coerceIn(15, 300)
    }

    val INTERVALS = listOf(15, 30, 60)
    const val MIN_DISTANCE_M = 25
    /** A manual ping can't be sent again sooner than this. */
    const val MANUAL_COOLDOWN_MS = 15_000L
    /** How long to listen for repeats of a ping, answers to a discovery request and a trace's answer. */
    const val ECHO_WINDOW_MS = 10_000L; const val DISCOVER_WINDOW_MS = 7_000L; const val TRACE_WINDOW_MS = 5_000L
    /** Stop by itself after this long without moving. */
    const val IDLE_STOP_MS = 30 * 60_000L
    /** Signals at least this strong come from a radio in the same car, not from the mesh. */
    const val CO_LOCATED_RSSI = -30

    // ---------------------------------------------------------------- smart pinging

    /**
     * The grid square a point falls in, [sizeM] metres on a side (300 m by default, 100 m for detailed), as one
     * number. Squares are measured along the ground, so they stay square away from the equator.
     */
    fun cellKey(lat: Double, lon: Double, sizeM: Int): Long {
        val y = floor(lat * 111_320.0 / sizeM).toLong()
        val x = floor(lon * 111_320.0 * cos(Math.toRadians(lat)).coerceAtLeast(0.01) / sizeM).toLong()
        return (y shl 32) xor (x and 0xFFFFFFFFL)
    }

    /** The four corners of the square [cellKey] gave for this point, for drawing it: (lat, lon) pairs. */
    fun cellCorners(lat: Double, lon: Double, sizeM: Int): List<Pair<Double, Double>> {
        val y0 = floor(lat * 111_320.0 / sizeM) * sizeM / 111_320.0
        val y1 = y0 + sizeM / 111_320.0
        val k = 111_320.0 * cos(Math.toRadians(lat)).coerceAtLeast(0.01)
        val x0 = floor(lon * k / sizeM) * sizeM / k
        val x1 = x0 + sizeM / k
        return listOf(y0 to x0, y0 to x1, y1 to x1, y1 to x0)
    }

    /** True when a ping here can wait: this square already heard the mesh within the smart-pinging window. */
    fun shouldDefer(step: Step, covered: Set<Long>, lat: Double, lon: Double, sizeM: Int): Boolean =
        step == Step.PING && cellKey(lat, lon, sizeM) in covered

    // ---------------------------------------------------------------- the car repeater

    /**
     * Keeps a repeater riding along in your vehicle (or any radio right next to you) from counting as coverage.
     * [carId] is the start of its public key in hex (blank = none); [dropStrong] drops anything at
     * [CO_LOCATED_RSSI] or stronger.
     */
    class CarFilter(carId: String, private val dropStrong: Boolean) {
        private val car = carId.trim().lowercase()

        fun isCar(id: String?): Boolean = car.isNotEmpty() && id != null && id.isNotEmpty() && (car.startsWith(id.lowercase()) || id.lowercase().startsWith(car))
        fun tooStrong(rssi: Int?): Boolean = dropStrong && rssi != null && rssi >= CO_LOCATED_RSSI

        /**
         * Which repeater a copy heard along [path] counts for. A copy straight from the car repeater counts for nothing;
         * one that came through it counts for the hop before, whose own signal we didn't measure. Null = ignore it.
         */
        fun credit(path: List<String>, snr: Float?, rssi: Int?): Heard? {
            if (path.isEmpty() || tooStrong(rssi)) return null
            val last = path.last()
            if (!isCar(last)) return Heard(last, snr, rssi)
            val before = path.dropLast(1).lastOrNull { !isCar(it) } ?: return null
            return Heard(before, null, null)
        }
    }

    data class Heard(val id: String, val snr: Float?, val rssi: Int?)

    /** The strongest few repeaters, best signal first, one entry each. */
    fun topHeard(heard: List<Heard>, n: Int = 3): List<Heard> =
        heard.groupBy { it.id.lowercase() }.map { (_, l) -> l.maxByOrNull { it.snr ?: -99f }!! }.sortedByDescending { it.snr ?: -99f }.take(n)

    /** "4e(12.25),77(8.50)", or "None": the repeaters that repeated a ping, as coverage tools write them. */
    fun heardRepeatsText(heard: List<Heard>): String =
        if (heard.isEmpty()) "None" else heard.joinToString(",") { h -> h.id + "(" + (h.snr?.let { "%.2f".format(java.util.Locale.US, it) } ?: "") + ")" }

    // ---------------------------------------------------------------- ping text

    /**
     * What goes out on #wardriving. By default an anonymous tag that changes with every ping, so nobody listening learns
     * where you are; with [withPosition] the position as "lat, lon", the form coverage maps that read #wardriving expect.
     */
    fun pingText(tag: String, lat: Double, lon: Double, withPosition: Boolean): String =
        if (withPosition) "%.5f, %.5f".format(java.util.Locale.US, lat, lon) else "HB:$tag"

    private const val TAG_CHARS = "0123456789abcdefghijklmnopqrstuvwxyz"
    fun newTag(rng: java.util.Random = java.security.SecureRandom()): String = (1..6).map { TAG_CHARS[rng.nextInt(TAG_CHARS.length)] }.joinToString("")

    // ---------------------------------------------------------------- colours

    /** Coverage colours, with versions that stay apart for each kind of colour blindness. ARGB, without alpha. */
    enum class Palette(val label: String, val strong: Int, val fair: Int, val weak: Int, val veryWeak: Int, val none: Int) {
        STANDARD("Standard", 0x2EA043, 0xA0BE28, 0xE6961E, 0xC83228, 0x787878),
        PROTANOPIA("Red-blind (protanopia)", 0x0072B2, 0x56B4E9, 0xE69F00, 0x8C5A00, 0x9A9A9A),
        DEUTERANOPIA("Green-blind (deuteranopia)", 0x0072B2, 0x56B4E9, 0xF0C800, 0xA05A00, 0x9A9A9A),
        TRITANOPIA("Blue-blind (tritanopia)", 0x009E73, 0x7FD1B9, 0xEE4C97, 0x8B0A3C, 0x9A9A9A),
        ACHROMATOPSIA("No colour (achromatopsia)", 0xF2F2F2, 0xBDBDBD, 0x808080, 0x404040, 0x101010);

        companion object { fun of(name: String?) = entries.firstOrNull { it.name == name } ?: STANDARD }
    }

    /** The colour for one sample, with [alpha] (0–255). */
    fun color(kind: Int, heard: Int, snr: Float?, palette: Palette = Palette.STANDARD, alpha: Int = 190): Int {
        val rgb = when {
            kind == DEAD || kind == DROP || (kind == PING && heard == 0) -> palette.none
            snr == null -> palette.strong
            snr >= 5f -> palette.strong
            snr >= 0f -> palette.fair
            snr >= -7f -> palette.weak
            else -> palette.veryWeak
        }
        return (alpha.coerceIn(0, 255) shl 24) or rgb
    }

    /** A short tag for a sample kind, as the log and the forwarded data use. */
    fun typeOf(kind: Int): String = when (kind) { PING -> "TX"; HEARD -> "RX"; DISC -> "DISC"; TRACE -> "TRACE"; DROP -> "DROP"; DEFER -> "DEFER"; NOISE -> "NOISE"; else -> "DEAD" }

    // ---------------------------------------------------------------- export and forwarding

    /** One sample as the CSV export and the forwarding format see it. */
    data class Row(val timeMs: Long, val kind: Int, val lat: Double, val lon: Double, val snr: Float?, val rssi: Int?, val remoteSnr: Float?,
                   val heard: Int, val source: String?, val noise: Int?, val detail: String?, val mode: String?)

    fun csv(rows: List<Row>): String = buildString {
        append("time,type,lat,lon,snr,rssi,remote_snr,heard,repeater,noise_floor,detail,mode\n")
        for (r in rows) {
            append(java.time.Instant.ofEpochMilli(r.timeMs)).append(',').append(typeOf(r.kind)).append(',')
            append("%.6f,%.6f".format(java.util.Locale.US, r.lat, r.lon)).append(',')
            append(r.snr?.let { "%.2f".format(java.util.Locale.US, it) } ?: "").append(',').append(r.rssi ?: "").append(',')
            append(r.remoteSnr?.let { "%.2f".format(java.util.Locale.US, it) } ?: "").append(',').append(r.heard).append(',')
            append(r.source ?: "").append(',').append(r.noise ?: "").append(',').append(quote(r.detail)).append(',').append(r.mode ?: "").append('\n')
        }
    }

    private fun quote(s: String?) = when {
        s == null -> ""
        s.any { it == ',' || it == '"' || it == '\n' } || s.firstOrNull()?.let { it in "=+-@" } == true -> csvCell(s)
        else -> s
    }

    /** What a sending radio adds to every forwarded sample: its short id (when you chose to include it), settings and antenna. */
    data class Station(val contact: String? = null, val radioFreq: String? = null, val power: String? = null, val externalAntenna: Boolean = false)

    /** "910.525,62.5,7,5": frequency in MHz, bandwidth in kHz, spreading factor and coding rate. */
    fun radioFreq(freqKhz: Int, bwHz: Int, sf: Int, cr: Int): String =
        "%s,%s,%d,%d".format(java.util.Locale.US, trim(freqKhz / 1000.0), trim(bwHz / 1000.0), sf, cr)

    /** Transmit power in watts, as "0.3w", from dBm. */
    fun powerText(dbm: Int): String = trim(Math.round(Math.pow(10.0, (dbm - 30) / 10.0) * 100) / 100.0) + "w"

    private fun trim(d: Double): String = java.math.BigDecimal(d.toString()).stripTrailingZeros().toPlainString()

    /**
     * One sample in the JSON other wardriving maps accept (a POST body of {"data": [ … ]}, up to 50 at a time): type,
     * position, time, noise floor and the repeaters involved. Repeater ids are [idBytes] bytes long, as the mesh's
     * paths use them.
     */
    fun forwardItem(r: Row, st: Station, idBytes: Int = 1): Map<String, Any?> = buildMap {
        val failedDisc = r.kind == DROP && r.detail != "trace"
        val type = if (failedDisc) "DISC" else typeOf(r.kind)
        put("type", type)
        put("lat", Math.round(r.lat * 1e6) / 1e6); put("lon", Math.round(r.lon * 1e6) / 1e6)
        put("timestamp", r.timeMs / 1000)
        st.contact?.let { put("contact", it.take(8).uppercase()) }
        st.radioFreq?.let { put("radio_freq", it) }
        if (r.kind == DEFER) { put("held", "tx"); return@buildMap }   // held-back pings carry nothing else
        put("external_antenna", st.externalAntenna)
        put("noisefloor", r.noise)
        st.power?.let { put("power", it) }
        val id = r.source?.take(idBytes.coerceIn(1, 4) * 2)?.uppercase()
        fun snr(v: Float?) = v?.let { Math.round(it * 100) / 100.0 }
        when {
            r.kind == PING -> put("heard_repeats", r.detail?.ifBlank { null } ?: "None")
            r.kind == HEARD -> put("heard_repeats", (r.source?.removePrefix("rpt:") ?: "?") + "(" + (r.snr?.let { "%.2f".format(java.util.Locale.US, it) } ?: "null") + ")")
            failedDisc -> put("repeater_id", "None")
            r.kind == DISC -> {
                put("repeater_id", id); put("node_type", r.detail ?: "REPEATER")
                put("local_snr", snr(r.snr)); put("local_rssi", r.rssi); put("remote_snr", snr(r.remoteSnr))
                r.source?.takeIf { it.length == 64 }?.let { put("public_key", it.uppercase()) }
            }
            r.kind == TRACE -> { put("repeater_id", id); put("local_snr", snr(r.snr)); put("local_rssi", r.rssi); put("remote_snr", snr(r.remoteSnr)) }
        }
    }

    /**
     * Reads what you paste as the forwarding address: an https address, a bare host and path (https is added), or a
     * setup link carrying "url=" and "key=". Returns (address, key or null), or null if it isn't usable. Plain http
     * is refused, since the key and your positions would travel unencrypted.
     */
    fun parseEndpoint(text: String): Pair<String, String?>? {
        val t = text.trim()
        if (t.isEmpty()) return null
        val q = t.substringAfter('?', "")
        if (q.isNotEmpty() && "url=" in q && !t.startsWith("http", true)) {
            val parts = q.split('&').mapNotNull { kv -> kv.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to java.net.URLDecoder.decode(it[1], "UTF-8") } }.toMap()
            val url = parts["url"] ?: return null
            return parseEndpoint(url)?.let { it.first to (parts["key"]?.ifBlank { null } ?: it.second) }
        }
        if (t.startsWith("http://", true)) return null
        val url = if (t.startsWith("https://", true)) t else "https://$t"
        val host = runCatching { java.net.URI(url).host }.getOrNull()
        if (host.isNullOrBlank() || '.' !in host || ' ' in t) return null
        return url to null
    }

    /** Your nicknames for repeaters, from "id=name" lines (8 characters at most each). */
    fun nicknames(raw: String): Map<String, String> = raw.lines().mapNotNull { l ->
        val i = l.indexOf('='); if (i <= 0) null else l.substring(0, i).trim().lowercase() to l.substring(i + 1).trim().take(8)
    }.filter { (k, v) -> k.isNotEmpty() && v.isNotEmpty() && k.all { it in "0123456789abcdef" } }.toMap()

    /** How a repeater shows on screen: its nickname if it has one, then its id at the mesh's id length. */
    fun repeaterName(id: String, nick: Map<String, String>, idBytes: Int = 1): String {
        val bare = id.removePrefix("rpt:").lowercase()
        if (bare.isEmpty() || !bare.all { it in "0123456789abcdef" }) return id.removePrefix("rpt:")   // a Meshtastic node id, say
        val short = bare.take(maxOf(2, idBytes.coerceIn(1, 4) * 2)).uppercase()
        val name = nick.entries.firstOrNull { (k, _) -> bare.startsWith(k) || k.startsWith(bare) }?.value
        return if (name != null) "$name ($short)" else short
    }

    fun nodeTypeName(t: Int): String = when (t) { ADV_REPEATER -> "REPEATER"; ADV_ROOM -> "ROOM"; 4 -> "SENSOR"; 1 -> "COMPANION"; else -> "NODE" }
    private const val ADV_REPEATER = 2; private const val ADV_ROOM = 3

    /** True for samples the forwarding format carries: dead spots, noise readings and failed traces stay on the phone. */
    fun forwardable(kind: Int, detail: String?) = kind in setOf(PING, HEARD, DISC, TRACE, DEFER) || (kind == DROP && detail != "trace")

    /**
     * The stpaulmesh.com coverage map knows three kinds: heard (0), ping (1) and nothing heard (2). Null for samples
     * that aren't coverage (held-back pings, noise readings) or stay on the phone (failed traces).
     */
    fun mapKind(kind: Int, detail: String?): Int? = when (kind) {
        HEARD, DISC, TRACE -> HEARD
        PING -> PING
        DEAD -> DEAD
        DROP -> if (detail == "trace") null else DEAD
        else -> null
    }
}
