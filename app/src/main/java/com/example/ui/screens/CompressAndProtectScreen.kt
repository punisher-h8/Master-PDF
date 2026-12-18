package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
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
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.CompressionLevel
import com.example.data.PdfDocumentEntity
import com.example.data.formatFileSize
import com.example.ui.i18n.LocalAppStrings

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CompressAndProtectScreen(
    allDocuments: List<PdfDocumentEntity>,
    preselectedDocId: Long?,
    isBusy: Boolean,
    onCompressPdf: (title: String, sourceDoc: PdfDocumentEntity, level: CompressionLevel, onDone: (PdfDocumentEntity) -> Unit) -> Unit,
    onLockPdf: (sourceDoc: PdfDocumentEntity, password: String, onDone: (PdfDocumentEntity) -> Unit) -> Unit,
    onVerifyPassword: (PdfDocumentEntity, String) -> Boolean,
    onRemoveLock: (PdfDocumentEntity) -> Unit,
    onOpenDocument: (Long) -> Unit,
    onBack: () -> Unit
) {
    val strings = LocalAppStrings.current
    var activeTab by remember { mutableIntStateOf(0) }
    var selectedDocId by remember(allDocuments, preselectedDocId) {
        mutableStateOf(
            allDocuments.firstOrNull { it.id == preselectedDocId }?.id ?: allDocuments.firstOrNull()?.id
        )
    }
    val selectedDoc = allDocuments.firstOrNull { it.id == selectedDocId }

    // Compress state
    var compressionLevel by remember { mutableStateOf(CompressionLevel.BALANCED) }
    var compressTitle by remember(selectedDoc?.id) {
        mutableStateOf(selectedDoc?.let { "${it.title} (Compact)" } ?: "")
    }
    var lastCompressedResult by remember { mutableStateOf<Pair<Long, PdfDocumentEntity>?>(null) }

    // Protect state
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var unlockCandidate by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var passwordError by remember { mutableStateOf<String?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(strings.toolCompressProtectTitle, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("compress_protect_back")) {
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
        ) {
            TabRow(selectedTabIndex = activeTab) {
                Tab(
                    selected = activeTab == 0,
                    onClick = { activeTab = 0 },
                    text = { Text(strings.compressTab) },
                    icon = { Icon(Icons.Default.Compress, contentDescription = null) },
                    modifier = Modifier.testTag("tab_compress")
                )
                Tab(
                    selected = activeTab == 1,
                    onClick = { activeTab = 1 },
                    text = { Text(strings.protectTab) },
                    icon = { Icon(Icons.Default.Lock, contentDescription = null) },
                    modifier = Modifier.testTag("tab_protect")
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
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
                                onClick = {
                                    selectedDocId = doc.id
                                    lastCompressedResult = null
                                    passwordError = null
                                },
                                leadingIcon = if (doc.isLocked) {
                                    { Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                } else null,
                                label = { Text("${doc.title} (${formatFileSize(doc.fileSizeBytes)})", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                modifier = Modifier.testTag("cp_doc_${doc.id}")
                            )
                        }
                    }
                }

                if (activeTab == 0) {
                    // COMPRESS TAB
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
                                text = strings.compressQualityLabel,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                val levels = listOf(
                                    CompressionLevel.HIGH_QUALITY to strings.compressHigh,
                                    CompressionLevel.BALANCED to strings.compressBalanced,
                                    CompressionLevel.SMALLEST_FILE to strings.compressSmall
                                )
                                levels.forEach { (level, label) ->
                                    FilterChip(
                                        selected = compressionLevel == level,
                                        onClick = { compressionLevel = level },
                                        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("compress_level_${level.name.lowercase()}")
                                    )
                                }
                            }

                            OutlinedTextField(
                                value = compressTitle,
                                onValueChange = { compressTitle = it },
                                label = { Text(strings.newPdfTitle) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )

                            Button(
                                onClick = {
                                    val doc = selectedDoc ?: return@Button
                                    val beforeBytes = doc.fileSizeBytes
                                    onCompressPdf(
                                        compressTitle.ifBlank { "${doc.title} (Compact)" },
                                        doc,
                                        compressionLevel
                                    ) { created ->
                                        lastCompressedResult = beforeBytes to created
                                    }
                                },
                                enabled = selectedDoc != null && !isBusy,
                                shape = RoundedCornerShape(14.dp),
                                contentPadding = PaddingValues(vertical = 14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("compress_run_btn")
                            ) {
                                if (isBusy) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(20.dp),
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    Icon(Icons.Default.Compress, contentDescription = null)
                                    Spacer(Modifier.width(8.dp))
                                    Text(strings.compressBtn)
                                }
                            }
                        }
                    }

                    lastCompressedResult?.let { (beforeBytes, compressedDoc) ->
                        val savedPct = if (beforeBytes > 0L) {
                            (((beforeBytes - compressedDoc.fileSizeBytes).toDouble() / beforeBytes) * 100.0)
                                .toInt()
                                .coerceIn(0, 99)
                        } else 0
                        Card(
                            shape = RoundedCornerShape(18.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                    Text(
                                        text = "${formatFileSize(beforeBytes)} → ${formatFileSize(compressedDoc.fileSizeBytes)}  ($savedPct% ${strings.compressSavingsLabel})",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                Button(
                                    onClick = { onOpenDocument(compressedDoc.id) },
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text(strings.openPdf)
                                }
                            }
                        }
                    }
                } else {
                    // PASSWORD PROTECT / UNLOCK TAB
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            val visual = if (showPassword) VisualTransformation.None else PasswordVisualTransformation()
                            val toggleIcon = @Composable {
                                IconButton(onClick = { showPassword = !showPassword }) {
                                    Icon(
                                        imageVector = if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                        contentDescription = null
                                    )
                                }
                            }

                            if (selectedDoc?.isLocked == true) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(Icons.Default.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                                        Text(
                                            text = "${selectedDoc.title} • ${strings.protectLockedBadge}",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                    }
                                }

                                OutlinedTextField(
                                    value = unlockCandidate,
                                    onValueChange = {
                                        unlockCandidate = it
                                        passwordError = null
                                    },
                                    label = { Text(strings.protectPasswordLabel) },
                                    visualTransformation = visual,
                                    trailingIcon = toggleIcon,
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )

                                if (passwordError != null) {
                                    Text(
                                        text = passwordError ?: "",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }

                                OutlinedButton(
                                    onClick = {
                                        if (onVerifyPassword(selectedDoc, unlockCandidate)) {
                                            onRemoveLock(selectedDoc)
                                            unlockCandidate = ""
                                            passwordError = null
                                        } else {
                                            passwordError = strings.protectWrongPassword
                                        }
                                    },
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("protect_remove_lock_btn")
                                ) {
                                    Icon(Icons.Default.LockOpen, contentDescription = null)
                                    Spacer(Modifier.width(8.dp))
                                    Text(strings.protectRemoveLock)
                                }
                            } else {
                                OutlinedTextField(
                                    value = password,
                                    onValueChange = {
                                        password = it
                                        passwordError = null
                                    },
                                    label = { Text(strings.protectPasswordLabel) },
                                    visualTransformation = visual,
                                    trailingIcon = toggleIcon,
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("protect_password_input")
                                )
                                OutlinedTextField(
                                    value = confirmPassword,
                                    onValueChange = {
                                        confirmPassword = it
                                        passwordError = null
                                    },
                                    label = { Text(strings.protectConfirmLabel) },
                                    visualTransformation = visual,
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("protect_confirm_input")
                                )

                                if (passwordError != null) {
                                    Text(
                                        text = passwordError ?: "",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }

                                Button(
                                    onClick = {
                                        val doc = selectedDoc ?: return@Button
                                        when {
                                            password.length < 4 -> passwordError = strings.protectPasswordShort
                                            password != confirmPassword -> passwordError = strings.protectPasswordMismatch
                                            else -> {
                                                passwordError = null
                                                onLockPdf(doc, password) {
                                                    password = ""
                                                    confirmPassword = ""
                                                }
                                            }
                                        }
                                    },
                                    enabled = selectedDoc != null && !isBusy,
                                    shape = RoundedCornerShape(14.dp),
                                    contentPadding = PaddingValues(vertical = 14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("protect_apply_btn")
                                ) {
                                    if (isBusy) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(20.dp),
                                            color = MaterialTheme.colorScheme.onPrimary,
                                            strokeWidth = 2.dp
                                        )
                                    } else {
                                        Icon(Icons.Default.Lock, contentDescription = null)
                                        Spacer(Modifier.width(8.dp))
                                        Text(strings.protectApplyBtn)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
