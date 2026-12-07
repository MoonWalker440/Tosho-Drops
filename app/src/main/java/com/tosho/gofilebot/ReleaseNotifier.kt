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

/** Phone notification for a new release from an uploader the user is watching. */
object ReleaseNotifier {
    private const val CHANNEL_ID = "tosho_new_releases"

    /** Lower-case letters and digits only, so "Erai-raws" and "erairaws" match. */
    fun normName(name: String): String = name.filter { it.isLetterOrDigit() }.lowercase()

    /** Returns true when the notification was handed to Android. */
    fun show(context: Context, releaseId: String, uploader: String, title: String, size: Long): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) return false

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "New releases", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }

        val sizeText = TitleParser.formatSize(size)
        val text = if (sizeText.isNotEmpty()) title + "  •  " + sizeText else title

        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("New from " + uploader)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()

        return try {
            NotificationManagerCompat.from(context).notify(releaseId.hashCode(), notification)
            true
        } catch (e: SecurityException) {
            false
        }
    }
}
