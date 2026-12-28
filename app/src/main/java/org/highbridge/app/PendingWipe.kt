package org.highbridge.app

import java.io.File

/** The marker lives outside files and cache. Only a cold start may clear it. */
internal class PendingWipe(private val marker: File) {
    fun request(): Boolean = runCatching {
        marker.outputStream().use { it.write(1); it.fd.sync() }
        true
    }.getOrDefault(false)

    fun resume(erase: () -> Boolean): Boolean {
        if (!marker.exists()) return true
        return runCatching { erase() && marker.delete() }.getOrDefault(false)
    }

    fun eraseFiles(vararg roots: File): Boolean {
        var ok = true
        for (root in roots) {
            val entries = root.listFiles()
            if (entries == null) { ok = false; continue }
            for (file in entries) {
                if (file.name == "chaquopy") continue
                if (!runCatching { file.deleteRecursively() }.getOrDefault(false)) ok = false
            }
        }
        return ok
    }
}
