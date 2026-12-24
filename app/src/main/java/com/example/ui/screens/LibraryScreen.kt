package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.BrandingWatermark
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Label
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.core.content.ContextCompat
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.audio.UiSoundType
import com.example.data.LibraryFilter
import com.example.data.PdfDocumentEntity
import com.example.data.PdfFolderEntity
import com.example.data.formatFileSize
import com.example.ui.LibraryUiState
import com.example.ui.components.CompactCopyrightFooter
import com.example.ui.components.UniversityCrestBadge
import com.example.ui.components.rememberUiFeedbackAction
import com.example.ui.components.tactileClickable
import com.example.ui.i18n.LocalAppStrings
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun LibraryScreen(
    uiState: LibraryUiState,
    isSignedIn: Boolean,
    /** The documents whose PDF file is in the user's Drive as it is now. */
    backedUpDocuments: Set<Long>,
    bookmarkCount: Int,
    onOpenBookmarks: () -> Unit,
    onOpenAccount: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onFilterSelected: (LibraryFilter) -> Unit,
    onSelectFolder: (Long?) -> Unit,
    onCreateFolder: (String, Int, Long?) -> Unit,
    onDeleteFolder: (Long) -> Unit,
    onUpdateFolderAndTags: (Long, Long?, String) -> Unit,
    onToggleLayout: () -> Unit,
    onOpenDevicePdf: () -> Unit,
    onQuickCreateTextPdf: () -> Unit,
    onQuickScanDocument: () -> Unit,
    onOpenAiAssistant: () -> Unit,
    onDocumentClick: (PdfDocumentEntity) -> Unit,
    onToggleFavorite: (PdfDocumentEntity) -> Unit,
    onAskAiDocument: (PdfDocumentEntity) -> Unit,
    onStudyDocument: (PdfDocumentEntity) -> Unit,
    onSignDocument: (PdfDocumentEntity) -> Unit,
    onCompressProtectDocument: (PdfDocumentEntity) -> Unit,
    onShareDocument: (PdfDocumentEntity) -> Unit,
    onExportCopy: (PdfDocumentEntity) -> Unit,
    onOrganizePages: (PdfDocumentEntity) -> Unit,
    onWatermarkDocument: (PdfDocumentEntity) -> Unit,
    onConvertToImages: (PdfDocumentEntity) -> Unit,
    onExtractPages: (PdfDocumentEntity) -> Unit,
    onRenameDocument: (Long, String) -> Unit,
    onDeleteDocument: (PdfDocumentEntity) -> Unit,
    onSetDocumentReminder: (Long, Long?) -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    var showSearchBar by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<PdfDocumentEntity?>(null) }
    var reminderTarget by remember { mutableStateOf<PdfDocumentEntity?>(null) }
    var deleteTarget by remember { mutableStateOf<PdfDocumentEntity?>(null) }
    var organizeFolderTarget by remember { mutableStateOf<PdfDocumentEntity?>(null) }
    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var folderToDelete by remember { mutableStateOf<PdfFolderEntity?>(null) }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val gridColumns = when {
            maxWidth >= 840.dp -> 4
            maxWidth >= 600.dp -> 3
            else -> 2
        }

        Column(modifier = Modifier.fillMaxSize()) {
            val playNav = rememberUiFeedbackAction(UiSoundType.NAV)
            val playToggle = rememberUiFeedbackAction(UiSoundType.TOGGLE)
            val playSuccess = rememberUiFeedbackAction(UiSoundType.SUCCESS)

            // Editorial Masthead
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.ic_master_pdf_launcher_art),
                        contentDescription = strings.appName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                    )
                    Column {
                        Text(
                            text = strings.appName,
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${uiState.totalDocumentCount} ${strings.foliosLabel}  •  ${uiState.totalPageCount} ${strings.pagesLabel}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.75f),
                        modifier = Modifier.size(38.dp)
                    ) {
                        IconButton(
                            onClick = {
                                playNav()
                                onOpenAiAssistant()
                            },
                            modifier = Modifier.testTag("library_quick_ai_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.AutoAwesome,
                                contentDescription = strings.aiAskAction,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Box {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.size(38.dp)
                        ) {
                            IconButton(
                                onClick = {
                                    playNav()
                                    onOpenBookmarks()
                                },
                                modifier = Modifier.testTag("library_bookmarks_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Bookmarks,
                                    contentDescription = strings.bookmarksTitle,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        if (bookmarkCount > 0) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .size(16.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = if (bookmarkCount > 9) "9+" else "$bookmarkCount",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.size(38.dp)
                    ) {
                        IconButton(
                            onClick = {
                                playToggle()
                                showSearchBar = !showSearchBar
                                if (!showSearchBar) onSearchQueryChange("")
                            },
                            modifier = Modifier.testTag("library_search_toggle")
                        ) {
                            Icon(
                                imageVector = if (showSearchBar) Icons.Default.Close else Icons.Default.Search,
                                contentDescription = strings.searchDocuments,
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.size(38.dp)
                    ) {
                        IconButton(
                            onClick = {
                                playToggle()
                                onToggleLayout()
                            },
                            modifier = Modifier.testTag("library_layout_toggle")
                        ) {
                            Icon(
                                imageVector = if (uiState.isGridLayout) {
                                    Icons.AutoMirrored.Filled.ViewList
                                } else {
                                    Icons.Default.GridView
                                },
                                contentDescription = strings.switchLayout,
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Surface(
                        shape = CircleShape,
                        color = if (isSignedIn) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.75f)
                        else MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.size(38.dp)
                    ) {
                        IconButton(
                            onClick = {
                                playNav()
                                onOpenAccount()
                            },
                            modifier = Modifier.testTag("library_account_button")
                        ) {
                            Icon(
                                imageVector = if (isSignedIn) Icons.Default.CloudDone else Icons.Default.AccountCircle,
                                contentDescription = if (isSignedIn) strings.accountSection else strings.optionalSignInAction,
                                tint = if (isSignedIn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = showSearchBar,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                OutlinedTextField(
                    value = uiState.searchQuery,
                    onValueChange = onSearchQueryChange,
                    placeholder = { Text(strings.searchDocuments) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        if (uiState.searchQuery.isNotEmpty()) {
                            IconButton(onClick = { onSearchQueryChange("") }) {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = strings.clearSearch
                                )
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 6.dp)
                        .testTag("library_search_input")
                )
            }

            if (uiState.isGridLayout) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(gridColumns),
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 104.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        DeskHeroBanner(
                            onOpenDevicePdf = onOpenDevicePdf,
                            onQuickScanDocument = onQuickScanDocument,
                            onOpenAiAssistant = onOpenAiAssistant,
                            onQuickCreateTextPdf = onQuickCreateTextPdf
                        )
                    }
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        FoldersStrip(
                            folders = uiState.folders,
                            selectedFolderId = uiState.selectedFolderId,
                            onSelectFolder = onSelectFolder,
                            onAddFolder = { showCreateFolderDialog = true },
                            onRequestDeleteFolder = { folderToDelete = it }
                        )
                    }
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        FilterStrip(
                            activeFilter = uiState.activeFilter,
                            onFilterSelected = onFilterSelected
                        )
                    }
                    if (uiState.documents.isEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            EmptyLibraryCard(
                                onOpenDevicePdf = onOpenDevicePdf,
                                onQuickScanDocument = onQuickScanDocument,
                                onQuickCreateTextPdf = onQuickCreateTextPdf
                            )
                        }
                    } else {
                        items(uiState.documents, key = { it.id }) { doc ->
                            PdfGridCard(
                                doc = doc,
                                showCloudBadge = doc.id in backedUpDocuments,
                                onClick = { onDocumentClick(doc) },
                                onToggleFavorite = { onToggleFavorite(doc) },
                                onAskAi = { onAskAiDocument(doc) },
                                onStudy = { onStudyDocument(doc) },
                                onSign = { onSignDocument(doc) },
                                onCompressProtect = { onCompressProtectDocument(doc) },
                                onFolderAndTags = { organizeFolderTarget = doc },
                                onOrganizePages = { onOrganizePages(doc) },
                                onWatermark = { onWatermarkDocument(doc) },
                                onConvertToImages = { onConvertToImages(doc) },
                                onShare = { onShareDocument(doc) },
                                onExportCopy = { onExportCopy(doc) },
                                onExtractPages = { onExtractPages(doc) },
                                onRename = { renameTarget = doc },
                                onSetReminder = { reminderTarget = doc },
                                onDelete = { deleteTarget = doc }
                            )
                        }
                    }
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        CompactCopyrightFooter(modifier = Modifier.padding(top = 8.dp))
                    }
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 104.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    item {
                        DeskHeroBanner(
                            onOpenDevicePdf = onOpenDevicePdf,
                            onQuickScanDocument = onQuickScanDocument,
                            onOpenAiAssistant = onOpenAiAssistant,
                            onQuickCreateTextPdf = onQuickCreateTextPdf
                        )
                    }
                    item {
                        FoldersStrip(
                            folders = uiState.folders,
                            selectedFolderId = uiState.selectedFolderId,
                            onSelectFolder = onSelectFolder,
                            onAddFolder = { showCreateFolderDialog = true },
                            onRequestDeleteFolder = { folderToDelete = it }
                        )
                    }
                    item {
                        FilterStrip(
                            activeFilter = uiState.activeFilter,
                            onFilterSelected = onFilterSelected
                        )
                    }
                    if (uiState.documents.isEmpty()) {
                        item {
                            EmptyLibraryCard(
                                onOpenDevicePdf = onOpenDevicePdf,
                                onQuickScanDocument = onQuickScanDocument,
                                onQuickCreateTextPdf = onQuickCreateTextPdf
                            )
                        }
                    } else {
                        items(uiState.documents, key = { it.id }) { doc ->
                            PdfListRow(
                                doc = doc,
                                onClick = { onDocumentClick(doc) },
                                onToggleFavorite = { onToggleFavorite(doc) },
                                onAskAi = { onAskAiDocument(doc) },
                                onStudy = { onStudyDocument(doc) },
                                onSign = { onSignDocument(doc) },
                                onCompressProtect = { onCompressProtectDocument(doc) },
                                onFolderAndTags = { organizeFolderTarget = doc },
                                onOrganizePages = { onOrganizePages(doc) },
                                onWatermark = { onWatermarkDocument(doc) },
                                onConvertToImages = { onConvertToImages(doc) },
                                onShare = { onShareDocument(doc) },
                                onExportCopy = { onExportCopy(doc) },
                                onExtractPages = { onExtractPages(doc) },
                                onRename = { renameTarget = doc },
                                onSetReminder = { reminderTarget = doc },
                                onDelete = { deleteTarget = doc }
                            )
                        }
                    }
                    item {
                        CompactCopyrightFooter(modifier = Modifier.padding(top = 8.dp))
                    }
                }
            }
        }
    }

    renameTarget?.let { doc ->
        RenameDocumentDialog(
            initialTitle = doc.title,
            onDismiss = { renameTarget = null },
            onConfirm = { newTitle ->
                onRenameDocument(doc.id, newTitle)
                renameTarget = null
            }
        )
    }

    reminderTarget?.let { doc ->
        ReminderDialog(
            doc = doc,
            onDismiss = { reminderTarget = null },
            onConfirm = { reminderAt ->
                onSetDocumentReminder(doc.id, reminderAt)
                reminderTarget = null
            }
        )
    }

    deleteTarget?.let { doc ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(strings.removePdfTitle) },
            text = { Text("${doc.title}\n\n${strings.removePdfMessage}") },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteDocument(doc)
                        deleteTarget = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.testTag("confirm_delete_button")
                ) {
                    Text(strings.delete)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text(strings.cancel)
                }
            }
        )
    }

    if (showCreateFolderDialog) {
        CreateFolderDialog(
            folders = uiState.folders,
            onDismiss = { showCreateFolderDialog = false },
            onConfirm = { name, colorArgb, parentFolderId ->
                onCreateFolder(name, colorArgb, parentFolderId)
                showCreateFolderDialog = false
            }
        )
    }

    folderToDelete?.let { folder ->
        AlertDialog(
            onDismissRequest = { folderToDelete = null },
            title = { Text(strings.folderDeleteTitle) },
            text = { Text(folder.name) },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteFolder(folder.id)
                        folderToDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text(strings.delete)
                }
            },
            dismissButton = {
                TextButton(onClick = { folderToDelete = null }) {
                    Text(strings.cancel)
                }
            }
        )
    }

    organizeFolderTarget?.let { doc ->
        AssignFolderAndTagsDialog(
            document = doc,
            folders = uiState.folders,
            onDismiss = { organizeFolderTarget = null },
            onSave = { folderId, tags ->
                onUpdateFolderAndTags(doc.id, folderId, tags)
                organizeFolderTarget = null
            }
        )
    }
}

@Composable
private fun DeskHeroBanner(
    onOpenDevicePdf: () -> Unit,
    onQuickScanDocument: () -> Unit,
    onOpenAiAssistant: () -> Unit,
    onQuickCreateTextPdf: () -> Unit
) {
    val strings = LocalAppStrings.current
    Card(
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("desk_hero_banner")
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(186.dp)
        ) {
            Image(
                painter = painterResource(id = R.drawable.img_studio_banner_1796074939806),
                contentDescription = strings.heroTitle,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color(0xCC121110),
                                Color(0xE8121110)
                            )
                        )
                    )
            )
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(18.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = strings.heroTitle,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFFAF8F4)
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = strings.heroSubtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xDDE8E2D8),
                            maxLines = 2
                        )
                    }
                    UniversityCrestBadge(
                        size = 56.dp,
                        modifier = Modifier.testTag("hero_university_crest")
                    )
                }

                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        Button(
                            onClick = onOpenAiAssistant,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                            modifier = Modifier.testTag("hero_ai_button")
                        ) {
                            Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(strings.aiAskAction, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    item {
                        OutlinedButton(
                            onClick = onQuickScanDocument,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, Color(0xAAFAF8F4)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFFAF8F4)),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                            modifier = Modifier.testTag("hero_scan_button")
                        ) {
                            Icon(Icons.Default.DocumentScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(strings.scanDocument, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    item {
                        OutlinedButton(
                            onClick = onOpenDevicePdf,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, Color(0xAAFAF8F4)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFFAF8F4)),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                            modifier = Modifier.testTag("hero_open_pdf_button")
                        ) {
                            Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(strings.openPdf, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    item {
                        OutlinedButton(
                            onClick = onQuickCreateTextPdf,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, Color(0xAAFAF8F4)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFFAF8F4)),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                            modifier = Modifier.testTag("hero_create_pdf_button")
                        ) {
                            Icon(Icons.Default.EditNote, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(strings.createPdf, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FoldersStrip(
    folders: List<PdfFolderEntity>,
    selectedFolderId: Long?,
    onSelectFolder: (Long?) -> Unit,
    onAddFolder: () -> Unit,
    onRequestDeleteFolder: (PdfFolderEntity) -> Unit
) {
    val strings = LocalAppStrings.current
    val playToggle = rememberUiFeedbackAction(UiSoundType.TOGGLE)
    val topLevelFolders = remember(folders) { folders.filter { it.parentFolderId == null } }
    val childFolders = remember(folders, selectedFolderId) {
        if (selectedFolderId == null) emptyList() else folders.filter { it.parentFolderId == selectedFolderId }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("library_folders_strip")
    ) {
        item {
            FilterChip(
                selected = selectedFolderId == null,
                onClick = {
                    playToggle()
                    onSelectFolder(null)
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Folder,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                },
                label = {
                    Text(strings.foldersAllLabel, style = MaterialTheme.typography.labelMedium)
                },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.testTag("folder_chip_all")
            )
        }
        items(topLevelFolders, key = { it.id }) { folder ->
            val selected = selectedFolderId == folder.id
            FilterChip(
                selected = selected,
                onClick = {
                    playToggle()
                    onSelectFolder(if (selected) null else folder.id)
                },
                leadingIcon = {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(Color(folder.colorArgb))
                    )
                },
                trailingIcon = if (selected) {
                    {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = strings.folderDeleteTitle,
                            modifier = Modifier
                                .size(15.dp)
                                .clickable {
                                    playToggle()
                                    onRequestDeleteFolder(folder)
                                }
                        )
                    }
                } else null,
                label = {
                    Text(folder.name, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.testTag("folder_chip_${folder.id}")
            )
        }
        item {
            FilterChip(
                selected = false,
                onClick = {
                    playToggle()
                    onAddFolder()
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.CreateNewFolder,
                        contentDescription = strings.folderNewBtn,
                        modifier = Modifier.size(16.dp)
                    )
                },
                label = {
                    Text(strings.folderNewBtn, style = MaterialTheme.typography.labelMedium)
                },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.testTag("folder_chip_new")
            )
        }
    }
    if (childFolders.isNotEmpty()) {
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp)
                .testTag("library_subfolders_strip")
        ) {
            items(childFolders, key = { it.id }) { child ->
                val selected = selectedFolderId == child.id
                FilterChip(
                    selected = selected,
                    onClick = {
                        playToggle()
                        onSelectFolder(child.id)
                    },
                    leadingIcon = {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(Color(child.colorArgb))
                        )
                    },
                    trailingIcon = {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = strings.folderDeleteTitle,
                            modifier = Modifier
                                .size(13.dp)
                                .clickable {
                                    playToggle()
                                    onRequestDeleteFolder(child)
                                }
                        )
                    },
                    label = {
                        Text(child.name, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.testTag("subfolder_chip_${child.id}")
                )
            }
        }
    }
    }
}

@Composable
private fun FilterStrip(
    activeFilter: LibraryFilter,
    onFilterSelected: (LibraryFilter) -> Unit
) {
    val strings = LocalAppStrings.current
    val playToggle = rememberUiFeedbackAction(UiSoundType.TOGGLE)
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        items(LibraryFilter.entries) { filter ->
            val selected = filter == activeFilter
            FilterChip(
                selected = selected,
                onClick = {
                    playToggle()
                    onFilterSelected(filter)
                },
                label = {
                    Text(
                        text = strings.filterLabel(filter),
                        style = MaterialTheme.typography.labelLarge
                    )
                },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.testTag("filter_chip_${filter.name.lowercase()}")
            )
        }
    }
}

@Composable
private fun PdfGridCard(
    doc: PdfDocumentEntity,
    showCloudBadge: Boolean,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    onAskAi: () -> Unit,
    onStudy: () -> Unit,
    onSign: () -> Unit,
    onCompressProtect: () -> Unit,
    onFolderAndTags: () -> Unit,
    onOrganizePages: () -> Unit,
    onWatermark: () -> Unit,
    onConvertToImages: () -> Unit,
    onShare: () -> Unit,
    onExportCopy: () -> Unit,
    onExtractPages: () -> Unit,
    onRename: () -> Unit,
    onSetReminder: () -> Unit,
    onDelete: () -> Unit
) {
    val strings = LocalAppStrings.current
    val playSuccess = rememberUiFeedbackAction(UiSoundType.SUCCESS)
    var menuExpanded by remember { mutableStateOf(false) }
    val progress = if (doc.pageCount > 1) {
        (doc.lastReadPage + 1).toFloat() / doc.pageCount.toFloat()
    } else 0f

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f)),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.85f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
        modifier = Modifier
            .fillMaxWidth()
            .tactileClickable(soundType = UiSoundType.TAP, onClick = onClick)
            .testTag("pdf_grid_card_${doc.id}")
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.78f)
                    .background(MaterialTheme.colorScheme.surfaceContainer)
            ) {
                PdfThumbnailArtwork(
                    thumbnailPath = doc.thumbnailPath,
                    modifier = Modifier.fillMaxSize()
                )

                // Source type pill top-start
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                    border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                ) {
                    Text(
                        text = strings.sourceLabel(doc.sourceEnum()),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                    )
                }

                // Favorite button top-end
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.90f),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(34.dp)
                ) {
                    IconButton(
                        onClick = {
                            playSuccess()
                            onToggleFavorite()
                        },
                        modifier = Modifier.testTag("favorite_doc_${doc.id}")
                    ) {
                        Icon(
                            imageVector = if (doc.isFavorite) Icons.Filled.Star else Icons.Outlined.StarBorder,
                            contentDescription = strings.favorite,
                            tint = if (doc.isFavorite) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                // Backed up & Lock badges bottom-start
                if (showCloudBadge || doc.isLocked) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(8.dp)
                    ) {
                        if (doc.isLocked) {
                            Surface(
                                shape = RoundedCornerShape(7.dp),
                                color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.94f)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Lock,
                                    contentDescription = strings.protectLockedBadge,
                                    tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                    modifier = Modifier
                                        .padding(horizontal = 6.dp, vertical = 4.dp)
                                        .size(14.dp)
                                )
                            }
                        }
                        if (showCloudBadge) {
                            Surface(
                                shape = RoundedCornerShape(7.dp),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.92f)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CloudDone,
                                    contentDescription = strings.driveBadge,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier
                                        .padding(horizontal = 6.dp, vertical = 4.dp)
                                        .size(14.dp)
                                )
                            }
                        }
                    }
                }

                // Page count badge bottom-end
                Surface(
                    shape = RoundedCornerShape(7.dp),
                    color = Color(0xDD1A1918),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                ) {
                    Text(
                        text = "${doc.pageCount}P",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFFFAF8F4),
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                    )
                }
            }

            if (progress > 0f && doc.lastReadPage > 0) {
                LinearProgressIndicator(
                    progress = { progress.coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHigh
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = doc.title,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = "${formatFileSize(doc.fileSizeBytes)}  •  ${formatShortDate(doc.lastOpenedAt)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val tags = doc.tagList()
                    if (tags.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = tags.take(2).joinToString(" • ") { "#$it" },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier
                            .size(36.dp)
                            .testTag("doc_menu_${doc.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = strings.moreOptions,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    DocumentOverflowMenu(
                        expanded = menuExpanded,
                        onDismiss = { menuExpanded = false },
                        onAskAi = {
                            menuExpanded = false
                            onAskAi()
                        },
                        onStudy = {
                            menuExpanded = false
                            onStudy()
                        },
                        onSign = {
                            menuExpanded = false
                            onSign()
                        },
                        onCompressProtect = {
                            menuExpanded = false
                            onCompressProtect()
                        },
                        onFolderAndTags = {
                            menuExpanded = false
                            onFolderAndTags()
                        },
                        onOrganizePages = {
                            menuExpanded = false
                            onOrganizePages()
                        },
                        onWatermark = {
                            menuExpanded = false
                            onWatermark()
                        },
                        onConvertToImages = {
                            menuExpanded = false
                            onConvertToImages()
                        },
                        onExtractPages = {
                            menuExpanded = false
                            onExtractPages()
                        },
                        onShare = {
                            menuExpanded = false
                            onShare()
                        },
                        onExportCopy = {
                            menuExpanded = false
                            onExportCopy()
                        },
                        onRename = {
                            menuExpanded = false
                            onRename()
                        },
                        onSetReminder = {
                            menuExpanded = false
                            onSetReminder()
                        },
                        onDelete = {
                            menuExpanded = false
                            onDelete()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun PdfListRow(
    doc: PdfDocumentEntity,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    onAskAi: () -> Unit,
    onStudy: () -> Unit,
    onSign: () -> Unit,
    onCompressProtect: () -> Unit,
    onFolderAndTags: () -> Unit,
    onOrganizePages: () -> Unit,
    onWatermark: () -> Unit,
    onConvertToImages: () -> Unit,
    onShare: () -> Unit,
    onExportCopy: () -> Unit,
    onExtractPages: () -> Unit,
    onRename: () -> Unit,
    onSetReminder: () -> Unit,
    onDelete: () -> Unit
) {
    val strings = LocalAppStrings.current
    val playSuccess = rememberUiFeedbackAction(UiSoundType.SUCCESS)
    var menuExpanded by remember { mutableStateOf(false) }

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f)),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.85f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        modifier = Modifier
            .fillMaxWidth()
            .tactileClickable(soundType = UiSoundType.TAP, onClick = onClick)
            .testTag("pdf_list_row_${doc.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .width(56.dp)
                    .height(74.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .border(0.8.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainer)
            ) {
                PdfThumbnailArtwork(
                    thumbnailPath = doc.thumbnailPath,
                    modifier = Modifier.fillMaxSize()
                )
            }

            Spacer(modifier = Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (doc.isLocked) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = strings.protectLockedBadge,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                    Text(
                        text = doc.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "${doc.pageCount} ${strings.pagesLabel}  •  ${formatFileSize(doc.fileSizeBytes)}  •  ${strings.sourceLabel(doc.sourceEnum())}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(4.dp))
                val tags = doc.tagList()
                Text(
                    text = if (tags.isNotEmpty()) {
                        tags.take(3).joinToString(" • ") { "#$it" }
                    } else {
                        "${strings.openedLabel} ${formatShortDate(doc.lastOpenedAt)}" +
                            if (doc.lastReadPage > 0) "  •  ${strings.onPageLabel} ${doc.lastReadPage + 1}" else ""
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (tags.isNotEmpty()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            IconButton(
                onClick = {
                    playSuccess()
                    onToggleFavorite()
                },
                modifier = Modifier.testTag("list_favorite_${doc.id}")
            ) {
                Icon(
                    imageVector = if (doc.isFavorite) Icons.Filled.Star else Icons.Outlined.StarBorder,
                    contentDescription = strings.favorite,
                    tint = if (doc.isFavorite) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier.testTag("list_menu_${doc.id}")
                ) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = strings.moreOptions,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                DocumentOverflowMenu(
                    expanded = menuExpanded,
                    onDismiss = { menuExpanded = false },
                    onAskAi = {
                        menuExpanded = false
                        onAskAi()
                    },
                    onStudy = {
                        menuExpanded = false
                        onStudy()
                    },
                    onSign = {
                        menuExpanded = false
                        onSign()
                    },
                    onCompressProtect = {
                        menuExpanded = false
                        onCompressProtect()
                    },
                    onFolderAndTags = {
                        menuExpanded = false
                        onFolderAndTags()
                    },
                    onOrganizePages = {
                        menuExpanded = false
                        onOrganizePages()
                    },
                    onWatermark = {
                        menuExpanded = false
                        onWatermark()
                    },
                    onConvertToImages = {
                        menuExpanded = false
                        onConvertToImages()
                    },
                    onExtractPages = {
                        menuExpanded = false
                        onExtractPages()
                    },
                    onShare = {
                        menuExpanded = false
                        onShare()
                    },
                    onExportCopy = {
                        menuExpanded = false
                        onExportCopy()
                    },
                    onRename = {
                        menuExpanded = false
                        onRename()
                    },
                    onSetReminder = {
                        menuExpanded = false
                        onSetReminder()
                    },
                    onDelete = {
                        menuExpanded = false
                        onDelete()
                    }
                )
            }
        }
    }
}

@Composable
fun PdfThumbnailArtwork(
    thumbnailPath: String?,
    modifier: Modifier = Modifier
) {
    val file = remember(thumbnailPath) { thumbnailPath?.let { File(it) }?.takeIf { it.exists() } }
    if (file != null) {
        AsyncImage(
            model = file,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier
        )
    } else {
        Box(
            modifier = modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.Description,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                modifier = Modifier.size(32.dp)
            )
        }
    }
}

@Composable
private fun DocumentOverflowMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    onAskAi: () -> Unit,
    onStudy: () -> Unit,
    onSign: () -> Unit,
    onCompressProtect: () -> Unit,
    onFolderAndTags: () -> Unit,
    onOrganizePages: () -> Unit,
    onWatermark: () -> Unit,
    onConvertToImages: () -> Unit,
    onExtractPages: () -> Unit,
    onShare: () -> Unit,
    onExportCopy: () -> Unit,
    onRename: () -> Unit,
    onSetReminder: () -> Unit,
    onDelete: () -> Unit
) {
    val strings = LocalAppStrings.current
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        DropdownMenuItem(
            text = { Text(strings.aiAskAction, color = MaterialTheme.colorScheme.primary) },
            leadingIcon = {
                Icon(
                    Icons.Default.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            },
            onClick = onAskAi
        )
        DropdownMenuItem(
            text = { Text(strings.toolStudyStudioTitle) },
            leadingIcon = { Icon(Icons.Default.School, contentDescription = null) },
            onClick = onStudy
        )
        DropdownMenuItem(
            text = { Text(strings.toolSignatureTitle) },
            leadingIcon = { Icon(Icons.Default.Draw, contentDescription = null) },
            onClick = onSign
        )
        DropdownMenuItem(
            text = { Text(strings.toolCompressProtectTitle) },
            leadingIcon = { Icon(Icons.Default.Compress, contentDescription = null) },
            onClick = onCompressProtect
        )
        DropdownMenuItem(
            text = { Text(strings.folderMoveMenu) },
            leadingIcon = { Icon(Icons.Default.Label, contentDescription = null) },
            onClick = onFolderAndTags
        )
        DropdownMenuItem(
            text = { Text(strings.toolOrganizeTitle) },
            leadingIcon = { Icon(Icons.Default.Tune, contentDescription = null) },
            onClick = onOrganizePages
        )
        DropdownMenuItem(
            text = { Text(strings.toolWatermarkTitle) },
            leadingIcon = { Icon(Icons.Default.BrandingWatermark, contentDescription = null) },
            onClick = onWatermark
        )
        DropdownMenuItem(
            text = { Text(strings.toolPdfToImagesTitle) },
            leadingIcon = { Icon(Icons.Default.Image, contentDescription = null) },
            onClick = onConvertToImages
        )
        DropdownMenuItem(
            text = { Text(strings.toolSplitTitle) },
            leadingIcon = { Icon(Icons.Default.ContentCut, contentDescription = null) },
            onClick = onExtractPages
        )
        DropdownMenuItem(
            text = { Text(strings.share) },
            leadingIcon = { Icon(Icons.Default.Share, contentDescription = null) },
            onClick = onShare
        )
        DropdownMenuItem(
            text = { Text(strings.saveCopy) },
            leadingIcon = { Icon(Icons.Default.SaveAlt, contentDescription = null) },
            onClick = onExportCopy
        )
        DropdownMenuItem(
            text = { Text(strings.rename) },
            leadingIcon = { Icon(Icons.Default.DriveFileRenameOutline, contentDescription = null) },
            onClick = onRename
        )
        DropdownMenuItem(
            text = { Text(strings.reminderMenuItem) },
            leadingIcon = { Icon(Icons.Default.NotificationsActive, contentDescription = null) },
            onClick = onSetReminder
        )
        DropdownMenuItem(
            text = { Text(strings.delete, color = MaterialTheme.colorScheme.error) },
            leadingIcon = {
                Icon(
                    Icons.Default.DeleteOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error
                )
            },
            onClick = onDelete
        )
    }
}

@Composable
private fun EmptyLibraryCard(
    onOpenDevicePdf: () -> Unit,
    onQuickScanDocument: () -> Unit,
    onQuickCreateTextPdf: () -> Unit
) {
    val strings = LocalAppStrings.current
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Image(
                painter = painterResource(id = R.drawable.img_empty_library_1796074938786),
                contentDescription = strings.emptyLibraryTitle,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth(0.75f)
                    .aspectRatio(4f / 3f)
                    .clip(RoundedCornerShape(16.dp))
            )
            Spacer(modifier = Modifier.height(18.dp))
            Text(
                text = strings.emptyLibraryTitle,
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = strings.emptyLibrarySubtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = onQuickScanDocument,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.testTag("empty_scan_button")
                ) {
                    Icon(Icons.Default.DocumentScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(strings.scanDocument)
                }
                OutlinedButton(
                    onClick = onOpenDevicePdf,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.testTag("empty_open_pdf_button")
                ) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(strings.openPdf)
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            TextButton(
                onClick = onQuickCreateTextPdf,
                modifier = Modifier.testTag("empty_create_pdf_button")
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text(strings.createPdf)
            }
        }
    }
}

@Composable
private fun RenameDocumentDialog(
    initialTitle: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    val strings = LocalAppStrings.current
    var text by remember(initialTitle) { mutableStateOf(initialTitle) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(strings.renameDocTitle) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                label = { Text(strings.docTitleLabel) },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("rename_document_input")
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(text) },
                enabled = text.isNotBlank(),
                modifier = Modifier.testTag("confirm_rename_button")
            ) {
                Text(strings.save)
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
private fun ReminderDialog(
    doc: PdfDocumentEntity,
    onDismiss: () -> Unit,
    onConfirm: (Long?) -> Unit
) {
    val strings = LocalAppStrings.current
    val context = LocalContext.current
    var pendingReminderAt by remember(doc.id) { mutableStateOf(doc.reminderAt) }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { /* If denied, the reminder is still saved; it just won't be able to show a notification. */ }

    fun pickDateThenTime() {
        val calendar = java.util.Calendar.getInstance().apply {
            pendingReminderAt?.let { timeInMillis = it }
        }
        android.app.DatePickerDialog(
            context,
            { _, year, month, dayOfMonth ->
                calendar.set(year, month, dayOfMonth)
                android.app.TimePickerDialog(
                    context,
                    { _, hourOfDay, minute ->
                        calendar.set(java.util.Calendar.HOUR_OF_DAY, hourOfDay)
                        calendar.set(java.util.Calendar.MINUTE, minute)
                        calendar.set(java.util.Calendar.SECOND, 0)
                        pendingReminderAt = calendar.timeInMillis
                    },
                    calendar.get(java.util.Calendar.HOUR_OF_DAY),
                    calendar.get(java.util.Calendar.MINUTE),
                    false
                ).show()
            },
            calendar.get(java.util.Calendar.YEAR),
            calendar.get(java.util.Calendar.MONTH),
            calendar.get(java.util.Calendar.DAY_OF_MONTH)
        ).show()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(strings.reminderDialogTitle) },
        text = {
            Column {
                val reminderAt = pendingReminderAt
                Text(
                    text = if (reminderAt != null) {
                        java.text.DateFormat.getDateTimeInstance().format(java.util.Date(reminderAt))
                    } else {
                        strings.reminderNoneSet
                    },
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedButton(onClick = { pickDateThenTime() }) {
                    Text(strings.reminderPickTimeBtn)
                }
                if (reminderAt != null) {
                    Spacer(modifier = Modifier.height(4.dp))
                    TextButton(onClick = { pendingReminderAt = null }) {
                        Text(strings.reminderClearBtn, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                if (pendingReminderAt != null &&
                    android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                    PackageManager.PERMISSION_GRANTED
                ) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                onConfirm(pendingReminderAt)
            }) {
                Text(strings.save)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(strings.cancel)
            }
        }
    )
}

private val FOLDER_COLOR_SWATCHES = listOf(
    0xFFB83B32.toInt(),
    0xFF28559A.toInt(),
    0xFF1F7A5A.toInt(),
    0xFFB37D1E.toInt(),
    0xFF6B4C9A.toInt(),
    0xFF475569.toInt()
)

@Composable
private fun CreateFolderDialog(
    folders: List<PdfFolderEntity>,
    onDismiss: () -> Unit,
    onConfirm: (String, Int, Long?) -> Unit
) {
    val strings = LocalAppStrings.current
    var name by remember { mutableStateOf("") }
    var selectedColor by remember { mutableStateOf(FOLDER_COLOR_SWATCHES.first()) }
    var selectedParentId by remember { mutableStateOf<Long?>(null) }
    // Only folders with no parent of their own can host a subfolder — keeps nesting to one level.
    val topLevelFolders = remember(folders) { folders.filter { it.parentFolderId == null } }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(strings.folderCreateTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    label = { Text(strings.folderNameLabel) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("create_folder_name_input")
                )
                Text(
                    text = strings.folderColorLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FOLDER_COLOR_SWATCHES.forEach { argb ->
                        val isSelected = selectedColor == argb
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(Color(argb))
                                .border(
                                    width = if (isSelected) 3.dp else 1.dp,
                                    color = if (isSelected) MaterialTheme.colorScheme.onSurface else Color.Transparent,
                                    shape = CircleShape
                                )
                                .clickable { selectedColor = argb }
                        )
                    }
                }
                if (topLevelFolders.isNotEmpty()) {
                    Text(
                        text = strings.folderParentLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = selectedParentId == null,
                            onClick = { selectedParentId = null },
                            label = { Text(strings.folderNoParentOption) }
                        )
                        topLevelFolders.forEach { parent ->
                            FilterChip(
                                selected = selectedParentId == parent.id,
                                onClick = { selectedParentId = parent.id },
                                label = { Text(parent.name, maxLines = 1) }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(name.trim(), selectedColor, selectedParentId) },
                enabled = name.isNotBlank(),
                modifier = Modifier.testTag("confirm_create_folder_btn")
            ) {
                Text(strings.save)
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
private fun AssignFolderAndTagsDialog(
    document: PdfDocumentEntity,
    folders: List<PdfFolderEntity>,
    onDismiss: () -> Unit,
    onSave: (Long?, String) -> Unit
) {
    val strings = LocalAppStrings.current
    var selectedFolderId by remember(document.id) { mutableStateOf(document.folderId) }
    var tagsText by remember(document.id) { mutableStateOf(document.tags) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(strings.folderMoveMenu) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = document.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        FilterChip(
                            selected = selectedFolderId == null,
                            onClick = { selectedFolderId = null },
                            label = { Text(strings.folderNoneLabel) }
                        )
                    }
                    items(folders, key = { it.id }) { folder ->
                        FilterChip(
                            selected = selectedFolderId == folder.id,
                            onClick = { selectedFolderId = folder.id },
                            leadingIcon = {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(Color(folder.colorArgb))
                                )
                            },
                            label = { Text(folder.name) }
                        )
                    }
                }
                OutlinedTextField(
                    value = tagsText,
                    onValueChange = { tagsText = it },
                    label = { Text(strings.tagsFieldLabel) },
                    placeholder = { Text(strings.tagsFieldHint) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("assign_tags_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(selectedFolderId, tagsText) },
                modifier = Modifier.testTag("confirm_assign_folder_tags_btn")
            ) {
                Text(strings.save)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(strings.cancel)
            }
        }
    )
}

private fun formatShortDate(epochMs: Long): String {
    return SimpleDateFormat("MMM d", Locale.US).format(Date(epochMs))
}
