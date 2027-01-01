// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.update

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.highbridge.app.BuildConfig
import org.highbridge.app.MainActivity
import org.highbridge.app.R
import org.highbridge.app.data.Prefs
import java.io.File

/**
 * Updates GitHub-installed copies of Highbridge from GitHub releases. Copies from Google Play or F-Droid are
 * updated by their store instead (and their builds leave this out). Android itself asks before installing
 * unless the person has allowed Highbridge to install updates and Android lets an app update itself silently.
 */
class AndroidUpdater(private val ctx: Context, private val prefs: Prefs) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state
    private val dir = File(ctx.cacheDir, "updates")
    val current: String = BuildConfig.VERSION_NAME
    /** The file this edition updates from. */
    private val assetName = if (BuildConfig.FLAVOR == "full") "Highbridge-full.apk" else "Highbridge-lite.apk"

    /** Why this copy can't update itself, or null if it can. */
    val notHere: String? by lazy {
        val installer = runCatching {
            if (Build.VERSION.SDK_INT >= 30) ctx.packageManager.getInstallSourceInfo(ctx.packageName).installingPackageName
            else @Suppress("DEPRECATION") ctx.packageManager.getInstallerPackageName(ctx.packageName)
        }.getOrNull()
        when {
            !BuildConfig.SELF_UPDATE -> "This copy of Highbridge is updated by the store you got it from."
            installer == "com.android.vending" -> "This copy came from Google Play, which keeps it up to date."
            installer != null && installer.startsWith("org.fdroid") -> "This copy came from F-Droid, which keeps it up to date."
            else -> null
        }
    }

    init { notHere?.let { _state.value = UpdateState.NotHere(it) } }

    fun settings(): AppUpdater.Settings = prefs.updateSettings.value
    fun setSettings(s: AppUpdater.Settings) = prefs.setUpdateSettings(s)

    /** Starts the automatic checks and tidies up after an update. */
    fun start() {
        AppUpdater.userAgent = "Highbridge-Android/$current"
        if (notHere != null) return
        cleanUp(onlyIfInstalled = true)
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
                if ((due || atStart) && networkOk(s)) runCatching { check(manual = false, atStart = !due) }
                looks++
                delay(AppUpdater.nextDelayMs(atStart, looks))
            }
        }
    }

    private fun networkOk(s: AppUpdater.Settings): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return false
        return s.anyNetwork || caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    /** Looks for a newer release; with remembered consent an automatic check goes straight on to install it. */
    @Synchronized
    fun check(manual: Boolean = true, atStart: Boolean = false) {
        if (notHere != null) return
        if (busy()) return
        _state.value = UpdateState.Checking
        scope.launch {
            runCatching { AppUpdater.latest() }.onSuccess { r ->
                setSettings(settings().copy(lastCheckMs = System.currentTimeMillis()))
                val newer = AppUpdater.isNewer(r.version, current) && r.asset(assetName) != null
                if (!newer) { _state.value = UpdateState.UpToDate(current); return@onSuccess }
                if (!manual && settings().skipped == r.version) { _state.value = UpdateState.Available(r); return@onSuccess }
                _state.value = UpdateState.Available(r)
                if (!manual) {
                    if (AppUpdater.installNow(settings(), r.version, atStart)) { setSettings(settings().copy(triedVersion = r.version)); install(r) }
                    else notifyAvailable(r)
                }
            }.onFailure { _state.value = UpdateState.Failed(it.message ?: "Couldn't check for updates") }
        }
    }

    fun failed(message: String) { _state.value = UpdateState.Failed(message) }

    fun skip(version: String) { setSettings(settings().copy(skipped = version)); _state.value = UpdateState.UpToDate(current) }

    /** Downloads, verifies and installs [r]. [rememberConsent] = the owner ticked "install future updates without asking". */
    @Synchronized
    fun install(r: AppUpdater.Release, rememberConsent: Boolean = settings().installWithoutAsking) {
        if (notHere != null || busy()) return
        _state.value = UpdateState.Downloading(r, 0f)
        if (rememberConsent != settings().installWithoutAsking) setSettings(settings().copy(installWithoutAsking = rememberConsent))
        scope.launch {
            if (!networkOk(settings())) { _state.value = UpdateState.Failed("Waiting for Wi-Fi. Turn on \"Also use mobile data\" to download now."); return@launch }
            val asset = r.asset(assetName) ?: run { _state.value = UpdateState.Failed("This release has no $assetName"); return@launch }
            runCatching {
                _state.value = UpdateState.Downloading(r, 0f)
                val file = AppUpdater.download(asset, dir) { _state.value = UpdateState.Downloading(r, it) }
                _state.value = UpdateState.Ready(r, file)
                if (!ctx.packageManager.canRequestPackageInstalls()) {
                    // Android asks once whether Highbridge may install updates.
                    ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    _state.value = UpdateState.Failed("Allow Highbridge to install apps, then tap \"Download and install\" again.")
                    return@launch
                }
                _state.value = UpdateState.Installing(r)
                commit(file)
            }.onFailure { _state.value = UpdateState.Failed(it.message ?: "The update didn't download") }
        }
    }

    private fun busy() = when (_state.value) {
        UpdateState.Checking, is UpdateState.Downloading, is UpdateState.Installing -> true
        else -> false
    }

    private fun commit(apk: File) {
        val pi = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(ctx.packageName)
            setSize(apk.length())
            // Android 12+: an app updating itself may skip the confirmation screen.
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = pi.createSession(params)
        try {
            pi.openSession(id).use { s ->
                s.openWrite("highbridge.apk", 0, apk.length()).use { out -> apk.inputStream().use { it.copyTo(out) }; s.fsync(out) }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                val pending = PendingIntent.getBroadcast(ctx, id, Intent(ctx, InstallResultReceiver::class.java).setPackage(ctx.packageName), flags)
                s.commit(pending.intentSender)
            }
        } catch (e: Throwable) {
            runCatching { pi.abandonSession(id) }
            throw e
        }
    }

    /** After an update: removes the downloaded APK and leftovers (partial downloads, temporary files). */
    fun cleanUp(onlyIfInstalled: Boolean) {
        if (!settings().cleanUp && onlyIfInstalled) return
        runCatching {
            dir.listFiles()?.forEach { it.delete() }
            ctx.cacheDir.listFiles()?.filter { it.isFile && (it.name.endsWith(".part") || it.name.endsWith(".tmp")) }?.forEach { it.delete() }
        }
    }

    @SuppressLint("MissingPermission")
    private fun notifyAvailable(r: AppUpdater.Release) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "App updates", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(ctx, 77, Intent(ctx, MainActivity::class.java).putExtra("route", "settings").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        runCatching {
            NotificationManagerCompat.from(ctx).notify(NOTIFY_ID, NotificationCompat.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_stat_highbridge)
                .setContentTitle("Highbridge ${r.version} is available").setContentText("Tap to see what's new and install it.")
                .setContentIntent(open).setAutoCancel(true).build())
        }
    }

    companion object {
        const val CHANNEL = "app_updates"
        const val NOTIFY_ID = 7701
    }
}

/** Android's answer to an install: asks the person when it must, otherwise nothing to do (the new version starts fresh). */
class InstallResultReceiver : BroadcastReceiver() {
    @SuppressLint("MissingPermission")
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                    else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_INTENT)
                confirm ?: return
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                // In the foreground this opens Android's install screen; in the background Android blocks that, so a notification offers it.
                runCatching { ctx.startActivity(confirm) }
                val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
                nm.createNotificationChannel(NotificationChannel(AndroidUpdater.CHANNEL, "App updates", NotificationManager.IMPORTANCE_LOW))
                val pi = PendingIntent.getActivity(ctx, 78, confirm, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                runCatching {
                    NotificationManagerCompat.from(ctx).notify(AndroidUpdater.NOTIFY_ID, NotificationCompat.Builder(ctx, AndroidUpdater.CHANNEL)
                        .setSmallIcon(R.drawable.ic_stat_highbridge).setContentTitle("Highbridge update ready").setContentText("Tap to finish installing it.")
                        .setContentIntent(pi).setAutoCancel(true).build())
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {}
            else -> org.highbridge.app.HighbridgeApp.instance.updater.failed(intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "The update didn't install")
        }
    }
}
