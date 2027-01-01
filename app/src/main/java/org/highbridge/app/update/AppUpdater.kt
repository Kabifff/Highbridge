// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Finds the newest Highbridge release on GitHub, downloads the file for this edition, and checks its SHA-256
 * against the checksum GitHub publishes for it before anything installs it. Shared by the Android and Windows apps;
 * each app does the installing its own way.
 */
object AppUpdater {
    const val REPO = "Kabifff/Highbridge"
    const val RELEASES_PAGE = "https://github.com/$REPO/releases/latest"

    data class Asset(val name: String, val url: String, val sizeBytes: Long, val sha256: String?)
    data class Release(val version: String, val tag: String, val published: String, val notes: String, val notesUrl: String, val assets: List<Asset>) {
        fun asset(name: String) = assets.firstOrNull { it.name.equals(name, ignoreCase = true) }
    }

    /** The owner's update choices. [intervalHours] is one of [INTERVALS]. */
    data class Settings(
        val auto: Boolean = false,
        val intervalHours: Int = 24,
        /** Android: also use mobile data. Windows: also download on metered connections. */
        val anyNetwork: Boolean = false,
        /** Install without asking each time (the owner's remembered consent). */
        val installWithoutAsking: Boolean = false,
        /** Delete the downloaded installer and the previous version's leftovers once the update is in. */
        val cleanUp: Boolean = true,
        val lastCheckMs: Long = 0,
        /** A version the owner chose to skip. */
        val skipped: String = "",
        /** Check each time Highbridge starts, with or without the repeating checks ([auto]). */
        val onStart: Boolean = false,
        /** The version last installed without asking, so a check at startup doesn't try the same one again ([installNow]). */
        val triedVersion: String = "",
    ) {
        fun encode() = listOf(auto, intervalHours, anyNetwork, installWithoutAsking, cleanUp, lastCheckMs, skipped, onStart, triedVersion).joinToString("|")
        companion object {
            fun decode(s: String?): Settings {
                val p = s?.split('|') ?: return Settings()
                return Settings(p.getOrNull(0) == "true", p.getOrNull(1)?.toIntOrNull()?.takeIf { it in INTERVALS } ?: 24, p.getOrNull(2) == "true",
                    p.getOrNull(3) == "true", p.getOrNull(4) != "false", p.getOrNull(5)?.toLongOrNull() ?: 0, p.getOrNull(6).orEmpty(),
                    p.getOrNull(7) == "true", p.getOrNull(8).orEmpty())
            }
        }
    }

    /** Hours between automatic checks: 12 h, 24 h, 48 h, 7 days, 30 days. */
    val INTERVALS = listOf(12, 24, 48, 168, 720)

    fun intervalLabel(h: Int) = when (h) { 168 -> "7 days"; 720 -> "30 days"; else -> "$h hours" }

    /** Whether an automatic check is due. */
    fun due(s: Settings, nowMs: Long) = s.auto && nowMs - s.lastCheckMs >= s.intervalHours * 3_600_000L

    /**
     * Whether the check at startup still has to run: the owner wants one, and none has succeeded since [startedMs].
     * It stays due while there's no usable network, so a start before Wi-Fi connects still gets its check.
     */
    fun startDue(s: Settings, startedMs: Long, nowMs: Long) = s.onStart && s.lastCheckMs !in startedMs..nowMs

    /** How long after starting the first look is: soon if the owner wants a check at startup, else once things settle. */
    fun firstDelayMs(s: Settings) = if (s.onStart) 10_000L else 45_000L

    /** Wait until the next look: a minute while a check at startup is still due (for the first [START_TRIES] looks), else an hour. */
    fun nextDelayMs(startStillDue: Boolean, looks: Int) = if (startStillDue && looks < START_TRIES) 60_000L else 3_600_000L
    const val START_TRIES = 10

    /**
     * Whether an automatic check that found [version] goes straight on to install it. Installing restarts Highbridge,
     * so a check at startup ([atStart]) tries each version once: an install that fails or is refused would otherwise
     * start over at every launch.
     */
    fun installNow(s: Settings, version: String, atStart: Boolean) = s.installWithoutAsking && !(atStart && s.triedVersion == version)

    var userAgent = "Highbridge"

    private fun get(url: String): String {
        return withReleaseConnection(url, userAgent, "application/vnd.github+json") { c ->
            when (val code = c.responseCode) {
                200 -> c.inputStream.bufferedReader().use { it.readText() }
                403, 429 -> error("GitHub's hourly limit for checks from this network is used up. Try again later.")
                404 -> error("No Highbridge release found")
                else -> error("GitHub answered HTTP $code")
            }
        }
    }

    /** The newest published release (never a draft or pre-release). */
    suspend fun latest(): Release = withContext(Dispatchers.IO) {
        val o = JSONObject(get("https://api.github.com/repos/$REPO/releases/latest"))
        val arr = o.optJSONArray("assets")
        val assets = (0 until (arr?.length() ?: 0)).map { i ->
            val a = arr!!.getJSONObject(i)
            Asset(a.getString("name"), a.getString("browser_download_url"), a.optLong("size"),
                a.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")?.lowercase())
        }
        // Older releases have no per-file digests from GitHub; the release's SHA256SUMS.txt lists them.
        val withSums = if (assets.all { it.sha256 != null }) assets else {
            val sums = assets.firstOrNull { it.name == "SHA256SUMS.txt" }?.let { s -> runCatching { parseSums(fetchText(s.url)) }.getOrNull() }.orEmpty()
            assets.map { it.copy(sha256 = it.sha256 ?: sums[it.name]) }
        }
        val tag = o.getString("tag_name")
        Release(tag.removePrefix("v"), tag, o.optString("published_at"), o.optString("body").take(4000), o.optString("html_url", RELEASES_PAGE), withSums)
    }

    private fun fetchText(url: String): String = withReleaseConnection(url, userAgent) { c ->
        check(c.responseCode == 200) { "HTTP ${c.responseCode}" }
        c.inputStream.bufferedReader().use { it.readText() }
    }

    /** "hash  name" lines (sha256sum's format) as name → hash. */
    fun parseSums(text: String): Map<String, String> = text.lineSequence().mapNotNull { l ->
        val m = Regex("^([0-9a-fA-F]{64})\\s+\\*?(.+)$").find(l.trim()) ?: return@mapNotNull null
        m.groupValues[2].trim() to m.groupValues[1].lowercase()
    }.toMap()

    /** True if [latest] is a newer version than [current] ("0.10.1" > "0.9.0"). */
    fun isNewer(latest: String, current: String): Boolean {
        fun nums(s: String) = Regex("\\d+").findAll(s).map { it.value.toInt() }.take(4).toList()
        val a = nums(latest); val b = nums(current)
        for (i in 0 until maxOf(a.size, b.size)) { val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }; if (x != y) return x > y }
        return false
    }

    /**
     * Downloads [asset] into [dir] and checks its SHA-256. The file is only kept if it matches, so nothing
     * damaged or tampered with ever reaches the installer. Refuses to install anything GitHub gave no checksum for.
     */
    suspend fun download(asset: Asset, dir: File, onProgress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        val expected = asset.sha256 ?: error("This release has no checksum for ${asset.name}, so Highbridge won't install it. Download it from the releases page instead.")
        require(expected.matches(Regex("[0-9a-f]{64}"))) { "Invalid SHA-256 digest" }
        dir.mkdirs()
        val safeName = asset.name.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val out = File(dir, "$expected-$safeName")
        if (out.isFile && sha256(out) == expected) { onProgress(1f); return@withContext out }

        downloadReleaseFile(asset.url, userAgent, out, asset.sizeBytes, expected, onProgress)
    }

    fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i -> val b = ByteArray(64 * 1024); while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}

/** Where an update check or install is. */
sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class UpToDate(val version: String) : UpdateState
    data class Available(val release: AppUpdater.Release) : UpdateState
    data class Downloading(val release: AppUpdater.Release, val progress: Float) : UpdateState
    /** Downloaded and verified; waiting for the owner's yes (or installing right away with remembered consent). */
    data class Ready(val release: AppUpdater.Release, val file: File) : UpdateState
    data class Installing(val release: AppUpdater.Release) : UpdateState
    data class Failed(val message: String) : UpdateState
    /** This copy is updated by an app store (Google Play, F-Droid) or can't update itself. */
    data class NotHere(val message: String) : UpdateState
}
