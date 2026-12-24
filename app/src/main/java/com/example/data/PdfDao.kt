package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface PdfDao {

    @Query("SELECT * FROM pdf_documents ORDER BY lastOpenedAt DESC")
    fun observeAllDocuments(): Flow<List<PdfDocumentEntity>>

    @Query("SELECT * FROM pdf_documents WHERE id = :id LIMIT 1")
    fun observeDocumentById(id: Long): Flow<PdfDocumentEntity?>

    @Query("SELECT * FROM pdf_documents WHERE id = :id LIMIT 1")
    suspend fun getDocumentById(id: Long): PdfDocumentEntity?

    @Query("SELECT * FROM pdf_documents WHERE cloudProjectId = :cloudProjectId LIMIT 1")
    suspend fun getDocumentByCloudId(cloudProjectId: String): PdfDocumentEntity?

    /** All of them: rewriting a draft makes a second document of its project. The latest comes first. */
    @Query("SELECT * FROM pdf_documents WHERE cloudProjectId = :cloudProjectId ORDER BY id DESC")
    suspend fun getDocumentsByCloudId(cloudProjectId: String): List<PdfDocumentEntity>

    @Query("SELECT * FROM pdf_documents WHERE uriString = :uriString LIMIT 1")
    suspend fun getDocumentByUri(uriString: String): PdfDocumentEntity?

    @Query("SELECT * FROM pdf_documents WHERE isLocalFile = 1")
    suspend fun getLocalDocuments(): List<PdfDocumentEntity>

    @Query("SELECT COUNT(*) FROM pdf_documents")
    suspend fun getDocumentCount(): Int

    @Query("SELECT * FROM pdf_documents ORDER BY lastOpenedAt DESC LIMIT 1")
    suspend fun getMostRecentlyOpenedDocument(): PdfDocumentEntity?

    @Query("UPDATE pdf_documents SET reminderAt = :reminderAt WHERE id = :id")
    suspend fun setReminder(id: Long, reminderAt: Long?)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDocument(doc: PdfDocumentEntity): Long

    @Query("UPDATE pdf_documents SET lastReadPage = :page, lastOpenedAt = :timestamp WHERE id = :id")
    suspend fun updateReadingProgress(id: Long, page: Int, timestamp: Long = System.currentTimeMillis())

    @Query("UPDATE pdf_documents SET isFavorite = :favorite WHERE id = :id")
    suspend fun updateFavorite(id: Long, favorite: Boolean)

    @Query("UPDATE pdf_documents SET title = :title WHERE id = :id")
    suspend fun updateTitle(id: Long, title: String)

    @Query("UPDATE pdf_documents SET fileSizeBytes = :size, pageCount = :pages, thumbnailPath = :thumb WHERE id = :id")
    suspend fun updateFileInfo(id: Long, size: Long, pages: Int, thumb: String?)

    @Query("UPDATE pdf_documents SET editableBody = :text WHERE id = :id")
    suspend fun updateEditableBody(id: Long, text: String)

    @Query("UPDATE pdf_documents SET cloudProjectId = :cloudProjectId WHERE id = :id")
    suspend fun updateCloudProjectId(id: Long, cloudProjectId: String)

    @Query("UPDATE pdf_documents SET folderId = :folderId WHERE id = :id")
    suspend fun updateDocumentFolder(id: Long, folderId: Long?)

    @Query("UPDATE pdf_documents SET tags = :tags WHERE id = :id")
    suspend fun updateDocumentTags(id: Long, tags: String)

    @Query(
        "UPDATE pdf_documents SET isLocked = :isLocked, lockHash = :lockHash, protectedExportPath = :protectedExportPath WHERE id = :id"
    )
    suspend fun updateDocumentLock(
        id: Long,
        isLocked: Boolean,
        lockHash: String?,
        protectedExportPath: String?
    )

    @Query("UPDATE pdf_documents SET folderId = NULL WHERE folderId = :folderId")
    suspend fun clearFolderFromDocuments(folderId: Long)

    @Query("DELETE FROM pdf_documents WHERE id = :id")
    suspend fun deleteDocumentById(id: Long)

    // Folders
    @Query("SELECT * FROM pdf_folders ORDER BY createdAt ASC")
    fun observeAllFolders(): Flow<List<PdfFolderEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFolder(folder: PdfFolderEntity): Long

    @Query("DELETE FROM pdf_folders WHERE id = :folderId")
    suspend fun deleteFolderById(folderId: Long)

    @Query("UPDATE pdf_folders SET parentFolderId = NULL WHERE parentFolderId = :folderId")
    suspend fun promoteChildFolders(folderId: Long)

    // Saved Signatures
    @Query("SELECT * FROM saved_signatures ORDER BY createdAt DESC")
    fun observeAllSignatures(): Flow<List<SavedSignatureEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSignature(signature: SavedSignatureEntity): Long

    @Query("DELETE FROM saved_signatures WHERE id = :signatureId")
    suspend fun deleteSignatureById(signatureId: Long)

    // Bookmarks
    @Query(
        """
        SELECT b.id AS bookmarkId,
               b.documentId AS documentId,
               d.title AS documentTitle,
               b.pageIndex AS pageIndex,
               d.pageCount AS totalPages,
               b.label AS label,
               b.note AS note,
               b.createdAt AS createdAt
        FROM pdf_bookmarks b
        INNER JOIN pdf_documents d ON b.documentId = d.id
        ORDER BY b.createdAt DESC
        """
    )
    fun observeAllBookmarksWithDocuments(): Flow<List<BookmarkWithDocument>>

    @Query("SELECT * FROM pdf_bookmarks WHERE documentId = :documentId ORDER BY pageIndex ASC")
    fun observeBookmarksForDocument(documentId: Long): Flow<List<PdfBookmarkEntity>>

    @Query("SELECT * FROM pdf_bookmarks WHERE documentId = :documentId AND pageIndex = :pageIndex LIMIT 1")
    suspend fun getBookmarkForPage(documentId: Long, pageIndex: Int): PdfBookmarkEntity?

    @Query("SELECT * FROM pdf_bookmarks WHERE id = :bookmarkId LIMIT 1")
    suspend fun getBookmarkById(bookmarkId: Long): PdfBookmarkEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBookmark(bookmark: PdfBookmarkEntity): Long

    @Query("DELETE FROM pdf_bookmarks WHERE id = :bookmarkId")
    suspend fun deleteBookmarkById(bookmarkId: Long)

    // Annotations
    @Query("SELECT * FROM pdf_annotations WHERE documentId = :documentId")
    fun observeAnnotationsForDocument(documentId: Long): Flow<List<PdfAnnotationEntity>>

    @Query("SELECT * FROM pdf_annotations WHERE documentId = :documentId")
    suspend fun getAnnotationsForDocument(documentId: Long): List<PdfAnnotationEntity>

    @Query("SELECT documentId, pageIndex, updatedAt FROM pdf_annotations")
    suspend fun getAnnotationStamps(): List<AnnotationStamp>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAnnotation(annotation: PdfAnnotationEntity)

    @Query("DELETE FROM pdf_annotations WHERE documentId = :documentId AND pageIndex = :pageIndex")
    suspend fun deleteAnnotationForPage(documentId: Long, pageIndex: Int)
}
