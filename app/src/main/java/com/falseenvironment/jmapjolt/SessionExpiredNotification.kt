package com.falseenvironment.jmapjolt

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

/**
 * One notification for a credential the server rejected outside the activity. Tapping
 * it opens the app, where the login screen is prefilled; a fresh sign-in clears it.
 */
internal object SessionExpiredNotification {
    private const val CHANNEL_ID = "session_expired"
    private const val NOTIFICATION_ID = 4005

    fun show(context: Context) {
        createChannel(context)
        val content = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.session_expired_title))
            .setContentText(context.getString(R.string.oauth_session_expired))
            .setContentIntent(content)
            .setAutoCancel(true)
            // Several accounts can fail in one pass: update, don't alert again.
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
    }

    fun cancel(context: Context) {
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
    }

    private fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.session_expired_channel),
                NotificationManager.IMPORTANCE_DEFAULT,
            )
        )
    }
}
