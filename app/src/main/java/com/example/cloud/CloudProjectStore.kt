package com.example.cloud

import com.example.data.InkStroke
import com.example.data.PageSizePreset
import com.example.data.PaperStyle
import com.example.data.PdfDocumentEntity
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import java.io.File
import java.io.IOException

/** The cloud does not take this document, and trying again would not help. */
class CloudRefusedException : Exception("Refused by the cloud")

/** The cloud could not be reached. Kept apart from a network error of Drive, which is asked separately. */
class CloudUnreachableException : IOException("The cloud cannot be reached")

/** The user's cloud projects. Everything throws an IOException if the cloud cannot be reached. */
interface CloudProjectStore {
    /** What the project was made as, a name of `PdfSourceType`. Null if the user has no such project. */
    suspend fun sourceTypeOf(uid: String, projectId: String): String?

    /** The same as this phone last saw it, without asking the cloud. Null says nothing: it may still exist. */
    suspend fun rememberedSourceTypeOf(uid: String, projectId: String): String?

    /** Creates or updates the project of [doc]. Throws [CloudRefusedException] if that is not accepted. */
    suspend fun save(
        uid: String,
        projectId: String,
        doc: PdfDocumentEntity,
        paperStyle: PaperStyle? = null,
        pageSize: PageSizePreset? = null,
        watermarkText: String? = null
    )

    suspend fun saveAnnotations(uid: String, projectId: String, strokes: Map<Int, List<InkStroke>>)

    suspend fun delete(uid: String, projectId: String)
}

class FirestoreProjectStore(private val repository: CloudSyncRepository) : CloudProjectStore {
    override suspend fun sourceTypeOf(uid: String, projectId: String): String? =
        limited { repository.sourceTypeOf(uid, projectId) }

    override suspend fun rememberedSourceTypeOf(uid: String, projectId: String): String? = try {
        limited { repository.sourceTypeOf(uid, projectId, Source.CACHE) }
    } catch (e: IOException) {
        null
    } catch (e: CloudRefusedException) {
        null
    }

    override suspend fun save(
        uid: String,
        projectId: String,
        doc: PdfDocumentEntity,
        paperStyle: PaperStyle?,
        pageSize: PageSizePreset?,
        watermarkText: String?
    ) {
        limited {
            repository.upsertProject(
                userId = uid,
                existingProjectId = projectId,
                title = doc.title,
                subtitle = doc.subtitle,
                sourceType = doc.sourceEnum(),
                pageCount = doc.pageCount,
                lastReadPage = doc.lastReadPage,
                favorite = doc.isFavorite,
                paperStyle = paperStyle,
                pageSize = pageSize,
                editableBody = doc.editableBody,
                watermarkText = watermarkText,
                localFileName = File(doc.uriString).name,
                fileSizeBytes = doc.fileSizeBytes
            ).getOrThrow()
        }
    }

    override suspend fun saveAnnotations(uid: String, projectId: String, strokes: Map<Int, List<InkStroke>>) {
        limited { repository.updateProjectAnnotations(uid, projectId, strokes).getOrThrow() }
    }

    override suspend fun delete(uid: String, projectId: String) {
        limited { repository.deleteProject(uid, projectId).getOrThrow() }
    }

    // Offline, Firestore can wait for the connection without an end.
    private suspend fun <T> limited(action: suspend () -> T): T = try {
        withTimeout(TIMEOUT_MS) { action() }
    } catch (e: TimeoutCancellationException) {
        throw IOException("Firestore did not answer")
    } catch (e: CancellationException) {
        throw e
    } catch (e: FirebaseFirestoreException) {
        throw firestoreFailure(e.code)
    } catch (e: IllegalStateException) {
        throw IOException("No longer signed in")
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
    }
}

// The message of the original could name the user.
internal fun firestoreFailure(code: FirebaseFirestoreException.Code): Exception = when (code) {
    FirebaseFirestoreException.Code.PERMISSION_DENIED,
    FirebaseFirestoreException.Code.INVALID_ARGUMENT,
    FirebaseFirestoreException.Code.FAILED_PRECONDITION,
    FirebaseFirestoreException.Code.OUT_OF_RANGE -> CloudRefusedException()
    else -> IOException("Firestore: $code")
}
