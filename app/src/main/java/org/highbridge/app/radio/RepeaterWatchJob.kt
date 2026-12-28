// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.radio

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.highbridge.app.HighbridgeApp
import org.highbridge.app.MainActivity
import org.highbridge.app.R
import org.highbridge.app.pro.RepeaterWatch
import org.highbridge.app.ui.MeshHealth
import org.highbridge.app.ui.tr

/**
 * Asks the mesh analyzer about the repeaters you watch, about every half hour (Android decides exactly when, and waits
 * for internet), with or without a radio connected. Scheduled only while something is watched.
 */
class RepeaterWatchJob : JobService() {
    private var work: Job? = null

    override fun onStartJob(p: JobParameters): Boolean {
        val app = applicationContext as? HighbridgeApp ?: return false
        work = CoroutineScope(Dispatchers.IO).launch {
            runCatching { app.meshHealth.checkWatched() }.getOrDefault(emptyList()).forEach { show(app, it) }
            jobFinished(p, false)
        }
        return true
    }
    override fun onStopJob(p: JobParameters): Boolean { work?.cancel(); return true }

    companion object {
        private const val ID = 4107; private const val CHANNEL = "repeaters"

        /** Starts or stops the half-hourly check to match whether anything is watched. */
        fun sync(ctx: Context, watching: Boolean) {
            val js = ctx.getSystemService(JobScheduler::class.java) ?: return
            if (!watching) { js.cancel(ID); return }
            if (js.getPendingJob(ID) != null) return
            js.schedule(JobInfo.Builder(ID, ComponentName(ctx, RepeaterWatchJob::class.java)).setPeriodic(30 * 60_000L)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build())
        }

        @SuppressLint("MissingPermission")
        private fun show(ctx: Context, a: RepeaterWatch.Alert) {
            val nm = NotificationManagerCompat.from(ctx)
            ctx.getSystemService(NotificationManager::class.java)?.createNotificationChannel(NotificationChannel(CHANNEL, tr("Watched repeaters"), NotificationManager.IMPORTANCE_DEFAULT))
            val open = PendingIntent.getActivity(ctx, a.item.keyHex.hashCode(), Intent(ctx, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP; putExtra("route", "meshhealth") }, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            // Refused notifications (Android 13 and later) are simply not shown.
            runCatching { nm.notify(("watch:" + a.item.keyHex).hashCode(), NotificationCompat.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_stat_highbridge)
                .setContentTitle(MeshHealth.alertTitle(a)).setContentText(MeshHealth.alertText(a)).setContentIntent(open).setAutoCancel(true).build()) }
        }
    }
}
