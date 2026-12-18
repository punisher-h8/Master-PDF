package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.PdfDocumentEntity
import com.example.data.formatFileSize
import com.example.pdf.PdfFormField
import com.example.pdf.PdfFormFieldType
import com.example.ui.i18n.LocalAppStrings

private fun isCheckedValue(value: String): Boolean =
    value.equals("yes", ignoreCase = true) || value.equals("true", ignoreCase = true) || value.equals("on", ignoreCase = true)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FormFillScreen(
    allDocuments: List<PdfDocumentEntity>,
    preselectedDocId: Long?,
    isBusy: Boolean,
    onLoadFormFields: suspend (PdfDocumentEntity) -> List<PdfFormField>,
    onFillForm: (title: String, sourceDoc: PdfDocumentEntity, values: Map<String, String>, onDone: (PdfDocumentEntity) -> Unit) -> Unit,
    onOpenDocument: (Long) -> Unit,
    onBack: () -> Unit
) {
    val strings = LocalAppStrings.current
    var selectedDocId by remember(allDocuments, preselectedDocId) {
        mutableStateOf(
            allDocuments.firstOrNull { it.id == preselectedDocId }?.id ?: allDocuments.firstOrNull()?.id
        )
    }
    val selectedDoc = allDocuments.firstOrNull { it.id == selectedDocId }

    var fields by remember { mutableStateOf<List<PdfFormField>>(emptyList()) }
    var isLoadingFields by remember { mutableStateOf(false) }
    val fieldValues = remember { mutableStateMapOf<String, String>() }
    var outputTitle by remember(selectedDoc?.id) {
        mutableStateOf(selectedDoc?.let { "${it.title} (Filled)" } ?: "")
    }
    var savedDocId by remember { mutableStateOf<Long?>(null) }

    LaunchedEffect(selectedDoc?.id) {
        savedDocId = null
        fieldValues.clear()
        val doc = selectedDoc
        if (doc == null) {
            fields = emptyList()
            return@LaunchedEffect
        }
        isLoadingFields = true
        val loaded = onLoadFormFields(doc)
        fields = loaded
        loaded.forEach { field -> fieldValues[field.fullyQualifiedName] = field.value }
        isLoadingFields = false
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(strings.toolFormFillTitle, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("form_fill_back")) {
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
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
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
                            onClick = { selectedDocId = doc.id },
                            label = { Text("${doc.title} (${formatFileSize(doc.fileSizeBytes)})", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            modifier = Modifier.testTag("form_fill_doc_${doc.id}")
                        )
                    }
                }
            }

            when {
                isLoadingFields -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
                    }
                }

                fields.isEmpty() -> {
                    Card(
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Text(
                            text = strings.formFillNoFieldsMessage,
                            modifier = Modifier.padding(16.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                else -> {
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            fields.forEach { field ->
                                FormFieldInput(
                                    field = field,
                                    value = fieldValues[field.fullyQualifiedName].orEmpty(),
                                    onValueChange = { newValue -> fieldValues[field.fullyQualifiedName] = newValue }
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = outputTitle,
                        onValueChange = { outputTitle = it },
                        label = { Text(strings.newPdfTitle) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Button(
                        onClick = {
                            val doc = selectedDoc ?: return@Button
                            onFillForm(
                                outputTitle.ifBlank { "${doc.title} (Filled)" },
                                doc,
                                fieldValues.toMap()
                            ) { created -> savedDocId = created.id }
                        },
                        enabled = selectedDoc != null && !isBusy,
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(vertical = 14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("form_fill_save_btn")
                    ) {
                        if (isBusy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                color = MaterialTheme.colorScheme.onPrimary,
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(Icons.Default.Save, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(strings.formFillSaveBtn)
                        }
                    }

                    savedDocId?.let { docId ->
                        Card(
                            shape = RoundedCornerShape(18.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Text(
                                    text = strings.formFillSaveBtn,
                                    modifier = Modifier.weight(1f),
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                Button(onClick = { onOpenDocument(docId) }, modifier = Modifier.testTag("form_fill_open_result")) {
                                    Text(strings.done)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FormFieldInput(
    field: PdfFormField,
    value: String,
    onValueChange: (String) -> Unit
) {
    when (field.type) {
        PdfFormFieldType.TEXT -> {
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                label = { Text(field.label) },
                enabled = !field.isReadOnly,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("form_field_${field.fullyQualifiedName}")
            )
        }

        PdfFormFieldType.CHECKBOX -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Switch(
                    checked = isCheckedValue(value),
                    onCheckedChange = { checked -> onValueChange(if (checked) "Yes" else "Off") },
                    enabled = !field.isReadOnly,
                    modifier = Modifier.testTag("form_field_${field.fullyQualifiedName}")
                )
                Text(field.label, modifier = Modifier.weight(1f))
            }
        }

        PdfFormFieldType.RADIO, PdfFormFieldType.CHOICE -> {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = field.label,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (field.options.isEmpty()) {
                    OutlinedTextField(
                        value = value,
                        onValueChange = onValueChange,
                        enabled = !field.isReadOnly,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("form_field_${field.fullyQualifiedName}")
                    )
                } else {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(field.options, key = { it }) { option ->
                            FilterChip(
                                selected = value == option,
                                onClick = { onValueChange(option) },
                                enabled = !field.isReadOnly,
                                label = { Text(option, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                modifier = Modifier.testTag("form_field_${field.fullyQualifiedName}_$option")
                            )
                        }
                    }
                }
            }
        }
    }
}
