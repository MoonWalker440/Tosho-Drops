package com.tosho.gofilebot

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Foreground service that exists only while a download is running. It shows a progress
 * notification and holds a CPU wake lock, so Android does not kill the app mid-download.
 */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            // "Cancel" in the notification: stop every download; the loop below then ends the service.
            DownloadCenter.cancelAll()
            if (DownloadCenter.active.value.isEmpty()) stopSelf()
            return START_NOT_STICKY
        }
        createChannel()
        val first = buildNotification("Starting download…", 0, true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, first, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, first)
        }
        acquireWakeLock()

        if (job == null) {
            job = scope.launch {
                var lastUpdate = 0L
                DownloadCenter.active.collect { map ->
                    val busy = map.values.filter { it is DlState.Resolving || it is DlState.Running }
                    if (busy.isEmpty()) {
                        stopSelf()
                        return@collect
                    }
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastUpdate < 700) return@collect
                    lastUpdate = now

                    val running = busy.filterIsInstance<DlState.Running>()
                    val avg = if (running.isEmpty()) 0f else running.map { it.progress }.average().toFloat()
                    val pct = (avg * 100).toInt()
                    val text = (if (busy.size == 1) "Downloading 1 file" else "Downloading " + busy.size + " files") +
                        if (running.isEmpty()) "" else " · " + pct + "%"
                    getSystemService(NotificationManager::class.java)
                        .notify(NOTIFICATION_ID, buildNotification(text, pct, running.isEmpty()))
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        job?.cancel()
        scope.cancel()
        wakeLock?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ToshoDrops:download").apply {
            setReferenceCounted(false)
            acquire(6L * 60L * 60L * 1000L)
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Downloads",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String, percent: Int, indeterminate: Boolean): Notification {
        val launch = packageManager.getLaunchIntentForPackage(packageName)
        val pending = PendingIntent.getActivity(
            this, 0, launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val cancel = PendingIntent.getService(
            this, 1,
            Intent(this, DownloadService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel", cancel)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Tosho Drops")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, percent, indeterminate)
            .setContentIntent(pending)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    companion object {
        const val ACTION_CANCEL = "com.tosho.gofilebot.CANCEL_DOWNLOADS"
        private const val CHANNEL_ID = "tosho_downloads_channel"
        private const val NOTIFICATION_ID = 2001
    }
}
