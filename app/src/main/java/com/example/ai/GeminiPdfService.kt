package com.example.ai

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.example.data.AppLanguage
import com.example.data.PdfDocumentEntity
import com.example.data.StudyFlashcard
import com.example.data.StudyQuizQuestion
import com.example.pdf.PdfSessionRenderer
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import org.json.JSONObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

private const val TAG = "GeminiPdfService"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L
private const val MAX_INLINE_PAGES = 4
private const val PAGE_RENDER_WIDTH_PX = 1024

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded"
)

enum class PdfAiAction {
    SUMMARIZE,
    TRANSLATE,
    EXTRACT_TEXT,
    KEY_POINTS
}

data class AiChatMessage(
    val id: String,
    val isUser: Boolean,
    val text: String,
    val isStreaming: Boolean = false
)

class GeminiPdfService {

    private val assistantInstruction = content {
        text(
            "You are Master PDF AI, an accurate bilingual (Arabic & English) document assistant. " +
                "Analyze provided PDF page images or text carefully, answer clearly with clean formatting, " +
                "and respond in the language requested by the user."
        )
    }

    private fun createModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            },
            systemInstruction = assistantInstruction
        )

    private val primaryModel by lazy {
        createModel(modelName = "gemini-4-hydrogen", level = ThinkingLevel.LOW)
    }

    private val fallbackModel by lazy {
        createModel(modelName = "gemini-3.5-flash-lite", level = ThinkingLevel.MINIMAL)
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    suspend fun <T> runWithFallback(
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primaryModel) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallbackModel) }
    }

    /**
     * Renders up to [MAX_INLINE_PAGES] pages starting at [startPageIndex] as compact bitmaps
     * (keeping total payload well under 20MB for multimodal Gemini requests).
     */
    suspend fun renderDocumentPagesForAi(
        context: Context,
        document: PdfDocumentEntity,
        startPageIndex: Int = 0,
        maxPages: Int = MAX_INLINE_PAGES
    ): List<Bitmap> = withContext(Dispatchers.IO) {
        val renderer = PdfSessionRenderer.open(context, document) ?: return@withContext emptyList()
        try {
            val total = renderer.pageCount
            if (total <= 0) return@withContext emptyList()
            val safeStart = startPageIndex.coerceIn(0, (total - 1).coerceAtLeast(0))
            val endExclusive = (safeStart + maxPages.coerceIn(1, MAX_INLINE_PAGES)).coerceAtMost(total)
            val pages = mutableListOf<Bitmap>()
            for (idx in safeStart until endExclusive) {
                val bmp = renderer.renderPage(idx, PAGE_RENDER_WIDTH_PX)
                if (bmp != null && !bmp.isRecycled) {
                    // Copy so closing PdfSessionRenderer's LRU cache does not interfere
                    val copy = bmp.copy(Bitmap.Config.ARGB_8888, false)
                    if (copy != null) {
                        pages.add(copy)
                    }
                }
            }
            pages
        } finally {
            renderer.close()
        }
    }

    fun buildQuickActionPrompt(
        action: PdfAiAction,
        documentTitle: String,
        pageCountLoaded: Int,
        totalPages: Int,
        language: AppLanguage
    ): String {
        val langDirective = if (language == AppLanguage.AR) {
            "Respond clearly in natural Arabic."
        } else {
            "Respond clearly in natural English."
        }
        val scopeNote = "Document: \"$documentTitle\" (showing $pageCountLoaded of $totalPages page(s))."
        return when (action) {
            PdfAiAction.SUMMARIZE ->
                "$scopeNote Provide a concise, well-structured executive summary with main themes and conclusions. $langDirective"
            PdfAiAction.TRANSLATE ->
                if (language == AppLanguage.AR) {
                    "$scopeNote Translate the text from these PDF pages faithfully into fluent Arabic while preserving headings and structure."
                } else {
                    "$scopeNote Translate the text from these PDF pages faithfully into fluent English while preserving headings and structure."
                }
            PdfAiAction.EXTRACT_TEXT ->
                "$scopeNote Perform clean OCR and extract all readable text from these PDF pages in logical reading order, keeping headings and lists intact."
            PdfAiAction.KEY_POINTS ->
                "$scopeNote Extract the key takeaways, important numbers/dates, and actionable items as a clear bulleted list. $langDirective"
        }
    }

    suspend fun streamPdfPrompt(
        documentTitle: String,
        pages: List<Bitmap>,
        userPrompt: String,
        priorHistory: List<Content>,
        onFirstAndNextChunk: (accumulatedText: String) -> Unit
    ): String {
        val multimodalTurn = content("user") {
            if (pages.isNotEmpty()) {
                text("Attached PDF pages from \"$documentTitle\":")
                pages.forEach { bmp -> image(bmp) }
            }
            text(userPrompt)
        }

        return runWithFallback { model ->
            val accumulated = StringBuilder()
            val stream = if (priorHistory.isEmpty()) {
                model.generateContentStream(multimodalTurn)
            } else {
                val chat = model.startChat(history = priorHistory)
                chat.sendMessageStream(multimodalTurn)
            }
            stream.collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                    onFirstAndNextChunk(accumulated.toString())
                }
            }
            accumulated.toString()
        }
    }

    suspend fun streamDocumentDraft(
        topicPrompt: String,
        existingBody: String,
        language: AppLanguage,
        onChunk: (accumulatedText: String) -> Unit
    ): String {
        val langHint = if (language == AppLanguage.AR) "Arabic" else "English"
        val prompt = buildString {
            appendLine("Write clean, publication-ready plain text suitable for a formatted PDF document in $langHint.")
            appendLine("Do not wrap the response in markdown code fences.")
            if (existingBody.isNotBlank()) {
                appendLine("Existing draft to improve or expand:")
                appendLine(existingBody.take(4000))
                appendLine()
            }
            appendLine("User instruction: $topicPrompt")
        }

        return runWithFallback { model ->
            val accumulated = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                    onChunk(accumulated.toString())
                }
            }
            accumulated.toString()
        }
    }

    /**
     * Extracts clean narration-ready text from rendered PDF page bitmaps for Text-to-Speech Read Aloud.
     */
    suspend fun extractReadableTextForAudio(
        documentTitle: String,
        pages: List<Bitmap>,
        language: AppLanguage
    ): String {
        val langHint = if (language == AppLanguage.AR) "Arabic" else "English"
        val prompt = content("user") {
            pages.forEach { bmp -> image(bmp) }
            text(
                "Extract the readable body text from these page(s) of \"$documentTitle\" " +
                    "so it can be read aloud smoothly by Text-to-Speech. " +
                    "Keep the original language of the document (or $langHint if mixed), " +
                    "skip page numbers/decorative borders, and output plain spoken paragraphs without markdown."
            )
        }
        return runWithFallback { model ->
            val response = model.generateContent(prompt)
            response.text?.trim().orEmpty()
        }
    }

    private fun createStructuredJsonModel(
        modelName: String,
        level: ThinkingLevel,
        schema: Schema
    ): GenerativeModel = Firebase.ai.generativeModel(
        modelName = modelName,
        generationConfig = generationConfig {
            responseMimeType = "application/json"
            responseSchema = schema
            thinkingConfig = thinkingConfig {
                thinkingLevel = level
            }
        },
        systemInstruction = assistantInstruction
    )

    private suspend fun <T> runStructuredWithFallback(
        schema: Schema,
        block: suspend (GenerativeModel) -> T
    ): T {
        val primary = createStructuredJsonModel("gemini-4-hydrogen", ThinkingLevel.LOW, schema)
        val fallback = createStructuredJsonModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL, schema)
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Structured primary model timed out; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) throw e
            Log.w(TAG, "Structured primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    suspend fun generateStudyFlashcards(
        documentTitle: String,
        pages: List<Bitmap>,
        language: AppLanguage,
        count: Int = 6
    ): List<StudyFlashcard> {
        val langDirective = if (language == AppLanguage.AR) "Arabic" else "English"
        val schema = Schema.obj(
            properties = mapOf(
                "flashcards" to Schema.array(
                    items = Schema.obj(
                        properties = mapOf(
                            "front" to Schema.string("Concise study question or key concept"),
                            "back" to Schema.string("Clear, accurate answer"),
                            "hint" to Schema.string("Short memory cue")
                        )
                    )
                )
            )
        )
        val prompt = content("user") {
            pages.forEach { bmp -> image(bmp) }
            text(
                "Create $count high-value study flashcards in $langDirective based strictly on the " +
                    "attached PDF pages from \"$documentTitle\". Return valid JSON matching the schema."
            )
        }
        return runStructuredWithFallback(schema) { model ->
            val raw = model.generateContent(prompt).text.orEmpty().trim()
            parseFlashcardsJson(raw)
        }
    }

    suspend fun generateStudyQuiz(
        documentTitle: String,
        pages: List<Bitmap>,
        language: AppLanguage,
        count: Int = 5
    ): List<StudyQuizQuestion> {
        val langDirective = if (language == AppLanguage.AR) "Arabic" else "English"
        val schema = Schema.obj(
            properties = mapOf(
                "questions" to Schema.array(
                    items = Schema.obj(
                        properties = mapOf(
                            "question" to Schema.string("Clear multiple-choice question"),
                            "options" to Schema.array(Schema.string("Answer option")),
                            "correctIndex" to Schema.integer("Zero-based index of the correct option (0..3)"),
                            "explanation" to Schema.string("Brief explanation of why this answer is correct")
                        )
                    )
                )
            )
        )
        val prompt = content("user") {
            pages.forEach { bmp -> image(bmp) }
            text(
                "Create $count multiple-choice quiz questions (4 options each) in $langDirective based " +
                    "strictly on the attached PDF pages from \"$documentTitle\". Return valid JSON matching the schema."
            )
        }
        return runStructuredWithFallback(schema) { model ->
            val raw = model.generateContent(prompt).text.orEmpty().trim()
            parseQuizJson(raw)
        }
    }

    private fun parseFlashcardsJson(raw: String): List<StudyFlashcard> {
        val cleaned = raw.removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val root = JSONObject(cleaned)
        val arr = root.optJSONArray("flashcards") ?: return emptyList()
        val list = mutableListOf<StudyFlashcard>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val front = obj.optString("front").trim()
            val back = obj.optString("back").trim()
            val hint = obj.optString("hint").trim()
            if (front.isNotEmpty() && back.isNotEmpty()) {
                list.add(StudyFlashcard(front = front, back = back, hint = hint))
            }
        }
        return list
    }

    private fun parseQuizJson(raw: String): List<StudyQuizQuestion> {
        val cleaned = raw.removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val root = JSONObject(cleaned)
        val arr = root.optJSONArray("questions") ?: return emptyList()
        val list = mutableListOf<StudyQuizQuestion>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val q = obj.optString("question").trim()
            val optsArr = obj.optJSONArray("options") ?: continue
            val options = mutableListOf<String>()
            for (j in 0 until optsArr.length()) {
                val opt = optsArr.optString(j).trim()
                if (opt.isNotEmpty()) options.add(opt)
            }
            if (q.isNotEmpty() && options.size >= 2) {
                val idx = obj.optInt("correctIndex", 0).coerceIn(0, options.lastIndex)
                val explanation = obj.optString("explanation").trim()
                list.add(
                    StudyQuizQuestion(
                        question = q,
                        options = options,
                        correctIndex = idx,
                        explanation = explanation
                    )
                )
            }
        }
        return list
    }
}
