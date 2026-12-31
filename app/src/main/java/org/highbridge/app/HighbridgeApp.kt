// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app

import android.app.Application
import kotlinx.coroutines.launch
import org.highbridge.app.data.AppDatabase
import org.highbridge.app.data.Prefs
import org.highbridge.app.location.LocationScheduler
import org.highbridge.app.location.PowerProfileManager
import org.highbridge.app.radio.RadioManager
import org.osmdroid.config.Configuration
import java.io.File

class HighbridgeApp : Application() {
    lateinit var db: AppDatabase; private set
    lateinit var prefs: Prefs; private set
    lateinit var radios: RadioManager; private set
    lateinit var location: LocationScheduler; private set
    lateinit var power: PowerProfileManager; private set
    lateinit var updater: org.highbridge.app.update.AndroidUpdater; private set

    /** Ground heights for the site planner and horizon view, kept for use offline. */
    val terrain by lazy { org.highbridge.app.pro.Terrain(File(filesDir, "terrain"), "Highbridge/${BuildConfig.VERSION_NAME} (Android)") }
    /** What the mesh analyzer says, and the repeaters being watched. */
    val meshHealth by lazy { org.highbridge.app.ui.MeshHealth(File(filesDir, "mesh-health.json"), "Highbridge/${BuildConfig.VERSION_NAME} (Android)", prefs::checkup, prefs::setCheckup) }

    override fun onCreate() {
        super.onCreate()
        if (!pendingWipe.resume(::eraseStoredData)) {
            android.os.Process.killProcess(android.os.Process.myPid())
            return
        }
        instance = this
        // First, so even a crash while starting up is saved for a report.
        AndroidReports.install(this)
        db = AppDatabase.build(this)
        prefs = Prefs(this)
        org.highbridge.app.ui.AppLanguage.apply(prefs)
        org.highbridge.app.flasher.UpdateChecker.cacheDir = File(cacheDir, "releases")
        org.highbridge.app.flasher.UpdateChecker.setSources(prefs.checkup("fw-sources"))
        radios = RadioManager(this, db.dao(), prefs)
        location = LocationScheduler(this, prefs, radios)
        // Upgrades from before 0.22.3 keep using location if they had already allowed it; new installs start with it off.
        prefs.migrateLocationChoice(org.highbridge.app.ui.Perms.hasAnyLocation(this))
        org.highbridge.app.sdr.Sdr.install(this)
        power = PowerProfileManager(this, prefs).also { it.start() }
        updater = org.highbridge.app.update.AndroidUpdater(this, prefs).also { it.start() }
        // Keeps a paired Wear OS watch up to date (Google Play build only; a no-op otherwise).
        org.highbridge.app.wear.WearLink.start(this)
        Configuration.getInstance().apply {
            userAgentValue = "Highbridge/${BuildConfig.VERSION_NAME} (Android)"
            osmdroidBasePath = File(filesDir, "osmdroid")
            osmdroidTileCache = File(cacheDir, "tiles")
        }
        // Watched repeaters are checked in the background only while there are some.
        kotlinx.coroutines.MainScope().launch { meshHealth.watched.collect { org.highbridge.app.radio.RepeaterWatchJob.sync(this@HighbridgeApp, it.isNotEmpty()) } }
        // Reports saved last time go now if the person chose "Send automatically" (otherwise the app asks).
        org.highbridge.app.ui.CrashReports.sendSoon(10_000)
    }

    private val pendingWipe by lazy { PendingWipe(File(noBackupFilesDir, "wipe-pending")) }

    private fun eraseStoredData(): Boolean {
        val database = getDatabasePath(AppDatabase.NAME)
        runCatching { deleteDatabase(AppDatabase.NAME) }
        var ok = listOf("", "-wal", "-shm", "-journal").none { File(database.path + it).exists() }
        for (name in listOf("highbridge", "sdr", "bridge", "reports")) {
            val cleared = runCatching {
                getSharedPreferences(name, MODE_PRIVATE).edit().clear().commit()
            }.getOrDefault(false)
            if (!cleared) ok = false
        }
        return pendingWipe.eraseFiles(filesDir, cacheDir) && ok
    }

    /** Repeat on cold start before any writers can recreate data. */
    fun wipeEverything() {
        val marked = pendingWipe.request()
        runCatching { db.close() }
        runCatching { org.highbridge.app.sdr.Sdr.wipe() }
        runCatching { org.highbridge.app.ui.ActivityLog.clear() }
        val erased = runCatching { eraseStoredData() }.getOrDefault(false)
        if (!marked && !erased) pendingWipe.request()
        android.os.Process.killProcess(android.os.Process.myPid())
    }

    companion object { lateinit var instance: HighbridgeApp; private set }
}
