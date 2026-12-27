package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import com.example.audio.UiSoundType
import com.example.data.PageSizePreset
import com.example.data.ScanFilterMode
import com.example.data.ScanOutputFormat
import com.example.data.ScannedPageItem
import com.example.pdf.PdfEngine
import com.example.ui.components.rememberUiFeedbackAction
import com.example.ui.components.tactileClickable
import com.example.ui.i18n.LocalAppStrings
import com.example.ui.rememberDocumentScanLauncher
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class CameraCapturePreset(
    val defaultFilter: ScanFilterMode,
    val icon: ImageVector
) {
    DOCUMENT(ScanFilterMode.CLEAN, Icons.Default.Description),
    ID_CARD(ScanFilterMode.WARM_ARCHIVE, Icons.Default.Badge),
    PHOTO(ScanFilterMode.ORIGINAL, Icons.Default.PhotoCamera)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuickCameraScreen(
    isBusy: Boolean,
    onCompileCapture: (title: String, pages: List<ScannedPageItem>, pageSize: PageSizePreset) -> Unit,
    onSaveImagesToGallery: (title: String, pages: List<ScannedPageItem>, onMessage: (String) -> Unit) -> Unit,
    onShareScan: (title: String, pages: List<ScannedPageItem>, format: ScanOutputFormat, pageSize: PageSizePreset, onMessage: (String) -> Unit) -> Unit,
    onOpenScannerTab: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val context = LocalContext.current
    val playNav = rememberUiFeedbackAction(UiSoundType.NAV)
    val playToggle = rememberUiFeedbackAction(UiSoundType.TOGGLE)

    var selectedPreset by rememberSaveable { mutableStateOf(CameraCapturePreset.DOCUMENT) }
    var defaultIntensity by rememberSaveable { mutableIntStateOf(100) }
    var defaultSharpen by rememberSaveable { mutableIntStateOf(0) }
    var capturedPages by rememberSaveable(stateSaver = ScannedPagesSaver) { mutableStateOf(emptyList()) }
    var activeIndex by rememberSaveable { mutableIntStateOf(0) }
    val docTitle = rememberSaveable {
        "CamPDF_${SimpleDateFormat("MMdd_HHmm", Locale.US).format(Date())}"
    }
    var showFinishSheet by rememberSaveable { mutableStateOf(false) }
    var sheetMessage by remember { mutableStateOf<String?>(null) }
    var pendingCaptureUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var cameraDeniedBanner by remember { mutableStateOf(false) }
    // The page whose crop dialog is open. A single new photo opens it by itself.
    var cropPageId by rememberSaveable { mutableStateOf<String?>(null) }

    val importer = rememberPhotoImporter(autoCrop = selectedPreset != CameraCapturePreset.PHOTO) { uris, crops ->
        val added = PdfEngine.mapScanPagesToItems(uris, selectedPreset.defaultFilter, defaultIntensity, defaultSharpen)
            .mapIndexed { i, page -> page.withImportCrop(crops.getOrNull(i)) }
        capturedPages = capturedPages + added
        activeIndex = capturedPages.lastIndex
        if (cropPageId == null) cropPageId = added.singleOrNull()?.id
    }

    val applyToAll = rememberApplyToAll(pages = { capturedPages }, onPages = { capturedPages = it })

    val takePictureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = pendingCaptureUri
        pendingCaptureUri = null
        if (success && uri != null) importer.import(listOf(uri))
    }

    val launchCamera = {
        val uri = PdfEngine.createCameraCaptureUri(context)
        pendingCaptureUri = uri
        takePictureLauncher.launch(uri)
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            cameraDeniedBanner = false
            launchCamera()
        } else {
            cameraDeniedBanner = true
        }
    }

    val pickImagesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 25)
    ) { uris -> importer.import(uris) }

    val scanLauncher = rememberDocumentScanLauncher(
        onPagesCaptured = { uris ->
            val added = PdfEngine.mapScanPagesToItems(
                uris,
                selectedPreset.defaultFilter,
                defaultIntensity,
                defaultSharpen
            )
            capturedPages = capturedPages + added
            activeIndex = capturedPages.lastIndex
        },
        onUnavailable = {
            val hasPerm = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED
            if (hasPerm) {
                cameraDeniedBanner = false
                launchCamera()
            } else {
                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            }
        }
    )

    val triggerCameraCapture = {
        playNav()
        scanLauncher()
    }

    val safeIndex = activeIndex.coerceIn(0, (capturedPages.size - 1).coerceAtLeast(0))
    val activePage = capturedPages.getOrNull(safeIndex)

    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 108.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            // Header
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
                            text = strings.cameraTitle,
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                    }
                    Text(
                        text = strings.cameraSubtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Capture Mode Selector
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(CameraCapturePreset.entries.size) { index ->
                        val preset = CameraCapturePreset.entries[index]
                        val label = when (preset) {
                            CameraCapturePreset.DOCUMENT -> strings.cameraModeDoc
                            CameraCapturePreset.ID_CARD -> strings.cameraModeCard
                            CameraCapturePreset.PHOTO -> strings.cameraModePhoto
                        }
                        FilterChip(
                            selected = selectedPreset == preset,
                            onClick = {
                                playToggle()
                                selectedPreset = preset
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = preset.icon,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = { Text(label) },
                            modifier = Modifier.testTag("camera_mode_${preset.name.lowercase()}")
                        )
                    }
                }
            }

            if (importer.isImporting) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("camera_import_progress"),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
                    }
                }
            }

            if (cameraDeniedBanner) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer
                        ),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Text(
                            text = strings.scannerCameraDenied,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                }
            }

            // Camera Viewfinder Stage OR Active Captured Preview
            item {
                if (activePage == null) {
                    CameraShutterStageCard(
                        presetLabel = when (selectedPreset) {
                            CameraCapturePreset.DOCUMENT -> strings.cameraModeDoc
                            CameraCapturePreset.ID_CARD -> strings.cameraModeCard
                            CameraCapturePreset.PHOTO -> strings.cameraModePhoto
                        },
                        hint = strings.cameraReadyHint,
                        shutterLabel = strings.cameraShutterBtn,
                        onShutterClick = triggerCameraCapture
                    )
                } else {
                    // Hold state is transient: scoped to the page, never saved across recreation.
                    var compareHeld by remember(activePage.id) { mutableStateOf(false) }
                    Card(
                        shape = RoundedCornerShape(24.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                        ),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth().testTag("camera_page_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Surface(
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.align(Alignment.CenterVertically)
                                ) {
                                    Text(
                                        text = "${strings.onPageLabel} ${safeIndex + 1} / ${capturedPages.size}",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                    )
                                }
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    IconButton(
                                        onClick = {
                                            playToggle()
                                            capturedPages = capturedPages.mapIndexed { idx, item ->
                                                if (idx == safeIndex) {
                                                    item.copy(rotationDegrees = (item.rotationDegrees + 90) % 360)
                                                } else item
                                            }
                                        },
                                        modifier = Modifier.testTag("camera_rotate_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.RotateRight,
                                            contentDescription = strings.scannerRotate
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            playToggle()
                                            cropPageId = activePage.id
                                        },
                                        modifier = Modifier.testTag("camera_crop_button")
                                    ) {
                                        Icon(Icons.Default.Crop, contentDescription = strings.scanCropBtn())
                                    }
                                    CompareHoldButton(
                                        held = compareHeld,
                                        onHoldChange = { compareHeld = it },
                                        modifier = Modifier.testTag("camera_compare_button")
                                    )
                                    IconButton(
                                        onClick = {
                                            playToggle()
                                            val next = capturedPages.toMutableList()
                                            next.removeAt(safeIndex)
                                            capturedPages = next
                                            activeIndex = (safeIndex - 1).coerceAtLeast(0)
                                        },
                                        modifier = Modifier.testTag("camera_delete_shot_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Delete,
                                            contentDescription = strings.delete,
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(0.8f)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(MaterialTheme.colorScheme.surface),
                                contentAlignment = Alignment.Center
                            ) {
                                ScanPagePreview(
                                    item = activePage,
                                    contentDescription = "${strings.onPageLabel} ${safeIndex + 1}",
                                    modifier = Modifier.fillMaxSize(),
                                    compareOriginal = compareHeld
                                )
                                if (compareHeld) {
                                    CompareOriginalBadge(Modifier.align(Alignment.TopStart))
                                }
                            }

                            if (activePage.cropNeedsReview) {
                                CropReviewHint(onCrop = { cropPageId = activePage.id })
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Button(
                                    onClick = triggerCameraCapture,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("camera_capture_next_button")
                                ) {
                                    Icon(Icons.Default.AddAPhoto, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(strings.cameraCaptureAnother, maxLines = 1)
                                }
                                FilledTonalButton(
                                    onClick = {
                                        playNav()
                                        pickImagesLauncher.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                        )
                                    },
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("camera_add_gallery_button")
                                ) {
                                    Icon(Icons.Default.PhotoLibrary, contentDescription = strings.scannerGalleryBtn)
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = strings.scanIntensityLabel(),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = "${activePage.filterIntensityPercent}%",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Slider(
                                value = activePage.filterIntensityPercent.toFloat(),
                                onValueChange = { newValue ->
                                    val intValue = newValue.toInt()
                                    defaultIntensity = intValue
                                    capturedPages = capturedPages.mapIndexed { idx, item ->
                                        if (idx == safeIndex) item.copy(filterIntensityPercent = intValue) else item
                                    }
                                },
                                valueRange = 0f..100f,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("scan_intensity_slider")
                            )

                            val sharpenEnabled = scanSharpenEnabled(activePage.filterMode, activePage.filterIntensityPercent)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = strings.scanSharpenLabel(),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (sharpenEnabled) MaterialTheme.colorScheme.onSurfaceVariant
                                    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                                )
                                Text(
                                    text = "${activePage.sharpenPercent}%",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (sharpenEnabled) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                                )
                            }
                            Slider(
                                value = activePage.sharpenPercent.toFloat(),
                                onValueChange = { newValue ->
                                    val intValue = newValue.toInt()
                                    defaultSharpen = intValue
                                    capturedPages = capturedPages.mapIndexed { idx, item ->
                                        if (idx == safeIndex) item.copy(sharpenPercent = intValue) else item
                                    }
                                },
                                valueRange = 0f..100f,
                                enabled = sharpenEnabled,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("scan_sharpen_slider")
                            )
                            if (!sharpenEnabled) {
                                Text(
                                    text = strings.scanSharpenDisabledHint(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            ApplyToAllButton(capturedPages, activePage) { applyToAll.apply(activePage.id) }
                        }
                    }
                }
            }

            // Secondary quick actions when empty
            if (capturedPages.isEmpty()) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        FilledTonalButton(
                            onClick = {
                                playNav()
                                pickImagesLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            },
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(50.dp)
                                .testTag("camera_empty_gallery_button")
                        ) {
                            Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(strings.scannerGalleryBtn, maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = {
                                playNav()
                                onOpenScannerTab()
                            },
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(50.dp)
                                .testTag("camera_open_scanner_button")
                        ) {
                            Icon(Icons.Default.DocumentScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(strings.cameraOpenScanner, maxLines = 1)
                        }
                    }
                }
            } else {
                // Thumbnail strip
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "${strings.cameraCapturedLabel} (${capturedPages.size})",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            itemsIndexed(capturedPages, key = { _, item -> item.id }) { idx, item ->
                                val isSelected = idx == safeIndex
                                Card(
                                    shape = RoundedCornerShape(14.dp),
                                    border = BorderStroke(
                                        width = if (isSelected) 2.5.dp else 1.dp,
                                        color = if (isSelected) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.outlineVariant
                                    ),
                                    modifier = Modifier
                                        .size(width = 72.dp, height = 96.dp)
                                        .clickable { activeIndex = idx }
                                        .testTag("camera_thumb_$idx")
                                ) {
                                    Box(modifier = Modifier.fillMaxSize()) {
                                        AsyncImage(
                                            model = item.uri,
                                            contentDescription = "${strings.onPageLabel} ${idx + 1}",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .graphicsLayer { rotationZ = item.rotationDegrees.toFloat() }
                                        )
                                        if (item.cropNeedsReview) {
                                            CropReviewBadge(Modifier.align(Alignment.TopEnd))
                                        }
                                        Surface(
                                            color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.65f),
                                            shape = RoundedCornerShape(topEnd = 8.dp),
                                            modifier = Modifier.align(Alignment.BottomStart)
                                        ) {
                                            Text(
                                                text = "${idx + 1}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = Color.White,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Done CTA
                item {
                    Button(
                        enabled = !isBusy && !importer.isImporting && capturedPages.isNotEmpty(),
                        onClick = {
                            playNav()
                            showFinishSheet = true
                        },
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp)
                            .testTag("camera_save_pdf_button")
                    ) {
                        if (isBusy) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        } else {
                            Icon(Icons.Default.PictureAsPdf, contentDescription = null)
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = strings.scanDoneBtn(capturedPages.size),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
        SnackbarHost(applyToAll.snackbar, Modifier.align(Alignment.BottomCenter))
    }

    capturedPages.firstOrNull { it.id == cropPageId }?.let { page ->
        CropPageDialog(
            item = page,
            onApply = { quad ->
                capturedPages = capturedPages.map { if (it.id == page.id) it.withCrop(quad) else it }
                cropPageId = null
            },
            onDismiss = { cropPageId = null }
        )
    }

    if (showFinishSheet) {
        ScanFinishSheet(
            pageCount = capturedPages.size,
            initialTitle = docTitle,
            initialPageSize = PageSizePreset.A4,
            isBusy = isBusy || importer.isImporting,
            onSaveToLibrary = { t, s ->
                showFinishSheet = false
                sheetMessage = null
                onCompileCapture(t.trim(), capturedPages, s)
            },
            statusMessage = sheetMessage,
            onSaveToGallery = { t ->
                sheetMessage = null
                onSaveImagesToGallery(t.trim(), capturedPages) { sheetMessage = it }
            },
            onShare = { t, f, s ->
                sheetMessage = null
                onShareScan(t.trim(), capturedPages, f, s) { sheetMessage = it }
            },
            onDismiss = {
                showFinishSheet = false
                sheetMessage = null
            }
        )
    }
}

@Composable
private fun CameraShutterStageCard(
    presetLabel: String,
    hint: String,
    shutterLabel: String,
    onShutterClick: () -> Unit
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val accentColor = MaterialTheme.colorScheme.tertiary

    Card(
        shape = RoundedCornerShape(28.dp),
        border = BorderStroke(1.dp, primaryColor.copy(alpha = 0.35f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.linearGradient(
                        colors = listOf(
                            Color(0xFF151922),
                            Color(0xFF1E2635),
                            Color(0xFF131822)
                        )
                    )
                )
                .padding(20.dp)
        ) {
            // Subtle viewfinder corner framing guides
            Canvas(
                modifier = Modifier
                    .matchParentSize()
                    .padding(4.dp)
            ) {
                val cornerLen = 28.dp.toPx()
                val stroke = 2.8.dp.toPx()
                val guideColor = Color.White.copy(alpha = 0.45f)
                // Top-left
                drawLine(guideColor, Offset(0f, 0f), Offset(cornerLen, 0f), stroke, StrokeCap.Round)
                drawLine(guideColor, Offset(0f, 0f), Offset(0f, cornerLen), stroke, StrokeCap.Round)
                // Top-right
                drawLine(guideColor, Offset(size.width, 0f), Offset(size.width - cornerLen, 0f), stroke, StrokeCap.Round)
                drawLine(guideColor, Offset(size.width, 0f), Offset(size.width, cornerLen), stroke, StrokeCap.Round)
                // Bottom-left
                drawLine(guideColor, Offset(0f, size.height), Offset(cornerLen, size.height), stroke, StrokeCap.Round)
                drawLine(guideColor, Offset(0f, size.height), Offset(0f, size.height - cornerLen), stroke, StrokeCap.Round)
                // Bottom-right
                drawLine(guideColor, Offset(size.width, size.height), Offset(size.width - cornerLen, size.height), stroke, StrokeCap.Round)
                drawLine(guideColor, Offset(size.width, size.height), Offset(size.width, size.height - cornerLen), stroke, StrokeCap.Round)
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 22.dp, horizontal = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = primaryColor.copy(alpha = 0.25f),
                    border = BorderStroke(1.dp, primaryColor.copy(alpha = 0.6f))
                ) {
                    Text(
                        text = presetLabel,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                    )
                }

                // Tactile glowing shutter ring button
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(104.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.radialGradient(
                                colors = listOf(
                                    primaryColor.copy(alpha = 0.45f),
                                    accentColor.copy(alpha = 0.12f)
                                )
                            )
                        )
                        .tactileClickable(soundType = UiSoundType.NAV, onClick = onShutterClick)
                        .testTag("camera_shutter_button")
                ) {
                    Surface(
                        shape = CircleShape,
                        color = Color.White,
                        border = BorderStroke(3.dp, primaryColor),
                        shadowElevation = 6.dp,
                        modifier = Modifier.size(78.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.CameraAlt,
                                contentDescription = shutterLabel,
                                tint = primaryColor,
                                modifier = Modifier.size(36.dp)
                            )
                        }
                    }
                }

                Text(
                    text = shutterLabel,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )

                Text(
                    text = hint,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.78f),
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}
