// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.highbridge.app.flasher.EspPort
import org.highbridge.app.flasher.EspRomFlasher
import org.highbridge.app.flasher.Nrf52Dfu
import org.highbridge.app.flasher.Nrf52Package
import org.highbridge.app.flasher.RadioBackups
import org.highbridge.app.flasher.UpdateChecker
import java.io.File

/** How the app reaches a radio on a USB cable. Each call lets go of the port again before it returns. */
interface RadioCable {
    val backups: RadioBackups
    /** Opens the plugged-in radio for the ESP32 flasher and runs [block] with it. */
    suspend fun <T> esp(say: (String) -> Unit, block: suspend (EspRomFlasher) -> T): T
    /** Restarts an nRF52 radio into its bootloader and reads CURRENT.UF2 from its drive: the board's name and the file. */
    suspend fun currentUf2(say: (String) -> Unit): Pair<String, ByteArray>
    /** Restarts an nRF52 radio into its bootloader. Returns the board's name when the app can see it. */
    suspend fun enterBootloader(say: (String) -> Unit): String?
    /** The bootloader's serial port, opened, and how to close it. */
    suspend fun bootloaderPort(attempt: Int, say: (String) -> Unit): Pair<EspPort, () -> Unit>
    /** Lets the person keep a copy of a backup somewhere else. */
    fun export(f: File)
}

/** One long job with its messages. The messages are in English inside the flasher, so they are translated here. */
private class CableJob(private val scope: CoroutineScope) {
    var busy by mutableStateOf<String?>(null); var progress by mutableStateOf(0f); val log = mutableStateListOf<String>()
    fun say(line: String) { scope.launch { log.add(tr(line)) } }
    fun run(title: String, block: suspend () -> Unit) {
        if (busy != null) return
        busy = title; progress = 0f; log.clear()
        scope.launch { try { block() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { log.add(tr("Error: %s").format(tr(e.message ?: e.toString()))) } finally { busy = null } }
    }
    @Composable fun Show() {
        busy?.let { Text(it, fontSize = 13.sp); if (progress > 0f) LinearProgressIndicator({ progress }, Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth()); Note(tr("Keep this screen open and the radio plugged in.")) }
        log.takeLast(12).forEach { Text(it, fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
    }
}
@Composable private fun rememberCableJob(): CableJob { val s = rememberCoroutineScope(); return remember { CableJob(s) } }

private suspend fun flash(cable: RadioCable, p: Nrf52Package, job: CableJob) {
    Nrf52Dfu.run(p, job::say, { n -> cable.bootloaderPort(n, job::say) }) { job.progress = it }
    job.say("Done! The radio is restarting. Connect it again when it's up.")
}

/** Installs a Nordic update package over the cable, for radios whose bootloader drive doesn't show up or can't be used. */
@Composable
fun Nrf52CableInstall(cable: RadioCable, pkg: File, enabled: Boolean = true) {
    val job = rememberCableJob()
    Text(tr("Over USB"), fontWeight = FontWeight.Bold)
    Note(tr("The same package can go through the cable, without a drive or Bluetooth."))
    OutlinedButton(enabled = enabled && job.busy == null, onClick = { job.run(tr("Installing %s").format(pkg.name)) {
        val p = withContext(Dispatchers.IO) { Nrf52Package.read(pkg) }
        cable.enterBootloader(job::say); flash(cable, p, job)
    } }) { Text(tr("Install over USB")) }
    job.Show()
}

/** Back up a radio's flash, put a backup back, or erase an ESP32 radio completely. Goes inside each app's own card. */
@Composable
fun RadioBackupCard(cable: RadioCable) {
    val job = rememberCableJob()
    var list by remember { mutableStateOf(cable.backups.list()) }
    var restore by remember { mutableStateOf<RadioBackups.Backup?>(null) }; var delete by remember { mutableStateOf<RadioBackups.Backup?>(null) }; var erase by remember { mutableStateOf(false) }

    Note(tr("Copy what's on a radio before you change its firmware, so you can go back. Plug it in with a USB data cable first."))
    Line {
        Button(enabled = job.busy == null, onClick = { job.run(tr("Backing up the radio")) {
            val b = cable.esp(job::say) { f ->
                val chip = f.connect(); f.startStub(); f.speedUp()
                val size = f.flashSize() ?: error("Highbridge couldn't tell how much storage this radio has.")
                job.say(tr("Reading %d MB. This takes a few minutes.").format(size / 1024 / 1024))
                val data = f.readAll(size) { job.progress = it }
                f.restart()
                withContext(Dispatchers.IO) { cable.backups.save(data, "$chip ${size / 1024 / 1024}MB", uf2 = false) }
            }
            list = cable.backups.list(); job.say(tr("Saved: %s").format(b.file.name))
        } }) { Text(tr("Back up an ESP32 radio")) }
        Button(enabled = job.busy == null, onClick = { job.run(tr("Backing up the radio")) {
            val (board, data) = cable.currentUf2(job::say)
            val b = withContext(Dispatchers.IO) { cable.backups.save(data, board, uf2 = true) }
            list = cable.backups.list(); job.say(tr("Saved: %s").format(b.file.name)); job.say("Press the radio's reset button once to start it again.")
        } }) { Text(tr("Back up an nRF52 radio")) }
    }
    Note(tr("An ESP32 backup holds everything, including your private keys and messages, so keep it to yourself. An nRF52 backup holds the firmware only, not your settings."))
    job.Show()
    list.forEach { b ->
        HorizontalDivider()
        Column(Modifier.padding(vertical = 4.dp)) {
            Text(b.board + (b.firmware?.let { " · $it" } ?: ""), fontWeight = FontWeight.SemiBold)
            Note(java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(b.timeMs)) + " · %.1f MB".format(b.file.length() / 1_048_576.0))
            Line {
                OutlinedButton(enabled = job.busy == null, onClick = { restore = b }) { Text(tr("Restore")) }
                TextButton(onClick = { cable.export(b.file) }) { Text(tr("Save a copy")) }
                TextButton(enabled = job.busy == null, onClick = { delete = b }) { Text(tr("Delete")) }
            }
        }
    }
    HorizontalDivider()
    OutlinedButton(enabled = job.busy == null, onClick = { erase = true }) { Text(tr("Erase an ESP32 radio")) }
    Note(tr("Clears firmware, settings and keys, for a fresh start or before you give the radio away."))

    @Composable fun ask(title: String, text: String, yes: String, close: () -> Unit, go: () -> Unit) = AlertDialog(onDismissRequest = close, title = { Text(title) }, text = { Text(text) },
        confirmButton = { Button(onClick = { close(); go() }) { Text(yes) } }, dismissButton = { TextButton(onClick = close) { Text(tr("Cancel")) } })

    restore?.let { b ->
        ask(tr("Restore this backup?"), tr("%1\$s from %2\$s replaces what's on the plugged-in radio now. Only use it on the same kind of radio.").format(b.board, java.util.Date(b.timeMs).toString()), tr("Restore"), { restore = null }) {
            job.run(tr("Restoring the backup")) {
                val data = withContext(Dispatchers.IO) { b.file.readBytes() }
                if (b.isUf2) {
                    val p = Nrf52Package.fromBackup(data)
                    val board = cable.enterBootloader(job::say)
                    if (board != null && RadioBackups.safeName(board) != RadioBackups.safeName(b.board)) error(tr("The backup is from a %1\$s but this radio is a %2\$s. Nothing was written.").format(b.board, board))
                    flash(cable, p, job)
                } else cable.esp(job::say) { f ->
                    val chip = f.connect(); f.startStub()
                    if (!b.board.startsWith("$chip ")) error(tr("The backup is from a %1\$s but this radio is a %2\$s. Nothing was written.").format(b.board, chip))
                    if (f.flashSize() != data.size) error("This radio has a different amount of storage from the one in the backup. Nothing was written.")
                    f.speedUp(); f.writeAll(data) { job.progress = it }; f.restart()
                    job.say("Done! The radio is restarting. Connect it again when it's up.")
                }
            }
        }
    }
    delete?.let { b -> ask(tr("Delete this backup?"), b.file.name, tr("Delete"), { delete = null }) { cable.backups.delete(b); list = cable.backups.list() } }
    if (erase) ask(tr("Erase the radio?"), tr("Everything on the plugged-in ESP32 radio is deleted and it won't start until you install firmware. Back it up first if you might want it back."), tr("Erase everything"), { erase = false }) {
        job.run(tr("Erasing the radio")) { cable.esp(job::say) { f -> f.connect(); f.startStub(); f.eraseAll() }; job.say("Erased. Now install a full file, whose name has factory or merged in it.") }
    }
}

/** Your own GitHub repositories with MeshCore builds. [onChange] gets the list after an edit. */
@Composable
fun FirmwareSources(save: (String) -> Unit, onChange: () -> Unit) {
    var open by remember { mutableStateOf(false) }; var typed by remember { mutableStateOf("") }; var list by remember { mutableStateOf(UpdateChecker.customSources) }
    TextButton(onClick = { open = true }) { Text(tr("Add a source")) }
    if (!open) return
    fun keep(l: List<String>) { UpdateChecker.setSources(l.joinToString("\n")); list = UpdateChecker.customSources; save(list.joinToString("\n")); onChange() }
    AlertDialog(onDismissRequest = { open = false }, title = { Text(tr("Firmware sources")) }, confirmButton = { TextButton(onClick = { open = false }) { Text(tr("Done")) } }, text = {
        Column {
            Note(tr("A GitHub repository that publishes MeshCore builds. Only add people you trust: firmware controls the whole radio."))
            list.forEach { s -> Line { Text(s, Modifier.padding(top = 12.dp)); TextButton(onClick = { keep(list - s) }) { Text(tr("Remove")) } } }
            OutlinedTextField(typed, { typed = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("GitHub address or owner/name")) })
            Button(enabled = UpdateChecker.parseSource(typed) != null, onClick = { keep(list + UpdateChecker.parseSource(typed)!!); typed = "" }) { Text(tr("Add")) }
        }
    })
}
