package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.NavigateBefore
import androidx.compose.material.icons.automirrored.filled.NavigateNext
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Quiz
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Style
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.AppLanguage
import com.example.data.PdfDocumentEntity
import com.example.ui.StudyLoadState
import com.example.ui.StudyTab
import com.example.ui.StudyToolsUiState
import com.example.ui.i18n.LocalAppStrings

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudyToolsScreen(
    uiState: StudyToolsUiState,
    allDocuments: List<PdfDocumentEntity>,
    preselectedDocId: Long?,
    currentLanguage: AppLanguage,
    isSavingPdf: Boolean,
    onSelectDocument: (PdfDocumentEntity) -> Unit,
    onSelectTab: (StudyTab) -> Unit,
    onGenerateFlashcards: (AppLanguage) -> Unit,
    onGenerateQuiz: (AppLanguage) -> Unit,
    onToggleMastered: (Int) -> Unit,
    onSelectQuizAnswer: (Int, Int) -> Unit,
    onRetakeQuiz: () -> Unit,
    onSpeakText: (String) -> Unit,
    onSaveStudyGuidePdf: (title: String, body: String) -> Unit,
    buildStudyGuideText: () -> String,
    onBack: () -> Unit
) {
    val strings = LocalAppStrings.current
    var cardIndex by remember(uiState.flashcards) { mutableIntStateOf(0) }
    var isCardFlipped by remember(uiState.flashcards, cardIndex) { mutableStateOf(false) }

    LaunchedEffect(allDocuments, preselectedDocId) {
        if (uiState.selectedDocument == null && allDocuments.isNotEmpty()) {
            val target = allDocuments.firstOrNull { it.id == preselectedDocId } ?: allDocuments.first()
            onSelectDocument(target)
        }
    }

    val hasAnyStudyContent = uiState.flashcards.isNotEmpty() || uiState.quizQuestions.isNotEmpty()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(strings.toolStudyStudioTitle, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("study_back_btn")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = strings.back)
                    }
                },
                actions = {
                    if (hasAnyStudyContent) {
                        IconButton(
                            onClick = {
                                val docTitle = uiState.selectedDocument?.title ?: "Master PDF"
                                onSaveStudyGuidePdf("$docTitle - Study Guide", buildStudyGuideText())
                            },
                            enabled = !isSavingPdf,
                            modifier = Modifier.testTag("study_save_pdf_action")
                        ) {
                            Icon(Icons.Default.PictureAsPdf, contentDescription = strings.studySaveGuidePdf)
                        }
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
            TabRow(selectedTabIndex = if (uiState.activeTab == StudyTab.FLASHCARDS) 0 else 1) {
                Tab(
                    selected = uiState.activeTab == StudyTab.FLASHCARDS,
                    onClick = { onSelectTab(StudyTab.FLASHCARDS) },
                    text = { Text(strings.studyFlashcardsTab) },
                    icon = { Icon(Icons.Default.Style, contentDescription = null) },
                    modifier = Modifier.testTag("study_tab_flashcards")
                )
                Tab(
                    selected = uiState.activeTab == StudyTab.QUIZ,
                    onClick = { onSelectTab(StudyTab.QUIZ) },
                    text = { Text(strings.studyQuizTab) },
                    icon = { Icon(Icons.Default.Quiz, contentDescription = null) },
                    modifier = Modifier.testTag("study_tab_quiz")
                )
            }

            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                if (allDocuments.isNotEmpty()) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = strings.aiSelectDocument,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(allDocuments, key = { it.id }) { doc ->
                                    FilterChip(
                                        selected = uiState.selectedDocument?.id == doc.id,
                                        onClick = { onSelectDocument(doc) },
                                        label = { Text(doc.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                        modifier = Modifier.testTag("study_doc_chip_${doc.id}")
                                    )
                                }
                            }
                        }
                    }
                }

                if (uiState.activeTab == StudyTab.FLASHCARDS) {
                    item {
                        Button(
                            onClick = { onGenerateFlashcards(currentLanguage) },
                            enabled = uiState.selectedDocument != null && uiState.flashcardsState !is StudyLoadState.Loading,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("study_generate_flashcards_btn")
                        ) {
                            Icon(Icons.Default.AutoAwesome, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(strings.studyGenerateFlashcards)
                        }
                    }

                    when (val state = uiState.flashcardsState) {
                        StudyLoadState.Idle -> {
                            item {
                                StudyHintCard(strings.toolStudyStudioDesc)
                            }
                        }
                        StudyLoadState.Loading -> {
                            item {
                                StudyLoadingCard(strings.studyGeneratingHint)
                            }
                        }
                        is StudyLoadState.Error -> {
                            item {
                                StudyErrorCard(state.message)
                            }
                        }
                        StudyLoadState.Ready -> {
                            val cards = uiState.flashcards
                            if (cards.isNotEmpty()) {
                                val safeIdx = cardIndex.coerceIn(0, cards.lastIndex)
                                val card = cards[safeIdx]
                                val isMastered = safeIdx in uiState.masteredIndices

                                item {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = "${safeIdx + 1} / ${cards.size}",
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Text(
                                                text = "${strings.studyMasteredLabel}: ${uiState.masteredIndices.size}/${cards.size}",
                                                style = MaterialTheme.typography.labelLarge,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                        LinearProgressIndicator(
                                            progress = { (uiState.masteredIndices.size.toFloat() / cards.size.toFloat()).coerceIn(0f, 1f) },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(6.dp)
                                        )
                                    }
                                }

                                item {
                                    Card(
                                        shape = RoundedCornerShape(24.dp),
                                        colors = CardDefaults.cardColors(
                                            containerColor = if (isCardFlipped) {
                                                MaterialTheme.colorScheme.primaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.surface
                                            }
                                        ),
                                        border = BorderStroke(
                                            width = 1.5.dp,
                                            color = if (isMastered) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                                        ),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(260.dp)
                                            .clickable { isCardFlipped = !isCardFlipped }
                                            .testTag("study_flashcard_surface")
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .padding(20.dp),
                                            verticalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Surface(
                                                    shape = RoundedCornerShape(8.dp),
                                                    color = MaterialTheme.colorScheme.secondaryContainer
                                                ) {
                                                    Text(
                                                        text = if (isCardFlipped) strings.studyBackLabel else strings.studyFrontLabel,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = FontWeight.Bold,
                                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                                    )
                                                }
                                                IconButton(
                                                    onClick = {
                                                        val toSpeak = if (isCardFlipped) card.back else card.front
                                                        onSpeakText(toSpeak)
                                                    }
                                                ) {
                                                    Icon(
                                                        Icons.AutoMirrored.Filled.VolumeUp,
                                                        contentDescription = strings.readAloudAction
                                                    )
                                                }
                                            }

                                            Text(
                                                text = if (isCardFlipped) card.back else card.front,
                                                style = MaterialTheme.typography.titleLarge,
                                                fontWeight = FontWeight.SemiBold,
                                                textAlign = TextAlign.Center,
                                                modifier = Modifier.fillMaxWidth()
                                            )

                                            Text(
                                                text = if (!isCardFlipped && card.hint.isNotBlank()) {
                                                    "${strings.studyTapToFlip}  •  ${card.hint}"
                                                } else strings.studyTapToFlip,
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                textAlign = TextAlign.Center,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                        }
                                    }
                                }

                                item {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        OutlinedButton(
                                            onClick = { if (safeIdx > 0) cardIndex = safeIdx - 1 },
                                            enabled = safeIdx > 0,
                                            shape = RoundedCornerShape(14.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Icon(Icons.AutoMirrored.Filled.NavigateBefore, contentDescription = null)
                                        }
                                        FilledTonalButton(
                                            onClick = { onToggleMastered(safeIdx) },
                                            shape = RoundedCornerShape(14.dp),
                                            modifier = Modifier
                                                .weight(2f)
                                                .testTag("study_mastered_btn")
                                        ) {
                                            Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text(strings.studyMarkMastered)
                                        }
                                        OutlinedButton(
                                            onClick = { if (safeIdx < cards.lastIndex) cardIndex = safeIdx + 1 },
                                            enabled = safeIdx < cards.lastIndex,
                                            shape = RoundedCornerShape(14.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Icon(Icons.AutoMirrored.Filled.NavigateNext, contentDescription = null)
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    // QUIZ TAB
                    item {
                        Button(
                            onClick = { onGenerateQuiz(currentLanguage) },
                            enabled = uiState.selectedDocument != null && uiState.quizState !is StudyLoadState.Loading,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("study_generate_quiz_btn")
                        ) {
                            Icon(Icons.Default.Quiz, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(strings.studyGenerateQuiz)
                        }
                    }

                    when (val state = uiState.quizState) {
                        StudyLoadState.Idle -> {
                            item { StudyHintCard(strings.toolStudyStudioDesc) }
                        }
                        StudyLoadState.Loading -> {
                            item { StudyLoadingCard(strings.studyGeneratingHint) }
                        }
                        is StudyLoadState.Error -> {
                            item { StudyErrorCard(state.message) }
                        }
                        StudyLoadState.Ready -> {
                            val questions = uiState.quizQuestions
                            if (questions.isNotEmpty()) {
                                val answeredCount = uiState.selectedAnswers.size
                                val correctCount = questions.indices.count { idx ->
                                    uiState.selectedAnswers[idx] == questions[idx].correctIndex
                                }
                                item {
                                    Card(
                                        shape = RoundedCornerShape(16.dp),
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(14.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "${strings.studyScoreLabel}: $correctCount / ${questions.size}",
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.Bold
                                            )
                                            if (answeredCount > 0) {
                                                OutlinedButton(
                                                    onClick = onRetakeQuiz,
                                                    shape = RoundedCornerShape(10.dp)
                                                ) {
                                                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                                    Spacer(Modifier.width(4.dp))
                                                    Text(strings.studyRetakeQuiz)
                                                }
                                            }
                                        }
                                    }
                                }

                                itemsIndexed(questions) { qIdx, q ->
                                    val chosen = uiState.selectedAnswers[qIdx]
                                    Card(
                                        shape = RoundedCornerShape(18.dp),
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(16.dp),
                                            verticalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Text(
                                                text = "${qIdx + 1}. ${q.question}",
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Bold
                                            )
                                            q.options.forEachIndexed { optIdx, optText ->
                                                val isChosen = chosen == optIdx
                                                val isCorrect = optIdx == q.correctIndex
                                                val containerColor = when {
                                                    chosen == null -> MaterialTheme.colorScheme.surfaceContainerLow
                                                    isCorrect -> MaterialTheme.colorScheme.primaryContainer
                                                    isChosen && !isCorrect -> MaterialTheme.colorScheme.errorContainer
                                                    else -> MaterialTheme.colorScheme.surfaceContainerLow
                                                }
                                                Surface(
                                                    shape = RoundedCornerShape(12.dp),
                                                    color = containerColor,
                                                    border = BorderStroke(
                                                        width = if (isChosen || (chosen != null && isCorrect)) 1.5.dp else 1.dp,
                                                        color = if (chosen != null && isCorrect) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                                                    ),
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clickable(enabled = chosen == null) {
                                                            onSelectQuizAnswer(qIdx, optIdx)
                                                        }
                                                ) {
                                                    Text(
                                                        text = optText,
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        modifier = Modifier.padding(12.dp)
                                                    )
                                                }
                                            }
                                            if (chosen != null && q.explanation.isNotBlank()) {
                                                Text(
                                                    text = q.explanation,
                                                    style = MaterialTheme.typography.bodySmall,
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
        }
    }
}

@Composable
private fun StudyHintCard(message: String) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(Icons.Default.School, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Text(text = message, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun StudyLoadingCard(message: String) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(28.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator()
                Text(message, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun StudyErrorCard(message: String) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.padding(16.dp)
        )
    }
}
