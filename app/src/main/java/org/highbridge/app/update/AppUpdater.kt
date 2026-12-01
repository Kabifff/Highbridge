// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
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
    ) {
        fun encode() = listOf(auto, intervalHours, anyNetwork, installWithoutAsking, cleanUp, lastCheckMs, skipped).joinToString("|")
        companion object {
            fun decode(s: String?): Settings {
                val p = s?.split('|') ?: return Settings()
                return Settings(p.getOrNull(0) == "true", p.getOrNull(1)?.toIntOrNull()?.takeIf { it in INTERVALS } ?: 24, p.getOrNull(2) == "true",
                    p.getOrNull(3) == "true", p.getOrNull(4) != "false", p.getOrNull(5)?.toLongOrNull() ?: 0, p.getOrNull(6).orEmpty())
            }
        }
    }

    /** Hours between automatic checks: 12 h, 24 h, 48 h, 7 days, 30 days. */
    val INTERVALS = listOf(12, 24, 48, 168, 720)

    fun intervalLabel(h: Int) = when (h) { 168 -> "7 days"; 720 -> "30 days"; else -> "$h hours" }

    /** Whether an automatic check is due. */
    fun due(s: Settings, nowMs: Long) = s.auto && nowMs - s.lastCheckMs >= s.intervalHours * 3_600_000L

    var userAgent = "Highbridge"

    private fun get(url: String): String {
        val c = java.net.URI(url).toURL().openConnection() as HttpURLConnection
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.setRequestProperty("User-Agent", userAgent)
        c.connectTimeout = 15_000; c.readTimeout = 30_000
        try {
            when (val code = c.responseCode) {
                200 -> {}
                403, 429 -> error("GitHub's hourly limit for checks from this network is used up. Try again later.")
                404 -> error("No Highbridge release found")
                else -> error("GitHub answered HTTP $code")
            }
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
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

    private fun fetchText(url: String): String {
        var u = java.net.URI(url).toURL()
        repeat(5) {
            val c = u.openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", userAgent)
            c.connectTimeout = 15_000; c.readTimeout = 30_000
            val code = c.responseCode
            if (code in 300..399) { u = redirect(u, c.getHeaderField("Location")); c.disconnect(); return@repeat }
            check(code == 200) { "HTTP $code" }
            return c.inputStream.bufferedReader().use { it.readText() }
        }
        error("Too many redirects")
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
        dir.mkdirs()
        val out = File(dir, asset.name.replace(Regex("[^A-Za-z0-9._-]"), "_"))
        if (out.isFile && sha256(out) == expected) { onProgress(1f); return@withContext out }
        val part = File(dir, out.name + ".part")
        var url = java.net.URI(asset.url).toURL()
        var c: HttpURLConnection
        var hops = 0
        while (true) {
            c = url.openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", userAgent)
            c.connectTimeout = 20_000; c.readTimeout = 60_000
            val code = c.responseCode
            if (code in 300..399 && hops++ < 6) { url = redirect(url, c.getHeaderField("Location")); c.disconnect(); continue }
            check(code == 200) { "Download failed: HTTP $code" }
            break
        }
        val md = MessageDigest.getInstance("SHA-256")
        val total = c.contentLengthLong.takeIf { it > 0 } ?: asset.sizeBytes
        try {
            c.inputStream.use { input ->
                part.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024); var done = 0L
                    while (true) {
                        ensureActive()
                        val n = input.read(buf); if (n < 0) break
                        o.write(buf, 0, n); md.update(buf, 0, n); done += n
                        if (total > 0) onProgress((done.toFloat() / total).coerceAtMost(1f))
                    }
                }
            }
        } catch (e: Throwable) { part.delete(); throw e } finally { c.disconnect() }
        val got = md.digest().joinToString("") { "%02x".format(it) }
        if (got != expected) { part.delete(); error("The download didn't match its published checksum, so it was deleted. Try again later.") }
        out.delete()
        check(part.renameTo(out)) { "Couldn't save the download" }
        out
    }

    /** Follows a redirect. Strict URI parsing first, the old lenient URL rules if a server sends something odd. */
    private fun redirect(base: URL, location: String): URL =
        runCatching { base.toURI().resolve(location).toURL() }.getOrElse { @Suppress("DEPRECATION") URL(base, location) }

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
