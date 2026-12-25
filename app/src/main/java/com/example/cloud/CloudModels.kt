package com.example.cloud

import androidx.annotation.Keep
import com.example.data.AppLanguage
import com.example.data.AppStylePalette
import com.example.data.PageSizePreset
import com.example.data.PaperStyle
import com.example.data.PdfSourceType
import com.example.data.ThemeMode
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class UserProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val email: String? = null,
    val language: String = AppLanguage.AR.name,
    val themeMode: String = ThemeMode.SYSTEM.name,
    val stylePalette: String = AppStylePalette.CRIMSON_EDITORIAL.name,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun languageEnum(): AppLanguage =
        AppLanguage.entries.firstOrNull { it.name == language } ?: AppLanguage.AR

    fun themeModeEnum(): ThemeMode =
        ThemeMode.entries.firstOrNull { it.name == themeMode } ?: ThemeMode.SYSTEM

    fun stylePaletteEnum(): AppStylePalette =
        AppStylePalette.entries.firstOrNull { it.name == stylePalette } ?: AppStylePalette.CRIMSON_EDITORIAL
}

@Keep
@IgnoreExtraProperties
data class CloudPdfProject(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val subtitle: String? = null,
    val sourceType: String = PdfSourceType.CREATED.name,
    val pageCount: Long = 1L,
    val lastReadPage: Long = 0L,
    val favorite: Boolean = false,
    val paperStyle: String? = null,
    val pageSize: String? = null,
    val editableBody: String? = null,
    val watermarkText: String? = null,
    val annotationsSummary: String? = null,
    val localFileName: String? = null,
    val fileSizeBytes: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun sourceEnum(): PdfSourceType =
        PdfSourceType.entries.firstOrNull { it.name == sourceType } ?: PdfSourceType.CREATED

    fun paperStyleEnum(): PaperStyle =
        PaperStyle.entries.firstOrNull { it.name == paperStyle } ?: PaperStyle.EDITORIAL_CLASSIC

    fun pageSizeEnum(): PageSizePreset =
        PageSizePreset.entries.firstOrNull { it.name == pageSize } ?: PageSizePreset.A4
}

@Keep
@IgnoreExtraProperties
data class CloudBookmark(
    @DocumentId val id: String = "",
    val userId: String = "",
    val projectId: String = "",
    val projectTitle: String = "",
    val pageIndex: Long = 0L,
    val totalPages: Long = 1L,
    val label: String = "",
    val note: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

/**
 * The user's cloud projects. Only a list that Firestore's server has [confirmed] says that a project does not
 * exist: one from the cache may lack some.
 */
data class CloudProjectList(val projects: List<CloudPdfProject>, val confirmed: Boolean)
