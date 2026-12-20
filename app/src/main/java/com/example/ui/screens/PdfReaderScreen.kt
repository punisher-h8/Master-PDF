package com.example.ui.screens

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.NavigateBefore
import androidx.compose.material.icons.automirrored.filled.NavigateNext
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.material3.TextButton
import com.example.ai.GeminiPdfService
import com.example.audio.ReadAloudState
import com.example.audio.UiSoundType
import com.example.data.AppLanguage
import com.example.data.InkStroke
import com.example.data.PdfBookmarkEntity
import com.example.data.PdfDocumentEntity
import com.example.data.ReadingMode
import com.example.pdf.PdfSessionRenderer
import com.example.ui.components.tactileClickable
import com.example.ui.i18n.LocalAppStrings
import com.example.ui.theme.SepiaWash
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.util.Locale

// A document's uriString can be backed by a non-local/virtual DocumentsProvider (or simply a
// slow/removed storage device), so opening it is not guaranteed to return quickly. Without a
// bound, a stuck open leaves the reader on its "Opening PDF…" spinner forever (see the matching
// timeout already used by PdfEngine.importExternalPdfToLocal for the same class of issue).
private const val READER_OPEN_TIMEOUT_MS = 30_000L

@Composable
fun PdfReaderScreen(
    document: PdfDocumentEntity?,
    initialPage: Int?,
    bookmarks: List<PdfBookmarkEntity>,
    strokesByPage: Map<Int, List<InkStroke>>,
    isBusy: Boolean,
    currentLanguage: AppLanguage,
    readAloudState: ReadAloudState,
    onSpeakText: (text: String, language: AppLanguage, label: String) -> Unit,
    onToggleReadAloud: () -> Unit,
    onSkipNextAudio: () -> Unit,
    onSkipPrevAudio: () -> Unit,
    onCycleAudioSpeed: () -> Unit,
    onStopAudio: () -> Unit,
    onBack: () -> Unit,
    onPageChanged: (Int) -> Unit,
    onToggleFavorite: (PdfDocumentEntity) -> Unit,
    onAskAi: (PdfDocumentEntity) -> Unit,
    onShareDocument: (PdfDocumentEntity) -> Unit,
    onExportCopy: (PdfDocumentEntity) -> Unit,
    onPrintDocument: (PdfDocumentEntity) -> Unit,
    onApplyDigitalSignature: (PdfDocumentEntity, String, String) -> Unit,
    onRunOcr: (PdfDocumentEntity) -> Unit,
    onExportToWord: (PdfDocumentEntity) -> Unit,
    onSaveBookmark: (pageIndex: Int, label: String, note: String) -> Unit,
    onDeleteBookmark: (bookmarkId: Long) -> Unit,
    onSavePageStrokes: (pageIndex: Int, strokes: List<InkStroke>) -> Unit,
    onExportAnnotated: () -> Unit
) {
    val strings = LocalAppStrings.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val geminiReaderService = remember { GeminiPdfService() }

    var sessionRenderer by remember { mutableStateOf<PdfSessionRenderer?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var isLoading by remember { mutableStateOf(true) }

    var showChrome by remember { mutableStateOf(true) }
    var readingMode by remember { mutableStateOf(ReadingMode.DAYLIGHT) }
    var isMarkupMode by remember { mutableStateOf(false) }
    var activeInkTool by remember { mutableStateOf(InkToolPreset.CRIMSON_PEN) }
    var showPageSheet by remember { mutableStateOf(false) }
    var showBookmarkDialog by remember { mutableStateOf(false) }
    var showSignatureDialog by remember { mutableStateOf(false) }
    var showAudioBar by remember { mutableStateOf(false) }
    var isPreparingAudio by remember { mutableStateOf(false) }
    var audioPrepError by remember { mutableStateOf<String?>(null) }

    var zoomScale by remember { mutableFloatStateOf(1f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }

    val listState = rememberLazyListState()
    val currentPage by remember {
        derivedStateOf { listState.firstVisibleItemIndex }
    }

    LaunchedEffect(document?.id, document?.uriString) {
        val doc = document ?: return@LaunchedEffect
        isLoading = true
        loadError = null
        sessionRenderer?.close()
        val opened = try {
            withTimeout(READER_OPEN_TIMEOUT_MS) { PdfSessionRenderer.open(context, doc) }
        } catch (_: TimeoutCancellationException) {
            null
        }
        if (opened == null) {
            sessionRenderer = null
            loadError = "Unable to open this PDF file."
        } else {
            sessionRenderer = opened
            // Must leave the loading state first: scrollToItem suspends until the LazyColumn has
            // been laid out, and the LazyColumn isn't composed while isLoading is true.
            isLoading = false
            val targetPage = (initialPage ?: doc.lastReadPage).coerceIn(0, (opened.pageCount - 1).coerceAtLeast(0))
            listState.scrollToItem(targetPage)
        }
        isLoading = false
    }

    DisposableEffect(Unit) {
        onDispose {
            val toClose = sessionRenderer
            if (toClose != null) {
                scope.launch { toClose.close() }
            }
        }
    }

    LaunchedEffect(listState, sessionRenderer) {
        if (sessionRenderer == null) return@LaunchedEffect
        snapshotFlow { listState.firstVisibleItemIndex }
            .distinctUntilChanged()
            .collect { pageIdx ->
                onPageChanged(pageIdx)
            }
    }

    val canvasBackground = when (readingMode) {
        ReadingMode.DAYLIGHT -> MaterialTheme.colorScheme.surfaceContainerHigh
        ReadingMode.SEPIA -> SepiaWash
        ReadingMode.NIGHT_INK -> Color(0xFF10100F)
    }

    val currentBookmark = remember(bookmarks, currentPage) {
        bookmarks.firstOrNull { it.pageIndex == currentPage }
    }
    val bookmarkedPagesSet = remember(bookmarks) {
        bookmarks.map { it.pageIndex }.toSet()
    }
    val currentPageStrokes = strokesByPage[currentPage].orEmpty()
    val hasAnyAnnotations = remember(strokesByPage) {
        strokesByPage.values.any { it.isNotEmpty() }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(canvasBackground)
    ) {
        when {
            isLoading -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = strings.readerOpening,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            loadError != null || sessionRenderer == null -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = loadError ?: "Document unavailable.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }

            else -> {
                val renderer = sessionRenderer!!
                val gestureModifier = if (!isMarkupMode) {
                    Modifier
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onTap = { showChrome = !showChrome },
                                onDoubleTap = {
                                    if (zoomScale > 1.15f) {
                                        zoomScale = 1f
                                        panOffset = Offset.Zero
                                    } else {
                                        zoomScale = 2.1f
                                    }
                                }
                            )
                        }
                        .let { base ->
                            if (zoomScale > 1.02f) {
                                base.pointerInput(zoomScale) {
                                    detectTransformGestures { _, pan, zoom, _ ->
                                        val nextScale = (zoomScale * zoom).coerceIn(1f, 3.5f)
                                        zoomScale = nextScale
                                        if (nextScale <= 1.02f) {
                                            panOffset = Offset.Zero
                                        } else {
                                            val maxX = size.width * (nextScale - 1f) / 2f
                                            val maxY = size.height * (nextScale - 1f) / 2f
                                            panOffset = Offset(
                                                x = (panOffset.x + pan.x).coerceIn(-maxX, maxX),
                                                y = (panOffset.y + pan.y).coerceIn(-maxY, maxY)
                                            )
                                        }
                                    }
                                }
                            } else {
                                base
                            }
                        }
                } else {
                    Modifier
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(gestureModifier)
                ) {
                    LazyColumn(
                        state = listState,
                        userScrollEnabled = !isMarkupMode && zoomScale <= 1.05f,
                        contentPadding = PaddingValues(
                            top = 86.dp,
                            bottom = if (isMarkupMode) 172.dp else 112.dp,
                            start = 12.dp,
                            end = 12.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = zoomScale
                                scaleY = zoomScale
                                translationX = panOffset.x
                                translationY = panOffset.y
                            }
                            .testTag("pdf_pages_list")
                    ) {
                        items(renderer.pageCount, key = { it }) { pageIndex ->
                            PdfPageSheetItem(
                                renderer = renderer,
                                pageIndex = pageIndex,
                                totalPages = renderer.pageCount,
                                readingMode = readingMode,
                                strokes = strokesByPage[pageIndex].orEmpty(),
                                isMarkupMode = isMarkupMode,
                                activeInkTool = activeInkTool,
                                onAddStroke = { newStroke ->
                                    val updated = strokesByPage[pageIndex].orEmpty() + newStroke
                                    onSavePageStrokes(pageIndex, updated)
                                }
                            )
                        }
                    }
                }
            }
        }

        // Floating Top Bar
        AnimatedVisibility(
            visible = showChrome || isMarkupMode,
            enter = fadeIn() + slideInVertically { -it },
            exit = fadeOut() + slideOutVertically { -it },
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            Surface(
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                tonalElevation = 4.dp,
                shadowElevation = 2.dp,
                border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("reader_back_button")
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = strings.back
                        )
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = document?.title ?: strings.appName,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val count = sessionRenderer?.pageCount ?: document?.pageCount ?: 0
                        if (count > 0) {
                            Text(
                                text = "${strings.onPageLabel} %02d / %02d  •  %s".format(
                                    Locale.US,
                                    currentPage + 1,
                                    count,
                                    strings.readingModeLabel(readingMode)
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    document?.let { doc ->
                        IconButton(
                            onClick = {
                                if (showAudioBar && readAloudState.isPlaying) {
                                    onStopAudio()
                                    showAudioBar = false
                                } else {
                                    showAudioBar = true
                                    audioPrepError = null
                                    val directBody = doc.editableBody?.trim().orEmpty()
                                    if (directBody.isNotEmpty()) {
                                        onSpeakText(directBody, currentLanguage, doc.title)
                                    } else {
                                        isPreparingAudio = true
                                        scope.launch {
                                            try {
                                                val pages = geminiReaderService.renderDocumentPagesForAi(
                                                    context = context,
                                                    document = doc,
                                                    startPageIndex = currentPage,
                                                    maxPages = 2
                                                )
                                                val extracted = if (pages.isNotEmpty()) {
                                                    try {
                                                        geminiReaderService.extractReadableTextForAudio(
                                                            documentTitle = doc.title,
                                                            pages = pages,
                                                            language = currentLanguage
                                                        )
                                                    } finally {
                                                        pages.forEach { if (!it.isRecycled) it.recycle() }
                                                    }
                                                } else ""
                                                isPreparingAudio = false
                                                if (extracted.isNotBlank()) {
                                                    onSpeakText(extracted, currentLanguage, "${doc.title} • p.${currentPage + 1}")
                                                } else {
                                                    audioPrepError = strings.readAloudUnavailable
                                                }
                                            } catch (e: Exception) {
                                                isPreparingAudio = false
                                                audioPrepError = e.localizedMessage ?: strings.readAloudUnavailable
                                            }
                                        }
                                    }
                                }
                            },
                            modifier = Modifier.testTag("reader_read_aloud_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                                contentDescription = strings.readAloudAction,
                                tint = if (showAudioBar || readAloudState.isPlaying) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                            )
                        }
                        IconButton(
                            onClick = { onAskAi(doc) },
                            modifier = Modifier.testTag("reader_ai_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.AutoAwesome,
                                contentDescription = strings.aiAskAction,
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                        IconButton(
                            onClick = { onToggleFavorite(doc) },
                            modifier = Modifier.testTag("reader_favorite_button")
                        ) {
                            Icon(
                                imageVector = if (doc.isFavorite) Icons.Filled.Star else Icons.Outlined.StarBorder,
                                contentDescription = strings.favorite,
                                tint = if (doc.isFavorite) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurface
                            )
                        }
                        IconButton(
                            onClick = { onShareDocument(doc) },
                            modifier = Modifier.testTag("reader_share_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Share,
                                contentDescription = strings.share
                            )
                        }
                        IconButton(
                            onClick = { onExportCopy(doc) },
                            modifier = Modifier.testTag("reader_export_copy_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.SaveAlt,
                                contentDescription = strings.saveCopy
                            )
                        }
                        IconButton(
                            onClick = { onPrintDocument(doc) },
                            modifier = Modifier.testTag("reader_print_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Print,
                                contentDescription = strings.printAction
                            )
                        }
                        IconButton(
                            onClick = { showSignatureDialog = true },
                            enabled = !isBusy,
                            modifier = Modifier.testTag("reader_digital_signature_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.VerifiedUser,
                                contentDescription = strings.digitalSignatureAction
                            )
                        }
                        IconButton(
                            onClick = { onRunOcr(doc) },
                            enabled = !isBusy,
                            modifier = Modifier.testTag("reader_ocr_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.TextFields,
                                contentDescription = strings.ocrAction
                            )
                        }
                        IconButton(
                            onClick = { onExportToWord(doc) },
                            enabled = !isBusy,
                            modifier = Modifier.testTag("reader_export_word_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Description,
                                contentDescription = strings.exportToWordAction
                            )
                        }
                    }
                }
                }
            }
        }

        // Bottom Controls: Floating Read Aloud Player + Markup Dock OR Reader Floating Dock
        AnimatedVisibility(
            visible = showChrome || isMarkupMode || showAudioBar || isPreparingAudio,
            enter = fadeIn() + slideInVertically { it },
            exit = fadeOut() + slideOutVertically { it },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (showAudioBar || isPreparingAudio) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
                        tonalElevation = 6.dp,
                        shadowElevation = 4.dp,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("reader_audio_bar")
                    ) {
                        if (isPreparingAudio) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                Text(
                                    text = strings.readAloudPreparing,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = {
                                        isPreparingAudio = false
                                        showAudioBar = false
                                        onStopAudio()
                                    },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = strings.readAloudStop)
                                }
                            }
                        } else if (audioPrepError != null) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = audioPrepError ?: "",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(onClick = { showAudioBar = false; audioPrepError = null }) {
                                    Icon(Icons.Default.Close, contentDescription = strings.cancel)
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(onClick = onSkipPrevAudio) {
                                    Icon(Icons.Default.SkipPrevious, contentDescription = null)
                                }
                                IconButton(
                                    onClick = onToggleReadAloud,
                                    modifier = Modifier.testTag("reader_audio_play_pause")
                                ) {
                                    Icon(
                                        imageVector = if (readAloudState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                        contentDescription = strings.readAloudAction,
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                                IconButton(onClick = onSkipNextAudio) {
                                    Icon(Icons.Default.SkipNext, contentDescription = null)
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (readAloudState.isPlaying) strings.readAloudPlaying else strings.readAloudAction,
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (readAloudState.chunks.isNotEmpty()) {
                                        Text(
                                            text = "${readAloudState.currentChunkIndex + 1} / ${readAloudState.chunks.size}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                TextButton(onClick = onCycleAudioSpeed) {
                                    Text("${readAloudState.speechRate}x")
                                }
                                IconButton(
                                    onClick = {
                                        onStopAudio()
                                        showAudioBar = false
                                    },
                                    modifier = Modifier.testTag("reader_audio_close")
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = strings.readAloudStop)
                                }
                            }
                        }
                    }
                }
            if (isMarkupMode) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val total = sessionRenderer?.pageCount ?: 0
                    if (total > 1) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(
                                        onClick = {
                                            if (currentPage > 0) {
                                                scope.launch { listState.animateScrollToItem(currentPage - 1) }
                                            }
                                        },
                                        enabled = currentPage > 0
                                    ) {
                                        Icon(Icons.AutoMirrored.Filled.NavigateBefore, contentDescription = null)
                                    }
                                    Text(
                                        text = "${strings.readerDrawingOnPage} ${currentPage + 1} / $total",
                                        style = MaterialTheme.typography.labelMedium,
                                        modifier = Modifier.padding(horizontal = 8.dp)
                                    )
                                    IconButton(
                                        onClick = {
                                            if (currentPage < total - 1) {
                                                scope.launch { listState.animateScrollToItem(currentPage + 1) }
                                            }
                                        },
                                        enabled = currentPage < total - 1
                                    ) {
                                        Icon(Icons.AutoMirrored.Filled.NavigateNext, contentDescription = null)
                                    }
                                }
                            }
                        }
                    }

                    MarkupDockBar(
                        activeTool = activeInkTool,
                        canUndo = currentPageStrokes.isNotEmpty(),
                        hasAnyAnnotations = hasAnyAnnotations,
                        isBusy = isBusy,
                        onSelectTool = { activeInkTool = it },
                        onUndo = {
                            if (currentPageStrokes.isNotEmpty()) {
                                onSavePageStrokes(currentPage, currentPageStrokes.dropLast(1))
                            }
                        },
                        onClearPage = {
                            onSavePageStrokes(currentPage, emptyList())
                        },
                        onExportAnnotated = onExportAnnotated,
                        onDoneMarkup = { isMarkupMode = false }
                    )
                }
            } else {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                    tonalElevation = 6.dp,
                    shadowElevation = 6.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ReaderDockAction(
                            icon = Icons.Default.GridView,
                            label = strings.readerPages,
                            isActive = false,
                            onClick = { showPageSheet = true },
                            testTag = "reader_pages_button"
                        )
                        ReaderDockAction(
                            icon = Icons.Default.Contrast,
                            label = strings.readingModeLabel(readingMode),
                            isActive = readingMode != ReadingMode.DAYLIGHT,
                            onClick = {
                                readingMode = when (readingMode) {
                                    ReadingMode.DAYLIGHT -> ReadingMode.SEPIA
                                    ReadingMode.SEPIA -> ReadingMode.NIGHT_INK
                                    ReadingMode.NIGHT_INK -> ReadingMode.DAYLIGHT
                                }
                            },
                            testTag = "reader_mode_button"
                        )
                        ReaderDockAction(
                            icon = if (zoomScale > 1.05f) Icons.Default.ZoomOut else Icons.Default.ZoomIn,
                            label = "${(zoomScale * 100).toInt()}%",
                            isActive = zoomScale > 1.05f,
                            onClick = {
                                if (zoomScale >= 2.0f) {
                                    zoomScale = 1f
                                    panOffset = Offset.Zero
                                } else {
                                    zoomScale = (zoomScale + 0.55f).coerceAtMost(2.65f)
                                }
                            },
                            testTag = "reader_zoom_button"
                        )
                        ReaderDockAction(
                            icon = Icons.Default.Draw,
                            label = strings.readerMarkup,
                            isActive = hasAnyAnnotations,
                            onClick = {
                                zoomScale = 1f
                                panOffset = Offset.Zero
                                isMarkupMode = true
                            },
                            testTag = "reader_markup_button"
                        )
                        ReaderDockAction(
                            icon = if (currentBookmark != null) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                            label = strings.readerMark,
                            isActive = currentBookmark != null,
                            onClick = { showBookmarkDialog = true },
                            testTag = "reader_bookmark_button"
                        )
                    }
                }
            }
            }
        }
    }

    if (showPageSheet && sessionRenderer != null) {
        PageNavigatorSheet(
            renderer = sessionRenderer!!,
            currentPage = currentPage,
            bookmarkedPages = bookmarkedPagesSet,
            onSelectPage = { target ->
                scope.launch { listState.scrollToItem(target) }
            },
            onDismiss = { showPageSheet = false }
        )
    }

    if (showBookmarkDialog) {
        BookmarkPageDialog(
            pageIndex = currentPage,
            existing = currentBookmark,
            onDismiss = { showBookmarkDialog = false },
            onSave = { label, note ->
                onSaveBookmark(currentPage, label, note)
                showBookmarkDialog = false
            },
            onRemove = currentBookmark?.let { bm ->
                {
                    onDeleteBookmark(bm.id)
                    showBookmarkDialog = false
                }
            }
        )
    }

    if (showSignatureDialog && document != null) {
        DigitalSignatureDialog(
            onDismiss = { showSignatureDialog = false },
            onConfirm = { signerName, reason ->
                onApplyDigitalSignature(document, signerName, reason)
                showSignatureDialog = false
            }
        )
    }
}

@Composable
private fun DigitalSignatureDialog(
    onDismiss: () -> Unit,
    onConfirm: (signerName: String, reason: String) -> Unit
) {
    val strings = LocalAppStrings.current
    var signerName by remember { mutableStateOf("") }
    var reason by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(strings.digitalSignatureAction) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = strings.digitalSignatureDisclaimer,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = signerName,
                    onValueChange = { signerName = it },
                    singleLine = true,
                    label = { Text(strings.signerNameLabel) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("signature_name_input")
                )
                OutlinedTextField(
                    value = reason,
                    onValueChange = { reason = it },
                    singleLine = true,
                    label = { Text(strings.signatureReasonLabel) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(signerName.trim(), reason.trim()) },
                enabled = signerName.isNotBlank(),
                modifier = Modifier.testTag("confirm_sign_pdf_btn")
            ) {
                Text(strings.digitalSignatureAction)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(strings.cancel)
            }
        }
    )
}

@Composable
private fun ReaderDockAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    isActive: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    val tint = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    val container = if (isActive) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f) else Color.Transparent
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(container)
            .tactileClickable(soundType = UiSoundType.TOGGLE, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .testTag(testTag)
    ) {
        Icon(imageVector = icon, contentDescription = label, tint = tint, modifier = Modifier.size(22.dp))
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = tint,
            maxLines = 1
        )
    }
}

@Composable
private fun PdfPageSheetItem(
    renderer: PdfSessionRenderer,
    pageIndex: Int,
    totalPages: Int,
    readingMode: ReadingMode,
    strokes: List<InkStroke>,
    isMarkupMode: Boolean,
    activeInkTool: InkToolPreset,
    onAddStroke: (InkStroke) -> Unit
) {
    val strings = LocalAppStrings.current
    val density = LocalDensity.current
    var aspectRatio by remember(renderer, pageIndex) { mutableFloatStateOf(0.707f) }
    var bitmap by remember(renderer, pageIndex) { mutableStateOf<Bitmap?>(null) }

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val targetWidthPx = remember(maxWidth) {
            with(density) { (maxWidth.toPx() * 1.45f).toInt().coerceIn(540, 2048) }
        }

        LaunchedEffect(renderer, pageIndex, targetWidthPx) {
            aspectRatio = renderer.getPageAspectRatio(pageIndex).coerceIn(0.45f, 1.8f)
            bitmap = renderer.renderPage(pageIndex, targetWidthPx)
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Card(
                shape = RoundedCornerShape(6.dp),
                elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(aspectRatio)
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    val bmp = bitmap
                    if (bmp != null && !bmp.isRecycled) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "${strings.onPageLabel} ${pageIndex + 1} / $totalPages",
                            contentScale = ContentScale.FillBounds,
                            colorFilter = readingModeColorFilter(readingMode),
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.White),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(26.dp),
                                strokeWidth = 2.5.dp
                            )
                        }
                    }

                    PageInkOverlay(
                        strokes = strokes,
                        isDrawingEnabled = isMarkupMode,
                        activeTool = activeInkTool,
                        onStrokeCompleted = onAddStroke,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "${strings.onPageLabel} %02d / %02d".format(Locale.US, pageIndex + 1, totalPages),
                style = MaterialTheme.typography.labelSmall,
                color = if (readingMode == ReadingMode.NIGHT_INK) Color(0xFF9C968E) else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
