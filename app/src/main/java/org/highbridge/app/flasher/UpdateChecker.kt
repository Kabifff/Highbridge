// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.flasher

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Checks GitHub Releases for new Meshtastic, MeshCore and RNode firmware, and whisperos.dev's release list for WhisperOS,
 * and downloads assets the user picks.
 */
object UpdateChecker {
    /** [md5], where the source publishes one, is checked after downloading. */
    data class Asset(val name: String, val url: String, val sizeBytes: Long, val md5: String? = null)
    data class Release(val project: String, val id: Long, val tag: String, val name: String, val prerelease: Boolean, val publishedAt: String,
                       val notes: String, val assets: List<Asset>)

    val PROJECTS = mapOf(
        "Meshtastic" to "meshtastic/firmware",
        "MeshCore" to "meshcore-dev/MeshCore",
        "RNode" to "markqvist/RNode_Firmware",
        // The nRF52 bootloader Meshtastic and MeshCore both recommend (formerly OTAFIX); its update-*.uf2 files.
        "nRF52 bootloader" to "oltaco/Adafruit_nRF52_Bootloader_OTAFIX",
        // Not on GitHub: WhisperOS lists its builds at whisperos.dev/artifacts/manifest.json.
        "WhisperOS" to WHISPEROS,
    )

    const val WHISPEROS = "whisperos.dev"
    private const val WHISPEROS_MANIFEST = "https://whisperos.dev/artifacts/manifest.json"

    /** Sent with every request; GitHub asks for one. The Windows app sets its own. */
    var userAgent = "Highbridge-Android"

    /** Each project's own web flasher, for boards or files the list here can't handle. */
    val WEB_FLASHERS = mapOf(
        "Meshtastic" to "https://flasher.meshtastic.org",
        "MeshCore" to "https://flasher.meshcore.io",
        "WhisperOS" to "https://whisperos.dev/flasher",
    )

    /** True if a radio's [deviceInfo] line ("WhisperOS 1.5.1 · Heltec V4 OLED") says it runs WhisperOS. */
    fun isWhisperOS(deviceInfo: String?): Boolean = deviceInfo?.startsWith("WhisperOS", ignoreCase = true) == true

    /**
     * True if release [tag] of [project] is an update for the connected radio. WhisperOS and MeshCore share a protocol
     * but number their versions separately, so neither counts as an update for the other.
     */
    fun isUpdateFor(project: String, tag: String, deviceInfo: String?): Boolean {
        val info = deviceInfo ?: return false
        val whisper = isWhisperOS(info)
        if ((project == "WhisperOS") != whisper && (project == "WhisperOS" || project == "MeshCore")) return false
        return isNewer(tag, info.substringAfter(' ').substringBefore(' '))
    }

    /** A warning for installing [project] over the firmware the radio runs now, or null when there's nothing to say. */
    fun replaceWarning(project: String, deviceInfo: String?): String? = when {
        project == "MeshCore" && isWhisperOS(deviceInfo) ->
            "This radio runs WhisperOS. Installing MeshCore replaces it, with its settings, contacts and channels. To update WhisperOS, choose WhisperOS above."
        project == "WhisperOS" && deviceInfo?.startsWith("MeshCore") == true ->
            "This radio runs MeshCore. WhisperOS replaces it. Save your MeshCore settings to a file first. A first install, or moving up to WhisperOS 1.5.1, needs the -merged file or a full erase in the WhisperOS web flasher."
        project == "WhisperOS" ->
            "WhisperOS is free with optional paid Pro features, from whisperos.dev. Use the -merged file for a first install; the other file updates a radio already on WhisperOS 1.5.1 or later."
        else -> null
    }

    /** Files a person might flash: firmware images, not checksums, manifests or debug symbols. */
    fun isFlashable(name: String): Boolean {
        val n = name.lowercase()
        return (n.endsWith(".zip") || n.endsWith(".bin") || n.endsWith(".uf2") || n.endsWith(".hex")) &&
            !n.contains("debug") && !n.endsWith(".elf") && !n.contains("littlefs") && !n.contains("-ota")
    }

    /**
     * File-name fragment for the connected board: "Meshtastic 2.7.15 · HELTEC_V4" → "heltec-v4",
     * "MeshCore 1.9 · Heltec V3" → "heltec_v3". Used to pre-fill the file search.
     */
    fun boardHint(deviceInfo: String?): String = deviceInfo?.substringAfter("· ", "")?.trim().orEmpty().let { hw ->
        when {
            hw.isEmpty() -> ""
            deviceInfo!!.startsWith("Meshtastic") -> hw.lowercase().replace('_', '-')
            // WhisperOS names boards like "Heltec V4.3 OLED"; its files are named "heltec_v4-whisper-…".
            isWhisperOS(deviceInfo) -> Regex("""^(\w+)\s+v(\d+)""", RegexOption.IGNORE_CASE).find(hw)?.let { "${it.groupValues[1]}_v${it.groupValues[2]}".lowercase() }
                ?: hw.lowercase().replace(' ', '_')
            else -> hw.lowercase().replace(' ', '_')
        }
    }

    private fun get(url: String): String = fetch(url, json = true)

    private fun fetch(url: String, json: Boolean): String {
        val c = URL(url).openConnection() as HttpURLConnection
        if (json) c.setRequestProperty("Accept", "application/vnd.github+json")
        c.setRequestProperty("User-Agent", userAgent)
        c.connectTimeout = 15_000; c.readTimeout = 30_000
        when (val code = c.responseCode) {
            200 -> {}
            403, 429 -> error(if (json) "GitHub's hourly limit for checks from this network is used up. Try again in an hour, or use the web flasher." else "${URL(url).host} answered HTTP $code")
            else -> error("${if (json) "GitHub" else URL(url).host} answered HTTP $code")
        }
        return c.inputStream.bufferedReader().use { it.readText() }
    }

    private fun parseAssets(a: JSONArray) = (0 until a.length()).map { j ->
        a.getJSONObject(j).let { Asset(it.getString("name"), it.getString("browser_download_url"), it.optLong("size")) }
    }

    /**
     * Newest releases. Meshtastic marks most builds as pre-releases (alpha) and only some as beta,
     * so we look through the last 40 and keep [count] of the kind asked for.
     */
    suspend fun releases(project: String, includePre: Boolean = false, count: Int = 6): List<Release> = withContext(Dispatchers.IO) {
        val repo = PROJECTS[project] ?: error("Unknown project")
        if (repo == WHISPEROS) return@withContext whisperReleases(fetch(WHISPEROS_MANIFEST, json = false)).take(count)
        val arr = JSONArray(get("https://api.github.com/repos/$repo/releases?per_page=40"))
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Release(project, o.getLong("id"), o.getString("tag_name"), o.optString("name"), o.optBoolean("prerelease"), o.optString("published_at"),
                o.optString("body").take(2000), parseAssets(o.optJSONArray("assets") ?: JSONArray()))
        }.filter { includePre || !it.prerelease }.take(count)
    }

    /** Every file attached to a release (Meshtastic attaches hundreds, more than the list call returns). */
    suspend fun allAssets(project: String, releaseId: Long): List<Asset> = withContext(Dispatchers.IO) {
        val repo = PROJECTS[project] ?: error("Unknown project")
        if (repo == WHISPEROS) return@withContext whisperReleases(fetch(WHISPEROS_MANIFEST, json = false)).firstOrNull { it.id == releaseId }?.assets
            ?: error("That WhisperOS release is no longer listed")
        buildList {
            for (page in 1..10) {
                val a = JSONArray(get("https://api.github.com/repos/$repo/releases/$releaseId/assets?per_page=100&page=$page"))
                addAll(parseAssets(a))
                if (a.length() < 100) break
            }
        }
    }

    /**
     * WhisperOS's release list, newest first: [{"version": "1.5.1-5ba1cba", "files": [{"name", "url", "md5", "lang", "tags"}]}].
     * Entries that aren't versions (the FLASH_ERASE helpers) are left out. Each release's id is its version's hash.
     */
    fun whisperReleases(manifest: String): List<Release> {
        val arr = JSONArray(manifest)
        fun nums(v: String) = Regex("\\d+").findAll(v.substringBefore('-')).map { it.value.toInt() }.toList()
        return (0 until arr.length()).map { arr.getJSONObject(it) }
            .filter { it.optString("version").firstOrNull()?.isDigit() == true }
            .map { o ->
                val v = o.getString("version")
                val files = o.optJSONArray("files") ?: JSONArray()
                val assets = (0 until files.length()).map { files.getJSONObject(it) }.mapNotNull { f ->
                    val url = f.optString("url").takeIf { it.startsWith("https://whisperos.dev/") } ?: return@mapNotNull null
                    Asset(url.substringAfterLast('/'), url, 0, f.optString("md5").takeIf { Regex("[0-9a-fA-F]{32}").matches(it) }?.lowercase())
                }
                Release("WhisperOS", v.hashCode().toLong() and 0xFFFFFFFFL, v.substringBefore('-'), "WhisperOS ${v.substringBefore('-')}",
                    false, "", "", assets)
            }
            .sortedWith { a, b ->
                val x = nums(a.tag); val y = nums(b.tag)
                (0 until maxOf(x.size, y.size)).map { y.getOrElse(it) { 0 }.compareTo(x.getOrElse(it) { 0 }) }.firstOrNull { it != 0 } ?: 0
            }
    }

    /** True if [latestTag] is newer than [installed] (compares the numbers in "2.7.11.abc" style versions). */
    fun isNewer(latestTag: String, installed: String?): Boolean {
        if (installed.isNullOrBlank()) return true
        fun nums(s: String) = Regex("\\d+").findAll(s).map { it.value.toInt() }.take(3).toList()
        val a = nums(latestTag); val b = nums(installed)
        for (i in 0 until maxOf(a.size, b.size)) { val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }; if (x != y) return x > y }
        return false
    }

    suspend fun download(asset: Asset, dir: File, onProgress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        dir.mkdirs()
        val out = File(dir, asset.name.replace(Regex("[^A-Za-z0-9._-]"), "_"))
        var url = URL(asset.url)
        var c: HttpURLConnection
        var hops = 0
        while (true) {
            c = url.openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", userAgent)
            val code = c.responseCode
            if (code in 300..399 && hops++ < 5) { url = URL(url, c.getHeaderField("Location")); continue }
            check(code == 200) { "Download failed (HTTP $code)" }
            break
        }
        val total = c.contentLengthLong.takeIf { it > 0 } ?: asset.sizeBytes
        c.inputStream.use { input -> out.outputStream().use { o ->
            val buf = ByteArray(64 * 1024); var done = 0L
            val md = asset.md5?.let { java.security.MessageDigest.getInstance("MD5") }
            while (true) { val n = input.read(buf); if (n < 0) break; o.write(buf, 0, n); md?.update(buf, 0, n); done += n; if (total > 0) onProgress(done / total.toFloat()) }
            md?.digest()?.joinToString("") { "%02x".format(it) }?.let { got ->
                if (got != asset.md5) { o.close(); out.delete(); error("${asset.name} didn't download correctly (checksum mismatch). Try again.") }
            }
        } }
        out
    }
}
