package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Summarize
import androidx.compose.material.icons.filled.TextDecrease
import androidx.compose.material.icons.filled.TextIncrease
import androidx.compose.material.icons.filled.TextSnippet
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ai.AiChatMessage
import com.example.ai.PdfAiAction
import com.example.data.AiProvider
import com.example.data.AppLanguage
import com.example.data.PdfDocumentEntity
import com.example.ui.AiAssistantUiState
import com.example.ui.AiGenerationState
import com.example.ui.i18n.LocalAppStrings

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiAssistantScreen(
    uiState: AiAssistantUiState,
    allDocuments: List<PdfDocumentEntity>,
    preselectedDocId: Long?,
    currentLanguage: AppLanguage,
    isSavingPdf: Boolean,
    onSelectDocument: (PdfDocumentEntity?) -> Unit,
    onRunQuickAction: (PdfAiAction, String, AppLanguage) -> Unit,
    onSendQuestion: (String) -> Unit,
    onClearChat: () -> Unit,
    onSpeakText: (String) -> Unit,
    onSaveMessageAsPdf: (title: String, body: String) -> Unit,
    onDecreaseFontSize: () -> Unit = {},
    onIncreaseFontSize: () -> Unit = {},
    aiProvider: AiProvider = AiProvider.GEMINI,
    openAiApiKey: String = "",
    onSelectAiProvider: (AiProvider) -> Unit = {},
    onSaveOpenAiKey: (String) -> Unit = {},
    geminiApiKey: String = "",
    onSaveGeminiKey: (String) -> Unit = {},
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    var promptInput by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    var showAiSettingsDialog by remember { mutableStateOf(false) }

    LaunchedEffect(preselectedDocId, allDocuments) {
        if (preselectedDocId != null && preselectedDocId > 0L) {
            allDocuments.firstOrNull { it.id == preselectedDocId }?.let { onSelectDocument(it) }
        } else if (uiState.selectedDocument == null && allDocuments.isNotEmpty()) {
            onSelectDocument(allDocuments.first())
        }
    }

    LaunchedEffect(uiState.messages.size, uiState.generationState) {
        if (uiState.messages.isNotEmpty()) {
            listState.animateScrollToItem(uiState.messages.lastIndex)
        }
    }

    val isGenerating = uiState.generationState is AiGenerationState.Loading ||
        uiState.generationState is AiGenerationState.Streaming

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = strings.aiAssistantTitle,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("ai_back_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = strings.back)
                    }
                },
                actions = {
                    IconButton(
                        onClick = { showAiSettingsDialog = true },
                        modifier = Modifier.testTag("ai_provider_settings_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = strings.aiProviderSettingsTitle
                        )
                    }
                    IconButton(
                        onClick = onDecreaseFontSize,
                        modifier = Modifier.testTag("ai_font_decrease_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.TextDecrease,
                            contentDescription = strings.fontDecreaseDesc
                        )
                    }
                    IconButton(
                        onClick = onIncreaseFontSize,
                        modifier = Modifier.testTag("ai_font_increase_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.TextIncrease,
                            contentDescription = strings.fontIncreaseDesc
                        )
                    }
                    if (uiState.messages.isNotEmpty()) {
                        IconButton(
                            onClick = onClearChat,
                            modifier = Modifier.testTag("ai_clear_chat_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteSweep,
                                contentDescription = strings.aiClearChat
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        bottomBar = {
            Surface(
                tonalElevation = 4.dp,
                border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                color = MaterialTheme.colorScheme.surface
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = promptInput,
                        onValueChange = { promptInput = it },
                        placeholder = { Text(strings.aiInputPlaceholder) },
                        maxLines = 3,
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("ai_chat_input")
                    )
                    FilledIconButton(
                        onClick = {
                            val text = promptInput.trim()
                            if (text.isNotEmpty()) {
                                promptInput = ""
                                onSendQuestion(text)
                            }
                        },
                        enabled = !isGenerating && promptInput.isNotBlank(),
                        modifier = Modifier
                            .size(50.dp)
                            .testTag("ai_chat_send_button")
                    ) {
                        if (isGenerating) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        } else {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Send,
                                contentDescription = strings.aiSend
                            )
                        }
                    }
                }
            }
        },
        containerColor = MaterialTheme.colorScheme.background,
        modifier = modifier.fillMaxSize()
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // PDF Context Picker Strip
            if (allDocuments.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = strings.aiSelectDocument,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(allDocuments, key = { it.id }) { doc ->
                            val selected = uiState.selectedDocument?.id == doc.id
                            Card(
                                onClick = { onSelectDocument(doc) },
                                shape = RoundedCornerShape(14.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = if (selected) {
                                        MaterialTheme.colorScheme.primaryContainer
                                    } else MaterialTheme.colorScheme.surface
                                ),
                                border = BorderStroke(
                                    width = if (selected) 1.5.dp else 1.dp,
                                    color = if (selected) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.outlineVariant
                                ),
                                modifier = Modifier
                                    .widthIn(max = 190.dp)
                                    .testTag("ai_doc_chip_${doc.id}")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Description,
                                        contentDescription = null,
                                        tint = if (selected) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Column {
                                        Text(
                                            text = doc.title,
                                            style = MaterialTheme.typography.labelLarge,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${doc.pageCount} ${strings.pagesLabel}",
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

            // Quick AI Actions Row
            if (uiState.selectedDocument != null) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    item {
                        AiQuickActionChip(
                            icon = Icons.Default.Summarize,
                            label = strings.aiActionSummarize,
                            enabled = !isGenerating,
                            onClick = {
                                onRunQuickAction(
                                    PdfAiAction.SUMMARIZE,
                                    strings.aiActionSummarize,
                                    currentLanguage
                                )
                            },
                            testTag = "ai_action_summarize"
                        )
                    }
                    item {
                        AiQuickActionChip(
                            icon = Icons.Default.Translate,
                            label = strings.aiActionTranslate,
                            enabled = !isGenerating,
                            onClick = {
                                onRunQuickAction(
                                    PdfAiAction.TRANSLATE,
                                    strings.aiActionTranslate,
                                    currentLanguage
                                )
                            },
                            testTag = "ai_action_translate"
                        )
                    }
                    item {
                        AiQuickActionChip(
                            icon = Icons.Default.TextSnippet,
                            label = strings.aiActionExtractText,
                            enabled = !isGenerating,
                            onClick = {
                                onRunQuickAction(
                                    PdfAiAction.EXTRACT_TEXT,
                                    strings.aiActionExtractText,
                                    currentLanguage
                                )
                            },
                            testTag = "ai_action_extract_text"
                        )
                    }
                    item {
                        AiQuickActionChip(
                            icon = Icons.Default.Checklist,
                            label = strings.aiActionKeyPoints,
                            enabled = !isGenerating,
                            onClick = {
                                onRunQuickAction(
                                    PdfAiAction.KEY_POINTS,
                                    strings.aiActionKeyPoints,
                                    currentLanguage
                                )
                            },
                            testTag = "ai_action_key_points"
                        )
                    }
                }
            }

            // Messages & Output Stream
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                if (uiState.messages.isEmpty() && uiState.generationState is AiGenerationState.Idle) {
                    item {
                        AiWelcomeCard(
                            title = strings.aiAssistantTitle,
                            subtitle = strings.aiAssistantSubtitle
                        )
                    }
                }

                items(uiState.messages, key = { it.id }) { msg ->
                    AiMessageBubble(
                        message = msg,
                        canSaveAsPdf = !msg.isUser && !msg.isStreaming && msg.text.isNotBlank(),
                        isSavingPdf = isSavingPdf,
                        saveLabel = strings.aiSaveAsPdf,
                        listenLabel = strings.readAloudAction,
                        onListen = { onSpeakText(msg.text) },
                        onSaveAsPdf = {
                            val base = uiState.selectedDocument?.title ?: "Gemini"
                            onSaveMessageAsPdf("$base - AI", msg.text)
                        }
                    )
                }

                if (uiState.generationState is AiGenerationState.Loading) {
                    item {
                        Card(
                            shape = RoundedCornerShape(18.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                            ),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                CircularProgressIndicator(
                                    strokeWidth = 2.5.dp,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = strings.aiThinking,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                val errState = uiState.generationState as? AiGenerationState.Error
                if (errState != null) {
                    item {
                        Card(
                            shape = RoundedCornerShape(18.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.errorContainer
                            )
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ErrorOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onErrorContainer
                                )
                                Text(
                                    text = errState.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAiSettingsDialog) {
        AiProviderSettingsDialog(
            strings = strings,
            currentProvider = aiProvider,
            currentApiKey = openAiApiKey,
            onSelectProvider = onSelectAiProvider,
            onSaveApiKey = onSaveOpenAiKey,
            currentGeminiKey = geminiApiKey,
            onSaveGeminiKey = onSaveGeminiKey,
            onDismiss = { showAiSettingsDialog = false }
        )
    }
}

@Composable
private fun AiProviderSettingsDialog(
    strings: com.example.ui.i18n.AppStrings,
    currentProvider: AiProvider,
    currentApiKey: String,
    onSelectProvider: (AiProvider) -> Unit,
    onSaveApiKey: (String) -> Unit,
    currentGeminiKey: String,
    onSaveGeminiKey: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedProvider by remember(currentProvider) { mutableStateOf(currentProvider) }
    var geminiKeyInput by remember(currentGeminiKey) { mutableStateOf(currentGeminiKey) }
    var keyInput by remember(currentApiKey) { mutableStateOf(currentApiKey) }
    var showKey by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(strings.aiProviderSettingsTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = strings.aiProviderSettingsSubtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = selectedProvider == AiProvider.GEMINI,
                        onClick = { selectedProvider = AiProvider.GEMINI },
                        label = { Text(strings.aiProviderGemini) },
                        modifier = Modifier.testTag("ai_provider_gemini_chip")
                    )
                    FilterChip(
                        selected = selectedProvider == AiProvider.CHATGPT,
                        onClick = { selectedProvider = AiProvider.CHATGPT },
                        label = { Text(strings.aiProviderChatGpt) },
                        modifier = Modifier.testTag("ai_provider_chatgpt_chip")
                    )
                }
                if (selectedProvider == AiProvider.GEMINI) {
                    OutlinedTextField(
                        value = geminiKeyInput,
                        onValueChange = { geminiKeyInput = it },
                        label = { Text(strings.aiGeminiKeyLabel) },
                        placeholder = { Text("AIza...") },
                        singleLine = true,
                        visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showKey = !showKey }) {
                                Icon(
                                    imageVector = if (showKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = null
                                )
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ai_gemini_key_input")
                    )
                    Text(
                        text = strings.aiGeminiKeyHint,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (selectedProvider == AiProvider.CHATGPT) {
                    OutlinedTextField(
                        value = keyInput,
                        onValueChange = { keyInput = it },
                        label = { Text(strings.aiOpenAiKeyLabel) },
                        placeholder = { Text("sk-...") },
                        singleLine = true,
                        visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showKey = !showKey }) {
                                Icon(
                                    imageVector = if (showKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = null
                                )
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ai_openai_key_input")
                    )
                    Text(
                        text = strings.aiOpenAiKeyHint,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSelectProvider(selectedProvider)
                    if (selectedProvider == AiProvider.CHATGPT) {
                        onSaveApiKey(keyInput.trim())
                    } else {
                        onSaveGeminiKey(geminiKeyInput.trim())
                    }
                    onDismiss()
                },
                modifier = Modifier.testTag("ai_provider_save_btn")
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
private fun AiQuickActionChip(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    AssistChip(
        onClick = onClick,
        enabled = enabled,
        leadingIcon = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
        },
        label = { Text(label) },
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.testTag(testTag)
    )
}

@Composable
private fun AiWelcomeCard(
    title: String,
    subtitle: String
) {
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f),
                            MaterialTheme.colorScheme.surface
                        )
                    )
                )
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(62.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(30.dp)
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun AiMessageBubble(
    message: AiChatMessage,
    canSaveAsPdf: Boolean,
    isSavingPdf: Boolean,
    saveLabel: String,
    listenLabel: String,
    onListen: () -> Unit,
    onSaveAsPdf: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (message.isUser) Arrangement.End else Arrangement.Start
    ) {
        Card(
            shape = RoundedCornerShape(
                topStart = 20.dp,
                topEnd = 20.dp,
                bottomStart = if (message.isUser) 20.dp else 6.dp,
                bottomEnd = if (message.isUser) 6.dp else 20.dp
            ),
            colors = CardDefaults.cardColors(
                containerColor = if (message.isUser) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.surface
                }
            ),
            border = if (message.isUser) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.widthIn(max = 340.dp)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text(
                    text = message.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (message.isUser) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    }
                )
                if (canSaveAsPdf) {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = onListen,
                            modifier = Modifier.testTag("ai_listen_${message.id}")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(listenLabel)
                        }
                        TextButton(
                            onClick = onSaveAsPdf,
                            enabled = !isSavingPdf,
                            modifier = Modifier.testTag("ai_save_pdf_${message.id}")
                        ) {
                            Icon(
                                imageVector = Icons.Default.PictureAsPdf,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(saveLabel)
                        }
                    }
                }
            }
        }
    }
}
