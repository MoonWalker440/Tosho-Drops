package com.tosho.gofilebot

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/** Phone notifications for finished auto-downloads and for episodes of followed shows. */
object Notices {
    const val EXTRA_PLAY_PATH = "tosho_play_path"
    private const val CHANNEL_DONE = "tosho_downloads_done"
    private const val CHANNEL_FOLLOW = "tosho_followed"

    private fun allowed(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    private fun channel(context: Context, id: String, name: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val m = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            m.createNotificationChannel(NotificationChannel(id, name, NotificationManager.IMPORTANCE_DEFAULT))
        }
    }

    private fun open(context: Context, code: Int, playPath: String?): PendingIntent {
        val i = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (playPath != null) i.putExtra(EXTRA_PLAY_PATH, playPath)
        return PendingIntent.getActivity(context, code, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    /** "Saved" notice for a finished download; tapping it plays the file. */
    fun downloadDone(context: Context, releaseId: String, title: String, path: String, isVideo: Boolean) {
        if (!allowed(context)) return
        channel(context, CHANNEL_DONE, "Finished downloads")
        val n = NotificationCompat.Builder(context, CHANNEL_DONE)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Download saved")
            .setContentText(title)
            .setStyle(NotificationCompat.BigTextStyle().bigText(title))
            .setContentIntent(open(context, releaseId.hashCode(), if (isVideo) path else null))
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(("done" + releaseId).hashCode(), n)
        } catch (e: SecurityException) {
        }
    }

    /** A new episode of a show the user follows. */
    fun followedEpisode(context: Context, releaseId: String, show: String, title: String, size: Long) {
        if (!allowed(context)) return
        channel(context, CHANNEL_FOLLOW, "Followed shows")
        val sizeText = TitleParser.formatSize(size)
        val text = if (sizeText.isNotEmpty()) title + "  •  " + sizeText else title
        val n = NotificationCompat.Builder(context, CHANNEL_FOLLOW)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("New episode: " + show)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open(context, 0, null))
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(("follow" + releaseId).hashCode(), n)
        } catch (e: SecurityException) {
        }
    }
}
