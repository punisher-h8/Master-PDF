package com.example.cloud

import android.content.Context
import com.example.R
import com.example.data.AppearanceSettings
import com.example.data.InkStroke
import com.example.data.PageSizePreset
import com.example.data.PaperStyle
import com.example.data.PdfSourceType
import com.example.data.StrokeSerializer
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.io.IOException
import java.util.UUID

class CloudSyncRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireMatchingUid(expectedUid: String): String {
        val uid = auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
        check(uid == expectedUid) { "Authenticated user mismatch." }
        return uid
    }

    fun observeProfile(userId: String): Flow<UserProfile?> = flow {
        require(userId.isNotBlank()) { "User ID must not be blank" }
        val docRef = db.collection("users").document(userId)
        emitAll(
            docRef.snapshots()
                .map { snap ->
                    if (snap.exists()) {
                        snap.toObject(UserProfile::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    } else null
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val toLog = firestoreError ?: (error as? Exception)
                    if (toLog != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(toLog, OperationType.GET, docRef.path)
                    }
                    throw error
                }
        )
    }

    suspend fun upsertProfile(
        userId: String,
        displayName: String,
        email: String?,
        settings: AppearanceSettings
    ): Result<Unit> {
        val path = "users/$userId"
        return try {
            val uid = requireMatchingUid(userId)
            val safeName = displayName.trim().ifBlank { "Master PDF User" }.take(80)
            val safeEmail = email?.trim()?.take(160)?.takeIf { it.isNotEmpty() }
            val docRef = db.collection("users").document(uid)
            val existingSnap = docRef.get().await()
            if (existingSnap.exists()) {
                val updateMap = buildMap<String, Any> {
                    put("displayName", safeName)
                    if (safeEmail != null) put("email", safeEmail)
                    put("language", settings.language.name)
                    put("themeMode", settings.themeMode.name)
                    put("stylePalette", settings.stylePalette.name)
                    put("updatedAt", FieldValue.serverTimestamp())
                }
                docRef.update(updateMap).await()
            } else {
                val createMap = buildMap<String, Any> {
                    put("userId", uid)
                    put("displayName", safeName)
                    if (safeEmail != null) put("email", safeEmail)
                    put("language", settings.language.name)
                    put("themeMode", settings.themeMode.name)
                    put("stylePalette", settings.stylePalette.name)
                    put("createdAt", FieldValue.serverTimestamp())
                    put("updatedAt", FieldValue.serverTimestamp())
                }
                docRef.set(createMap).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    fun observeProjects(userId: String): Flow<List<CloudPdfProject>> = flow {
        require(userId.isNotBlank()) { "User ID must not be blank" }
        val colRef = db.collection("users").document(userId).collection("projects")
        emitAll(
            colRef.snapshots()
                .map { snapshot ->
                    snapshot.toObjects(CloudPdfProject::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedByDescending { it.updatedAt?.seconds ?: it.createdAt?.seconds ?: 0L }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val toLog = firestoreError ?: (error as? Exception)
                    if (toLog != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(toLog, OperationType.LIST, colRef.path)
                    }
                    throw error
                }
        )
    }

    suspend fun upsertProject(
        userId: String,
        existingProjectId: String?,
        title: String,
        subtitle: String? = null,
        sourceType: PdfSourceType,
        pageCount: Int,
        lastReadPage: Int = 0,
        favorite: Boolean = false,
        paperStyle: PaperStyle? = null,
        pageSize: PageSizePreset? = null,
        editableBody: String? = null,
        watermarkText: String? = null,
        localFileName: String? = null,
        fileSizeBytes: Long = 0L
    ): Result<String> {
        val projectId = existingProjectId?.takeIf { it.matches(Regex("^[a-zA-Z0-9_\\-]{1,128}$")) }
            ?: "proj_${UUID.randomUUID().toString().replace("-", "")}"
        val path = "users/$userId/projects/$projectId"
        return try {
            val uid = requireMatchingUid(userId)
            val safeTitle = title.trim().ifBlank { "Untitled PDF" }.take(140)
            val safeSubtitle = subtitle?.trim()?.take(200)?.takeIf { it.isNotEmpty() }
            val safeBody = editableBody?.take(120000)?.takeIf { it.isNotEmpty() }
            val safeWatermark = watermarkText?.trim()?.take(100)?.takeIf { it.isNotEmpty() }
            val safeLocalFile = localFileName?.trim()?.take(260)?.takeIf { it.isNotEmpty() }
            val safePages = pageCount.coerceIn(1, 10000).toLong()
            val safeReadPage = lastReadPage.coerceIn(0, 10000).toLong()
            val safeBytes = fileSizeBytes.coerceIn(0L, 2_000_000_000L)

            val docRef = db.collection("users").document(uid).collection("projects").document(projectId)
            val snap = docRef.get().await()
            if (snap.exists()) {
                val updateMap = buildMap<String, Any> {
                    put("title", safeTitle)
                    if (safeSubtitle != null) put("subtitle", safeSubtitle)
                    put("sourceType", sourceType.name)
                    put("pageCount", safePages)
                    put("lastReadPage", safeReadPage)
                    put("favorite", favorite)
                    if (paperStyle != null) put("paperStyle", paperStyle.name)
                    if (pageSize != null) put("pageSize", pageSize.name)
                    if (safeBody != null) put("editableBody", safeBody)
                    if (safeWatermark != null) put("watermarkText", safeWatermark)
                    if (safeLocalFile != null) put("localFileName", safeLocalFile)
                    put("fileSizeBytes", safeBytes)
                    put("updatedAt", FieldValue.serverTimestamp())
                }
                docRef.update(updateMap).await()
            } else {
                val createMap = buildMap<String, Any> {
                    put("userId", uid)
                    put("title", safeTitle)
                    if (safeSubtitle != null) put("subtitle", safeSubtitle)
                    put("sourceType", sourceType.name)
                    put("pageCount", safePages)
                    put("lastReadPage", safeReadPage)
                    put("favorite", favorite)
                    if (paperStyle != null) put("paperStyle", paperStyle.name)
                    if (pageSize != null) put("pageSize", pageSize.name)
                    if (safeBody != null) put("editableBody", safeBody)
                    if (safeWatermark != null) put("watermarkText", safeWatermark)
                    if (safeLocalFile != null) put("localFileName", safeLocalFile)
                    put("fileSizeBytes", safeBytes)
                    put("createdAt", FieldValue.serverTimestamp())
                    put("updatedAt", FieldValue.serverTimestamp())
                }
                docRef.set(createMap).await()
            }
            Result.success(projectId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun updateProjectFavorite(userId: String, projectId: String, favorite: Boolean): Result<Unit> {
        val path = "users/$userId/projects/$projectId"
        return try {
            val uid = requireMatchingUid(userId)
            db.collection("users").document(uid).collection("projects").document(projectId)
                .update(
                    mapOf(
                        "favorite" to favorite,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateProjectTitle(userId: String, projectId: String, title: String): Result<Unit> {
        val path = "users/$userId/projects/$projectId"
        return try {
            val uid = requireMatchingUid(userId)
            val safeTitle = title.trim().ifBlank { return Result.success(Unit) }.take(140)
            db.collection("users").document(uid).collection("projects").document(projectId)
                .update(
                    mapOf(
                        "title" to safeTitle,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateProjectProgress(userId: String, projectId: String, lastReadPage: Int): Result<Unit> {
        val path = "users/$userId/projects/$projectId"
        return try {
            val uid = requireMatchingUid(userId)
            db.collection("users").document(uid).collection("projects").document(projectId)
                .update(
                    mapOf(
                        "lastReadPage" to lastReadPage.coerceIn(0, 10000).toLong(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateProjectAnnotations(
        userId: String,
        projectId: String,
        strokesByPage: Map<Int, List<InkStroke>>
    ): Result<Unit> {
        val path = "users/$userId/projects/$projectId"
        return try {
            val uid = requireMatchingUid(userId)
            val packed = strokesByPage.entries
                .filter { it.value.isNotEmpty() }
                .sortedBy { it.key }
                .joinToString(separator = "\n") { (pageIdx, strokes) ->
                    "$pageIdx::${StrokeSerializer.serialize(strokes)}"
                }
                .take(150000)
            db.collection("users").document(uid).collection("projects").document(projectId)
                .update(
                    mapOf(
                        "annotationsSummary" to packed,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    /** Whether the user has this project. Throws an IOException if that cannot be told right now. */
    suspend fun hasProject(userId: String, projectId: String): Boolean = try {
        db.collection("users").document(requireMatchingUid(userId)).collection("projects").document(projectId)
            .get().await().exists()
    } catch (e: FirebaseFirestoreException) {
        // The message could name the user.
        throw IOException("Firestore: ${e.code}")
    } catch (e: IllegalStateException) {
        throw IOException("No longer signed in")
    }

    suspend fun deleteProject(userId: String, projectId: String): Result<Unit> {
        val path = "users/$userId/projects/$projectId"
        return try {
            val uid = requireMatchingUid(userId)
            db.collection("users").document(uid).collection("projects").document(projectId)
                .delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    fun observeBookmarks(userId: String): Flow<List<CloudBookmark>> = flow {
        require(userId.isNotBlank()) { "User ID must not be blank" }
        val colRef = db.collection("users").document(userId).collection("bookmarks")
        emitAll(
            colRef.snapshots()
                .map { snapshot ->
                    snapshot.toObjects(CloudBookmark::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedByDescending { it.updatedAt?.seconds ?: it.createdAt?.seconds ?: 0L }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val toLog = firestoreError ?: (error as? Exception)
                    if (toLog != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(toLog, OperationType.LIST, colRef.path)
                    }
                    throw error
                }
        )
    }

    suspend fun upsertBookmark(
        userId: String,
        projectId: String,
        projectTitle: String,
        pageIndex: Int,
        totalPages: Int,
        label: String,
        note: String
    ): Result<String> {
        val safeProjId = projectId.takeIf { it.matches(Regex("^[a-zA-Z0-9_\\-]{1,128}$")) } ?: "local_doc"
        val bookmarkId = "bm_${safeProjId}_p$pageIndex".take(128)
        val path = "users/$userId/bookmarks/$bookmarkId"
        return try {
            val uid = requireMatchingUid(userId)
            val safeTitle = projectTitle.trim().ifBlank { "PDF" }.take(140)
            val safeLabel = label.trim().ifBlank { "Page ${pageIndex + 1}" }.take(140)
            val safeNote = note.trim().take(1000).takeIf { it.isNotEmpty() }
            val docRef = db.collection("users").document(uid).collection("bookmarks").document(bookmarkId)
            val snap = docRef.get().await()
            if (snap.exists()) {
                val updateMap = buildMap<String, Any> {
                    put("projectTitle", safeTitle)
                    put("pageIndex", pageIndex.coerceIn(0, 10000).toLong())
                    put("totalPages", totalPages.coerceIn(1, 10000).toLong())
                    put("label", safeLabel)
                    if (safeNote != null) put("note", safeNote)
                    put("updatedAt", FieldValue.serverTimestamp())
                }
                docRef.update(updateMap).await()
            } else {
                val createMap = buildMap<String, Any> {
                    put("userId", uid)
                    put("projectId", safeProjId)
                    put("projectTitle", safeTitle)
                    put("pageIndex", pageIndex.coerceIn(0, 10000).toLong())
                    put("totalPages", totalPages.coerceIn(1, 10000).toLong())
                    put("label", safeLabel)
                    if (safeNote != null) put("note", safeNote)
                    put("createdAt", FieldValue.serverTimestamp())
                    put("updatedAt", FieldValue.serverTimestamp())
                }
                docRef.set(createMap).await()
            }
            Result.success(bookmarkId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteBookmark(userId: String, bookmarkId: String): Result<Unit> {
        val path = "users/$userId/bookmarks/$bookmarkId"
        return try {
            val uid = requireMatchingUid(userId)
            db.collection("users").document(uid).collection("bookmarks").document(bookmarkId)
                .delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }
}
