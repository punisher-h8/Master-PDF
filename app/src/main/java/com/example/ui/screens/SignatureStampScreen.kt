package com.example.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.NavigateBefore
import androidx.compose.material.icons.automirrored.filled.NavigateNext
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Draw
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.InkStroke
import com.example.data.NormalizedPoint
import com.example.data.PdfDocumentEntity
import com.example.data.SavedSignatureEntity
import com.example.data.SignatureStampRequest
import com.example.data.StrokeSerializer
import com.example.pdf.PdfSessionRenderer
import com.example.ui.i18n.LocalAppStrings
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val SIGNATURE_INK_COLORS = listOf(
    0xFF14181F.toInt(), // Deep Ink Black
    0xFF1D4ED8.toInt(), // Signature Navy
    0xFFB83B32.toInt()  // Crimson Seal
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SignatureStampScreen(
    allDocuments: List<PdfDocumentEntity>,
    savedSignatures: List<SavedSignatureEntity>,
    preselectedDocId: Long?,
    isBusy: Boolean,
    onSaveSignature: (name: String, strokes: List<InkStroke>) -> Unit,
    onDeleteSignature: (Long) -> Unit,
    onApplySignature: (title: String, sourceDoc: PdfDocumentEntity, request: SignatureStampRequest) -> Unit,
    onBack: () -> Unit
) {
    val strings = LocalAppStrings.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var selectedDoc by remember(allDocuments, preselectedDocId) {
        mutableStateOf(
            allDocuments.firstOrNull { it.id == preselectedDocId } ?: allDocuments.firstOrNull()
        )
    }
    var pageIndex by remember(selectedDoc?.id) { mutableIntStateOf(0) }
    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var renderer by remember { mutableStateOf<PdfSessionRenderer?>(null) }

    var signatureStrokes by remember { mutableStateOf<List<InkStroke>>(emptyList()) }
    var activePoints by remember { mutableStateOf<List<NormalizedPoint>>(emptyList()) }
    var selectedInkArgb by remember { mutableIntStateOf(SIGNATURE_INK_COLORS.first()) }

    var centerX by remember { mutableFloatStateOf(0.72f) }
    var centerY by remember { mutableFloatStateOf(0.84f) }
    var widthFraction by remember { mutableFloatStateOf(0.32f) }

    var textStamp by remember { mutableStateOf("") }
    var includeDate by remember { mutableStateOf(true) }
    var applyAllPages by remember { mutableStateOf(false) }
    var outputTitle by remember(selectedDoc?.id) {
        mutableStateOf(selectedDoc?.let { "${it.title} (Signed)" } ?: "")
    }
    var showSaveSigDialog by remember { mutableStateOf(false) }
    var newSigName by remember { mutableStateOf("") }

    LaunchedEffect(selectedDoc?.id, selectedDoc?.uriString) {
        val doc = selectedDoc ?: return@LaunchedEffect
        renderer?.close()
        renderer = PdfSessionRenderer.open(context, doc)
        pageIndex = 0
        previewBitmap = renderer?.renderPage(0, 820)
    }

    LaunchedEffect(renderer, pageIndex) {
        val activeRenderer = renderer ?: return@LaunchedEffect
        previewBitmap = activeRenderer.renderPage(pageIndex, 820)
    }

    DisposableEffect(Unit) {
        onDispose {
            val toClose = renderer
            if (toClose != null) scope.launch { toClose.close() }
        }
    }

    val todayFormatted = remember {
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(strings.toolSignatureTitle, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("signature_back_btn")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = strings.back)
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Document selector strip
            if (allDocuments.isNotEmpty()) {
                Text(
                    text = strings.sourceDocument,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(allDocuments, key = { it.id }) { doc ->
                        FilterChip(
                            selected = selectedDoc?.id == doc.id,
                            onClick = { selectedDoc = doc },
                            label = { Text(doc.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            modifier = Modifier.testTag("sig_doc_chip_${doc.id}")
                        )
                    }
                }
            }

            // Live interactive PDF page preview with draggable signature box
            selectedDoc?.let { doc ->
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = strings.signaturePlacementHint,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f)
                            )
                            if (doc.pageCount > 1) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(
                                        onClick = { if (pageIndex > 0) pageIndex-- },
                                        enabled = pageIndex > 0
                                    ) {
                                        Icon(Icons.AutoMirrored.Filled.NavigateBefore, contentDescription = null)
                                    }
                                    Text(
                                        text = "${pageIndex + 1} / ${doc.pageCount}",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    IconButton(
                                        onClick = { if (pageIndex < doc.pageCount - 1) pageIndex++ },
                                        enabled = pageIndex < doc.pageCount - 1
                                    ) {
                                        Icon(Icons.AutoMirrored.Filled.NavigateNext, contentDescription = null)
                                    }
                                }
                            }
                        }

                        val bmp = previewBitmap
                        val aspect = if (bmp != null && bmp.height > 0) {
                            (bmp.width.toFloat() / bmp.height.toFloat()).coerceIn(0.55f, 1.5f)
                        } else 0.72f

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(aspect)
                                .clip(RoundedCornerShape(12.dp))
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                                .background(Color.White)
                                .pointerInput(Unit) {
                                    detectTapGestures { offset ->
                                        if (size.width > 0 && size.height > 0) {
                                            centerX = (offset.x / size.width).coerceIn(0.12f, 0.88f)
                                            centerY = (offset.y / size.height).coerceIn(0.10f, 0.90f)
                                        }
                                    }
                                }
                                .pointerInput(Unit) {
                                    detectDragGestures { change, dragAmount ->
                                        change.consume()
                                        if (size.width > 0 && size.height > 0) {
                                            centerX = (centerX + dragAmount.x / size.width).coerceIn(0.12f, 0.88f)
                                            centerY = (centerY + dragAmount.y / size.height).coerceIn(0.10f, 0.90f)
                                        }
                                    }
                                }
                                .testTag("signature_page_preview")
                        ) {
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = doc.title,
                                    contentScale = ContentScale.FillBounds,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                            }

                            // Live overlay of placed signature + bounding frame
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val boxW = size.width * widthFraction
                                val boxH = boxW * 0.42f
                                val left = (size.width * centerX - boxW / 2f).coerceIn(4f, (size.width - boxW - 4f).coerceAtLeast(4f))
                                val top = (size.height * centerY - boxH / 2f).coerceIn(4f, (size.height - boxH - 4f).coerceAtLeast(4f))

                                drawRect(
                                    color = Color(0x22B83B32),
                                    topLeft = Offset(left, top),
                                    size = Size(boxW, boxH)
                                )
                                drawRect(
                                    color = Color(selectedInkArgb).copy(alpha = 0.7f),
                                    topLeft = Offset(left, top),
                                    size = Size(boxW, boxH),
                                    style = Stroke(width = 2.5f)
                                )

                                signatureStrokes.forEach { stroke ->
                                    val pts = stroke.points
                                    if (pts.size > 1) {
                                        val path = Path().apply {
                                            moveTo(left + pts[0].x * boxW, top + pts[0].y * boxH)
                                            for (i in 1 until pts.size) {
                                                lineTo(left + pts[i].x * boxW, top + pts[i].y * boxH)
                                            }
                                        }
                                        drawPath(
                                            path = path,
                                            color = Color(selectedInkArgb),
                                            style = Stroke(
                                                width = (boxW * 0.025f).coerceIn(2f, 6f),
                                                cap = StrokeCap.Round,
                                                join = StrokeJoin.Round
                                            )
                                        )
                                    }
                                }
                            }
                        }

                        // Size slider
                        Column {
                            Text(
                                text = "${strings.signatureSizeLabel}: ${(widthFraction * 100).toInt()}%",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Slider(
                                value = widthFraction,
                                onValueChange = { widthFraction = it },
                                valueRange = 0.16f..0.64f
                            )
                        }
                    }
                }
            }

            // Handwritten Signature Pad
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.Draw, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text(
                                text = strings.signaturePadHint,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SIGNATURE_INK_COLORS.forEach { argb ->
                                val selected = selectedInkArgb == argb
                                Box(
                                    modifier = Modifier
                                        .size(26.dp)
                                        .clip(CircleShape)
                                        .background(Color(argb))
                                        .border(
                                            width = if (selected) 2.5.dp else 1.dp,
                                            color = if (selected) MaterialTheme.colorScheme.primary else Color.LightGray,
                                            shape = CircleShape
                                        )
                                        .clickable { selectedInkArgb = argb },
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (selected) {
                                        Icon(
                                            Icons.Default.Check,
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(155.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFFFCFBF8))
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                            .pointerInput(selectedInkArgb) {
                                detectDragGestures(
                                    onDragStart = { start ->
                                        if (size.width > 0 && size.height > 0) {
                                            activePoints = listOf(
                                                NormalizedPoint(
                                                    (start.x / size.width).coerceIn(0f, 1f),
                                                    (start.y / size.height).coerceIn(0f, 1f)
                                                )
                                            )
                                        }
                                    },
                                    onDrag = { change, _ ->
                                        change.consume()
                                        val pos = change.position
                                        if (size.width > 0 && size.height > 0) {
                                            activePoints = activePoints + NormalizedPoint(
                                                (pos.x / size.width).coerceIn(0f, 1f),
                                                (pos.y / size.height).coerceIn(0f, 1f)
                                            )
                                        }
                                    },
                                    onDragEnd = {
                                        if (activePoints.isNotEmpty()) {
                                            signatureStrokes = signatureStrokes + InkStroke(
                                                points = activePoints,
                                                colorArgb = selectedInkArgb,
                                                widthFraction = 0.01f,
                                                isHighlighter = false
                                            )
                                            activePoints = emptyList()
                                        }
                                    },
                                    onDragCancel = { activePoints = emptyList() }
                                )
                            }
                            .testTag("signature_draw_pad")
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            // Subtle signature guide line
                            drawLine(
                                color = Color(0xFFD8D2C8),
                                start = Offset(24f, size.height * 0.78f),
                                end = Offset(size.width - 24f, size.height * 0.78f),
                                strokeWidth = 2f
                            )
                            val allStrokes = signatureStrokes + if (activePoints.size > 1) {
                                listOf(InkStroke(activePoints, selectedInkArgb, 0.01f, false))
                            } else emptyList()

                            allStrokes.forEach { stroke ->
                                val pts = stroke.points
                                if (pts.size > 1) {
                                    val path = Path().apply {
                                        moveTo(pts[0].x * size.width, pts[0].y * size.height)
                                        for (i in 1 until pts.size) {
                                            lineTo(pts[i].x * size.width, pts[i].y * size.height)
                                        }
                                    }
                                    drawPath(
                                        path = path,
                                        color = Color(selectedInkArgb),
                                        style = Stroke(width = 7f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = { signatureStrokes = emptyList() },
                            enabled = signatureStrokes.isNotEmpty(),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("signature_clear_btn")
                        ) {
                            Icon(Icons.Default.Clear, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(strings.signatureClear)
                        }
                        OutlinedButton(
                            onClick = {
                                newSigName = ""
                                showSaveSigDialog = true
                            },
                            enabled = signatureStrokes.isNotEmpty(),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("signature_save_btn")
                        ) {
                            Icon(Icons.Default.BookmarkAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(strings.signatureSaveBtn)
                        }
                    }

                    // Saved signatures selector
                    if (savedSignatures.isNotEmpty()) {
                        Text(
                            text = strings.signatureSavedList,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(savedSignatures, key = { it.id }) { sig ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                    modifier = Modifier.clickable {
                                        signatureStrokes = StrokeSerializer.deserialize(sig.strokesPayload)
                                    }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(sig.name, style = MaterialTheme.typography.labelLarge)
                                        IconButton(
                                            onClick = { onDeleteSignature(sig.id) },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(
                                                Icons.Default.DeleteOutline,
                                                contentDescription = strings.delete,
                                                tint = MaterialTheme.colorScheme.error,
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

            // Text Stamp, Date & Output Options
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedTextField(
                        value = textStamp,
                        onValueChange = { textStamp = it },
                        label = { Text(strings.signatureTextStampLabel) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("signature_text_stamp_input")
                    )
                    OutlinedTextField(
                        value = outputTitle,
                        onValueChange = { outputTitle = it },
                        label = { Text(strings.newPdfTitle) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(strings.signatureIncludeDate, style = MaterialTheme.typography.bodyMedium)
                            Text(todayFormatted, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = includeDate, onCheckedChange = { includeDate = it })
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(strings.signatureAllPages, style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = applyAllPages, onCheckedChange = { applyAllPages = it })
                    }
                }
            }

            val canApply = selectedDoc != null &&
                !isBusy &&
                (signatureStrokes.isNotEmpty() || textStamp.isNotBlank() || includeDate)

            Button(
                onClick = {
                    val doc = selectedDoc ?: return@Button
                    onApplySignature(
                        outputTitle.ifBlank { "${doc.title} (Signed)" },
                        doc,
                        SignatureStampRequest(
                            targetPageIndex = pageIndex,
                            applyToAllPages = applyAllPages,
                            signatureStrokes = signatureStrokes,
                            centerXFraction = centerX,
                            centerYFraction = centerY,
                            widthFraction = widthFraction,
                            textStamp = textStamp,
                            includeDate = includeDate,
                            inkColorArgb = selectedInkArgb
                        )
                    )
                },
                enabled = canApply,
                shape = RoundedCornerShape(16.dp),
                contentPadding = PaddingValues(vertical = 15.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("signature_apply_pdf_btn")
            ) {
                if (isBusy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = MaterialTheme.colorScheme.onPrimary,
                        strokeWidth = 2.dp
                    )
                } else {
                    Text(strings.signatureApplyBtn, style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }

    if (showSaveSigDialog) {
        AlertDialog(
            onDismissRequest = { showSaveSigDialog = false },
            title = { Text(strings.signatureSaveBtn) },
            text = {
                OutlinedTextField(
                    value = newSigName,
                    onValueChange = { newSigName = it },
                    label = { Text(strings.signatureNameLabel) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onSaveSignature(newSigName.ifBlank { "Signature" }, signatureStrokes)
                        showSaveSigDialog = false
                    }
                ) {
                    Text(strings.save)
                }
            },
            dismissButton = {
                TextButton(onClick = { showSaveSigDialog = false }) {
                    Text(strings.cancel)
                }
            }
        )
    }
}
