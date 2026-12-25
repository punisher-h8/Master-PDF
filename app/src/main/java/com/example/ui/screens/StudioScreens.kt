package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.BrandingWatermark
import androidx.compose.material.icons.filled.CallMerge
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlaylistAddCheck
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.example.pdf.PdfEngine
import kotlinx.coroutines.launch
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.audio.UiSoundType
import com.example.data.AppLanguage
import com.example.data.ImageFitMode
import com.example.data.PageSizePreset
import com.example.data.PaperStyle
import com.example.ui.AiGenerationState
import com.example.ui.components.rememberUiFeedbackAction
import com.example.ui.components.tactileClickable
import com.example.ui.i18n.LocalAppStrings
import java.util.Locale

private enum class ToolCategory {
    ALL, AI, SCAN_CONVERT, EDIT_PROTECT, CREATE_BIND
}

private data class StudioToolEntry(
    val id: String,
    val category: ToolCategory,
    val badge: String,
    val title: String,
    val description: String,
    val icon: ImageVector,
    val accentRole: Int, // 0 = primary, 1 = secondary, 2 = tertiary
    val testTag: String,
    val onClick: () -> Unit
)

@Composable
fun StudioHubScreen(
    documentCount: Int,
    bookmarkCount: Int,
    onOpenBookmarks: () -> Unit,
    onOpenAiAssistant: () -> Unit,
    onOpenStudyStudio: () -> Unit,
    onOpenSignature: () -> Unit,
    onOpenCompressProtect: () -> Unit,
    onOpenBatchTools: () -> Unit,
    onOpenFillForm: () -> Unit,
    onOpenScanner: () -> Unit,
    onOpenDevicePdf: () -> Unit,
    onOpenTextComposer: () -> Unit,
    onOpenPageOrganizer: () -> Unit,
    onOpenWatermark: () -> Unit,
    onOpenPdfToImages: () -> Unit,
    onOpenImagesToPdf: () -> Unit,
    onOpenMergePdfs: () -> Unit,
    onOpenSplitPdf: () -> Unit,
    onOpenWordToPdf: () -> Unit,
    onOpenNUp: () -> Unit,
    onOpenComparePdf: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val playNav = rememberUiFeedbackAction(UiSoundType.NAV)
    val playToggle = rememberUiFeedbackAction(UiSoundType.TOGGLE)

    var searchQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf(ToolCategory.ALL) }

    val allTools = listOf(
        StudioToolEntry(
            id = "ai_assistant",
            category = ToolCategory.AI,
            badge = "GEMINI AI",
            title = strings.toolAiAssistantTitle,
            description = strings.toolAiAssistantDesc,
            icon = Icons.Default.AutoAwesome,
            accentRole = 0,
            testTag = "studio_tool_gemini_ai",
            onClick = onOpenAiAssistant
        ),
        StudioToolEntry(
            id = "study_studio",
            category = ToolCategory.AI,
            badge = "${strings.studyFlashcardsTab} • ${strings.studyQuizTab}",
            title = strings.toolStudyStudioTitle,
            description = strings.toolStudyStudioDesc,
            icon = Icons.Default.School,
            accentRole = 2,
            testTag = "studio_tool_study_studio",
            onClick = onOpenStudyStudio
        ),
        StudioToolEntry(
            id = "scanner",
            category = ToolCategory.SCAN_CONVERT,
            badge = strings.scanDocument,
            title = strings.toolScannerTitle,
            description = strings.toolScannerDesc,
            icon = Icons.Default.DocumentScanner,
            accentRole = 0,
            testTag = "studio_tool_scanner",
            onClick = onOpenScanner
        ),
        StudioToolEntry(
            id = "pdf_to_images",
            category = ToolCategory.SCAN_CONVERT,
            badge = "PNG / JPEG",
            title = strings.toolPdfToImagesTitle,
            description = strings.toolPdfToImagesDesc,
            icon = Icons.Default.Image,
            accentRole = 1,
            testTag = "studio_tool_pdf_to_images",
            onClick = onOpenPdfToImages
        ),
        StudioToolEntry(
            id = "images_to_pdf",
            category = ToolCategory.SCAN_CONVERT,
            badge = strings.scannerGalleryBtn,
            title = strings.toolImagesTitle,
            description = strings.toolImagesDesc,
            icon = Icons.Default.PhotoLibrary,
            accentRole = 2,
            testTag = "studio_tool_images_pdf",
            onClick = onOpenImagesToPdf
        ),
        StudioToolEntry(
            id = "signature",
            category = ToolCategory.EDIT_PROTECT,
            badge = strings.signatureSaveBtn,
            title = strings.toolSignatureTitle,
            description = strings.toolSignatureDesc,
            icon = Icons.Default.Draw,
            accentRole = 0,
            testTag = "studio_tool_signature",
            onClick = onOpenSignature
        ),
        StudioToolEntry(
            id = "compress_protect",
            category = ToolCategory.EDIT_PROTECT,
            badge = "${strings.compressTab} • ${strings.protectTab}",
            title = strings.toolCompressProtectTitle,
            description = strings.toolCompressProtectDesc,
            icon = Icons.Default.Lock,
            accentRole = 1,
            testTag = "studio_tool_compress_protect",
            onClick = onOpenCompressProtect
        ),
        StudioToolEntry(
            id = "compare_pdf",
            category = ToolCategory.EDIT_PROTECT,
            badge = strings.toolCompareTitle,
            title = strings.toolCompareTitle,
            description = strings.toolCompareDesc,
            icon = Icons.Default.CompareArrows,
            accentRole = 2,
            testTag = "studio_tool_compare_pdf",
            onClick = onOpenComparePdf
        ),
        StudioToolEntry(
            id = "batch_tools",
            category = ToolCategory.EDIT_PROTECT,
            badge = "${strings.compressTab} • ${strings.watermarkTitle}",
            title = strings.toolBatchTitle,
            description = strings.toolBatchDesc,
            icon = Icons.Default.PlaylistAddCheck,
            accentRole = 0,
            testTag = "studio_tool_batch",
            onClick = onOpenBatchTools
        ),
        StudioToolEntry(
            id = "fill_form",
            category = ToolCategory.EDIT_PROTECT,
            badge = "AcroForm",
            title = strings.toolFormFillTitle,
            description = strings.toolFormFillDesc,
            icon = Icons.Default.Checklist,
            accentRole = 2,
            testTag = "studio_tool_fill_form",
            onClick = onOpenFillForm
        ),
        StudioToolEntry(
            id = "organize",
            category = ToolCategory.EDIT_PROTECT,
            badge = "$documentCount ${strings.foliosLabel}",
            title = strings.toolOrganizeTitle,
            description = strings.toolOrganizeDesc,
            icon = Icons.Default.Tune,
            accentRole = 0,
            testTag = "studio_tool_organize_pages",
            onClick = onOpenPageOrganizer
        ),
        StudioToolEntry(
            id = "watermark",
            category = ToolCategory.EDIT_PROTECT,
            badge = strings.watermarkTitle,
            title = strings.toolWatermarkTitle,
            description = strings.toolWatermarkDesc,
            icon = Icons.Default.BrandingWatermark,
            accentRole = 1,
            testTag = "studio_tool_watermark",
            onClick = onOpenWatermark
        ),
        StudioToolEntry(
            id = "split",
            category = ToolCategory.EDIT_PROTECT,
            badge = strings.extractBtn,
            title = strings.toolSplitTitle,
            description = strings.toolSplitDesc,
            icon = Icons.Default.ContentCut,
            accentRole = 2,
            testTag = "studio_tool_split_pdf",
            onClick = onOpenSplitPdf
        ),
        StudioToolEntry(
            id = "write_pdf",
            category = ToolCategory.CREATE_BIND,
            badge = strings.cloudSynced,
            title = strings.toolWriteTitle,
            description = strings.toolWriteDesc,
            icon = Icons.Default.EditNote,
            accentRole = 0,
            testTag = "studio_tool_write_pdf",
            onClick = onOpenTextComposer
        ),
        StudioToolEntry(
            id = "merge",
            category = ToolCategory.CREATE_BIND,
            badge = "$documentCount ${strings.foliosLabel}",
            title = strings.toolMergeTitle,
            description = strings.toolMergeDesc,
            icon = Icons.Default.CallMerge,
            accentRole = 1,
            testTag = "studio_tool_merge_pdf",
            onClick = onOpenMergePdfs
        ),
        StudioToolEntry(
            id = "word_to_pdf",
            category = ToolCategory.CREATE_BIND,
            badge = "DOCX → PDF",
            title = strings.toolWordToPdfTitle,
            description = strings.toolWordToPdfDesc,
            icon = Icons.Default.Description,
            accentRole = 2,
            testTag = "studio_tool_word_to_pdf",
            onClick = onOpenWordToPdf
        ),
        StudioToolEntry(
            id = "n_up",
            category = ToolCategory.EDIT_PROTECT,
            badge = "4-IN-1",
            title = strings.toolNUpTitle,
            description = strings.toolNUpDesc,
            icon = Icons.Default.GridView,
            accentRole = 2,
            testTag = "studio_tool_n_up",
            onClick = onOpenNUp
        )
    )

    val trimmedQuery = searchQuery.trim()
    val filteredTools = remember(searchQuery, selectedCategory, allTools) {
        allTools.filter { tool ->
            val matchesCategory = selectedCategory == ToolCategory.ALL || tool.category == selectedCategory
            val matchesQuery = trimmedQuery.isEmpty() ||
                tool.title.contains(trimmedQuery, ignoreCase = true) ||
                tool.description.contains(trimmedQuery, ignoreCase = true) ||
                tool.badge.contains(trimmedQuery, ignoreCase = true)
            matchesCategory && matchesQuery
        }
    }

    LazyColumn(
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 108.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier.fillMaxSize()
    ) {
        // Editorial Header
        item {
            Column(modifier = Modifier.padding(bottom = 2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 5.dp, height = 28.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(
                                Brush.verticalGradient(
                                    listOf(
                                        MaterialTheme.colorScheme.primary,
                                        MaterialTheme.colorScheme.tertiary
                                    )
                                )
                            )
                    )
                    Text(
                        text = strings.studioTitle,
                        style = MaterialTheme.typography.headlineLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = strings.studioSubtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Tool Instant Search Bar
        item {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text(strings.toolsSearchPlaceholder, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Default.Close, contentDescription = strings.clearSearch)
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("studio_tools_search")
            )
        }

        // Category Filter Pills
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(ToolCategory.entries) { category ->
                    val label = when (category) {
                        ToolCategory.ALL -> "${strings.toolsCategoryAll} (${allTools.size})"
                        ToolCategory.AI -> strings.toolsCategoryAi
                        ToolCategory.SCAN_CONVERT -> strings.toolsCategoryScan
                        ToolCategory.EDIT_PROTECT -> strings.toolsCategoryEdit
                        ToolCategory.CREATE_BIND -> strings.toolsCategoryCreate
                    }
                    FilterChip(
                        selected = selectedCategory == category,
                        onClick = {
                            playToggle()
                            selectedCategory = category
                        },
                        label = { Text(label) },
                        modifier = Modifier.testTag("studio_cat_${category.name.lowercase()}")
                    )
                }
            }
        }

        // Spotlight Banner & Quick Bento Grid when browsing All with empty search
        if (selectedCategory == ToolCategory.ALL && trimmedQuery.isEmpty()) {
            item {
                Card(
                    shape = RoundedCornerShape(24.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
                    elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                Brush.linearGradient(
                                    colors = listOf(
                                        MaterialTheme.colorScheme.primary,
                                        MaterialTheme.colorScheme.secondary
                                    )
                                )
                            )
                            .padding(18.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.18f)
                            ) {
                                Text(
                                    text = strings.studioSpotlightBadge,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                            Text(
                                text = strings.studioSpotlightTitle,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Text(
                                text = strings.studioSpotlightSubtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.88f)
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.tactileClickable(soundType = UiSoundType.NAV) {
                                        playNav()
                                        onOpenAiAssistant()
                                    }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.AutoAwesome,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Text(
                                            text = strings.aiAskAction,
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.18f),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.45f)),
                                    modifier = Modifier.tactileClickable(soundType = UiSoundType.NAV) {
                                        playNav()
                                        onOpenStudyStudio()
                                    }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.School,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onPrimary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Text(
                                            text = strings.studyFlashcardsTab,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.onPrimary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Quick Utility Pair: Bookmarks + Import PDF
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CompactStudioUtilityCard(
                        icon = Icons.Default.Bookmarks,
                        title = strings.toolsBookmarksQuick,
                        badge = "$bookmarkCount",
                        accentColor = MaterialTheme.colorScheme.primary,
                        accentContainer = MaterialTheme.colorScheme.primaryContainer,
                        onClick = onOpenBookmarks,
                        testTag = "studio_quick_bookmarks",
                        modifier = Modifier.weight(1f)
                    )
                    CompactStudioUtilityCard(
                        icon = Icons.Default.FolderOpen,
                        title = strings.importFromDevice,
                        badge = "PDF",
                        accentColor = MaterialTheme.colorScheme.tertiary,
                        accentContainer = MaterialTheme.colorScheme.tertiaryContainer,
                        onClick = onOpenDevicePdf,
                        testTag = "studio_import_device_pdf",
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // 2x2 Quick-Access Bento Grid
            item { SectionHeaderLabel(strings.toolsQuickGridTitle) }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        QuickBentoToolTile(
                            title = strings.toolSignatureTitle,
                            badge = strings.signatureSaveBtn,
                            icon = Icons.Default.Draw,
                            accentColor = MaterialTheme.colorScheme.primary,
                            accentContainer = MaterialTheme.colorScheme.primaryContainer,
                            onClick = onOpenSignature,
                            testTag = "studio_bento_signature",
                            modifier = Modifier.weight(1f)
                        )
                        QuickBentoToolTile(
                            title = strings.toolCompressProtectTitle,
                            badge = strings.protectTab,
                            icon = Icons.Default.Lock,
                            accentColor = MaterialTheme.colorScheme.secondary,
                            accentContainer = MaterialTheme.colorScheme.secondaryContainer,
                            onClick = onOpenCompressProtect,
                            testTag = "studio_bento_compress",
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        QuickBentoToolTile(
                            title = strings.toolMergeTitle,
                            badge = "$documentCount ${strings.foliosLabel}",
                            icon = Icons.Default.CallMerge,
                            accentColor = MaterialTheme.colorScheme.tertiary,
                            accentContainer = MaterialTheme.colorScheme.tertiaryContainer,
                            onClick = onOpenMergePdfs,
                            testTag = "studio_bento_merge",
                            modifier = Modifier.weight(1f)
                        )
                        QuickBentoToolTile(
                            title = strings.toolWriteTitle,
                            badge = strings.createPdf,
                            icon = Icons.Default.EditNote,
                            accentColor = MaterialTheme.colorScheme.primary,
                            accentContainer = MaterialTheme.colorScheme.primaryContainer,
                            onClick = onOpenTextComposer,
                            testTag = "studio_bento_write",
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // Grouped or Filtered Tool Cards
        if (filteredTools.isEmpty()) {
            item {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = strings.toolsNoResults,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(24.dp)
                    )
                }
            }
        } else {
            val groupedCategories = listOf(
                ToolCategory.AI to strings.sectionGeminiAi,
                ToolCategory.SCAN_CONVERT to strings.sectionScanConvert,
                ToolCategory.EDIT_PROTECT to strings.sectionEditModify,
                ToolCategory.CREATE_BIND to strings.sectionCreateBind
            )
            groupedCategories.forEach { (cat, headerTitle) ->
                val sectionTools = filteredTools.filter { it.category == cat }
                if (sectionTools.isNotEmpty()) {
                    item(key = "header_${cat.name}") {
                        SectionHeaderLabel(headerTitle)
                    }
                    items(sectionTools, key = { it.id }) { entry ->
                        val (accentColor, accentContainer) = when (entry.accentRole) {
                            1 -> MaterialTheme.colorScheme.secondary to MaterialTheme.colorScheme.secondaryContainer
                            2 -> MaterialTheme.colorScheme.tertiary to MaterialTheme.colorScheme.tertiaryContainer
                            else -> MaterialTheme.colorScheme.primary to MaterialTheme.colorScheme.primaryContainer
                        }
                        StudioToolCard(
                            badge = entry.badge,
                            title = entry.title,
                            description = entry.description,
                            icon = entry.icon,
                            accentColor = accentColor,
                            accentContainer = accentContainer,
                            onClick = entry.onClick,
                            testTag = entry.testTag
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactStudioUtilityCard(
    icon: ImageVector,
    title: String,
    badge: String,
    accentColor: Color,
    accentContainer: Color,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f)),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.85f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        modifier = modifier
            .tactileClickable(soundType = UiSoundType.NAV, onClick = onClick)
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(accentContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(20.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = badge,
                    style = MaterialTheme.typography.labelSmall,
                    color = accentColor,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun QuickBentoToolTile(
    title: String,
    badge: String,
    icon: ImageVector,
    accentColor: Color,
    accentContainer: Color,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f)),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.22f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        modifier = modifier
            .tactileClickable(soundType = UiSoundType.NAV, onClick = onClick)
            .testTag(testTag)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(accentContainer, accentColor.copy(alpha = 0.2f))
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = accentContainer.copy(alpha = 0.7f)
                ) {
                    Text(
                        text = badge,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = accentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                    )
                }
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SectionHeaderLabel(text: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(top = 10.dp, bottom = 2.dp)
    ) {
        Box(
            modifier = Modifier
                .size(width = 16.dp, height = 4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(MaterialTheme.colorScheme.primary)
        )
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
private fun StudioToolCard(
    badge: String,
    title: String,
    description: String,
    icon: ImageVector,
    accentColor: Color,
    accentContainer: Color,
    onClick: () -> Unit,
    testTag: String
) {
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f)),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.85f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        modifier = Modifier
            .fillMaxWidth()
            .tactileClickable(soundType = UiSoundType.NAV, onClick = onClick)
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(54.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                accentContainer,
                                accentColor.copy(alpha = 0.16f)
                            )
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(26.dp)
                )
            }
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = accentContainer.copy(alpha = 0.65f)
                ) {
                    Text(
                        text = badge,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = accentColor,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.size(32.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreateTextPdfScreen(
    isBusy: Boolean,
    draftState: AiGenerationState = AiGenerationState.Idle,
    currentLanguage: AppLanguage = AppLanguage.AR,
    initialTitle: String = "",
    initialSubtitle: String = "",
    initialBody: String = "",
    initialStyle: PaperStyle = PaperStyle.EDITORIAL_CLASSIC,
    initialSize: PageSizePreset = PageSizePreset.A4,
    editingCloudId: String? = null,
    onGenerateAiDraft: (prompt: String, existingBody: String, language: AppLanguage, onUpdate: (String) -> Unit) -> Unit = { _, _, _, _ -> },
    onBack: () -> Unit,
    onCreatePdf: (
        title: String,
        subtitle: String,
        bodyText: String,
        paperStyle: PaperStyle,
        pageSize: PageSizePreset,
        existingCloudId: String?
    ) -> Unit
) {
    val strings = LocalAppStrings.current
    var title by remember(editingCloudId, initialTitle) { mutableStateOf(initialTitle) }
    var subtitle by remember(editingCloudId, initialSubtitle) { mutableStateOf(initialSubtitle) }
    var bodyText by remember(editingCloudId, initialBody) { mutableStateOf(initialBody) }
    var selectedStyle by remember(editingCloudId, initialStyle) { mutableStateOf(initialStyle) }
    var selectedSize by remember(editingCloudId, initialSize) { mutableStateOf(initialSize) }
    var aiPrompt by remember { mutableStateOf("") }
    val isAiDrafting = draftState is AiGenerationState.Loading || draftState is AiGenerationState.Streaming

    val wordCount = remember(bodyText) {
        bodyText.trim().split(Regex("\\s+")).count { it.isNotBlank() }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(strings.toolWriteTitle, style = MaterialTheme.typography.headlineSmall) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("compose_back_button")) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = strings.back
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        bottomBar = {
            Surface(
                tonalElevation = 3.dp,
                border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "$wordCount ${strings.wordsLabel}  •  ${selectedSize.name}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = {
                            onCreatePdf(title, subtitle, bodyText, selectedStyle, selectedSize, editingCloudId)
                        },
                        enabled = !isBusy && (title.isNotBlank() || bodyText.isNotBlank()),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.testTag("compose_generate_pdf_button")
                    ) {
                        if (isBusy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        } else {
                            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(strings.applyChanges)
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text(strings.docTitleLabel) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("compose_title_input")
            )

            OutlinedTextField(
                value = subtitle,
                onValueChange = { subtitle = it },
                label = { Text(strings.authorSubtitleLabel) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("compose_subtitle_input")
            )

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = strings.paperStyleLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(PaperStyle.entries) { style ->
                        FilterChip(
                            selected = selectedStyle == style,
                            onClick = { selectedStyle = style },
                            label = { Text(strings.paperStyleLabel(style)) },
                            modifier = Modifier.testTag("paper_style_${style.name.lowercase()}")
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = strings.pageDimensionsLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PageSizePreset.entries.forEach { preset ->
                        FilterChip(
                            selected = selectedSize == preset,
                            onClick = { selectedSize = preset },
                            label = { Text(preset.label) },
                            modifier = Modifier.testTag("page_size_${preset.name.lowercase()}")
                        )
                    }
                }
            }

            // Gemini AI Writing Assistant Card
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.32f)
                ),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = strings.aiComposerCardTitle,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    OutlinedTextField(
                        value = aiPrompt,
                        onValueChange = { aiPrompt = it },
                        placeholder = { Text(strings.aiComposerPlaceholder) },
                        maxLines = 2,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("compose_ai_prompt_input")
                    )
                    if (draftState is AiGenerationState.Error) {
                        Text(
                            text = draftState.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    Button(
                        onClick = {
                            onGenerateAiDraft(aiPrompt, bodyText, currentLanguage) { generated ->
                                bodyText = generated
                                if (title.isBlank()) {
                                    title = aiPrompt.trim().take(48)
                                }
                            }
                        },
                        enabled = !isAiDrafting && aiPrompt.isNotBlank(),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("compose_ai_generate_button")
                    ) {
                        if (isAiDrafting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        } else {
                            Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(strings.aiComposerGenerate)
                        }
                    }
                }
            }

            OutlinedTextField(
                value = bodyText,
                onValueChange = { bodyText = it },
                label = { Text(strings.docContentLabel) },
                placeholder = { Text(strings.docContentPlaceholder) },
                minLines = 10,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("compose_body_input")
            )

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImagesToPdfScreen(
    isBusy: Boolean,
    onBack: () -> Unit,
    onBuildImagesPdf: (
        title: String,
        imageUris: List<Uri>,
        pageSize: PageSizePreset,
        fitMode: ImageFitMode
    ) -> Unit
) {
    val strings = LocalAppStrings.current
    var title by remember { mutableStateOf("Photo Folio") }
    var selectedUris by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var selectedSize by remember { mutableStateOf(PageSizePreset.A4) }
    var fitMode by remember { mutableStateOf(ImageFitMode.FIT_MARGIN) }

    val importContext = LocalContext.current
    val importScope = rememberCoroutineScope()
    var importingCount by remember { mutableIntStateOf(0) }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 25)
    ) { uris ->
        if (uris.isNotEmpty()) {
            // The export decodes with BitmapFactory, which ignores EXIF: make photos upright first.
            importScope.launch {
                importingCount++
                try {
                    val upright = uris.map { PdfEngine.normalizeImportedImage(importContext, it) }
                    selectedUris = (selectedUris + upright).distinct()
                } finally {
                    importingCount--
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(strings.toolImagesTitle, style = MaterialTheme.typography.headlineSmall) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("images_back_button")) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = strings.back
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        },
        bottomBar = {
            Surface(
                tonalElevation = 3.dp,
                border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "${selectedUris.size} ${strings.pagesLabel}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = { onBuildImagesPdf(title, selectedUris, selectedSize, fitMode) },
                        enabled = !isBusy && importingCount == 0 && selectedUris.isNotEmpty(),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.testTag("images_build_pdf_button")
                    ) {
                        if (isBusy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        } else {
                            Text(strings.bindPdf)
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text(strings.newPdfTitle) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("images_title_input")
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                ImageFitMode.entries.forEach { mode ->
                    FilterChip(
                        selected = fitMode == mode,
                        onClick = { fitMode = mode },
                        label = { Text(strings.imageFitLabel(mode)) }
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                FilterChip(
                    selected = selectedSize == PageSizePreset.A4,
                    onClick = {
                        selectedSize = if (selectedSize == PageSizePreset.A4) {
                            PageSizePreset.LETTER
                        } else PageSizePreset.A4
                    },
                    label = { Text(selectedSize.name) }
                )
            }

            OutlinedButton(
                onClick = {
                    photoPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("images_pick_photos_button")
            ) {
                Icon(Icons.Default.AddPhotoAlternate, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text(if (selectedUris.isEmpty()) strings.selectPhotosGallery else strings.addMorePhotos)
            }

            if (selectedUris.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = strings.toolImagesDesc,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    itemsIndexed(selectedUris, key = { _, uri -> uri.toString() }) { idx, uri ->
                        Box(
                            modifier = Modifier
                                .aspectRatio(0.78f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        ) {
                            AsyncImage(
                                model = uri,
                                contentDescription = "${strings.onPageLabel} ${idx + 1}",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = Color(0xCC1A1918),
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(6.dp)
                            ) {
                                Text(
                                    text = "%02d".format(Locale.US, idx + 1),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                            Surface(
                                shape = CircleShape,
                                color = Color(0xCC1A1918),
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(4.dp)
                                    .size(28.dp)
                            ) {
                                IconButton(
                                    onClick = {
                                        selectedUris = selectedUris.filterNot { it == uri }
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = strings.delete,
                                        tint = Color.White,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
