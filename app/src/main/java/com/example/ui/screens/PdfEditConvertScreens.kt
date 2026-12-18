package com.example.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.BrandingWatermark
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.EditablePageSpec
import com.example.data.ExportImageFormat
import com.example.data.PdfDocumentEntity
import com.example.pdf.PdfSessionRenderer
import com.example.ui.i18n.LocalAppStrings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PageEditorScreen(
    allDocuments: List<PdfDocumentEntity>,
    preselectedDocId: Long?,
    isBusy: Boolean,
    onBack: () -> Unit,
    onSaveEdited: (title: String, sourceDoc: PdfDocumentEntity, specs: List<EditablePageSpec>) -> Unit
) {
    val strings = LocalAppStrings.current
    val context = LocalContext.current

    var selectedDoc by remember(allDocuments, preselectedDocId) {
        mutableStateOf(
            allDocuments.firstOrNull { it.id == preselectedDocId } ?: allDocuments.firstOrNull()
        )
    }
    var outputTitle by remember(selectedDoc?.id) {
        mutableStateOf(selectedDoc?.let { "${it.title} (Edited)" } ?: "Edited PDF")
    }
    var pageSpecs by remember(selectedDoc?.id) {
        mutableStateOf(
            selectedDoc?.let { doc ->
                (0 until doc.pageCount).map { EditablePageSpec(originalPageIndex = it, rotationDegrees = 0) }
            } ?: emptyList()
        )
    }
    var undoStack by remember(selectedDoc?.id) { mutableStateOf<List<List<EditablePageSpec>>>(emptyList()) }
    var redoStack by remember(selectedDoc?.id) { mutableStateOf<List<List<EditablePageSpec>>>(emptyList()) }

    fun applyPageSpecsChange(newSpecs: List<EditablePageSpec>) {
        undoStack = undoStack + listOf(pageSpecs)
        redoStack = emptyList()
        pageSpecs = newSpecs
    }

    fun undoPageSpecsChange() {
        val previous = undoStack.lastOrNull() ?: return
        undoStack = undoStack.dropLast(1)
        redoStack = redoStack + listOf(pageSpecs)
        pageSpecs = previous
    }

    fun redoPageSpecsChange() {
        val next = redoStack.lastOrNull() ?: return
        redoStack = redoStack.dropLast(1)
        undoStack = undoStack + listOf(pageSpecs)
        pageSpecs = next
    }

    var renderer by remember { mutableStateOf<PdfSessionRenderer?>(null) }
    var cropDialogForIndex by remember { mutableStateOf<Int?>(null) }

    LaunchedEffect(selectedDoc?.id, selectedDoc?.uriString) {
        renderer?.close()
        renderer = selectedDoc?.let { PdfSessionRenderer.open(context, it) }
    }

    DisposableEffect(Unit) {
        onDispose {
            val active = renderer
            renderer = null
            if (active != null) {
                CoroutineScope(Dispatchers.IO).launch { active.close() }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = strings.organizerTitle,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("organizer_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = strings.back)
                    }
                },
                actions = {
                    if (selectedDoc != null) {
                        IconButton(
                            enabled = undoStack.isNotEmpty(),
                            onClick = { undoPageSpecsChange() },
                            modifier = Modifier.testTag("organizer_undo_button")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = strings.undoAction)
                        }
                        IconButton(
                            enabled = redoStack.isNotEmpty(),
                            onClick = { redoPageSpecsChange() },
                            modifier = Modifier.testTag("organizer_redo_button")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = strings.redoAction)
                        }
                        IconButton(
                            onClick = {
                                selectedDoc?.let { doc ->
                                    undoStack = emptyList()
                                    redoStack = emptyList()
                                    pageSpecs = (0 until doc.pageCount).map { EditablePageSpec(it, 0) }
                                }
                            },
                            modifier = Modifier.testTag("organizer_reset_button")
                        ) {
                            Icon(Icons.Default.Restore, contentDescription = null)
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Text(
                    text = strings.organizerSubtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            item {
                DocumentSelectorStrip(
                    title = strings.organizerSelectDoc,
                    documents = allDocuments,
                    selectedId = selectedDoc?.id,
                    onSelect = { doc ->
                        selectedDoc = doc
                        outputTitle = "${doc.title} (Edited)"
                        pageSpecs = (0 until doc.pageCount).map { EditablePageSpec(it, 0) }
                    }
                )
            }

            if (selectedDoc != null) {
                item {
                    OutlinedTextField(
                        value = outputTitle,
                        onValueChange = { outputTitle = it },
                        label = { Text(strings.newPdfTitle) },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("organizer_title_input")
                    )
                }

                item {
                    Text(
                        text = "${strings.organizerPagesRemaining}: ${pageSpecs.size}",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                itemsIndexed(
                    items = pageSpecs,
                    key = { idx, spec -> "${spec.originalPageIndex}_${spec.rotationDegrees}_$idx" }
                ) { idx, spec ->
                    var thumb by remember(renderer, spec.originalPageIndex) { mutableStateOf<Bitmap?>(null) }
                    LaunchedEffect(renderer, spec.originalPageIndex) {
                        thumb = renderer?.renderPage(spec.originalPageIndex, 280)
                    }

                    Card(
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(width = 64.dp, height = 86.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                contentAlignment = Alignment.Center
                            ) {
                                if (thumb != null) {
                                    Image(
                                        bitmap = thumb!!.asImageBitmap(),
                                        contentDescription = "${strings.onPageLabel} ${idx + 1}",
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .graphicsLayer { rotationZ = spec.rotationDegrees.toFloat() }
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.PictureAsPdf,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${strings.onPageLabel} ${idx + 1}",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "#${spec.originalPageIndex + 1} • ${spec.rotationDegrees}°",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = {
                                        applyPageSpecsChange(
                                            pageSpecs.mapIndexed { i, item ->
                                                if (i == idx) item.copy(rotationDegrees = (item.rotationDegrees + 90) % 360)
                                                else item
                                            }
                                        )
                                    },
                                    modifier = Modifier.testTag("organizer_rotate_$idx")
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.RotateRight,
                                        contentDescription = strings.organizerRotatePage
                                    )
                                }
                                IconButton(
                                    onClick = { cropDialogForIndex = idx },
                                    modifier = Modifier.testTag("organizer_crop_$idx")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Crop,
                                        contentDescription = strings.organizerCropPage,
                                        tint = if (spec.hasCrop) {
                                            MaterialTheme.colorScheme.primary
                                        } else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(
                                    enabled = idx > 0,
                                    onClick = {
                                        if (idx > 0) {
                                            val list = pageSpecs.toMutableList()
                                            val item = list.removeAt(idx)
                                            list.add(idx - 1, item)
                                            applyPageSpecsChange(list)
                                        }
                                    }
                                ) {
                                    Icon(Icons.Default.ArrowUpward, contentDescription = null)
                                }
                                IconButton(
                                    enabled = idx < pageSpecs.lastIndex,
                                    onClick = {
                                        if (idx < pageSpecs.lastIndex) {
                                            val list = pageSpecs.toMutableList()
                                            val item = list.removeAt(idx)
                                            list.add(idx + 1, item)
                                            applyPageSpecsChange(list)
                                        }
                                    }
                                ) {
                                    Icon(Icons.Default.ArrowDownward, contentDescription = null)
                                }
                                IconButton(
                                    enabled = pageSpecs.size > 1,
                                    onClick = {
                                        if (pageSpecs.size > 1) {
                                            applyPageSpecsChange(pageSpecs.filterIndexed { i, _ -> i != idx })
                                        }
                                    },
                                    modifier = Modifier.testTag("organizer_remove_$idx")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Delete,
                                        contentDescription = strings.organizerRemovePage,
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
                }

                item {
                    Button(
                        enabled = !isBusy && pageSpecs.isNotEmpty() && outputTitle.isNotBlank(),
                        onClick = {
                            selectedDoc?.let { doc ->
                                onSaveEdited(outputTitle.trim(), doc, pageSpecs)
                            }
                        },
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp)
                            .testTag("organizer_save_button")
                    ) {
                        if (isBusy) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        } else {
                            Icon(Icons.Default.Save, contentDescription = null)
                            Spacer(Modifier.width(10.dp))
                            Text(strings.organizerSaveBtn, style = MaterialTheme.typography.titleMedium)
                        }
                    }
                }
            }
        }
    }

    val cropIdx = cropDialogForIndex
    if (cropIdx != null && cropIdx in pageSpecs.indices) {
        val spec = pageSpecs[cropIdx]
        var left by remember(cropIdx) { mutableFloatStateOf(spec.cropLeftPercent) }
        var top by remember(cropIdx) { mutableFloatStateOf(spec.cropTopPercent) }
        var right by remember(cropIdx) { mutableFloatStateOf(spec.cropRightPercent) }
        var bottom by remember(cropIdx) { mutableFloatStateOf(spec.cropBottomPercent) }

        AlertDialog(
            onDismissRequest = { cropDialogForIndex = null },
            title = { Text(strings.cropMarginsTitle) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    CropMarginSlider(label = strings.cropLeftLabel, value = left, onValueChange = { left = it })
                    CropMarginSlider(label = strings.cropTopLabel, value = top, onValueChange = { top = it })
                    CropMarginSlider(label = strings.cropRightLabel, value = right, onValueChange = { right = it })
                    CropMarginSlider(label = strings.cropBottomLabel, value = bottom, onValueChange = { bottom = it })
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        pageSpecs = pageSpecs.mapIndexed { i, item ->
                            if (i == cropIdx) {
                                item.copy(
                                    cropLeftPercent = left,
                                    cropTopPercent = top,
                                    cropRightPercent = right,
                                    cropBottomPercent = bottom
                                )
                            } else item
                        }
                        cropDialogForIndex = null
                    },
                    modifier = Modifier.testTag("crop_dialog_apply")
                ) {
                    Text(strings.done)
                }
            },
            dismissButton = {
                TextButton(onClick = { cropDialogForIndex = null }) {
                    Text(strings.cancel)
                }
            }
        )
    }
}

@Composable
private fun CropMarginSlider(label: String, value: Float, onValueChange: (Float) -> Unit) {
    Column {
        Text(
            text = "$label: ${(value * 100).toInt()}%",
            style = MaterialTheme.typography.labelMedium
        )
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = 0f..0.4f
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WatermarkPdfScreen(
    allDocuments: List<PdfDocumentEntity>,
    preselectedDocId: Long?,
    isBusy: Boolean,
    onBack: () -> Unit,
    onApplyWatermark: (
        title: String,
        sourceDoc: PdfDocumentEntity,
        watermarkText: String,
        colorArgb: Int,
        opacity: Float
    ) -> Unit
) {
    val strings = LocalAppStrings.current
    var selectedDoc by remember(allDocuments, preselectedDocId) {
        mutableStateOf(
            allDocuments.firstOrNull { it.id == preselectedDocId } ?: allDocuments.firstOrNull()
        )
    }
    var outputTitle by remember(selectedDoc?.id) {
        mutableStateOf(selectedDoc?.let { "${it.title} (Stamped)" } ?: "Watermarked PDF")
    }
    var watermarkText by remember { mutableStateOf("CONFIDENTIAL") }
    var opacity by remember { mutableFloatStateOf(0.24f) }

    val colorChoices = remember {
        listOf(
            Color(0xFFC23A2B),
            Color(0xFF1D4ED8),
            Color(0xFF0F766E),
            Color(0xFF1E293B),
            Color(0xFFB45309)
        )
    }
    var selectedColor by remember { mutableStateOf(colorChoices.first()) }
    val presets = remember { listOf("CONFIDENTIAL", "DRAFT", "APPROVED", "سري", "مسودة", "معتمد") }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = strings.watermarkTitle,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("watermark_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = strings.back)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                DocumentSelectorStrip(
                    title = strings.sourceDocument,
                    documents = allDocuments,
                    selectedId = selectedDoc?.id,
                    onSelect = { doc ->
                        selectedDoc = doc
                        outputTitle = "${doc.title} (Stamped)"
                    }
                )
            }

            // Live simulated page watermark preview
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(170.dp)
                            .padding(20.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            repeat(5) { idx ->
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(if (idx == 4) 0.62f else 0.92f)
                                        .height(8.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                )
                            }
                        }
                        Text(
                            text = watermarkText.ifBlank { "MASTER PDF" },
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Black,
                            color = selectedColor.copy(alpha = opacity.coerceIn(0.1f, 0.8f)),
                            modifier = Modifier.graphicsLayer { rotationZ = -28f }
                        )
                    }
                }
            }

            item {
                OutlinedTextField(
                    value = watermarkText,
                    onValueChange = { watermarkText = it },
                    label = { Text(strings.watermarkTextLabel) },
                    placeholder = { Text(strings.watermarkPlaceholder) },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("watermark_text_input")
                )
            }

            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(presets) { preset ->
                        FilterChip(
                            selected = watermarkText == preset,
                            onClick = { watermarkText = preset },
                            label = { Text(preset) }
                        )
                    }
                }
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = strings.watermarkOpacity,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "${(opacity * 100).toInt()}%",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = opacity,
                        onValueChange = { opacity = it },
                        valueRange = 0.08f..0.65f,
                        modifier = Modifier.testTag("watermark_opacity_slider")
                    )
                }
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = strings.watermarkColor,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        colorChoices.forEach { swatch ->
                            val isSelected = swatch == selectedColor
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(swatch)
                                    .border(
                                        width = if (isSelected) 3.dp else 1.dp,
                                        color = if (isSelected) MaterialTheme.colorScheme.onSurface else Color.Transparent,
                                        shape = CircleShape
                                    )
                                    .clickable { selectedColor = swatch },
                                contentAlignment = Alignment.Center
                            ) {
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item {
                OutlinedTextField(
                    value = outputTitle,
                    onValueChange = { outputTitle = it },
                    label = { Text(strings.newPdfTitle) },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            item {
                Button(
                    enabled = !isBusy && selectedDoc != null && watermarkText.isNotBlank() && outputTitle.isNotBlank(),
                    onClick = {
                        selectedDoc?.let { doc ->
                            onApplyWatermark(
                                outputTitle.trim(),
                                doc,
                                watermarkText.trim(),
                                selectedColor.toArgb(),
                                opacity
                            )
                        }
                    },
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .testTag("watermark_apply_button")
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    } else {
                        Icon(Icons.Default.BrandingWatermark, contentDescription = null)
                        Spacer(Modifier.width(10.dp))
                        Text(strings.watermarkApplyBtn, style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfToImagesScreen(
    allDocuments: List<PdfDocumentEntity>,
    preselectedDocId: Long?,
    isBusy: Boolean,
    onBack: () -> Unit,
    onExportImages: (
        sourceDoc: PdfDocumentEntity,
        startPage: Int,
        endPage: Int,
        format: ExportImageFormat
    ) -> Unit
) {
    val strings = LocalAppStrings.current
    var selectedDoc by remember(allDocuments, preselectedDocId) {
        mutableStateOf(
            allDocuments.firstOrNull { it.id == preselectedDocId } ?: allDocuments.firstOrNull()
        )
    }
    val maxPages = (selectedDoc?.pageCount ?: 1).coerceAtLeast(1)
    var startPage by remember(selectedDoc?.id) { mutableIntStateOf(1) }
    var endPage by remember(selectedDoc?.id) { mutableIntStateOf(maxPages) }
    var format by remember { mutableStateOf(ExportImageFormat.PNG) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = strings.pdfToImagesTitle,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("pdf_to_images_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = strings.back)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                DocumentSelectorStrip(
                    title = strings.sourceDocument,
                    documents = allDocuments,
                    selectedId = selectedDoc?.id,
                    onSelect = { doc ->
                        selectedDoc = doc
                        startPage = 1
                        endPage = doc.pageCount.coerceAtLeast(1)
                    }
                )
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = strings.pdfToImagesFormat,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ExportImageFormat.entries.forEach { fmt ->
                            FilterChip(
                                selected = format == fmt,
                                onClick = { format = fmt },
                                label = { Text(fmt.label) },
                                modifier = Modifier.testTag("export_fmt_${fmt.extension}")
                            )
                        }
                    }
                }
            }

            if (selectedDoc != null) {
                item {
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = strings.splitRangeLabel,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                PageStepperBox(
                                    label = strings.fromPage,
                                    value = startPage,
                                    min = 1,
                                    max = endPage,
                                    onValueChange = { startPage = it },
                                    modifier = Modifier.weight(1f)
                                )
                                PageStepperBox(
                                    label = strings.toPage,
                                    value = endPage,
                                    min = startPage,
                                    max = maxPages,
                                    onValueChange = { endPage = it },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }

                item {
                    val count = (endPage - startPage + 1).coerceAtLeast(1)
                    Button(
                        enabled = !isBusy,
                        onClick = {
                            selectedDoc?.let { doc ->
                                onExportImages(doc, startPage, endPage, format)
                            }
                        },
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp)
                            .testTag("pdf_to_images_export_button")
                    ) {
                        if (isBusy) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        } else {
                            Icon(Icons.Default.Image, contentDescription = null)
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = "${strings.pdfToImagesExportBtn} ($count)",
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NUpPdfScreen(
    allDocuments: List<PdfDocumentEntity>,
    preselectedDocId: Long?,
    isBusy: Boolean,
    onBack: () -> Unit,
    onGenerate: (sourceDoc: PdfDocumentEntity, pagesPerSheet: Int) -> Unit
) {
    val strings = LocalAppStrings.current
    var selectedDoc by remember(allDocuments, preselectedDocId) {
        mutableStateOf(
            allDocuments.firstOrNull { it.id == preselectedDocId } ?: allDocuments.firstOrNull()
        )
    }
    var pagesPerSheet by remember { mutableIntStateOf(4) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = strings.nUpTitle,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("nup_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = strings.back)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                DocumentSelectorStrip(
                    title = strings.sourceDocument,
                    documents = allDocuments,
                    selectedId = selectedDoc?.id,
                    onSelect = { doc -> selectedDoc = doc }
                )
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = strings.nUpPagesPerSheetLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        listOf(2, 4, 6, 9).forEach { n ->
                            FilterChip(
                                selected = pagesPerSheet == n,
                                onClick = { pagesPerSheet = n },
                                label = { Text("$n") },
                                modifier = Modifier.testTag("nup_chip_$n")
                            )
                        }
                    }
                }
            }

            if (selectedDoc != null) {
                item {
                    Button(
                        enabled = !isBusy,
                        onClick = {
                            selectedDoc?.let { doc -> onGenerate(doc, pagesPerSheet) }
                        },
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp)
                            .testTag("nup_generate_button")
                    ) {
                        if (isBusy) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        } else {
                            Icon(Icons.Default.GridView, contentDescription = null)
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = strings.nUpGenerateBtn,
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DocumentSelectorStrip(
    title: String,
    documents: List<PdfDocumentEntity>,
    selectedId: Long?,
    onSelect: (PdfDocumentEntity) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(documents, key = { it.id }) { doc ->
                val isSelected = doc.id == selectedId
                Card(
                    onClick = { onSelect(doc) },
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = if (isSelected) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surface
                    ),
                    border = BorderStroke(
                        width = if (isSelected) 2.dp else 1.dp,
                        color = if (isSelected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.outlineVariant
                    ),
                    modifier = Modifier.width(172.dp)
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = doc.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "${doc.pageCount} ${LocalAppStrings.current.pagesLabel}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PageStepperBox(
    label: String,
    value: Int,
    min: Int,
    max: Int,
    onValueChange: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                IconButton(
                    enabled = value > min,
                    onClick = { if (value > min) onValueChange(value - 1) }
                ) {
                    Icon(Icons.Default.Remove, contentDescription = null)
                }
                Text(
                    text = "$value",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                IconButton(
                    enabled = value < max,
                    onClick = { if (value < max) onValueChange(value + 1) }
                ) {
                    Icon(Icons.Default.Add, contentDescription = null)
                }
            }
        }
    }
}
