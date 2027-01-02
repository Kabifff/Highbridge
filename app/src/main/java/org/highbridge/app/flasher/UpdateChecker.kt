// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.flasher

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import org.highbridge.app.update.downloadReleaseFile
import org.highbridge.app.update.withReleaseConnection

/** Checks GitHub Releases for new Meshtastic, MeshCore and RNode firmware, and downloads assets the user picks. */
object UpdateChecker {
    data class Asset(val name: String, val url: String, val sizeBytes: Long, val sha256: String? = null)
    data class Release(val project: String, val id: Long, val tag: String, val name: String, val prerelease: Boolean, val publishedAt: String,
                       val notes: String, val assets: List<Asset>)

    private const val NIGHTLY = "https://nightly.meshtastic.org/"

    /** The nightly index links to a mixture of board firmware, erase images and helper binaries.
     * Never resolve arbitrary URLs from the page. Only offer named, versioned board packages. */
    internal fun nightlyIndex(html: String): Release {
        val links = Regex("""href="(?:\.\./|\./|/)?(firmware-[A-Za-z0-9_.-]{1,100}-([0-9]+\.[0-9]+\.[0-9]+\.[a-fA-F0-9]{7,40})(?:\.factory\.bin|\.bin|\.uf2|-ota\.zip))""" + "\"")
        val files = links.findAll(html).map { it.groupValues[1] to it.groupValues[2] }.distinct().toList()
        val build = files.map { it.second }.distinct().singleOrNull()
            ?: error("No consistent nightly build found. Check the Meshtastic nightly page.")
        return Release("Meshtastic", -1L, build, "Nightly", true, "", "",
            files.map { Asset(it.first, NIGHTLY + it.first, 0) })
    }

    suspend fun nightly(): List<Release> = withContext(Dispatchers.IO) {
        withReleaseConnection(NIGHTLY, userAgent, "text/html") { c ->
            check(c.responseCode == 200) { "Nightly server answered HTTP ${c.responseCode}" }
            val html = c.inputStream.bufferedReader().use { reader ->
                val buffer = CharArray(8192)
                buildString {
                    while (true) {
                        val n = reader.read(buffer)
                        if (n < 0) break
                        check(length + n <= 2_000_000) { "Unexpected nightly index size" }
                        append(buffer, 0, n)
                    }
                }
            }
            listOf(nightlyIndex(html))
        }
    }

    fun buildStatus(info: String, release: Release): String? {
        if (release.project != "Meshtastic" || !info.startsWith("Meshtastic ")) return null
        val version = info.substringAfter(' ').substringBefore(' ').removePrefix("v")
        val tag = release.tag.removePrefix("v")
        if (version.isBlank() || tag.isBlank()) return null
        return when {
            version == tag -> "Installed build matches $tag"
            isNewer(tag, version) -> "Update available · $tag"
            isNewer(version, tag) -> "Installed version is newer than $tag"
            else -> "Different build available · $tag"
        }
    }

    val PROJECTS = mapOf(
        "Meshtastic" to "meshtastic/firmware",
        "MeshCore" to "meshcore-dev/MeshCore",
        "RNode" to "markqvist/RNode_Firmware",
        // The nRF52 bootloader Meshtastic and MeshCore both recommend (formerly OTAFIX); its update-*.uf2 files.
        "nRF52 bootloader" to "oltaco/Adafruit_nRF52_Bootloader_OTAFIX",
    )

    /** MeshCore builds from other people's GitHub repositories that you added, as "owner/name". */
    @Volatile var customSources: List<String> = emptyList()
    /** Every firmware source: the ones above, then your own. */
    fun projects(): List<String> = PROJECTS.keys.toList() + customSources
    /** Added sources are MeshCore builds, so file names and advice are MeshCore's. */
    fun kind(project: String): String = if ('/' in project) "MeshCore" else project
    private fun repo(project: String): String = PROJECTS[project] ?: project.takeIf { it in customSources } ?: error("Unknown project")

    /** "owner/name" from what someone typed or pasted (a github.com address works too), or null. */
    fun parseSource(typed: String): String? = typed.trim().removePrefix("https://").removePrefix("http://").removePrefix("www.").removePrefix("github.com/").removeSuffix("/")
        .split('/').takeIf { it.size >= 2 }?.let { "${it[0]}/${it[1].removeSuffix(".git")}" }?.takeIf { Regex("[A-Za-z0-9-]{1,39}/[A-Za-z0-9._-]{1,100}").matches(it) && !it.endsWith("/..") && !it.endsWith("/.") }
    fun setSources(saved: String?) { customSources = saved.orEmpty().lines().mapNotNull { parseSource(it) }.distinct().take(20) }

    /** Where release lists are kept, so they still open without internet. Null turns that off. */
    @Volatile var cacheDir: File? = null
    /** True when the last list came from the saved copy because GitHub couldn't be reached. */
    @Volatile var fromCache = false; private set
    private const val CACHE_LIFE_MS = 30 * 86_400_000L
    private fun cacheFile(url: String): File? = cacheDir?.let { d ->
        File(d, java.security.MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }.take(32) + ".json") }

    /** Always asks [load] first. Its answer is saved, and used for up to 30 days after its last use when asking fails. */
    internal fun cached(url: String, now: Long = System.currentTimeMillis(), load: (String) -> String): String {
        val f = cacheFile(url)
        val fresh = runCatching { load(url) }
        fresh.onSuccess { text ->
            fromCache = false
            if (f != null) runCatching {
                f.parentFile?.mkdirs(); f.writeText(text)
                f.parentFile?.listFiles()?.filter { now - it.lastModified() > CACHE_LIFE_MS }?.forEach { it.delete() }
            }
            return text
        }
        val saved = f?.takeIf { it.isFile && now - it.lastModified() <= CACHE_LIFE_MS }?.let { runCatching { it.readText() }.getOrNull() } ?: throw fresh.exceptionOrNull()!!
        fromCache = true; f.setLastModified(now)
        return saved
    }

    /** Sent with every request; GitHub asks for one. The Windows app sets its own. */
    var userAgent = "Highbridge-Android"

    /** Each project's own web flasher, for boards or files the list here can't handle. */
    val WEB_FLASHERS = mapOf(
        "Meshtastic" to "https://flasher.meshtastic.org",
        "MeshCore" to "https://flasher.meshcore.io",
    )

    /** True if a radio's [deviceInfo] line ("WhisperOS 1.5.1 · Heltec V4 OLED") says it runs WhisperOS. */
    fun isWhisperOS(deviceInfo: String?): Boolean = deviceInfo?.startsWith("WhisperOS", ignoreCase = true) == true

    /**
     * True if release [tag] of [project] is an update for the connected radio. WhisperOS speaks MeshCore's protocol
     * but numbers its versions separately, so a MeshCore release never counts as an update for it.
     */
    fun isUpdateFor(project: String, tag: String, deviceInfo: String?): Boolean {
        val info = deviceInfo ?: return false
        if (kind(project) == "MeshCore" && isWhisperOS(info)) return false
        return isNewer(tag, info.substringAfter(' ').substringBefore(' '))
    }

    /** A warning for installing [project] over the firmware the radio runs now, or null when there's nothing to say. */
    fun replaceWarning(project: String, deviceInfo: String?): String? =
        if (kind(project) == "MeshCore" && isWhisperOS(deviceInfo)) "This radio runs WhisperOS. Installing MeshCore replaces it, with its settings, contacts and channels." else null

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
            else -> hw.lowercase().replace(' ', '_')
        }
    }

    private fun get(url: String): String = cached(url, load = ::fetch)

    private fun fetch(url: String): String = withReleaseConnection(url, userAgent, "application/vnd.github+json") { c ->
        when (val code = c.responseCode) {
            200 -> c.inputStream.bufferedReader().use { it.readText() }
            403, 429 -> error("GitHub's hourly limit for checks from this network is used up. Try again in an hour, or use the web flasher.")
            else -> error("GitHub answered HTTP $code")
        }
    }

    private fun parseAssets(a: JSONArray) = (0 until a.length()).map { j ->
        val item = a.getJSONObject(j)
        val digest = item.optString("digest").takeIf { it.startsWith("sha256:") }
        Asset(item.getString("name"), item.getString("browser_download_url"), item.optLong("size"),
            digest?.removePrefix("sha256:")?.lowercase())
    }

    /**
     * Newest releases. Meshtastic marks most builds as pre-releases (alpha) and only some as beta,
     * so we look through the last 40 and keep [count] of the kind asked for.
     */
    suspend fun releases(project: String, includePre: Boolean = false, count: Int = 6): List<Release> = withContext(Dispatchers.IO) {
        val repo = repo(project)
        val arr = JSONArray(get("https://api.github.com/repos/$repo/releases?per_page=40"))
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Release(project, o.getLong("id"), o.getString("tag_name"), o.optString("name"), o.optBoolean("prerelease"), o.optString("published_at"),
                o.optString("body").take(2000), parseAssets(o.optJSONArray("assets") ?: JSONArray()))
        }.filter { includePre || !it.prerelease }.take(count)
    }

    /** Every file attached to a release (Meshtastic attaches hundreds, more than the list call returns). */
    suspend fun allAssets(project: String, releaseId: Long): List<Asset> = withContext(Dispatchers.IO) {
        val repo = repo(project)
        buildList {
            for (page in 1..10) {
                val a = JSONArray(get("https://api.github.com/repos/$repo/releases/$releaseId/assets?per_page=100&page=$page"))
                addAll(parseAssets(a))
                if (a.length() < 100) break
            }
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
        downloadReleaseFile(asset.url, userAgent, out, asset.sizeBytes, asset.sha256, onProgress)
    }
}
