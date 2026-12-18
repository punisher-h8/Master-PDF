package com.example.reminder

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

object DocumentReminderScheduler {

    fun schedule(context: Context, documentId: Long, title: String, reminderAt: Long) {
        val delay = (reminderAt - System.currentTimeMillis()).coerceAtLeast(0L)
        val request = OneTimeWorkRequestBuilder<DocumentReminderWorker>()
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .setInputData(DocumentReminderWorker.inputData(documentId, title))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            DocumentReminderWorker.uniqueWorkName(documentId),
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    fun cancel(context: Context, documentId: Long) {
        WorkManager.getInstance(context).cancelUniqueWork(DocumentReminderWorker.uniqueWorkName(documentId))
    }
}
