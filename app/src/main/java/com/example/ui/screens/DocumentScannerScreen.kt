package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import com.example.data.PageSizePreset
import com.example.data.ScanFilterMode
import com.example.data.ScanOutputFormat
import com.example.data.ScannedPageItem
import com.example.pdf.PdfEngine
import com.example.ui.i18n.LocalAppStrings
import com.example.ui.rememberDocumentScanLauncher

// The Clean filters come first in the chip row, as the recommended choice.
private val SCAN_FILTER_CHIPS: List<ScanFilterMode> = listOf(ScanFilterMode.CLEAN, ScanFilterMode.NATURAL, ScanFilterMode.CLEAN_GRAY)
    .let { first -> first + (ScanFilterMode.entries - first.toSet()) }

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DocumentScannerScreen(
    isBusy: Boolean,
    showBackButton: Boolean,
    onBack: () -> Unit,
    onCompileScan: (title: String, pages: List<ScannedPageItem>, pageSize: PageSizePreset) -> Unit,
    onSaveImagesToGallery: (title: String, pages: List<ScannedPageItem>, onMessage: (String) -> Unit) -> Unit,
    onShareScan: (title: String, pages: List<ScannedPageItem>, format: ScanOutputFormat, pageSize: PageSizePreset, onMessage: (String) -> Unit) -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val context = LocalContext.current

    val docTitle = rememberSaveable { "Scan_${java.text.SimpleDateFormat("MMdd_HHmm", java.util.Locale.US).format(java.util.Date())}" }
    var scannedPages by rememberSaveable(stateSaver = ScannedPagesSaver) { mutableStateOf(emptyList()) }
    var activePageIndex by rememberSaveable { mutableIntStateOf(0) }
    var defaultFilter by rememberSaveable { mutableStateOf(ScanFilterMode.CLEAN) }
    var defaultIntensity by rememberSaveable { mutableIntStateOf(100) }
    var defaultSharpen by rememberSaveable { mutableIntStateOf(0) }
    val pageSize = PageSizePreset.A4
    var showFinishSheet by rememberSaveable { mutableStateOf(false) }
    var sheetMessage by remember { mutableStateOf<String?>(null) }
    var pendingCameraUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var cameraDeniedBanner by remember { mutableStateOf(false) }
    // The page whose crop dialog is open. A single new photo opens it by itself.
    var cropPageId by rememberSaveable { mutableStateOf<String?>(null) }

    val importer = rememberPhotoImporter(autoCrop = true) { uris, crops ->
        val added = PdfEngine.mapScanPagesToItems(uris, defaultFilter, defaultIntensity, defaultSharpen)
            .mapIndexed { i, page -> page.withImportCrop(crops.getOrNull(i)) }
        scannedPages = scannedPages + added
        activePageIndex = scannedPages.lastIndex
        if (cropPageId == null) cropPageId = added.singleOrNull()?.id
    }

    val applyToAll = rememberApplyToAll(
        pages = { scannedPages },
        onPages = { scannedPages = it },
        defaults = { ScanLook(defaultFilter, defaultIntensity, defaultSharpen) },
        onDefaults = {
            defaultFilter = it.filterMode
            defaultIntensity = it.intensity
            defaultSharpen = it.sharpen
        }
    )

    val takePictureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = pendingCameraUri
        pendingCameraUri = null
        if (success && uri != null) importer.import(listOf(uri))
    }

    val launchCameraCapture = {
        val uri = PdfEngine.createCameraCaptureUri(context)
        pendingCameraUri = uri
        takePictureLauncher.launch(uri)
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            cameraDeniedBanner = false
            launchCameraCapture()
        } else {
            cameraDeniedBanner = true
        }
    }

    val pickImagesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 30)
    ) { uris -> importer.import(uris) }

    val scanLauncher = rememberDocumentScanLauncher(
        onPagesCaptured = { uris ->
            val added = PdfEngine.mapScanPagesToItems(uris, defaultFilter, defaultIntensity, defaultSharpen)
            scannedPages = scannedPages + added
            activePageIndex = scannedPages.lastIndex
        },
        onUnavailable = {
            val hasPerm = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED
            if (hasPerm) {
                cameraDeniedBanner = false
                launchCameraCapture()
            } else {
                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            }
        }
    )

    val safeActiveIndex = activePageIndex.coerceIn(0, (scannedPages.size - 1).coerceAtLeast(0))
    val activePage = scannedPages.getOrNull(safeActiveIndex)

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = strings.scannerTitle,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    if (showBackButton) {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.testTag("scanner_back_button")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = strings.back)
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        snackbarHost = { SnackbarHost(applyToAll.snackbar) },
        containerColor = MaterialTheme.colorScheme.background,
        modifier = modifier.fillMaxSize()
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 104.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Dual Capture Action Bar (Camera + Photo Picker)
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Button(
                        onClick = { scanLauncher() },
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(54.dp)
                            .testTag("scanner_camera_button")
                    ) {
                        Icon(Icons.Default.AddAPhoto, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(strings.scannerCameraBtn, maxLines = 1)
                    }

                    FilledTonalButton(
                        onClick = {
                            pickImagesLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(54.dp)
                            .testTag("scanner_gallery_button")
                    ) {
                        Icon(Icons.Default.PhotoLibrary, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(strings.scannerGalleryBtn, maxLines = 1)
                    }
                }
            }

            if (importer.isImporting) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("scanner_import_progress"),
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

            if (activePage == null) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(24.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                        ),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 40.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(72.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primaryContainer),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DocumentScanner,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(34.dp)
                                )
                            }
                            Text(
                                text = strings.scannerTitle,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                text = strings.scannerEmptyHint,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            } else {
                // Live Filtered Preview Stage
                item {
                    // Hold state is transient: scoped to the page, never saved across recreation.
                    var compareHeld by remember(activePage.id) { mutableStateOf(false) }
                    Card(
                        modifier = Modifier.fillMaxWidth().testTag("scanner_page_card"),
                        shape = RoundedCornerShape(24.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                        ),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            // Wraps: the label and five buttons do not fit one line on a narrow phone.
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
                                        text = "${strings.onPageLabel} ${safeActiveIndex + 1} / ${scannedPages.size}",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                    )
                                }

                                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    IconButton(
                                        onClick = {
                                            scannedPages = scannedPages.mapIndexed { idx, item ->
                                                if (idx == safeActiveIndex) {
                                                    item.copy(rotationDegrees = (item.rotationDegrees + 90) % 360)
                                                } else item
                                            }
                                        },
                                        modifier = Modifier.testTag("scanner_rotate_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.RotateRight,
                                            contentDescription = strings.scannerRotate
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            cropPageId = activePage.id
                                        },
                                        modifier = Modifier.testTag("scanner_crop_button")
                                    ) {
                                        Icon(Icons.Default.Crop, contentDescription = strings.scanCropBtn())
                                    }
                                    CompareHoldButton(
                                        held = compareHeld,
                                        onHoldChange = { compareHeld = it },
                                        modifier = Modifier.testTag("scanner_compare_button")
                                    )
                                    IconButton(
                                        enabled = safeActiveIndex > 0,
                                        onClick = {
                                            if (safeActiveIndex > 0) {
                                                val list = scannedPages.toMutableList()
                                                val item = list.removeAt(safeActiveIndex)
                                                list.add(safeActiveIndex - 1, item)
                                                scannedPages = list
                                                activePageIndex = safeActiveIndex - 1
                                            }
                                        },
                                        modifier = Modifier.testTag("scanner_move_up_button")
                                    ) {
                                        Icon(Icons.Default.ArrowUpward, contentDescription = null)
                                    }
                                    IconButton(
                                        enabled = safeActiveIndex < scannedPages.lastIndex,
                                        onClick = {
                                            if (safeActiveIndex < scannedPages.lastIndex) {
                                                val list = scannedPages.toMutableList()
                                                val item = list.removeAt(safeActiveIndex)
                                                list.add(safeActiveIndex + 1, item)
                                                scannedPages = list
                                                activePageIndex = safeActiveIndex + 1
                                            }
                                        },
                                        modifier = Modifier.testTag("scanner_move_down_button")
                                    ) {
                                        Icon(Icons.Default.ArrowDownward, contentDescription = null)
                                    }
                                    IconButton(
                                        onClick = {
                                            val list = scannedPages.toMutableList()
                                            list.removeAt(safeActiveIndex)
                                            scannedPages = list
                                            activePageIndex = (safeActiveIndex - 1).coerceAtLeast(0)
                                        },
                                        modifier = Modifier.testTag("scanner_delete_page_button")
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
                                    .aspectRatio(0.76f)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(MaterialTheme.colorScheme.surface),
                                contentAlignment = Alignment.Center
                            ) {
                                ScanPagePreview(
                                    item = activePage,
                                    contentDescription = "${strings.onPageLabel} ${safeActiveIndex + 1}",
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
                        }
                    }
                }

                // Scan Enhancement Filters
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.AutoFixHigh,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = strings.scannerFilterLabel,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(SCAN_FILTER_CHIPS) { mode ->
                                FilterChip(
                                    selected = activePage.filterMode == mode,
                                    onClick = {
                                        defaultFilter = mode
                                        scannedPages = scannedPages.mapIndexed { idx, item ->
                                            if (idx == safeActiveIndex) item.copy(filterMode = mode) else item
                                        }
                                    },
                                    label = { Text(strings.scanFilterLabel(mode)) },
                                    modifier = Modifier.testTag("scan_filter_${mode.name.lowercase()}")
                                )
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
                                scannedPages = scannedPages.mapIndexed { idx, item ->
                                    if (idx == safeActiveIndex) item.copy(filterIntensityPercent = intValue) else item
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
                                scannedPages = scannedPages.mapIndexed { idx, item ->
                                    if (idx == safeActiveIndex) item.copy(sharpenPercent = intValue) else item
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
                        ApplyToAllButton(scannedPages, activePage) { applyToAll.apply(activePage.id) }
                    }
                }

                // Scanned Pages Strip
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "${strings.scannerPagesCount} (${scannedPages.size})",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            itemsIndexed(scannedPages, key = { _, item -> item.id }) { idx, item ->
                                val isSelected = idx == safeActiveIndex
                                val itemMatrix = remember(item.filterMode, item.filterIntensityPercent) {
                                    ColorMatrix(
                                        PdfEngine.lerpColorMatrix(
                                            PdfEngine.scanFilterColorMatrix(item.filterMode),
                                            item.filterIntensityPercent
                                        ).array
                                    )
                                }
                                Card(
                                    shape = RoundedCornerShape(14.dp),
                                    border = BorderStroke(
                                        width = if (isSelected) 2.5.dp else 1.dp,
                                        color = if (isSelected) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.outlineVariant
                                    ),
                                    modifier = Modifier
                                        .size(width = 76.dp, height = 104.dp)
                                        .clickable { activePageIndex = idx }
                                        .testTag("scanned_thumb_$idx")
                                ) {
                                    Box(modifier = Modifier.fillMaxSize()) {
                                        AsyncImage(
                                            model = item.uri,
                                            contentDescription = "${strings.onPageLabel} ${idx + 1}",
                                            contentScale = ContentScale.Crop,
                                            colorFilter = ColorFilter.colorMatrix(itemMatrix),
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
                                                color = MaterialTheme.colorScheme.onPrimary,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Compile CTA
                item {
                    Button(
                        enabled = !isBusy && !importer.isImporting && scannedPages.isNotEmpty(),
                        onClick = { showFinishSheet = true },
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp)
                            .testTag("scanner_compile_button")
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
                                text = strings.scanDoneBtn(scannedPages.size),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }

    scannedPages.firstOrNull { it.id == cropPageId }?.let { page ->
        CropPageDialog(
            item = page,
            onApply = { quad ->
                scannedPages = scannedPages.map { if (it.id == page.id) it.withCrop(quad) else it }
                cropPageId = null
            },
            onDismiss = { cropPageId = null }
        )
    }

    if (showFinishSheet) {
        ScanFinishSheet(
            pageCount = scannedPages.size,
            initialTitle = docTitle,
            initialPageSize = pageSize,
            isBusy = isBusy || importer.isImporting,
            onSaveToLibrary = { t, s ->
                showFinishSheet = false
                sheetMessage = null
                onCompileScan(t.trim(), scannedPages, s)
            },
            statusMessage = sheetMessage,
            onSaveToGallery = { t ->
                sheetMessage = null
                onSaveImagesToGallery(t.trim(), scannedPages) { sheetMessage = it }
            },
            onShare = { t, f, s ->
                sheetMessage = null
                onShareScan(t.trim(), scannedPages, f, s) { sheetMessage = it }
            },
            onDismiss = {
                showFinishSheet = false
                sheetMessage = null
            }
        )
    }
}
