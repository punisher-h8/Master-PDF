package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.PdfDocumentEntity
import com.example.data.formatFileSize
import com.example.pdf.PdfDiffLine
import com.example.pdf.PdfDiffLineType
import com.example.ui.i18n.LocalAppStrings
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfCompareScreen(
    allDocuments: List<PdfDocumentEntity>,
    onBack: () -> Unit,
    onCompare: suspend (docA: PdfDocumentEntity, docB: PdfDocumentEntity) -> Result<List<PdfDiffLine>>
) {
    val strings = LocalAppStrings.current
    val scope = rememberCoroutineScope()

    var selectedIds by remember { mutableStateOf<List<Long>>(emptyList()) }
    var isComparing by remember { mutableStateOf(false) }
    var diffResult by remember { mutableStateOf<List<PdfDiffLine>?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val selectedDocs = remember(selectedIds, allDocuments) {
        val byId = allDocuments.associateBy { it.id }
        selectedIds.mapNotNull { byId[it] }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(strings.toolCompareTitle, style = MaterialTheme.typography.headlineSmall) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("compare_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = strings.back)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        },
        bottomBar = {
            if (diffResult == null) {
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
                            text = "${selectedDocs.size} / 2",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(
                            onClick = {
                                val (docA, docB) = selectedDocs[0] to selectedDocs[1]
                                scope.launch {
                                    isComparing = true
                                    errorMessage = null
                                    onCompare(docA, docB)
                                        .onSuccess { diffResult = it }
                                        .onFailure { errorMessage = it.message }
                                    isComparing = false
                                }
                            },
                            enabled = !isComparing && selectedDocs.size == 2,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.testTag("compare_confirm_button")
                        ) {
                            if (isComparing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                            } else {
                                Icon(Icons.Default.CompareArrows, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(strings.compareConfirmBtn)
                            }
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        val result = diffResult
        if (result != null) {
            Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val addedCount = result.count { it.type == PdfDiffLineType.ADDED }
                    val removedCount = result.count { it.type == PdfDiffLineType.REMOVED }
                    Text(
                        text = "+$addedCount ${strings.compareAddedLabel}   -$removedCount ${strings.compareRemovedLabel}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(
                        onClick = {
                            diffResult = null
                            selectedIds = emptyList()
                        },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.testTag("compare_new_button")
                    ) {
                        Text(strings.compareNewComparisonBtn, style = MaterialTheme.typography.labelLarge)
                    }
                }

                if (result.all { it.type == PdfDiffLineType.UNCHANGED }) {
                    Text(
                        text = strings.compareNoDifferencesMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(20.dp)
                    )
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(result) { line ->
                            val (bg, prefix) = when (line.type) {
                                PdfDiffLineType.ADDED -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f) to "+ "
                                PdfDiffLineType.REMOVED -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f) to "- "
                                PdfDiffLineType.UNCHANGED -> MaterialTheme.colorScheme.surface to "  "
                            }
                            Text(
                                text = prefix + line.text,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = if (line.type == PdfDiffLineType.UNCHANGED) FontWeight.Normal else FontWeight.Medium,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(bg)
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            }
        } else {
            Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                errorMessage?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                    )
                }
                LazyColumn(
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(allDocuments, key = { it.id }) { doc ->
                        val orderIndex = selectedIds.indexOf(doc.id)
                        val isSelected = orderIndex >= 0
                        val slotLabel = when (orderIndex) {
                            0 -> strings.compareDocALabel
                            1 -> strings.compareDocBLabel
                            else -> null
                        }
                        Card(
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = if (isSelected) {
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                                } else MaterialTheme.colorScheme.surface
                            ),
                            border = BorderStroke(
                                width = if (isSelected) 1.5.dp else 1.dp,
                                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    selectedIds = when {
                                        isSelected -> selectedIds.filterNot { it == doc.id }
                                        selectedIds.size >= 2 -> selectedIds.drop(1) + doc.id
                                        else -> selectedIds + doc.id
                                    }
                                }
                                .testTag("compare_doc_item_${doc.id}")
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (isSelected) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.surfaceContainerHigh
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (slotLabel != null) {
                                        Text(
                                            text = "${orderIndex + 1}",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.onPrimary
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = doc.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = listOfNotNull(
                                            slotLabel,
                                            "${doc.pageCount} ${strings.pagesLabel}  •  ${formatFileSize(doc.fileSizeBytes)}"
                                        ).joinToString("  •  "),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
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
