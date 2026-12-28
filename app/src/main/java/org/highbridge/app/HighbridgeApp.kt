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
        instance = this
        // First, so even a crash while starting up is saved for a report.
        AndroidReports.install(this)
        db = AppDatabase.build(this)
        prefs = Prefs(this)
        org.highbridge.app.ui.AppLanguage.apply(prefs)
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

    /** Duress PIN: erase messages, nodes, keys, settings and media, then close the app. It reopens looking new. */
    fun wipeEverything() {
        runCatching { db.close() }
        deleteDatabase(AppDatabase.NAME)
        prefs.wipe()
        org.highbridge.app.sdr.Sdr.wipe()
        // Everything the app wrote: media, Reticulum identity, node history, map tiles, exported chats, reports.
        // Except the full edition's unpacked Python runtime, which holds nothing of yours and may not be unpacked again.
        listOf(filesDir, cacheDir).forEach { dir -> dir.listFiles()?.filter { it.name != "chaquopy" }?.forEach { it.deleteRecursively() } }
        getSharedPreferences("bridge", MODE_PRIVATE).edit().clear().commit()
        getSharedPreferences("reports", MODE_PRIVATE).edit().clear().commit()
        org.highbridge.app.ui.ActivityLog.clear()
        android.os.Process.killProcess(android.os.Process.myPid())
    }

    companion object { lateinit var instance: HighbridgeApp; private set }
}
