// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.update

import java.io.File
import java.net.URL
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal inline fun <T> withReleaseConnection(
    url: String, userAgent: String, accept: String? = null, readTimeoutMs: Int = 30_000, read: (HttpsURLConnection) -> T,
): T {
    var target = java.net.URI(url).toURL()
    repeat(7) {
        require(target.protocol.equals("https", ignoreCase = true)) { "HTTPS is required for release downloads" }
        val c = target.openConnection() as HttpsURLConnection
        try {
            c.instanceFollowRedirects = false
            c.connectTimeout = 15_000
            c.readTimeout = readTimeoutMs
            c.setRequestProperty("User-Agent", userAgent)
            if (accept != null) c.setRequestProperty("Accept", accept)
            if (c.responseCode !in setOf(301, 302, 303, 307, 308)) return read(c)
            target = redirect(target, c.getHeaderField("Location") ?: error("Missing redirect location"))
        } finally {
            c.disconnect()
        }
    }
    error("Too many redirects")
}

/** Follows a redirect. Strict URI parsing first, the old lenient URL rules if a server sends something odd. */
internal fun redirect(base: URL, location: String): URL =
    runCatching { base.toURI().resolve(location).toURL() }.getOrElse { @Suppress("DEPRECATION") URL(base, location) }

/** Publish a completed file on the same filesystem. */
internal fun publishFile(temp: File, out: File) {
    try {
        Files.move(temp.toPath(), out.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } catch (_: AtomicMoveNotSupportedException) {
        Files.move(temp.toPath(), out.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }
}

/** Called on the I/O dispatcher. Older firmware releases can lack a published digest. */
internal suspend fun downloadReleaseFile(
    url: String, userAgent: String, out: File, sizeBytes: Long, expected: String?, onProgress: (Float) -> Unit,
): File {
    val part = File.createTempFile("download-", ".part", out.parentFile)
    return try {
        val md = expected?.let { MessageDigest.getInstance("SHA-256") }
        withReleaseConnection(url, userAgent, readTimeoutMs = 60_000) { c ->
            check(c.responseCode == 200) { "Download failed: HTTP ${c.responseCode}" }
            val total = sizeBytes.takeIf { it > 0 } ?: c.contentLengthLong
            c.inputStream.use { input ->
                part.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        done += n
                        check(total < 0 || done <= total) { "Download exceeds its published size" }
                        output.write(buf, 0, n)
                        md?.update(buf, 0, n)
                        if (total > 0) onProgress(done.toFloat() / total)
                    }
                    check(total < 0 || done == total) { "Incomplete download" }
                }
            }
        }
        val got = md?.digest()?.joinToString("") { "%02x".format(it) }
        check(got == expected) { "The download didn't match its published checksum, so it was deleted. Try again later." }
        publishFile(part, out)
        out
    } finally {
        part.delete()
    }
}
