// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.highbridge.app.flasher.EspPort
import org.highbridge.app.flasher.EspRomFlasher
import org.highbridge.app.flasher.RadioBackups
import org.highbridge.app.ui.RadioCable
import org.highbridge.app.ui.tr
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import kotlin.concurrent.thread

/** Backups, restores and cable installs through this computer's serial ports. [port] is the one picked on the Firmware screen. */
internal class DesktopCable(private val hub: Hub, private val port: () -> String?) : RadioCable {
    override val backups = RadioBackups(File(hub.store.dir, "radio-backups"))
    private var before = emptySet<String>()
    private var picked: String? = null

    private suspend fun ports() = withContext(Dispatchers.IO) { SerialPorts.list() }
    private suspend fun drives() = withContext(Dispatchers.IO) { Uf2Drive.drives() }
    private fun chosen() = port() ?: error("No USB radio found. Plug it in with a data cable.")
    private suspend fun release(p: String, say: (String) -> Unit) { hub.releasePort(p)?.let { say(tr("Disconnected the %1\$s radio from %2\$s").format(it, p)) } }

    override suspend fun <T> esp(say: (String) -> Unit, block: suspend (EspRomFlasher) -> T): T {
        val p = chosen(); release(p, say)
        val native = ports().firstOrNull { it.name == p }?.vid == 0x303A
        say("Restarting the radio into its ESP32 bootloader…")
        return withContext(Dispatchers.IO) {
            val sp = JscEspPort.open(p)
            try { block(EspRomFlasher(JscEspPort(sp), native) { say(it) }) } finally { runCatching { sp.closePort() } }
        }
    }

    /** Restarts the radio into its bootloader, unless one bootloader drive already shows. Gives the drive when there is one. */
    private suspend fun boot(say: (String) -> Unit, waitMs: Long): File? {
        val showing = drives()
        check(showing.size < 2) { "More than one bootloader drive is showing. Unplug the radios you aren't updating." }
        picked = port(); before = ports().map { it.name }.toSet()
        showing.singleOrNull()?.let { return it }
        val p = chosen(); release(p, say)
        say("Restarting the radio into its bootloader…")
        Uf2Drive.touch1200(p); delay(1_500)
        return Uf2Drive.waitForDrive(emptySet(), waitMs)
    }

    override suspend fun currentUf2(say: (String) -> Unit): Pair<String, ByteArray> {
        val drive = boot(say, 30_000) ?: error("No bootloader drive showed up. Double-press the radio's reset button quickly, wait for its drive, and try again.")
        val f = File(drive, "CURRENT.UF2")
        say("Copying the firmware from the radio's drive…")
        return withContext(Dispatchers.IO) {
            check(f.isFile) { "This radio's bootloader doesn't offer a copy of its firmware." }
            Uf2Drive.board(drive) to f.readBytes()
        }
    }

    override suspend fun enterBootloader(say: (String) -> Unit): String? = boot(say, 5_000)?.let { Uf2Drive.board(it) }

    override suspend fun bootloaderPort(attempt: Int, say: (String) -> Unit): Pair<EspPort, () -> Unit> {
        // The bootloader can come back under another port name.
        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < 12_000) {
            val now = ports().map { it.name }
            val name = picked?.takeIf { it in now } ?: if (System.currentTimeMillis() - start > 2_000) now.filter { it !in before }.singleOrNull() else null
            if (name != null) runCatching { withContext(Dispatchers.IO) { JscEspPort.open(name) } }.getOrNull()?.let { sp ->
                sp.setDTR(); delay(300)
                return JscEspPort(sp) to { sp.closePort(); Unit }
            }
            delay(400)
        }
        error("The radio's bootloader didn't show up as a serial port. Double-press its reset button quickly and try again.")
    }

    override fun export(f: File) { saveFile(tr("Save a copy"), f.name)?.let { runCatching { f.copyTo(it, overwrite = true) } } }
}

/** Reads short texts aloud with the computer's own voice, one after another. */
internal object Speaker {
    private val queue = LinkedBlockingQueue<String>(5)
    private val worker by lazy { thread(isDaemon = true, name = "read-aloud") { while (true) runCatching { say(queue.take()) } } }

    /** Drops the text when several are already waiting, so a busy channel can't leave it talking for minutes. */
    fun speak(text: String) { queue.offer(text); worker }

    // The text comes from strangers, so it goes in through standard input and never becomes part of a command.
    private fun say(text: String) {
        val cmd = if (Install.isMacOS) listOf("/usr/bin/say", "-f", "-")
            else if (System.getProperty("os.name").startsWith("Windows")) listOf("powershell.exe", "-NoProfile", "-NonInteractive", "-Command",
                "Add-Type -AssemblyName System.Speech; \$t=[Text.Encoding]::UTF8.GetString([Convert]::FromBase64String([Console]::In.ReadToEnd())); (New-Object System.Speech.Synthesis.SpeechSynthesizer).Speak(\$t)")
            else return
        val p = ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
        val bytes = text.toByteArray()
        p.outputStream.use { it.write(if (Install.isMacOS) bytes else java.util.Base64.getEncoder().encode(bytes)) }
        if (!p.waitFor(60, java.util.concurrent.TimeUnit.SECONDS)) p.destroyForcibly()
    }
}
