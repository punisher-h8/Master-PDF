package com.example.reminder

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.MainActivity
import com.example.R

/**
 * Posts a document reminder notification at the time [DocumentReminderScheduler] scheduled it
 * for. Silently does nothing if POST_NOTIFICATIONS isn't granted (Android 13+) rather than
 * retrying — a missing permission isn't a transient failure retrying would fix.
 */
class DocumentReminderWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val documentId = inputData.getLong(KEY_DOCUMENT_ID, -1L)
        val title = inputData.getString(KEY_TITLE)
        if (documentId < 0L || title.isNullOrBlank()) return Result.failure()
        postNotification(applicationContext, documentId, title)
        return Result.success()
    }

    private fun postNotification(context: Context, documentId: Long, title: String) {
        if (ActivityCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        ensureChannel(context)

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            documentId.toInt(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText(title)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()

        NotificationManagerCompat.from(context).notify(documentId.toInt(), notification)
    }

    private fun ensureChannel(context: Context) {
        // Notification channels only exist on API 26+; minSdk is 24, so this must be guarded
        // or the app crashes on Android 7.0/7.1 as soon as a reminder fires.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Document Reminders", NotificationManager.IMPORTANCE_HIGH)
            )
        }
    }

    companion object {
        private const val CHANNEL_ID = "document_reminders"
        private const val KEY_DOCUMENT_ID = "document_id"
        private const val KEY_TITLE = "title"

        fun uniqueWorkName(documentId: Long) = "document-reminder-$documentId"

        fun inputData(documentId: Long, title: String) = workDataOf(
            KEY_DOCUMENT_ID to documentId,
            KEY_TITLE to title
        )
    }
}
