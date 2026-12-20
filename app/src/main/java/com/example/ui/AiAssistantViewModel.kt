package com.example.ui

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.ai.AiChatMessage
import com.example.ai.GeminiPdfService
import com.example.ai.OpenAiMissingKeyException
import com.example.ai.OpenAiPdfService
import com.example.ai.OpenAiTurn
import com.example.ai.PdfAiAction
import com.example.data.AiProvider
import com.example.data.AppLanguage
import com.example.data.PdfDocumentEntity
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.content
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

private const val TAG = "AiAssistantVM"

sealed interface AiGenerationState {
    data object Idle : AiGenerationState
    data object Loading : AiGenerationState
    data class Streaming(val text: String) : AiGenerationState
    data class Success(val text: String) : AiGenerationState
    data class Error(val message: String) : AiGenerationState
}

data class AiAssistantUiState(
    val selectedDocument: PdfDocumentEntity? = null,
    val loadedPageCount: Int = 0,
    val messages: List<AiChatMessage> = emptyList(),
    val generationState: AiGenerationState = AiGenerationState.Idle,
    val draftState: AiGenerationState = AiGenerationState.Idle
)

class AiAssistantViewModel(
    private val appContext: Context,
    private val aiService: GeminiPdfService = GeminiPdfService(),
    private val openAiService: OpenAiPdfService = OpenAiPdfService()
) : ViewModel() {

    /** UI language for error messages; updated by every call that knows it. */
    @Volatile
    private var uiLanguage: AppLanguage = AppLanguage.AR

    private fun tr(en: String, ar: String): String = if (uiLanguage == AppLanguage.AR) ar else en

    private val _uiState = MutableStateFlow(AiAssistantUiState())
    val uiState: StateFlow<AiAssistantUiState> = _uiState.asStateFlow()

    private val conversationHistory = mutableListOf<Content>()
    private val openAiHistory = mutableListOf<OpenAiTurn>()
    private var cachedDocId: Long? = null
    private var cachedPageBitmaps: List<Bitmap> = emptyList()
    private var activeJob: Job? = null
    private var activeDraftJob: Job? = null

    fun selectDocument(document: PdfDocumentEntity?) {
        if (document?.id == _uiState.value.selectedDocument?.id) return
        activeJob?.cancel()
        clearCachedPages()
        conversationHistory.clear()
        openAiHistory.clear()
        _uiState.update {
            it.copy(
                selectedDocument = document,
                loadedPageCount = 0,
                messages = emptyList(),
                generationState = AiGenerationState.Idle
            )
        }
    }

    fun clearConversation() {
        activeJob?.cancel()
        conversationHistory.clear()
        openAiHistory.clear()
        _uiState.update {
            it.copy(
                messages = emptyList(),
                generationState = AiGenerationState.Idle
            )
        }
    }

    fun runQuickAction(
        action: PdfAiAction,
        actionDisplayLabel: String,
        language: AppLanguage,
        provider: AiProvider = AiProvider.GEMINI,
        openAiApiKey: String = ""
    ) {
        uiLanguage = language
        val doc = _uiState.value.selectedDocument ?: return
        val prompt = aiService.buildQuickActionPrompt(
            action = action,
            documentTitle = doc.title,
            pageCountLoaded = doc.pageCount.coerceAtMost(4),
            totalPages = doc.pageCount,
            language = language
        )
        sendPromptInternal(
            userVisibleText = actionDisplayLabel,
            modelPrompt = prompt,
            provider = provider,
            openAiApiKey = openAiApiKey
        )
    }

    fun sendUserQuestion(
        question: String,
        provider: AiProvider = AiProvider.GEMINI,
        openAiApiKey: String = "",
        language: AppLanguage = uiLanguage
    ) {
        uiLanguage = language
        val trimmed = question.trim()
        if (trimmed.isEmpty()) return
        sendPromptInternal(
            userVisibleText = trimmed,
            modelPrompt = trimmed,
            provider = provider,
            openAiApiKey = openAiApiKey
        )
    }

    private fun sendPromptInternal(
        userVisibleText: String,
        modelPrompt: String,
        provider: AiProvider,
        openAiApiKey: String
    ) {
        activeJob?.cancel()
        val userMsg = AiChatMessage(
            id = UUID.randomUUID().toString(),
            isUser = true,
            text = userVisibleText
        )
        val assistantMsgId = UUID.randomUUID().toString()

        _uiState.update { state ->
            state.copy(
                messages = state.messages + userMsg,
                generationState = AiGenerationState.Loading
            )
        }

        activeJob = viewModelScope.launch {
            try {
                val doc = _uiState.value.selectedDocument
                val historyIsEmpty = when (provider) {
                    AiProvider.GEMINI -> conversationHistory.isEmpty()
                    AiProvider.CHATGPT -> openAiHistory.isEmpty()
                }
                val attachPages = if (doc != null && historyIsEmpty) {
                    ensurePagesLoaded(doc)
                } else {
                    emptyList()
                }

                val docTitle = doc?.title ?: "Master PDF"
                val onChunk: (String) -> Unit = { accumulated ->
                    _uiState.update { state ->
                        val existingIdx = state.messages.indexOfFirst { it.id == assistantMsgId }
                        val updatedMessages = if (existingIdx >= 0) {
                            state.messages.map { msg ->
                                if (msg.id == assistantMsgId) {
                                    msg.copy(text = accumulated, isStreaming = true)
                                } else msg
                            }
                        } else {
                            state.messages + AiChatMessage(
                                id = assistantMsgId,
                                isUser = false,
                                text = accumulated,
                                isStreaming = true
                            )
                        }
                        state.copy(
                            messages = updatedMessages,
                            generationState = AiGenerationState.Streaming(accumulated)
                        )
                    }
                }

                val reply = when (provider) {
                    AiProvider.GEMINI -> aiService.streamPdfPrompt(
                        documentTitle = docTitle,
                        pages = attachPages,
                        userPrompt = modelPrompt,
                        priorHistory = conversationHistory.toList(),
                        onFirstAndNextChunk = onChunk
                    )
                    AiProvider.CHATGPT -> openAiService.streamPdfPrompt(
                        apiKey = openAiApiKey,
                        documentTitle = docTitle,
                        pages = attachPages,
                        userPrompt = modelPrompt,
                        priorHistory = openAiHistory.toList(),
                        onFirstAndNextChunk = onChunk
                    )
                }

                if (reply.isNotBlank()) {
                    when (provider) {
                        AiProvider.GEMINI -> {
                            conversationHistory.add(
                                content("user") {
                                    if (attachPages.isNotEmpty()) {
                                        text("Attached PDF pages from \"$docTitle\":")
                                        attachPages.forEach { bmp -> image(bmp) }
                                    }
                                    text(modelPrompt)
                                }
                            )
                            conversationHistory.add(content("model") { text(reply) })
                        }
                        AiProvider.CHATGPT -> {
                            val images = if (attachPages.isNotEmpty()) {
                                openAiService.encodeImagesForHistory(attachPages)
                            } else {
                                emptyList()
                            }
                            openAiHistory.add(OpenAiTurn(role = "user", text = modelPrompt, imagesBase64Jpeg = images))
                            openAiHistory.add(OpenAiTurn(role = "assistant", text = reply))
                        }
                    }

                    _uiState.update { state ->
                        val updatedMessages = state.messages.map { msg ->
                            if (msg.id == assistantMsgId) msg.copy(text = reply, isStreaming = false) else msg
                        }.let { list ->
                            if (list.any { it.id == assistantMsgId }) list
                            else list + AiChatMessage(assistantMsgId, isUser = false, text = reply, isStreaming = false)
                        }
                        state.copy(
                            messages = updatedMessages,
                            generationState = AiGenerationState.Success(reply)
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(generationState = AiGenerationState.Error(tr("The AI model returned an empty response.", "لم يُرجع نموذج الذكاء الاصطناعي أي رد. حاول مجددًا.")))
                    }
                }
            } catch (e: OpenAiMissingKeyException) {
                _uiState.update {
                    it.copy(generationState = AiGenerationState.Error(tr("Add your OpenAI API key in AI settings to use ChatGPT.", "أضف مفتاح OpenAI API في إعدادات المساعد الذكي لاستخدام ChatGPT.")))
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "AI PDF request timed out after fallback attempt", e)
                _uiState.update {
                    it.copy(generationState = AiGenerationState.Error(tr("Generation timed out. Please try again.", "انتهت مهلة الطلب. حاول مجددًا.")))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "AI PDF assistant request failed", e)
                _uiState.update {
                    it.copy(
                        generationState = AiGenerationState.Error(
                            e.localizedMessage ?: tr("AI request failed.", "تعذّر تنفيذ طلب الذكاء الاصطناعي.")
                        )
                    )
                }
            }
        }
    }

    fun generateComposerDraft(
        topicPrompt: String,
        existingBody: String,
        language: AppLanguage,
        onDraftUpdated: (String) -> Unit,
        provider: AiProvider = AiProvider.GEMINI,
        openAiApiKey: String = ""
    ) {
        uiLanguage = language
        val trimmed = topicPrompt.trim()
        if (trimmed.isEmpty()) return
        activeDraftJob?.cancel()
        _uiState.update { it.copy(draftState = AiGenerationState.Loading) }

        activeDraftJob = viewModelScope.launch {
            try {
                val onChunk: (String) -> Unit = { accumulated ->
                    _uiState.update { it.copy(draftState = AiGenerationState.Streaming(accumulated)) }
                    onDraftUpdated(accumulated)
                }
                val result = when (provider) {
                    AiProvider.GEMINI -> aiService.streamDocumentDraft(
                        topicPrompt = trimmed,
                        existingBody = existingBody,
                        language = language,
                        onChunk = onChunk
                    )
                    AiProvider.CHATGPT -> openAiService.streamDocumentDraft(
                        apiKey = openAiApiKey,
                        topicPrompt = trimmed,
                        existingBody = existingBody,
                        language = language,
                        onChunk = onChunk
                    )
                }
                if (result.isNotBlank()) {
                    _uiState.update { it.copy(draftState = AiGenerationState.Success(result)) }
                    onDraftUpdated(result)
                } else {
                    _uiState.update {
                        it.copy(draftState = AiGenerationState.Error(tr("Model returned an empty draft.", "لم يُرجع النموذج أي مسودة. حاول مجددًا.")))
                    }
                }
            } catch (e: OpenAiMissingKeyException) {
                _uiState.update {
                    it.copy(draftState = AiGenerationState.Error(tr("Add your OpenAI API key in AI settings to use ChatGPT.", "أضف مفتاح OpenAI API في إعدادات المساعد الذكي لاستخدام ChatGPT.")))
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "AI draft generation timed out", e)
                _uiState.update {
                    it.copy(draftState = AiGenerationState.Error(tr("Generation timed out. Please try again.", "انتهت مهلة الطلب. حاول مجددًا.")))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "AI draft generation failed", e)
                _uiState.update {
                    it.copy(
                        draftState = AiGenerationState.Error(
                            e.localizedMessage ?: tr("Draft generation failed.", "تعذّر إنشاء المسودة.")
                        )
                    )
                }
            }
        }
    }

    fun clearDraftState() {
        _uiState.update { it.copy(draftState = AiGenerationState.Idle) }
    }

    private suspend fun ensurePagesLoaded(doc: PdfDocumentEntity): List<Bitmap> {
        if (cachedDocId == doc.id && cachedPageBitmaps.isNotEmpty()) {
            return cachedPageBitmaps
        }
        clearCachedPages()
        val rendered = aiService.renderDocumentPagesForAi(
            context = appContext,
            document = doc,
            startPageIndex = doc.lastReadPage.coerceAtLeast(0),
            maxPages = 4
        )
        cachedDocId = doc.id
        cachedPageBitmaps = rendered
        _uiState.update { it.copy(loadedPageCount = rendered.size) }
        return rendered
    }

    private fun clearCachedPages() {
        cachedPageBitmaps.forEach { bmp ->
            if (!bmp.isRecycled) bmp.recycle()
        }
        cachedPageBitmaps = emptyList()
        cachedDocId = null
    }

    override fun onCleared() {
        clearCachedPages()
        super.onCleared()
    }
}

class AiAssistantViewModelFactory(
    private val appContext: Context
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(AiAssistantViewModel::class.java)) {
            return AiAssistantViewModel(appContext.applicationContext) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
    }
}
