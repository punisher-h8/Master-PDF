package com.example.ui

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.ai.GeminiPdfService
import com.example.data.AppLanguage
import com.example.data.PdfDocumentEntity
import com.example.data.StudyFlashcard
import com.example.data.StudyQuizQuestion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val TAG = "StudyToolsVM"

enum class StudyTab {
    FLASHCARDS,
    QUIZ
}

sealed interface StudyLoadState {
    data object Idle : StudyLoadState
    data object Loading : StudyLoadState
    data object Ready : StudyLoadState
    data class Error(val message: String) : StudyLoadState
}

data class StudyToolsUiState(
    val selectedDocument: PdfDocumentEntity? = null,
    val activeTab: StudyTab = StudyTab.FLASHCARDS,
    val flashcardsState: StudyLoadState = StudyLoadState.Idle,
    val flashcards: List<StudyFlashcard> = emptyList(),
    val masteredIndices: Set<Int> = emptySet(),
    val quizState: StudyLoadState = StudyLoadState.Idle,
    val quizQuestions: List<StudyQuizQuestion> = emptyList(),
    val selectedAnswers: Map<Int, Int> = emptyMap()
)

class StudyToolsViewModel(
    private val appContext: Context,
    private val geminiService: GeminiPdfService = GeminiPdfService()
) : ViewModel() {

    private val _uiState = MutableStateFlow(StudyToolsUiState())
    val uiState: StateFlow<StudyToolsUiState> = _uiState.asStateFlow()

    private var cachedDocId: Long? = null
    private var cachedBitmaps: List<Bitmap> = emptyList()

    fun selectDocument(document: PdfDocumentEntity) {
        if (_uiState.value.selectedDocument?.id == document.id) return
        clearCachedPages()
        _uiState.update {
            it.copy(
                selectedDocument = document,
                flashcards = emptyList(),
                flashcardsState = StudyLoadState.Idle,
                masteredIndices = emptySet(),
                quizQuestions = emptyList(),
                quizState = StudyLoadState.Idle,
                selectedAnswers = emptyMap()
            )
        }
    }

    fun selectTab(tab: StudyTab) {
        _uiState.update { it.copy(activeTab = tab) }
    }

    fun toggleMastered(index: Int) {
        _uiState.update { state ->
            val updated = state.masteredIndices.toMutableSet()
            if (!updated.add(index)) updated.remove(index)
            state.copy(masteredIndices = updated)
        }
    }

    fun selectQuizAnswer(questionIndex: Int, optionIndex: Int) {
        _uiState.update { state ->
            if (state.selectedAnswers.containsKey(questionIndex)) return@update state
            state.copy(selectedAnswers = state.selectedAnswers + (questionIndex to optionIndex))
        }
    }

    fun retakeQuiz() {
        _uiState.update { it.copy(selectedAnswers = emptyMap()) }
    }

    private suspend fun loadPages(doc: PdfDocumentEntity): List<Bitmap> {
        if (cachedDocId == doc.id && cachedBitmaps.isNotEmpty() && cachedBitmaps.none { it.isRecycled }) {
            return cachedBitmaps
        }
        clearCachedPages()
        val rendered = geminiService.renderDocumentPagesForAi(appContext, doc, startPageIndex = 0, maxPages = 4)
        cachedDocId = doc.id
        cachedBitmaps = rendered
        return rendered
    }

    fun generateFlashcards(language: AppLanguage) {
        val doc = _uiState.value.selectedDocument ?: return
        if (_uiState.value.flashcardsState is StudyLoadState.Loading) return

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    flashcardsState = StudyLoadState.Loading,
                    masteredIndices = emptySet()
                )
            }
            try {
                val pages = loadPages(doc)
                if (pages.isEmpty()) {
                    _uiState.update { it.copy(flashcardsState = StudyLoadState.Error((if (language == AppLanguage.AR) "تعذّر عرض صفحات هذا الملف." else "Unable to render pages from this PDF."))) }
                    return@launch
                }
                val cards = geminiService.generateStudyFlashcards(doc.title, pages, language)
                if (cards.isEmpty()) {
                    _uiState.update { it.copy(flashcardsState = StudyLoadState.Error((if (language == AppLanguage.AR) "تعذّر إنشاء بطاقات مراجعة من هذا الملف." else "No flashcards could be generated from this document."))) }
                } else {
                    _uiState.update {
                        it.copy(
                            flashcards = cards,
                            flashcardsState = StudyLoadState.Ready
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Flashcards generation failed", e)
                _uiState.update {
                    it.copy(flashcardsState = StudyLoadState.Error(e.localizedMessage ?: "Failed to generate flashcards."))
                }
            }
        }
    }

    fun generateQuiz(language: AppLanguage) {
        val doc = _uiState.value.selectedDocument ?: return
        if (_uiState.value.quizState is StudyLoadState.Loading) return

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    quizState = StudyLoadState.Loading,
                    selectedAnswers = emptyMap()
                )
            }
            try {
                val pages = loadPages(doc)
                if (pages.isEmpty()) {
                    _uiState.update { it.copy(quizState = StudyLoadState.Error((if (language == AppLanguage.AR) "تعذّر عرض صفحات هذا الملف." else "Unable to render pages from this PDF."))) }
                    return@launch
                }
                val questions = geminiService.generateStudyQuiz(doc.title, pages, language)
                if (questions.isEmpty()) {
                    _uiState.update { it.copy(quizState = StudyLoadState.Error((if (language == AppLanguage.AR) "تعذّر إنشاء أسئلة اختبار من هذا الملف." else "No quiz questions could be generated from this document."))) }
                } else {
                    _uiState.update {
                        it.copy(
                            quizQuestions = questions,
                            quizState = StudyLoadState.Ready
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Quiz generation failed", e)
                _uiState.update {
                    it.copy(quizState = StudyLoadState.Error(e.localizedMessage ?: "Failed to generate quiz."))
                }
            }
        }
    }

    fun buildStudyGuideText(): String {
        val state = _uiState.value
        val docTitle = state.selectedDocument?.title ?: "Study Guide"
        return buildString {
            appendLine("$docTitle — Study Guide")
            appendLine()
            if (state.flashcards.isNotEmpty()) {
                appendLine("=== Flashcards ===")
                state.flashcards.forEachIndexed { idx, card ->
                    appendLine("${idx + 1}. Q: ${card.front}")
                    appendLine("   A: ${card.back}")
                    if (card.hint.isNotBlank()) appendLine("   Hint: ${card.hint}")
                    appendLine()
                }
            }
            if (state.quizQuestions.isNotEmpty()) {
                appendLine("=== Practice Quiz ===")
                state.quizQuestions.forEachIndexed { idx, q ->
                    appendLine("${idx + 1}. ${q.question}")
                    q.options.forEachIndexed { optIdx, opt ->
                        val mark = if (optIdx == q.correctIndex) "*" else "-"
                        appendLine("   $mark $opt")
                    }
                    if (q.explanation.isNotBlank()) {
                        appendLine("   Explanation: ${q.explanation}")
                    }
                    appendLine()
                }
            }
        }
    }

    private fun clearCachedPages() {
        cachedBitmaps.forEach { bmp ->
            if (!bmp.isRecycled) bmp.recycle()
        }
        cachedBitmaps = emptyList()
        cachedDocId = null
    }

    override fun onCleared() {
        super.onCleared()
        clearCachedPages()
    }
}

class StudyToolsViewModelFactory(
    private val appContext: Context
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(StudyToolsViewModel::class.java)) {
            return StudyToolsViewModel(appContext.applicationContext) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
    }
}
