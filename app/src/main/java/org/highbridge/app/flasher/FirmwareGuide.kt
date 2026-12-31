// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.flasher

import org.highbridge.app.ui.tr

/**
 * Plain-language help for choosing firmware: what each project is, what each file in a release is for,
 * and which file most likely fits the radio that's connected. Shared by the Android and desktop apps.
 * Everything it returns is already translated.
 */
object FirmwareGuide {
    const val BOOTLOADER = "nRF52 bootloader"

    /** What a file is for: [kind] is a short label ("Full install"), [detail] a sentence or two. */
    data class FileInfo(val kind: String, val detail: String)

    /** One paragraph on what [project] is and who should choose it. */
    fun about(project: String): String = if ('/' in project) tr("A MeshCore build you added. Highbridge doesn't check who made it, so only install firmware from people you trust.") else when (project) {
        "Meshtastic" -> tr("Meshtastic is the most widely used mesh firmware. Every radio relays messages for the others, and you chat from Highbridge or the Meshtastic app. Choose it to join a Meshtastic mesh.")
        "MeshCore" -> tr("MeshCore keeps the airwaves quieter: only repeaters and room servers relay, so messages reach further. The radio you carry runs companion firmware and pairs with Highbridge or the MeshCore app. Choose it to join a MeshCore mesh.")
        "RNode" -> tr("RNode turns the radio into a modem for Reticulum, which Highbridge can use alongside the other networks.")
        BOOTLOADER -> tr("The nRF52 bootloader is the small program that installs firmware on RAK4631, T-Echo, Heltec T114 and similar radios. Most people never need to update it. Update it if Bluetooth updates fail or a firmware's release notes ask for a newer one.")
        else -> ""
    }

    /** Short tips on which file in a release to download. */
    fun tips(project: String): List<String> = when (UpdateChecker.kind(project)) {
        "Meshtastic" -> listOf(
            tr("Releases come as one zip per chip. ESP32-S3: Heltec V3 and V4, T-Beam Supreme, T-Deck, Station G2. nRF52840: RAK4631, T-Echo, Heltec T114, T1000-E. ESP32: the original T-Beam and Heltec V2."),
            tr("After the download, Highbridge opens the zip and lists the boards in it. Pick yours there."),
            tr("Updating a radio that already runs Meshtastic? Pick the plain .bin: it keeps your settings. Coming from MeshCore or starting fresh? Pick the .factory.bin, which erases the radio first."),
            tr("nRF52 radios take the .uf2 over USB, or the -ota.zip over Bluetooth."),
            tr("Stable releases suit most people. Alpha and beta builds are for testing."),
        )
        "MeshCore" -> listOf(
            tr("Each file is named for a board and a firmware type, like Heltec_v3_companion_radio_ble."),
            tr("companion_radio_ble is the usual choice: a radio you carry, paired over Bluetooth with Highbridge or the MeshCore app. companion_radio_usb stays connected by cable."),
            tr("repeater is for a fixed relay on a roof, pole or window. room_server keeps messages for a shared room."),
            tr("On ESP32 radios, the -merged.bin is a full install (the first time, or when switching firmware) and the plain .bin is an update that keeps your settings. nRF52 radios take the .uf2 over USB, or the .zip over Bluetooth."),
        )
        "RNode" -> listOf(
            tr("Files are named for the board, like rnode_firmware_heltec32v3 or rnode_firmware_rak4631."),
            tr("ESP32 packages hold several parts that go in different places, so install them with rnodeconf on a computer (rnodeconf --autoinstall)."),
            tr("nRF52 packages, like the RAK4631's, are Bluetooth update packages that Highbridge can send."),
        )
        BOOTLOADER -> listOf(
            tr("Only for nRF52 radios with the Adafruit bootloader: RAK4631, T-Echo, Heltec T114 and similar."),
            tr("Pick the update-….uf2 file for your board and install it over USB. Keep the radio plugged in until it restarts on its own."),
        )
        else -> emptyList()
    }

    /** Which files in a release Highbridge can install. */
    fun installable(project: String, name: String): Boolean {
        if ('/' in project) return installable("MeshCore", name)
        val n = name.lowercase()
        if (!UpdateChecker.isFlashable(name) || n.endsWith(".hex")) return false
        return when (project) {
            "Meshtastic", "MeshCore" -> n.endsWith(".zip") || n.endsWith(".bin") || n.endsWith(".uf2") // MeshCore's .zip files are Bluetooth update packages
            "RNode" -> n.endsWith(".zip")
            else -> n.endsWith(".uf2")
        }
    }

    /** The project a file most likely belongs to, from its name, for files that didn't come from a release list. */
    fun guessProject(name: String): String? {
        val n = name.lowercase().substringAfterLast('/')
        return when {
            n.startsWith("rnode_firmware") -> "RNode"
            "bootloader" in n -> BOOTLOADER
            n.startsWith("firmware-") -> "Meshtastic"
            listOf("companion_radio", "repeater", "room_server", "terminal_chat").any { it in n } -> "MeshCore"
            else -> null
        }
    }

    /** What [name], a release file or a file inside a zip, is for. Null when there's nothing useful to say. */
    fun describe(project: String?, name: String): FileInfo? {
        if (project != null && '/' in project) return describe("MeshCore", name)
        val n = name.lowercase().substringAfterLast('/')
        return when (project ?: guessProject(n)) {
            "Meshtastic" -> meshtastic(n)
            "MeshCore" -> meshCore(n)
            "RNode" -> if (n.endsWith(".zip")) FileInfo(tr("RNode package"), tr("nRF52 packages install over Bluetooth here. ESP32 packages need rnodeconf on a computer.")) else null
            BOOTLOADER -> if (n.startsWith("update-") && n.endsWith(".uf2")) FileInfo(tr("Bootloader update"), tr("Install it over USB. Keep the radio plugged in until it restarts on its own."))
                else FileInfo(tr("For programmers"), tr("Use the update-….uf2 file for your board instead."))
            else -> format(n)?.let { FileInfo(it.first, it.second) }
        }
    }

    private val CHIP_ZIP = Regex("^firmware-(esp32s3|esp32c3|esp32c6|esp32s2|esp32|nrf52840|rp2040|rp2350|stm32)-.*\\.zip$")

    /** The chip a whole-chip Meshtastic zip is for ("firmware-esp32s3-2.7.15.zip" → "esp32s3"), or null. */
    fun zipChip(name: String): String? = CHIP_ZIP.find(name.lowercase().substringAfterLast('/'))?.groupValues?.get(1)

    private fun chipLabel(chip: String) = when (chip) {
        "esp32s3" -> "ESP32-S3"; "esp32c3" -> "ESP32-C3"; "esp32c6" -> "ESP32-C6"; "esp32s2" -> "ESP32-S2"; "esp32" -> "ESP32"
        "nrf52840" -> "nRF52840"; "rp2040" -> "RP2040"; "rp2350" -> "RP2350"; "stm32" -> "STM32"; else -> chip
    }

    private fun meshtastic(n: String): FileInfo? {
        zipChip(n)?.let { chip ->
            val boards = when (chip) {
                "esp32s3" -> tr("Heltec V3 and V4, T-Beam Supreme, T-Deck, Station G2, Heltec Wireless Tracker and more.")
                "esp32" -> tr("The original T-Beam, Heltec V2, T-LoRa and more.")
                "nrf52840" -> tr("RAK4631, T-Echo, Heltec T114, T1000-E, Wio Tracker L1 and more.")
                "rp2040", "rp2350" -> tr("Raspberry Pi Pico boards with a LoRa add-on, and RAK11310.")
                else -> tr("Less common boards. Check your board's chip before you choose this one.")
            }
            return FileInfo(tr("Every %s board").format(chipLabel(chip)), boards)
        }
        return when {
            n.endsWith(".factory.bin") -> FileInfo(tr("Full install"), tr("Erases the radio, then installs. For a first install or switching from MeshCore."))
            n.endsWith("-ota.zip") -> FileInfo(tr("Bluetooth update"), tr("For nRF52 radios, sent over Bluetooth. Keeps your settings."))
            n.endsWith(".uf2") -> FileInfo(tr("USB update"), tr("Copied to the radio's bootloader drive. Keeps your settings."))
            n.endsWith(".bin") -> FileInfo(tr("Update (keeps settings)"), tr("For a radio that already runs Meshtastic."))
            else -> format(n)?.let { FileInfo(it.first, it.second) }
        }
    }

    private fun meshCore(n: String): FileInfo? {
        val role = when {
            "companion_radio_ble" in n -> tr("Companion, Bluetooth") to tr("A radio you carry, paired with Highbridge or the MeshCore app. The usual choice.")
            "companion_radio_usb" in n -> tr("Companion, USB") to tr("Stays connected to a phone or computer by cable.")
            "companion_radio_wifi" in n || "companion_radio_tcp" in n -> tr("Companion, Wi-Fi") to tr("Connects to Highbridge over your Wi-Fi network.")
            "room_server" in n -> tr("Room server") to tr("Keeps messages for a shared room that people log in to.")
            "repeater" in n -> tr("Repeater") to tr("A fixed relay for a roof, pole or window. You manage it from a companion; it has no chat of its own.")
            "terminal_chat" in n -> tr("Terminal chat") to tr("Chat over a serial terminal, without an app.")
            "sensor" in n -> tr("Sensor") to tr("Sends readings from attached sensors. For builders.")
            else -> tr("Other build") to tr("Read the release notes before you install it.")
        }
        val kind = when {
            n.endsWith("merged.bin") -> tr("Full install") to tr("Erases first. For a first install or switching firmware.")
            n.endsWith(".bin") -> tr("Update (keeps settings)") to tr("For a radio that already runs this type of MeshCore.")
            else -> format(n)
        } ?: return FileInfo(role.first, role.second)
        return FileInfo("${role.first} · ${kind.first}", "${role.second} ${kind.second}")
    }

    /** Labels that only depend on the kind of file. */
    private fun format(n: String): Pair<String, String>? = when {
        n.endsWith(".factory.bin") || n.endsWith("merged.bin") -> tr("Full install") to tr("Erases first. For a first install or switching firmware.")
        n.endsWith(".uf2") -> tr("USB update") to tr("Copied to the radio's bootloader drive.")
        n.endsWith(".zip") -> tr("Bluetooth update") to tr("For nRF52 radios, sent over Bluetooth.")
        n.endsWith(".hex") -> tr("For programmers") to tr("Highbridge doesn't install .hex files. Use the .uf2 instead.")
        else -> null
    }

    /** The chip family of the connected radio, from its [deviceInfo] ("Meshtastic 2.7.15 · HELTEC_V4" → "esp32s3"), or null if unknown. */
    fun boardChip(deviceInfo: String?): String? {
        val hw = deviceInfo?.substringAfter("· ", "")?.lowercase()?.replace(Regex("[^a-z0-9]"), "").orEmpty()
        if (hw.isEmpty()) return null
        return when {
            listOf("rak4631", "techo", "t114", "t1000", "wiotracker", "wismeshtag", "xiaonrf", "nrf52").any { it in hw } -> "nrf52840"
            listOf("heltecv3", "heltecv4", "tdeck", "stationg2", "wirelesstracker", "wirelesspaper", "visionmaster", "t3s3", "tbeams3", "supreme", "xiaos3", "esp32s3").any { it in hw } -> "esp32s3"
            listOf("rp2040", "pico", "rak11310").any { it in hw } -> "rp2040"
            listOf("tbeam", "heltecv2", "tlora", "nanog1").any { it in hw } -> "esp32"
            else -> null
        }
    }

    /**
     * True if [name] is most likely the file for the connected radio, which [deviceInfo] describes
     * ("Meshtastic 2.7.15 · HELTEC_V4"). Without a connected radio nothing is marked.
     */
    fun isBestMatch(project: String?, name: String, deviceInfo: String?): Boolean {
        val info = deviceInfo ?: return false
        val proj = (project ?: guessProject(name) ?: return false).let(UpdateChecker::kind)
        val n = name.lowercase().substringAfterLast('/')
        zipChip(n)?.let { return proj == "Meshtastic" && it == boardChip(info) }
        val board = UpdateChecker.boardHint(info)
        if (board.isBlank() || !FirmwareZip.matches(n, board)) return false
        // Already runs this firmware, so an update that keeps the settings fits. WhisperOS speaks MeshCore but is its own firmware.
        val same = info.startsWith(proj, ignoreCase = true) && !UpdateChecker.isWhisperOS(info)
        return when (proj) {
            "Meshtastic" -> when {
                n.endsWith(".uf2") -> true
                n.endsWith(".factory.bin") -> !same
                n.endsWith(".bin") -> same
                else -> false
            }
            "MeshCore" -> "companion_radio_ble" in n && when {
                n.endsWith(".uf2") -> true
                n.endsWith("merged.bin") -> !same
                n.endsWith(".bin") -> same
                else -> false
            }
            BOOTLOADER -> n.startsWith("update-") && n.endsWith(".uf2")
            else -> false
        }
    }

    /** The ESP32 chip a file name says it's for ("firmware-esp32s3-2.7.15.zip" → "ESP32-S3"), to check before writing. */
    fun espChipFor(name: String): String? {
        val n = name.lowercase()
        return when {
            "esp32s3" in n -> "ESP32-S3"; "esp32c3" in n -> "ESP32-C3"; "esp32c6" in n -> "ESP32-C6"; "esp32s2" in n -> "ESP32-S2"
            Regex("esp32[-_.]").containsMatchIn(n) -> "ESP32"
            else -> null
        }
    }
}
