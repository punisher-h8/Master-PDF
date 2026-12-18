package com.example.cloud

import android.net.Uri
import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageMetadata
import com.google.firebase.storage.storage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import java.io.File

private const val TAG = "CloudFileStorage"
private const val DOCUMENT_FILE_NAME = "document.pdf"
private val PROJECT_ID_REGEX = Regex("^[a-zA-Z0-9_\\-]{1,128}$")

/**
 * Uploads/downloads the actual PDF binary for a cloud-synced project to Firebase Storage so
 * restoring a project on another device recovers the real document, not just its metadata.
 * Mirrors the ownership layout enforced by storage.rules: users/{userId}/projects/{projectId}/document.pdf
 */
class CloudFileStorage(
    private val storage: FirebaseStorage = Firebase.storage
) {

    private fun projectFileRef(userId: String, projectId: String) =
        storage.reference.child("users/$userId/projects/$projectId/$DOCUMENT_FILE_NAME")

    suspend fun uploadProjectFile(userId: String, projectId: String, localFile: File): Result<Unit> {
        if (!PROJECT_ID_REGEX.matches(projectId)) {
            return Result.failure(IllegalArgumentException("Invalid cloud project id."))
        }
        if (!localFile.exists() || localFile.length() <= 0L) {
            return Result.failure(IllegalStateException("Local PDF file is missing or empty."))
        }
        return try {
            val metadata = StorageMetadata.Builder().setContentType("application/pdf").build()
            projectFileRef(userId, projectId).putFile(Uri.fromFile(localFile), metadata).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Failed to upload project file for $projectId", e)
            Result.failure(e)
        }
    }

    suspend fun downloadProjectFile(userId: String, projectId: String, destFile: File): Result<File> {
        if (!PROJECT_ID_REGEX.matches(projectId)) {
            return Result.failure(IllegalArgumentException("Invalid cloud project id."))
        }
        return try {
            destFile.parentFile?.let { parent -> if (!parent.exists()) parent.mkdirs() }
            projectFileRef(userId, projectId).getFile(destFile).await()
            if (!destFile.exists() || destFile.length() <= 0L) {
                runCatching { destFile.delete() }
                Result.failure(IllegalStateException("Downloaded PDF file is empty."))
            } else {
                Result.success(destFile)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            runCatching { destFile.delete() }
            Log.w(TAG, "Failed to download project file for $projectId", e)
            Result.failure(e)
        }
    }

    suspend fun deleteProjectFile(userId: String, projectId: String): Result<Unit> {
        if (!PROJECT_ID_REGEX.matches(projectId)) {
            return Result.failure(IllegalArgumentException("Invalid cloud project id."))
        }
        return try {
            projectFileRef(userId, projectId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Missing object on delete is not an error worth surfacing.
            Log.w(TAG, "Failed to delete project file for $projectId", e)
            Result.failure(e)
        }
    }
}
