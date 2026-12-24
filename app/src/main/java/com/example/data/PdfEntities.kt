package com.example.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "pdf_folders")
data class PdfFolderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val colorArgb: Int = 0xFFB83B32.toInt(),
    val createdAt: Long = System.currentTimeMillis(),
    val parentFolderId: Long? = null
)

@Entity(tableName = "saved_signatures")
data class SavedSignatureEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val strokesPayload: String,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "pdf_documents")
data class PdfDocumentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val uriString: String,
    val isLocalFile: Boolean,
    val fileSizeBytes: Long,
    val pageCount: Int,
    val lastReadPage: Int = 0,
    val isFavorite: Boolean = false,
    val sourceType: String = PdfSourceType.IMPORTED.name,
    val thumbnailPath: String? = null,
    val cloudProjectId: String? = null,
    val editableBody: String? = null,
    val subtitle: String? = null,
    val folderId: Long? = null,
    val tags: String = "",
    val isLocked: Boolean = false,
    val lockHash: String? = null,
    val protectedExportPath: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val lastOpenedAt: Long = System.currentTimeMillis(),
    val reminderAt: Long? = null
) {
    fun sourceEnum(): PdfSourceType =
        PdfSourceType.entries.firstOrNull { it.name == sourceType } ?: PdfSourceType.IMPORTED

    fun tagList(): List<String> = tags
        .split(",")
        .map { it.trim() }
        .filter { it.isNotEmpty() }
}

@Entity(
    tableName = "pdf_bookmarks",
    foreignKeys = [
        ForeignKey(
            entity = PdfDocumentEntity::class,
            parentColumns = ["id"],
            childColumns = ["documentId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("documentId")]
)
data class PdfBookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val documentId: Long,
    val pageIndex: Int,
    val label: String,
    val note: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "pdf_annotations",
    primaryKeys = ["documentId", "pageIndex"],
    foreignKeys = [
        ForeignKey(
            entity = PdfDocumentEntity::class,
            parentColumns = ["id"],
            childColumns = ["documentId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("documentId")]
)
data class PdfAnnotationEntity(
    val documentId: Long,
    val pageIndex: Int,
    val strokesPayload: String,
    val updatedAt: Long = System.currentTimeMillis()
)

/** Which page of a document was annotated and when, without the strokes themselves. */
data class AnnotationStamp(val documentId: Long, val pageIndex: Int, val updatedAt: Long)
