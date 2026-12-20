package com.example.ui

import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.cloud.CloudBookmark
import com.example.cloud.CloudFileStorage
import com.example.cloud.CloudPdfProject
import com.example.cloud.CloudSyncRepository
import com.example.data.AiProvider
import com.example.data.AppLanguage
import com.example.data.BatchOperation
import com.example.data.AppPreferencesRepository
import com.example.data.AppStylePalette
import com.example.data.AppearanceSettings
import com.example.data.BookmarkWithDocument
import com.example.data.CompressionLevel
import com.example.data.EditablePageSpec
import com.example.data.ExportImageFormat
import com.example.data.ImageFitMode
import com.example.data.InkStroke
import com.example.data.LibraryFilter
import com.example.data.PageSizePreset
import com.example.data.PaperStyle
import com.example.data.PdfAnnotationEntity
import com.example.data.PdfBookmarkEntity
import com.example.data.PdfDocumentEntity
import com.example.data.PdfFolderEntity
import com.example.data.PdfRepository
import com.example.pdf.PdfDiffLine
import com.example.pdf.PdfFormField
import com.example.data.PdfSourceType
import com.example.data.SavedSignatureEntity
import com.example.data.ScanOutputFormat
import com.example.data.ScanShare
import com.example.data.ScannedPageItem
import com.example.data.SignatureStampRequest
import com.example.data.StrokeSerializer
import com.example.data.ThemeMode
import com.example.data.formatFileSize
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

sealed interface CloudUiState<out T> {
    data object SignedOut : CloudUiState<Nothing>
    data object Loading : CloudUiState<Nothing>
    data class Success<T>(val data: T) : CloudUiState<T>
    data class Error(val message: String) : CloudUiState<Nothing>
}

data class LibraryUiState(
    val documents: List<PdfDocumentEntity> = emptyList(),
    val folders: List<PdfFolderEntity> = emptyList(),
    val selectedFolderId: Long? = null,
    val totalDocumentCount: Int = 0,
    val totalPageCount: Int = 0,
    val searchQuery: String = "",
    val activeFilter: LibraryFilter = LibraryFilter.ALL,
    val isGridLayout: Boolean = true,
    val isBusy: Boolean = false
)

// Fixed watermark style for the batch tool, matching the single-document watermark tool's default.
private val BATCH_WATERMARK_COLOR_ARGB = 0xFFC23A2B.toInt()
private const val BATCH_WATERMARK_OPACITY = 0.24f

class FolioViewModel(
    private val repository: PdfRepository,
    private val cloudRepository: CloudSyncRepository,
    private val preferencesRepository: AppPreferencesRepository,
    val currentUserId: String?,
    val userDisplayName: String?,
    val userEmail: String?
) : ViewModel() {

    val isSignedIn: Boolean
        get() = !currentUserId.isNullOrBlank()

    private val cloudFileStorage = CloudFileStorage()

    private val _searchQuery = MutableStateFlow("")
    private val _activeFilter = MutableStateFlow(LibraryFilter.ALL)
    private val _selectedFolderId = MutableStateFlow<Long?>(null)
    private val _isGridLayout = MutableStateFlow(true)
    private val _isBusy = MutableStateFlow(false)
    private val _snackbarMessage = MutableStateFlow<String?>(null)

    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    val appearanceSettings: StateFlow<AppearanceSettings> = preferencesRepository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), AppearanceSettings())

    val allDocuments: StateFlow<List<PdfDocumentEntity>> = repository.allDocuments
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val allFolders: StateFlow<List<PdfFolderEntity>> = repository.allFolders
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val savedSignatures: StateFlow<List<SavedSignatureEntity>> = repository.allSignatures
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val bookmarks: StateFlow<List<BookmarkWithDocument>> = repository.allBookmarks
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    // Two-tier Flow error unwrapping for Cloud Projects — strictly gated behind signed-in UID
    val cloudProjectsState: StateFlow<CloudUiState<List<CloudPdfProject>>> =
        if (currentUserId.isNullOrBlank()) {
            MutableStateFlow<CloudUiState<List<CloudPdfProject>>>(CloudUiState.SignedOut).asStateFlow()
        } else {
            cloudRepository.observeProjects(currentUserId)
                .map<List<CloudPdfProject>, CloudUiState<List<CloudPdfProject>>> { CloudUiState.Success(it) }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val rootError = firestoreError ?: error
                    Log.w("FolioVM", "Error observing cloud projects", rootError)
                    emit(CloudUiState.Error(rootError.message ?: "Cloud sync paused"))
                }
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), CloudUiState.Loading)
        }

    val cloudBookmarksState: StateFlow<CloudUiState<List<CloudBookmark>>> =
        if (currentUserId.isNullOrBlank()) {
            MutableStateFlow<CloudUiState<List<CloudBookmark>>>(CloudUiState.SignedOut).asStateFlow()
        } else {
            cloudRepository.observeBookmarks(currentUserId)
                .map<List<CloudBookmark>, CloudUiState<List<CloudBookmark>>> { CloudUiState.Success(it) }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val rootError = firestoreError ?: error
                    Log.w("FolioVM", "Error observing cloud bookmarks", rootError)
                    emit(CloudUiState.Error(rootError.message ?: "Could not load cloud bookmarks"))
                }
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), CloudUiState.Loading)
        }

    private val libraryFilterPair = combine(_searchQuery, _activeFilter, _selectedFolderId) { q, f, folderId ->
        Triple(q, f, folderId)
    }

    val libraryUiState: StateFlow<LibraryUiState> = combine(
        repository.allDocuments,
        repository.allFolders,
        libraryFilterPair,
        _isGridLayout,
        _isBusy
    ) { docs, folders, (query, filter, folderId), grid, busy ->
        val trimmedQuery = query.trim()
        val filtered = docs.filter { doc ->
            val matchesFolder = folderId == null || doc.folderId == folderId
            val matchesFilter = when (filter) {
                LibraryFilter.ALL -> true
                LibraryFilter.FAVORITES -> doc.isFavorite
                LibraryFilter.CREATED -> doc.sourceEnum() in setOf(
                    PdfSourceType.CREATED,
                    PdfSourceType.SCANNED,
                    PdfSourceType.IMAGES,
                    PdfSourceType.MERGED,
                    PdfSourceType.EXTRACTED,
                    PdfSourceType.EDITED,
                    PdfSourceType.WATERMARKED,
                    PdfSourceType.N_UP
                )
                LibraryFilter.IMPORTED -> doc.sourceEnum() in setOf(
                    PdfSourceType.IMPORTED,
                    PdfSourceType.GUIDE
                )
            }
            val matchesQuery = trimmedQuery.isBlank() ||
                doc.title.contains(trimmedQuery, ignoreCase = true) ||
                doc.tags.contains(trimmedQuery, ignoreCase = true) ||
                doc.subtitle.orEmpty().contains(trimmedQuery, ignoreCase = true) ||
                // Full text is only available locally for text-based documents (Create PDF,
                // restored cloud projects, etc.) — scanned/imported PDFs have no extracted text
                // to search without running OCR, which is a separate, heavier feature.
                doc.editableBody.orEmpty().contains(trimmedQuery, ignoreCase = true)
            matchesFolder && matchesFilter && matchesQuery
        }
        LibraryUiState(
            documents = filtered,
            folders = folders,
            selectedFolderId = folderId,
            totalDocumentCount = docs.size,
            totalPageCount = docs.sumOf { it.pageCount },
            searchQuery = query,
            activeFilter = filter,
            isGridLayout = grid,
            isBusy = busy
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), LibraryUiState())

    init {
        viewModelScope.launch {
            val starter = repository.ensureStarterDocumentIfEmpty()
            if (starter != null && isSignedIn) {
                syncLocalDocToCloud(starter)
            }
        }
        val uid = currentUserId?.takeIf { it.isNotBlank() }
        if (uid != null) {
            viewModelScope.launch {
                cloudRepository.upsertProfile(
                    userId = uid,
                    displayName = userDisplayName ?: "Master PDF User",
                    email = userEmail,
                    settings = appearanceSettings.value
                )
            }
            // Automatically back up any local documents created while in Guest mode
            viewModelScope.launch {
                val unsynced = repository.allDocuments.first()
                    .filter { it.cloudProjectId.isNullOrBlank() }
                unsynced.forEach { doc ->
                    syncLocalDocToCloud(doc)
                }
            }
        }
    }

    private fun tr(en: String, ar: String): String =
        if (appearanceSettings.value.language == AppLanguage.AR) ar else en

    fun clearSnackbar() {
        _snackbarMessage.value = null
    }

    fun showMessage(msg: String) {
        _snackbarMessage.value = msg
    }

    fun setLanguage(language: AppLanguage) {
        viewModelScope.launch {
            preferencesRepository.setLanguage(language)
            val uid = currentUserId?.takeIf { it.isNotBlank() } ?: return@launch
            val updated = appearanceSettings.value.copy(language = language)
            cloudRepository.upsertProfile(uid, userDisplayName ?: "Master PDF User", userEmail, updated)
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch {
            preferencesRepository.setThemeMode(mode)
            val uid = currentUserId?.takeIf { it.isNotBlank() } ?: return@launch
            val updated = appearanceSettings.value.copy(themeMode = mode)
            cloudRepository.upsertProfile(uid, userDisplayName ?: "Master PDF User", userEmail, updated)
        }
    }

    fun setStylePalette(palette: AppStylePalette) {
        viewModelScope.launch {
            preferencesRepository.setStylePalette(palette)
            val uid = currentUserId?.takeIf { it.isNotBlank() } ?: return@launch
            val updated = appearanceSettings.value.copy(stylePalette = palette)
            cloudRepository.upsertProfile(uid, userDisplayName ?: "Master PDF User", userEmail, updated)
        }
    }

    fun setFontScale(scale: Float) {
        viewModelScope.launch {
            preferencesRepository.setFontScale(scale)
        }
    }

    fun adjustFontScale(delta: Float) {
        val next = (appearanceSettings.value.fontScale + delta).coerceIn(0.85f, 1.35f)
        setFontScale(next)
    }

    fun setSoundEffectsEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setSoundEffectsEnabled(enabled)
        }
    }

    fun setHapticFeedbackEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setHapticFeedbackEnabled(enabled)
        }
    }

    fun setTouchEffectsEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setTouchEffectsEnabled(enabled)
        }
    }

    fun setBiometricLockEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setBiometricLockEnabled(enabled)
        }
    }

    // AI provider & OpenAI key are local-only (never synced to the cloud profile).
    fun setAiProvider(provider: AiProvider) {
        viewModelScope.launch {
            preferencesRepository.setAiProvider(provider)
        }
    }

    fun setOpenAiApiKey(key: String) {
        viewModelScope.launch {
            preferencesRepository.setOpenAiApiKey(key)
        }
    }

    fun setGeminiApiKey(key: String) {
        viewModelScope.launch {
            preferencesRepository.setGeminiApiKey(key)
        }
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun selectFilter(filter: LibraryFilter) {
        _activeFilter.value = filter
    }

    fun selectFolder(folderId: Long?) {
        _selectedFolderId.value = folderId
    }

    fun toggleLayoutMode() {
        _isGridLayout.value = !_isGridLayout.value
    }

    fun createFolder(name: String, colorArgb: Int, parentFolderId: Long? = null) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            repository.createFolder(trimmed, colorArgb, parentFolderId)
            _snackbarMessage.value = trimmed
        }
    }

    fun deleteFolder(folderId: Long) {
        viewModelScope.launch {
            if (_selectedFolderId.value == folderId) {
                _selectedFolderId.value = null
            }
            repository.deleteFolder(folderId)
        }
    }

    fun updateDocumentFolderAndTags(docId: Long, folderId: Long?, tags: String) {
        viewModelScope.launch {
            repository.updateDocumentFolderAndTags(docId, folderId, tags)
        }
    }

    fun saveHandwrittenSignature(name: String, strokes: List<InkStroke>) {
        if (strokes.isEmpty()) return
        viewModelScope.launch {
            repository.saveSignature(name, strokes)
            _snackbarMessage.value = name.ifBlank { tr("Signature", "توقيع") }
        }
    }

    fun deleteSavedSignature(signatureId: Long) {
        viewModelScope.launch {
            repository.deleteSignature(signatureId)
        }
    }

    fun applySignaturePdf(
        title: String,
        sourceDoc: PdfDocumentEntity,
        request: SignatureStampRequest,
        onCreated: (Long) -> Unit
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.applySignatureAndStampsPdf(title, sourceDoc, request)
            result.onSuccess { doc ->
                syncLocalDocToCloud(doc)
                _isBusy.value = false
                _snackbarMessage.value = "${doc.title} (${doc.pageCount}p)"
                onCreated(doc.id)
            }.onFailure { err ->
                _isBusy.value = false
                _snackbarMessage.value = err.message ?: tr("Signature failed.", "تعذّر حفظ التوقيع.")
            }
        }
    }

    /**
     * Runs [operation] on every document in [documents] one after another, syncing each
     * success to the cloud like the single-document tools do, and reports how many of each
     * outcome there were via [onDone].
     */
    fun runBatchOperation(
        operation: BatchOperation,
        documents: List<PdfDocumentEntity>,
        compressionLevel: CompressionLevel,
        watermarkText: String,
        tagToAdd: String = "",
        renameFind: String = "",
        renameReplace: String = "",
        onDone: (successCount: Int, failureCount: Int) -> Unit
    ) {
        if (documents.isEmpty()) {
            onDone(0, 0)
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            var successCount = 0
            var failureCount = 0
            documents.forEach { doc ->
                when (operation) {
                    BatchOperation.COMPRESS -> {
                        repository.compressPdf("${doc.title} (Compressed)", doc, compressionLevel)
                            .onSuccess { created -> successCount++; syncLocalDocToCloud(created) }
                            .onFailure { failureCount++ }
                    }
                    BatchOperation.WATERMARK -> {
                        repository.applyWatermarkPdf(
                            title = "${doc.title} (Stamped)",
                            sourceDoc = doc,
                            watermarkText = watermarkText,
                            colorArgb = BATCH_WATERMARK_COLOR_ARGB,
                            opacity = BATCH_WATERMARK_OPACITY
                        ).onSuccess { created -> successCount++; syncLocalDocToCloud(created) }
                            .onFailure { failureCount++ }
                    }
                    BatchOperation.TAG -> {
                        val trimmedTag = tagToAdd.trim()
                        if (trimmedTag.isEmpty()) {
                            failureCount++
                        } else {
                            val mergedTags = (doc.tags.split(",").map { it.trim() }.filter { it.isNotEmpty() } + trimmedTag)
                                .distinct()
                                .joinToString(", ")
                            repository.updateDocumentFolderAndTags(doc.id, doc.folderId, mergedTags)
                            successCount++
                        }
                    }
                    BatchOperation.RENAME -> {
                        val newTitle = if (renameFind.isNotEmpty()) {
                            doc.title.replace(renameFind, renameReplace)
                        } else {
                            "${doc.title}$renameReplace"
                        }
                        if (newTitle.isBlank()) {
                            failureCount++
                        } else {
                            repository.renameDocument(doc.id, newTitle)
                            successCount++
                        }
                    }
                }
            }
            _isBusy.value = false
            onDone(successCount, failureCount)
        }
    }

    /** Loads [sourceDoc]'s fillable AcroForm fields; call from a Composable's LaunchedEffect. */
    suspend fun listFormFields(sourceDoc: PdfDocumentEntity): List<PdfFormField> =
        repository.listFormFields(sourceDoc)

    /** Compares two documents' text; call from a Composable's LaunchedEffect. */
    suspend fun compareDocuments(docA: PdfDocumentEntity, docB: PdfDocumentEntity): Result<List<PdfDiffLine>> =
        repository.compareDocuments(docA, docB)

    fun signPdfDigitally(sourceDoc: PdfDocumentEntity, signerName: String, reason: String) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.signPdfDigitally("${sourceDoc.title} (Signed)", sourceDoc, signerName, reason)
            _isBusy.value = false
            result.onSuccess { doc ->
                syncLocalDocToCloud(doc)
                _snackbarMessage.value = tr("Signed: ${doc.title}", "تم التوقيع: ${doc.title}")
            }.onFailure { err ->
                _snackbarMessage.value = err.message ?: tr("Could not sign this PDF.", "تعذّر توقيع هذا الملف.")
            }
        }
    }

    fun fillPdfForm(
        title: String,
        sourceDoc: PdfDocumentEntity,
        values: Map<String, String>,
        onCreated: (PdfDocumentEntity) -> Unit
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.fillPdfForm(title, sourceDoc, values)
            _isBusy.value = false
            result.onSuccess { doc ->
                syncLocalDocToCloud(doc)
                _snackbarMessage.value = doc.title
                onCreated(doc)
            }.onFailure { err ->
                _snackbarMessage.value = err.message ?: tr("Could not fill out this PDF form.", "تعذّر تعبئة نموذج هذا الملف.")
            }
        }
    }

    fun runOcr(doc: PdfDocumentEntity, language: AppLanguage) {
        viewModelScope.launch {
            _isBusy.value = true
            val charCount = if (language == AppLanguage.AR) {
                _snackbarMessage.value = tr("Scanning text — downloading language data on first use, this may take a moment...", "جارٍ مسح النص… قد يستغرق أول استخدام وقتًا لتنزيل بيانات اللغة.")
                repository.ocrDocumentArabic(doc)
            } else {
                repository.ocrDocument(doc)
            }
            _isBusy.value = false
            _snackbarMessage.value = if (charCount != null) {
                tr("OCR found $charCount characters of text — this document is now searchable by content.", "تم التعرف على $charCount حرفًا — أصبح البحث في محتوى هذا الملف ممكنًا.")
            } else if (language == AppLanguage.AR) {
                tr("OCR found no recognizable text, or the language data could not be downloaded. Check your connection and try again.", "لم يُعثر على نص واضح، أو تعذّر تنزيل بيانات اللغة. تحقق من الاتصال وحاول مجددًا.")
            } else {
                tr("OCR found no recognizable text in this document.", "لم يُعثر على نص واضح في هذا الملف.")
            }
        }
    }

    fun exportToWord(sourceDoc: PdfDocumentEntity, onReady: (Uri) -> Unit) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.exportToWord(sourceDoc)
            _isBusy.value = false
            result.onSuccess { uri -> onReady(uri) }
                .onFailure { err -> _snackbarMessage.value = err.message ?: tr("Could not export this PDF to Word.", "تعذّر تصدير هذا الملف إلى Word.") }
        }
    }

    fun importWordDocument(sourceUri: Uri, title: String, onCreated: (Long) -> Unit) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.importWordDocument(sourceUri, title)
            result.onSuccess { doc ->
                syncLocalDocToCloud(doc)
                _isBusy.value = false
                _snackbarMessage.value = "${doc.title} (${doc.pageCount}p)"
                onCreated(doc.id)
            }.onFailure { err ->
                _isBusy.value = false
                _snackbarMessage.value = err.message ?: tr("Could not convert this Word document.", "تعذّر تحويل مستند Word هذا.")
            }
        }
    }

    fun compressPdf(
        title: String,
        sourceDoc: PdfDocumentEntity,
        level: CompressionLevel,
        onCreated: (PdfDocumentEntity) -> Unit
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.compressPdf(title, sourceDoc, level)
            result.onSuccess { doc ->
                syncLocalDocToCloud(doc)
                _isBusy.value = false
                _snackbarMessage.value = "${doc.title}: ${formatFileSize(sourceDoc.fileSizeBytes)} -> ${formatFileSize(doc.fileSizeBytes)}"
                onCreated(doc)
            }.onFailure { err ->
                _isBusy.value = false
                _snackbarMessage.value = err.message ?: tr("Compression failed.", "تعذّر ضغط الملف.")
            }
        }
    }

    fun lockDocumentWithPassword(
        sourceDoc: PdfDocumentEntity,
        password: String,
        onLocked: (PdfDocumentEntity) -> Unit
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.lockDocumentWithPassword(sourceDoc, password)
            _isBusy.value = false
            result.onSuccess { updated ->
                _snackbarMessage.value = tr("${updated.title} • Locked", "${updated.title} • مقفل")
                onLocked(updated)
            }.onFailure { err ->
                _snackbarMessage.value = err.message ?: tr("Could not protect PDF.", "تعذّر قفل الملف.")
            }
        }
    }

    fun removeDocumentLock(doc: PdfDocumentEntity) {
        viewModelScope.launch {
            repository.removeDocumentLock(doc)
            _snackbarMessage.value = doc.title
        }
    }

    fun verifyDocumentPassword(doc: PdfDocumentEntity, password: String): Boolean =
        repository.verifyDocumentPassword(doc, password)

    fun observeDocument(documentId: Long): Flow<PdfDocumentEntity?> =
        repository.observeDocument(documentId)

    fun observeDocumentBookmarks(documentId: Long): Flow<List<PdfBookmarkEntity>> =
        repository.observeBookmarks(documentId)

    fun observeDocumentStrokes(documentId: Long): Flow<Map<Int, List<InkStroke>>> =
        repository.observeAnnotations(documentId).map { list: List<PdfAnnotationEntity> ->
            list.associate { it.pageIndex to StrokeSerializer.deserialize(it.strokesPayload) }
        }

    private suspend fun syncLocalDocToCloud(
        doc: PdfDocumentEntity,
        paperStyle: PaperStyle? = null,
        pageSize: PageSizePreset? = null,
        watermarkText: String? = null
    ) {
        val uid = currentUserId?.takeIf { it.isNotBlank() } ?: return
        val result = cloudRepository.upsertProject(
            userId = uid,
            existingProjectId = doc.cloudProjectId,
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
        )
        result.onSuccess { cloudId ->
            if (doc.cloudProjectId != cloudId) {
                repository.linkCloudProjectId(doc.id, cloudId)
            }
            // Back up the real PDF binary via a background WorkManager job instead of
            // uploading it inline: metadata sync above already succeeded, and a transient
            // failure here (e.g. offline right now) should still be retried until it
            // actually completes, not just logged and forgotten.
            repository.enqueueCloudBinaryUpload(doc.id, uid, cloudId)
        }
    }

    fun importExternalPdf(uri: Uri, onImported: (Long) -> Unit = {}) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.importExternalPdf(uri)
            result.onSuccess { doc ->
                syncLocalDocToCloud(doc)
                _isBusy.value = false
                _snackbarMessage.value = doc.title
                onImported(doc.id)
            }.onFailure { err ->
                _isBusy.value = false
                _snackbarMessage.value = err.message ?: tr("Could not open PDF.", "تعذّر فتح الملف.")
            }
        }
    }

    fun createTextPdf(
        title: String,
        subtitle: String,
        bodyText: String,
        paperStyle: PaperStyle,
        pageSize: PageSizePreset,
        existingCloudId: String? = null,
        onCreated: (Long) -> Unit
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.createTextPdf(title, subtitle, bodyText, paperStyle, pageSize, existingCloudId)
            result.onSuccess { doc ->
                syncLocalDocToCloud(doc, paperStyle = paperStyle, pageSize = pageSize)
                _isBusy.value = false
                _snackbarMessage.value = "${doc.title} (${doc.pageCount}p)"
                onCreated(doc.id)
            }.onFailure { err ->
                _isBusy.value = false
                _snackbarMessage.value = err.message ?: tr("Could not create PDF.", "تعذّر إنشاء الملف.")
            }
        }
    }

    fun createScannedPdf(
        title: String,
        pages: List<ScannedPageItem>,
        pageSize: PageSizePreset,
        onCreated: (Long) -> Unit
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.createScannedPdf(title, pages, pageSize)
            result.onSuccess { doc ->
                syncLocalDocToCloud(doc, pageSize = pageSize)
                _isBusy.value = false
                _snackbarMessage.value = "${doc.title} (${doc.pageCount}p)"
                onCreated(doc.id)
            }.onFailure { err ->
                _isBusy.value = false
                _snackbarMessage.value = err.message ?: tr("Scan failed.", "تعذّر المسح الضوئي.")
            }
        }
    }

    fun saveScanImagesToGallery(
        title: String,
        pages: List<ScannedPageItem>,
        onResult: (Int) -> Unit
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val saved = try {
                repository.saveScanImagesToGallery(title, pages)
            } finally {
                _isBusy.value = false
            }
            onResult(saved)
        }
    }

    fun shareScan(
        title: String,
        pages: List<ScannedPageItem>,
        format: ScanOutputFormat,
        pageSize: PageSizePreset,
        onReady: (ScanShare) -> Unit,
        onError: (String) -> Unit
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = try {
                repository.prepareScanShare(title, pages, format, pageSize)
            } finally {
                _isBusy.value = false
            }
            result.onSuccess { onReady(it) }
                .onFailure { onError(it.message ?: "") }
        }
    }

    fun createImagesPdf(
        title: String,
        imageUris: List<Uri>,
        pageSize: PageSizePreset,
        fitMode: ImageFitMode,
        onCreated: (Long) -> Unit
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.createImagesPdf(title, imageUris, pageSize, fitMode)
            result.onSuccess { doc ->
                syncLocalDocToCloud(doc, pageSize = pageSize)
                _isBusy.value = false
                _snackbarMessage.value = "${doc.title} (${doc.pageCount}p)"
                onCreated(doc.id)
            }.onFailure { err ->
                _isBusy.value = false
                _snackbarMessage.value = err.message ?: tr("Could not build photo PDF.", "تعذّر إنشاء ملف من الصور.")
            }
        }
    }

    fun saveEditedPagesPdf(
        title: String,
        sourceDoc: PdfDocumentEntity,
        pageSpecs: List<EditablePageSpec>,
        onCreated: (Long) -> Unit
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.saveEditedPagesPdf(title, sourceDoc, pageSpecs)
            result.onSuccess { doc ->
                syncLocalDocToCloud(doc)
                _isBusy.value = false
                _snackbarMessage.value = "${doc.title} (${doc.pageCount}p)"
                onCreated(doc.id)
            }.onFailure { err ->
                _isBusy.value = false
                _snackbarMessage.value = err.message ?: tr("Could not save edited PDF.", "تعذّر حفظ الملف المعدّل.")
            }
        }
    }

    fun applyWatermarkPdf(
        title: String,
        sourceDoc: PdfDocumentEntity,
        watermarkText: String,
        colorArgb: Int,
        opacity: Float,
        onCreated: (Long) -> Unit
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.applyWatermarkPdf(title, sourceDoc, watermarkText, colorArgb, opacity)
            result.onSuccess { doc ->
                syncLocalDocToCloud(doc, watermarkText = watermarkText)
                _isBusy.value = false
                _snackbarMessage.value = "${doc.title} (${doc.pageCount}p)"
                onCreated(doc.id)
            }.onFailure { err ->
                _isBusy.value = false
                _snackbarMessage.value = err.message ?: tr("Watermark failed.", "تعذّر إضافة العلامة المائية.")
            }
        }
    }

    fun exportPdfToImages(
        sourceDoc: PdfDocumentEntity,
        startPage: Int,
        endPage: Int,
        format: ExportImageFormat,
        onCompleted: (Int) -> Unit
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.exportPdfToGalleryImages(sourceDoc, startPage, endPage, format)
            _isBusy.value = false
            result.onSuccess { count ->
                _snackbarMessage.value = tr("Exported $count ${format.extension.uppercase()} image(s) to Gallery", "تم تصدير $count صورة ${format.extension.uppercase()} إلى المعرض")
                onCompleted(count)
            }.onFailure { err ->
                _snackbarMessage.value = err.message ?: tr("Export failed.", "تعذّر التصدير.")
            }
        }
    }

    fun mergePdfs(
        title: String,
        docs: List<PdfDocumentEntity>,
        onCreated: (Long) -> Unit
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.mergeDocuments(title, docs)
            result.onSuccess { doc ->
                syncLocalDocToCloud(doc)
                _isBusy.value = false
                _snackbarMessage.value = "${doc.title} (${doc.pageCount}p)"
                onCreated(doc.id)
            }.onFailure { err ->
                _isBusy.value = false
                _snackbarMessage.value = err.message ?: tr("Merge failed.", "تعذّر دمج الملفات.")
            }
        }
    }

    fun createNUpLayout(
        title: String,
        sourceDoc: PdfDocumentEntity,
        pagesPerSheet: Int,
        onCreated: (Long) -> Unit
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.createNUpLayout(title, sourceDoc, pagesPerSheet)
            result.onSuccess { doc ->
                syncLocalDocToCloud(doc)
                _isBusy.value = false
                _snackbarMessage.value = "${doc.title} (${doc.pageCount}p)"
                onCreated(doc.id)
            }.onFailure { err ->
                _isBusy.value = false
                _snackbarMessage.value = err.message ?: tr("Could not build multi-page layout.", "تعذّر إنشاء تخطيط الصفحات المتعددة.")
            }
        }
    }

    fun extractPageRange(
        title: String,
        sourceDoc: PdfDocumentEntity,
        startPageOneBased: Int,
        endPageOneBased: Int,
        onCreated: (Long) -> Unit
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.extractPageRange(title, sourceDoc, startPageOneBased, endPageOneBased)
            result.onSuccess { doc ->
                syncLocalDocToCloud(doc)
                _isBusy.value = false
                _snackbarMessage.value = "${doc.title} (${doc.pageCount}p)"
                onCreated(doc.id)
            }.onFailure { err ->
                _isBusy.value = false
                _snackbarMessage.value = err.message ?: tr("Extraction failed.", "تعذّر استخراج الصفحات.")
            }
        }
    }

    fun exportAnnotatedCopy(documentId: Long, onCreated: (Long) -> Unit) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.exportAnnotatedCopy(documentId)
            result.onSuccess { doc ->
                syncLocalDocToCloud(doc)
                _isBusy.value = false
                _snackbarMessage.value = doc.title
                onCreated(doc.id)
            }.onFailure { err ->
                _isBusy.value = false
                _snackbarMessage.value = err.message ?: tr("Could not export annotated PDF.", "تعذّر تصدير الملف مع التعليقات.")
            }
        }
    }

    fun openOrRestoreCloudProject(project: CloudPdfProject, onReady: (Long) -> Unit) {
        val uid = currentUserId?.takeIf { it.isNotBlank() }
        if (uid == null) {
            _snackbarMessage.value = tr("Sign in to restore this cloud project.", "سجّل الدخول لاستعادة هذا المشروع من السحابة.")
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.restoreFromCloudProject(uid, project)
            _isBusy.value = false
            result.onSuccess { doc ->
                onReady(doc.id)
            }.onFailure { err ->
                _snackbarMessage.value = err.message ?: tr("Unable to restore cloud project.", "تعذّرت استعادة المشروع من السحابة.")
            }
        }
    }

    fun deleteCloudProject(projectId: String) {
        viewModelScope.launch {
            val uid = currentUserId?.takeIf { it.isNotBlank() } ?: return@launch
            cloudRepository.deleteProject(uid, projectId)
            cloudFileStorage.deleteProjectFile(uid, projectId)
            repository.getDocumentByCloudId(projectId)?.let { local ->
                repository.deleteDocument(local)
            }
        }
    }

    fun saveDocumentCopyToUri(doc: PdfDocumentEntity, destUri: Uri) {
        viewModelScope.launch {
            _isBusy.value = true
            val ok = repository.saveDocumentToUri(doc, destUri)
            _isBusy.value = false
            _snackbarMessage.value = if (ok) doc.title else tr("Unable to save PDF copy.", "تعذّر حفظ نسخة من الملف.")
        }
    }

    suspend fun getShareUri(doc: PdfDocumentEntity): Uri? = repository.getShareUri(doc)

    fun updateReadingProgress(documentId: Long, pageIndex: Int) {
        viewModelScope.launch {
            repository.updateReadingProgress(documentId, pageIndex)
            val uid = currentUserId?.takeIf { it.isNotBlank() } ?: return@launch
            val doc = repository.getDocumentById(documentId)
            doc?.cloudProjectId?.let { cid ->
                cloudRepository.updateProjectProgress(uid, cid, pageIndex)
            }
        }
    }

    fun toggleFavorite(doc: PdfDocumentEntity) {
        viewModelScope.launch {
            repository.toggleFavorite(doc)
            val uid = currentUserId?.takeIf { it.isNotBlank() } ?: return@launch
            doc.cloudProjectId?.let { cid ->
                cloudRepository.updateProjectFavorite(uid, cid, !doc.isFavorite)
            }
        }
    }

    fun renameDocument(documentId: Long, newTitle: String) {
        viewModelScope.launch {
            repository.renameDocument(documentId, newTitle)
            val uid = currentUserId?.takeIf { it.isNotBlank() } ?: return@launch
            val doc = repository.getDocumentById(documentId)
            doc?.cloudProjectId?.let { cid ->
                cloudRepository.updateProjectTitle(uid, cid, newTitle)
            }
        }
    }

    /** Sets (or, with null, clears) a document's reminder and (re)schedules its notification. */
    fun setDocumentReminder(documentId: Long, reminderAt: Long?) {
        viewModelScope.launch {
            repository.setDocumentReminder(documentId, reminderAt)
        }
    }

    fun deleteDocument(doc: PdfDocumentEntity) {
        viewModelScope.launch {
            repository.deleteDocument(doc)
            val uid = currentUserId?.takeIf { it.isNotBlank() } ?: return@launch
            doc.cloudProjectId?.let { cid ->
                cloudRepository.deleteProject(uid, cid)
            }
        }
    }

    fun saveBookmark(documentId: Long, pageIndex: Int, label: String, note: String) {
        viewModelScope.launch {
            repository.saveOrUpdateBookmark(documentId, pageIndex, label, note)
            val uid = currentUserId?.takeIf { it.isNotBlank() } ?: return@launch
            val doc = repository.getDocumentById(documentId)
            if (doc != null) {
                val cid = doc.cloudProjectId ?: run {
                    syncLocalDocToCloud(doc)
                    repository.getDocumentById(documentId)?.cloudProjectId
                }
                if (cid != null) {
                    cloudRepository.upsertBookmark(
                        userId = uid,
                        projectId = cid,
                        projectTitle = doc.title,
                        pageIndex = pageIndex,
                        totalPages = doc.pageCount,
                        label = label,
                        note = note
                    )
                }
            }
        }
    }

    fun deleteBookmark(bookmarkId: Long) {
        viewModelScope.launch {
            val removed = repository.deleteBookmark(bookmarkId)
            val uid = currentUserId?.takeIf { it.isNotBlank() } ?: return@launch
            if (removed != null) {
                val doc = repository.getDocumentById(removed.documentId)
                doc?.cloudProjectId?.let { cid ->
                    cloudRepository.deleteBookmark(uid, "bm_${cid}_p${removed.pageIndex}".take(128))
                }
            }
        }
    }

    fun deleteCloudBookmark(cloudBookmarkId: String) {
        viewModelScope.launch {
            val uid = currentUserId?.takeIf { it.isNotBlank() } ?: return@launch
            cloudRepository.deleteBookmark(uid, cloudBookmarkId)
        }
    }

    fun savePageStrokes(documentId: Long, pageIndex: Int, strokes: List<InkStroke>) {
        viewModelScope.launch {
            repository.savePageStrokes(documentId, pageIndex, strokes)
            val uid = currentUserId?.takeIf { it.isNotBlank() } ?: return@launch
            val doc = repository.getDocumentById(documentId)
            doc?.cloudProjectId?.let { cid ->
                val allStrokes = repository.getAllStrokesMap(documentId)
                cloudRepository.updateProjectAnnotations(uid, cid, allStrokes)
            }
        }
    }
}

class FolioViewModelFactory(
    private val repository: PdfRepository,
    private val cloudRepository: CloudSyncRepository,
    private val preferencesRepository: AppPreferencesRepository,
    private val currentUserId: String?,
    private val userDisplayName: String?,
    private val userEmail: String?
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(FolioViewModel::class.java)) {
            return FolioViewModel(
                repository = repository,
                cloudRepository = cloudRepository,
                preferencesRepository = preferencesRepository,
                currentUserId = currentUserId,
                userDisplayName = userDisplayName,
                userEmail = userEmail
            ) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
    }
}
