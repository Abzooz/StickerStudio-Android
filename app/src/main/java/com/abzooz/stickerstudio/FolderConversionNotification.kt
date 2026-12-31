package com.abzooz.stickerstudio

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat

object FolderConversionNotification {
    private const val CHANNEL_ID = "folder_conversion_progress"
    private const val NOTIFICATION_ID = 2001

    private fun manager(context: Context): NotificationManager {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "تقدم تحويل المجلدات",
                    NotificationManager.IMPORTANCE_LOW
                )
            )
        }
        return manager
    }

    private fun baseBuilder(context: Context, title: String) =
        NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle(title)
            .setContentIntent(
                PendingIntent.getActivity(
                    context,
                    NOTIFICATION_ID,
                    Intent(context, MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)

    fun showProgress(context: Context, folderName: String, done: Int, total: Int, ok: Int, fail: Int) {
        val safeTotal = total.coerceAtLeast(1)
        val percent = (done * 100 / safeTotal).coerceIn(0, 100)
        val notification = baseBuilder(context, "جاري تحويل المجلد: $folderName")
            .setContentText("$percent% · $done من $total · نجاح $ok · فشل $fail")
            .setProgress(safeTotal, done.coerceIn(0, safeTotal), false)
            .setOngoing(true)
            .build()
        try {
            manager(context).notify(NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
        }
    }

    fun showComplete(context: Context, folderName: String, total: Int, ok: Int, fail: Int) {
        val notification = baseBuilder(context, "اكتمل تحويل المجلد")
            .setContentText("$folderName · نجاح $ok من $total · فشل $fail")
            .setProgress(100, 100, false)
            .setOngoing(false)
            .setAutoCancel(true)
            .build()
        try {
            manager(context).notify(NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
        }
    }

    fun showCancelled(context: Context) {
        val notification = baseBuilder(context, "تم إيقاف تحويل المجلد")
            .setContentText("تم إيقاف عملية التحويل")
            .setProgress(0, 0, false)
            .setOngoing(false)
            .setAutoCancel(true)
            .build()
        try {
            manager(context).notify(NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
        }
    }

    fun showFailed(context: Context, reason: String) {
        val notification = baseBuilder(context, "تعذر إكمال تحويل المجلد")
            .setContentText(reason)
            .setProgress(0, 0, false)
            .setOngoing(false)
            .setAutoCancel(true)
            .build()
        try {
            manager(context).notify(NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
        }
    }
}
