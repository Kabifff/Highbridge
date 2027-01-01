// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.highbridge.app.ui.tr
import org.highbridge.app.update.AppUpdater
import org.highbridge.app.update.UpdateState
import java.io.File
import java.util.concurrent.TimeUnit

/** How this copy of Highbridge was installed, and where it keeps its data. */
object Install {
    val isMacOS: Boolean get() = System.getProperty("os.name", "").startsWith("Mac", ignoreCase = true)
    /** The running Highbridge.exe (the packaged app's launcher sets jpackage.app-path). */
    val exe: File? = System.getProperty("jpackage.app-path")?.let(::File)?.takeIf { it.isFile }

    /**
     * The portable edition's root folder (HighbridgePortable): set by its launcher, or found from the app's own place
     * in the PortableApps.com layout (HighbridgePortable\App\Highbridge\Highbridge.exe).
     */
    val portableRoot: File? = System.getenv("HIGHBRIDGE_PORTABLE_ROOT")?.let(::File)?.takeIf { it.isDirectory }
        ?: exe?.parentFile?.parentFile?.parentFile?.takeIf { File(it, "App/AppInfo/appinfo.ini").isFile }

    val portable: Boolean get() = portableRoot != null

    /** Settings and messages: the portable Data folder, or %APPDATA%\Highbridge. */
    fun dataDir(): File = portableRoot?.let { File(it, "Data/settings") }
        ?: if (isMacOS) File(System.getProperty("user.home"), "Library/Application Support/Highbridge")
        else System.getenv("APPDATA")?.let { File(it, "Highbridge") } ?: File(System.getProperty("user.home"), ".highbridge")

    /** Map tiles, firmware and downloads: the portable Data folder, or %LOCALAPPDATA%\Highbridge. */
    fun cacheDir(data: File): File = portableRoot?.let { File(it, "Data/cache") } ?: if (isMacOS) File(System.getProperty("user.home"), "Library/Caches/Highbridge")
        else System.getenv("LOCALAPPDATA")?.let { File(it, "Highbridge") } ?: File(data, "cache")

    /** Keeps native libraries the app unpacks inside the portable folder, so nothing is left on the PC. Call before anything loads them. */
    fun preparePortable() {
        val root = portableRoot ?: return
        val native = File(root, "Data/cache/native").apply { mkdirs() }
        System.setProperty("jSerialComm.library.path", native.absolutePath)
        System.setProperty("jna.tmpdir", native.absolutePath)
    }
}

/**
 * The Mac disk image for this Mac; never guesses for an unknown CPU. [os.arch] is the Java runtime's, so an Intel
 * copy running through Rosetta on Apple silicon ([translated]) gets the Apple silicon version instead.
 */
internal fun macUpdateAsset(architecture: String, translated: Boolean = false): String? = when (architecture.lowercase(java.util.Locale.ROOT)) {
    "aarch64", "arm64" -> "Highbridge-macos-apple-silicon.dmg"
    "x86_64", "amd64", "x64" -> if (translated) "Highbridge-macos-apple-silicon.dmg" else "Highbridge-macos-intel.dmg"
    else -> null
}

/** True when this process is an Intel program running through Rosetta on an Apple silicon Mac. */
private fun runningUnderRosetta(): Boolean = runCatching {
    val p = ProcessBuilder("/usr/sbin/sysctl", "-n", "sysctl.proc_translated").redirectErrorStream(true).start()
    val out = p.inputStream.bufferedReader().readText().trim()
    p.waitFor(5, TimeUnit.SECONDS) && out == "1"
}.getOrDefault(false)

/**
 * Checks GitHub for a newer Highbridge and installs it with the owner's consent: the MSI for installed copies
 * (Windows asks for administrator permission, as for any install), or the portable zip for the portable edition.
 * Highbridge closes, the update goes in, and Highbridge starts again.
 */
class DesktopUpdater(private val store: Store, private val scope: CoroutineScope, private val saving: () -> Boolean, private val log: (String) -> Unit,
    private val notify: (title: String, text: String) -> Unit = { _, _ -> }) {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state
    val current: String = AppInfo.version
    private val dir = File(store.cacheDir, "updates")
    private val assetName = if (Install.isMacOS) macUpdateAsset(System.getProperty("os.arch", ""), runningUnderRosetta())
        else if (Install.portable) "Highbridge-portable.zip" else "Highbridge-windows.msi"

    val notHere: String? = when {
        Install.isMacOS && assetName == null -> "No Highbridge disk image is available for this Mac architecture."
        Install.exe == null -> "This copy runs from the source code, so it doesn't update itself. Pull the newest code instead."
        !Install.isMacOS && !System.getProperty("os.name", "").startsWith("Windows") -> "Updates are available on Windows and macOS only."
        else -> null
    }

    init { notHere?.let { _state.value = UpdateState.NotHere(it) } }

    // Preview Mac builds must always require consent. Keep manual disk images
    // available for installation, even if previous Windows settings were imported.
    private fun platformSettings(s: AppUpdater.Settings) =
        if (Install.isMacOS) s.copy(installWithoutAsking = false, cleanUp = false) else s

    fun settings(): AppUpdater.Settings = platformSettings(AppUpdater.Settings.decode(store.settings.value.updates))
    fun setSettings(s: AppUpdater.Settings) = store.updateSettings { it.copy(updates = platformSettings(s).encode()) }

    fun start() {
        AppUpdater.userAgent = "Highbridge-${if (Install.isMacOS) "macOS" else "Windows"}/$current"
        if (notHere != null) return
        if (settings().cleanUp) cleanUp()
        // Only a check wanted when Highbridge started counts as one at startup; ticking the box later waits for the next start.
        val started = System.currentTimeMillis()
        val wanted = settings().onStart
        scope.launch {
            delay(AppUpdater.firstDelayMs(settings()))
            var looks = 0
            while (true) {
                val s = settings()
                val now = System.currentTimeMillis()
                val atStart = wanted && AppUpdater.startDue(s, started, now)
                val due = AppUpdater.due(s, now)
                if ((due || atStart) && !saving() && (s.anyNetwork || !metered())) runCatching { check(manual = false, atStart = !due) }
                looks++
                delay(AppUpdater.nextDelayMs(atStart, looks))
            }
        }
    }

    fun check(manual: Boolean = true, atStart: Boolean = false) {
        if (notHere != null) return
        val name = assetName ?: return
        if (_state.value is UpdateState.Checking || _state.value is UpdateState.Downloading || _state.value is UpdateState.Installing) return
        _state.value = UpdateState.Checking
        scope.launch {
            runCatching { AppUpdater.latest() }.onSuccess { r ->
                setSettings(settings().copy(lastCheckMs = System.currentTimeMillis()))
                if (!AppUpdater.isNewer(r.version, current) || r.asset(name) == null) { _state.value = UpdateState.UpToDate(current); return@onSuccess }
                _state.value = UpdateState.Available(r)
                if (!manual && settings().skipped != r.version) {
                    if (AppUpdater.installNow(settings(), r.version, atStart)) { setSettings(settings().copy(triedVersion = r.version)); install(r) }
                    else {
                        log("Highbridge ${r.version} is available: Settings › Updates")
                        notify("Highbridge ${r.version} " + tr("is available."), tr("Open Settings › Updates to see what's new and install it."))
                    }
                }
            }.onFailure { _state.value = UpdateState.Failed(it.message ?: "Couldn't check for updates") }
        }
    }

    fun skip(version: String) { setSettings(settings().copy(skipped = version)); _state.value = UpdateState.UpToDate(current) }

    fun install(r: AppUpdater.Release, rememberConsent: Boolean = settings().installWithoutAsking) {
        if (notHere != null) return
        if (_state.value is UpdateState.Downloading || _state.value is UpdateState.Installing || _state.value is UpdateState.Checking) return
        val name = assetName ?: return
        val asset = r.asset(name) ?: run { _state.value = UpdateState.Failed("This release has no $name"); return }
        if (!Install.isMacOS && rememberConsent != settings().installWithoutAsking) setSettings(settings().copy(installWithoutAsking = rememberConsent))
        _state.value = UpdateState.Downloading(r, 0f)
        scope.launch {
            if (!settings().anyNetwork && metered()) { _state.value = UpdateState.Failed("This connection is metered. Tick \"Also download on metered connections\" to update now."); return@launch }
            runCatching {
                _state.value = UpdateState.Downloading(r, 0f)
                val file = AppUpdater.download(asset, dir) { _state.value = UpdateState.Downloading(r, it) }
                if (Install.isMacOS) {
                    // The checksum only proves the file is the one on the release page. A file Highbridge downloads
                    // itself isn't marked as downloaded the way a browser's is, so macOS wouldn't check the new app
                    // at all. Mark it the same way, so Gatekeeper checks the new version like any download.
                    // Highbridge never replaces itself: the owner quits and drags the new version into Applications.
                    withContext(Dispatchers.IO) {
                        quarantine(file)
                        openDiskImage(file)
                    }
                    _state.value = UpdateState.Ready(r, file)
                    return@runCatching
                }
                _state.value = UpdateState.Installing(r)
                launchInstaller(file)
                log("Closing to install Highbridge ${r.version}")
                delay(1_500)
                store.flush()
                kotlin.system.exitProcess(0)
            }.onFailure { _state.value = UpdateState.Failed(it.message ?: "The update didn't download") }
        }
    }

    /** Mac: opens the downloaded, checked disk image again (after its Finder window was closed). */
    fun openDownloaded() {
        val ready = _state.value as? UpdateState.Ready ?: return
        if (!Install.isMacOS) return
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { openDiskImage(ready.file) } }
                .onFailure { _state.value = UpdateState.Failed(it.message ?: "Couldn't open the verified disk image") }
        }
    }

    /** Marks [file] as downloaded from the internet (com.apple.quarantine), as browsers do. */
    private fun quarantine(file: File) {
        val value = "0081;" + java.lang.Long.toHexString(System.currentTimeMillis() / 1000) + ";Highbridge;"
        val p = ProcessBuilder("/usr/bin/xattr", "-w", "com.apple.quarantine", value, file.absolutePath).redirectErrorStream(true).start()
        check(p.waitFor(15, TimeUnit.SECONDS) && p.exitValue() == 0) { "Couldn't mark the disk image for macOS to check" }
    }

    private fun openDiskImage(file: File) {
        val p = ProcessBuilder("/usr/bin/open", file.absolutePath).start()
        if (!p.waitFor(15, TimeUnit.SECONDS)) {
            p.destroy()
            error("Opening the disk image timed out")
        }
        check(p.exitValue() == 0) { "Couldn't open the verified disk image" }
    }

    /** Writes a small script that waits for Highbridge to close, installs the update, cleans up and starts Highbridge again. */
    private fun launchInstaller(file: File) {
        val pid = ProcessHandle.current().pid()
        val clean = settings().cleanUp
        val tmp = File(System.getProperty("java.io.tmpdir"))
        if (Install.portable) {
            val root = Install.portableRoot!!
            val ps = File(tmp, "highbridge-update-${System.currentTimeMillis()}.ps1")
            fun q(s: String) = "'" + s.replace("'", "''") + "'"
            ps.writeText("""
                |${'$'}ErrorActionPreference = 'Continue'
                |while (Get-Process -Id $pid -ErrorAction SilentlyContinue) { Start-Sleep -Milliseconds 500 }
                |# The portable launcher closes right after Highbridge; wait for it too (up to 30 s) so it can be replaced.
                |${'$'}launcher = ${q(File(root, "HighbridgePortable.exe").absolutePath)}
                |for (${'$'}i = 0; ${'$'}i -lt 60 -and (Get-Process -Name HighbridgePortable -ErrorAction SilentlyContinue | Where-Object { ${'$'}_.Path -eq ${'$'}launcher }); ${'$'}i++) { Start-Sleep -Milliseconds 500 }
                |${'$'}tmp = Join-Path ${'$'}env:TEMP 'highbridge-portable-update'
                |Remove-Item -LiteralPath ${'$'}tmp -Recurse -Force -ErrorAction SilentlyContinue
                |Expand-Archive -LiteralPath ${q(file.absolutePath)} -DestinationPath ${'$'}tmp -Force
                |${'$'}new = Join-Path ${'$'}tmp 'HighbridgePortable'
                |# The app folder is replaced exactly (old files go); the Data folder with your settings is left alone.
                |robocopy (Join-Path ${'$'}new 'App') ${q(File(root, "App").absolutePath)} /MIR /R:3 /W:1 /NFL /NDL /NJH /NJS | Out-Null
                |robocopy (Join-Path ${'$'}new 'Other') ${q(File(root, "Other").absolutePath)} /MIR /R:3 /W:1 /NFL /NDL /NJH /NJS | Out-Null
                |Get-ChildItem -LiteralPath ${'$'}new -File | Copy-Item -Destination ${q(root.absolutePath)} -Force
                |Remove-Item -LiteralPath ${'$'}tmp -Recurse -Force -ErrorAction SilentlyContinue
                |${if (clean) "Remove-Item -LiteralPath ${q(file.absolutePath)} -Force -ErrorAction SilentlyContinue" else ""}
                |Start-Process -FilePath ${q(File(root, "HighbridgePortable.exe").absolutePath)}
                |Remove-Item -LiteralPath ${'$'}MyInvocation.MyCommand.Path -Force -ErrorAction SilentlyContinue
                """.trimMargin())
            ProcessBuilder("powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-WindowStyle", "Hidden", "-File", ps.absolutePath).start()
        } else {
            val exe = Install.exe!!.absolutePath
            val cmd = File(tmp, "highbridge-update-${System.currentTimeMillis()}.cmd")
            cmd.writeText(listOf(
                "@echo off",
                ":wait",
                "tasklist /FI \"PID eq $pid\" 2>nul | find \"$pid\" >nul",
                "if not errorlevel 1 ( timeout /t 1 /nobreak >nul & goto wait )",
                // /passive shows a progress bar only; Windows asks for administrator permission first.
                "msiexec /i \"${file.absolutePath}\" /passive /norestart",
                "set RC=%errorlevel%",
                "if %RC%==3010 set RC=0",
                if (clean) "if %RC%==0 del /q \"${file.absolutePath}\"" else "rem keep the installer",
                "start \"\" \"$exe\"",
                "del \"%~f0\"",
            ).joinToString("\r\n"))
            ProcessBuilder("cmd.exe", "/c", "start", "\"Highbridge update\"", "/min", cmd.absolutePath).start()
        }
    }

    /** After an update: the downloaded installer and old update scripts go. */
    private fun cleanUp() = runCatching {
        dir.listFiles()?.forEach { it.delete() }
        File(System.getProperty("java.io.tmpdir")).listFiles { f -> f.name.startsWith("highbridge-update-") && f.lastModified() < System.currentTimeMillis() - 3_600_000 }?.forEach { it.delete() }
    }

    /** True when Windows marks this connection as metered (a phone hotspot, a capped plan). */
    suspend fun metered(): Boolean = withContext(Dispatchers.IO) {
        // macOS metered-network detection is not implemented. Automatic checks
        // may run only if the owner opts in; downloads always require consent.
        if (Install.isMacOS) return@withContext false
        runCatching {
            val p = ProcessBuilder("powershell.exe", "-NoProfile", "-Command",
                "[void][Windows.Networking.Connectivity.NetworkInformation,Windows.Networking.Connectivity,ContentType=WindowsRuntime];" +
                    "${'$'}p=[Windows.Networking.Connectivity.NetworkInformation]::GetInternetConnectionProfile();" +
                    "if(${'$'}p){${'$'}p.GetConnectionCost().NetworkCostType}else{'None'}").redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText().trim()
            p.waitFor(15, TimeUnit.SECONDS)
            out.contains("Fixed") || out.contains("Variable")
        }.getOrDefault(false)
    }
}
