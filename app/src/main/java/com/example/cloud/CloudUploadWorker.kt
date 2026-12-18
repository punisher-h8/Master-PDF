package com.example.cloud

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.data.FolioDatabase
import com.example.data.PdfRepository
import com.google.firebase.Firebase
import com.google.firebase.auth.auth

/**
 * Retries a document's PDF binary upload to Cloud Storage in the background.
 *
 * [com.example.ui.FolioViewModel.syncLocalDocToCloud] previously called this upload directly
 * and, on failure (e.g. offline at that moment), only logged it and gave up — the user's cloud
 * backup for that edit was then silently missing with no way to recover it short of re-editing
 * the document. Enqueuing this worker instead lets WorkManager retry with backoff and survive
 * the app being closed, until the upload actually succeeds.
 */
class CloudUploadWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val documentId = inputData.getLong(KEY_DOCUMENT_ID, -1L)
        val cloudProjectId = inputData.getString(KEY_CLOUD_PROJECT_ID)
        val userId = Firebase.auth.currentUser?.uid
        if (documentId < 0L || cloudProjectId.isNullOrBlank() || userId.isNullOrBlank()) {
            // Nothing sensible to retry (bad input, or the user signed out) — not transient.
            return Result.failure()
        }
        val repository = PdfRepository(applicationContext, FolioDatabase.getInstance(applicationContext).pdfDao())
        val doc = repository.getDocumentById(documentId) ?: return Result.failure()
        val uploadResult = repository.uploadDocumentToCloud(userId, cloudProjectId, doc)
        return if (uploadResult.isSuccess) Result.success() else Result.retry()
    }

    companion object {
        private const val KEY_DOCUMENT_ID = "document_id"
        private const val KEY_CLOUD_PROJECT_ID = "cloud_project_id"

        fun uniqueWorkName(cloudProjectId: String) = "cloud-upload-$cloudProjectId"

        fun inputData(documentId: Long, cloudProjectId: String) = workDataOf(
            KEY_DOCUMENT_ID to documentId,
            KEY_CLOUD_PROJECT_ID to cloudProjectId
        )
    }
}
