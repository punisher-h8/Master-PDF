package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PlaylistAddCheck
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.BatchOperation
import com.example.data.CompressionLevel
import com.example.data.PdfDocumentEntity
import com.example.data.formatFileSize
import com.example.ui.i18n.LocalAppStrings

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BatchToolsScreen(
    allDocuments: List<PdfDocumentEntity>,
    isBusy: Boolean,
    onRunBatch: (
        operation: BatchOperation,
        documents: List<PdfDocumentEntity>,
        compressionLevel: CompressionLevel,
        watermarkText: String,
        tagToAdd: String,
        renameFind: String,
        renameReplace: String,
        onDone: (successCount: Int, failureCount: Int) -> Unit
    ) -> Unit,
    onBack: () -> Unit
) {
    val strings = LocalAppStrings.current
    var operation by remember { mutableStateOf(BatchOperation.COMPRESS) }
    var compressionLevel by remember { mutableStateOf(CompressionLevel.BALANCED) }
    var watermarkText by remember { mutableStateOf("CONFIDENTIAL") }
    var tagToAdd by remember { mutableStateOf("") }
    var renameFind by remember { mutableStateOf("") }
    var renameReplace by remember { mutableStateOf("") }
    var selectedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var resultMessage by remember { mutableStateOf<String?>(null) }

    fun toggle(id: Long) {
        selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(strings.toolBatchTitle, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("batch_tools_back")) {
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
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = operation == BatchOperation.COMPRESS,
                    onClick = { operation = BatchOperation.COMPRESS; resultMessage = null },
                    label = { Text(strings.compressTab) },
                    modifier = Modifier.testTag("batch_op_compress")
                )
                FilterChip(
                    selected = operation == BatchOperation.WATERMARK,
                    onClick = { operation = BatchOperation.WATERMARK; resultMessage = null },
                    label = { Text(strings.watermarkTitle) },
                    modifier = Modifier.testTag("batch_op_watermark")
                )
                FilterChip(
                    selected = operation == BatchOperation.TAG,
                    onClick = { operation = BatchOperation.TAG; resultMessage = null },
                    label = { Text(strings.batchTagOp) },
                    modifier = Modifier.testTag("batch_op_tag")
                )
                FilterChip(
                    selected = operation == BatchOperation.RENAME,
                    onClick = { operation = BatchOperation.RENAME; resultMessage = null },
                    label = { Text(strings.batchRenameOp) },
                    modifier = Modifier.testTag("batch_op_rename")
                )
            }

            when (operation) {
                BatchOperation.COMPRESS -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CompressionLevel.entries.forEach { level ->
                            FilterChip(
                                selected = compressionLevel == level,
                                onClick = { compressionLevel = level },
                                label = { Text(level.label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            )
                        }
                    }
                }
                BatchOperation.WATERMARK -> {
                    OutlinedTextField(
                        value = watermarkText,
                        onValueChange = { watermarkText = it },
                        label = { Text(strings.watermarkTextLabel) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                BatchOperation.TAG -> {
                    OutlinedTextField(
                        value = tagToAdd,
                        onValueChange = { tagToAdd = it },
                        label = { Text(strings.batchTagInputLabel) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                BatchOperation.RENAME -> {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = renameFind,
                            onValueChange = { renameFind = it },
                            label = { Text(strings.batchRenameFindLabel) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = renameReplace,
                            onValueChange = { renameReplace = it },
                            label = { Text(strings.batchRenameReplaceLabel) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "${strings.sourceDocument} (${selectedIds.size})",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(
                    onClick = {
                        selectedIds = if (selectedIds.size == allDocuments.size) {
                            emptySet()
                        } else {
                            allDocuments.map { it.id }.toSet()
                        }
                    },
                    modifier = Modifier.testTag("batch_select_all")
                ) {
                    Icon(Icons.Default.PlaylistAddCheck, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(strings.batchSelectAll)
                }
            }

            LazyColumn(
                modifier = Modifier.weight(1f, fill = false),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                items(allDocuments, key = { it.id }) { doc ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("batch_doc_row_${doc.id}"),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = doc.id in selectedIds,
                            onCheckedChange = { toggle(doc.id) }
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(doc.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                formatFileSize(doc.fileSizeBytes),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            val canRun = selectedIds.isNotEmpty() && !isBusy &&
                (operation != BatchOperation.TAG || tagToAdd.isNotBlank()) &&
                (operation != BatchOperation.RENAME || renameReplace.isNotBlank() || renameFind.isNotBlank())

            Button(
                onClick = {
                    val docs = allDocuments.filter { it.id in selectedIds }
                    onRunBatch(
                        operation,
                        docs,
                        compressionLevel,
                        watermarkText,
                        tagToAdd,
                        renameFind,
                        renameReplace
                    ) { success, failure ->
                        resultMessage = strings.batchResultMessage
                            .replace("{success}", success.toString())
                            .replace("{failure}", failure.toString())
                    }
                },
                enabled = canRun,
                shape = RoundedCornerShape(14.dp),
                contentPadding = PaddingValues(vertical = 14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("batch_run_btn")
            ) {
                if (isBusy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = MaterialTheme.colorScheme.onPrimary,
                        strokeWidth = 2.dp
                    )
                } else {
                    Text(strings.batchRunBtn)
                }
            }

            resultMessage?.let { message ->
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text(message, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                }
            }
        }
    }
}
